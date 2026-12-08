package io.littlehorse.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.google.protobuf.Empty;
import io.littlehorse.TestUtil;
import io.littlehorse.common.model.ScheduledTaskModel;
import io.littlehorse.common.model.getable.core.taskrun.TaskRunModel;
import io.littlehorse.common.model.getable.objectId.NodeRunIdModel;
import io.littlehorse.common.model.getable.objectId.TaskRunIdModel;
import io.littlehorse.common.model.getable.objectId.WfRunIdModel;
import io.littlehorse.common.proto.InternalDeleteWfRunRequest;
import io.littlehorse.common.proto.StoreableType;
import io.littlehorse.common.util.LHUtil;
import io.littlehorse.sdk.common.config.LHConfig;
import io.littlehorse.sdk.common.proto.RunWfRequest;
import io.littlehorse.sdk.common.proto.TaskStatus;
import io.littlehorse.sdk.common.proto.WfRun;
import io.littlehorse.sdk.common.proto.WfSpec;
import io.littlehorse.sdk.wfsdk.ThreadFunc;
import io.littlehorse.sdk.wfsdk.Workflow;
import io.littlehorse.server.streams.ServerTopology;
import io.littlehorse.server.streams.store.StoredGetable;
import io.littlehorse.server.streams.stores.TenantScopedStore;
import java.util.Map;
import org.apache.kafka.common.utils.Bytes;
import org.apache.kafka.streams.state.KeyValueStore;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class WfRunTaskCleanupTest extends AbstractCommandProcessorTest {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void deletesTaskAndScheduleEvenWhenSourceNodeIsMissing(boolean removeSource) {
        when(config.getMaxDeletesPerCommand()).thenReturn(1);
        seedMetadata(TestUtil.taskDef("cleanup-task"));
        register("cleanup-child", wf -> wf.execute("cleanup-task"));
        register("cleanup-parent", wf -> {
            wf.runWf("cleanup-child", Map.of());
            wf.runWf("cleanup-child", Map.of());
        });

        WfRunIdModel parent = new WfRunIdModel("cleanup-root");
        execute(
                parent.getId(),
                command -> command.setRunWf(
                        RunWfRequest.newBuilder().setId(parent.getId()).setWfSpecName("cleanup-parent")),
                WfRun.class);
        WfRunIdModel child = childAt(parent, 1);
        WfRunIdModel sibling = childAt(parent, 2);
        NodeRunIdModel source = new NodeRunIdModel(child, 0, 1);
        TaskRunModel task = readGetable(readGetable(source).getTaskRun().getTaskRunId());
        TaskRunModel siblingTask =
                readGetable(readGetable(new NodeRunIdModel(sibling, 0, 1)).getTaskRun().getTaskRunId());
        assertThat(task.getStatus()).isEqualTo(TaskStatus.TASK_SCHEDULED);

        KeyValueStore<String, Bytes> nativeStore = streamsContext.getStateStore(ServerTopology.CORE_STORE);
        TenantScopedStore store = TenantScopedStore.newInstance(nativeStore, tenantId, readContext());
        String scheduleKey = ScheduledTaskModel.getScheduledTaskKey(task);
        String legacyScheduleKey = ScheduledTaskModel.getLegacyKey(task);
        ScheduledTaskModel schedule = store.get(scheduleKey, ScheduledTaskModel.class);
        assertThat(schedule).isNotNull();
        TaskRunIdModel otherTaskId = new TaskRunIdModel(child, "legacy-task-id");
        if (removeSource) {
            store.delete(source.getStoreableKey(), StoreableType.STORED_GETABLE);
            String groupedTaskKey =
                    tenantId + "/" + StoreableType.STORED_GETABLE.getNumber() + "/" + task.getId().getStoreableKey();
            nativeStore.put(LHUtil.toLegacyFormat(groupedTaskKey), nativeStore.get(groupedTaskKey));
            nativeStore.delete(groupedTaskKey);
            nativeStore.put(
                    tenantId + "/" + StoreableType.SCHEDULED_TASK.getNumber() + "/" + legacyScheduleKey,
                    Bytes.wrap(schedule.toBytes()));

            TaskRunModel otherTask = readGetable(task.getId());
            otherTask.setId(otherTaskId);
            store.put(new StoredGetable<>(otherTask));
            schedule.setTaskRunId(otherTaskId);
            store.put(schedule);
        }

        execute(
                parent.getId(),
                command -> command.setDeleteWfRun(
                        InternalDeleteWfRunRequest.newBuilder().setId(child.toProto())),
                Empty.class);
        assertThat(readGetable(child)).isNotNull();
        for (int i = 0; readGetable(child) != null && i < 10; i++) {
            boolean otherTaskStillPresent = removeSource && readGetable(task.getId()) != null;
            assertThat(forwardedCommands()).hasSize(1);
            executeForwardedCommand(forwardedCommands().getFirst());
            if (otherTaskStillPresent) {
                assertThat(readGetable(otherTaskId)).isNotNull();
            }
        }

        assertThat(readGetable(child)).isNull();
        assertThat(readGetable(task.getId())).isNull();
        assertThat(store.get(scheduleKey, ScheduledTaskModel.class)).isNull();
        assertThat(store.get(legacyScheduleKey, ScheduledTaskModel.class)).isNull();
        if (removeSource) {
            assertThat(readGetable(otherTaskId)).isNull();
            assertThat(store.get(schedule.getStoreKey(), ScheduledTaskModel.class)).isNull();
        }
        assertThat(readGetable(siblingTask.getId()).getStatus()).isEqualTo(TaskStatus.TASK_SCHEDULED);
        assertThat(store.get(ScheduledTaskModel.getScheduledTaskKey(siblingTask), ScheduledTaskModel.class))
                .isNotNull();
    }

    private WfRunIdModel childAt(WfRunIdModel parent, int position) {
        return new WfRunIdModel(
                readGetable(new NodeRunIdModel(parent, 0, position))
                        .toProto().getRunChildWf().getChildWfRunId().getId(),
                parent);
    }

    private void register(String name, ThreadFunc thread) {
        executeMetadata(
                command -> command.setPutWfSpec(Workflow.newWorkflow(name, thread, new LHConfig()).compileWorkflow()),
                WfSpec.class);
    }
}
