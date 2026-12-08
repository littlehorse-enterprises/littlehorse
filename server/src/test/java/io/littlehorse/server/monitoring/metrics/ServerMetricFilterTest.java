package io.littlehorse.server.monitoring.metrics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

public class ServerMetricFilterTest {

    @Test
    void itAddAllTheProvidedFilterRules() {
        MeterRegistry registry = mock(RETURNS_DEEP_STUBS);
        ServerFilterRule mockRule1 = mock(RETURNS_DEEP_STUBS);
        ServerFilterRule mockRule2 = mock(RETURNS_DEEP_STUBS);
        List<ServerFilterRule> rules = List.of(mockRule1, mockRule2);

        new ServerMetricFilter(registry, rules).initialize();

        verify(registry.config()).meterFilter(mockRule1.getFilter());
        verify(registry.config()).meterFilter(mockRule2.getFilter());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "kafka_stream_state_estimate_pending_compaction_bytes",
                "kafka_stream_state_num_running_compactions",
                "kafka_stream_state_mem_table_flush_pending",
                "kafka_stream_state_num_immutable_mem_table",
                "kafka_stream_state_size_all_mem_tables",
                "kafka_stream_state_num_deletes_active_mem_table",
                "kafka_stream_state_num_deletes_imm_mem_tables",
                "kafka_stream_state_block_cache_capacity",
                "kafka_stream_state_block_cache_usage",
                "kafka_stream_state_block_cache_pinned_usage",
                "kafka_stream_state_estimate_table_readers_mem",
                "kafka_stream_state_background_errors",
                "kafka_consumer_coordinator_assigned_partitions",
                "kafka_producer_record_queue_time_avg",
                "kafka_producer_record_queue_time_max",
                "kafka_producer_buffer_available_bytes",
                "kafka_producer_record_retry_rate",
                "kafka_producer_produce_throttle_time_avg",
                "kafka_producer_produce_throttle_time_max"
            })
    void shouldScrapeSelectedKafkaMetricsAtInfoLevel(String metric) {
        PrometheusMeterRegistry registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
        try {
            new ServerMetricFilter(registry, ServerFilterRules.fromLevel("INFO")).initialize();
            registry.gauge(metric.replace('_', '.'), 1.0);
            registry.gauge("kafka.stream.state.number.open.files", 1.0);
            registry.gauge("kafka.consumer.coordinator.heartbeat.response.time.max", 1.0);
            registry.gauge("kafka.consumer.coordinator.commit.latency.avg", 1.0);
            registry.gauge("kafka.consumer.coordinator.commit.latency.max", 1.0);
            registry.gauge("kafka.producer.buffer.total.bytes", 1.0);

            assertThat(registry.scrape())
                    .contains("\n" + metric + " 1.0\n")
                    .doesNotContain("kafka_stream_state_number_open_files")
                    .doesNotContain("kafka_consumer_coordinator_heartbeat_response_time_max")
                    .doesNotContain("kafka_consumer_coordinator_commit_latency_avg")
                    .doesNotContain("kafka_consumer_coordinator_commit_latency_max")
                    .doesNotContain("kafka_producer_buffer_total_bytes");
        } finally {
            registry.close();
        }
    }
}
