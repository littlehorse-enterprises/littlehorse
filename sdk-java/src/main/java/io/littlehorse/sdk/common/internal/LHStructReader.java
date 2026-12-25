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
import java.lang.reflect.Constructor;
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
        LHClassType type = resolveStructType(struct, clazz, typeAdapterRegistry, placeholderValues);
        LHStructSchema.validateSelections(struct.getStruct(), LHStructSchema.definition(type));
        try {
            return clazz.isRecord()
                    ? deserializeRecord(struct, type, typeAdapterRegistry, placeholderValues)
                    : deserializePojo(struct, type, typeAdapterRegistry, placeholderValues);
        } catch (ReflectiveOperationException
                | IntrospectionException
                | IllegalArgumentException
                | SecurityException e) {
            throw new LHSerdeException(e, "Failed deserializing Struct into Object");
        }
    }

    private static LHClassType resolveStructType(
            Struct struct,
            Class<?> clazz,
            LHTypeAdapterRegistry typeAdapterRegistry,
            Map<String, String> placeholderValues) {
        LHClassType.ResolutionContext context = struct.hasStructDefId()
                ? LHClassType.ResolutionContext.VALUE
                : LHClassType.ResolutionContext.STRUCT_MEMBER;
        LHClassType type = LHClassType.resolve(clazz, typeAdapterRegistry, placeholderValues, context);
        if (!(type instanceof LHStructDefType) && !(type instanceof LHInlineStructDefType)) {
            throw new LHSerdeException("Failed deserializing Struct into class of type: " + type);
        }
        return type;
    }

    private static Object deserializePojo(
            Struct struct,
            LHClassType lhClassType,
            LHTypeAdapterRegistry typeAdapterRegistry,
            Map<String, String> placeholderValues)
            throws ReflectiveOperationException, IntrospectionException {
        Object structObject = lhClassType.createInstance();
        List<LHStructProperty> structProperties = lhClassType instanceof LHStructDefType
                ? ((LHStructDefType) lhClassType).getStructProperties()
                : ((LHInlineStructDefType) lhClassType).getStructProperties();

        for (LHStructProperty property : structProperties) {
            String fieldName = property.getFieldName();
            if (isOneof(property)) {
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
                                fieldName, lhClassType.getClassType().getName()));
            }

            VariableValue fieldValue =
                    struct.getStruct().getFieldsMap().get(fieldName).getValue();

            property.setValueTo(structObject, fieldValue, typeAdapterRegistry, placeholderValues);
        }

        return structObject;
    }

    private static Object deserializeRecord(
            Struct struct,
            LHClassType lhClassType,
            LHTypeAdapterRegistry typeAdapterRegistry,
            Map<String, String> placeholderValues)
            throws ReflectiveOperationException, IntrospectionException {
        Class<?> clazz = lhClassType.getClassType();
        Set<String> availableFields = struct.getStruct().getFieldsMap().keySet();
        Map<String, LHStructProperty> byPropertyName = resolveRecordProperties(lhClassType, availableFields);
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
            if (isOneof(property)) {
                VariableValue value = oneofPropertyValue(struct, property, typeAdapterRegistry);
                canonicalArgValues[i] =
                        value == null ? null : property.deserializeValue(value, typeAdapterRegistry, placeholderValues);
                continue;
            }
            if (!struct.getStruct().containsFields(fieldName)) {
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

        return invokeRecordConstructor(clazz, canonicalArgTypes, canonicalArgValues);
    }

    private static Map<String, LHStructProperty> resolveRecordProperties(
            LHClassType lhClassType, Set<String> wireFields) throws IntrospectionException {
        List<LHStructProperty> structProperties = lhClassType instanceof LHStructDefType
                ? ((LHStructDefType) lhClassType).getStructProperties()
                : ((LHInlineStructDefType) lhClassType).getRecordReadProperties(wireFields);
        Map<String, LHStructProperty> byPropertyName = new HashMap<>();

        for (LHStructProperty property : structProperties) {
            byPropertyName.put(property.getPropertyName(), property);
        }
        return byPropertyName;
    }

    private static Object invokeRecordConstructor(
            Class<?> clazz, Class<?>[] canonicalArgTypes, Object[] canonicalArgValues)
            throws ReflectiveOperationException {
        Constructor<?> constructor = clazz.getDeclaredConstructor(canonicalArgTypes);
        // Preserve the package access the original reader had in LHLibUtil.
        if (!constructor.canAccess(null)
                && clazz.getPackage() == LHLibUtil.class.getPackage()
                && !Modifier.isPrivate(constructor.getModifiers())) {
            constructor.trySetAccessible();
        }
        return constructor.newInstance(canonicalArgValues);
    }

    private static boolean isOneof(LHStructProperty property) {
        return property.isOneofHelper() || property.getOneofGroup() != null;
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
