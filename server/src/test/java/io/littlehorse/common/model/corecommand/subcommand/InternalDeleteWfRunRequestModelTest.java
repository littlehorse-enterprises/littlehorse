package io.littlehorse.common.model.corecommand.subcommand;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.google.protobuf.Empty;
import io.littlehorse.TestUtil;
import io.littlehorse.common.model.getable.core.wfrun.WfRunModel;
import io.littlehorse.common.model.getable.objectId.NodeRunIdModel;
import io.littlehorse.common.model.getable.objectId.TaskRunIdModel;
import io.littlehorse.common.model.getable.objectId.WfRunIdModel;
import io.littlehorse.common.proto.TaskClaimEventPb;
import io.littlehorse.common.util.LHUtil;
import io.littlehorse.sdk.common.config.LHConfig;
import io.littlehorse.sdk.common.proto.LHStatus;
import io.littlehorse.sdk.common.proto.PollTaskResponse;
import io.littlehorse.sdk.common.proto.PutWfSpecRequest;
import io.littlehorse.sdk.common.proto.ReportTaskRun;
import io.littlehorse.sdk.common.proto.RescueThreadRunRequest;
import io.littlehorse.sdk.common.proto.RunWfRequest;
import io.littlehorse.sdk.common.proto.TaskStatus;
import io.littlehorse.sdk.common.proto.WfRun;
import io.littlehorse.sdk.common.proto.WfRunId;
import io.littlehorse.sdk.common.proto.WfSpec;
import io.littlehorse.sdk.common.proto.WorkflowRetentionPolicy;
import io.littlehorse.sdk.wfsdk.Workflow;
import io.littlehorse.server.AbstractCommandProcessorTest;
import java.util.Date;
import java.util.UUID;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class InternalDeleteWfRunRequestModelTest extends AbstractCommandProcessorTest {

    private final String runId = UUID.randomUUID().toString();
    private final WfRunIdModel wfRunId = new WfRunIdModel(runId);

    @BeforeEach
    void registerTaskDefinition() {
        seedMetadata(TestUtil.taskDef("greet"));
        when(config.getMaxDeletesPerCommand()).thenReturn(100);
    }

    @Test
    void retentionTimerKeepsRescuedWfRun() {
        ForwardedCommand staleTimer = failWfRunWithRetention();
        rescue();

        executeForwardedCommand(staleTimer);

        assertThat(readGetable(wfRunId).getStatus()).isEqualTo(LHStatus.RUNNING);
    }

    @Test
    void retentionFollowsTheLatestTermination() {
        ForwardedCommand staleTimer = failWfRunWithRetention();
        Date firstEndTime = new Date();
        rescue();
        Awaitility.await().until(() -> new Date().after(firstEndTime));
        ForwardedCommand latestTimer = failCurrentTask();

        executeForwardedCommand(staleTimer);
        assertThat(readGetable(wfRunId).getStatus()).isEqualTo(LHStatus.ERROR);

        executeForwardedCommand(latestTimer);
        assertThat((WfRunModel) readGetable(wfRunId)).isNull();
    }

    @Test
    void resumedCleanupKeepsWfRunRescuedBetweenBatches() {
        when(config.getMaxDeletesPerCommand()).thenReturn(1);
        ForwardedCommand timer = failWfRunWithRetention();
        executeForwardedCommand(timer);
        ForwardedCommand resumed = forwardedDelete();
        rescue();
        when(config.getMaxDeletesPerCommand()).thenReturn(100);

        executeForwardedCommand(resumed);

        assertThat(readGetable(wfRunId).getStatus()).isEqualTo(LHStatus.RUNNING);
    }

    @Test
    void resumedCleanupDeletesTerminatedWfRun() {
        when(config.getMaxDeletesPerCommand()).thenReturn(1);
        ForwardedCommand next = failWfRunWithRetention();

        for (int batch = 0; batch < 10 && readGetable(wfRunId) != null; batch++) {
            executeForwardedCommand(next);
            if (readGetable(wfRunId) != null) next = forwardedDelete();
        }

        assertThat((WfRunModel) readGetable(wfRunId)).isNull();
    }

    private ForwardedCommand failWfRunWithRetention() {
        PutWfSpecRequest definition = Workflow.newWorkflow(
                        "retention", thread -> thread.execute("greet"), new LHConfig())
                .withRetentionPolicy(WorkflowRetentionPolicy.newBuilder()
                        .setSecondsAfterWfTermination(60)
                        .build())
                .compileWorkflow();
        WfSpec spec = executeMetadata(command -> command.setPutWfSpec(definition), WfSpec.class);
        RunWfRequest request = RunWfRequest.newBuilder()
                .setId(runId)
                .setWfSpecName(spec.getId().getName())
                .build();
        execute(runId, command -> command.setRunWf(request), WfRun.class);
        return failCurrentTask();
    }

    private ForwardedCommand failCurrentTask() {
        int position = readGetable(wfRunId).toProto().getThreadRuns(0).getCurrentNodePosition();
        TaskRunIdModel taskRunId = readGetable(new NodeRunIdModel(wfRunId, 0, position))
                .getTaskRun()
                .getTaskRunId();
        TaskClaimEventPb claim = TaskClaimEventPb.newBuilder()
                .setTaskRunId(taskRunId.toProto())
                .setTaskWorkerId("test-worker")
                .setTaskWorkerVersion("test-version")
                .setTime(LHUtil.fromDate(Date.from(commandTime)))
                .build();
        execute(
                taskRunId.getPartitionKey().orElseThrow(),
                command -> command.setTaskClaimEvent(claim),
                PollTaskResponse.class);
        ReportTaskRun report = ReportTaskRun.newBuilder()
                .setTaskRunId(taskRunId.toProto())
                .setAttemptNumber(0)
                .setTime(LHUtil.fromDate(Date.from(commandTime)))
                .setStatus(TaskStatus.TASK_FAILED)
                .build();
        execute(runId, command -> command.setReportTaskRun(report), Empty.class);
        assertThat(readGetable(wfRunId).getStatus()).isEqualTo(LHStatus.ERROR);
        return forwardedDelete();
    }

    private ForwardedCommand forwardedDelete() {
        return forwardedCommands().stream()
                .filter(forwarded -> forwarded.command().hasDeleteWfRun())
                .findFirst()
                .orElseThrow();
    }

    private void rescue() {
        RescueThreadRunRequest request = RescueThreadRunRequest.newBuilder()
                .setWfRunId(WfRunId.newBuilder().setId(runId))
                .setThreadRunNumber(0)
                .build();
        execute(runId, command -> command.setRescueThreadRun(request), WfRun.class);
        assertThat(readGetable(wfRunId).getStatus()).isEqualTo(LHStatus.RUNNING);
    }
}
