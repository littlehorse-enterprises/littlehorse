package e2e;

import static org.assertj.core.api.Assertions.assertThat;

import io.littlehorse.sdk.common.config.LHConfig;
import io.littlehorse.sdk.common.proto.LHStatus;
import io.littlehorse.sdk.common.proto.VariableValue;
import io.littlehorse.sdk.common.util.Arg;
import io.littlehorse.sdk.wfsdk.WfRunVariable;
import io.littlehorse.sdk.wfsdk.Workflow;
import io.littlehorse.sdk.worker.LHTaskMethod;
import io.littlehorse.test.LHTest;
import io.littlehorse.test.LHWorkflow;
import io.littlehorse.test.WorkflowVerifier;
import org.junit.jupiter.api.Test;

@LHTest
public class JsonNumberPrecisionTest {

    private static final String PRECISE_JSON =
            "{\"amount\":0.36183198634952540293847561,\"wei\":123456789012345678901234567890,\"price\":12.50}";

    private WorkflowVerifier verifier;

    @LHWorkflow("json-number-precision")
    private Workflow workflow;

    @Test
    void shouldKeepUnmodifiedJsonNumbersExact() {
        verifier.prepareRun(
                        workflow,
                        Arg.of(
                                "input",
                                VariableValue.newBuilder()
                                        .setJsonObj(PRECISE_JSON)
                                        .build()))
                .waitForStatus(LHStatus.COMPLETED)
                .thenVerifyVariable(
                        0, "input", value -> assertThat(value.getJsonObj()).isEqualTo(PRECISE_JSON))
                .thenVerifyVariable(
                        0, "copy", value -> assertThat(value.getJsonObj()).isEqualTo(PRECISE_JSON))
                .thenVerifyVariable(0, "task-output", value -> assertThat(value.getJsonObj())
                        .isEqualTo(PRECISE_JSON))
                .start();
    }

    @LHWorkflow("json-number-precision")
    public Workflow buildWorkflow() {
        return Workflow.newWorkflow(
                "json-number-precision",
                wf -> {
                    WfRunVariable input = wf.declareJsonObj("input");
                    wf.declareJsonObj("copy").assign(input);
                    wf.declareJsonObj("task-output").assign(wf.execute("json-number-precision-task"));
                },
                new LHConfig());
    }

    @LHTaskMethod("json-number-precision-task")
    public VariableValue returnPreciseJson() {
        return VariableValue.newBuilder().setJsonObj(PRECISE_JSON).build();
    }
}
