package io.littlehorse.server.streams.topology.core.processors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.protobuf.InvalidProtocolBufferException;
import io.littlehorse.TestUtil;
import io.littlehorse.common.LHConstants;
import io.littlehorse.common.LHServerConfig;
import io.littlehorse.common.model.LHTimer;
import io.littlehorse.common.model.PartitionCountedTagModel;
import io.littlehorse.common.model.PartitionMetricWindowModel;
import io.littlehorse.common.model.getable.objectId.TenantIdModel;
import io.littlehorse.common.proto.Command;
import io.littlehorse.server.streams.ServerTopology;
import io.littlehorse.server.streams.storeinternals.MetricsHintModel;
import io.littlehorse.server.streams.stores.ClusterScopedStore;
import io.littlehorse.server.streams.stores.PartitionLocalBuffer;
import io.littlehorse.server.streams.topology.core.BackgroundContext;
import io.littlehorse.server.streams.topology.core.CommandProcessorOutput;
import io.littlehorse.server.streams.util.HeadersUtil;
import java.util.List;
import java.util.stream.IntStream;
import org.apache.kafka.common.utils.Bytes;
import org.apache.kafka.streams.processor.api.MockProcessorContext;
import org.apache.kafka.streams.processor.api.ProcessorContext;
import org.apache.kafka.streams.processor.api.Record;
import org.apache.kafka.streams.state.KeyValueStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
public class PartitionDrainSchedulerCountedTagTest {

    private static final String CORE_CMD_TOPIC = "core-cmd-topic";
    private static final String TENANT_ID = "my-tenant";

    @Mock
    private LHServerConfig config;

    @Mock
    private ProcessorContext<String, CommandProcessorOutput> ctx;

    private KeyValueStore<String, Bytes> nativeStore;
    private ClusterScopedStore store;

    @Captor
    private ArgumentCaptor<Record<String, CommandProcessorOutput>> recordCaptor;

    private final PartitionLocalBuffer<PartitionMetricWindowModel> metricWindows = new PartitionLocalBuffer<>();
    private final PartitionLocalBuffer<PartitionCountedTagModel> countedTags = new PartitionLocalBuffer<>();

    private PartitionDrainScheduler scheduler;

    @BeforeEach
    void setup() {
        nativeStore = TestUtil.testStore(ServerTopology.CORE_STORE);
        nativeStore.init(new MockProcessorContext<>().getStateStoreContext(), nativeStore);
        store = spy(ClusterScopedStore.newInstance(nativeStore, new BackgroundContext()));
        // The historical metric-window replay now runs in PartitionMetricsCatchUpJob, off the
        // Streams thread. These tests exercise the Streams-thread half, so treat it as done.
        scheduler = new PartitionDrainScheduler(metricWindows, countedTags, config, ctx, () -> true);
    }

    @AfterEach
    void closeStore() {
        nativeStore.close();
    }

    @Test
    void shouldCatchUpCountedTagsFromStoreOnFirstPunctuate() {
        when(config.getCoreCmdTopicName()).thenReturn(CORE_CMD_TOPIC);

        PartitionCountedTagModel tagA = countedTag("attr-a", 3);
        PartitionCountedTagModel tagB = countedTag("attr-b", 7);
        store.put(tagA);
        store.put(tagB);

        scheduler.punctuate(store);

        verify(ctx, times(2)).forward(recordCaptor.capture());
        assertForwardedCountedTag(recordCaptor.getAllValues().get(0), "attr-a", 3);
        assertForwardedCountedTag(recordCaptor.getAllValues().get(1), "attr-b", 7);

        // tags are deserialized fresh from the store, so assert by value rather than identity
        ArgumentCaptor<PartitionCountedTagModel> deletedCaptor =
                ArgumentCaptor.forClass(PartitionCountedTagModel.class);
        verify(store, times(2)).delete(deletedCaptor.capture());
        assertThat(deletedCaptor.getAllValues())
                .extracting(PartitionCountedTagModel::getAttributeString)
                .containsExactlyInAnyOrder("attr-a", "attr-b");
        // the metric window range scan has moved to the background worker
        verify(store, never()).range(anyString(), anyString(), eq(PartitionMetricWindowModel.class));
    }

    @Test
    void shouldReplayPersistedTagsInBatches() {
        when(config.getCoreCmdTopicName()).thenReturn(CORE_CMD_TOPIC);
        int batchSize = LHConstants.COUNTED_TAG_REPLAY_BATCH_SIZE;
        List<String> keys = IntStream.range(0, 2 * batchSize + 1)
                .mapToObj(i -> "attr-" + i)
                .sorted()
                .toList();
        keys.forEach(key -> store.put(countedTag(key, 1)));

        scheduler.punctuate(store);
        verify(ctx, times(batchSize)).forward(any());

        scheduler.punctuate(store);
        verify(ctx, times(2 * batchSize)).forward(any());

        scheduler.punctuate(store);
        scheduler.punctuate(store);
        verify(ctx, times(keys.size())).forward(recordCaptor.capture());
        assertThat(recordCaptor.getAllValues()).extracting(Record::key).containsExactlyElementsOf(keys);
        verify(store, times(3)).range(anyString(), anyString(), eq(PartitionCountedTagModel.class));
    }

    @Test
    void shouldReplayAgainAfterPartitionReassignment() {
        when(config.getCoreCmdTopicName()).thenReturn(CORE_CMD_TOPIC);
        for (int i = 0; i < LHConstants.COUNTED_TAG_REPLAY_BATCH_SIZE; i++) {
            store.put(countedTag("attr-" + i, 1));
        }
        store.put(countedTag("remaining", 1));
        scheduler.punctuate(store);
        clearInvocations(ctx);

        // The new assignment may restore a pending key before the previous owner's resume point.
        store.put(countedTag("earlier", 2));
        scheduler.reset();
        scheduler.punctuate(store);

        verify(ctx, times(2)).forward(recordCaptor.capture());
        assertForwardedCountedTag(recordCaptor.getAllValues().getFirst(), "earlier", 2);
        assertForwardedCountedTag(recordCaptor.getAllValues().getLast(), "remaining", 1);
    }

    @Test
    void shouldForwardLiveUpdateOnceBetweenReplayBatches() {
        when(config.getCoreCmdTopicName()).thenReturn(CORE_CMD_TOPIC);
        for (int i = 0; i < LHConstants.COUNTED_TAG_REPLAY_BATCH_SIZE; i++) {
            store.put(countedTag("attr-" + i, 1));
        }
        PartitionCountedTagModel pending = countedTag("pending", 3);
        store.put(pending);
        store.put(countedTag("untouched", 1));

        scheduler.punctuate(store);
        clearInvocations(ctx);

        // A live command updates the first key of the next batch in both the buffer and the store.
        pending.increment();
        countedTags.put(pending);
        store.put(pending);

        scheduler.punctuate(store);
        scheduler.punctuate(store);
        verify(ctx, times(2)).forward(recordCaptor.capture());
        assertForwardedCountedTag(recordCaptor.getAllValues().getFirst(), "pending", 4);
        assertForwardedCountedTag(recordCaptor.getAllValues().getLast(), "untouched", 1);
        assertThat(countedTags.hasEntries()).isFalse();
    }

    @Test
    void shouldNotWriteTheHintWhileTheCatchUpJobIsStillRunning() {
        PartitionDrainScheduler notCaughtUp =
                new PartitionDrainScheduler(metricWindows, countedTags, config, ctx, () -> false);

        notCaughtUp.punctuate(store);

        // The background job owns the hint until it has replayed all history.
        verify(store, never()).put(any(MetricsHintModel.class));
    }

    @Test
    void shouldDrainCountedTagsFromMemoryInMemoryMode() {
        completeCountedTagCatchUp();
        when(config.getCoreCmdTopicName()).thenReturn(CORE_CMD_TOPIC);

        PartitionCountedTagModel tagA = countedTag("attr-a", 1);
        PartitionCountedTagModel tagB = countedTag("attr-b", 5);
        countedTags.put(tagA);
        countedTags.put(tagB);

        scheduler.punctuate(store);

        verify(ctx, times(2)).forward(recordCaptor.capture());
        assertThat(recordCaptor.getAllValues()).extracting(Record::key).containsExactlyInAnyOrder("attr-a", "attr-b");

        verify(store).delete(tagA);
        verify(store).delete(tagB);
        // the buffer is drained after forwarding
        assertThat(countedTags.hasEntries()).isFalse();
    }

    @Test
    void shouldForwardNothingWhenMemoryBufferIsEmpty() {
        completeCountedTagCatchUp();

        scheduler.punctuate(store);

        verify(ctx, never()).forward(any());
        // the hint is still persisted on every punctuation
        verify(store).put(any(MetricsHintModel.class));
    }

    @Test
    void shouldForwardCountedTagAsRepartitionTimerWithTenantAndAttributes() {
        completeCountedTagCatchUp();
        when(config.getCoreCmdTopicName()).thenReturn(CORE_CMD_TOPIC);

        countedTags.put(countedTag("my-attribute", 42));

        scheduler.punctuate(store);

        verify(ctx).forward(recordCaptor.capture());
        Record<String, CommandProcessorOutput> record = recordCaptor.getValue();

        assertThat(record.key()).isEqualTo("my-attribute");

        CommandProcessorOutput cpo = record.value();
        assertThat(cpo.topic).isEqualTo(CORE_CMD_TOPIC);
        assertThat(cpo.payload).isInstanceOf(LHTimer.class);

        LHTimer timer = (LHTimer) cpo.payload;
        assertThat(timer.isRepartition()).isTrue();
        assertThat(timer.getTopic()).isEqualTo(CORE_CMD_TOPIC);
        assertThat(timer.getTenantId().getId()).isEqualTo(TENANT_ID);

        assertThat(HeadersUtil.tenantIdFromMetadata(record.headers()).getId()).isEqualTo(TENANT_ID);

        assertForwardedCountedTag(record, "my-attribute", 42);
    }

    /**
     * Runs a single punctuation against an empty store so the one-shot counted-tag replay is out of
     * the way, then clears the resulting mock interactions so each test can assert only the
     * memory-drain behavior.
     */
    private void completeCountedTagCatchUp() {
        scheduler.punctuate(store);
        clearInvocations(ctx, store);
    }

    private PartitionCountedTagModel countedTag(String attributeString, long count) {
        PartitionCountedTagModel tag = new PartitionCountedTagModel(new TenantIdModel(TENANT_ID), attributeString);
        for (long i = 0; i < count; i++) {
            tag.increment();
        }
        return tag;
    }

    private void assertForwardedCountedTag(
            Record<String, CommandProcessorOutput> record, String expectedAttribute, long expectedCount) {
        assertThat(record.key()).isEqualTo(expectedAttribute);
        LHTimer timer = (LHTimer) record.value().payload;
        try {
            Command command = Command.parseFrom(timer.getPayload());
            assertThat(command.getUpdateCountedTag().getAttributeString()).isEqualTo(expectedAttribute);
            assertThat(command.getUpdateCountedTag().getCount()).isEqualTo(expectedCount);
        } catch (InvalidProtocolBufferException e) {
            throw new RuntimeException(e);
        }
    }
}
