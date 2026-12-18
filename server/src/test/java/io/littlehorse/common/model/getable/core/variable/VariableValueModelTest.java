package io.littlehorse.common.model.getable.core.variable;

import static org.assertj.core.api.Assertions.*;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;

import io.littlehorse.common.exceptions.LHVarSubError;
import io.littlehorse.common.model.getable.global.structdef.InlineStructDefModel;
import io.littlehorse.common.model.getable.global.wfspec.TypeDefinitionModel;
import io.littlehorse.common.model.getable.objectId.StructDefIdModel;
import io.littlehorse.common.model.getable.objectId.WfRunIdModel;
import io.littlehorse.sdk.common.LHLibUtil;
import io.littlehorse.sdk.common.exception.LHSerdeException;
import io.littlehorse.sdk.common.proto.InlineStruct;
import io.littlehorse.sdk.common.proto.InlineStructDef;
import io.littlehorse.sdk.common.proto.Struct;
import io.littlehorse.sdk.common.proto.StructField;
import io.littlehorse.sdk.common.proto.StructFieldDef;
import io.littlehorse.sdk.common.proto.VariableMutationType;
import io.littlehorse.sdk.common.proto.VariableType;
import io.littlehorse.sdk.common.proto.VariableValue;
import io.littlehorse.sdk.common.proto.WfRunId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;

public class VariableValueModelTest {

    @Test
    public void shouldSupportNullValues() {
        VariableValueModel variableValueModel = new VariableValueModel();
        assertThat(variableValueModel.isNull()).isTrue();
    }

    @Test
    public void shouldAssignNullValueWhenRhsIsNull() throws Exception {
        VariableValueModel lhs = new VariableValueModel("hi there");
        VariableValueModel rhs = new VariableValueModel();
        VariableValueModel variableOutput = lhs.operate(VariableMutationType.ASSIGN, rhs, rhs.getTypeDefinition());
        assertThat(variableOutput.isNull()).isTrue();
    }

    @Test
    public void shouldAssignAnonymousStructToInlineStructType() throws Exception {
        TypeDefinitionModel inlineStructType = new TypeDefinitionModel(InlineStructDefModel.fromProto(
                InlineStructDef.newBuilder()
                        .putFields(
                                "street",
                                StructFieldDef.newBuilder()
                                        .setFieldType(new TypeDefinitionModel(VariableType.STR).toProto())
                                        .build())
                        .build(),
                null));
        VariableValue taskOutput = VariableValue.newBuilder()
                .setStruct(Struct.newBuilder()
                        .setStruct(InlineStruct.newBuilder()
                                .putFields(
                                        "street",
                                        StructField.newBuilder()
                                                .setValue(VariableValue.newBuilder()
                                                        .setStr("Main St"))
                                                .build())))
                .build();
        VariableValueModel rhs = VariableValueModel.fromProto(taskOutput, null);

        VariableValueModel result =
                new VariableValueModel().operate(VariableMutationType.ASSIGN, rhs, inlineStructType);

        assertThat(result.toProto().build()).isEqualTo(taskOutput);
    }

    @Test
    void shouldTreatEmptyValuesAsEqual() {
        VariableValueModel left = new VariableValueModel();
        VariableValueModel right = new VariableValueModel();

        assertThat(left).isEqualTo(right);
        assertThat(left.hashCode()).isEqualTo(right.hashCode());
    }

    @Test
    void shouldNotThrowWhenComparingEmptyAndNonEmptyValues() {
        VariableValueModel left = new VariableValueModel();
        VariableValueModel right = new VariableValueModel("non-empty");

        assertThat(left).isNotEqualTo(right);
        assertThat(right).isNotEqualTo(left);
    }

    @Test
    void shouldCompareByteValuesByContent() {
        VariableValueModel left = new VariableValueModel(new byte[] {1, 2, 3});
        VariableValueModel right = new VariableValueModel(new byte[] {1, 2, 3});

        assertThat(left).isEqualTo(right);
        assertThat(left.hashCode()).isEqualTo(right.hashCode());
    }

    @Test
    void castDoubleToInt() throws LHVarSubError {
        VariableValueModel doubleVarval = new VariableValueModel(22.1);

        assertThat(doubleVarval.getTypeDefinition().getPrimitiveType()).isEqualTo(VariableType.DOUBLE);

        assertDoesNotThrow(() -> {
            doubleVarval.asInt();
        });
        VariableValueModel intVarVal = doubleVarval.asInt();

        assertThat(intVarVal.getTypeDefinition().getPrimitiveType()).isEqualTo(VariableType.INT);
        assertThat(intVarVal.getIntVal()).isEqualTo(22);
    }

    @Test
    void castDoubleToString() throws LHVarSubError {
        VariableValueModel doubleVarval = new VariableValueModel(22.1);

        VariableValueModel strVarVal = doubleVarval.asStr();
        assertThat(strVarVal.getTypeDefinition().getPrimitiveType()).isEqualTo(VariableType.STR);
        assertThat(strVarVal.getStrVal()).isEqualTo("22.1");
    }

    class ObjVarThing {

        public String foo;

        public ObjVarThing(String foo) {
            this.foo = foo;
        }
    }

    @Test
    void asObjShouldReturnCopy() throws LHVarSubError, LHSerdeException {
        ObjVarThing thing = new ObjVarThing("Hi There");
        VariableValueModel first = VariableValueModel.fromProto(LHLibUtil.objToVarVal(thing), mock());

        assertThat(first.getTypeDefinition().getPrimitiveType()).isEqualTo(VariableType.JSON_OBJ);
        assertThat(first.getJsonObjVal().get("foo")).isEqualTo("Hi There");

        // copy
        VariableValueModel second = first.asObj();
        assertThat(second.getTypeDefinition().getPrimitiveType()).isEqualTo(VariableType.JSON_OBJ);
        assertThat(second.getJsonObjVal().get("foo")).isEqualTo("Hi There");

        second.getJsonObjVal().put("foo", "bar");
        assertThat(second.getJsonObjVal().get("foo")).isEqualTo("bar");
        assertThat(first.getJsonObjVal().get("foo")).isEqualTo("Hi There");
    }

    @Test
    void shouldThrowVarSubError() {
        VariableValueModel doubleVarval = new VariableValueModel("not a double");
        LHVarSubError varSubError = (LHVarSubError) Assertions.catchThrowable(doubleVarval::asDouble);
        Assertions.assertThat(varSubError).isNotNull();
        Assertions.assertThat(varSubError.getMessage()).isEqualTo("Couldn't convert STR 'not a double' to DOUBLE");
    }

    @Test
    void shouldCreateWfRunIdVariable() {
        WfRunId wfrunId = WfRunId.newBuilder().setId("test").build();
        VariableValue valueWfRunId =
                VariableValue.newBuilder().setWfRunId(wfrunId).build();
        VariableValueModel variableValueModel = VariableValueModel.fromProto(valueWfRunId, mock());
        assertThat(variableValueModel.getTypeDefinition().getPrimitiveType()).isEqualTo(VariableType.WF_RUN_ID);
        assertThat(variableValueModel.getWfRunId().toProto().build()).isEqualTo(wfrunId);
        assertThat(variableValueModel.toProto().build()).isEqualTo(valueWfRunId);
    }

    @Test
    void shouldConvertStrToWfRunId() throws LHVarSubError {
        WfRunId wfrunId = WfRunId.newBuilder().setId("test").build();
        VariableValueModel variableValueModel = new VariableValueModel("test");
        VariableValueModel valueWfRunId = variableValueModel.asWfRunId();
        assertThat(valueWfRunId.getWfRunId().toProto().build()).isEqualTo(wfrunId);
    }

    @Test
    void shouldConvertStrToWfRunIdWithParentId() throws LHVarSubError {
        WfRunId wfrunId = WfRunId.newBuilder()
                .setId("child")
                .setParentWfRunId(WfRunId.newBuilder().setId("parent").build())
                .build();
        VariableValueModel variableValueModel = new VariableValueModel("parent_child");
        VariableValueModel valueWfRunId = variableValueModel.asWfRunId();
        assertThat(valueWfRunId.getWfRunId().toProto().build()).isEqualTo(wfrunId);
    }

    @Test
    void shouldConvertDoubleToWfRunId() throws LHVarSubError {
        WfRunId wfrunId = WfRunId.newBuilder().setId("22.1").build();
        VariableValueModel variableValueModel = new VariableValueModel(22.1);
        VariableValueModel valueWfRunId = variableValueModel.asWfRunId();
        assertThat(valueWfRunId.getWfRunId().toProto().build()).isEqualTo(wfrunId);
    }

    @Test
    void shouldConvertIntToWfRunId() throws LHVarSubError {
        WfRunId wfrunId = WfRunId.newBuilder().setId("22").build();
        VariableValueModel variableValueModel = new VariableValueModel(22);
        VariableValueModel valueWfRunId = variableValueModel.asWfRunId();
        assertThat(valueWfRunId.getWfRunId().toProto().build()).isEqualTo(wfrunId);
    }

    @Test
    void shouldValidateIncompatibleTypesForWfRunId() {
        VariableValueModel booleanValue = new VariableValueModel(true);
        VariableValueModel jsonObjValue = new VariableValueModel(Map.of("hello", "world"));
        VariableValueModel jsonArrValue = new VariableValueModel(List.of(Map.of("hello", "world")));
        VariableValueModel bytesValue = new VariableValueModel(new byte[] {});

        assertThrows(LHVarSubError.class, booleanValue::asWfRunId);
        assertThrows(LHVarSubError.class, jsonObjValue::asWfRunId);
        assertThrows(LHVarSubError.class, jsonArrValue::asWfRunId);
        assertThrows(LHVarSubError.class, bytesValue::asWfRunId);
    }

    @Test
    void shouldConvertWfRunToStr() throws LHVarSubError {
        WfRunId wfrunId = WfRunId.newBuilder()
                .setId("child")
                .setParentWfRunId(WfRunId.newBuilder().setId("parent").build())
                .build();
        VariableValueModel valueWfRunId =
                new VariableValueModel(WfRunIdModel.fromProto(wfrunId, WfRunIdModel.class, mock()));
        VariableValueModel strVarVal = valueWfRunId.asStr();
        assertThat(strVarVal.getTypeDefinition().getPrimitiveType()).isEqualTo(VariableType.STR);
        assertThat(strVarVal.getStrVal()).isEqualTo("parent_child");
    }

    @Test
    void shouldResolveSizeForJsonArray() throws LHVarSubError {
        VariableValueModel arrayValue = new VariableValueModel(List.of(1L, 2L, 3L));

        VariableValueModel sizeValue = arrayValue.sizeOf();

        assertThat(sizeValue.getTypeDefinition().getPrimitiveType()).isEqualTo(VariableType.INT);
        assertThat(sizeValue.getIntVal()).isEqualTo(3L);
    }

    @Test
    void shouldResolveSizeForString() throws LHVarSubError {
        VariableValueModel stringValue = new VariableValueModel("hello");

        VariableValueModel sizeValue = stringValue.sizeOf();

        assertThat(sizeValue.getTypeDefinition().getPrimitiveType()).isEqualTo(VariableType.INT);
        assertThat(sizeValue.getIntVal()).isEqualTo(5L);
    }

    @Test
    void shouldRejectOverflowingIndexWhenRemovingFromJsonArray() {
        VariableValueModel array = new VariableValueModel(new ArrayList<>(List.of(10L)));

        assertThatThrownBy(() -> array.removeIndex(new VariableValueModel(4_294_967_296L)))
                .isInstanceOf(LHVarSubError.class);
    }

    @Test
    void shouldRejectOverflowingIndexWhenRemovingFromNativeArray() {
        ArrayModel items = new ArrayModel(
                new ArrayList<>(List.of(new VariableValueModel(10L))), new TypeDefinitionModel(VariableType.INT));
        VariableValueModel array = new VariableValueModel(items);

        assertThatThrownBy(() -> array.removeIndex(new VariableValueModel(4_294_967_296L)))
                .isInstanceOf(LHVarSubError.class);
    }

    @Test
    void shouldResolveSizeForNativeArray() throws LHVarSubError {
        ArrayList<VariableValueModel> items = new ArrayList<>();
        items.add(new VariableValueModel(10L));
        items.add(new VariableValueModel(20L));

        ArrayModel arrayModel = new ArrayModel(items, new TypeDefinitionModel(VariableType.INT));
        VariableValueModel arrayValue = new VariableValueModel(arrayModel);

        VariableValueModel sizeValue = arrayValue.sizeOf();

        assertThat(sizeValue.getTypeDefinition().getPrimitiveType()).isEqualTo(VariableType.INT);
        assertThat(sizeValue.getIntVal()).isEqualTo(2L);
    }

    @Test
    void shouldRejectSizeForNonCollectionTypes() {
        VariableValueModel intValue = new VariableValueModel(1L);

        assertThatThrownBy(intValue::sizeOf).isInstanceOf(LHVarSubError.class).hasMessageContaining("size()");
    }

    @Test
    void getTypeDefinitionReturnsPrimitiveTypeForInt() {
        VariableValueModel val = new VariableValueModel(42L);
        assertThat(val.getTypeDefinition().getPrimitiveType()).isEqualTo(VariableType.INT);
    }

    @Test
    void getTypeDefinitionReturnsPrimitiveTypeForDouble() {
        VariableValueModel val = new VariableValueModel(3.14);
        assertThat(val.getTypeDefinition().getPrimitiveType()).isEqualTo(VariableType.DOUBLE);
    }

    @Test
    void getTypeDefinitionReturnsPrimitiveTypeForStr() {
        VariableValueModel val = new VariableValueModel("hello");
        assertThat(val.getTypeDefinition().getPrimitiveType()).isEqualTo(VariableType.STR);
    }

    @Test
    void getTypeDefinitionReturnsPrimitiveTypeForBool() {
        VariableValueModel val = new VariableValueModel(true);
        assertThat(val.getTypeDefinition().getPrimitiveType()).isEqualTo(VariableType.BOOL);
    }

    @Test
    void getTypeDefinitionReturnsNullTypeForUnsetValue() {
        VariableValueModel val = new VariableValueModel();
        assertThat(val.getTypeDefinition().isNull()).isTrue();
    }

    @Test
    void getTypeDefinitionForArrayWithExplicitElementTypeUsesElementType() {
        TypeDefinitionModel elemType = new TypeDefinitionModel(VariableType.STR);
        ArrayModel arr = new ArrayModel(new ArrayList<>(), elemType);
        VariableValueModel val = new VariableValueModel(arr);

        TypeDefinitionModel typeDef = val.getTypeDefinition();

        assertThat(typeDef.getInlineArrayDef()).isNotNull();
        assertThat(typeDef.getInlineArrayDef().getArrayType().getPrimitiveType())
                .isEqualTo(VariableType.STR);
    }

    @Test
    void getTypeDefinitionForEmptyArrayWithNoElementTypeReturnsNullInnerType() {
        ArrayModel arr = new ArrayModel(new ArrayList<>(), null);
        VariableValueModel val = new VariableValueModel(arr);

        TypeDefinitionModel typeDef = val.getTypeDefinition();

        assertThat(typeDef.getInlineArrayDef()).isNotNull();
        assertThat(typeDef.getInlineArrayDef().getArrayType().isNull()).isTrue();
    }

    @Test
    void getTypeDefinitionForArrayWithNoElementTypeInfersFromFirstItem() {
        ArrayList<VariableValueModel> items = new ArrayList<>();
        items.add(new VariableValueModel(99L));
        items.add(new VariableValueModel(7L));
        ArrayModel arr = new ArrayModel(items, null);
        VariableValueModel val = new VariableValueModel(arr);

        TypeDefinitionModel typeDef = val.getTypeDefinition();

        assertThat(typeDef.getInlineArrayDef()).isNotNull();
        assertThat(typeDef.getInlineArrayDef().getArrayType().getPrimitiveType())
                .isEqualTo(VariableType.INT);
    }

    @Test
    void getTypeDefinitionForArrayPrefersExplicitElementTypeOverItems() {
        TypeDefinitionModel elemType = new TypeDefinitionModel(VariableType.DOUBLE);
        ArrayList<VariableValueModel> items = new ArrayList<>();
        items.add(new VariableValueModel(1L)); // INT — should be ignored
        ArrayModel arr = new ArrayModel(items, elemType);
        VariableValueModel val = new VariableValueModel(arr);

        TypeDefinitionModel typeDef = val.getTypeDefinition();

        assertThat(typeDef.getInlineArrayDef().getArrayType().getPrimitiveType())
                .isEqualTo(VariableType.DOUBLE);
    }

    @Test
    void getTypeDefinitionForEmptyArrayWithStructElementTypeReturnsStructType() {
        StructDefIdModel structDefId = new StructDefIdModel("MyStruct", 0);
        TypeDefinitionModel elemType = new TypeDefinitionModel(structDefId);
        ArrayModel arr = new ArrayModel(new ArrayList<>(), elemType);
        VariableValueModel val = new VariableValueModel(arr);

        TypeDefinitionModel typeDef = val.getTypeDefinition();

        assertThat(typeDef.getInlineArrayDef()).isNotNull();
        assertThat(typeDef.getInlineArrayDef().getArrayType().getStructDefId()).isEqualTo(structDefId);
    }

    @Test
    void getTypeDefinitionForArrayOfArraysWithNoElementTypeReturnsArrayType() {
        ArrayList<VariableValueModel> innerItems = new ArrayList<>();
        innerItems.add(new VariableValueModel(1L));
        innerItems.add(new VariableValueModel(2L));
        ArrayModel innerArray = new ArrayModel(innerItems, null);

        ArrayList<VariableValueModel> outerItems = new ArrayList<>();
        outerItems.add(new VariableValueModel(innerArray));
        ArrayModel outerArray = new ArrayModel(outerItems, null);
        VariableValueModel val = new VariableValueModel(outerArray);

        TypeDefinitionModel typeDef = val.getTypeDefinition();

        assertThat(typeDef.getInlineArrayDef()).isNotNull();
        assertThat(typeDef.getInlineArrayDef().getArrayType().getInlineArrayDef())
                .isNotNull();
        assertThat(typeDef.getInlineArrayDef()
                        .getArrayType()
                        .getInlineArrayDef()
                        .getArrayType()
                        .getPrimitiveType())
                .isEqualTo(VariableType.INT);
    }

    @Test
    void shouldTruncateSumWhenAddingDoubleToNegativeInt() throws LHVarSubError {
        VariableValueModel lhs = new VariableValueModel(-5L);
        VariableValueModel rhs = new VariableValueModel(2.5);

        VariableValueModel result = lhs.add(rhs);

        assertThat(result.getTypeDefinition().getPrimitiveType()).isEqualTo(VariableType.INT);
        assertThat(result.getIntVal()).isEqualTo(-2L);
    }

    void shouldPowIntByInt() throws LHVarSubError {
        VariableValueModel lhs = new VariableValueModel(2L);
        VariableValueModel rhs = new VariableValueModel(3L);

        VariableValueModel result = lhs.pow(rhs);

        assertThat(result.getTypeDefinition().getPrimitiveType()).isEqualTo(VariableType.INT);
        assertThat(result.getIntVal()).isEqualTo(8L);
    }

    @Test
    void shouldPowIntByZero() throws LHVarSubError {
        VariableValueModel lhs = new VariableValueModel(7L);
        VariableValueModel rhs = new VariableValueModel(0L);

        VariableValueModel result = lhs.pow(rhs);

        assertThat(result.getTypeDefinition().getPrimitiveType()).isEqualTo(VariableType.INT);
        assertThat(result.getIntVal()).isEqualTo(1L);
    }

    @Test
    void shouldPowZeroByZero() throws LHVarSubError {
        VariableValueModel lhs = new VariableValueModel(0L);
        VariableValueModel rhs = new VariableValueModel(0L);

        VariableValueModel result = lhs.pow(rhs);

        assertThat(result.getTypeDefinition().getPrimitiveType()).isEqualTo(VariableType.INT);
        assertThat(result.getIntVal()).isEqualTo(1L);
    }

    @Test
    void shouldPowWithDoubleExponent() throws LHVarSubError {
        VariableValueModel lhs = new VariableValueModel(81L);
        VariableValueModel rhs = new VariableValueModel(0.5);

        VariableValueModel result = lhs.pow(rhs);

        assertThat(result.getTypeDefinition().getPrimitiveType()).isEqualTo(VariableType.DOUBLE);
        assertThat(result.getDoubleVal()).isEqualTo(9.0);
    }

    @Test
    void shouldPowWithNegativeExponentForInts() throws LHVarSubError {
        VariableValueModel lhs = new VariableValueModel(2L);
        VariableValueModel rhs = new VariableValueModel(-1L);

        VariableValueModel result = lhs.pow(rhs);

        assertThat(result.getTypeDefinition().getPrimitiveType()).isEqualTo(VariableType.INT);
        assertThat(result.getIntVal()).isEqualTo(0L);
    }

    @Test
    void shouldPowWithNegativeExponentForDoubles() throws LHVarSubError {
        VariableValueModel lhs = new VariableValueModel(2L);
        VariableValueModel rhs = new VariableValueModel(-1.0);

        VariableValueModel result = lhs.pow(rhs);

        assertThat(result.getTypeDefinition().getPrimitiveType()).isEqualTo(VariableType.DOUBLE);
        assertThat(result.getDoubleVal()).isEqualTo(0.5);
    }

    @Test
    void shouldRejectPowZeroToNegativeIntExponent() {
        VariableValueModel lhs = new VariableValueModel(0L);
        VariableValueModel rhs = new VariableValueModel(-1L);

        assertThatThrownBy(() -> lhs.pow(rhs)).isInstanceOf(LHVarSubError.class).hasMessageContaining("not finite");
    }

    @Test
    void shouldRejectPowZeroToNegativeDoubleExponent() {
        VariableValueModel lhs = new VariableValueModel(0L);
        VariableValueModel rhs = new VariableValueModel(-1.0);

        assertThatThrownBy(() -> lhs.pow(rhs)).isInstanceOf(LHVarSubError.class).hasMessageContaining("not finite");
    }

    @Test
    void shouldRejectPowWhenBaseIsNotNumeric() {
        VariableValueModel lhs = new VariableValueModel("hello");
        VariableValueModel rhs = new VariableValueModel(2L);

        assertThatThrownBy(() -> lhs.pow(rhs))
                .isInstanceOf(LHVarSubError.class)
                .hasMessageContaining("Cannot exponentiate base value of type");
    }

    @Test
    void shouldRejectPowWhenExponentIsNotNumeric() {
        VariableValueModel lhs = new VariableValueModel(2L);
        VariableValueModel rhs = new VariableValueModel(true);

        assertThatThrownBy(() -> lhs.pow(rhs))
                .isInstanceOf(LHVarSubError.class)
                .hasMessageContaining("Cannot exponentiate by type");
    }

    @Test
    void shouldSupportPowViaOperate() throws LHVarSubError {
        VariableValueModel lhs = new VariableValueModel(3L);
        VariableValueModel rhs = new VariableValueModel(2L);

        VariableValueModel result = lhs.operate(VariableMutationType.POW, rhs, lhs.getTypeDefinition());

        assertThat(result.getTypeDefinition().getPrimitiveType()).isEqualTo(VariableType.INT);
        assertThat(result.getIntVal()).isEqualTo(9L);
    }

    private static final String HIGH_PRECISION_OBJ =
            "{\"amount\": 0.36183198634952540293847561, \"wei\": 123456789012345678901234567890, \"price\": 12.50}";
    private static final String HIGH_PRECISION_OBJ_COMPACT =
            "{\"amount\":0.36183198634952540293847561,\"wei\":123456789012345678901234567890,\"price\":12.50}";

    @Test
    void shouldPreserveUnmodifiedJsonNumbersExactly() {
        VariableValueModel obj = VariableValueModel.fromProto(
                VariableValue.newBuilder().setJsonObj(HIGH_PRECISION_OBJ).build(), mock());
        VariableValueModel arr = VariableValueModel.fromProto(
                VariableValue.newBuilder()
                        .setJsonArr("[1.000000000000000000001, 2]")
                        .build(),
                mock());

        assertThat(obj.toProto().getJsonObj()).isEqualTo(HIGH_PRECISION_OBJ_COMPACT);
        assertThat(obj.getCopy().toProto().getJsonObj()).isEqualTo(HIGH_PRECISION_OBJ_COMPACT);
        assertThat(arr.toProto().getJsonArr()).isEqualTo("[1.000000000000000000001,2]");
    }

    @Test
    void shouldReserializeJsonNumbersOnceValueIsModified() {
        VariableValueModel obj = VariableValueModel.fromProto(
                VariableValue.newBuilder().setJsonObj(HIGH_PRECISION_OBJ).build(), mock());

        obj.getJsonObjVal().put("note", "changed");

        assertThat(obj.toProto().getJsonObj())
                .isEqualTo("{\"amount\":0.3618319863495254,\"wei\":1.2345678901234568E29,\"price\":12.5,"
                        + "\"note\":\"changed\"}");
    }
}
