package io.littlehorse.sdk.common.internal;

import io.littlehorse.sdk.common.LHLibUtil;
import io.littlehorse.sdk.common.adapter.LHTypeAdapterRegistry;
import io.littlehorse.sdk.common.exception.LHSerdeException;
import io.littlehorse.sdk.common.proto.InlineStruct;
import io.littlehorse.sdk.common.proto.Struct;
import io.littlehorse.sdk.common.proto.VariableValue;
import io.littlehorse.sdk.wfsdk.internal.structdefutil.LHClassType;
import io.littlehorse.sdk.wfsdk.internal.structdefutil.LHInlineStructDefType;
import io.littlehorse.sdk.wfsdk.internal.structdefutil.LHStructDefType;
import io.littlehorse.sdk.wfsdk.internal.structdefutil.LHStructProperty;
import io.littlehorse.sdk.wfsdk.internal.structdefutil.LHStructSchema;
import java.beans.IntrospectionException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class LHStructReader {
    private LHStructReader() {}

    static Object deserializeStructToObject(
            Struct struct,
            Class<?> clazz,
            LHTypeAdapterRegistry typeAdapterRegistry,
            Map<String, String> placeholderValues)
            throws LHSerdeException {
        LHClassType lhClassType = struct.hasStructDefId()
                ? LHClassType.resolve(
                        clazz, typeAdapterRegistry, placeholderValues, LHClassType.ResolutionContext.VALUE)
                : LHClassType.resolve(
                        clazz, typeAdapterRegistry, placeholderValues, LHClassType.ResolutionContext.STRUCT_MEMBER);

        if (!(lhClassType instanceof LHStructDefType) && !(lhClassType instanceof LHInlineStructDefType)) {
            throw new LHSerdeException("Failed deserializing Struct into class of type: " + lhClassType);
        }

        LHStructSchema.validateSelections(struct.getStruct(), LHStructSchema.definition(lhClassType));
        try {
            if (clazz.isRecord()) {
                return deserializeStructToRecord(struct, clazz, lhClassType, typeAdapterRegistry, placeholderValues);
            }

            Object structObject = lhClassType.createInstance();
            List<LHStructProperty> structProperties = lhClassType instanceof LHStructDefType
                    ? ((LHStructDefType) lhClassType).getStructProperties()
                    : ((LHInlineStructDefType) lhClassType).getStructProperties();

            for (LHStructProperty property : structProperties) {
                String fieldName = property.getFieldName();
                if (property.isOneofHelper() || property.getOneofGroup() != null) {
                    VariableValue value = oneofPropertyValue(struct, property, typeAdapterRegistry);
                    // Omitted alternatives stay null; oneof alternatives cannot have defaults.
                    if (value != null) property.setValueTo(structObject, value, typeAdapterRegistry, placeholderValues);
                    continue;
                }
                if (!struct.getStruct().containsFields(fieldName)) {
                    throw new LHSerdeException(
                            null,
                            String.format(
                                    "Failed deserializing VariableValue into Struct because no such field [%s] exists on class [%s]",
                                    fieldName, clazz.getName()));
                }

                VariableValue fieldValue =
                        struct.getStruct().getFieldsMap().get(fieldName).getValue();

                property.setValueTo(structObject, fieldValue, typeAdapterRegistry, placeholderValues);
            }

            return structObject;
        } catch (InstantiationException
                | IllegalAccessException
                | IllegalArgumentException
                | InvocationTargetException
                | NoSuchMethodException
                | IntrospectionException
                | SecurityException e) {
            throw new LHSerdeException(e, "Failed deserializing Struct into Object");
        }
    }

    private static Object deserializeStructToRecord(
            Struct struct,
            Class<?> clazz,
            LHClassType lhClassType,
            LHTypeAdapterRegistry typeAdapterRegistry,
            Map<String, String> placeholderValues)
            throws LHSerdeException, IntrospectionException, NoSuchMethodException, InvocationTargetException,
                    InstantiationException, IllegalAccessException {
        List<LHStructProperty> structProperties = lhClassType instanceof LHStructDefType
                ? ((LHStructDefType) lhClassType).getStructProperties()
                : ((LHInlineStructDefType) lhClassType)
                        .getRecordReadProperties(
                                struct.getStruct().getFieldsMap().keySet());
        Map<String, LHStructProperty> byPropertyName = new HashMap<>();

        for (LHStructProperty property : structProperties) {
            byPropertyName.put(property.getPropertyName(), property);
        }

        RecordComponent[] recordComponents = clazz.getRecordComponents();
        Class<?>[] canonicalArgTypes = new Class<?>[recordComponents.length];
        Object[] canonicalArgValues = new Object[recordComponents.length];

        for (int i = 0; i < recordComponents.length; i++) {
            RecordComponent recordComponent = recordComponents[i];
            LHStructProperty property = byPropertyName.get(recordComponent.getName());
            canonicalArgTypes[i] = recordComponent.getType();

            if (property == null) {
                canonicalArgValues[i] = defaultValueForType(recordComponent.getType());
                continue;
            }

            String fieldName = property.getFieldName();
            if (property.isOneofHelper() || property.getOneofGroup() != null) {
                VariableValue value = oneofPropertyValue(struct, property, typeAdapterRegistry);
                canonicalArgValues[i] =
                        value == null ? null : property.deserializeValue(value, typeAdapterRegistry, placeholderValues);
                continue;
            }
            if (!struct.getStruct().containsFields(fieldName)) {
                Set<String> availableFields = struct.getStruct().getFieldsMap().keySet();
                throw new LHSerdeException(
                        null,
                        String.format(
                                "Failed deserializing VariableValue into Struct: expected field [%s] on class [%s] not found in Struct. "
                                        + "Available fields in Struct: %s",
                                fieldName, clazz.getName(), availableFields));
            }

            VariableValue fieldValue =
                    struct.getStruct().getFieldsMap().get(fieldName).getValue();
            canonicalArgValues[i] = property.deserializeValue(fieldValue, typeAdapterRegistry, placeholderValues);
        }

        java.lang.reflect.Constructor<?> cons = clazz.getDeclaredConstructor(canonicalArgTypes);
        // Preserve the package access the original reader had in LHLibUtil.
        if (!cons.canAccess(null)
                && clazz.getPackage() == LHLibUtil.class.getPackage()
                && !Modifier.isPrivate(cons.getModifiers())) {
            cons.trySetAccessible();
        }
        return cons.newInstance(canonicalArgValues);
    }

    private static VariableValue oneofPropertyValue(
            Struct struct, LHStructProperty property, LHTypeAdapterRegistry registry) {
        if (!property.isOneofHelper()) {
            return struct.getStruct().containsFields(property.getFieldName())
                    ? struct.getStruct()
                            .getFieldsOrThrow(property.getFieldName())
                            .getValue()
                    : null;
        }
        InlineStruct.Builder helper = InlineStruct.newBuilder();
        LHStructSchema.definition(property.getPropertyType(registry))
                .getFieldsMap()
                .keySet()
                .forEach(name -> {
                    if (struct.getStruct().containsFields(name))
                        helper.putFields(name, struct.getStruct().getFieldsOrThrow(name));
                });
        return VariableValue.newBuilder()
                .setStruct(Struct.newBuilder().setStruct(helper))
                .build();
    }

    // Ignored record components still need an argument for the canonical constructor.
    private static Object defaultValueForType(Class<?> type) {
        if (!type.isPrimitive()) return null;

        if (type == boolean.class) return false;
        if (type == byte.class) return (byte) 0;
        if (type == char.class) return (char) 0;
        if (type == short.class) return (short) 0;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == float.class) return 0.0f;
        if (type == double.class) return 0.0d;

        return null;
    }
}
