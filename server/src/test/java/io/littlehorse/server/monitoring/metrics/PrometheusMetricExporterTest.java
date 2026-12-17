package io.littlehorse.server.monitoring.metrics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.littlehorse.common.LHServerConfig;
import io.littlehorse.common.util.LHProducer;
import io.littlehorse.server.monitoring.StandbyMetrics;
import io.littlehorse.server.streams.taskqueue.TaskQueueManager;
import io.littlehorse.server.streams.util.MetadataCache;
import java.util.Map;
import org.apache.kafka.clients.producer.MockProducer;
import org.apache.kafka.common.Metric;
import org.apache.kafka.common.MetricName;
import org.apache.kafka.common.utils.Bytes;
import org.apache.kafka.streams.KafkaStreams;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PrometheusMetricExporterTest {

    private final MockProducer<String, Bytes> commandProducer = new MockProducer<>();
    private final MockProducer<String, Bytes> taskClaimProducer = new MockProducer<>();

    @ParameterizedTest
    @ValueSource(strings = {"INFO", "DEBUG", "TRACE"})
    void shouldExposeBothProducersAlongsideStreamsWithConsistentLabels(String level) {
        try (PrometheusMetricExporter exporter = exporter(level, streams(4.0))) {
            String scrape = exporter.handleRequest();

            assertSample(scrape, "command-producer", "none", 1.0);
            assertSample(scrape, "task-claim-producer", "none", 2.0);
            assertSample(scrape, "streams", "core", 3.0);
            assertSample(scrape, "streams", "timer", 4.0);
            assertUnchangedLabels(scrape, "kafka_stream_state_get_latency_avg", "core");
            assertUnchangedLabels(scrape, "kafka_stream_state_get_latency_avg", "timer");
            if (!level.equals("TRACE")) {
                assertUnchangedLabels(scrape, "kafka_consumer_request_total", "core");
                assertUnchangedLabels(scrape, "kafka_consumer_request_total", "timer");
            }
        }
    }

    @Test
    void shouldExposeBothProducersWhenTimerTopologyIsDisabled() {
        try (PrometheusMetricExporter exporter = exporter("INFO", null)) {
            String scrape = exporter.handleRequest();

            assertSample(scrape, "command-producer", "none", 1.0);
            assertSample(scrape, "task-claim-producer", "none", 2.0);
            assertSample(scrape, "streams", "core", 3.0);
        }
    }

    @Test
    void shouldRemoveKafkaMetersOnCloseWithoutClosingProducers() {
        PrometheusMetricExporter exporter = exporter("INFO", null);
        var registry = exporter.getMeterRegistry();

        exporter.close();

        assertThat(registry.getMeters())
                .noneMatch(meter -> meter.getId().getName().startsWith("kafka."));
        assertThat(registry.isClosed()).isTrue();
        assertThat(commandProducer.closed()).isFalse();
        assertThat(taskClaimProducer.closed()).isFalse();
    }

    private PrometheusMetricExporter exporter(String level, KafkaStreams timerStreams) {
        LHServerConfig config = mock();
        when(config.getLHClusterId()).thenReturn("test-cluster");
        when(config.getServerMetricLevel()).thenReturn(level);
        when(config.getStateDirectory()).thenReturn(System.getProperty("java.io.tmpdir"));
        when(config.getCommandProducer()).thenReturn(new LHProducer(commandProducer));
        when(config.getTaskClaimProducer()).thenReturn(new LHProducer(taskClaimProducer));
        Metric commandMetric = metric("producer-metrics", "request-latency-avg", 1.0);
        Metric taskClaimMetric = metric("producer-metrics", "request-latency-avg", 2.0);
        commandProducer.setMockMetrics(commandMetric.metricName(), commandMetric);
        taskClaimProducer.setMockMetrics(taskClaimMetric.metricName(), taskClaimMetric);

        PrometheusMetricExporter exporter = new PrometheusMetricExporter(config);
        exporter.bind(
                streams(3.0),
                timerStreams,
                mock(TaskQueueManager.class),
                new MetadataCache(),
                mock(StandbyMetrics.class),
                mock(InstanceState.class),
                new CommandProcessorMetrics());
        return exporter;
    }

    private KafkaStreams streams(double latency) {
        KafkaStreams streams = mock();
        Metric producer = metric("producer-metrics", "request-latency-avg", latency);
        Metric consumer = metric("consumer-metrics", "request-total", latency);
        Metric state = metric("stream-state-metrics", "get-latency-avg", latency);
        when(streams.metrics())
                .thenAnswer(invocation -> Map.of(
                        producer.metricName(), producer,
                        consumer.metricName(), consumer,
                        state.metricName(), state));
        return streams;
    }

    private Metric metric(String group, String name, double value) {
        Metric metric = mock();
        MetricName metricName = new MetricName(name, group, "Test metric", Map.of("client-id", "shared-client"));
        when(metric.metricName()).thenReturn(metricName);
        when(metric.metricValue()).thenReturn(value);
        return metric;
    }

    private void assertSample(String scrape, String component, String topology, double latency) {
        assertThat(scrape.lines()
                        .filter(line -> line.startsWith("kafka_producer_request_latency_avg{"))
                        .filter(line -> line.contains("component=\"" + component + "\""))
                        .filter(line -> line.contains("topology=\"" + topology + "\"")))
                .singleElement()
                .asString()
                .contains("client_id=\"shared-client\"", "lh_cluster_id=\"test-cluster\"")
                .endsWith(" " + latency);
    }

    private void assertUnchangedLabels(String scrape, String metric, String topology) {
        assertThat(scrape.lines()
                        .filter(line -> line.startsWith(metric + "{"))
                        .filter(line -> line.contains("topology=\"" + topology + "\"")))
                .singleElement()
                .asString()
                .contains("client_id=\"shared-client\"", "lh_cluster_id=\"test-cluster\"")
                .doesNotContain("component=");
    }
}
