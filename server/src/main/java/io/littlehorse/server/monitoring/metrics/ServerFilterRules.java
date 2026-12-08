package io.littlehorse.server.monitoring.metrics;

import io.micrometer.core.instrument.config.MeterFilterReply;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class ServerFilterRules {

    private static final Logger log = LoggerFactory.getLogger(ServerFilterRules.class);

    private ServerFilterRules() {}

    // relevance ordered
    public static final List<ServerFilterRule> INFO_RULES = List.of(
            // TODO: Wait for KIP-869 and gather state restoration metrics.
            accept("lh_in_memory_task_queue_size"),
            accept("lh_cache_size"),
            accept("lh_commands_processed"),

            // Kafka Streams State Stuff
            accept("kafka_stream_state_compaction_pending"),
            accept("kafka_stream_state_write_stall"),
            accept("kafka_stream_state_bytes"),
            accept("kafka_stream_state_total_sst"),
            accept("kafka_stream_state_live_sst"),
            accept("kafka_stream_state_put_latency"),
            accept("kafka_stream_state_get_latency"),
            accept("kafka_stream_state_estimate_pending_compaction_bytes"),
            accept("kafka_stream_state_num_running_compactions"),
            accept("kafka_stream_state_mem_table_flush_pending"),
            accept("kafka_stream_state_num_immutable_mem_table"),
            accept("kafka_stream_state_size_all_mem_tables"),
            accept("kafka_stream_state_num_deletes_active_mem_table"),
            accept("kafka_stream_state_num_deletes_imm_mem_tables"),
            accept("kafka_stream_state_block_cache_capacity"),
            accept("kafka_stream_state_block_cache_usage"),
            accept("kafka_stream_state_block_cache_pinned_usage"),
            accept("kafka_stream_state_estimate_table_readers_mem"),
            accept("kafka_stream_state_background_errors"),

            // Kafka Consumer Metrics
            accept("kafka_consumer_coordinator_rebalance"),
            accept("kafka_consumer_coordinator_last_rebalance_seconds_ago"),
            accept("kafka_consumer_coordinator_assigned_partitions"),
            accept("kafka_consumer_incoming_byte_rate"),
            accept("kafka_consumer_fetch_manager_records_lag"),
            accept("kafka_consumer_fetch_manager_fetch_throttle_time"),
            accept("kafka_consumer_fetch_manager_fetch_latency_avg"),
            accept("kafka_consumer_request"),
            accept("kafka_consumer_time_between_poll"),

            // Producer Metrics
            accept("kafka_producer_batch_size"),
            accept("kafka_producer_request"),
            accept("kafka_producer_outgoing_byte"),
            accept("kafka_producer_record_error"),
            accept("kafka_producer_record_queue_time_avg"),
            accept("kafka_producer_record_queue_time_max"),
            accept("kafka_producer_buffer_available_bytes"),
            accept("kafka_producer_record_retry_rate"),
            accept("kafka_producer_produce_throttle_time_avg"),
            accept("kafka_producer_produce_throttle_time_max"),

            // Filter metrics to reduce
            deny("kafka_stream_state_"),
            deny("kafka_stream_task"),
            deny("kafka_stream_processor"),
            deny("kafka_producer"),
            deny("kafka_consumer"),
            deny("kafka_admin"),
            deny("lh_subcommands_processed"));

    // relevance ordered
    public static final List<ServerFilterRule> DEBUG_RULES = List.of(
            // TODO: Wait for KIP-869 and gather state restoration metrics.
            accept("lh_in_memory_task_queue_size"),
            accept("lh_cache_size"),

            // Kafka Streams State Stuff
            accept("kafka_stream_state_compaction_pending"),
            accept("kafka_stream_state_write_stall"),
            accept("kafka_stream_state_bytes"),
            accept("kafka_stream_state_total_sst"),
            accept("kafka_stream_state_live_sst"),
            accept("kafka_stream_state_put_latency"),
            accept("kafka_stream_state_get_latency"),

            // Kafka Consumer Metrics
            accept("kafka_consumer_coordinator_rebalance"),
            accept("kafka_consumer_coordinator_last_rebalance_seconds_ago"),
            accept("kafka_consumer_incoming_byte_rate"),
            accept("kafka_consumer_fetch_manager_records_lag"),
            accept("kafka_consumer_fetch_manager_fetch_throttle_time"),
            accept("kafka_consumer_fetch_manager_fetch_latency_avg"),
            accept("kafka_consumer_request"),
            accept("kafka_consumer_time_between_poll"),

            // Producer Metrics
            accept("kafka_producer_batch_size"),
            accept("kafka_producer_request"),
            accept("kafka_producer_outgoing_byte"),
            accept("kafka_producer_record_error"),

            // Filter metrics to reduce
            deny("kafka_stream_state"),
            accept("kafka_stream_state_"),
            accept("kafka_stream_task"),
            deny("kafka_stream_processor"),
            deny("kafka_producer"),
            deny("kafka_consumer"),
            deny("kafka_admin"));

    // Allow everything except metrics that can report negative values as it breaks the exporter
    public static final List<ServerFilterRule> TRACE_RULES = List.of(
            deny("kafka_consumer_"), // preferred-read-replica reports -1 if reading from leader
            deny("kafka_stream_state_number_open_files") // Reports -1
            );

    public static ServerFilterRule accept(String prefix) {
        return new ServerFilterRule(prefix, MeterFilterReply.ACCEPT);
    }

    public static ServerFilterRule deny(String prefix) {
        return new ServerFilterRule(prefix, MeterFilterReply.DENY);
    }

    public static List<ServerFilterRule> fromLevel(String level) {
        log.info("Applying metric filter rules for level: " + level);
        if (level.equals("TRACE")) {
            return TRACE_RULES;
        } else if (level.equals("DEBUG")) {
            return DEBUG_RULES;
        } else {
            return INFO_RULES;
        }
    }
}
