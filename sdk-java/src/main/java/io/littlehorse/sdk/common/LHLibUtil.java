package io.littlehorse.sdk.common;

import static com.google.protobuf.util.Timestamps.fromMillis;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonSerializationContext;
import com.google.gson.JsonSerializer;
import com.google.gson.JsonSyntaxException;
import com.google.gson.ToNumberPolicy;
import com.google.protobuf.GeneratedMessage;
import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.MessageOrBuilder;
import com.google.protobuf.Timestamp;
import com.google.protobuf.util.JsonFormat;
import io.littlehorse.sdk.common.adapter.LHTimestampAdapter;
import io.littlehorse.sdk.common.adapter.LHTypeAdapter;
import io.littlehorse.sdk.common.adapter.LHTypeAdapterRegistry;
import io.littlehorse.sdk.common.exception.LHJsonProcessingException;
import io.littlehorse.sdk.common.exception.LHSerdeException;
import io.littlehorse.sdk.common.internal.LHValueMapper;
import io.littlehorse.sdk.common.proto.Array;
import io.littlehorse.sdk.common.proto.ExternalEventDefId;
import io.littlehorse.sdk.common.proto.InlineMapDef;
import io.littlehorse.sdk.common.proto.InlineStruct;
import io.littlehorse.sdk.common.proto.Struct;
import io.littlehorse.sdk.common.proto.StructDefId;
import io.littlehorse.sdk.common.proto.StructField;
import io.littlehorse.sdk.common.proto.TaskDefId;
import io.littlehorse.sdk.common.proto.TaskRunId;
import io.littlehorse.sdk.common.proto.TaskRunSourceOrBuilder;
import io.littlehorse.sdk.common.proto.VariableType;
import io.littlehorse.sdk.common.proto.VariableValue;
import io.littlehorse.sdk.common.proto.VariableValue.ValueCase;
import io.littlehorse.sdk.common.proto.WfRunId;
import io.littlehorse.sdk.common.util.JsonResult;
import io.littlehorse.sdk.wfsdk.internal.structdefutil.LHClassType;
import io.littlehorse.sdk.wfsdk.internal.structdefutil.LHInlineStructDefType;
import io.littlehorse.sdk.wfsdk.internal.structdefutil.LHStructDefType;
import io.littlehorse.sdk.wfsdk.internal.structdefutil.LHStructProperty;
import io.littlehorse.sdk.wfsdk.internal.structdefutil.LHStructSchema;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Type;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public class LHLibUtil {

    public static Optional<LHTypeAdapter<?>> getTypeAdapterForClass(Class<?> clazz, LHTypeAdapterRegistry registry) {
        if (registry == null) {
            return Optional.empty();
        }
        return registry.getForClass(clazz);
    }

    public static Map<Class<?>, LHTypeAdapter<?>> getDefaultTypeAdapters() {
        Map<Class<?>, LHTypeAdapter<?>> typeAdapters = new HashMap<>();

        typeAdapters.put(Instant.class, new LHTimestampAdapter<Instant>() {
            @Override
            public Timestamp toTimestamp(Instant src) {
                return fromInstant(src);
            }

            @Override
            public Instant fromTimestamp(Timestamp src) {
                return Instant.ofEpochSecond(src.getSeconds(), src.getNanos());
            }

            @Override
            public Class<Instant> getTypeClass() {
                return Instant.class;
            }
        });
        typeAdapters.put(LocalDateTime.class, new LHTimestampAdapter<LocalDateTime>() {
            @Override
            public Timestamp toTimestamp(LocalDateTime src) {
                Instant instant = src.atZone(ZoneId.systemDefault()).toInstant();
                return fromInstant(instant);
            }

            @Override
            public LocalDateTime fromTimestamp(Timestamp src) {
                Instant instant = Instant.ofEpochSecond(src.getSeconds(), src.getNanos());
                return LocalDateTime.ofInstant(instant, ZoneId.systemDefault());
            }

            @Override
            public Class<LocalDateTime> getTypeClass() {
                return LocalDateTime.class;
            }
        });
        typeAdapters.put(Date.class, new LHTimestampAdapter<Date>() {
            @Override
            public Timestamp toTimestamp(Date src) {
                return fromDate(src);
            }

            @Override
            public Date fromTimestamp(Timestamp src) {
                return fromProtoTs(src);
            }

            @Override
            public Class<Date> getTypeClass() {
                return Date.class;
            }
        });
        typeAdapters.put(java.sql.Timestamp.class, new LHTimestampAdapter<java.sql.Timestamp>() {
            @Override
            public Timestamp toTimestamp(java.sql.Timestamp src) {
                return fromInstant(src.toInstant());
            }

            @Override
            public java.sql.Timestamp fromTimestamp(Timestamp src) {
                Instant inst = Instant.ofEpochSecond(src.getSeconds(), src.getNanos());
                return new java.sql.Timestamp(inst.toEpochMilli());
            }

            @Override
            public Class<java.sql.Timestamp> getTypeClass() {
                return java.sql.Timestamp.class;
            }
        });

        return typeAdapters;
    }

    public static Date fromProtoTs(Timestamp proto) {
        if (proto == null) return null;
        Date out = Date.from(Instant.ofEpochSecond(proto.getSeconds(), proto.getNanos()));

        if (out.getTime() == 0) {
            out = new Date();
        }

        return out;
    }

    public static Timestamp fromDate(Date date) {
        if (date == null) return null;
        return fromMillis(date.getTime());
    }

    public static Timestamp fromInstant(Instant instant) {
        if (instant == null) return null;
        return Timestamp.newBuilder()
                .setSeconds(instant.getEpochSecond())
                .setNanos(instant.getNano())
                .build();
    }

    public static <T extends GeneratedMessage> T loadProto(byte[] data, Class<T> cls) throws LHSerdeException {
        try {
            return cls.cast(cls.getMethod("parseFrom", byte[].class).invoke(null, data));
        } catch (NoSuchMethodException | IllegalAccessException exn) {
            exn.printStackTrace();
            throw new RuntimeException("Passed in an invalid proto class. Not possible");
        } catch (InvocationTargetException exn) {
            exn.printStackTrace();
            throw new LHSerdeException(exn.getCause(), "Failed loading protobuf: " + exn.getMessage());
        }
    }

    public static String protoToJson(MessageOrBuilder thing) {
        try {
            return JsonFormat.printer().includingDefaultValueFields().print(thing);
        } catch (InvalidProtocolBufferException exn) {
            exn.printStackTrace();
            return null;
        }
    }

    public static byte[] toProto(GeneratedMessage.Builder<?> builder) {
        return builder.build().toByteArray();
    }

    public static final Gson LH_GSON = new GsonBuilder()
            .setObjectToNumberStrategy(ToNumberPolicy.LONG_OR_DOUBLE)
            .registerTypeAdapter(Date.class, new JsonSerializer<Date>() {
                @Override
                public JsonElement serialize(Date value, Type type, JsonSerializationContext context) {
                    return new JsonPrimitive(value.toInstant().toString());
                }
            })
            .registerTypeAdapter(Date.class, new JsonDeserializer<Date>() {
                @Override
                public Date deserialize(JsonElement json, Type type, JsonDeserializationContext context)
                        throws JsonParseException {
                    try {
                        Instant instant = Instant.parse(json.getAsString());
                        return Date.from(instant);
                    } catch (DateTimeParseException ex) {
                        throw new JsonParseException("Invalid ISO-8601 date: " + json.getAsString(), ex);
                    }
                }
            })
            .registerTypeAdapter(Instant.class, new JsonSerializer<Instant>() {
                @Override
                public JsonElement serialize(Instant value, Type type, JsonSerializationContext context) {
                    return new JsonPrimitive(value.toString());
                }
            })
            .registerTypeAdapter(Instant.class, new JsonDeserializer<Instant>() {
                @Override
                public Instant deserialize(JsonElement json, Type type, JsonDeserializationContext context)
                        throws JsonParseException {
                    try {
                        return Instant.parse(json.getAsString());
                    } catch (DateTimeParseException ex) {
                        throw new JsonParseException("Invalid ISO-8601 instant: " + json.getAsString(), ex);
                    }
                }
            })
            .registerTypeAdapter(LocalDateTime.class, new JsonSerializer<LocalDateTime>() {
                @Override
                public JsonElement serialize(LocalDateTime value, Type type, JsonSerializationContext context) {
                    return new JsonPrimitive(value.toString());
                }
            })
            .registerTypeAdapter(LocalDateTime.class, new JsonDeserializer<LocalDateTime>() {
                @Override
                public LocalDateTime deserialize(JsonElement json, Type type, JsonDeserializationContext context)
                        throws JsonParseException {
                    try {
                        String stringDate = json.getAsString();
                        return LocalDateTime.parse(stringDate);
                    } catch (DateTimeParseException ex) {
                        throw new JsonParseException("Invalid LocalDateTime: " + json.getAsString(), ex);
                    }
                }
            })
            .registerTypeAdapter(java.sql.Timestamp.class, new JsonSerializer<java.sql.Timestamp>() {
                @Override
                public JsonElement serialize(java.sql.Timestamp value, Type type, JsonSerializationContext context) {
                    if (value == null) return null;
                    return new JsonPrimitive(value.toInstant().toString());
                }
            })
            .registerTypeAdapter(java.sql.Timestamp.class, new JsonDeserializer<java.sql.Timestamp>() {
                @Override
                public java.sql.Timestamp deserialize(JsonElement json, Type type, JsonDeserializationContext context)
                        throws JsonParseException {
                    try {
                        String stringDate = json.getAsString();
                        Instant instant = Instant.parse(stringDate);
                        return new java.sql.Timestamp(instant.toEpochMilli());
                    } catch (Exception ex) {
                        throw new JsonParseException("Invalid java.sql.Timestamp: " + json.getAsString(), ex);
                    }
                }
            })
            .registerTypeAdapter(Timestamp.class, new JsonSerializer<Timestamp>() {
                @Override
                public JsonElement serialize(Timestamp value, Type type, JsonSerializationContext context) {
                    Instant instant = Instant.ofEpochSecond(value.getSeconds(), value.getNanos());
                    return new JsonPrimitive(instant.toString());
                }
            })
            .registerTypeAdapter(Timestamp.class, new JsonDeserializer<Timestamp>() {
                @Override
                public Timestamp deserialize(JsonElement json, Type type, JsonDeserializationContext context)
                        throws JsonParseException {
                    try {
                        Instant instant = Instant.parse(json.getAsString());
                        return Timestamp.newBuilder()
                                .setSeconds(instant.getEpochSecond())
                                .setNanos(instant.getNano())
                                .build();
                    } catch (DateTimeParseException ex) {
                        throw new JsonParseException("Invalid ISO-8601 protobuf timestamp: " + json.getAsString(), ex);
                    }
                }
            })
            .create();

    public static JsonResult serializeToJson(Object o) {
        JsonElement jsonElement = LH_GSON.toJsonTree(o);
        JsonResult.JsonType jsonType = null;

        if (jsonElement.isJsonObject()) {
            jsonType = JsonResult.JsonType.OBJECT;
        } else if (jsonElement.isJsonArray()) {
            jsonType = JsonResult.JsonType.ARRAY;
        } else if (jsonElement.isJsonNull()) {
            jsonType = JsonResult.JsonType.NULL;
        } else if (jsonElement.isJsonPrimitive()) {
            jsonType = JsonResult.JsonType.PRIMITIVE;
        }

        return new JsonResult(jsonElement.toString(), jsonType);
    }

    public static <T extends Object> T deserializeFromjson(String json, Class<T> cls) throws LHJsonProcessingException {
        try {
            return LH_GSON.fromJson(json, cls);
        } catch (JsonSyntaxException exn) {
            throw new LHJsonProcessingException(exn.getMessage());
        }
    }

    public static WfRunId getWfRunId(TaskRunSourceOrBuilder taskRunSource) {
        switch (taskRunSource.getTaskRunSourceCase()) {
            case TASK_NODE:
                return taskRunSource.getTaskNode().getNodeRunId().getWfRunId();
            case USER_TASK_TRIGGER:
                return taskRunSource.getUserTaskTrigger().getNodeRunId().getWfRunId();
            case TASKRUNSOURCE_NOT_SET:
                // we end up returning null
        }
        return null;
    }

    public static WfRunId wfRunIdFromString(String id) {
        if (!id.contains("_")) {
            return WfRunId.newBuilder().setId(id).build();
        }
        String parentId = id.substring(0, id.lastIndexOf("_"));
        String childId = id.substring(id.lastIndexOf("_") + 1);
        return WfRunId.newBuilder()
                .setId(childId)
                .setParentWfRunId(LHLibUtil.wfRunIdFromString(parentId))
                .build();
    }

    public static ExternalEventDefId externalEventDefId(String name) {
        return ExternalEventDefId.newBuilder().setName(name).build();
    }

    public static TaskDefId taskDefId(String name) {
        return TaskDefId.newBuilder().setName(name).build();
    }

    public static String wfRunIdToString(WfRunId id) {
        StringBuilder out = new StringBuilder();
        if (id.hasParentWfRunId()) {
            out.append(wfRunIdToString(id.getParentWfRunId()));
            out.append("_");
        }
        out.append(id.getId());
        return out.toString();
    }

    public static String taskRunIdToString(TaskRunId taskRunId) {
        return wfRunIdToString(taskRunId.getWfRunId()) + "/" + taskRunId.getTaskGuid();
    }

    public static Object varValToObj(VariableValue val, Class<?> targetClazz) throws LHSerdeException {
        return varValToObj(val, targetClazz, LHTypeAdapterRegistry.empty());
    }

    public static Object varValToObj(VariableValue val, Class<?> targetClazz, LHTypeAdapterRegistry typeAdapterRegistry)
            throws LHSerdeException {
        return varValToObj(val, targetClazz, typeAdapterRegistry, Map.of());
    }

    public static Object varValToObj(
            VariableValue val,
            Class<?> targetClazz,
            LHTypeAdapterRegistry typeAdapterRegistry,
            Map<String, String> placeholderValues)
            throws LHSerdeException {
        return new LHValueMapper(typeAdapterRegistry, placeholderValues).deserialize(val, targetClazz);
    }

    public static Map<Object, Object> varValToNativeMap(
            VariableValue val,
            Class<?> keyClass,
            Class<?> valueClass,
            LHTypeAdapterRegistry typeAdapterRegistry,
            Map<String, String> placeholderValues)
            throws LHSerdeException {
        return new LHValueMapper(typeAdapterRegistry, placeholderValues)
                .deserializeNativeMap(val, keyClass, valueClass);
    }

    public static VariableValue objToVarVal(Object o) throws LHSerdeException {
        return objToVarVal(o, LHTypeAdapterRegistry.empty());
    }

    public static VariableValue objToVarVal(Object o, LHTypeAdapterRegistry typeAdapterRegistry)
            throws LHSerdeException {
        return new LHValueMapper(typeAdapterRegistry, Map.of()).serialize(o, null);
    }

    public static VariableValue objToVarVal(Object o, Class<?> declaredClass, LHTypeAdapterRegistry typeAdapterRegistry)
            throws LHSerdeException {
        return objToVarVal(o, declaredClass, typeAdapterRegistry, Map.of());
    }

    public static VariableValue objToVarVal(
            Object o,
            Class<?> declaredClass,
            LHTypeAdapterRegistry typeAdapterRegistry,
            Map<String, String> placeholderValues)
            throws LHSerdeException {
        return new LHValueMapper(typeAdapterRegistry, placeholderValues).serialize(o, declaredClass);
    }

    public static VariableValue objToVarValAsStruct(
            Object o,
            Class<?> declaredClass,
            LHTypeAdapterRegistry typeAdapterRegistry,
            Map<String, String> placeholderValues)
            throws LHSerdeException {
        if (o == null) {
            return VariableValue.newBuilder().build();
        }

        LHClassType declaredType = LHClassType.resolve(
                declaredClass, typeAdapterRegistry, placeholderValues, LHClassType.ResolutionContext.STRUCT_MEMBER);
        if (!(declaredType instanceof LHStructDefType) && !(declaredType instanceof LHInlineStructDefType)) {
            throw new LHSerdeException("Class does not resolve to a Struct type: " + declaredClass.getName());
        }

        return VariableValue.newBuilder()
                .setStruct(serializeToStruct(o, declaredType, typeAdapterRegistry, placeholderValues))
                .build();
    }

    /**
     * Serializes a Java array into a native LittleHorse ARRAY VariableValue.
     *
     * <p>Each item is serialized according to the declared component type, allowing
     * primitive and adapter-backed element serialization to be reused.
     */
    public static VariableValue objToVarValAsNativeArray(
            Object o, Class<?> declaredArrayClass, LHTypeAdapterRegistry typeAdapterRegistry) throws LHSerdeException {
        return objToVarValAsNativeArray(o, declaredArrayClass, typeAdapterRegistry, Map.of());
    }

    public static VariableValue objToVarValAsNativeArray(
            Object o,
            Class<?> declaredArrayClass,
            LHTypeAdapterRegistry typeAdapterRegistry,
            Map<String, String> placeholderValues)
            throws LHSerdeException {
        if (o == null) {
            return VariableValue.newBuilder().build();
        }

        if (declaredArrayClass == null || !declaredArrayClass.isArray()) {
            throw new LHSerdeException("Declared class for native array serialization must be a Java array type.");
        }

        if (!o.getClass().isArray()) {
            throw new LHSerdeException(
                    "Native array serialization requires the given object to be a Java array, but got an object of type: "
                            + o.getClass().getName());
        }

        Class<?> componentType = declaredArrayClass.getComponentType();
        Array.Builder out = Array.newBuilder();
        int length = java.lang.reflect.Array.getLength(o);

        for (int i = 0; i < length; i++) {
            Object item = java.lang.reflect.Array.get(o, i);
            out.addItems(objToVarValInStructContext(item, componentType, typeAdapterRegistry, placeholderValues));
        }

        return VariableValue.newBuilder().setArray(out).build();
    }

    /**
     * Serializes a Java Map into a native LittleHorse MAP VariableValue.
     *
     * <p>Each entry's key and value are serialized independently. Use this method when you know
     * the target is a native LH Map variable (as opposed to a JSON_OBJ). The declared
     * {@code mapType} is stamped onto the resulting Map so it always carries a concrete key/value
     * type; native Maps may never be untyped.
     */
    public static VariableValue objToVarValAsNativeMap(
            Object o, InlineMapDef mapType, LHTypeAdapterRegistry typeAdapterRegistry) throws LHSerdeException {
        return objToVarValAsNativeMap(o, mapType, typeAdapterRegistry, null, null, Map.of());
    }

    public static VariableValue objToVarValAsNativeMap(
            Object o,
            InlineMapDef mapType,
            LHTypeAdapterRegistry typeAdapterRegistry,
            Class<?> keyClass,
            Class<?> valueClass,
            Map<String, String> placeholderValues)
            throws LHSerdeException {
        if (o == null) {
            return VariableValue.newBuilder().build();
        }

        if (!(o instanceof Map)) {
            throw new LHSerdeException(
                    "Native map serialization requires the given object to be a java.util.Map, but got: "
                            + o.getClass().getName());
        }

        return VariableValue.newBuilder()
                .setMap(serializeToNativeMap(
                        (Map<?, ?>) o, mapType, typeAdapterRegistry, keyClass, valueClass, placeholderValues))
                .build();
    }

    private static io.littlehorse.sdk.common.proto.Map serializeToNativeMap(
            Map<?, ?> map,
            InlineMapDef mapType,
            LHTypeAdapterRegistry typeAdapterRegistry,
            Class<?> keyClass,
            Class<?> valueClass,
            Map<String, String> placeholderValues)
            throws LHSerdeException {
        io.littlehorse.sdk.common.proto.Map.Builder out = io.littlehorse.sdk.common.proto.Map.newBuilder();
        if (mapType != null) {
            out.setMapType(mapType);
        }

        for (Map.Entry<?, ?> entry : map.entrySet()) {
            VariableValue key = keyClass == null
                    ? objToVarVal(entry.getKey(), typeAdapterRegistry)
                    : objToVarValInStructContext(entry.getKey(), keyClass, typeAdapterRegistry, placeholderValues);
            VariableValue value = valueClass == null
                    ? objToVarVal(entry.getValue(), typeAdapterRegistry)
                    : objToVarValInStructContext(entry.getValue(), valueClass, typeAdapterRegistry, placeholderValues);
            out.addEntries(io.littlehorse.sdk.common.proto.Map.Entry.newBuilder()
                    .setKey(key)
                    .setValue(value));
        }

        return out.build();
    }

    private static VariableValue objToVarValInStructContext(
            Object value,
            Class<?> declaredClass,
            LHTypeAdapterRegistry typeAdapterRegistry,
            Map<String, String> placeholderValues)
            throws LHSerdeException {
        if (value == null) {
            return VariableValue.newBuilder().build();
        }
        if (declaredClass.isArray() && !byte[].class.equals(declaredClass)) {
            return objToVarValAsNativeArray(value, declaredClass, typeAdapterRegistry, placeholderValues);
        }

        LHClassType declaredType = LHClassType.resolve(
                declaredClass, typeAdapterRegistry, placeholderValues, LHClassType.ResolutionContext.STRUCT_MEMBER);
        if (declaredType instanceof LHStructDefType || declaredType instanceof LHInlineStructDefType) {
            return VariableValue.newBuilder()
                    .setStruct(serializeToStruct(value, declaredType, typeAdapterRegistry, placeholderValues))
                    .build();
        }
        return objToVarVal(value, declaredClass, typeAdapterRegistry, placeholderValues);
    }

    /**
     * Serializes an {@link InlineStruct} into a STRUCT {@link VariableValue} using an explicit StructDef id.
     *
     * <p>This is required for InlineStruct values because, unlike Java POJOs annotated with
     * {@code @LHStructDef}, the InlineStruct payload itself does not carry Java type metadata that can be used
     * to infer the target StructDef.
     *
     * @param inlineStruct the struct payload to serialize; if null, an empty VariableValue is returned.
     * @param structDefId the StructDef id that should be attached to the serialized value.
     * @return a STRUCT VariableValue containing the provided InlineStruct and StructDef id.
     * @throws LHSerdeException if the StructDef id is null or has a blank name.
     */
    public static VariableValue inlineStructToVarVal(InlineStruct inlineStruct, StructDefId structDefId)
            throws LHSerdeException {
        if (inlineStruct == null) {
            return VariableValue.newBuilder().build();
        }

        if (structDefId == null || structDefId.getName().isBlank()) {
            throw new LHSerdeException("Cannot serialize InlineStruct without a StructDefId name");
        }

        return VariableValue.newBuilder()
                .setStruct(Struct.newBuilder().setStructDefId(structDefId).setStruct(inlineStruct))
                .build();
    }

    /**
     * Serializes a Java Object to a Struct based on the object's properties that have public getter methods.
     * @param o is a Java object
     * @return a Struct where the fields mirror the object's properties
     */
    public static Struct serializeToStruct(Object o) {
        return serializeToStruct(o, LHTypeAdapterRegistry.empty());
    }

    public static Struct serializeToStruct(Object o, LHTypeAdapterRegistry typeAdapterRegistry) {
        return serializeToStruct(o, typeAdapterRegistry, Map.of());
    }

    public static Struct serializeToStruct(
            Object o, LHTypeAdapterRegistry typeAdapterRegistry, Map<String, String> placeholderValues) {
        LHClassType lhClassType = LHClassType.fromJavaClass(o.getClass(), typeAdapterRegistry, placeholderValues);

        return serializeToStruct(o, lhClassType, typeAdapterRegistry, placeholderValues);
    }

    private static Struct serializeToStruct(
            Object o,
            LHClassType lhClassType,
            LHTypeAdapterRegistry typeAdapterRegistry,
            Map<String, String> placeholderValues) {
        if (!(lhClassType instanceof LHStructDefType) && !(lhClassType instanceof LHInlineStructDefType)) {
            throw new IllegalStateException("Cannot serialize given object to Struct");
        }

        Struct.Builder outputStruct = Struct.newBuilder();
        if (lhClassType instanceof LHStructDefType) {
            outputStruct.setStructDefId(((LHStructDefType) lhClassType).getStructDefId());
        }

        InlineStruct.Builder inlineStruct = InlineStruct.newBuilder();

        try {
            List<LHStructProperty> lhStructProperties = lhClassType instanceof LHStructDefType
                    ? ((LHStructDefType) lhClassType).getStructProperties()
                    : ((LHInlineStructDefType) lhClassType).getStructProperties();

            for (LHStructProperty property : lhStructProperties) {
                VariableValue fieldValue = property.getValueFrom(o, typeAdapterRegistry, placeholderValues);

                if (property.isOneofHelper()) {
                    if (fieldValue != null)
                        inlineStruct.putAllFields(
                                fieldValue.getStruct().getStruct().getFieldsMap());
                    continue;
                }
                if (fieldValue == null && property.getOneofGroup() != null) continue;
                if (fieldValue == null) {
                    fieldValue = VariableValue.newBuilder().build();
                }

                StructField structField =
                        StructField.newBuilder().setValue(fieldValue).build();

                inlineStruct.putFields(property.getFieldName(), structField);
            }
        } catch (Exception e) {
            throw new LHSerdeException(
                    e, "Failed serializing object to Struct: " + o.getClass().getName());
        }

        LHStructSchema.validateSelections(inlineStruct.build(), LHStructSchema.definition(lhClassType));
        outputStruct.setStruct(inlineStruct);

        return outputStruct.build();
    }

    /**
     * Converts a ValueCase (from the VariableValue.value oneof field) to a
     * VariableType Enum.
     *
     * @param valueCase is the ValueCase from the VariableValue.
     * @return the corresponding VariableType.
     */
    public static VariableType fromValueCase(ValueCase valueCase) {
        switch (valueCase) {
            case STR:
                return VariableType.STR;
            case BYTES:
                return VariableType.BYTES;
            case INT:
                return VariableType.INT;
            case DOUBLE:
                return VariableType.DOUBLE;
            case JSON_ARR:
                return VariableType.JSON_ARR;
            case JSON_OBJ:
                return VariableType.JSON_OBJ;
            case BOOL:
                return VariableType.BOOL;
            case WF_RUN_ID:
                return VariableType.WF_RUN_ID;
            case UTC_TIMESTAMP:
                return VariableType.TIMESTAMP;
            case VALUE_NOT_SET:
            default:
                return null;
        }
    }

    public static boolean isINT(Class<?> cls) {
        return (Integer.class.isAssignableFrom(cls)
                || Long.class.isAssignableFrom(cls)
                || int.class.isAssignableFrom(cls)
                || long.class.isAssignableFrom(cls));
    }

    public static boolean isDOUBLE(Class<?> cls) {
        return (Double.class.isAssignableFrom(cls)
                || Float.class.isAssignableFrom(cls)
                || double.class.isAssignableFrom(cls)
                || float.class.isAssignableFrom(cls));
    }

    public static boolean isSTR(Class<?> cls) {
        return String.class.isAssignableFrom(cls);
    }

    public static boolean isBOOL(Class<?> cls) {
        return (Boolean.class.isAssignableFrom(cls) || boolean.class.isAssignableFrom(cls));
    }

    public static boolean isBYTES(Class<?> cls) {
        return byte[].class.isAssignableFrom(cls);
    }

    public static boolean isJSON_ARR(Class<?> cls) {
        return List.class.isAssignableFrom(cls) || cls.isArray();
    }

    public static boolean isWfRunId(Class<?> cls) {
        return WfRunId.class.isAssignableFrom(cls);
    }

    public static boolean isTIMESTAMP(Class<?> cls) {
        return Instant.class.isAssignableFrom(cls)
                || Date.class.isAssignableFrom(cls)
                || Timestamp.class.isAssignableFrom(cls)
                || LocalDateTime.class.isAssignableFrom(cls);
    }

    public static VariableType javaClassToLHVarType(Class<?> cls) {
        return javaClassToLHVarType(cls, LHTypeAdapterRegistry.empty());
    }

    public static VariableType javaClassToLHVarType(Class<?> cls, LHTypeAdapterRegistry typeAdapterRegistry) {
        VariableType adapterType = getTypeAdapterForClass(cls, typeAdapterRegistry)
                .map(LHTypeAdapter::getVariableType)
                .orElse(VariableType.UNRECOGNIZED);

        if (adapterType != VariableType.UNRECOGNIZED) {
            return adapterType;
        }

        if (isINT(cls)) return VariableType.INT;

        if (isDOUBLE(cls)) return VariableType.DOUBLE;

        if (isSTR(cls)) return VariableType.STR;

        if (isBOOL(cls)) return VariableType.BOOL;

        if (isBYTES(cls)) return VariableType.BYTES;

        if (isJSON_ARR(cls)) return VariableType.JSON_ARR;

        if (isWfRunId(cls)) return VariableType.WF_RUN_ID;

        if (isTIMESTAMP(cls)) return VariableType.TIMESTAMP;

        return VariableType.JSON_OBJ;
    }

    public static boolean isJavaClassLHPrimitive(Class<?> clazz) {
        if (clazz.isPrimitive()) return true;
        if (clazz.equals(Short.class)) return true;
        if (clazz.equals(Integer.class)) return true;
        if (clazz.equals(Boolean.class)) return true;
        if (clazz.equals(Long.class)) return true;
        if (clazz.equals(Float.class)) return true;
        if (clazz.equals(Double.class)) return true;
        if (clazz.equals(String.class)) return true;
        if (clazz.equals(WfRunId.class)) return true;
        if (clazz.equals(Byte[].class)) return true;
        if (clazz.equals(byte[].class)) return true;
        return false;
    }

    public static boolean areVariableValuesEqual(VariableValue a, VariableValue b) {
        if (a.getValueCase() != b.getValueCase()) return false;

        switch (a.getValueCase()) {
            case INT:
                return a.getInt() == b.getInt();
            case DOUBLE:
                return a.getDouble() == b.getDouble();
            case STR:
                return a.getStr().equals(b.getStr());
            case BOOL:
                return a.getBool() == b.getBool();
            case JSON_ARR:
                return a.getJsonArr().equals(b.getJsonArr());
            case JSON_OBJ:
                return a.getJsonObj().equals(b.getJsonObj());
            case BYTES:
                return a.getBytes().equals(b.getBytes());
            case WF_RUN_ID:
                return a.getWfRunId().equals(b.getWfRunId());
            case UTC_TIMESTAMP:
                return a.getUtcTimestamp().equals(b.getUtcTimestamp());
            case ARRAY:
                if (a.getArray().getItemsCount() != b.getArray().getItemsCount()) {
                    return false;
                }
                for (int i = 0; i < a.getArray().getItemsCount(); i++) {
                    if (!areVariableValuesEqual(
                            a.getArray().getItems(i), b.getArray().getItems(i))) {
                        return false;
                    }
                }
                return true;
            case VALUE_NOT_SET:
                return true;
            default:
                break;
        }
        throw new IllegalStateException("Not possible to get here");
    }
}
