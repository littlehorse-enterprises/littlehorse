package io.littlehorse.server;

import static org.assertj.core.api.Assertions.assertThat;

import io.littlehorse.TestUtil;
import io.littlehorse.common.model.CountedTagModel;
import io.littlehorse.common.proto.Command;
import io.littlehorse.sdk.common.proto.TaskStatus;
import io.littlehorse.server.streams.ServerTopology;
import io.littlehorse.server.streams.stores.TenantScopedStore;
import java.util.Map;
import org.apache.kafka.common.utils.Bytes;
import org.apache.kafka.streams.state.KeyValueStore;
import org.junit.jupiter.api.TestTemplate;

class ScheduledTaskCountProcessorTest extends AbstractWorkflowExecutionTest {
    private static final String TASK = "test-count-scheduled-task";

    @TestTemplate
    void shouldCountTimerScheduledTaskAfterAnotherTaskIsClaimed() {
        seedMetadata(TestUtil.taskDef(TASK));
        var taskA = startWorkflow(workflow -> workflow.execute(TASK), Map.of());
        KeyValueStore<String, Bytes> core = streamsContext.getStateStore(ServerTopology.CORE_STORE);
        var tenantStore = TenantScopedStore.newInstance(core, tenantId, readContext());
        var legacy = new CountedTagModel("11/__scheduled_TASK\\_SCHEDULED__taskDefName_" + TASK);
        legacy.increment(-25);
        tenantStore.put(legacy);
        int partition = streamsContext.taskId().partition();
        streamsContext.scheduledPunctuators().getFirst().getPunctuator().punctuate(System.currentTimeMillis());

        assertThat(server.scheduledTaskCounts().get(partition, core, tenantId, TASK))
                .isEqualTo(1);

        var taskB = startWorkflow(
                workflow -> {
                    workflow.sleepSeconds(1);
                    workflow.execute(TASK);
                },
                Map.of());
        var wakeUp = forwardedCommands().stream()
                .filter(forward -> forward.command().getCommandCase() == Command.CommandCase.SLEEP_NODE_MATURED)
                .findFirst()
                .orElseThrow();
        assertThat(claimTask(currentTask(taskA)).hasResult()).isTrue();
        executeTimerCommand(wakeUp);
        assertThat(currentTask(taskB).getStatus()).isEqualTo(TaskStatus.TASK_SCHEDULED);
        assertThat(server.scheduledTaskCounts().get(partition, core, tenantId, TASK))
                .isEqualTo(1);

        assertThat(claimTask(currentTask(taskB)).hasResult()).isTrue();
        assertThat(server.scheduledTaskCounts().get(partition, core, tenantId, TASK))
                .isZero();
    }
}
