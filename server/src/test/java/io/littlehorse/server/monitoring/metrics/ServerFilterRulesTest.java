package io.littlehorse.server.monitoring.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ServerFilterRulesTest {

    @ParameterizedTest
    @ValueSource(strings = {"kafka_stream_state_", "kafka.stream.state."})
    void shouldCopyMatchingAcceptAndDenyRulesInOrder(String prefix) {
        ServerFilterRule compaction = ServerFilterRules.accept("kafka_stream_state_compaction_pending");
        ServerFilterRule consumer = ServerFilterRules.accept("kafka_consumer_coordinator_rebalance");
        ServerFilterRule stateful = ServerFilterRules.accept("kafka_stream_stateful_process");
        ServerFilterRule bytes = ServerFilterRules.accept("kafka_stream_state_bytes");
        ServerFilterRule fallback = ServerFilterRules.deny("kafka_stream_state_");

        assertThat(ServerFilterRules.copyAllByPrefixFrom(
                        List.of(compaction, consumer, stateful, bytes, fallback), prefix))
                .containsExactly(compaction, bytes, fallback);
    }
}
