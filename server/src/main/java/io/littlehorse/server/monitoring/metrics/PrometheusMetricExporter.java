package io.littlehorse.server.monitoring.metrics;

import io.littlehorse.common.LHServerConfig;
import io.littlehorse.server.monitoring.StandbyMetrics;
import io.littlehorse.server.streams.taskqueue.TaskQueueManager;
import io.littlehorse.server.streams.util.MetadataCache;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.binder.jvm.JvmMemoryMetrics;
import io.micrometer.core.instrument.binder.jvm.JvmThreadMetrics;
import io.micrometer.core.instrument.binder.kafka.KafkaClientMetrics;
import io.micrometer.core.instrument.binder.kafka.KafkaStreamsMetrics;
import io.micrometer.core.instrument.binder.system.DiskSpaceMetrics;
import io.micrometer.core.instrument.binder.system.ProcessorMetrics;
import io.micrometer.core.instrument.composite.CompositeMeterRegistry;
import io.micrometer.core.instrument.config.MeterFilter;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import java.io.Closeable;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.streams.KafkaStreams;

@Slf4j
public class PrometheusMetricExporter implements Closeable {

    private List<KafkaStreamsMetrics> kafkaStreamsMeters;
    private List<KafkaClientMetrics> kafkaProducerMeters;
    private PrometheusMeterRegistry prometheusRegistry;
    private CompositeMeterRegistry kafkaRegistry;
    private LHServerConfig config;
    private TaskQueueManagerMetrics taskQueueManagerMetrics;

    public PrometheusMetricExporter(LHServerConfig config) {
        this.config = config;
        this.prometheusRegistry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        this.prometheusRegistry.config().commonTags("lh_cluster_id", config.getLHClusterId());
        // Remove the component tag for non-producer metrics
        this.prometheusRegistry.config().meterFilter(new MeterFilter() {
            @Override
            public Meter.Id map(Meter.Id id) {
                if (id.getName().startsWith("kafka.") && !id.getName().startsWith("kafka.producer.")) {
                    return id.replaceTags(id.getTags().stream()
                            .filter(tag -> !tag.getKey().equals("component"))
                            .toList());
                }
                return id;
            }
        });
        List<ServerFilterRule> filterRules = ServerFilterRules.fromLevel(config.getServerMetricLevel());
        new ServerMetricFilter(prometheusRegistry, filterRules).initialize();
        // Kafka binders compare meter IDs during refresh. Keep their source tags intact here,
        // and remove the component label from non-producer metrics only in the Prometheus registry.
        this.kafkaRegistry = new CompositeMeterRegistry();
        new ServerMetricFilter(kafkaRegistry, filterRules).initialize();
        this.kafkaRegistry.add(prometheusRegistry);
    }

    public MeterRegistry getMeterRegistry() {
        return prometheusRegistry;
    }

    public void bind(
            KafkaStreams coreStreams,
            KafkaStreams timerStreams,
            TaskQueueManager taskQueueManager,
            MetadataCache metadataCache,
            StandbyMetrics standbyMetrics,
            InstanceState coreState,
            CommandProcessorMetrics commandProcessorMetrics) {

        this.kafkaStreamsMeters = new ArrayList<>();
        // Kafka binders sharing metric names must use the same label keys.
        kafkaStreamsMeters.add(
                new KafkaStreamsMetrics(coreStreams, Tags.of("topology", "core", "component", "streams")));
        if (timerStreams != null) {
            kafkaStreamsMeters.add(
                    new KafkaStreamsMetrics(timerStreams, Tags.of("topology", "timer", "component", "streams")));
        }

        for (KafkaStreamsMetrics ksm : kafkaStreamsMeters) {
            ksm.bindTo(kafkaRegistry);
        }

        kafkaProducerMeters = List.of(
                config.getCommandProducer().createMetrics(Tags.of("topology", "none", "component", "command-producer")),
                config.getTaskClaimProducer()
                        .createMetrics(Tags.of("topology", "none", "component", "task-claim-producer")));
        kafkaProducerMeters.forEach(metric -> metric.bindTo(kafkaRegistry));

        LHCacheMetrics cacheMetrics = new LHCacheMetrics(metadataCache, "metadata");
        cacheMetrics.bindTo(prometheusRegistry);

        standbyMetrics.bindTo(prometheusRegistry);
        coreState.bindTo(prometheusRegistry);
        commandProcessorMetrics.bindTo(prometheusRegistry);

        taskQueueManagerMetrics = new TaskQueueManagerMetrics(taskQueueManager);
        taskQueueManagerMetrics.bindTo(prometheusRegistry);

        JvmMemoryMetrics jvmMeter = new JvmMemoryMetrics();
        jvmMeter.bindTo(prometheusRegistry);

        JvmThreadMetrics jvmThreadMetrics = new JvmThreadMetrics();
        jvmThreadMetrics.bindTo(prometheusRegistry);

        DiskSpaceMetrics diskSpaceMetrics = new DiskSpaceMetrics(new File(config.getStateDirectory()));
        diskSpaceMetrics.bindTo(prometheusRegistry);

        ProcessorMetrics processorMetrics = new ProcessorMetrics();
        processorMetrics.bindTo(prometheusRegistry);
    }

    public String handleRequest() {
        return prometheusRegistry.scrape();
    }

    @Override
    public void close() {
        kafkaStreamsMeters.forEach(metric -> metric.close());
        kafkaProducerMeters.forEach(metric -> metric.close());
        kafkaRegistry.close();
        taskQueueManagerMetrics.close();
        log.info("Prometheus stopped");
    }
}
