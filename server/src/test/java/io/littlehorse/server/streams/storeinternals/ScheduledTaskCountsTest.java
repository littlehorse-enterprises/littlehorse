package io.littlehorse.server.streams.storeinternals;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.littlehorse.TestUtil;
import io.littlehorse.common.exceptions.LHApiException;
import io.littlehorse.common.model.CountedTagModel;
import io.littlehorse.common.model.getable.core.taskrun.TaskRunModel;
import io.littlehorse.common.model.getable.objectId.TaskDefIdModel;
import io.littlehorse.common.model.getable.objectId.TaskRunIdModel;
import io.littlehorse.common.model.getable.objectId.TenantIdModel;
import io.littlehorse.common.model.getable.objectId.WfRunIdModel;
import io.littlehorse.common.proto.StoreableType;
import io.littlehorse.common.util.LHUtil;
import io.littlehorse.sdk.common.proto.TaskStatus;
import io.littlehorse.server.streams.ServerTopology;
import io.littlehorse.server.streams.store.StoredGetable;
import io.littlehorse.server.streams.stores.TenantScopedStore;
import io.littlehorse.server.streams.topology.core.BackgroundContext;
import io.littlehorse.server.streams.topology.core.CommandProcessorOutput;
import java.util.List;
import org.apache.kafka.common.utils.Bytes;
import org.apache.kafka.streams.processor.api.MockProcessorContext;
import org.apache.kafka.streams.state.KeyValueStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ScheduledTaskCountsTest {
    private static final TenantIdModel TENANT = new TenantIdModel("tenant-a");
    private static final TenantIdModel OTHER_TENANT = new TenantIdModel("tenant-b");
    private static final String TASK = "task";

    private final KeyValueStore<String, Bytes> core = TestUtil.testStore(ServerTopology.CORE_STORE);
    private final ScheduledTaskCounts counts = new ScheduledTaskCounts();

    @BeforeEach
    void initStore() {
        var context = new MockProcessorContext<String, CommandProcessorOutput>();
        core.init(context.getStateStoreContext(), core);
    }

    @AfterEach
    void closeStore() {
        core.close();
    }

    @Test
    void shouldRebuildOnAssignmentFromTaskRunsInsteadOfRestoredAggregates() {
        seedLegacyCount(TENANT, -25);
        seedLegacyCount(OTHER_TENANT, 20);
        var first = taskRun("first");
        put(TENANT, first);
        var partition = counts.assign(0);
        assertThatThrownBy(() -> counts.get(0, core, TENANT, TASK)).isInstanceOf(LHApiException.class);

        rebuild(partition);
        assertThat(counts.get(0, core, TENANT, TASK)).isEqualTo(1);
        assertThat(counts.get(0, core, OTHER_TENANT, TASK)).isZero();

        counts.revoke(0, partition);
        first.getLatestAttempt().setStatus(TaskStatus.TASK_RUNNING);
        put(TENANT, first); // An old owner writes without maintaining the new counts.
        put(OTHER_TENANT, taskRun("second"));
        var reassigned = counts.assign(0);
        assertThatThrownBy(() -> counts.get(0, core, TENANT, TASK)).isInstanceOf(LHApiException.class);
        rebuild(reassigned);
        assertThat(counts.get(0, core, TENANT, TASK)).isZero();
        assertThat(counts.get(0, core, OTHER_TENANT, TASK)).isEqualTo(1);
    }

    @Test
    void shouldCountLiveChangesExactlyOnceWhileRebuilding() {
        var taskA = taskRun("run-a");
        var taskB = taskRun("run-b");
        put(TENANT, taskA);
        var partition = counts.assign(0);
        partition.rebuild(core, 1);

        var previousA = taskA.toProto().build();
        taskA.getLatestAttempt().setStatus(TaskStatus.TASK_RUNNING);
        partition.update(core, TENANT, taskA.getId(), previousA, taskA);
        put(TENANT, taskA);
        partition.update(core, TENANT, taskB.getId(), null, taskB);
        put(TENANT, taskB);

        rebuild(partition);
        assertThat(counts.get(0, core, TENANT, TASK)).isEqualTo(1);
        partition.update(core, TENANT, taskB.getId(), taskB.toProto().build(), null);
        tenantStore(TENANT).delete(taskB.getId().getStoreableKey(), StoreableType.STORED_GETABLE);
        assertThat(counts.get(0, core, TENANT, TASK)).isZero();
    }

    @Test
    void shouldCountLegacyTaskRunsWithoutDoubleCountingGroupedCopies() {
        var legacyOnly = taskRun("legacy");
        var grouped = taskRun("grouped");
        for (TaskRunModel task : List.of(legacyOnly, grouped)) {
            var stored = new StoredGetable<>(task);
            String legacyKey = LHUtil.toLegacyFormat(TENANT + "/" + stored.getFullStoreKey());
            core.put(legacyKey, Bytes.wrap(stored.toBytes()));
        }
        put(TENANT, grouped);
        var partition = counts.assign(0);
        rebuild(partition);
        assertThat(counts.get(0, core, TENANT, TASK)).isEqualTo(2);

        partition.update(core, TENANT, legacyOnly.getId(), legacyOnly.toProto().build(), null);
        assertThat(counts.get(0, core, TENANT, TASK)).isEqualTo(1);
    }

    private void rebuild(ScheduledTaskCounts.Partition partition) {
        for (int attempt = 0; attempt < 10; attempt++) {
            if (partition.rebuild(core)) return;
        }
        throw new AssertionError("Scheduled task count rebuild did not finish");
    }

    private void seedLegacyCount(TenantIdModel tenant, long value) {
        var tag = new CountedTagModel("11/__scheduled_TASK\\_SCHEDULED__taskDefName_" + TASK);
        tag.increment(value);
        tenantStore(tenant).put(tag);
    }

    private TaskRunModel taskRun(String id) {
        return TestUtil.taskRun(new TaskRunIdModel(new WfRunIdModel(id), "task-run"), new TaskDefIdModel(TASK));
    }

    private void put(TenantIdModel tenant, TaskRunModel taskRun) {
        tenantStore(tenant).put(new StoredGetable<>(taskRun));
    }

    private TenantScopedStore tenantStore(TenantIdModel tenant) {
        return TenantScopedStore.newInstance(core, tenant, new BackgroundContext());
    }
}
