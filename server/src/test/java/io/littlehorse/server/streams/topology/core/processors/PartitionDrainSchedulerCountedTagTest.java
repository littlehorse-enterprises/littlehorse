package io.littlehorse.server.streams.topology.core.processors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.protobuf.InvalidProtocolBufferException;
import io.littlehorse.common.LHServerConfig;
import io.littlehorse.common.model.CountedTagModel;
import io.littlehorse.common.model.LHTimer;
import io.littlehorse.common.model.PartitionCountedTagModel;
import io.littlehorse.common.model.corecommand.subcommand.UpdateCountedTagModel;
import io.littlehorse.common.model.getable.objectId.TenantIdModel;
import io.littlehorse.common.proto.Command;
import io.littlehorse.common.proto.GetableClassEnum;
import io.littlehorse.common.proto.TagStorageType;
import io.littlehorse.sdk.common.proto.TaskStatus;
import io.littlehorse.server.streams.ServerTopology;
import io.littlehorse.server.streams.store.InMemoryKeyValueIterator;
import io.littlehorse.server.streams.store.LHKeyValueIterator;
import io.littlehorse.server.streams.storeinternals.MetricsHintModel;
import io.littlehorse.server.streams.storeinternals.TagStorageManager;
import io.littlehorse.server.streams.storeinternals.index.Attribute;
import io.littlehorse.server.streams.storeinternals.index.Tag;
import io.littlehorse.server.streams.storeinternals.index.TagsCache;
import io.littlehorse.server.streams.stores.ClusterScopedStore;
import io.littlehorse.server.streams.stores.PartitionLocalBuffer;
import io.littlehorse.server.streams.stores.TenantScopedStore;
import io.littlehorse.server.streams.topology.core.BackgroundContext;
import io.littlehorse.server.streams.topology.core.CommandProcessorOutput;
import io.littlehorse.server.streams.topology.core.CoreProcessorContext;
import io.littlehorse.server.streams.topology.core.ExecutionContext;
import io.littlehorse.server.streams.util.HeadersUtil;
import java.util.ArrayList;
import java.util.List;
import org.apache.kafka.common.serialization.Serdes;
import org.apache.kafka.common.utils.Bytes;
import org.apache.kafka.streams.KeyValue;
import org.apache.kafka.streams.processor.api.MockProcessorContext;
import org.apache.kafka.streams.processor.api.ProcessorContext;
import org.apache.kafka.streams.processor.api.Record;
import org.apache.kafka.streams.state.KeyValueStore;
import org.apache.kafka.streams.state.Stores;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
public class PartitionDrainSchedulerCountedTagTest {

    private static final String CORE_CMD_TOPIC = "core-cmd-topic";
    private static final String TENANT_ID = "my-tenant";

    @Mock
    private LHServerConfig config;

    @Mock
    private ProcessorContext<String, CommandProcessorOutput> ctx;

    @Mock
    private ClusterScopedStore store;

    private final ExecutionContext executionContext = Mockito.mock(ExecutionContext.class, Answers.RETURNS_DEEP_STUBS);

    @Captor
    private ArgumentCaptor<Record<String, CommandProcessorOutput>> recordCaptor;

    private final PartitionLocalBuffer<io.littlehorse.common.model.PartitionMetricWindowModel> metricWindows =
            new PartitionLocalBuffer<>();
    private final PartitionLocalBuffer<PartitionCountedTagModel> countedTags = new PartitionLocalBuffer<>();

    private PartitionDrainScheduler scheduler;

    @BeforeEach
    void setup() {
        // The historical metric-window replay now runs in PartitionMetricsCatchUpJob, off the
        // Streams thread. These tests exercise the Streams-thread half, so treat it as done.
        scheduler = new PartitionDrainScheduler(metricWindows, countedTags, config, ctx, () -> true);
    }

    @Test
    void shouldCatchUpCountedTagsFromStoreOnFirstPunctuate() {
        when(config.getCoreCmdTopicName()).thenReturn(CORE_CMD_TOPIC);

        PartitionCountedTagModel tagA = countedTag("attr-a", 3);
        PartitionCountedTagModel tagB = countedTag("attr-b", 7);
        stubCountedTagPrefixScan(tagA, tagB);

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
        verify(store, never()).range(anyString(), anyString(), any());
    }

    @Test
    void shouldOnlyCatchUpCountedTagsOnce() {
        stubCountedTagPrefixScan();

        scheduler.punctuate(store);
        scheduler.punctuate(store);

        verify(store, times(1)).prefixScan(anyString(), eq(PartitionCountedTagModel.class));
    }

    @Test
    void shouldNotWriteTheHintWhileTheCatchUpJobIsStillRunning() {
        PartitionDrainScheduler notCaughtUp =
                new PartitionDrainScheduler(metricWindows, countedTags, config, ctx, () -> false);
        stubCountedTagPrefixScan();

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

    @Test
    void shouldCountTimerScheduledTaskAfterAnotherTaskIsClaimed() throws InvalidProtocolBufferException {
        when(config.getCoreCmdTopicName()).thenReturn(CORE_CMD_TOPIC);
        var output = new MockProcessorContext<String, CommandProcessorOutput>();
        var nativeStore = Stores.keyValueStoreBuilder(
                        Stores.inMemoryKeyValueStore(ServerTopology.CORE_STORE), Serdes.String(), Serdes.Bytes())
                .withLoggingDisabled()
                .build();
        nativeStore.init(output.getStateStoreContext(), nativeStore);
        try {
            var tenant = new TenantIdModel(TENANT_ID);
            var background = new BackgroundContext();
            var partitionStore = ClusterScopedStore.newInstance(nativeStore, background);
            var tenantStore = TenantScopedStore.newInstance(nativeStore, tenant, background);
            var regularContext = countedTagContext(nativeStore, tenant, countedTags);
            // The timer processor writes to the same store but has its own accumulator.
            var timerContext = countedTagContext(nativeStore, tenant, new PartitionLocalBuffer<>());
            var regularTags = new TagStorageManager(tenantStore, output, regularContext);
            var timerTags = new TagStorageManager(tenantStore, output, timerContext);
            when(regularContext.getCoreStore()).thenReturn(tenantStore);
            var drain = new PartitionDrainScheduler(metricWindows, countedTags, config, output, () -> false);
            drain.punctuate(partitionStore);

            Tag taskA = scheduledTaskTag("run-a");
            Tag taskB = scheduledTaskTag("run-b");
            String countKey = taskA.getAttributeString();

            regularTags.store(List.of(taskA), new TagsCache());
            drain.punctuate(partitionStore);
            applyCountUpdates(output, regularContext);
            long afterQueuingA =
                    tenantStore.get(countKey, CountedTagModel.class).getCount();

            regularTags.store(List.of(), new TagsCache(List.of(taskA)));
            timerTags.store(List.of(taskB), new TagsCache());
            drain.punctuate(partitionStore);
            applyCountUpdates(output, regularContext);
            long afterQueuingB =
                    tenantStore.get(countKey, CountedTagModel.class).getCount();

            regularTags.store(List.of(), new TagsCache(List.of(taskB)));
            drain.punctuate(partitionStore);
            applyCountUpdates(output, regularContext);
            long afterClaimingB =
                    tenantStore.get(countKey, CountedTagModel.class).getCount();

            assertThat(List.of(afterQueuingA, afterQueuingB, afterClaimingB)).containsExactly(1L, 1L, 0L);
        } finally {
            nativeStore.close();
        }
    }

    private CoreProcessorContext countedTagContext(
            KeyValueStore<String, Bytes> nativeStore,
            TenantIdModel tenant,
            PartitionLocalBuffer<PartitionCountedTagModel> buffer) {
        var context = mock(CoreProcessorContext.class, Answers.RETURNS_DEEP_STUBS);
        when(context.nativeCoreStore()).thenReturn(nativeStore);
        when(context.authorization().tenantId()).thenReturn(tenant);
        when(context.getCountedTagsAccumulator()).thenReturn(buffer);
        return context;
    }

    private Tag scheduledTaskTag(String runId) {
        var tag = new Tag(
                TagStorageType.COUNTED,
                GetableClassEnum.TASK_RUN,
                List.of(
                        new Attribute("scheduled", TaskStatus.TASK_SCHEDULED.toString()),
                        new Attribute("taskDefName", "test-task")));
        tag.setDescribedObjectId(runId);
        return tag;
    }

    private void applyCountUpdates(
            MockProcessorContext<String, CommandProcessorOutput> output, CoreProcessorContext aggregateContext)
            throws InvalidProtocolBufferException {
        for (var forwarded : output.forwarded()) {
            var timer = (LHTimer) forwarded.record().value().getPayload();
            var update = Command.parseFrom(timer.getPayload()).getUpdateCountedTag();
            new UpdateCountedTagModel(update.getAttributeString(), update.getCount()).process(aggregateContext, config);
        }
        output.resetForwards();
    }

    /**
     * Runs a single punctuation against an empty store so the one-shot counted-tag replay is out of
     * the way, then clears the resulting mock interactions so each test can assert only the
     * memory-drain behavior.
     */
    private void completeCountedTagCatchUp() {
        stubCountedTagPrefixScan();
        scheduler.punctuate(store);
        clearInvocations(ctx, store);
    }

    private void stubCountedTagPrefixScan(PartitionCountedTagModel... tags) {
        // Build the iterator mock before stubbing prefixScan to avoid nested/unfinished stubbing.
        LHKeyValueIterator<PartitionCountedTagModel> iterator = iteratorOf(tags);
        when(store.prefixScan(anyString(), eq(PartitionCountedTagModel.class))).thenReturn(iterator);
    }

    private PartitionCountedTagModel countedTag(String attributeString, long count) {
        PartitionCountedTagModel tag = new PartitionCountedTagModel(new TenantIdModel(TENANT_ID), attributeString);
        for (long i = 0; i < count; i++) {
            tag.increment();
        }
        return tag;
    }

    private LHKeyValueIterator<PartitionCountedTagModel> iteratorOf(PartitionCountedTagModel... tags) {
        List<KeyValue<String, Bytes>> entries = new ArrayList<>();
        for (PartitionCountedTagModel tag : tags) {
            entries.add(new KeyValue<>(tag.getFullStoreKey(), Bytes.wrap(tag.toBytes())));
        }
        return new LHKeyValueIterator<>(
                new InMemoryKeyValueIterator(entries), PartitionCountedTagModel.class, executionContext);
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
