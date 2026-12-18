package io.littlehorse.common.model.getable.core.variable;

import com.google.gson.JsonSyntaxException;
import com.google.protobuf.ByteString;
import com.google.protobuf.Message;
import com.google.protobuf.Timestamp;
import com.jayway.jsonpath.Configuration;
import com.jayway.jsonpath.DocumentContext;
import com.jayway.jsonpath.JsonPath;
import com.jayway.jsonpath.Option;
import com.jayway.jsonpath.ParseContext;
import com.jayway.jsonpath.PathNotFoundException;
import io.littlehorse.common.LHSerializable;
import io.littlehorse.common.exceptions.LHVarSubError;
import io.littlehorse.common.model.getable.global.structdef.InlineArrayDefModel;
import io.littlehorse.common.model.getable.global.structdef.InlineMapDefModel;
import io.littlehorse.common.model.getable.global.wfspec.TypeDefinitionModel;
import io.littlehorse.common.model.getable.global.wfspec.variable.LHPathModel;
import io.littlehorse.common.model.getable.objectId.WfRunIdModel;
import io.littlehorse.common.util.LHUtil;
import io.littlehorse.sdk.common.proto.LHPath.Selector;
import io.littlehorse.sdk.common.proto.TypeDefinition.DefinedTypeCase;
import io.littlehorse.sdk.common.proto.VariableMutationType;
import io.littlehorse.sdk.common.proto.VariableType;
import io.littlehorse.sdk.common.proto.VariableValue;
import io.littlehorse.sdk.common.proto.VariableValue.ValueCase;
import io.littlehorse.server.streams.topology.core.ExecutionContext;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.tuple.Pair;

@Slf4j
@Getter
public class VariableValueModel extends LHSerializable<VariableValue> {

    private ValueCase valueType;
    private Map<String, Object> jsonObjVal;
    private List<Object> jsonArrVal;
    private Double doubleVal;
    private Boolean boolVal;
    private String strVal;
    private Long intVal;
    private byte[] bytesVal;
    private WfRunIdModel wfRunId;
    private StructModel struct;
    private Timestamp utcTimestampVal;
    private ArrayModel array;
    private MapModel map;

    private ExecutionContext context;

    @Getter(AccessLevel.NONE)
    private String deserializationError;

    private String jsonStr;

    // Parsing JSON numbers into Long/Double can lose precision. When that happens we keep the received
    // numbers' exact text and return it for as long as the parsed value still serializes unchanged.
    @Getter(AccessLevel.NONE)
    private String exactJson;

    @Getter(AccessLevel.NONE)
    private String parsedJsonAtLoad;

    public static VariableValueModel fromProto(VariableValue proto, ExecutionContext context) {
        VariableValueModel out = new VariableValueModel();
        out.initFrom(proto, context);
        return out;
    }

    public Optional<String> getDeserializationError() {
        return Optional.ofNullable(deserializationError);
    }

    @Override
    public Class<VariableValue> getProtoBaseClass() {
        return VariableValue.class;
    }

    @Override
    public void initFrom(Message proto, ExecutionContext context) {
        this.context = context;
        VariableValue p = (VariableValue) proto;
        valueType = p.getValueCase();
        switch (valueType) {
            case JSON_ARR:
                try {
                    jsonArrVal = LHUtil.strToJsonArr(p.getJsonArr());
                    preserveExactJson(p.getJsonArr(), jsonArrVal);
                } catch (JsonSyntaxException jsonSyntaxException) {
                    jsonStr = p.getJsonArr();
                    this.deserializationError = "Error deserializing JSON Arr";
                    jsonArrVal = new ArrayList<Object>();
                }
                break;
            case JSON_OBJ:
                try {
                    jsonObjVal = LHUtil.strToJsonObj(p.getJsonObj());
                    preserveExactJson(p.getJsonObj(), jsonObjVal);
                } catch (JsonSyntaxException jsonSyntaxException) {
                    jsonStr = p.getJsonObj();
                    this.deserializationError = "Error deserializing JSON Obj";
                    jsonObjVal = new HashMap<String, Object>();
                }
                break;
            case DOUBLE:
                doubleVal = p.getDouble();
                break;
            case BOOL:
                boolVal = p.getBool();
                break;
            case STR:
                strVal = p.getStr();
                break;
            case INT:
                intVal = p.getInt();
                break;
            case BYTES:
                bytesVal = p.getBytes().toByteArray();
                break;
            case UTC_TIMESTAMP:
                utcTimestampVal = p.getUtcTimestamp();
                break;
            case WF_RUN_ID:
                wfRunId = WfRunIdModel.fromProto(p.getWfRunId(), WfRunIdModel.class, context);
                break;
            case STRUCT:
                struct = StructModel.fromProto(p.getStruct(), StructModel.class, context);
                break;
            case ARRAY:
                array = ArrayModel.fromProto(p.getArray(), ArrayModel.class, context);
                break;
            case MAP:
                map = MapModel.fromProto(p.getMap(), MapModel.class, context);
                break;
            case VALUE_NOT_SET:
                // it's a null variable! Nothing to do.
                break;
        }
    }

    public TypeDefinitionModel getTypeDefinition() {
        if (this.valueType == ValueCase.STRUCT) {
            if (this.struct.getStructDefId() == null) {
                return new TypeDefinitionModel();
            }
            return new TypeDefinitionModel(this.struct.getStructDefId());
        } else if (this.valueType == ValueCase.ARRAY) {
            // If the ArrayModel has an authoritative element type, prefer it. This
            // is set at ingress (RunWf/Task returns) to avoid per-item checks later.
            if (this.array.getElementType() != null) {
                return new TypeDefinitionModel(new InlineArrayDefModel(this.array.getElementType()));
            }

            if (this.array.getItems().isEmpty()) {
                return new TypeDefinitionModel(new InlineArrayDefModel(new TypeDefinitionModel()));
            }

            TypeDefinitionModel firstItemType =
                    new TypeDefinitionModel(this.array.getItems().get(0).getTypeDefinition());
            InlineArrayDefModel inlineArrayDefOfItemType = new InlineArrayDefModel(firstItemType);

            return new TypeDefinitionModel(inlineArrayDefOfItemType);
        } else if (this.valueType == ValueCase.MAP) {
            if (this.map.getMapType() != null) {
                return new TypeDefinitionModel(this.map.getMapType());
            }

            if (this.map.getEntries().isEmpty()) {
                return new TypeDefinitionModel(
                        new InlineMapDefModel(new TypeDefinitionModel(), new TypeDefinitionModel()));
            }

            MapModel.MapEntryModel firstEntry = this.map.getEntries().get(0);
            TypeDefinitionModel keyType =
                    new TypeDefinitionModel(firstEntry.getKey().getTypeDefinition());
            TypeDefinitionModel valueType =
                    new TypeDefinitionModel(firstEntry.getValue().getTypeDefinition());
            return new TypeDefinitionModel(new InlineMapDefModel(keyType, valueType));
        }

        VariableType primitiveType = fromValueCase(valueType);

        if (primitiveType == null) return new TypeDefinitionModel();

        return new TypeDefinitionModel(primitiveType);
    }

    private String getJsonString() throws LHVarSubError {
        if (valueType == ValueCase.JSON_ARR) {
            return toProto().getJsonArr();
        } else if (valueType == ValueCase.JSON_OBJ) {
            return toProto().getJsonObj();
        } else {
            throw new IllegalStateException(
                    "This is a bug: Variable is of type " + valueType + " but asked for json str from that variable.");
        }
    }

    private static VariableType fromValueCase(ValueCase valueCase) {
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

    public void updateJsonViaJsonPath(String jsonPath, Object toPut) throws LHVarSubError {
        String jsonString = getJsonString();
        String newJsonString;
        try {
            ParseContext parser =
                    JsonPath.using(Configuration.defaultConfiguration().addOptions(Option.DEFAULT_PATH_LEAF_TO_NULL));
            DocumentContext jsonDoc = parser.parse(jsonString);

            newJsonString = jsonDoc.set(jsonPath, toPut).jsonString();
        } catch (Exception jsonExn) {
            throw new LHVarSubError(
                    jsonExn,
                    "Failed updating jsonPath " + jsonPath + " on object " + jsonString + ": " + jsonExn.getMessage());
        }

        if (getTypeDefinition().getPrimitiveType() == VariableType.JSON_ARR) {
            jsonArrVal = LHUtil.strToJsonArr(newJsonString);
        } else if (getTypeDefinition().getPrimitiveType() == VariableType.JSON_OBJ) {
            jsonObjVal = LHUtil.strToJsonObj(newJsonString);
        }
    }

    public VariableValue.Builder toProto() {
        VariableValue.Builder out = VariableValue.newBuilder();
        switch (valueType) {
            case JSON_ARR:
                if (this.deserializationError != null) {
                    out.setJsonArr((this.jsonStr));
                } else if (jsonArrVal != null) {
                    out.setJsonArr(serializeJson(jsonArrVal));
                }
                break;
            case JSON_OBJ:
                if (this.deserializationError != null) {
                    out.setJsonObj(this.jsonStr);
                } else if (jsonObjVal != null) {
                    out.setJsonObj(serializeJson(jsonObjVal));
                }
                break;
            case DOUBLE:
                if (doubleVal != null) out.setDouble(doubleVal);
                break;
            case BOOL:
                if (boolVal != null) out.setBool(boolVal);
                break;
            case STR:
                if (strVal != null) out.setStr(strVal);
                break;
            case INT:
                if (intVal != null) out.setInt(intVal);
                break;
            case BYTES:
                if (bytesVal != null) {
                    out.setBytes(ByteString.copyFrom(bytesVal));
                }
                break;
            case WF_RUN_ID:
                if (wfRunId != null) {
                    out.setWfRunId(wfRunId.toProto());
                }
                break;
            case STRUCT:
                if (struct != null) {
                    out.setStruct(struct.toProto());
                }
                break;
            case UTC_TIMESTAMP:
                if (utcTimestampVal != null) {
                    out.setUtcTimestamp(utcTimestampVal);
                }
                break;
            case ARRAY:
                if (array != null) {
                    out.setArray(array.toProto());
                }
                break;
            case MAP:
                if (map != null) {
                    out.setMap(map.toProto());
                }
                break;
            case VALUE_NOT_SET:
                // nothing to do
                break;
        }

        return out;
    }

    private void preserveExactJson(String received, Object parsed) {
        if (parsed == null) return;
        try {
            String parsedJson = LHUtil.objToString(parsed);
            if (received.equals(parsedJson)) return;

            String exact = LHUtil.toCompactJsonPreservingNumbers(received);
            if (!exact.equals(parsedJson)) {
                exactJson = exact;
                parsedJsonAtLoad = parsedJson;
            }
        } catch (RuntimeException exn) {
            // Best effort: fall back to serializing the parsed value.
        }
    }

    private String serializeJson(Object parsed) {
        String current = LHUtil.objToString(parsed);
        // Comparing serialized output also catches in-place edits made through getJsonObjVal()/getJsonArrVal().
        return exactJson != null && current.equals(parsedJsonAtLoad) ? exactJson : current;
    }

    public VariableValueModel getCopy() {
        VariableValueModel out = new VariableValueModel();
        out.initFrom(toProto().build(), context);
        return out;
    }

    /**
     * Returns true if the value is empty, which is the LittleHorse equivalent of
     * `null`.
     */
    public boolean isEmpty() {
        return valueType == ValueCase.VALUE_NOT_SET;
    }

    public VariableValueModel operate(
            VariableMutationType operation, VariableValueModel rhs, TypeDefinitionModel typeToCoerceTo)
            throws LHVarSubError {

        if (operation == VariableMutationType.ASSIGN) {
            if (rhs.isNull()) {
                return new VariableValueModel();
            } else {
                return rhs.coerceToType(typeToCoerceTo);
            }
        }

        if (typeToCoerceTo.getDefinedTypeCase() == DefinedTypeCase.STRUCT_DEF_ID) {
            throw new LHVarSubError(null, "Unsupported operation for Structs: " + operation);
        }

        if (operation == VariableMutationType.ADD) {
            return typeToCoerceTo.getPrimitiveType() == VariableType.DOUBLE
                    ? asDouble().add(rhs)
                    : add(rhs);
        } else if (operation == VariableMutationType.SUBTRACT) {
            return typeToCoerceTo.getPrimitiveType() == VariableType.DOUBLE
                    ? asDouble().subtract(rhs)
                    : subtract(rhs);
        } else if (operation == VariableMutationType.MULTIPLY) {
            return typeToCoerceTo.getPrimitiveType() == VariableType.DOUBLE
                    ? asDouble().multiply(rhs)
                    : multiply(rhs);
        } else if (operation == VariableMutationType.DIVIDE) {
            return typeToCoerceTo.getPrimitiveType() == VariableType.DOUBLE
                    ? asDouble().divide(rhs)
                    : divide(rhs);
        } else if (operation == VariableMutationType.EXTEND) {
            return extend(rhs);
        } else if (operation == VariableMutationType.REMOVE_IF_PRESENT) {
            return removeIfPresent(rhs);
        } else if (operation == VariableMutationType.REMOVE_INDEX) {
            return removeIndex(rhs);
        } else if (operation == VariableMutationType.REMOVE_KEY) {
            return removeKey(rhs);
        } else if (operation == VariableMutationType.AND) {
            return and(rhs);
        } else if (operation == VariableMutationType.OR) {
            return or(rhs);
        } else if (operation == VariableMutationType.POW) {
            return pow(rhs);
        }
        throw new RuntimeException("Unsupported operation: " + operation);
    }

    public boolean isNull() {
        return valueType == ValueCase.VALUE_NOT_SET;
    }

    public VariableValueModel get(LHPathModel path) throws LHVarSubError {
        return get(path, new HashMap<>());
    }

    public VariableValueModel get(LHPathModel path, Map<Selector, VariableValueModel> resolvedMapKeys)
            throws LHVarSubError {
        if (path == null || path.getPath().isEmpty()) {
            return this;
        }

        VariableValueModel val = this;
        for (Selector selector : path.getPath()) {
            val = val.getSingleStep(selector, resolvedMapKeys);
        }

        return val;
    }

    public void updateViaLhPath(
            LHPathModel path, Map<Selector, VariableValueModel> resolvedMapKeys, VariableValueModel value)
            throws LHVarSubError {
        updateViaLhPath(path, resolvedMapKeys, value, false);
    }

    public void updateViaLhPath(
            LHPathModel path,
            Map<Selector, VariableValueModel> resolvedMapKeys,
            VariableValueModel value,
            boolean unsetAlternative)
            throws LHVarSubError {
        List<Selector> selectors = path.getPath();
        if (selectors.isEmpty()) {
            throw new LHVarSubError(null, "Empty LHPath on LHS mutation");
        }

        VariableValueModel target = this;
        for (int i = 0; i < selectors.size() - 1; i++) {
            target = target.getSingleStep(selectors.get(i), resolvedMapKeys);
            if (target.isNull()) {
                throw new LHVarSubError(null, "Cannot assign through a missing value in an LHPath");
            }
        }

        Selector last = selectors.get(selectors.size() - 1);
        if (unsetAlternative && target.valueType == ValueCase.STRUCT && value.isNull()) {
            target.struct.getInlineStruct().getFields().remove(last.getKey());
        } else {
            target.setAtSelector(last, resolvedMapKeys, value);
        }
    }

    private VariableValueModel getSingleStep(Selector selector, Map<Selector, VariableValueModel> resolvedMapKeys)
            throws LHVarSubError {
        switch (valueType) {
            case STRUCT:
                if (selector.getSelectorTypeCase() != Selector.SelectorTypeCase.KEY) {
                    throw new LHVarSubError(null, "Expected key selector when accessing STRUCT");
                }
                StructFieldModel field = struct.getInlineStruct().getFields().get(selector.getKey());
                return field == null ? new VariableValueModel() : field.getValue();
            case ARRAY:
                if (selector.getSelectorTypeCase() != Selector.SelectorTypeCase.INDEX
                        && selector.getSelectorTypeCase() != Selector.SelectorTypeCase.DYNAMIC) {
                    throw new LHVarSubError(null, "Expected index selector when accessing ARRAY");
                }
                int index = indexForSelector(selector, resolvedMapKeys);
                if (index < 0 || index >= array.getItems().size()) {
                    throw new LHVarSubError(null, "Array index out of bounds: " + index);
                }
                return array.getItems().get(index);
            case MAP:
                VariableValueModel mapKey = mapKeyForSelector(selector, resolvedMapKeys);
                for (MapModel.MapEntryModel entry : map.getEntries()) {
                    if (entry.getKey().equals(mapKey)) {
                        return entry.getValue();
                    }
                }
                return new VariableValueModel();
            case JSON_ARR:
            case JSON_OBJ:
                return jsonPath(jsonPathForSelector(selector, resolvedMapKeys));
            case BOOL:
            case BYTES:
            case DOUBLE:
            case INT:
            case STR:
            case UTC_TIMESTAMP:
            case WF_RUN_ID:
            case VALUE_NOT_SET:
            default:
                throw new LHVarSubError(null, "Cannot 'get' on " + valueType);
        }
    }

    private void setAtSelector(
            Selector selector, Map<Selector, VariableValueModel> resolvedMapKeys, VariableValueModel value)
            throws LHVarSubError {
        switch (valueType) {
            case STRUCT:
                if (selector.getSelectorTypeCase() != Selector.SelectorTypeCase.KEY) {
                    throw new LHVarSubError(null, "Expected key selector when updating STRUCT");
                }
                StructFieldModel field = struct.getInlineStruct().getFields().get(selector.getKey());
                if (field == null) {
                    field = new StructFieldModel();
                    field.setMasked(false);
                    struct.getInlineStruct().getFields().put(selector.getKey(), field);
                }
                field.setValue(value.getCopy());
                return;
            case ARRAY:
                if (selector.getSelectorTypeCase() != Selector.SelectorTypeCase.INDEX
                        && selector.getSelectorTypeCase() != Selector.SelectorTypeCase.DYNAMIC) {
                    throw new LHVarSubError(null, "Expected index selector when updating ARRAY");
                }
                int index = indexForSelector(selector, resolvedMapKeys);
                if (index < 0 || index >= array.getItems().size()) {
                    throw new LHVarSubError(null, "Array index out of bounds: " + index);
                }
                array.getItems().set(index, value.getCopy());
                return;
            case MAP:
                VariableValueModel mapKey = mapKeyForSelector(selector, resolvedMapKeys);
                for (int i = 0; i < map.getEntries().size(); i++) {
                    MapModel.MapEntryModel entry = map.getEntries().get(i);
                    if (entry.getKey().equals(mapKey)) {
                        map.getEntries()
                                .set(
                                        i,
                                        new MapModel.MapEntryModel(
                                                entry.getKey().getCopy(), value.getCopy()));
                        return;
                    }
                }
                map.getEntries().add(new MapModel.MapEntryModel(mapKey.getCopy(), value.getCopy()));
                return;
            case JSON_ARR:
            case JSON_OBJ:
                updateJsonViaJsonPath(jsonPathForSelector(selector, resolvedMapKeys), value.getVal());
                return;
            case BOOL:
            case BYTES:
            case DOUBLE:
            case INT:
            case STR:
            case UTC_TIMESTAMP:
            case WF_RUN_ID:
            case VALUE_NOT_SET:
            default:
                throw new LHVarSubError(null, "Cannot set on " + valueType);
        }
    }

    private static VariableValueModel mapKeyForSelector(
            Selector selector, Map<Selector, VariableValueModel> resolvedMapKeys) throws LHVarSubError {
        return switch (selector.getSelectorTypeCase()) {
            case KEY -> new VariableValueModel(selector.getKey());
            case INDEX -> new VariableValueModel((long) selector.getIndex());
            case DYNAMIC -> {
                VariableValueModel resolvedKey = resolvedMapKeys.get(selector);
                if (resolvedKey == null) {
                    throw new LHVarSubError(null, "Dynamic selector was not resolved");
                }
                yield resolvedKey;
            }
            case SELECTORTYPE_NOT_SET -> throw new LHVarSubError(null, "Map selector is not set");
        };
    }

    private static int indexForSelector(Selector selector, Map<Selector, VariableValueModel> resolvedSelectors)
            throws LHVarSubError {
        if (selector.getSelectorTypeCase() == Selector.SelectorTypeCase.INDEX) {
            return selector.getIndex();
        }
        VariableValueModel resolvedIndex = resolvedSelectors.get(selector);
        if (resolvedIndex == null || resolvedIndex.getTypeDefinition().getPrimitiveType() != VariableType.INT) {
            throw new LHVarSubError(null, "Dynamic selector for Array must resolve to INT");
        }
        return Math.toIntExact(resolvedIndex.getIntVal());
    }

    private static String jsonPathForSelector(Selector selector, Map<Selector, VariableValueModel> resolvedSelectors)
            throws LHVarSubError {
        if (selector.getSelectorTypeCase() == Selector.SelectorTypeCase.KEY) {
            return "$." + selector.getKey();
        }
        if (selector.getSelectorTypeCase() == Selector.SelectorTypeCase.INDEX) {
            return "$[" + selector.getIndex() + "]";
        }
        VariableValueModel resolvedSelector = resolvedSelectors.get(selector);
        if (resolvedSelector == null) {
            throw new LHVarSubError(null, "Dynamic selector was not resolved");
        }
        if (resolvedSelector.getTypeDefinition().getPrimitiveType() == VariableType.STR) {
            return "$." + resolvedSelector.getStrVal();
        }
        if (resolvedSelector.getTypeDefinition().getPrimitiveType() == VariableType.INT) {
            return "$[" + resolvedSelector.getIntVal() + "]";
        }
        throw new LHVarSubError(null, "Dynamic selector for JSON must resolve to STR or INT");
    }

    public VariableValueModel jsonPath(String path) throws LHVarSubError {
        Object val;
        String jsonStr;
        if (getTypeDefinition().getPrimitiveType() == VariableType.JSON_ARR) {
            jsonStr = LHUtil.objToString(jsonArrVal);
        } else if (getTypeDefinition().getPrimitiveType() == VariableType.JSON_OBJ) {
            jsonStr = LHUtil.objToString(jsonObjVal);
        } else {
            throw new LHVarSubError(null, "Cannot jsonpath on " + valueType);
        }

        try {
            val = JsonPath.parse(jsonStr).read(path);
        } catch (PathNotFoundException exn) {
            return new VariableValueModel();
        } catch (Exception exn) {
            exn.printStackTrace();
            throw new LHVarSubError(
                    exn, "Failed accessing path " + path + " on data " + jsonStr + "  :\n" + exn.getMessage());
        }

        if (val == null) {
            // We do not differentiate between the key not being there and the key being
            // explicitly
            // set to the value of null.
            return new VariableValueModel();
        }

        if (Long.class.isAssignableFrom(val.getClass())) {
            return new VariableValueModel((long) val);
        } else if (Integer.class.isAssignableFrom(val.getClass())) {
            return new VariableValueModel((long) ((Integer) val));
        } else if (String.class.isAssignableFrom(val.getClass())) {
            return new VariableValueModel((String) val);
        } else if (Boolean.class.isAssignableFrom(val.getClass())) {
            return new VariableValueModel((Boolean) val);
        } else if (Double.class.isAssignableFrom(val.getClass())) {
            return new VariableValueModel((Double) val);
        } else if (val instanceof BigDecimal bigDecimal) {
            return new VariableValueModel(bigDecimal.doubleValue());
        } else if (val instanceof BigInteger bigInteger) {
            try {
                return new VariableValueModel(bigInteger.longValueExact());
            } catch (ArithmeticException exn) {
                String errorMessage = "Not possible to get this from jsonpath path=%s type=%s reason=out_of_int64_range"
                        .formatted(path, val.getClass().getName());
                log.error(errorMessage);
                throw new RuntimeException(errorMessage, exn);
            }
        } else if (Map.class.isAssignableFrom(val.getClass())) {
            return new VariableValueModel((Map<String, Object>) val);
        } else if (List.class.isAssignableFrom(val.getClass())) {
            return new VariableValueModel((List<Object>) val);
        } else {
            String errorMessage = "Not possible to get this from jsonpath path=%s type=%s"
                    .formatted(path, val.getClass().getName());
            log.error(errorMessage);
            throw new RuntimeException(errorMessage);
        }
    }

    public VariableValueModel add(VariableValueModel rhs) throws LHVarSubError {
        if (rhs.getTypeDefinition().getPrimitiveType() == null) {
            throw new LHVarSubError(null, "Cannot add by null");
        }
        if (getTypeDefinition().getPrimitiveType() == VariableType.INT) {
            if (rhs.getTypeDefinition().getPrimitiveType() == VariableType.DOUBLE) {
                return new VariableValueModel((long) (asDouble().doubleVal + rhs.asDouble().doubleVal));
            }
            return new VariableValueModel(asInt().intVal + rhs.asInt().intVal);
        } else if (getTypeDefinition().getPrimitiveType() == VariableType.DOUBLE) {
            return new VariableValueModel(asDouble().doubleVal + rhs.asDouble().doubleVal);
        } else if (getTypeDefinition().getPrimitiveType() == VariableType.STR) {
            return new VariableValueModel(asStr().strVal + rhs.asStr().strVal);
        } else if (getTypeDefinition().getPrimitiveType() == VariableType.JSON_ARR) {
            List<Object> jsonList = getJsonArrVal();
            List<Object> newList = new ArrayList<>();
            newList.addAll(jsonList);
            newList.add(rhs.getVal());
            return new VariableValueModel(newList);
        }
        throw new LHVarSubError(null, "Cannot add to var of type " + valueType);
    }

    public VariableValueModel subtract(VariableValueModel rhs) throws LHVarSubError {
        if (rhs.getTypeDefinition().getPrimitiveType() == null) {
            throw new LHVarSubError(null, "Cannot subtract null");
        }
        if (getTypeDefinition().getPrimitiveType() == VariableType.INT) {
            if (rhs.getTypeDefinition().getPrimitiveType() == VariableType.DOUBLE) {
                return new VariableValueModel((long) (asDouble().doubleVal - rhs.asDouble().doubleVal));
            }
            return new VariableValueModel(asInt().intVal - rhs.asInt().intVal);
        } else if (getTypeDefinition().getPrimitiveType() == VariableType.DOUBLE) {
            return new VariableValueModel(asDouble().doubleVal - rhs.asDouble().doubleVal);
        }
        throw new LHVarSubError(null, "Cannot subtract from var of type " + valueType);
    }

    public VariableValueModel and(VariableValueModel rhs) throws LHVarSubError {
        return new VariableValueModel(asBool().getBoolVal() && rhs.asBool().getBoolVal());
    }

    public VariableValueModel or(VariableValueModel rhs) throws LHVarSubError {
        return new VariableValueModel(asBool().getBoolVal() || rhs.asBool().getBoolVal());
    }

    public VariableValueModel pow(VariableValueModel rhs) throws LHVarSubError {
        if (getTypeDefinition().getDefinedTypeCase() != DefinedTypeCase.PRIMITIVE_TYPE
                || getTypeDefinition().getPrimitiveType() == null
                || (getTypeDefinition().getPrimitiveType() != VariableType.INT
                        && getTypeDefinition().getPrimitiveType() != VariableType.DOUBLE)) {
            throw new LHVarSubError(
                    null, String.format("Cannot exponentiate base value of type %s", getTypeDefinition()));
        }
        if (rhs.getTypeDefinition().getDefinedTypeCase() != DefinedTypeCase.PRIMITIVE_TYPE
                || rhs.getTypeDefinition().getPrimitiveType() == null
                || (rhs.getTypeDefinition().getPrimitiveType() != VariableType.INT
                        && rhs.getTypeDefinition().getPrimitiveType() != VariableType.DOUBLE)) {
            throw new LHVarSubError(null, String.format("Cannot exponentiate by type %s", rhs.getTypeDefinition()));
        }

        if (getTypeDefinition().getPrimitiveType() == VariableType.DOUBLE
                || rhs.getTypeDefinition().getPrimitiveType() == VariableType.DOUBLE) {
            double result = Math.pow(asDouble().doubleVal, rhs.asDouble().doubleVal);
            if (!Double.isFinite(result)) {
                throw new LHVarSubError(
                        null,
                        String.format(
                                "Exponentiation result is not finite: Base %s, Exponent %s",
                                asDouble().doubleVal, rhs.asDouble().doubleVal));
            }
            return new VariableValueModel(result);
        } else {
            double result = Math.pow(asInt().intVal, rhs.asInt().intVal);
            if (!Double.isFinite(result)) {
                throw new LHVarSubError(
                        null,
                        String.format(
                                "Exponentiation result is not finite: Base %s, Exponent %s",
                                asInt().intVal, rhs.asInt().intVal));
            }
            if (result > Long.MAX_VALUE || result < Long.MIN_VALUE) {
                throw new LHVarSubError(
                        null,
                        String.format(
                                "Exponentiation result is out of range for INT: Base %s, Exponent %s",
                                asInt().intVal, rhs.asInt().intVal));
            }
            return new VariableValueModel((long) result);
        }
    }

    public VariableValueModel multiply(VariableValueModel rhs) throws LHVarSubError {
        if (rhs.getTypeDefinition().getPrimitiveType() == null) {
            throw new LHVarSubError(null, "Cannot multiply by null");
        }
        if (getTypeDefinition().getPrimitiveType() == VariableType.INT) {
            if (rhs.getTypeDefinition().getPrimitiveType() == VariableType.DOUBLE) {
                return new VariableValueModel((long) (asDouble().doubleVal * rhs.asDouble().doubleVal));
            }
            return new VariableValueModel((long) (intVal * rhs.asInt().intVal));
        } else if (getTypeDefinition().getPrimitiveType() == VariableType.DOUBLE) {
            return new VariableValueModel((double) (asDouble().doubleVal * rhs.asDouble().doubleVal));
        }
        throw new LHVarSubError(null, "Cannot multiply value of type " + valueType);
    }

    public VariableValueModel divide(VariableValueModel rhs) throws LHVarSubError {
        if (rhs.getTypeDefinition().getPrimitiveType() == null) {
            throw new LHVarSubError(null, "Cannot divide by null");
        }

        if (rhs.asDouble().doubleVal == 0) {
            throw new LHVarSubError(null, "Cannot divide by zero");
        }

        if (getTypeDefinition().getPrimitiveType() == VariableType.INT) {
            if (rhs.getTypeDefinition().getPrimitiveType() == VariableType.DOUBLE) {
                return new VariableValueModel((long) (asDouble().doubleVal / rhs.asDouble().doubleVal));
            } else {
                return new VariableValueModel((long) (intVal / rhs.asInt().intVal));
            }
        } else if (getTypeDefinition().getPrimitiveType() == VariableType.DOUBLE) {
            return new VariableValueModel((double) (asDouble().doubleVal / rhs.asDouble().doubleVal));
        }
        throw new LHVarSubError(null, "Cannot divide var of type " + valueType);
    }

    public VariableValueModel extend(VariableValueModel rhs) throws LHVarSubError {
        switch (getValueType()) {
            case JSON_ARR:
                List<Object> newList = new ArrayList<>();
                newList.addAll(asArr().jsonArrVal);
                newList.addAll(rhs.asArr().jsonArrVal);
                return new VariableValueModel(newList);
            case BYTES:
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                try {
                    if (bytesVal != null) baos.write(bytesVal);
                    rhs = rhs.asBytes();
                    if (rhs.bytesVal != null) baos.write(rhs.bytesVal);
                } catch (IOException exn) {
                    throw new LHVarSubError(exn, "Failed concatenating bytes");
                }
                return new VariableValueModel(baos.toByteArray());
            case STR:
                return new VariableValueModel(this.strVal + rhs.asStr().strVal);
            case ARRAY:
                ArrayModel arr = this.array;
                try {
                    ArrayList<VariableValueModel> newItems = new ArrayList<>();
                    if (arr.getItems() != null) {
                        newItems.addAll(arr.getItems().stream()
                                .map(item -> item.getCopy())
                                .toList());
                    }

                    TypeDefinitionModel elemType = arr.getElementType();

                    if (isArrayConcatenation(rhs)) {
                        for (VariableValueModel rhsItem : rhs.getArray().getItems()) {
                            newItems.add(rhsItem.getCopy());
                        }
                    } else {
                        VariableValueModel itemToAppend;
                        if (elemType != null && !elemType.isNull()) {
                            itemToAppend = rhs.coerceToType(elemType);
                        } else {
                            itemToAppend = rhs.getCopy();
                        }
                        newItems.add(itemToAppend);
                    }

                    ArrayModel newArr = new ArrayModel(newItems, elemType);
                    return new VariableValueModel(newArr);
                } catch (LHVarSubError exn) {
                    throw exn;
                } catch (Exception exn) {
                    throw new LHVarSubError(exn, "Failed extending ARRAY");
                }
            case MAP:
                MapModel thisMap = this.map;
                if (rhs.getValueType() != ValueCase.MAP) {
                    throw new LHVarSubError(null, "Cannot extend MAP with non-MAP value");
                }
                MapModel rhsMap = rhs.getMap();

                List<MapModel.MapEntryModel> mergedEntries = new ArrayList<>();
                if (thisMap.getEntries() != null) {
                    for (MapModel.MapEntryModel lhsEntry : thisMap.getEntries()) {
                        MapModel.MapEntryModel override = findEntryByKey(rhsMap, lhsEntry.getKey());
                        MapModel.MapEntryModel source = override != null ? override : lhsEntry;
                        mergedEntries.add(new MapModel.MapEntryModel(
                                source.getKey().getCopy(), source.getValue().getCopy()));
                    }
                }
                if (rhsMap.getEntries() != null) {
                    for (MapModel.MapEntryModel rhsEntry : rhsMap.getEntries()) {
                        if (findEntryByKey(thisMap, rhsEntry.getKey()) == null) {
                            mergedEntries.add(new MapModel.MapEntryModel(
                                    rhsEntry.getKey().getCopy(),
                                    rhsEntry.getValue().getCopy()));
                        }
                    }
                }

                MapModel resultMap = new MapModel();
                resultMap.getEntries().addAll(mergedEntries);
                resultMap.setMapType(thisMap.getMapType());
                return new VariableValueModel(resultMap);
            default:
        }
        throw new LHVarSubError(null, "Cannot extend var of type " + valueType);
    }

    private static MapModel.MapEntryModel findEntryByKey(MapModel map, VariableValueModel key) {
        if (map == null || map.getEntries() == null) {
            return null;
        }
        for (MapModel.MapEntryModel entry : map.getEntries()) {
            if (entry.getKey().equals(key)) {
                return entry;
            }
        }
        return null;
    }

    /**
     * Returns true when an EXTEND on this ARRAY should concatenate the RHS rather than append it
     * as a single element. This is the case when the RHS is an Array of the same type as this
     * Array, which distinguishes concatenation from appending an Array as one element to an
     * Array-of-Arrays.
     */
    private boolean isArrayConcatenation(VariableValueModel rhs) {
        if (rhs.getValueType() != ValueCase.ARRAY) {
            return false;
        }
        return this.getTypeDefinition().equals(rhs.getTypeDefinition());
    }

    public VariableValueModel removeIfPresent(VariableValueModel other) throws LHVarSubError {
        switch (getValueType()) {
            case JSON_ARR: {
                List<Object> lhsList = asArr().jsonArrVal;
                Object o = other.getVal();
                lhsList.removeIf(i -> {
                    return isEqual(i, o);
                });
                return new VariableValueModel(lhsList);
            }
            case ARRAY: {
                ArrayModel arr = this.array;
                try {
                    ArrayList<VariableValueModel> newItems = new ArrayList<>();

                    TypeDefinitionModel elemType = arr.getElementType();
                    VariableValueModel target;
                    if (elemType != null && !elemType.isNull()) {
                        target = other.coerceToType(elemType);
                    } else {
                        target = other.getCopy();
                    }

                    if (arr.getItems() != null) {
                        newItems.addAll(arr.getItems().stream()
                                .filter(v -> !v.equals(target))
                                .map(v -> v.getCopy())
                                .toList());
                    }

                    ArrayModel newArr = new ArrayModel(newItems, elemType);
                    return new VariableValueModel(newArr);
                } catch (LHVarSubError exn) {
                    throw exn;
                } catch (Exception exn) {
                    throw new LHVarSubError(exn, "Failed removing from ARRAY");
                }
            }
            default:
                throw new LHVarSubError(null, "Cannot removeIfPresent on var of type " + valueType);
        }
    }

    private boolean isEqual(Object a, Object b) {
        if (a instanceof Integer) {
            a = ((Integer) a).longValue();
        }
        if (b instanceof Integer) {
            b = ((Integer) b).longValue();
        }
        return Objects.equals(a, b);
    }

    public VariableValueModel removeIndex(VariableValueModel other) throws LHVarSubError {
        switch (getValueType()) {
            case JSON_ARR: {
                List<Object> lhsList = asArr().jsonArrVal;
                int idx = other.asInt32Exact();
                lhsList.remove(idx);
                return new VariableValueModel(lhsList);
            }
            case ARRAY: {
                ArrayModel arr = this.array;
                int idx = other.asInt32Exact();
                try {
                    ArrayList<VariableValueModel> newItems = new ArrayList<>();
                    if (arr.getItems() != null) {
                        if (idx < 0 || idx >= arr.getItems().size()) {
                            throw new LHVarSubError(null, "Index out of bounds: " + idx);
                        }
                        for (int i = 0; i < arr.getItems().size(); i++) {
                            if (i == idx) continue;
                            newItems.add(arr.getItems().get(i).getCopy());
                        }
                    }

                    ArrayModel newArr = new ArrayModel(newItems, arr.getElementType());
                    return new VariableValueModel(newArr);
                } catch (LHVarSubError exn) {
                    throw exn;
                } catch (Exception exn) {
                    throw new LHVarSubError(exn, "Failed removing index from ARRAY");
                }
            }
            default:
                throw new LHVarSubError(null, "Cannot removeIndex on var of type " + valueType);
        }
    }

    public VariableValueModel removeKey(VariableValueModel other) throws LHVarSubError {
        if (getValueType() == ValueCase.MAP) {
            MapModel thisMap = this.map;
            List<MapModel.MapEntryModel> newEntries = new ArrayList<>();
            if (thisMap.getEntries() != null) {
                for (MapModel.MapEntryModel e : thisMap.getEntries()) {
                    if (!e.getKey().equals(other)) {
                        newEntries.add(new MapModel.MapEntryModel(
                                e.getKey().getCopy(), e.getValue().getCopy()));
                    }
                }
            }
            MapModel resultMap = new MapModel();
            resultMap.getEntries().addAll(newEntries);
            resultMap.setMapType(thisMap.getMapType());
            return new VariableValueModel(resultMap);
        }
        Map<String, Object> m = asObj().jsonObjVal;
        m.remove(other.asStr().strVal);
        return new VariableValueModel(m);
    }

    public VariableValueModel sizeOf() throws LHVarSubError {
        switch (getValueType()) {
            case STR:
                if (strVal == null) {
                    throw new LHVarSubError(null, "Cannot get size of null string");
                }
                return new VariableValueModel(strVal.length());
            case JSON_ARR:
                if (jsonArrVal == null) {
                    throw new LHVarSubError(null, "Cannot get size of null json array");
                }
                return new VariableValueModel(jsonArrVal.size());
            case ARRAY:
                if (array == null || array.getItems() == null) {
                    throw new LHVarSubError(null, "Cannot get size of null array");
                }
                return new VariableValueModel(array.getItems().size());
            default:
                throw new LHVarSubError(null, "Cannot resolve size() for var of type " + valueType);
        }
    }

    public Object getVal() {
        switch (valueType) {
            case INT:
                return this.intVal;
            case DOUBLE:
                return this.doubleVal;
            case STR:
                return this.strVal;
            case BOOL:
                return this.boolVal;
            case JSON_ARR:
                return this.jsonArrVal;
            case JSON_OBJ:
                return this.jsonObjVal;
            case BYTES:
                return this.bytesVal;
            case WF_RUN_ID:
                return this.wfRunId;
            case STRUCT:
                return this.struct;
            case ARRAY:
                return this.array == null
                        ? null
                        : LHSerializable.fromProto(this.array.toProto().build(), ArrayModel.class, context);
            case MAP:
                return this.map == null
                        ? null
                        : LHSerializable.fromProto(this.map.toProto().build(), MapModel.class, context);
            case UTC_TIMESTAMP:
                return this.utcTimestampVal;
            case VALUE_NOT_SET:
            default:
                break;
        }
        return null;
    }

    public VariableValueModel coerceToType(TypeDefinitionModel otherType) throws LHVarSubError {
        if (valueType == ValueCase.STRUCT
                && struct != null
                && struct.getStructDefId() == null
                && otherType.getDefinedTypeCase() == DefinedTypeCase.INLINE_STRUCT_DEF) {
            return new VariableValueModel(struct);
        }

        if (getTypeDefinition().isNull()) {
            throw new LHVarSubError(null, "Coercing from NULL not supported.");
        } else if (otherType.isNull()) {
            throw new LHVarSubError(null, "Coercing to NULL not supported.");
        }

        if (getTypeDefinition().getDefinedTypeCase() != otherType.getDefinedTypeCase()) {
            throw new LHVarSubError(
                    null,
                    "Coercing from " + getTypeDefinition() + " to " + otherType + " or vice versa not supported.");
        }

        switch (getTypeDefinition().getDefinedTypeCase()) {
            case PRIMITIVE_TYPE:
                VariableType primitiveType = getTypeDefinition().getPrimitiveType();
                VariableType otherPrimitiveType = otherType.getPrimitiveType();
                if (primitiveType == null || otherPrimitiveType == null) {
                    throw new LHVarSubError(null, "Coercing to or from NULL not supported.");
                }

                switch (otherPrimitiveType) {
                    case BOOL:
                        return asBool();
                    case BYTES:
                        return asBytes();
                    case DOUBLE:
                        return asDouble();
                    case INT:
                        return asInt();
                    case JSON_ARR:
                        return asArr();
                    case JSON_OBJ:
                        return asObj();
                    case STR:
                        return asStr();
                    case TIMESTAMP:
                        return asTimestamp();
                    case WF_RUN_ID:
                        return asWfRunId();
                    default:
                        throw new LHVarSubError(null, "Unsupported type for coersion: " + otherType);
                }
            case STRUCT_DEF_ID:
                if (otherType.getStructDefId().equals(getTypeDefinition().getStructDefId())) {
                    return asStruct();
                }
                break;
            case INLINE_STRUCT_DEF:
                if (otherType.equals(getTypeDefinition())) {
                    return asStruct();
                }
                break;
            case INLINE_ARRAY_DEF:
                // If this array value has an unknown/empty element type (reported for empty
                // native arrays), allow coercion to any inline array target type. This lets
                // tasks return an empty native ARRAY and have it be assigned to a typed
                // array variable.
                TypeDefinitionModel thisArrayItemType =
                        getTypeDefinition().getInlineArrayDef().getArrayType();
                TypeDefinitionModel otherArrayItemType =
                        otherType.getInlineArrayDef().getArrayType();

                if (thisArrayItemType == null || thisArrayItemType.isNull()) {
                    return asArray();
                }

                if (thisArrayItemType.equals(otherArrayItemType)) {
                    return asArray();
                }
                break;
            case INLINE_MAP_DEF:
                TypeDefinitionModel thisMapKeyType =
                        getTypeDefinition().getInlineMapDef().getKeyType();
                TypeDefinitionModel thisMapValueType =
                        getTypeDefinition().getInlineMapDef().getValueType();

                if ((thisMapKeyType == null || thisMapKeyType.isNull())
                        && (thisMapValueType == null || thisMapValueType.isNull())) {
                    return asMap();
                }

                TypeDefinitionModel otherMapKeyType =
                        otherType.getInlineMapDef().getKeyType();
                TypeDefinitionModel otherMapValueType =
                        otherType.getInlineMapDef().getValueType();

                if (Objects.equals(thisMapKeyType, otherMapKeyType)
                        && Objects.equals(thisMapValueType, otherMapValueType)) {
                    return asMap();
                }
                break;
            case DEFINEDTYPE_NOT_SET:
            default:
        }

        throw new LHVarSubError(
                null,
                "Coercing from " + getTypeDefinition().getDefinedTypeCase() + "to " + otherType + " not supported.");
    }

    public VariableValueModel asStruct() throws LHVarSubError {
        if (getTypeDefinition().getDefinedTypeCase() == DefinedTypeCase.STRUCT_DEF_ID
                || getTypeDefinition().getDefinedTypeCase() == DefinedTypeCase.INLINE_STRUCT_DEF) {
            return new VariableValueModel(struct);
        } else {
            throw new LHVarSubError(null, "Cant convert " + this.getTypeDefinition() + " to STRUCT");
        }
    }

    public VariableValueModel asInt() throws LHVarSubError {
        if (getTypeDefinition().getPrimitiveType() == VariableType.INT) {
            return new VariableValueModel(intVal);
        }
        if (getTypeDefinition().getPrimitiveType() == VariableType.DOUBLE) {
            if (doubleVal == null) {
                throw new IllegalStateException("DOUBLE value is null");
            }
            return new VariableValueModel(doubleVal.longValue());
        }
        if (getTypeDefinition().getPrimitiveType() == VariableType.STR) {
            if (strVal == null) {
                throw new LHVarSubError(null, "Cannot convert null string to INT");
            }
            try {
                return new VariableValueModel(Long.valueOf(strVal));
            } catch (NumberFormatException exn) {
                throw new LHVarSubError(exn, "Couldn't convert STR '" + strVal + "' to INT");
            }
        }
        if (getTypeDefinition().getPrimitiveType() == VariableType.TIMESTAMP) {
            // Returns milliseconds since epoch.
            return new VariableValueModel(utcTimestampVal.getSeconds() * 1_000L);
        }
        throw new LHVarSubError(null, "Cant convert " + getTypeDefinition() + " to INT");
    }

    public int asInt32Exact() throws LHVarSubError {
        Long value = asInt().intVal;
        if (value == null) {
            throw new LHVarSubError(null, "Cannot convert null to int");
        }
        try {
            return Math.toIntExact(value);
        } catch (ArithmeticException ex) {
            throw new LHVarSubError(ex, "Integer out of range: " + value);
        }
    }

    public VariableValueModel asDouble() throws LHVarSubError {
        if (getTypeDefinition().getPrimitiveType() == VariableType.INT) {
            return new VariableValueModel(Double.valueOf(intVal));
        }
        if (getTypeDefinition().getPrimitiveType() == VariableType.DOUBLE) {
            return new VariableValueModel(doubleVal);
        }
        if (getTypeDefinition().getPrimitiveType() == VariableType.STR) {
            if (strVal == null) {
                throw new LHVarSubError(null, "Cannot convert null string to DOUBLE");
            }
            try {
                return new VariableValueModel(Double.parseDouble(strVal));
            } catch (Exception exn) {
                throw new LHVarSubError(exn, "Couldn't convert STR '" + strVal + "' to DOUBLE");
            }
        }
        throw new LHVarSubError(null, "Cant convert " + getTypeDefinition() + " to DOUBLE");
    }

    public VariableValueModel asWfRunId() throws LHVarSubError {
        if (getTypeDefinition().getPrimitiveType() == VariableType.WF_RUN_ID) {
            return new VariableValueModel(wfRunId);
        }
        if (getTypeDefinition().getPrimitiveType() == VariableType.DOUBLE) {
            return new VariableValueModel(new WfRunIdModel(String.valueOf(doubleVal)));
        }
        if (getTypeDefinition().getPrimitiveType() == VariableType.INT) {
            return new VariableValueModel(new WfRunIdModel(String.valueOf(intVal)));
        }
        if (getTypeDefinition().getPrimitiveType() == VariableType.STR) {
            return new VariableValueModel((WfRunIdModel) WfRunIdModel.fromString(strVal, WfRunIdModel.class));
        }
        throw new LHVarSubError(null, "Cant convert " + getTypeDefinition() + " to WF_RUN_ID");
    }

    public VariableValueModel asArray() throws LHVarSubError {
        if (getTypeDefinition().getDefinedTypeCase() == DefinedTypeCase.INLINE_ARRAY_DEF) {
            return new VariableValueModel(array);
        } else {
            throw new LHVarSubError(null, "Cant convert " + this.getTypeDefinition() + " to INLINE_ARRAY");
        }
    }

    public VariableValueModel asMap() throws LHVarSubError {
        if (getTypeDefinition().getDefinedTypeCase() == DefinedTypeCase.INLINE_MAP_DEF) {
            return new VariableValueModel(map);
        } else {
            throw new LHVarSubError(null, "Cant convert " + this.getTypeDefinition() + " to INLINE_MAP");
        }
    }

    public VariableValueModel asBool() throws LHVarSubError {
        if (getTypeDefinition().getPrimitiveType() == VariableType.BOOL) {
            return getCopy();
        }
        if (getTypeDefinition().getPrimitiveType() == VariableType.STR) {
            if (strVal == null) {
                throw new LHVarSubError(null, "Cannot convert null string to BOOL");
            }
            String lowerStr = strVal.toLowerCase().trim();
            if ("true".equals(lowerStr)) {
                return new VariableValueModel(true);
            }
            if ("false".equals(lowerStr)) {
                return new VariableValueModel(false);
            }
            throw new LHVarSubError(null, "Cannot parse '" + strVal + "' as BOOL (use 'true'/'false')");
        }
        throw new LHVarSubError(null, "Cannot convert " + getTypeDefinition() + " to BOOL");
    }

    public VariableValueModel asStr() throws LHVarSubError {
        if (valueType == ValueCase.VALUE_NOT_SET) return new VariableValueModel();

        return new VariableValueModel(getVal().toString());
    }

    public VariableValueModel asArr() throws LHVarSubError {
        if (getTypeDefinition().getPrimitiveType() != VariableType.JSON_ARR) {
            throw new LHVarSubError(null, "Converting to JSON_ARR not supported.");
        }
        return getCopy();
    }

    public VariableValueModel asObj() throws LHVarSubError {
        if (getTypeDefinition().getPrimitiveType() != VariableType.JSON_OBJ) {
            throw new LHVarSubError(null, "Converting to JSON_OBJ not supported.");
        }
        return getCopy();
    }

    public VariableValueModel asBytes() throws LHVarSubError {
        byte[] b;
        if (getTypeDefinition().getPrimitiveType() == VariableType.BYTES) {
            b = bytesVal;
        } else {
            b = LHUtil.objToBytes(getVal());
        }
        return new VariableValueModel(b);
    }

    public VariableValueModel asTimestamp() throws LHVarSubError {
        if (getTypeDefinition().getPrimitiveType() == VariableType.TIMESTAMP) {
            return new VariableValueModel(utcTimestampVal);
        }
        throw new LHVarSubError(null, "Converting to TIMESTAMP not supported");
    }

    public VariableValueModel() {
        valueType = ValueCase.VALUE_NOT_SET;
    }

    public VariableValueModel(long val) {
        intVal = val;
        valueType = ValueCase.INT;
    }

    public VariableValueModel(double val) {
        doubleVal = val;
        valueType = ValueCase.DOUBLE;
    }

    public VariableValueModel(String val) {
        strVal = val;
        valueType = ValueCase.STR;
    }

    public VariableValueModel(byte[] bytes) {
        bytesVal = bytes;
        valueType = ValueCase.BYTES;
    }

    public VariableValueModel(List<Object> val) {
        jsonArrVal = val;
        valueType = ValueCase.JSON_ARR;
    }

    public VariableValueModel(Map<String, Object> val) {
        jsonObjVal = val;
        valueType = ValueCase.JSON_OBJ;
    }

    public VariableValueModel(Timestamp val) {
        utcTimestampVal = val;
        valueType = ValueCase.UTC_TIMESTAMP;
    }

    public VariableValueModel(boolean val) {
        valueType = ValueCase.BOOL;
        boolVal = val;
    }

    public VariableValueModel(WfRunIdModel wfRunId) {
        valueType = ValueCase.WF_RUN_ID;
        this.wfRunId = wfRunId;
    }

    public VariableValueModel(StructModel struct) {
        valueType = ValueCase.STRUCT;
        this.struct = struct;
    }

    public VariableValueModel(ArrayModel array) {
        valueType = ValueCase.ARRAY;
        this.array = new ArrayModel(array);
    }

    public VariableValueModel(MapModel map) {
        valueType = ValueCase.MAP;
        this.map = new MapModel(map);
    }

    /*
     * Returns a pair of String, String that can be used to find the Variable via
     * a Tag Search. If not supported, returns null.
     */
    public Pair<String, String> getValueTagPair() {
        // EMPLOYEE_TODO: provide a way in the WfSpec to distinguish between hot
        // variables and non-hot variables.
        // Non-hot variables should have special index entries which are partitioned
        // according to the tags; hot variables should be of type LOCAL_COUNTED or
        // LOCAL_UNCOUNTED.

        Pair<String, String> valuePair = null;
        switch (valueType) {
            case INT:
                valuePair = Pair.of("intVal", LHUtil.toLhDbFormat(intVal));
                break;
            case DOUBLE:
                valuePair = Pair.of("doubleVal", LHUtil.toLhDbFormat(doubleVal));
                break;
            case STR:
                // EMPLOYEE_TODO: probably want to hash the values here.
                valuePair = Pair.of("strVal", strVal);
                break;
            case BOOL:
                valuePair = Pair.of("boolVal", String.valueOf(boolVal));
                break;
            case JSON_OBJ:
                valuePair = Pair.of("jsonObj", String.valueOf(jsonObjVal.toString()));
                break;
            case UTC_TIMESTAMP:
                valuePair = Pair.of("utcTimestamp", LHUtil.toLhDbFormat(utcTimestampVal));
                break;
            case BYTES:
            case JSON_ARR:
            case WF_RUN_ID:
            case STRUCT:
            case ARRAY:
            case MAP:
            case ENUM:
            case VALUE_NOT_SET:
                valuePair = null;
        }
        return valuePair;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }

        if (!(other instanceof VariableValueModel)) {
            return false;
        }

        VariableValueModel o = (VariableValueModel) other;
        return this.toProto().build().equals(o.toProto().build());
    }

    @Override
    public int hashCode() {
        return this.toProto().build().hashCode();
    }
}
