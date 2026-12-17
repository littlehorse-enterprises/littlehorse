package io.littlehorse.common.model.getable.core.variable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.littlehorse.common.exceptions.LHVarSubError;
import io.littlehorse.common.model.getable.core.wfrun.ThreadRunModel;
import io.littlehorse.common.model.getable.global.wfspec.variable.VariableAssignmentModel;
import io.littlehorse.sdk.common.proto.Enum;
import io.littlehorse.sdk.common.proto.VariableAssignment;
import io.littlehorse.sdk.common.proto.VariableValue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class EnumModelTest {
    @Test
    void preservesAbsentBackingValue() {
        EnumModel original = new EnumModel("NORTH", null);
        Enum proto = original.toProto().build();
        EnumModel restored = EnumModel.fromProto(proto, EnumModel.class, null);

        assertThat(proto.getName()).isEqualTo("NORTH");
        assertThat(proto.hasBackingValue()).isFalse();
        assertThat(restored.getName()).isEqualTo("NORTH");
        assertThat(restored.getBackingValue()).isNull();
        assertThat(restored.toProto().build()).isEqualTo(proto);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 10, Integer.MAX_VALUE})
    void preservesBackingValueThroughSerializationAndCopy(int backingValue) {
        EnumModel enumValue = new EnumModel("NORTH", backingValue);
        VariableValueModel original = new VariableValueModel(enumValue);
        VariableValue proto = original.toProto().build();
        VariableValueModel restored = VariableValueModel.fromProto(proto, null);
        VariableValueModel copy = restored.getCopy();
        Enum serializedEnum = proto.getEnum();

        assertThat(serializedEnum.getName()).isEqualTo("NORTH");
        assertThat(serializedEnum.hasBackingValue()).isTrue();
        assertThat(serializedEnum.getBackingValue()).isEqualTo(backingValue);
        assertThat(restored.toProto().build()).isEqualTo(proto);
        assertThat(copy.toProto().build()).isEqualTo(proto);
    }

    @Test
    void copyDoesNotShareMutableEnumValue() {
        EnumModel enumValue = new EnumModel("EAST", 10);
        VariableValueModel original = new VariableValueModel(enumValue);
        VariableValueModel copy = original.getCopy();
        EnumModel copiedEnum = copy.getEnumValue();
        EnumModel originalEnum = original.getEnumValue();

        enumValue.setBackingValue(50);
        copiedEnum.setBackingValue(99);

        assertThat(copiedEnum.getBackingValue()).isEqualTo(99);
        assertThat(originalEnum.getName()).isEqualTo("EAST");
        assertThat(originalEnum.getBackingValue()).isEqualTo(10);
    }

    @Test
    void clearsBackingValueWhenReinitializedFromNameOnly() {
        EnumModel model = new EnumModel("EAST", 10);
        EnumModel nameOnly = new EnumModel("NORTH", null);
        Enum nameOnlyProto = nameOnly.toProto().build();
        model.initFrom(nameOnlyProto, null);

        Enum updatedProto = model.toProto().build();
        assertThat(updatedProto.hasBackingValue()).isFalse();
        assertThat(updatedProto.getName()).isEqualTo("NORTH");
    }

    @Test
    void evaluatesEnumNameToStringAndRejectsInvalidValues() throws Exception {
        EnumModel highEnum = new EnumModel("HIGH", 10);
        VariableValueModel enumVal = new VariableValueModel(highEnum);
        VariableValueModel nameVal = enumVal.enumName();
        assertThat(nameVal.getValueType()).isEqualTo(VariableValue.ValueCase.STR);
        assertThat(nameVal.getStrVal()).isEqualTo("HIGH");

        VariableValue enumProto = enumVal.toProto().build();
        VariableAssignment operand =
                VariableAssignment.newBuilder().setLiteralValue(enumProto).build();
        VariableAssignment.EnumName enumName =
                VariableAssignment.EnumName.newBuilder().setOperand(operand).build();
        VariableAssignment proto =
                VariableAssignment.newBuilder().setEnumName(enumName).build();
        VariableAssignmentModel assn = VariableAssignmentModel.fromProto(proto, null);
        ThreadRunModel threadRun = new ThreadRunModel();
        VariableValueModel evaluated = threadRun.assignVariable(assn);
        assertThat(evaluated.getValueType()).isEqualTo(VariableValue.ValueCase.STR);
        assertThat(evaluated.getStrVal()).isEqualTo("HIGH");

        VariableValueModel nullVal = new VariableValueModel();
        VariableValueModel strVal = new VariableValueModel("HIGH");
        assertThatThrownBy(nullVal::enumName).isInstanceOf(LHVarSubError.class);
        assertThatThrownBy(strVal::enumName).isInstanceOf(LHVarSubError.class);
    }
}
