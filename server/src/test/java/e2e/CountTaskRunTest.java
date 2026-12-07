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
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;

@LHTest
class CountTaskRunTest {
    private static final String TASK = "count-scheduled-task";
    private static final String WORKFLOW = "count-timer-scheduled-task";

    private LittleHorseBlockingStub client;

    @Test
    void shouldCountTasksScheduledByTimersAcrossPartitions() {
        client.putTaskDef(PutTaskDefRequest.newBuilder().setName(TASK).build());
        var workflow = Workflow.newWorkflow(
                WORKFLOW,
                thread -> {
                    thread.sleepSeconds(1);
                    thread.execute(TASK);
                },
                new LHConfig());
        client.putWfSpec(workflow.compileWorkflow());
        var request = CountTaskRunRequest.newBuilder()
                .setTaskDefName(TASK)
                .setStatus(TaskStatus.TASK_SCHEDULED)
                .build();
        assertCount(request, 0);

        client.runWf(RunWfRequest.newBuilder()
                .setWfSpecName(WORKFLOW)
                .setId("count-a")
                .build());
        client.runWf(RunWfRequest.newBuilder()
                .setWfSpecName(WORKFLOW)
                .setId("count-b")
                .build());

        assertCount(request, 2);
    }

    private void assertCount(CountTaskRunRequest request, long expected) {
        Awaitility.await()
                .atMost(Duration.ofSeconds(15))
                .ignoreExceptionsMatching(error -> error instanceof StatusRuntimeException grpc
                        && grpc.getStatus().getCode() == Status.Code.UNAVAILABLE)
                .untilAsserted(() ->
                        assertThat(client.countTaskRun(request).getValue()).isEqualTo(expected));
    }
}
