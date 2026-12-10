package e2e;

import static org.assertj.core.api.Assertions.assertThat;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.littlehorse.sdk.common.config.LHConfig;
import io.littlehorse.sdk.common.proto.CountTaskRunRequest;
import io.littlehorse.sdk.common.proto.LittleHorseGrpc.LittleHorseBlockingStub;
import io.littlehorse.sdk.common.proto.PutTaskDefRequest;
import io.littlehorse.sdk.common.proto.RunWfRequest;
import io.littlehorse.sdk.common.proto.TaskStatus;
import io.littlehorse.sdk.wfsdk.Workflow;
import io.littlehorse.test.LHTest;
import java.time.Duration;
import java.util.UUID;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;

@LHTest
public class CountTaskRunTest {

    private LittleHorseBlockingStub client;
    private LHConfig config;

    @Test
    void countsTasksScheduledByNormalCommandsAndTimers() {
        String taskDefName = "count-task-run-" + UUID.randomUUID();
        String immediateWorkflow = taskDefName + "-immediate";
        String delayedWorkflow = taskDefName + "-delayed";
        client.putTaskDef(PutTaskDefRequest.newBuilder().setName(taskDefName).build());
        client.putWfSpec(Workflow.newWorkflow(immediateWorkflow, thread -> thread.execute(taskDefName), config)
                .compileWorkflow());
        client.putWfSpec(Workflow.newWorkflow(
                        delayedWorkflow,
                        thread -> {
                            thread.sleepSeconds(1);
                            thread.execute(taskDefName);
                        },
                        config)
                .compileWorkflow());

        // No worker claims these tasks, so both must remain in the queue.
        client.runWf(RunWfRequest.newBuilder().setWfSpecName(immediateWorkflow).build());
        client.runWf(RunWfRequest.newBuilder().setWfSpecName(delayedWorkflow).build());

        CountTaskRunRequest count = CountTaskRunRequest.newBuilder()
                .setTaskDefName(taskDefName)
                .setStatus(TaskStatus.TASK_SCHEDULED)
                .build();
        Awaitility.await()
                .atMost(Duration.ofSeconds(15))
                .pollInterval(Duration.ofMillis(100))
                .ignoreExceptionsMatching(exception -> exception instanceof StatusRuntimeException grpc
                        && grpc.getStatus().getCode() == Status.Code.UNAVAILABLE)
                .untilAsserted(
                        () -> assertThat(client.countTaskRun(count).getValue()).isEqualTo(2));
    }
}
