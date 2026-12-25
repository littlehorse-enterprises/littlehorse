package io.littlehorse.sdk.common.internal;

import com.google.protobuf.ByteString;
import com.google.protobuf.Timestamp;
import io.littlehorse.sdk.common.LHLibUtil;
import io.littlehorse.sdk.common.LHVariableMapper;
import io.littlehorse.sdk.common.adapter.LHBooleanAdapter;
import io.littlehorse.sdk.common.adapter.LHBytesAdapter;
import io.littlehorse.sdk.common.adapter.LHDoubleAdapter;
import io.littlehorse.sdk.common.adapter.LHIntegerAdapter;
import io.littlehorse.sdk.common.adapter.LHJsonArrAdapter;
import io.littlehorse.sdk.common.adapter.LHJsonObjAdapter;
import io.littlehorse.sdk.common.adapter.LHLongAdapter;
import io.littlehorse.sdk.common.adapter.LHStringAdapter;
import io.littlehorse.sdk.common.adapter.LHTimestampAdapter;
import io.littlehorse.sdk.common.adapter.LHTypeAdapter;
import io.littlehorse.sdk.common.adapter.LHTypeAdapterRegistry;
import io.littlehorse.sdk.common.adapter.LHWfRunIdAdapter;
import io.littlehorse.sdk.common.exception.LHJsonProcessingException;
import io.littlehorse.sdk.common.exception.LHSerdeException;
import io.littlehorse.sdk.common.proto.InlineStruct;
import io.littlehorse.sdk.common.proto.Struct;
import io.littlehorse.sdk.common.proto.VariableValue;
import io.littlehorse.sdk.common.proto.VariableValue.ValueCase;
import io.littlehorse.sdk.common.proto.WfRunId;
import io.littlehorse.sdk.common.util.JsonResult;
import io.littlehorse.sdk.worker.LHStructDef;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Converts Java objects and LittleHorse values for Workers, checkpoints and the conversion
 * methods on {@link LHLibUtil}. The mapper still uses {@code LHLibUtil} for adapter lookup,
 * JSON and timestamp conversion, and Struct serialization.
 *
 * <p>This class is public so other SDK packages can use it. It is internal to the SDK and
 * may change without notice. Applications should use {@link LHLibUtil} instead.
 */
public final class LHValueMapper {
    private static final LHValueMapper RAW_MAP_MAPPER = new LHValueMapper(LHTypeAdapterRegistry.empty(), Map.of());

    private final LHTypeAdapterRegistry typeAdapterRegistry;
    private final Map<String, String> placeholderValues;

    public LHValueMapper(LHTypeAdapterRegistry typeAdapterRegistry, Map<String, String> placeholderValues) {
        this.typeAdapterRegistry = typeAdapterRegistry;
        this.placeholderValues = placeholderValues;
    }

    public Object deserialize(VariableValue val, Class<?> targetClazz) {
        Optional<LHTypeAdapter<?>> maybeAdapter = LHLibUtil.getTypeAdapterForClass(targetClazz, typeAdapterRegistry);

        if (maybeAdapter.isPresent()) {
            return varValToObjViaAdapter(val, maybeAdapter.get());
        }

        if (InlineStruct.class.equals(targetClazz)) {
            if (val.getValueCase() != ValueCase.STRUCT) {
                throw new LHSerdeException("Failed deserializing InlineStruct: expected STRUCT value");
            }
            return val.getStruct().getStruct();
        }

        switch (val.getValueCase()) {
            case INT:
                if (targetClazz == Long.class || targetClazz == long.class) {
                    return val.getInt();
                } else {
                    return deserializeInt(val);
                }
            case DOUBLE:
                if (targetClazz == Double.class || targetClazz == double.class) {
                    return val.getDouble();
                } else {
                    return (float) val.getDouble();
                }
            case STR:
                return val.getStr();
            case BYTES:
                return val.getBytes().toByteArray();
            case BOOL:
                return val.getBool();
            case JSON_ARR:
                return deserializeJson(val.getJsonArr(), targetClazz);
            case JSON_OBJ:
                return deserializeJson(val.getJsonObj(), targetClazz);
            case WF_RUN_ID:
                return val.getWfRunId();
            case STRUCT:
                Struct struct = val.getStruct();
                return LHStructReader.deserializeStructToObject(
                        struct, targetClazz, typeAdapterRegistry, placeholderValues);
            case ARRAY:
                return deserializeNativeArray(val, targetClazz);
            case MAP:
                return deserializeNativeMapToObject(val, targetClazz);
            case UTC_TIMESTAMP:
                Timestamp timestamp = val.getUtcTimestamp();
                if (Timestamp.class.isAssignableFrom(targetClazz)) {
                    return timestamp;
                }
                if (targetClazz == Instant.class) {
                    return Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos());
                }
                if (targetClazz == LocalDateTime.class) {
                    Instant inst = Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos());
                    return LocalDateTime.ofInstant(inst, ZoneId.systemDefault());
                }
                if (java.sql.Timestamp.class.isAssignableFrom(targetClazz)) {
                    Instant inst = Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos());
                    return new java.sql.Timestamp(inst.toEpochMilli());
                }
                return LHLibUtil.fromProtoTs(timestamp);
            case VALUE_NOT_SET:
                return null;
            default:
                throw new LHSerdeException("Unsupported value case: " + val.getValueCase());
        }
    }

    private Object deserializeJson(String jsonStr, Class<?> targetClazz) {
        try {
            return LHLibUtil.deserializeFromjson(jsonStr, targetClazz);
        } catch (LHJsonProcessingException exn) {
            throw new LHSerdeException(exn, "Failed deserializing VariableValue from JSON");
        }
    }

    public Object deserializeNativeArray(VariableValue val, Class<?> targetClazz) {
        if (val.getValueCase() != ValueCase.ARRAY) {
            throw new LHSerdeException("Failed deserializing native LittleHorse ARRAY: expected ARRAY value.");
        }
        if (!targetClazz.isArray()) {
            throw new LHSerdeException(
                    "Failed deserializing native LittleHorse ARRAY: target class is not a Java array type.");
        }

        Class<?> componentType = targetClazz.getComponentType();
        int size = val.getArray().getItemsCount();
        Object outputArray = java.lang.reflect.Array.newInstance(componentType, size);

        for (int i = 0; i < size; i++) {
            Object item = deserialize(val.getArray().getItems(i), componentType);
            java.lang.reflect.Array.set(outputArray, i, item);
        }

        return outputArray;
    }

    private static Object deserializeNativeMapToObject(VariableValue val, Class<?> targetClazz)
            throws LHSerdeException {
        if (!Map.class.isAssignableFrom(targetClazz)) {
            throw new LHSerdeException(
                    "Failed deserializing native LittleHorse MAP: target class is not a java.util.Map type.");
        }

        io.littlehorse.sdk.common.proto.Map protoMap = val.getMap();
        Map<Object, Object> result = new HashMap<>();

        for (io.littlehorse.sdk.common.proto.Map.Entry entry : protoMap.getEntriesList()) {
            Object key = varValToRawObj(entry.getKey());
            Object value = varValToRawObj(entry.getValue());
            result.put(key, value);
        }

        return result;
    }

    public Map<Object, Object> deserializeNativeMap(VariableValue val, Class<?> keyClass, Class<?> valueClass) {
        if (val.getValueCase() != ValueCase.MAP) {
            throw new LHSerdeException("Failed deserializing native LittleHorse MAP: expected MAP value.");
        }

        Map<Object, Object> result = new HashMap<>();
        for (io.littlehorse.sdk.common.proto.Map.Entry entry : val.getMap().getEntriesList()) {
            Object key = deserialize(entry.getKey(), keyClass);
            Object value = deserialize(entry.getValue(), valueClass);
            result.put(key, value);
        }
        return result;
    }

    private static int deserializeInt(VariableValue val) throws LHSerdeException {
        try {
            return LHVariableMapper.asInt(val);
        } catch (IllegalArgumentException ex) {
            throw new LHSerdeException(ex, ex.getMessage());
        }
    }

    private static Object varValToRawObj(VariableValue val) throws LHSerdeException {
        switch (val.getValueCase()) {
            case INT:
                return val.getInt();
            case DOUBLE:
                return val.getDouble();
            case STR:
                return val.getStr();
            case BOOL:
                return val.getBool();
            case BYTES:
                return val.getBytes().toByteArray();
            case WF_RUN_ID:
                return val.getWfRunId();
            case VALUE_NOT_SET:
                return null;
            default:
                return RAW_MAP_MAPPER.deserialize(val, Object.class);
        }
    }

    @SuppressWarnings("unchecked")
    private static Object varValToObjViaAdapter(VariableValue val, LHTypeAdapter<?> adapter) throws LHSerdeException {
        switch (adapter.getVariableType()) {
            case STR:
                if (!(adapter instanceof LHStringAdapter)) {
                    break;
                }
                if (val.getValueCase() != ValueCase.STR) {
                    throw new LHSerdeException("Failed deserializing object with adapter: expected STR value");
                }
                return ((LHStringAdapter<Object>) adapter).fromString(val.getStr());
            case INT:
                if (val.getValueCase() != ValueCase.INT) {
                    throw new LHSerdeException("Failed deserializing object with adapter: expected INT value");
                }

                if (adapter instanceof LHLongAdapter) {
                    return ((LHLongAdapter<Object>) adapter).fromLong(val.getInt());
                }

                if (adapter instanceof LHIntegerAdapter) {
                    return ((LHIntegerAdapter<Object>) adapter).fromInteger(deserializeInt(val));
                }
                break;
            case DOUBLE:
                if (!(adapter instanceof LHDoubleAdapter)) {
                    break;
                }
                if (val.getValueCase() != ValueCase.DOUBLE) {
                    throw new LHSerdeException("Failed deserializing object with adapter: expected DOUBLE value");
                }
                return ((LHDoubleAdapter<Object>) adapter).fromDouble(val.getDouble());
            case BOOL:
                if (!(adapter instanceof LHBooleanAdapter)) {
                    break;
                }
                if (val.getValueCase() != ValueCase.BOOL) {
                    throw new LHSerdeException("Failed deserializing object with adapter: expected BOOL value");
                }
                return ((LHBooleanAdapter<Object>) adapter).fromBoolean(val.getBool());
            case BYTES:
                if (!(adapter instanceof LHBytesAdapter)) {
                    break;
                }
                if (val.getValueCase() != ValueCase.BYTES) {
                    throw new LHSerdeException("Failed deserializing object with adapter: expected BYTES value");
                }
                return ((LHBytesAdapter<Object>) adapter)
                        .fromBytes(val.getBytes().toByteArray());
            case JSON_ARR:
                if (!(adapter instanceof LHJsonArrAdapter)) {
                    break;
                }
                if (val.getValueCase() != ValueCase.JSON_ARR) {
                    throw new LHSerdeException("Failed deserializing object with adapter: expected JSON_ARR value");
                }
                return ((LHJsonArrAdapter<Object>) adapter).fromJsonArr(val.getJsonArr());
            case JSON_OBJ:
                if (!(adapter instanceof LHJsonObjAdapter)) {
                    break;
                }
                if (val.getValueCase() != ValueCase.JSON_OBJ) {
                    throw new LHSerdeException("Failed deserializing object with adapter: expected JSON_OBJ value");
                }
                return ((LHJsonObjAdapter<Object>) adapter).fromJsonObj(val.getJsonObj());
            case WF_RUN_ID:
                if (!(adapter instanceof LHWfRunIdAdapter)) {
                    break;
                }
                if (val.getValueCase() != ValueCase.WF_RUN_ID) {
                    throw new LHSerdeException("Failed deserializing object with adapter: expected WF_RUN_ID value");
                }
                return ((LHWfRunIdAdapter<Object>) adapter).fromWfRunId(val.getWfRunId());
            case TIMESTAMP:
                if (!(adapter instanceof LHTimestampAdapter)) {
                    break;
                }
                if (val.getValueCase() != ValueCase.UTC_TIMESTAMP) {
                    throw new LHSerdeException("Failed deserializing object with adapter: expected TIMESTAMP value");
                }
                return ((LHTimestampAdapter<Object>) adapter).fromTimestamp(val.getUtcTimestamp());
            case UNRECOGNIZED:
            default:
                break;
        }

        throw new LHSerdeException("Unsupported type adapter configuration for "
                + adapter.getTypeClass().getName());
    }

    public VariableValue serialize(Object o, Class<?> declaredClass) {
        if (o == null) {
            return VariableValue.newBuilder().build();
        }

        if (InlineStruct.class.equals(declaredClass)) {
            throw new LHSerdeException(
                    "Cannot serialize InlineStruct without StructDefId. Use inlineStructToVarVal() with a StructDefId.");
        }

        Optional<LHTypeAdapter<?>> maybeAdapter = LHLibUtil.getTypeAdapterForClass(
                declaredClass == null ? o.getClass() : declaredClass, typeAdapterRegistry);
        if (maybeAdapter.isEmpty() && declaredClass != null && declaredClass != o.getClass()) {
            maybeAdapter = LHLibUtil.getTypeAdapterForClass(o.getClass(), typeAdapterRegistry);
        }

        if (maybeAdapter.isPresent()) {
            return objToVarValViaAdapter(o, maybeAdapter.get());
        }

        return objToVarValWithoutTypeAdapter(o);
    }

    @SuppressWarnings("unchecked")
    private static VariableValue objToVarValViaAdapter(Object o, LHTypeAdapter<?> adapter) throws LHSerdeException {
        VariableValue.Builder out = VariableValue.newBuilder();

        switch (adapter.getVariableType()) {
            case STR:
                if (adapter instanceof LHStringAdapter) {
                    out.setStr(((LHStringAdapter<Object>) adapter).toString(o));
                    return out.build();
                }
                break;
            case INT:
                if (adapter instanceof LHLongAdapter) {
                    out.setInt(((LHLongAdapter<Object>) adapter).toLong(o));
                    return out.build();
                }

                if (adapter instanceof LHIntegerAdapter) {
                    out.setInt(((LHIntegerAdapter<Object>) adapter).toInteger(o));
                    return out.build();
                }
                break;
            case DOUBLE:
                if (adapter instanceof LHDoubleAdapter) {
                    out.setDouble(((LHDoubleAdapter<Object>) adapter).toDouble(o));
                    return out.build();
                }
                break;
            case BOOL:
                if (adapter instanceof LHBooleanAdapter) {
                    out.setBool(((LHBooleanAdapter<Object>) adapter).toBoolean(o));
                    return out.build();
                }
                break;
            case BYTES:
                if (adapter instanceof LHBytesAdapter) {
                    out.setBytes(ByteString.copyFrom(((LHBytesAdapter<Object>) adapter).toBytes(o)));
                    return out.build();
                }
                break;
            case JSON_ARR:
                if (adapter instanceof LHJsonArrAdapter) {
                    out.setJsonArr(((LHJsonArrAdapter<Object>) adapter).toJsonArr(o));
                    return out.build();
                }
                break;
            case JSON_OBJ:
                if (adapter instanceof LHJsonObjAdapter) {
                    out.setJsonObj(((LHJsonObjAdapter<Object>) adapter).toJsonObj(o));
                    return out.build();
                }
                break;
            case WF_RUN_ID:
                if (adapter instanceof LHWfRunIdAdapter) {
                    out.setWfRunId(((LHWfRunIdAdapter<Object>) adapter).toWfRunId(o));
                    return out.build();
                }
                break;
            case TIMESTAMP:
                if (adapter instanceof LHTimestampAdapter) {
                    out.setUtcTimestamp(((LHTimestampAdapter<Object>) adapter).toTimestamp(o));
                    return out.build();
                }
                break;
            case UNRECOGNIZED:
            default:
                break;
        }

        throw new LHSerdeException("Unsupported type adapter configuration for "
                + adapter.getTypeClass().getName());
    }

    private VariableValue objToVarValWithoutTypeAdapter(Object o) {
        if (o instanceof VariableValue) return (VariableValue) o;
        if (o instanceof InlineStruct) {
            throw new LHSerdeException(
                    "Cannot serialize InlineStruct without StructDefId. Use inlineStructToVarVal() with a StructDefId.");
        }

        VariableValue.Builder out = VariableValue.newBuilder();
        if (Long.class.isAssignableFrom(o.getClass())) {
            out.setInt((Long) o);
        } else if (Integer.class.isAssignableFrom(o.getClass())) {
            out.setInt((Integer) o);
        } else if (Double.class.isAssignableFrom(o.getClass())) {
            out.setDouble((Double) o);
        } else if (Float.class.isAssignableFrom(o.getClass())) {
            out.setDouble((Float) o);
        } else if (o instanceof String) {
            out.setStr((String) o);
        } else if (o instanceof Boolean) {
            out.setBool((Boolean) o);
        } else if (o instanceof byte[]) {
            out.setBytes(ByteString.copyFrom((byte[]) o));
        } else if (o instanceof WfRunId) {
            out.setWfRunId((WfRunId) o);
        } else if (o.getClass().isAnnotationPresent(LHStructDef.class)) {
            out.setStruct(LHLibUtil.serializeToStruct(o, typeAdapterRegistry, placeholderValues));
        } else if (o instanceof Instant) {
            out.setUtcTimestamp(LHLibUtil.fromInstant((Instant) o));
        } else if (o instanceof Timestamp) {
            out.setUtcTimestamp((Timestamp) o);
        } else if (o instanceof LocalDateTime) {
            Instant inst = ((LocalDateTime) o).atZone(ZoneId.systemDefault()).toInstant();
            out.setUtcTimestamp(LHLibUtil.fromInstant(inst));
        } else if (o instanceof Date) {
            out.setUtcTimestamp(LHLibUtil.fromDate((Date) o));
        } else {
            // At this point, all we can do is try to make it a JSON type.
            JsonResult jsonResult = LHLibUtil.serializeToJson(o);

            switch (jsonResult.getType()) {
                case ARRAY:
                    out.setJsonArr(jsonResult.getJsonStr());
                    break;
                case OBJECT:
                    out.setJsonObj(jsonResult.getJsonStr());
                    break;
                case PRIMITIVE:
                    // Trims the quotes off the string
                    out.setStr(jsonResult
                            .getJsonStr()
                            .substring(1, jsonResult.getJsonStr().length() - 1));
                    break;
                case NULL:
                    break;
                default:
                    throw new LHSerdeException("Failed serializing object to Json: " + o.toString());
            }
        }

        return out.build();
    }
}
