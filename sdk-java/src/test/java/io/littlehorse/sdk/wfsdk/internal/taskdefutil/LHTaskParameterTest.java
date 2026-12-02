package io.littlehorse.sdk.wfsdk.internal.taskdefutil;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.littlehorse.sdk.common.adapter.LHJsonArrAdapter;
import io.littlehorse.sdk.common.adapter.LHStringAdapter;
import io.littlehorse.sdk.common.adapter.LHTypeAdapterRegistry;
import io.littlehorse.sdk.common.exception.TaskSchemaMismatchError;
import io.littlehorse.sdk.common.proto.EnumMemberDef;
import io.littlehorse.sdk.common.proto.InlineArrayDef;
import io.littlehorse.sdk.common.proto.InlineEnumDef;
import io.littlehorse.sdk.common.proto.InlineMapDef;
import io.littlehorse.sdk.common.proto.InlineStruct;
import io.littlehorse.sdk.common.proto.StructDefId;
import io.littlehorse.sdk.common.proto.TypeDefinition;
import io.littlehorse.sdk.common.proto.VariableDef;
import io.littlehorse.sdk.common.proto.VariableType;
import io.littlehorse.sdk.testutils.Direction;
import io.littlehorse.sdk.testutils.TestReflection;
import io.littlehorse.sdk.worker.LHTaskMethod;
import io.littlehorse.sdk.worker.LHType;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

public class LHTaskParameterTest {

    static class UnannotatedArrayElement {}

    static class InlineAddress {
        private String street;

        public String getStreet() {
            return street;
        }

        public void setStreet(String street) {
            this.street = street;
        }
    }

    public class ParameterTestTasks {
        @LHTaskMethod("test-primitive")
        public void primitiveParamTask(@LHType(name = "param1") String param1) {}

        @LHTaskMethod("test-json-arr")
        public void jsonParamTask(@LHType(name = "param1") String[] param1) {}

        @LHTaskMethod("test-native-arr")
        public void nativeArrayParamTask(@LHType(name = "param1", isLHArray = true) String[] param1) {}

        @LHTaskMethod("test-type-adapted-method")
        public void typeAdaptedParamTask(@LHType(name = "param1") UUID param1) {}

        @LHTaskMethod("test-masked-param")
        public void maskedParamTask(@LHType(name = "param1", masked = true) int param1) {}

        @LHTaskMethod("test-inline-struct-param")
        public void inlineStructTask(@LHType(name = "param1", structDefName = "customer") InlineStruct param1) {}

        @LHTaskMethod("inline-pojo-param")
        public void inlinePojoParam(@LHType(name = "param1", isInlineStruct = true) InlineAddress param1) {}

        @LHTaskMethod("inline-struct-placeholder-task")
        public void inlineStructPlaceholderTask(
                @LHType(name = "param1", structDefName = "${inputStruct}") InlineStruct customer) {}

        @LHTaskMethod("inline-struct-invalid-task")
        public void inlineStructInvalidTask(InlineStruct customer) {}
        ;

        @LHTaskMethod("non-inline-structdef-invalid-task")
        public void nonInlineStructDefInvalidTask(@LHType(structDefName = "customer") String customer) {}

        @LHTaskMethod("non-array-lh-array-invalid-task")
        public void nonArrayLhArrayInvalidTask(@LHType(isLHArray = true) String customer) {}

        @LHTaskMethod("invalid-native-arr-pojo")
        public void invalidNativeArrayPojo(
                @LHType(name = "param1", isLHArray = true) UnannotatedArrayElement[] param1) {}

        @LHTaskMethod("invalid-native-arr-adapter-json")
        public void invalidNativeArrayAdapterJson(@LHType(name = "param1", isLHArray = true) UUID[] param1) {}

        @LHTaskMethod("test-native-map")
        public void nativeMapParamTask(@LHType(name = "param1", isLHMap = true) Map<String, Long> param1) {}

        @LHTaskMethod("non-map-lh-map-invalid-task")
        public void nonMapLhMapInvalidTask(@LHType(isLHMap = true) String customer) {}

        @LHTaskMethod("test-native-enum")
        public void nativeEnumParamTask(
                @LHType(name = "param1", masked = true, isInlineEnum = true) Direction param1) {}

        @LHTaskMethod("test-json-enum")
        public void jsonEnumParamTask(@LHType(name = "param1") Direction param1) {}

        @LHTaskMethod("conflicting-inline-enum-task")
        public void conflictingInlineEnumParamTask(@LHType(isInlineStruct = true) Direction param1) {}

        @LHTaskMethod("non-enum-inline-enum-task")
        public void nonEnumInlineEnumParamTask(@LHType(isInlineEnum = true) String param1) {}
    }

    @Test
    public void shouldHandlePrimitiveTaskParameter() {
        Method taskMethod = TestReflection.getTaskMethodByName(ParameterTestTasks.class, "test-primitive");
        Parameter parameter = taskMethod.getParameters()[0];
        LHTaskParameter taskParameter = new LHTaskParameter(parameter, LHTypeAdapterRegistry.empty(), Map.of());

        VariableDef actualVariableDef = taskParameter.getVariableDef();
        VariableDef expectedVariableDef = VariableDef.newBuilder()
                .setName("param1")
                .setTypeDef(TypeDefinition.newBuilder()
                        .setPrimitiveType(VariableType.STR)
                        .build())
                .build();

        assertThat(actualVariableDef).isEqualTo(expectedVariableDef);
    }

    @Test
    public void shouldHandleJsonArrayTaskParameter() {
        Method taskMethod = TestReflection.getTaskMethodByName(ParameterTestTasks.class, "test-json-arr");
        Parameter parameter = taskMethod.getParameters()[0];
        LHTaskParameter taskParameter = new LHTaskParameter(parameter, LHTypeAdapterRegistry.empty(), Map.of());

        VariableDef actualVariableDef = taskParameter.getVariableDef();
        VariableDef expectedVariableDef = VariableDef.newBuilder()
                .setName("param1")
                .setTypeDef(TypeDefinition.newBuilder()
                        .setPrimitiveType(VariableType.JSON_ARR)
                        .build())
                .build();

        assertThat(actualVariableDef).isEqualTo(expectedVariableDef);
    }

    @Test
    public void shouldHandleNativeArrayTaskParameter() {
        Method taskMethod = TestReflection.getTaskMethodByName(ParameterTestTasks.class, "test-native-arr");
        Parameter parameter = taskMethod.getParameters()[0];
        LHTaskParameter taskParameter = new LHTaskParameter(parameter, LHTypeAdapterRegistry.empty(), Map.of());

        VariableDef actualVariableDef = taskParameter.getVariableDef();
        VariableDef expectedVariableDef = VariableDef.newBuilder()
                .setName("param1")
                .setTypeDef(TypeDefinition.newBuilder()
                        .setInlineArrayDef(InlineArrayDef.newBuilder()
                                .setArrayType(TypeDefinition.newBuilder()
                                        .setPrimitiveType(VariableType.STR)
                                        .build()))
                        .build())
                .build();

        assertThat(actualVariableDef).isEqualTo(expectedVariableDef);
    }

    @Test
    public void shouldHandleTypeAdaptedLHParameterType() {
        LHTypeAdapterRegistry typeAdapterRegistry =
                LHTypeAdapterRegistry.from(Map.of(UUID.class, new LHStringAdapter<UUID>() {
                    @Override
                    public Class<UUID> getTypeClass() {
                        return UUID.class;
                    }

                    @Override
                    public String toString(UUID src) {
                        // TODO Auto-generated method stub
                        throw new UnsupportedOperationException("Unimplemented method 'toString'");
                    }

                    @Override
                    public UUID fromString(String src) {
                        // TODO Auto-generated method stub
                        throw new UnsupportedOperationException("Unimplemented method 'fromString'");
                    }
                }));

        Method taskMethod = TestReflection.getTaskMethodByName(ParameterTestTasks.class, "test-type-adapted-method");
        Parameter parameter = taskMethod.getParameters()[0];
        LHTaskParameter taskParameter = new LHTaskParameter(parameter, typeAdapterRegistry, Map.of());

        VariableDef actualVariableDef = taskParameter.getVariableDef();
        VariableDef expectedVariableDef = VariableDef.newBuilder()
                .setName("param1")
                .setTypeDef(TypeDefinition.newBuilder()
                        .setPrimitiveType(VariableType.STR)
                        .build())
                .build();

        assertThat(actualVariableDef).isEqualTo(expectedVariableDef);
    }

    @Test
    public void shouldHandleMaskedParameter() {
        Method taskMethod = TestReflection.getTaskMethodByName(ParameterTestTasks.class, "test-masked-param");
        Parameter parameter = taskMethod.getParameters()[0];
        LHTaskParameter taskParameter = new LHTaskParameter(parameter, LHTypeAdapterRegistry.empty(), Map.of());

        assertThat(taskParameter.getVariableDef().getTypeDef().getMasked()).isTrue();
    }

    @Test
    public void shouldInferInlineStructParameter() {
        Method taskMethod = TestReflection.getTaskMethodByName(ParameterTestTasks.class, "test-inline-struct-param");
        Parameter parameter = taskMethod.getParameters()[0];
        LHTaskParameter taskParameter = new LHTaskParameter(parameter, LHTypeAdapterRegistry.empty(), Map.of());

        VariableDef actualVariableDef = taskParameter.getVariableDef();
        VariableDef expectedVariableDef = VariableDef.newBuilder()
                .setName("param1")
                .setTypeDef(TypeDefinition.newBuilder()
                        .setStructDefId(
                                StructDefId.newBuilder().setName("customer").setVersion(-1))
                        .build())
                .build();

        assertThat(actualVariableDef).isEqualTo(expectedVariableDef);
    }

    @Test
    void shouldInferInlineStructSchemaForAnnotatedPojoParameter() {
        Method taskMethod = TestReflection.getTaskMethodByName(ParameterTestTasks.class, "inline-pojo-param");
        Parameter parameter = taskMethod.getParameters()[0];

        TypeDefinition typeDef = new LHTaskParameter(parameter, LHTypeAdapterRegistry.empty(), Map.of())
                .getVariableDef()
                .getTypeDef();

        assertThat(typeDef.getDefinedTypeCase()).isEqualTo(TypeDefinition.DefinedTypeCase.INLINE_STRUCT_DEF);
        assertThat(typeDef.getInlineStructDef()
                        .getFieldsOrThrow("street")
                        .getFieldType()
                        .getPrimitiveType())
                .isEqualTo(VariableType.STR);
    }

    @Test
    void shouldResolvePlaceholdersForInlineStructTypes() {
        Map<String, String> placeholderValues = Map.of("inputStruct", "customer-request");

        Method taskMethod =
                TestReflection.getTaskMethodByName(ParameterTestTasks.class, "inline-struct-placeholder-task");
        Parameter parameter = taskMethod.getParameters()[0];
        LHTaskParameter taskParameter =
                new LHTaskParameter(parameter, LHTypeAdapterRegistry.empty(), placeholderValues);

        TypeDefinition inputTypeDef = taskParameter.getVariableDef().getTypeDef();

        assertThat(inputTypeDef.getStructDefId().getName()).isEqualTo("customer-request");
    }

    @Test
    void shouldFailWhenInlineStructTypeIsMissingStructDefName() {
        Method taskMethod = TestReflection.getTaskMethodByName(ParameterTestTasks.class, "inline-struct-invalid-task");
        Parameter parameter = taskMethod.getParameters()[0];

        assertThatThrownBy(() -> {
                    new LHTaskParameter(parameter, LHTypeAdapterRegistry.empty(), Map.of());
                })
                .isInstanceOf(TaskSchemaMismatchError.class)
                .hasMessageContaining("InlineStruct parameters must declare @LHType(structDefName = \"...\")");
    }

    @Test
    void shouldFailWhenStructDefNameIsUsedOnNonInlineStructParameter() {
        Method taskMethod =
                TestReflection.getTaskMethodByName(ParameterTestTasks.class, "non-inline-structdef-invalid-task");
        Parameter parameter = taskMethod.getParameters()[0];

        assertThatThrownBy(() -> {
                    new LHTaskParameter(parameter, LHTypeAdapterRegistry.empty(), Map.of());
                })
                .isInstanceOf(TaskSchemaMismatchError.class)
                .hasMessageContaining("@LHType(structDefName = ...) can only be used on InlineStruct");
    }

    @Test
    void shouldFailWhenIsLHArrayUsedOnNonArrayParameter() {
        Method taskMethod =
                TestReflection.getTaskMethodByName(ParameterTestTasks.class, "non-array-lh-array-invalid-task");
        Parameter parameter = taskMethod.getParameters()[0];

        assertThatThrownBy(() -> {
                    new LHTaskParameter(parameter, LHTypeAdapterRegistry.empty(), Map.of());
                })
                .isInstanceOf(TaskSchemaMismatchError.class)
                .hasMessageContaining("@LHType(isLHArray = true) can only be used on array parameters");
    }

    @Test
    void shouldResolveNativeArrayPojoElementAsInlineStruct() {
        Method taskMethod = TestReflection.getTaskMethodByName(ParameterTestTasks.class, "invalid-native-arr-pojo");
        Parameter parameter = taskMethod.getParameters()[0];

        TypeDefinition elementType = new LHTaskParameter(parameter, LHTypeAdapterRegistry.empty(), Map.of())
                .getVariableDef()
                .getTypeDef()
                .getInlineArrayDef()
                .getArrayType();

        assertThat(elementType.getDefinedTypeCase()).isEqualTo(TypeDefinition.DefinedTypeCase.INLINE_STRUCT_DEF);
    }

    @Test
    void shouldFailWhenNativeArrayElementAdapterResolvesToJsonArr() {
        Method taskMethod =
                TestReflection.getTaskMethodByName(ParameterTestTasks.class, "invalid-native-arr-adapter-json");
        Parameter parameter = taskMethod.getParameters()[0];

        LHTypeAdapterRegistry typeAdapterRegistry =
                LHTypeAdapterRegistry.from(Map.of(UUID.class, new LHJsonArrAdapter<UUID>() {
                    @Override
                    public String toJsonArr(UUID src) {
                        return "[]";
                    }

                    @Override
                    public UUID fromJsonArr(String src) {
                        return UUID.randomUUID();
                    }

                    @Override
                    public Class<UUID> getTypeClass() {
                        return UUID.class;
                    }
                }));

        assertThatThrownBy(() -> {
                    new LHTaskParameter(parameter, typeAdapterRegistry, Map.of());
                })
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Forbidden JSON type: JSON_ARR");
    }

    @Test
    public void shouldHandleNativeMapTaskParameter() {
        Method taskMethod = TestReflection.getTaskMethodByName(ParameterTestTasks.class, "test-native-map");
        Parameter parameter = taskMethod.getParameters()[0];
        LHTaskParameter taskParameter = new LHTaskParameter(parameter, LHTypeAdapterRegistry.empty(), Map.of());

        VariableDef actualVariableDef = taskParameter.getVariableDef();
        VariableDef expectedVariableDef = VariableDef.newBuilder()
                .setName("param1")
                .setTypeDef(TypeDefinition.newBuilder()
                        .setInlineMapDef(InlineMapDef.newBuilder()
                                .setKeyType(TypeDefinition.newBuilder()
                                        .setPrimitiveType(VariableType.STR)
                                        .build())
                                .setValueType(TypeDefinition.newBuilder()
                                        .setPrimitiveType(VariableType.INT)
                                        .build()))
                        .build())
                .build();

        assertThat(actualVariableDef).isEqualTo(expectedVariableDef);
    }

    @Test
    void shouldFailWhenIsLHMapUsedOnNonMapParameter() {
        Method taskMethod = TestReflection.getTaskMethodByName(ParameterTestTasks.class, "non-map-lh-map-invalid-task");
        Parameter parameter = taskMethod.getParameters()[0];

        assertThatThrownBy(() -> {
                    new LHTaskParameter(parameter, LHTypeAdapterRegistry.empty(), Map.of());
                })
                .isInstanceOf(TaskSchemaMismatchError.class)
                .hasMessageContaining("@LHType(isLHMap = true) can only be used on Map parameters");
    }

    @Test
    public void shouldHandleNativeEnumTaskParameter() {
        Method taskMethod = TestReflection.getTaskMethodByName(ParameterTestTasks.class, "test-native-enum");
        Parameter parameter = taskMethod.getParameters()[0];
        LHTaskParameter taskParameter = new LHTaskParameter(parameter, LHTypeAdapterRegistry.empty(), Map.of());

        VariableDef actualVariableDef = taskParameter.getVariableDef();
        VariableDef expectedVariableDef = VariableDef.newBuilder()
                .setName("param1")
                .setTypeDef(TypeDefinition.newBuilder()
                        .setMasked(true)
                        .setInlineEnumDef(InlineEnumDef.newBuilder()
                                .addMembers(EnumMemberDef.newBuilder()
                                        .setName("NORTH")
                                        .setBackingValue(0))
                                .addMembers(EnumMemberDef.newBuilder()
                                        .setName("EAST")
                                        .setBackingValue(10))
                                .addMembers(EnumMemberDef.newBuilder()
                                        .setName("SOUTH")
                                        .setBackingValue(11))))
                .build();

        assertThat(actualVariableDef).isEqualTo(expectedVariableDef);
    }

    @Test
    public void shouldKeepUnannotatedEnumParameterAsJsonObject() {
        Method taskMethod = TestReflection.getTaskMethodByName(ParameterTestTasks.class, "test-json-enum");
        Parameter parameter = taskMethod.getParameters()[0];
        LHTaskParameter taskParameter = new LHTaskParameter(parameter, LHTypeAdapterRegistry.empty(), Map.of());

        VariableDef actualVariableDef = taskParameter.getVariableDef();
        VariableDef expectedVariableDef = VariableDef.newBuilder()
                .setName("param1")
                .setTypeDef(TypeDefinition.newBuilder().setPrimitiveType(VariableType.JSON_OBJ))
                .build();

        assertThat(actualVariableDef).isEqualTo(expectedVariableDef);
    }

    @Test
    void shouldFailWhenEnumParameterAlsoOptsIntoInlineStruct() {
        Method taskMethod =
                TestReflection.getTaskMethodByName(ParameterTestTasks.class, "conflicting-inline-enum-task");
        Parameter parameter = taskMethod.getParameters()[0];

        assertThatThrownBy(() -> {
                    new LHTaskParameter(parameter, LHTypeAdapterRegistry.empty(), Map.of());
                })
                .isInstanceOf(TaskSchemaMismatchError.class)
                .hasMessageContaining("@LHType(isInlineStruct = true) requires an unannotated POJO");
    }

    @Test
    public void shouldRejectInlineEnumOnNonEnumParameter() {
        Method taskMethod = TestReflection.getTaskMethodByName(ParameterTestTasks.class, "non-enum-inline-enum-task");
        Parameter parameter = taskMethod.getParameters()[0];

        assertThatThrownBy(() -> new LHTaskParameter(parameter, LHTypeAdapterRegistry.empty(), Map.of()))
                .isInstanceOf(TaskSchemaMismatchError.class)
                .hasMessageContaining("@LHType(isInlineEnum = true) requires a Java enum");
    }

    @Test
    public void shouldFailWhenInlineEnumParameterHasRegisteredTypeAdapter() {
        Method taskMethod = TestReflection.getTaskMethodByName(ParameterTestTasks.class, "test-native-enum");
        Parameter parameter = taskMethod.getParameters()[0];
        LHTypeAdapterRegistry typeAdapterRegistry =
                LHTypeAdapterRegistry.from(Map.of(Direction.class, new LHStringAdapter<Direction>() {
                    @Override
                    public String toString(Direction src) {
                        return src.name();
                    }

                    @Override
                    public Direction fromString(String src) {
                        return Direction.valueOf(src);
                    }

                    @Override
                    public Class<Direction> getTypeClass() {
                        return Direction.class;
                    }
                }));

        assertThatThrownBy(() -> new LHTaskParameter(parameter, typeAdapterRegistry, Map.of()))
                .isInstanceOf(TaskSchemaMismatchError.class)
                .hasMessageContaining("@LHType(isInlineEnum = true) conflicts with resolved type");
    }
}
