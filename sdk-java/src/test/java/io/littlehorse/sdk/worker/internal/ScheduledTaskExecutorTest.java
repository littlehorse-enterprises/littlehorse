package io.littlehorse.sdk.worker.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.littlehorse.sdk.common.adapter.LHTypeAdapterRegistry;
import io.littlehorse.sdk.common.exception.InputVarSubstitutionException;
import io.littlehorse.sdk.common.proto.InlineStruct;
import io.littlehorse.sdk.common.proto.ReturnType;
import io.littlehorse.sdk.common.proto.ScheduledTask;
import io.littlehorse.sdk.common.proto.StructDefId;
import io.littlehorse.sdk.common.proto.StructField;
import io.littlehorse.sdk.common.proto.TaskDef;
import io.littlehorse.sdk.common.proto.TypeDefinition;
import io.littlehorse.sdk.common.proto.VariableValue;
import io.littlehorse.sdk.testutils.Direction;
import io.littlehorse.sdk.worker.LHStructDef;
import io.littlehorse.sdk.worker.LHType;
import io.littlehorse.sdk.worker.WorkerContext;
import io.littlehorse.sdk.worker.internal.util.VariableMapping;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

public class ScheduledTaskExecutorTest {

    private static class ReturnTasks {
        @LHType(isLHArray = true)
        public Long[] nativeArrayReturn() {
            return new Long[] {1L, 2L, 3L};
        }

        public Long[] jsonArrayReturn() {
            return new Long[] {1L, 2L, 3L};
        }

        public PlaceholderStruct placeholderStructReturn() {
            PlaceholderStruct out = new PlaceholderStruct();
            out.setName("Eve");
            return out;
        }

        public InlineStruct returnInlineStruct() {
            return InlineStruct.newBuilder()
                    .putFields(
                            "name",
                            StructField.newBuilder()
                                    .setValue(VariableValue.newBuilder().setStr("Han"))
                                    .build())
                    .build();
        }

        @LHType(structDefName = "${customerStructName}")
        public InlineStruct returnInlineStructWithPlaceholderAnnotation() {
            return InlineStruct.newBuilder()
                    .putFields(
                            "name",
                            StructField.newBuilder()
                                    .setValue(VariableValue.newBuilder().setStr("Leia"))
                                    .build())
                    .build();
        }

        @LHType(isInlineStruct = true)
        public InlineAddress inlinePojoReturn() {
            InlineAddress address = new InlineAddress();
            address.setStreet("123 Main St");
            return address;
        }

        public InlineAddress jsonPojoReturn() {
            InlineAddress address = new InlineAddress();
            address.setStreet("123 Main St");
            return address;
        }

        @LHType(isLHMap = true)
        public Map<String, InlineAddress> nativeMapReturn() {
            InlineAddress address = new InlineAddress();
            address.setStreet("123 Main St");
            return Map.of("home", address);
        }

        public String primitiveInput(long value) {
            return "value:" + value;
        }

        @LHType(isInlineEnum = true)
        public Direction enumReturn() {
            return Direction.SOUTH;
        }

        public Direction legacyEnumReturn() {
            return Direction.SOUTH;
        }

        @LHType(isLHArray = true)
        public Direction[] enumArrayReturn() {
            return new Direction[] {Direction.SOUTH, Direction.NORTH};
        }
    }

    @LHStructDef("${company}-customer")
    public static class PlaceholderStruct {
        private String name;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }
    }

    public static class InlineAddress {
        private String street;

        public String getStreet() {
            return street;
        }

        public void setStreet(String street) {
            this.street = street;
        }
    }

    @Test
    void shouldSerializeReturnAsNativeArrayWhenAnnotated() throws Exception {
        ScheduledTaskExecutor executor = new ScheduledTaskExecutor(null, null, LHTypeAdapterRegistry.empty(), null);

        Method method = ReturnTasks.class.getMethod("nativeArrayReturn");
        VariableValue out = executor.serializeResult(new ReturnTasks().nativeArrayReturn(), method);

        assertThat(out.getValueCase()).isEqualTo(VariableValue.ValueCase.ARRAY);
        assertThat(out.getArray().getItemsCount()).isEqualTo(3);
        assertThat(out.getArray().getItems(0).getInt()).isEqualTo(1L);
    }

    @Test
    void shouldSerializeAnnotatedPojoReturnAsInlineStruct() throws Exception {
        ScheduledTaskExecutor executor = new ScheduledTaskExecutor(null, null, LHTypeAdapterRegistry.empty(), null);
        Method method = ReturnTasks.class.getMethod("inlinePojoReturn");
        InlineAddress address = new InlineAddress();
        address.setStreet("123 Main St");

        VariableValue out = executor.serializeResult(address, method);

        assertThat(out.getValueCase()).isEqualTo(VariableValue.ValueCase.STRUCT);
        assertThat(out.getStruct().hasStructDefId()).isFalse();
        assertThat(out.getStruct()
                        .getStruct()
                        .getFieldsOrThrow("street")
                        .getValue()
                        .getStr())
                .isEqualTo("123 Main St");
    }

    @Test
    void shouldKeepUnannotatedPojoReturnAsJsonObject() throws Exception {
        ScheduledTaskExecutor executor = new ScheduledTaskExecutor(null, null, LHTypeAdapterRegistry.empty(), null);
        Method method = ReturnTasks.class.getMethod("jsonPojoReturn");

        VariableValue out = executor.serializeResult(new ReturnTasks().jsonPojoReturn(), method);

        assertThat(out.getValueCase()).isEqualTo(VariableValue.ValueCase.JSON_OBJ);
    }

    @Test
    void shouldSerializeInlinePojoValuesInNativeMapReturn() throws Exception {
        ScheduledTaskExecutor executor = new ScheduledTaskExecutor(null, null, LHTypeAdapterRegistry.empty(), null);
        Method method = ReturnTasks.class.getMethod("nativeMapReturn");

        VariableValue out = executor.serializeResult(new ReturnTasks().nativeMapReturn(), method);

        VariableValue value = out.getMap().getEntries(0).getValue();
        assertThat(value.getValueCase()).isEqualTo(VariableValue.ValueCase.STRUCT);
        assertThat(value.getStruct().hasStructDefId()).isFalse();
        assertThat(value.getStruct()
                        .getStruct()
                        .getFieldsOrThrow("street")
                        .getValue()
                        .getStr())
                .isEqualTo("123 Main St");
    }

    @Test
    void shouldKeepJsonArraySerializationWhenNotAnnotated() throws Exception {
        ScheduledTaskExecutor executor = new ScheduledTaskExecutor(null, null, LHTypeAdapterRegistry.empty(), null);

        Method method = ReturnTasks.class.getMethod("jsonArrayReturn");
        VariableValue out = executor.serializeResult(new ReturnTasks().jsonArrayReturn(), method);

        assertThat(out.getValueCase()).isEqualTo(VariableValue.ValueCase.JSON_ARR);
    }

    @Test
    void shouldResolvePlaceholderInStructReturn() throws Exception {
        ScheduledTaskExecutor executor =
                new ScheduledTaskExecutor(null, null, LHTypeAdapterRegistry.empty(), null, Map.of("company", "acme"));

        Method method = ReturnTasks.class.getMethod("placeholderStructReturn");
        VariableValue out = executor.serializeResult(new ReturnTasks().placeholderStructReturn(), method);

        assertThat(out.getValueCase()).isEqualTo(VariableValue.ValueCase.STRUCT);
        assertThat(out.getStruct().getStructDefId().getName()).isEqualTo("acme-customer");
        assertThat(out.getStruct()
                        .getStruct()
                        .getFieldsMap()
                        .get("name")
                        .getValue()
                        .getStr())
                .isEqualTo("Eve");
    }

    @Test
    void shouldSerializeInlineStructReturnValueUsingTaskDefReturnType() throws Exception {
        TaskDef taskDef = taskDefWithStructReturn("acme-customer");
        ScheduledTaskExecutor executor =
                new ScheduledTaskExecutor(null, null, LHTypeAdapterRegistry.empty(), taskDef, Map.of());

        Method method = ReturnTasks.class.getMethod("returnInlineStruct");
        VariableValue out = executor.serializeResult(new ReturnTasks().returnInlineStruct(), method);

        assertThat(out.getValueCase()).isEqualTo(VariableValue.ValueCase.STRUCT);
        assertThat(out.getStruct().getStructDefId().getName()).isEqualTo("acme-customer");
        assertThat(out.getStruct()
                        .getStruct()
                        .getFieldsMap()
                        .get("name")
                        .getValue()
                        .getStr())
                .isEqualTo("Han");
    }

    @Test
    void shouldSerializeInlineStructReturnWithUnresolvedPlaceholderAnnotation() throws Exception {
        // Regression: the InlineStruct return path serializes using the server-registered TaskDef
        // return type, so it must not attempt to resolve the "${...}" placeholder on the return-type
        // annotation. Even with an empty placeholder map, serialization must succeed rather than throw.
        TaskDef taskDef = taskDefWithStructReturn("acme-customer");
        ScheduledTaskExecutor executor =
                new ScheduledTaskExecutor(null, null, LHTypeAdapterRegistry.empty(), taskDef, Map.of());

        Method method = ReturnTasks.class.getMethod("returnInlineStructWithPlaceholderAnnotation");
        VariableValue out =
                executor.serializeResult(new ReturnTasks().returnInlineStructWithPlaceholderAnnotation(), method);

        assertThat(out.getValueCase()).isEqualTo(VariableValue.ValueCase.STRUCT);
        assertThat(out.getStruct().getStructDefId().getName()).isEqualTo("acme-customer");
        assertThat(out.getStruct()
                        .getStruct()
                        .getFieldsMap()
                        .get("name")
                        .getValue()
                        .getStr())
                .isEqualTo("Leia");
    }

    @Test
    void shouldFailFastWhenPrimitiveParamReceivesNullDuringInvoke() throws Exception {
        ScheduledTaskExecutor executor = new ScheduledTaskExecutor(null, null, LHTypeAdapterRegistry.empty(), null);
        Method invokeMethod = ScheduledTaskExecutor.class.getDeclaredMethod(
                "invoke", ScheduledTask.class, WorkerContext.class, List.class, Object.class, Method.class);
        invokeMethod.setAccessible(true);

        Method taskMethod = ReturnTasks.class.getMethod("primitiveInput", long.class);
        VariableMapping mapping = mock(VariableMapping.class);
        when(mapping.assign(any())).thenReturn(null);

        assertThatThrownBy(() -> invokeMethod.invoke(
                        executor,
                        ScheduledTask.newBuilder().build(),
                        null,
                        List.of(mapping),
                        new ReturnTasks(),
                        taskMethod))
                .isInstanceOf(InvocationTargetException.class)
                .cause()
                .isInstanceOf(InputVarSubstitutionException.class)
                .hasMessageContaining("Primitive parameters cannot accept null");
    }

    @Test
    void shouldSerializeAnnotatedEnumReturnAsNativeEnum() throws Exception {
        ScheduledTaskExecutor executor = new ScheduledTaskExecutor(null, null, LHTypeAdapterRegistry.empty(), null);
        Method method = ReturnTasks.class.getMethod("enumReturn");

        VariableValue out = executor.serializeResult(new ReturnTasks().enumReturn(), method);

        assertThat(out.getValueCase()).isEqualTo(VariableValue.ValueCase.ENUM);
        assertThat(out.getEnum().getName()).isEqualTo("SOUTH");
    }

    @Test
    void shouldSerializeNullAnnotatedEnumReturnAsUnsetValue() throws Exception {
        ScheduledTaskExecutor executor = new ScheduledTaskExecutor(null, null, LHTypeAdapterRegistry.empty(), null);
        Method method = ReturnTasks.class.getMethod("enumReturn");

        VariableValue out = executor.serializeResult(null, method);

        assertThat(out.getValueCase()).isEqualTo(VariableValue.ValueCase.VALUE_NOT_SET);
    }

    @Test
    void shouldSerializeUnannotatedEnumReturnAsEnum() throws Exception {
        ScheduledTaskExecutor executor = new ScheduledTaskExecutor(null, null, LHTypeAdapterRegistry.empty(), null);
        Method method = ReturnTasks.class.getMethod("legacyEnumReturn");

        VariableValue out = executor.serializeResult(new ReturnTasks().legacyEnumReturn(), method);

        assertThat(out.getValueCase()).isEqualTo(VariableValue.ValueCase.ENUM);
        assertThat(out.getEnum().getName()).isEqualTo("SOUTH");
    }

    @Test
    void shouldSerializeLHEnumArrayItemsAsEnum() throws Exception {
        ScheduledTaskExecutor executor = new ScheduledTaskExecutor(null, null, LHTypeAdapterRegistry.empty(), null);
        Method method = ReturnTasks.class.getMethod("enumArrayReturn");

        VariableValue out = executor.serializeResult(new ReturnTasks().enumArrayReturn(), method);

        assertThat(out.getArray().getItemsList())
                .extracting(item -> item.getEnum().getName())
                .containsExactly("SOUTH", "NORTH");
    }

    private static TaskDef taskDefWithStructReturn(String structDefName) {
        return TaskDef.newBuilder()
                .setReturnType(ReturnType.newBuilder()
                        .setReturnType(TypeDefinition.newBuilder()
                                .setStructDefId(StructDefId.newBuilder().setName(structDefName))))
                .build();
    }
}
