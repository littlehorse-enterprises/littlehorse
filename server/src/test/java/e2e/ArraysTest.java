package e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.littlehorse.common.LHServerConfig;
import io.littlehorse.sdk.common.LHLibUtil;
import io.littlehorse.sdk.common.adapter.LHTypeAdapterRegistry;
import io.littlehorse.sdk.common.config.LHConfig;
import io.littlehorse.sdk.common.proto.Array;
import io.littlehorse.sdk.common.proto.GetLatestWfSpecRequest;
import io.littlehorse.sdk.common.proto.LHStatus;
import io.littlehorse.sdk.common.proto.LittleHorseGrpc.LittleHorseBlockingStub;
import io.littlehorse.sdk.common.proto.RunWfRequest;
import io.littlehorse.sdk.common.proto.TypeDefinition;
import io.littlehorse.sdk.common.proto.VariableType;
import io.littlehorse.sdk.common.proto.VariableValue;
import io.littlehorse.sdk.common.proto.VariableValue.ValueCase;
import io.littlehorse.sdk.common.util.Arg;
import io.littlehorse.sdk.wfsdk.SpawnedThreads;
import io.littlehorse.sdk.wfsdk.TaskNodeOutput;
import io.littlehorse.sdk.wfsdk.WfRunVariable;
import io.littlehorse.sdk.wfsdk.Workflow;
import io.littlehorse.sdk.worker.LHTaskMethod;
import io.littlehorse.sdk.worker.LHType;
import io.littlehorse.test.LHTest;
import io.littlehorse.test.LHWorkflow;
import io.littlehorse.test.WorkflowVerifier;
import io.littlehorse.test.exception.LHTestExceptionUtil;
import java.time.Duration;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;

@LHTest
public class ArraysTest {

    @LHWorkflow("empty-array-assign-wf")
    private Workflow emptyArrayWf;

    @LHWorkflow("mixed-array-assign-wf")
    private Workflow mixedArrayWf;

    @LHWorkflow("filled-array-assign-wf")
    private Workflow filledArrayWf;

    @LHWorkflow("array-get-wf")
    private Workflow arrayGetWf;

    @LHWorkflow("array-dynamic-get-wf")
    private Workflow arrayDynamicGetWf;

    @LHWorkflow("array-contains-wf")
    private Workflow arrayContainsWf;

    @LHWorkflow("array-extend-wf")
    private Workflow arrayExtendWf;

    @LHWorkflow("array-concat-wf")
    private Workflow arrayConcatWf;

    @LHWorkflow("array-of-arrays-extend-wf")
    private Workflow arrayOfArraysExtendWf;

    @LHWorkflow("array-remove-wf")
    private Workflow arrayRemoveWf;

    @LHWorkflow("array-remove-index-wf")
    private Workflow arrayRemoveIndexWf;

    private LittleHorseBlockingStub client;
    private WorkflowVerifier workflowVerifier;
    private LHServerConfig serverConfig = new LHServerConfig();

    @LHWorkflow("spawn-many-threads-wf-array")
    private Workflow spawnManyThreadsWfArray;

    @Test
    public void shouldAllowAssigningEmptyNativeArrayToTypedArrayVariable() {
        workflowVerifier
                .prepareRun(emptyArrayWf)
                .waitForStatus(LHStatus.COMPLETED)
                .thenVerifyVariable(0, "my-array", variableValue -> {
                    // Expect an ARRAY VariableValue with zero items
                    Assertions.assertThat(variableValue.getValueCase()).isEqualTo(ValueCase.ARRAY);
                    Assertions.assertThat(variableValue.getArray().getItemsList())
                            .hasSize(0);
                })
                .start();
    }

    @Test
    public void shouldRejectMixedTypedArrayInputOnRunWf() {
        emptyArrayWf.registerWfSpec(client);
        waitForWfSpec(emptyArrayWf.getName());

        String wfRunId = UUID.randomUUID().toString();

        VariableValue mixedArr = VariableValue.newBuilder()
                .setArray(Array.newBuilder()
                        .addItems(VariableValue.newBuilder().setInt(1).build())
                        .addItems(VariableValue.newBuilder().setStr("two").build())
                        .build())
                .build();

        assertThatThrownBy(() -> client.runWf(RunWfRequest.newBuilder()
                        .setWfSpecName("empty-array-assign-wf")
                        .setId(wfRunId)
                        .putVariables("my-array", mixedArr)
                        .build()))
                .matches(exn -> {
                    if (!(exn instanceof StatusRuntimeException)) return false;
                    StatusRuntimeException sre = (StatusRuntimeException) exn;
                    return sre.getStatus().getCode() == Status.Code.INVALID_ARGUMENT
                            && sre.getMessage().toLowerCase().contains("my-array");
                });
    }

    @Test
    public void shouldAssignNativeArrayWithContents() {
        workflowVerifier
                .prepareRun(filledArrayWf)
                .waitForStatus(LHStatus.COMPLETED)
                .thenVerifyVariable(0, "my-array", variableValue -> {
                    Assertions.assertThat(variableValue.getValueCase()).isEqualTo(ValueCase.ARRAY);
                    Assertions.assertThat(variableValue.getArray().getItemsList())
                            .hasSize(3);
                    Assertions.assertThat(variableValue.getArray().getItems(0).getInt())
                            .isEqualTo(1L);
                    Assertions.assertThat(variableValue.getArray().getItems(1).getInt())
                            .isEqualTo(2L);
                    Assertions.assertThat(variableValue.getArray().getItems(2).getInt())
                            .isEqualTo(3L);
                })
                .start();
    }

    @Test
    public void shouldAcceptArrayInputEvenIfClientSetsWrongTypeDef() {
        VariableValue clientArr = VariableValue.newBuilder()
                .setArray(Array.newBuilder()
                        .setElementType(TypeDefinition.newBuilder().setPrimitiveType(VariableType.BOOL))
                        .addItems(VariableValue.newBuilder().setInt(1).build())
                        .addItems(VariableValue.newBuilder().setInt(2).build())
                        .addItems(VariableValue.newBuilder().setInt(3).build())
                        .build())
                .build();

        workflowVerifier
                .prepareRun(filledArrayWf, Arg.of("my-array", clientArr))
                .waitForStatus(LHStatus.COMPLETED)
                .thenVerifyVariable(0, "my-array", variableValue -> {
                    Assertions.assertThat(variableValue.getValueCase()).isEqualTo(VariableValue.ValueCase.ARRAY);
                    Assertions.assertThat(variableValue.getArray().getItemsList())
                            .hasSize(3);
                    Assertions.assertThat(variableValue.getArray().getItems(0).getInt())
                            .isEqualTo(1L);
                    Assertions.assertThat(variableValue.getArray().getItems(1).getInt())
                            .isEqualTo(2L);
                    Assertions.assertThat(variableValue.getArray().getItems(2).getInt())
                            .isEqualTo(3L);
                })
                .start();
    }

    @Test
    public void shouldAllowGettingArrayElementByIndex() {
        workflowVerifier
                .prepareRun(arrayGetWf)
                .waitForStatus(LHStatus.COMPLETED)
                .thenVerifyVariable(0, "picked", variableValue -> {
                    Assertions.assertThat(variableValue.getValueCase()).isEqualTo(ValueCase.INT);
                    Assertions.assertThat(variableValue.getInt()).isEqualTo(2L);
                })
                .start();
    }

    @Test
    public void shouldAllowGettingArrayElementByDynamicIndex() {
        workflowVerifier
                .prepareRun(arrayDynamicGetWf)
                .waitForStatus(LHStatus.COMPLETED)
                .thenVerifyVariable(0, "picked", variableValue -> {
                    Assertions.assertThat(variableValue.getValueCase()).isEqualTo(ValueCase.INT);
                    Assertions.assertThat(variableValue.getInt()).isEqualTo(3L);
                })
                .start();
    }

    @Test
    public void shouldDetectArrayContains() {
        workflowVerifier
                .prepareRun(arrayContainsWf)
                .waitForStatus(LHStatus.COMPLETED)
                .thenVerifyVariable(0, "found", variableValue -> {
                    Assertions.assertThat(variableValue.getValueCase()).isEqualTo(ValueCase.BOOL);
                    Assertions.assertThat(variableValue.getBool()).isTrue();
                })
                .start();
    }

    @Test
    public void shouldRejectDynamicArraySelectorWithNonIntegerType() {
        Workflow invalidWorkflow = Workflow.newWorkflow(
                "invalid-dynamic-array-selector-wf",
                thread -> {
                    WfRunVariable array =
                            thread.declareArray("my-array", Long.class).withDefault(new Long[] {1L});
                    WfRunVariable selector = thread.declareStr("selector").withDefault("not-an-index");
                    WfRunVariable picked = thread.declareInt("picked");
                    picked.assign(array.get(selector));
                },
                new LHConfig());

        assertThatThrownBy(() -> invalidWorkflow.registerWfSpec(client))
                .matches(exn -> exn instanceof StatusRuntimeException
                        && ((StatusRuntimeException) exn).getStatus().getCode() == Status.Code.INVALID_ARGUMENT);
    }

    @Test
    public void shouldAppendItemOnExtend() {
        workflowVerifier
                .prepareRun(arrayExtendWf)
                .waitForStatus(LHStatus.COMPLETED)
                .thenVerifyVariable(0, "my-array", variableValue -> {
                    Assertions.assertThat(variableValue.getValueCase()).isEqualTo(ValueCase.ARRAY);
                    Assertions.assertThat(variableValue.getArray().getItemsList())
                            .hasSize(4);
                    Assertions.assertThat(variableValue.getArray().getItems(3).getInt())
                            .isEqualTo(4L);
                })
                .start();
    }

    @Test
    public void shouldConcatenateArraysOnExtend() {
        workflowVerifier
                .prepareRun(arrayConcatWf)
                .waitForStatus(LHStatus.COMPLETED)
                .thenVerifyVariable(0, "my-array", variableValue -> {
                    // [1, 2, 3] EXTEND [1, 2, 3] => [1, 2, 3, 1, 2, 3]
                    Assertions.assertThat(variableValue.getValueCase()).isEqualTo(ValueCase.ARRAY);
                    Assertions.assertThat(variableValue.getArray().getItemsList())
                            .hasSize(6);
                    Assertions.assertThat(variableValue.getArray().getItems(0).getInt())
                            .isEqualTo(1L);
                    Assertions.assertThat(variableValue.getArray().getItems(3).getInt())
                            .isEqualTo(1L);
                    Assertions.assertThat(variableValue.getArray().getItems(5).getInt())
                            .isEqualTo(3L);
                })
                .start();
    }

    @Test
    public void shouldExtendArrayOntoArrayOfArrays() {
        // my-array is an Array<Array<INT>> holding a single inner array: [[1, 2, 3]]
        VariableValue arrayOfArrays = VariableValue.newBuilder()
                .setArray(Array.newBuilder()
                        .addItems(VariableValue.newBuilder()
                                .setArray(Array.newBuilder()
                                        .addItems(VariableValue.newBuilder().setInt(1))
                                        .addItems(VariableValue.newBuilder().setInt(2))
                                        .addItems(VariableValue.newBuilder().setInt(3)))))
                .build();

        // to-append is a single Array<INT>: [4, 5, 6]
        VariableValue toAppend = VariableValue.newBuilder()
                .setArray(Array.newBuilder()
                        .addItems(VariableValue.newBuilder().setInt(4))
                        .addItems(VariableValue.newBuilder().setInt(5))
                        .addItems(VariableValue.newBuilder().setInt(6)))
                .build();

        workflowVerifier
                .prepareRun(arrayOfArraysExtendWf, Arg.of("my-array", arrayOfArrays), Arg.of("to-append", toAppend))
                .waitForStatus(LHStatus.COMPLETED)
                .thenVerifyVariable(0, "my-array", variableValue -> {
                    // [[1, 2, 3]] EXTEND [4, 5, 6] => [[1, 2, 3], [4, 5, 6]]
                    Assertions.assertThat(variableValue.getValueCase()).isEqualTo(ValueCase.ARRAY);
                    Assertions.assertThat(variableValue.getArray().getItemsList())
                            .hasSize(2);

                    VariableValue firstInnerExpected = VariableValue.newBuilder()
                            .setArray(Array.newBuilder()
                                    .addItems(
                                            0,
                                            VariableValue.newBuilder().setInt(1).build())
                                    .addItems(
                                            1,
                                            VariableValue.newBuilder().setInt(2).build())
                                    .addItems(
                                            2,
                                            VariableValue.newBuilder().setInt(3).build())
                                    .setElementType(TypeDefinition.newBuilder().setPrimitiveType(VariableType.INT)))
                            .build();
                    VariableValue firstInnerActual = variableValue.getArray().getItems(0);
                    Assertions.assertThat(firstInnerActual).isEqualTo(firstInnerExpected);

                    VariableValue appendedInnerExpected = VariableValue.newBuilder()
                            .setArray(Array.newBuilder()
                                    .addItems(
                                            0,
                                            VariableValue.newBuilder().setInt(4).build())
                                    .addItems(
                                            1,
                                            VariableValue.newBuilder().setInt(5).build())
                                    .addItems(
                                            2,
                                            VariableValue.newBuilder().setInt(6).build())
                                    .setElementType(TypeDefinition.newBuilder().setPrimitiveType(VariableType.INT)))
                            .build();
                    VariableValue appendedInnerActual = variableValue.getArray().getItems(1);
                    Assertions.assertThat(appendedInnerActual).isEqualTo(appendedInnerExpected);
                })
                .start();
    }

    @Test
    public void shouldRemoveItemOnRemoveIfPresent() {
        workflowVerifier
                .prepareRun(buildArrayRemoveWf())
                .waitForStatus(LHStatus.COMPLETED)
                .thenVerifyVariable(0, "my-array", variableValue -> {
                    Assertions.assertThat(variableValue.getValueCase()).isEqualTo(ValueCase.ARRAY);
                    Assertions.assertThat(variableValue.getArray().getItemsList())
                            .hasSize(2);
                    Assertions.assertThat(variableValue.getArray().getItems(0).getInt())
                            .isEqualTo(1L);
                    Assertions.assertThat(variableValue.getArray().getItems(1).getInt())
                            .isEqualTo(3L);
                })
                .start();
    }

    @Test
    public void shouldRemoveItemByIndexOnRemoveIndex() {
        workflowVerifier
                .prepareRun(buildArrayRemoveIndexWf())
                .waitForStatus(LHStatus.COMPLETED)
                .thenVerifyVariable(0, "my-array", variableValue -> {
                    Assertions.assertThat(variableValue.getValueCase()).isEqualTo(ValueCase.ARRAY);
                    Assertions.assertThat(variableValue.getArray().getItemsList())
                            .hasSize(2);
                    Assertions.assertThat(variableValue.getArray().getItems(0).getInt())
                            .isEqualTo(1L);
                    Assertions.assertThat(variableValue.getArray().getItems(1).getInt())
                            .isEqualTo(3L);
                })
                .start();
    }

    @Test
    public void shouldRejectOverflowingArrayRemovalIndex() {
        workflowVerifier
                .prepareRun(arrayRemoveIndexWf, Arg.of("index", 4_294_967_296L))
                .waitForStatus(LHStatus.ERROR)
                .thenVerifyNodeRun(
                        0, 1, nodeRun -> assertThat(nodeRun.getFailures(0).getFailureName())
                                .isEqualTo("VAR_SUB_ERROR"))
                .start();
    }

    @Test
    public void shouldNotFailIfSpawnWfThreadRuns_WithNativeArray() {
        WorkflowVerifier verifier = this.workflowVerifier;
        Long[] arr = {1L, 2L, 3L};

        VariableValue arrayVariableValue =
                LHLibUtil.objToVarValAsNativeArray(arr, Long[].class, LHTypeAdapterRegistry.empty());

        verifier.prepareRun(spawnManyThreadsWfArray, Arg.of("arr", arrayVariableValue))
                .waitForStatus(LHStatus.COMPLETED)
                .waitForThreadRunStatus(1, LHStatus.COMPLETED)
                .waitForThreadRunStatus(2, LHStatus.COMPLETED)
                .waitForThreadRunStatus(3, LHStatus.COMPLETED)
                .thenVerifyWfRun(wfRun -> {
                    assertThat(wfRun.getThreadRunsList()).hasSize(4); // 3 spawned threads + 1 entrypoint thread
                    wfRun.getThreadRunsList().forEach(threadRun -> {
                        assertThat(threadRun.getStatus()).isEqualTo(LHStatus.COMPLETED);
                    });
                })
                .start();
    }

    @LHWorkflow("array-get-wf")
    public Workflow buildArrayGetWf() {
        return Workflow.newWorkflow(
                "array-get-wf",
                thread -> {
                    WfRunVariable arrVar = thread.declareArray("my-array", Long.class);
                    WfRunVariable picked = thread.declareInt("picked");
                    TaskNodeOutput produced = thread.execute("produce-array");
                    arrVar.assign(produced);
                    picked.assign(arrVar.get(1));
                },
                new LHConfig());
    }

    @LHWorkflow("array-dynamic-get-wf")
    public Workflow buildArrayDynamicGetWf() {
        return Workflow.newWorkflow(
                "array-dynamic-get-wf",
                thread -> {
                    WfRunVariable arrVar =
                            thread.declareArray("my-array", Long.class).withDefault(new Long[] {1L, 2L, 3L});
                    WfRunVariable index = thread.declareInt("index").withDefault(2L);
                    WfRunVariable picked = thread.declareInt("picked");
                    picked.assign(arrVar.get(index));
                },
                new LHConfig());
    }

    @LHWorkflow("array-contains-wf")
    public Workflow buildArrayContainsWf() {
        return Workflow.newWorkflow(
                "array-contains-wf",
                thread -> {
                    WfRunVariable arrVar = thread.declareArray("my-array", Long.class);
                    WfRunVariable found = thread.declareBool("found");
                    TaskNodeOutput produced = thread.execute("produce-array");
                    arrVar.assign(produced);
                    found.assign(arrVar.doesContain(2L));
                },
                new LHConfig());
    }

    @LHWorkflow("empty-array-assign-wf")
    public Workflow buildEmptyArrayAssignWf() {
        return Workflow.newWorkflow(
                "empty-array-assign-wf",
                thread -> {
                    WfRunVariable arrVar = thread.declareArray("my-array", Long.class);
                    TaskNodeOutput produced = thread.execute("produce-empty-array");
                    arrVar.assign(produced);
                },
                new LHConfig());
    }

    @LHWorkflow("mixed-array-assign-wf")
    public Workflow buildMixedArrayAssignWf() {
        return Workflow.newWorkflow(
                "mixed-array-assign-wf",
                thread -> {
                    WfRunVariable arrVar = thread.declareArray("my-array", Long.class);
                    TaskNodeOutput produced = thread.execute("produce-mixed-array");
                    arrVar.assign(produced);
                },
                new LHConfig());
    }

    @LHWorkflow("filled-array-assign-wf")
    public Workflow buildFilledArrayAssignWf() {
        return Workflow.newWorkflow(
                "filled-array-assign-wf",
                thread -> {
                    WfRunVariable arrVar = thread.declareArray("my-array", Long.class);
                    TaskNodeOutput produced = thread.execute("produce-array");
                    arrVar.assign(produced);
                },
                new LHConfig());
    }

    @LHWorkflow("array-extend-wf")
    public Workflow buildArrayExtendWf() {
        return Workflow.newWorkflow(
                "array-extend-wf",
                thread -> {
                    WfRunVariable arrVar = thread.declareArray("my-array", Long.class);
                    TaskNodeOutput produced = thread.execute("produce-array");
                    arrVar.assign(produced);
                    arrVar.assign(arrVar.extend(4L));
                },
                new LHConfig());
    }

    @LHWorkflow("array-concat-wf")
    public Workflow buildArrayConcatWf() {
        return Workflow.newWorkflow(
                "array-concat-wf",
                thread -> {
                    WfRunVariable arrVar = thread.declareArray("my-array", Long.class);
                    WfRunVariable other = thread.declareArray("other", Long.class);
                    TaskNodeOutput produced = thread.execute("produce-array");
                    arrVar.assign(produced);
                    TaskNodeOutput producedOther = thread.execute("produce-array");
                    other.assign(producedOther);
                    // Concatenate the two native Arrays.
                    arrVar.assign(arrVar.extend(other));
                },
                new LHConfig());
    }

    @LHWorkflow("array-of-arrays-extend-wf")
    public Workflow buildArrayOfArraysExtendWf() {
        return Workflow.newWorkflow(
                "array-of-arrays-extend-wf",
                thread -> {
                    // Array<Array<INT>> -- an array whose elements are themselves Array<INT>.
                    WfRunVariable arrVar =
                            thread.declareArray("my-array", Long[].class).required();
                    // A single Array<INT> to append as a new element of the outer array.
                    WfRunVariable toAppend =
                            thread.declareArray("to-append", Long.class).required();
                    // EXTEND a single Array<INT> onto the Array<Array<INT>>; it is appended as a new element.
                    arrVar.assign(arrVar.extend(toAppend));
                },
                new LHConfig());
    }

    @LHWorkflow("array-remove-wf")
    public Workflow buildArrayRemoveWf() {
        return Workflow.newWorkflow(
                "array-remove-wf",
                thread -> {
                    WfRunVariable arrVar = thread.declareArray("my-array", Long.class);
                    TaskNodeOutput produced = thread.execute("produce-array");
                    arrVar.assign(produced);
                    arrVar.assign(arrVar.removeIfPresent(2L));
                },
                new LHConfig());
    }

    @LHWorkflow("array-remove-index-wf")
    public Workflow buildArrayRemoveIndexWf() {
        return Workflow.newWorkflow(
                "array-remove-index-wf",
                thread -> {
                    WfRunVariable arrVar = thread.declareArray("my-array", Long.class);
                    TaskNodeOutput produced = thread.execute("produce-array");
                    arrVar.assign(produced);
                    WfRunVariable index = thread.declareInt("index").withDefault(1);
                    arrVar.assign(arrVar.removeIndex(index));
                },
                new LHConfig());
    }

    @LHWorkflow("spawn-many-threads-wf-array")
    public Workflow spawnNThreadsWfArray() {
        return Workflow.newWorkflow(
                "spawn-many-threads-wf-array",
                wf -> {
                    WfRunVariable arr = wf.declareArray("arr", Integer.class).required();

                    SpawnedThreads spawnedThreads = wf.spawnThreadForEach(arr, "test-thread", handler -> {
                        handler.complete();
                    });

                    wf.waitForThreads(spawnedThreads);
                },
                new LHConfig());
    }

    @LHTaskMethod("produce-empty-array")
    @LHType(isLHArray = true)
    public Long[] produceEmptyArray() {
        return new Long[0];
    }

    @LHTaskMethod("produce-array")
    @LHType(isLHArray = true)
    public Long[] produceArray() {
        return new Long[] {1L, 2L, 3L};
    }

    private void waitForWfSpec(String name) {
        Awaitility.await()
                .atMost(Duration.ofMillis(500))
                .ignoreExceptionsMatching(exn -> LHTestExceptionUtil.isNotFoundException(exn))
                .until(() -> {
                    client.getLatestWfSpec(
                            GetLatestWfSpecRequest.newBuilder().setName(name).build());
                    return true;
                });
    }
}
