package e2e;

import static io.littlehorse.sdk.common.proto.LHStatus.*;
import static org.assertj.core.api.Assertions.*;

import io.littlehorse.sdk.common.config.LHConfig;
import io.littlehorse.sdk.common.exception.LHTaskException;
import io.littlehorse.sdk.common.proto.Comparator;
import io.littlehorse.sdk.common.proto.LHStatus;
import io.littlehorse.sdk.common.proto.NodeRun;
import io.littlehorse.sdk.common.proto.TaskStatus;
import io.littlehorse.sdk.common.proto.VariableMutationType;
import io.littlehorse.sdk.common.proto.VariableType;
import io.littlehorse.sdk.common.proto.WaitForThreadsRun;
import io.littlehorse.sdk.wfsdk.NodeOutput;
import io.littlehorse.sdk.wfsdk.SpawnedThread;
import io.littlehorse.sdk.wfsdk.SpawnedThreads;
import io.littlehorse.sdk.wfsdk.TaskNodeOutput;
import io.littlehorse.sdk.wfsdk.ThreadFunc;
import io.littlehorse.sdk.wfsdk.WaitForThreadsNodeOutput;
import io.littlehorse.sdk.wfsdk.WfRunVariable;
import io.littlehorse.sdk.wfsdk.Workflow;
import io.littlehorse.sdk.worker.LHTaskMethod;
import io.littlehorse.test.LHTest;
import io.littlehorse.test.LHWorkflow;
import io.littlehorse.test.WorkflowVerifier;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import lombok.AllArgsConstructor;
import org.junit.jupiter.api.Test;

@LHTest(
        externalEventNames = {
            "person-1-approves",
            "person-2-approves",
            "person-3-approves",
            "thread-1-event",
            "thread-2-event"
        })
public class WaitForThreadsTest {

    private WorkflowVerifier workflowVerifier;

    @LHWorkflow("wait-for-threads-with-exception-handler")
    private Workflow waitForThreadsWithExceptionHandlerWorkflow;

    @LHWorkflow("simple-wait-for-threads-workflow")
    private Workflow simpleWaitForThreadsWorkflow;

    @LHWorkflow("wait-for-threads-without-exception-handler")
    private Workflow waitForThreadsWithoutExceptionHandlerWorkflow;

    @LHWorkflow("wait-for-threads-child-handler-fails")
    private Workflow childHandlerFailsWorkflow;

    @LHWorkflow("wait-for-threads-per-child-handler-fails")
    private Workflow perChildHandlerFailsWorkflow;

    @LHWorkflow("wait-for-threads-handler-rewaits-failed-child")
    private Workflow handlerRewaitsFailedChildWorkflow;

    private static final ThreadFunc CHILD_WITH_FAILING_HANDLER = childThread -> {
        TaskNodeOutput work = childThread.execute("throw-original-exception");
        childThread.handleException(work, "original-exception", handler -> handler.fail("handler-exception", ""));
    };

    @Test
    void shouldExecuteSimpleWorkflowSuccessfully() {
        int entrypointThreadNumber = 0;
        int event1ThreadNumber = 1;
        Map<String, Integer> event1 = Map.of("myInt", 5);
        Map<String, Integer> event2 = Map.of("myInt", 10);
        Consumer<NodeRun> verifyWaitForThreadNodeBeforeFirstExternalEvent = nodeRun -> {
            WaitForThreadsRun waitForThreadsRun = nodeRun.getWaitForThreads();
            assertThat(waitForThreadsRun.getThreadsCount()).isEqualTo(2);
            assertThat(waitForThreadsRun.getThreads(0).getThreadRunNumber()).isEqualTo(1);
            assertThat(waitForThreadsRun.getThreads(1).getThreadRunNumber()).isEqualTo(2);
        };
        Consumer<NodeRun> verifyWaitForThreadNodeAfterFirstExternalEvent = nodeRun -> {
            WaitForThreadsRun waitForThreadsRun = nodeRun.getWaitForThreads();
            assertThat(waitForThreadsRun.getThreads(0).getThreadRunNumber()).isEqualTo(1);
            assertThat(waitForThreadsRun.getThreads(1).getThreadRunNumber()).isEqualTo(2);
            assertThat(waitForThreadsRun.getThreads(0).getThreadStatus()).isEqualTo(COMPLETED);
            assertThat(waitForThreadsRun.getThreads(1).getThreadStatus()).isEqualTo(RUNNING);
        };
        workflowVerifier
                .prepareRun(simpleWaitForThreadsWorkflow)
                .waitForStatus(RUNNING)
                .thenVerifyWfRun(wfRun -> assertThat(wfRun.getThreadRunsCount()).isEqualTo(3))
                .waitForNodeRunStatus(entrypointThreadNumber, 3, RUNNING)
                .thenVerifyNodeRun(entrypointThreadNumber, 3, verifyWaitForThreadNodeBeforeFirstExternalEvent)
                .waitForThreadRunStatus(event1ThreadNumber, RUNNING)
                .thenSendExternalEventWithContent("thread-1-event", event1)
                .waitForThreadRunStatus(event1ThreadNumber, COMPLETED)
                .waitForStatus(RUNNING)
                .waitForNodeRunStatus(entrypointThreadNumber, 3, RUNNING)
                .thenVerifyNodeRun(entrypointThreadNumber, 3, verifyWaitForThreadNodeAfterFirstExternalEvent)
                .thenSendExternalEventWithContent("thread-2-event", event2)
                .waitForStatus(COMPLETED)
                .thenVerifyNodeRun(entrypointThreadNumber, 3, nodeRun -> {
                    assertThat(nodeRun.getStatus()).isEqualTo(COMPLETED);
                    assertThat(nodeRun.getWaitForThreads().getThreads(0).getThreadStatus())
                            .isEqualTo(COMPLETED);
                    assertThat(nodeRun.getWaitForThreads().getThreads(1).getThreadStatus())
                            .isEqualTo(COMPLETED);
                })
                .start();
    }

    @Test
    void shouldFailWorkflowExecutionWhenFirstSpawnedThreadFails() {
        Map<String, String> failingEvent = Map.of("myInt", "invalidInt");
        Map<String, Integer> event2 = Map.of("myInt", 10);
        int entrypointThreadNumber = 0;
        int firstEventThreadNumber = 1;
        int secondEventThreadNumber = 2;
        workflowVerifier
                .prepareRun(simpleWaitForThreadsWorkflow)
                .waitForStatus(RUNNING)
                .waitForThreadRunStatus(entrypointThreadNumber, RUNNING)
                .waitForThreadRunStatus(firstEventThreadNumber, RUNNING)
                .waitForThreadRunStatus(secondEventThreadNumber, RUNNING)
                .thenSendExternalEventWithContent("thread-1-event", failingEvent)
                .waitForStatus(ERROR)
                .thenSendExternalEventWithContent("thread-2-event", event2)
                .waitForThreadRunStatus(entrypointThreadNumber, ERROR)
                .waitForThreadRunStatus(firstEventThreadNumber, ERROR)
                .waitForThreadRunStatus(secondEventThreadNumber, HALTED)
                .waitForNodeRunStatus(entrypointThreadNumber, 3, ERROR)
                .waitForNodeRunStatus(firstEventThreadNumber, 2, ERROR)
                .waitForNodeRunStatus(secondEventThreadNumber, 1, HALTED)
                .thenVerifyNodeRun(firstEventThreadNumber, 2, nodeRun -> {
                    assertThat(nodeRun.getTask().hasTaskRunId()).isFalse();
                    assertThat(nodeRun.getFailuresCount()).isEqualTo(1);
                    assertThat(nodeRun.getFailures(0).getFailureName()).isEqualTo("VAR_SUB_ERROR");
                })
                .thenVerifyNodeRun(entrypointThreadNumber, 3, nodeRun -> {
                    WaitForThreadsRun waitForThreadsRun = nodeRun.getWaitForThreads();
                    assertThat(waitForThreadsRun.getThreads(0).getThreadStatus())
                            .isEqualTo(ERROR);
                    assertThat(waitForThreadsRun.getThreads(1).getThreadStatus())
                            .isEqualTo(HALTED);
                })
                .start();
    }

    @Test
    void shouldExecuteExceptionHandlerWhenChildThreadTrowsAUserDefinedException() {
        int exceptionHandlerThreadNumber = 4;
        Map<String, Object> person1DenyEvent = Map.of("approval", false);
        Map<String, Object> person2Approves = Map.of("approval", true);
        Map<String, Object> person3Approves = Map.of("approval", true);
        workflowVerifier
                .prepareRun(waitForThreadsWithExceptionHandlerWorkflow)
                .waitForStatus(LHStatus.RUNNING)
                .thenSendExternalEventWithContent("person-1-approves", person1DenyEvent)
                .waitForTaskStatus(exceptionHandlerThreadNumber, 1, TaskStatus.TASK_SUCCESS)
                .thenVerifyTaskRunResult(
                        exceptionHandlerThreadNumber, 1, variableValue -> assertThat(variableValue.getStr())
                                .isEqualTo("result"))
                .thenSendExternalEventWithContent("person-2-approves", person2Approves)
                .thenSendExternalEventWithContent("person-3-approves", person3Approves)
                .waitForStatus(COMPLETED)
                .start();
    }

    @Test
    void shouldTerminateWorkflowExecutionWhenExceptionHandlerIsNotPresent() {
        Map<String, Object> person1DenyEvent = Map.of("approval", false);
        workflowVerifier
                .prepareRun(waitForThreadsWithoutExceptionHandlerWorkflow)
                .waitForStatus(RUNNING)
                .thenSendExternalEventWithContent("person-1-approves", person1DenyEvent)
                .waitForStatus(EXCEPTION)
                .start();
    }

    @Test
    void shouldThrowFailureOfChildsFailedExceptionHandler() {
        workflowVerifier
                .prepareRun(childHandlerFailsWorkflow)
                .waitForStatus(COMPLETED)
                .start();
    }

    @Test
    void shouldThrowFailureOfFailedPerChildHandler() {
        workflowVerifier
                .prepareRun(perChildHandlerFailsWorkflow)
                .waitForStatus(COMPLETED)
                .start();
    }

    @Test
    void shouldPropagateFailureWhenHandlerWaitsAgainOnFailedChild() {
        workflowVerifier
                .prepareRun(handlerRewaitsFailedChildWorkflow)
                .waitForStatus(EXCEPTION)
                .start();
    }

    @LHWorkflow("wait-for-threads-handler-rewaits-failed-child")
    public Workflow buildHandlerRewaitsFailedChildWorkflow() {
        return Workflow.newWorkflow(
                "wait-for-threads-handler-rewaits-failed-child",
                wf -> {
                    SpawnedThread parent = wf.spawnThread(
                            thread -> {
                                SpawnedThread child = thread.spawnThread(
                                        childThread -> childThread.fail("original-exception", "child"),
                                        "child",
                                        null);
                                NodeOutput wait = thread.waitForThreads(SpawnedThreads.of(child));
                                thread.handleException(
                                        wait,
                                        "original-exception",
                                        handler -> handler.waitForThreads(SpawnedThreads.of(child)));
                            },
                            "parent",
                            null);
                    wf.waitForThreads(SpawnedThreads.of(parent));
                },
                new LHConfig());
    }

    @LHWorkflow("wait-for-threads-child-handler-fails")
    public Workflow buildChildHandlerFailsWorkflow() {
        return Workflow.newWorkflow(
                "wait-for-threads-child-handler-fails",
                thread -> {
                    SpawnedThread child = thread.spawnThread(CHILD_WITH_FAILING_HANDLER, "child", null);

                    NodeOutput wait = thread.waitForThreads(SpawnedThreads.of(child));
                    thread.handleException(wait, "handler-exception", handler -> handler.execute("exc-handler"));
                },
                new LHConfig());
    }

    @LHWorkflow("wait-for-threads-per-child-handler-fails")
    public Workflow buildPerChildHandlerFailsWorkflow() {
        return Workflow.newWorkflow(
                "wait-for-threads-per-child-handler-fails",
                thread -> {
                    SpawnedThread child = thread.spawnThread(CHILD_WITH_FAILING_HANDLER, "child", null);

                    // Only runs if matched against the child's handler failure, not its original one.
                    WaitForThreadsNodeOutput wait = thread.waitForThreads(SpawnedThreads.of(child))
                            .handleExceptionOnChild(
                                    "handler-exception", handler -> handler.fail("per-child-exception", ""));
                    thread.handleException(wait, "per-child-exception", handler -> handler.execute("exc-handler"));
                },
                new LHConfig());
    }

    @LHWorkflow("wait-for-threads-with-exception-handler")
    public Workflow buildWaitForThreadsWithExceptionHandlerWorkflow() {
        return Workflow.newWorkflow(
                "wait-for-threads-with-exception-handler",
                thread -> {
                    // Initialize variables.
                    WfRunVariable person1Approved = thread.addVariable("person-1-approved", VariableType.BOOL);
                    WfRunVariable person2Approved = thread.addVariable("person-2-approved", VariableType.BOOL);
                    WfRunVariable person3Approved = thread.addVariable("person-3-approved", VariableType.BOOL);
                    WfRunVariable allApproved = thread.addVariable("all-approved", VariableType.BOOL);

                    // Variables are initialized to NULL. Need to set to a real value.
                    thread.mutate(allApproved, VariableMutationType.ASSIGN, false);
                    thread.mutate(person1Approved, VariableMutationType.ASSIGN, false);
                    thread.mutate(person2Approved, VariableMutationType.ASSIGN, false);
                    thread.mutate(person3Approved, VariableMutationType.ASSIGN, false);

                    BiFunction<WfRunVariable, String, ThreadFunc> buildChildThread =
                            (approvalVariable, approvalName) -> {
                                return approvalThread -> {
                                    WfRunVariable jsonVariable = approvalThread.addVariable(
                                            approvalName + "-response", VariableType.JSON_OBJ);
                                    approvalThread.mutate(
                                            jsonVariable,
                                            VariableMutationType.ASSIGN,
                                            approvalThread.waitForEvent(approvalName + "-approves"));
                                    approvalThread.doIfElse(
                                            approvalThread.condition(
                                                    jsonVariable.jsonPath("$.approval"), Comparator.EQUALS, true),
                                            ifHandler -> {
                                                approvalThread.mutate(
                                                        person2Approved, VariableMutationType.ASSIGN, true);
                                            },
                                            elseHandler -> {
                                                approvalThread.fail("denied-by-user", "message here");
                                            });
                                };
                            };

                    // Wait for all users to approve the transaction
                    SpawnedThread p1Thread =
                            thread.spawnThread(buildChildThread.apply(person1Approved, "person-1"), "person-1", null);
                    SpawnedThread p2Thread =
                            thread.spawnThread(buildChildThread.apply(person2Approved, "person-2"), "person-2", null);
                    SpawnedThread p3Thread =
                            thread.spawnThread(buildChildThread.apply(person3Approved, "person-3"), "person-3", null);

                    NodeOutput nodeOutput = thread.waitForThreads(SpawnedThreads.of(p1Thread, p2Thread, p3Thread));

                    thread.handleException(nodeOutput, "denied-by-user", xnHandler -> {
                        xnHandler.execute("exc-handler");
                    });

                    // Tell the reminder workflow to stop
                    thread.mutate(allApproved, VariableMutationType.ASSIGN, true);
                },
                new LHConfig());
    }

    @LHWorkflow("wait-for-threads-without-exception-handler")
    public Workflow buildWaitForThreadsWithoutExceptionHandlerWorkflow() {
        return Workflow.newWorkflow(
                "wait-for-threads-without-exception-handler",
                thread -> {
                    // Initialize variables.
                    WfRunVariable person1Approved = thread.addVariable("person-1-approved", VariableType.BOOL);
                    WfRunVariable person2Approved = thread.addVariable("person-2-approved", VariableType.BOOL);
                    WfRunVariable person3Approved = thread.addVariable("person-3-approved", VariableType.BOOL);
                    WfRunVariable allApproved = thread.addVariable("all-approved", VariableType.BOOL);

                    // Variables are initialized to NULL. Need to set to a real value.
                    thread.mutate(allApproved, VariableMutationType.ASSIGN, false);
                    thread.mutate(person1Approved, VariableMutationType.ASSIGN, false);
                    thread.mutate(person2Approved, VariableMutationType.ASSIGN, false);
                    thread.mutate(person3Approved, VariableMutationType.ASSIGN, false);

                    BiFunction<WfRunVariable, String, ThreadFunc> buildChildThread =
                            (approvalVariable, approvalName) -> {
                                return approvalThread -> {
                                    WfRunVariable jsonVariable = approvalThread.addVariable(
                                            approvalName + "-response", VariableType.JSON_OBJ);
                                    approvalThread.mutate(
                                            jsonVariable,
                                            VariableMutationType.ASSIGN,
                                            approvalThread.waitForEvent(approvalName + "-approves"));
                                    approvalThread.doIfElse(
                                            approvalThread.condition(
                                                    jsonVariable.jsonPath("$.approval"), Comparator.EQUALS, true),
                                            ifHandler -> {
                                                approvalThread.mutate(
                                                        person2Approved, VariableMutationType.ASSIGN, true);
                                            },
                                            elseHandler -> {
                                                approvalThread.fail("denied-by-user", "message here");
                                            });
                                };
                            };

                    // Wait for all users to approve the transaction
                    SpawnedThread p1Thread =
                            thread.spawnThread(buildChildThread.apply(person1Approved, "person-1"), "person-1", null);
                    SpawnedThread p2Thread =
                            thread.spawnThread(buildChildThread.apply(person2Approved, "person-2"), "person-2", null);
                    SpawnedThread p3Thread =
                            thread.spawnThread(buildChildThread.apply(person3Approved, "person-3"), "person-3", null);

                    thread.waitForThreads(SpawnedThreads.of(p1Thread, p2Thread, p3Thread));

                    // Tell the reminder workflow to stop
                    thread.mutate(allApproved, VariableMutationType.ASSIGN, true);
                },
                new LHConfig());
    }

    @LHWorkflow("simple-wait-for-threads-workflow")
    public Workflow buildSimpleWaitForThreadWorkflow() {
        BiFunction<String, String, ThreadFunc> buildSpawnThread = (variableName, externalEventName) -> {
            return spawnedThread -> {
                WfRunVariable eventOutput = spawnedThread.addVariable(variableName, VariableType.JSON_OBJ);
                spawnedThread.mutate(
                        eventOutput, VariableMutationType.ASSIGN, spawnedThread.waitForEvent(externalEventName));
                spawnedThread.execute("add-1", eventOutput.jsonPath("$.myInt"));
            };
        };
        return Workflow.newWorkflow(
                "simple-wait-for-thread-workflow",
                thread -> {
                    SpawnedThread child1 = thread.spawnThread(
                            buildSpawnThread.apply("input1", "thread-1-event"), "child-1", Map.of("input1", Map.of()));
                    SpawnedThread child2 = thread.spawnThread(
                            buildSpawnThread.apply("input2", "thread-2-event"), "child-2", Map.of("input2", Map.of()));

                    thread.waitForThreads(SpawnedThreads.of(child1, child2));
                },
                new LHConfig());
    }

    @LHTaskMethod("exc-handler")
    public String exceptionHandler() {
        System.out.println("Ok, handler executed");
        return "result";
    }

    @LHTaskMethod("add-1")
    public int addOne(int input) {
        return input + 1;
    }

    @LHTaskMethod("throw-original-exception")
    public void throwOriginalException() {
        throw new LHTaskException("original-exception", "the original failure");
    }
}

@AllArgsConstructor
class MyInput {
    public String endResult;
    public boolean executeTask;
}
