package io.littlehorse.server.monitoring.metrics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
            registerGauge(registry, metric.replace('_', '.'), 1.0);
            registerGauge(registry, "kafka.stream.state.number.open.files", 1.0);
            registerGauge(registry, "kafka.consumer.coordinator.heartbeat.response.time.max", 1.0);
            registerGauge(registry, "kafka.consumer.coordinator.commit.latency.avg", 1.0);
            registerGauge(registry, "kafka.consumer.coordinator.commit.latency.max", 1.0);
            registerGauge(registry, "kafka.producer.buffer.total.bytes", 1.0);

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

    @ParameterizedTest
    @ValueSource(
            strings = {
                "kafka_consumer_coordinator_rebalance_latency_avg",
                "kafka_consumer_coordinator_last_rebalance_seconds_ago",
                "kafka_consumer_coordinator_assigned_partitions",
                "kafka_consumer_incoming_byte_rate",
                "kafka_consumer_fetch_manager_records_lag_max",
                "kafka_consumer_fetch_manager_fetch_throttle_time_avg",
                "kafka_consumer_fetch_manager_fetch_latency_avg",
                "kafka_consumer_request_latency_avg",
                "kafka_consumer_time_between_poll_avg"
            })
    void shouldScrapeConsumerMetricsAtInfoAndDebugLevels(String metric) {
        for (String level : List.of("INFO", "DEBUG")) {
            PrometheusMeterRegistry registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
            try {
                new ServerMetricFilter(registry, ServerFilterRules.fromLevel(level)).initialize();
                registerGauge(registry, metric.replace('_', '.'), 1.0);
                registerGauge(registry, "kafka.consumer.coordinator.commit.latency.avg", 1.0);
                registerGauge(registry, "kafka.consumer.coordinator.commit.latency.max", 1.0);
                registerGauge(registry, "kafka.consumer.coordinator.heartbeat.rate", 1.0);

                assertThat(registry.scrape())
                        .as("%s at %s", metric, level)
                        .contains("\n" + metric + " 1.0\n")
                        .doesNotContain("kafka_consumer_coordinator_commit_latency_avg")
                        .doesNotContain("kafka_consumer_coordinator_commit_latency_max")
                        .doesNotContain("kafka_consumer_coordinator_heartbeat_rate");
            } finally {
                registry.close();
            }
        }
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "kafka_producer_batch_size_avg",
                "kafka_producer_request_latency_avg",
                "kafka_producer_outgoing_byte_rate",
                "kafka_producer_record_error_rate",
                "kafka_producer_record_queue_time_avg",
                "kafka_producer_record_queue_time_max",
                "kafka_producer_buffer_available_bytes",
                "kafka_producer_record_retry_rate",
                "kafka_producer_produce_throttle_time_avg",
                "kafka_producer_produce_throttle_time_max"
            })
    void shouldScrapeProducerMetricsAtInfoAndDebugLevels(String metric) {
        for (String level : List.of("INFO", "DEBUG")) {
            PrometheusMeterRegistry registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
            try {
                new ServerMetricFilter(registry, ServerFilterRules.fromLevel(level)).initialize();
                registerGauge(registry, metric.replace('_', '.'), 1.0);
                registerGauge(registry, "kafka.producer.buffer.total.bytes", 1.0);

                assertThat(registry.scrape())
                        .as("%s at %s", metric, level)
                        .contains("\n" + metric + " 1.0\n")
                        .doesNotContain("kafka_producer_buffer_total_bytes");
            } finally {
                registry.close();
            }
        }
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "kafka_stream_task_active_buffer_count",
                "kafka_stream_task_active_process_ratio",
                "kafka_stream_task_dropped_records_rate",
                "kafka_stream_task_enforced_processing_rate",
                "kafka_stream_task_process_latency_avg",
                "kafka_stream_task_process_latency_max",
                "kafka_stream_task_process_rate",
                "kafka_stream_task_punctuate_latency_avg",
                "kafka_stream_task_punctuate_latency_max",
                "kafka_stream_task_punctuate_rate",
                "kafka_stream_task_record_lateness_avg",
                "kafka_stream_task_record_lateness_max",
                "kafka_stream_task_restore_rate",
                "kafka_producer_bufferpool_wait_ratio",
                "kafka_producer_connection_count",
                "kafka_consumer_coordinator_heartbeat_response_time_max",
                "kafka_consumer_coordinator_last_heartbeat_seconds_ago",
                "kafka_consumer_connection_count"
            })
    void shouldScrapeExtraMetricsAtDebugButNotInfoLevel(String metric) {
        for (String level : List.of("INFO", "DEBUG")) {
            PrometheusMeterRegistry registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
            try {
                new ServerMetricFilter(registry, ServerFilterRules.fromLevel(level)).initialize();
                registerGauge(registry, metric.replace('_', '.'), 1.0);

                String scrape = registry.scrape();
                if (level.equals("DEBUG")) {
                    assertThat(scrape).contains("\n" + metric + " 1.0\n");
                } else {
                    assertThat(scrape).doesNotContain(metric);
                }
            } finally {
                registry.close();
            }
        }
    }

    @ParameterizedTest
    @CsvSource({
        "kafka_stream_state_compaction_pending, true",
        "kafka_stream_state_write_stall_duration_avg, true",
        "kafka_stream_state_bytes_read_rate, true",
        "kafka_stream_state_total_sst_files_size, true",
        "kafka_stream_state_live_sst_files_size, true",
        "kafka_stream_state_put_latency_avg, true",
        "kafka_stream_state_get_latency_avg, true",
        "kafka_stream_state_estimate_pending_compaction_bytes, true",
        "kafka_stream_state_num_running_compactions, true",
        "kafka_stream_state_mem_table_flush_pending, true",
        "kafka_stream_state_num_immutable_mem_table, true",
        "kafka_stream_state_size_all_mem_tables, true",
        "kafka_stream_state_num_deletes_active_mem_table, true",
        "kafka_stream_state_num_deletes_imm_mem_tables, true",
        "kafka_stream_state_block_cache_capacity, true",
        "kafka_stream_state_block_cache_usage, true",
        "kafka_stream_state_block_cache_pinned_usage, true",
        "kafka_stream_state_estimate_table_readers_mem, true",
        "kafka_stream_state_background_errors, true",
        "kafka_stream_state_num_live_versions, false",
        "kafka_stream_state_cur_size_active_mem_table, false",
        "kafka_stream_state_cur_size_all_mem_tables, false",
        "kafka_stream_state_num_entries_active_mem_table, false",
        "kafka_stream_state_num_entries_imm_mem_tables, false",
        "kafka_stream_state_estimate_num_keys, false",
        "kafka_stream_state_num_running_flushes, false"
    })
    void shouldScrapeStateMetricsAtAppropriateLevels(String metric, boolean enabledAtInfo) {
        for (String level : List.of("INFO", "DEBUG")) {
            PrometheusMeterRegistry registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
            try {
                new ServerMetricFilter(registry, ServerFilterRules.fromLevel(level)).initialize();
                registerGauge(registry, metric.replace('_', '.'), 1.0);
                registerGauge(registry, "kafka.stream.state.number.open.files", -1.0);
                registerGauge(registry, "kafka.stream.state.memtable.hit.ratio", 1.0);

                String scrape = registry.scrape();
                if (enabledAtInfo || level.equals("DEBUG")) {
                    assertThat(scrape).as("%s at %s", metric, level).contains("\n" + metric + " 1.0\n");
                } else {
                    assertThat(scrape).as("%s at %s", metric, level).doesNotContain(metric);
                }
                assertThat(scrape)
                        .doesNotContain("kafka_stream_state_number_open_files")
                        .doesNotContain("kafka_stream_state_memtable_hit_ratio");
            } finally {
                registry.close();
            }
        }
    }

    private static void registerGauge(MeterRegistry registry, String name, double value) {
        Gauge.builder(name, value, Double::doubleValue).strongReference(true).register(registry);
    }
}
