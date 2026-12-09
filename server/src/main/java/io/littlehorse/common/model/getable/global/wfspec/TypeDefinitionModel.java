package io.littlehorse.common.model.getable.global.wfspec;

import com.google.protobuf.Message;
import io.littlehorse.common.LHSerializable;
import io.littlehorse.common.exceptions.UnknownStructDefException;
import io.littlehorse.common.exceptions.validation.InvalidExpressionException;
import io.littlehorse.common.exceptions.validation.TypeValidationException;
import io.littlehorse.common.model.getable.core.variable.MapModel;
import io.littlehorse.common.model.getable.core.variable.VariableValueModel;
import io.littlehorse.common.model.getable.global.structdef.InlineArrayDefModel;
import io.littlehorse.common.model.getable.global.structdef.InlineEnumDefModel;
import io.littlehorse.common.model.getable.global.structdef.InlineMapDefModel;
import io.littlehorse.common.model.getable.global.structdef.InlineStructDefModel;
import io.littlehorse.common.model.getable.global.structdef.StructDefModel;
import io.littlehorse.common.model.getable.global.structdef.StructDefValidationException;
import io.littlehorse.common.model.getable.global.structdef.StructFieldDefModel;
import io.littlehorse.common.model.getable.global.structdef.StructValidationException;
import io.littlehorse.common.model.getable.global.wfspec.variable.LHPathModel;
import io.littlehorse.common.model.getable.global.wfspec.variable.expression.ArrayReturnTypeStrategy;
import io.littlehorse.common.model.getable.global.wfspec.variable.expression.BoolReturnTypeStrategy;
import io.littlehorse.common.model.getable.global.wfspec.variable.expression.BytesReturnTypeStrategy;
import io.littlehorse.common.model.getable.global.wfspec.variable.expression.DoubleReturnTypeStrategy;
import io.littlehorse.common.model.getable.global.wfspec.variable.expression.EnumReturnTypeStrategy;
import io.littlehorse.common.model.getable.global.wfspec.variable.expression.IntReturnTypeStrategy;
import io.littlehorse.common.model.getable.global.wfspec.variable.expression.JsonArrReturnTypeStrategy;
import io.littlehorse.common.model.getable.global.wfspec.variable.expression.JsonObjReturnTypeStrategy;
import io.littlehorse.common.model.getable.global.wfspec.variable.expression.LHTypeStrategy;
import io.littlehorse.common.model.getable.global.wfspec.variable.expression.MapReturnTypeStrategy;
import io.littlehorse.common.model.getable.global.wfspec.variable.expression.NullReturnTypeStrategy;
import io.littlehorse.common.model.getable.global.wfspec.variable.expression.StrReturnTypeStrategy;
import io.littlehorse.common.model.getable.global.wfspec.variable.expression.StructReturnTypeStrategy;
import io.littlehorse.common.model.getable.global.wfspec.variable.expression.TimestampReturnTypeStrategy;
import io.littlehorse.common.model.getable.global.wfspec.variable.expression.WfRunIdReturnTypeStrategy;
import io.littlehorse.common.model.getable.objectId.StructDefIdModel;
import io.littlehorse.common.util.LHUtil.LHComparisonRule;
import io.littlehorse.common.util.TypeCastingUtils;
import io.littlehorse.sdk.common.proto.LHPath.Selector;
import io.littlehorse.sdk.common.proto.TypeDefinition;
import io.littlehorse.sdk.common.proto.TypeDefinition.DefinedTypeCase;
import io.littlehorse.sdk.common.proto.VariableMutationType;
import io.littlehorse.sdk.common.proto.VariableType;
import io.littlehorse.sdk.common.proto.VariableValue.ValueCase;
import io.littlehorse.server.streams.storeinternals.ReadOnlyMetadataManager;
import io.littlehorse.server.streams.topology.core.ExecutionContext;
import io.littlehorse.server.streams.topology.core.WfService;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lombok.EqualsAndHashCode;
import lombok.Getter;

@Getter
@EqualsAndHashCode(callSuper = false)
public class TypeDefinitionModel extends LHSerializable<TypeDefinition> {

    private boolean masked;

    private DefinedTypeCase definedTypeCase;

    private VariableType primitiveType;
    private StructDefIdModel structDefId;
    private InlineArrayDefModel inlineArrayDef;
    private InlineMapDefModel inlineMapDef;
    private InlineStructDefModel inlineStructDef;
    private InlineEnumDefModel inlineEnumDef;

    public TypeDefinitionModel() {
        this.definedTypeCase = DefinedTypeCase.DEFINEDTYPE_NOT_SET;
    }

    public TypeDefinitionModel(StructDefIdModel structDefId) {
        this.definedTypeCase = DefinedTypeCase.STRUCT_DEF_ID;
        this.structDefId = Objects.requireNonNull(structDefId);
        this.masked = false;
    }

    public TypeDefinitionModel(StructDefIdModel structDefId, boolean masked) {
        this.definedTypeCase = DefinedTypeCase.STRUCT_DEF_ID;
        this.structDefId = Objects.requireNonNull(structDefId);
        this.masked = masked;
    }

    public TypeDefinitionModel(VariableType primitiveType) {
        this.definedTypeCase = DefinedTypeCase.PRIMITIVE_TYPE;
        this.primitiveType = Objects.requireNonNull(primitiveType);
        this.masked = false;
    }

    public TypeDefinitionModel(VariableType type, boolean masked) {
        this.definedTypeCase = DefinedTypeCase.PRIMITIVE_TYPE;
        this.primitiveType = Objects.requireNonNull(type);
        this.masked = masked;
    }

    public TypeDefinitionModel(InlineArrayDefModel inlineArrayDef) {
        this.definedTypeCase = DefinedTypeCase.INLINE_ARRAY_DEF;
        this.inlineArrayDef = Objects.requireNonNull(inlineArrayDef);
        this.masked = false;
    }

    public TypeDefinitionModel(InlineMapDefModel inlineMapDef) {
        this.definedTypeCase = DefinedTypeCase.INLINE_MAP_DEF;
        this.inlineMapDef = Objects.requireNonNull(inlineMapDef);
        this.masked = false;
    }

    public TypeDefinitionModel(InlineStructDefModel inlineStructDef) {
        this.definedTypeCase = DefinedTypeCase.INLINE_STRUCT_DEF;
        this.inlineStructDef = Objects.requireNonNull(inlineStructDef);
        this.masked = false;
    }

    public TypeDefinitionModel(InlineEnumDefModel inlineEnumDef) {
        this.definedTypeCase = DefinedTypeCase.INLINE_ENUM_DEF;
        this.inlineEnumDef = Objects.requireNonNull(inlineEnumDef);
        this.masked = false;
    }

    public TypeDefinitionModel(TypeDefinitionModel other) {
        if (other == null) {
            this.definedTypeCase = DefinedTypeCase.DEFINEDTYPE_NOT_SET;
            return;
        }
        this.masked = other.masked;
        this.definedTypeCase = other.definedTypeCase;

        switch (other.definedTypeCase) {
            case INLINE_ENUM_DEF:
                this.inlineEnumDef = new InlineEnumDefModel(other.inlineEnumDef);
                break;
            case PRIMITIVE_TYPE:
                this.primitiveType = other.primitiveType;
                break;
            case STRUCT_DEF_ID:
                this.structDefId = other.structDefId == null
                        ? null
                        : new StructDefIdModel(other.structDefId.getName(), other.structDefId.getVersion());
                break;
            case INLINE_ARRAY_DEF:
                this.inlineArrayDef =
                        other.inlineArrayDef == null ? null : new InlineArrayDefModel(other.inlineArrayDef);
                break;
            case INLINE_MAP_DEF:
                this.inlineMapDef = other.inlineMapDef == null ? null : new InlineMapDefModel(other.inlineMapDef);
                break;
            case INLINE_STRUCT_DEF:
                this.inlineStructDef =
                        other.inlineStructDef == null ? null : new InlineStructDefModel(other.inlineStructDef);
                break;
            case DEFINEDTYPE_NOT_SET:
            default:
                this.definedTypeCase = DefinedTypeCase.DEFINEDTYPE_NOT_SET;
                break;
        }
    }

    @Override
    public Class<TypeDefinition> getProtoBaseClass() {
        return TypeDefinition.class;
    }

    @Override
    public TypeDefinition.Builder toProto() {
        TypeDefinition.Builder out = TypeDefinition.newBuilder().setMasked(masked);

        switch (definedTypeCase) {
            case INLINE_ENUM_DEF:
                out.setInlineEnumDef(inlineEnumDef.toProto());
                break;
            case PRIMITIVE_TYPE:
                out.setPrimitiveType(primitiveType);
                break;
            case STRUCT_DEF_ID:
                out.setStructDefId(structDefId.toProto());
                break;
            case INLINE_ARRAY_DEF:
                out.setInlineArrayDef(inlineArrayDef.toProto());
                break;
            case INLINE_MAP_DEF:
                out.setInlineMapDef(inlineMapDef.toProto());
                break;
            case INLINE_STRUCT_DEF:
                out.setInlineStructDef(inlineStructDef.toProto());
                break;
            case DEFINEDTYPE_NOT_SET:
            default:
                break;
        }

        return out;
    }

    @Override
    public void initFrom(Message proto, ExecutionContext ctx) {
        TypeDefinition p = (TypeDefinition) proto;
        this.masked = p.getMasked();

        this.definedTypeCase = p.getDefinedTypeCase();

        switch (definedTypeCase) {
            case INLINE_ENUM_DEF:
                this.inlineEnumDef = LHSerializable.fromProto(p.getInlineEnumDef(), InlineEnumDefModel.class, ctx);
                break;
            case PRIMITIVE_TYPE:
                this.primitiveType = p.getPrimitiveType();
                break;
            case STRUCT_DEF_ID:
                this.structDefId = StructDefIdModel.fromProto(p.getStructDefId(), ctx);
                break;
            case INLINE_ARRAY_DEF:
                this.inlineArrayDef = InlineArrayDefModel.fromProto(p.getInlineArrayDef(), ctx);
                break;
            case INLINE_MAP_DEF:
                this.inlineMapDef = InlineMapDefModel.fromProto(p.getInlineMapDef(), ctx);
                break;
            case INLINE_STRUCT_DEF:
                this.inlineStructDef = InlineStructDefModel.fromProto(p.getInlineStructDef(), ctx);
                break;
            case DEFINEDTYPE_NOT_SET:
            default:
                this.definedTypeCase = DefinedTypeCase.PRIMITIVE_TYPE;
                this.primitiveType = VariableType.JSON_OBJ;
                break;
        }
    }

    public boolean isNull() {
        return this.definedTypeCase == DefinedTypeCase.DEFINEDTYPE_NOT_SET;
    }

    public Optional<TypeDefinitionModel> resolveTypeAfterMutationWith(
            VariableMutationType operation, TypeDefinitionModel rhs, ReadOnlyMetadataManager manager)
            throws InvalidExpressionException {
        return getTypeStrategy().resolveOperation(manager, operation, rhs.getTypeStrategy());
    }

    public List<LHComparisonRule> getComparisonRules() {
        switch (this.definedTypeCase) {
            case PRIMITIVE_TYPE:
                switch (primitiveType) {
                    case INT:
                    case DOUBLE:
                    case STR:
                    case BOOL:
                    case TIMESTAMP:
                        return List.of(LHComparisonRule.IDENTITY, LHComparisonRule.MAGNITUDE);
                    case WF_RUN_ID:
                    case BYTES:
                        return List.of(LHComparisonRule.IDENTITY);
                    case JSON_ARR:
                    case JSON_OBJ:
                        return List.of(LHComparisonRule.IDENTITY, LHComparisonRule.INCLUDES);
                    case UNRECOGNIZED:
                }
                break;
            case INLINE_ENUM_DEF:
                return List.of(LHComparisonRule.IDENTITY, LHComparisonRule.MAGNITUDE);
            case STRUCT_DEF_ID:
            case INLINE_MAP_DEF:
            case INLINE_STRUCT_DEF:
                return List.of(LHComparisonRule.IDENTITY);
            case INLINE_ARRAY_DEF:
                return List.of(LHComparisonRule.IDENTITY, LHComparisonRule.INCLUDES);
            case DEFINEDTYPE_NOT_SET:
                return List.of(LHComparisonRule.IDENTITY, LHComparisonRule.INCLUDES, LHComparisonRule.MAGNITUDE);
            default:
        }
        return List.of();
    }

    public LHTypeStrategy getTypeStrategy() {
        if (this.isNull()) {
            return new NullReturnTypeStrategy();
        }

        switch (this.definedTypeCase) {
            case PRIMITIVE_TYPE:
                switch (primitiveType) {
                    case INT:
                        return new IntReturnTypeStrategy();
                    case DOUBLE:
                        return new DoubleReturnTypeStrategy();
                    case STR:
                        return new StrReturnTypeStrategy();
                    case BOOL:
                        return new BoolReturnTypeStrategy();
                    case WF_RUN_ID:
                        return new WfRunIdReturnTypeStrategy();
                    case BYTES:
                        return new BytesReturnTypeStrategy();
                    case JSON_ARR:
                        return new JsonArrReturnTypeStrategy();
                    case JSON_OBJ:
                        return new JsonObjReturnTypeStrategy();
                    case TIMESTAMP:
                        return new TimestampReturnTypeStrategy();
                    case UNRECOGNIZED:
                }
                break;
            case STRUCT_DEF_ID:
                return new StructReturnTypeStrategy(this.structDefId);
            case INLINE_ENUM_DEF:
                return new EnumReturnTypeStrategy(this.inlineEnumDef);
            case INLINE_ARRAY_DEF:
                return new ArrayReturnTypeStrategy(this.inlineArrayDef);
            case INLINE_MAP_DEF:
                return new MapReturnTypeStrategy(this.inlineMapDef);
            case INLINE_STRUCT_DEF:
                return new StructReturnTypeStrategy(this.inlineStructDef);
            default:
        }
        throw new IllegalStateException();
    }

    /**
     * Being primitive means that a variable can be used as a leaf in a json tree, and that its value
     * can be serialized to a string easily.
     */
    public boolean isPrimitive() {
        if (this.primitiveType == null) return false;

        // TODO: Extend this when adding Struct and StructDef.
        switch (primitiveType) {
            case INT:
            case BOOL:
            case DOUBLE:
            case WF_RUN_ID:
            case TIMESTAMP:
            case STR:
                return true;
            case JSON_OBJ:
            case JSON_ARR:
            case BYTES:
            case UNRECOGNIZED:
        }
        return false;
    }

    /**
     * If this TypeDefinition references a StructDef, validates that the StructDef exists.
     * @param metadataManager the metadata manager to look up the StructDef.
     * @throws UnknownStructDefException if the referenced StructDef does not exist.
     */
    private void validateStructDefReferencesAndPinVersions(ReadOnlyMetadataManager metadataManager)
            throws UnknownStructDefException {
        if (definedTypeCase == DefinedTypeCase.STRUCT_DEF_ID) {
            WfService wfService = new WfService(metadataManager);

            Integer version = structDefId.getVersion() == -1 ? null : structDefId.getVersion();

            StructDefModel resolved = wfService.getStructDef(structDefId.getName(), version);
            if (resolved == null) {
                throw new UnknownStructDefException(structDefId.getName(), version);
            }

            // Overwrite the version to the concrete latest version.
            structDefId.setVersion(resolved.getObjectId().getVersion());
            return;
        } else if (definedTypeCase == DefinedTypeCase.INLINE_ARRAY_DEF) {
            if (inlineArrayDef != null && inlineArrayDef.getArrayType() != null) {
                inlineArrayDef.getArrayType().validateStructDefReferencesAndPinVersions(metadataManager);
            }
            return;
        } else if (definedTypeCase == DefinedTypeCase.INLINE_MAP_DEF) {
            if (inlineMapDef != null) {
                if (inlineMapDef.getKeyType() != null) {
                    inlineMapDef.getKeyType().validateStructDefReferencesAndPinVersions(metadataManager);
                }
                if (inlineMapDef.getValueType() != null) {
                    inlineMapDef.getValueType().validateStructDefReferencesAndPinVersions(metadataManager);
                }
            }
            return;
        } else if (definedTypeCase == DefinedTypeCase.INLINE_STRUCT_DEF) {
            if (inlineStructDef != null) {
                for (StructFieldDefModel fieldDef : inlineStructDef.getFields().values()) {
                    if (fieldDef.getFieldType() != null) {
                        fieldDef.getFieldType().validateStructDefReferencesAndPinVersions(metadataManager);
                    }
                }
            }
            return;
        } else {
            return;
        }
    }

    /** Validates this type and recursively validates any embedded type definitions. */
    public void validateAndPin(ReadOnlyMetadataManager metadataManager) throws StructDefValidationException {
        try {
            validateStructDefReferencesAndPinVersions(metadataManager);
            validateMapKeyTypes();
        } catch (UnknownStructDefException | IllegalArgumentException e) {
            throw new StructDefValidationException(e, e.getMessage());
        }

        switch (definedTypeCase) {
            case INLINE_ARRAY_DEF:
                if (inlineArrayDef != null && inlineArrayDef.getArrayType() != null) {
                    inlineArrayDef.getArrayType().validateEmbeddedStructDefinitions(metadataManager);
                }
                break;
            case INLINE_MAP_DEF:
                if (inlineMapDef != null) {
                    if (inlineMapDef.getKeyType() != null) {
                        inlineMapDef.getKeyType().validateEmbeddedStructDefinitions(metadataManager);
                    }
                    if (inlineMapDef.getValueType() != null) {
                        inlineMapDef.getValueType().validateEmbeddedStructDefinitions(metadataManager);
                    }
                }
                break;
            case INLINE_ENUM_DEF:
                inlineEnumDef.validate();
                break;
            case INLINE_STRUCT_DEF:
                inlineStructDef.validate(metadataManager);
                break;
            default:
                break;
        }
    }

    private void validateEmbeddedStructDefinitions(ReadOnlyMetadataManager metadataManager)
            throws StructDefValidationException {
        switch (definedTypeCase) {
            case INLINE_ARRAY_DEF:
                if (inlineArrayDef != null && inlineArrayDef.getArrayType() != null) {
                    inlineArrayDef.getArrayType().validateEmbeddedStructDefinitions(metadataManager);
                }
                break;
            case INLINE_MAP_DEF:
                if (inlineMapDef != null) {
                    if (inlineMapDef.getKeyType() != null) {
                        inlineMapDef.getKeyType().validateEmbeddedStructDefinitions(metadataManager);
                    }
                    if (inlineMapDef.getValueType() != null) {
                        inlineMapDef.getValueType().validateEmbeddedStructDefinitions(metadataManager);
                    }
                }
                break;
            case INLINE_ENUM_DEF:
                inlineEnumDef.validate();
                break;
            case INLINE_STRUCT_DEF:
                inlineStructDef.validate(metadataManager);
                break;
            default:
                break;
        }
    }

    /**
     * Validates that any InlineMapDef in this TypeDefinition is fully typed: its key type must be a
     * concrete primitive VariableType (INT, STR, BOOL, DOUBLE, TIMESTAMP, WF_RUN_ID) and its value
     * type must be concrete. Native Maps are a first-class LittleHorse type and may never carry
     * JSON (JSON_OBJ / JSON_ARR) or wildcard/unset key or value types at any nesting depth.
     *
     * @throws IllegalArgumentException if a map key/value type is missing, wildcard, non-primitive
     *     (for keys), or JSON.
     */
    public void validateMapKeyTypes() {
        if (definedTypeCase == DefinedTypeCase.INLINE_MAP_DEF) {
            if (inlineMapDef == null) {
                throw new IllegalArgumentException("Native Map is missing its key/value type definition");
            }
            TypeDefinitionModel keyType = inlineMapDef.getKeyType();
            TypeDefinitionModel valueType = inlineMapDef.getValueType();

            if (keyType == null || keyType.isNull()) {
                throw new IllegalArgumentException("Native Map key type must be defined");
            }
            if (!keyType.isPrimitive()) {
                throw new IllegalArgumentException(
                        "Map key type must be a primitive VariableType, but got: " + keyType);
            }

            if (valueType == null || valueType.isNull()) {
                throw new IllegalArgumentException("Native Map value type must be defined");
            }
            if (valueType.isJson()) {
                throw new IllegalArgumentException(
                        "Native Maps cannot contain JSON values; JSON is not an LH native type. Got: " + valueType);
            }
            valueType.validateMapKeyTypes();
        } else if (definedTypeCase == DefinedTypeCase.INLINE_ARRAY_DEF && inlineArrayDef != null) {
            if (inlineArrayDef.getArrayType() != null) {
                inlineArrayDef.getArrayType().validateMapKeyTypes();
            }
        } else if (definedTypeCase == DefinedTypeCase.INLINE_STRUCT_DEF && inlineStructDef != null) {
            for (StructFieldDefModel fieldDef : inlineStructDef.getFields().values()) {
                if (fieldDef.getFieldType() != null) {
                    fieldDef.getFieldType().validateMapKeyTypes();
                }
            }
        }
    }

    public static TypeDefinitionModel fromProto(TypeDefinition proto, ExecutionContext context) {
        TypeDefinitionModel out = new TypeDefinitionModel();
        out.initFrom(proto, context);
        return out;
    }

    public boolean isJson() {
        if (definedTypeCase != DefinedTypeCase.PRIMITIVE_TYPE) return false;
        return primitiveType == VariableType.JSON_ARR || primitiveType == VariableType.JSON_OBJ;
    }

    public VariableType findForbiddenJsonPrimitiveForStructDef() {
        if (definedTypeCase == DefinedTypeCase.PRIMITIVE_TYPE) {
            if (primitiveType == VariableType.JSON_OBJ || primitiveType == VariableType.JSON_ARR) {
                return primitiveType;
            }
            return null;
        }

        if (definedTypeCase == DefinedTypeCase.INLINE_ARRAY_DEF
                && inlineArrayDef != null
                && inlineArrayDef.getArrayType() != null) {
            return inlineArrayDef.getArrayType().findForbiddenJsonPrimitiveForStructDef();
        }

        if (definedTypeCase == DefinedTypeCase.INLINE_MAP_DEF && inlineMapDef != null) {
            VariableType keyForbidden = inlineMapDef.getKeyType() != null
                    ? inlineMapDef.getKeyType().findForbiddenJsonPrimitiveForStructDef()
                    : null;
            if (keyForbidden != null) return keyForbidden;
            return inlineMapDef.getValueType() != null
                    ? inlineMapDef.getValueType().findForbiddenJsonPrimitiveForStructDef()
                    : null;
        }

        if (definedTypeCase == DefinedTypeCase.INLINE_STRUCT_DEF && inlineStructDef != null) {
            for (StructFieldDefModel fieldDef : inlineStructDef.getFields().values()) {
                if (fieldDef.getFieldType() != null) {
                    VariableType forbidden = fieldDef.getFieldType().findForbiddenJsonPrimitiveForStructDef();
                    if (forbidden != null) return forbidden;
                }
            }
        }

        return null;
    }

    /**
     * Gets the nested type in this TypeDefinition according to an LHPath
     * @param lhPath an LHPath to a nested type
     * @param metadataManager a metadata manager for fetching additional StructDefs
     * @return an Optional with you
     * @throws InvalidExpressionException
     */
    public Optional<TypeDefinitionModel> getNestedType(LHPathModel lhPath, ReadOnlyMetadataManager metadataManager)
            throws InvalidExpressionException {
        TypeDefinitionModel currentTypeDef = this;

        for (Selector selector : lhPath.getPath()) {
            switch (currentTypeDef.getDefinedTypeCase()) {
                case PRIMITIVE_TYPE:
                    switch (currentTypeDef.getPrimitiveType()) {
                        case JSON_ARR:
                        case JSON_OBJ:
                            return Optional.empty();
                        default:
                            throw new InvalidExpressionException(String.format(
                                    "Failed fetching LHPath to '%s' on Type '%s'",
                                    lhPath.toJsonPathStr(), currentTypeDef));
                    }
                case STRUCT_DEF_ID:
                    StructDefModel structDef =
                            new WfService(metadataManager).getStructDef(currentTypeDef.getStructDefId());

                    if (structDef == null) {
                        throw new InvalidExpressionException("StructDef not found: " + currentTypeDef);
                    }

                    Map<String, StructFieldDefModel> fieldDefs =
                            structDef.getStructDef().getFields();

                    if (!fieldDefs.containsKey(selector.getKey())) {
                        throw new InvalidExpressionException(String.format(
                                "could not find field '%s' on type %s", selector.getKey(), currentTypeDef));
                    }

                    currentTypeDef = fieldDefs.get(selector.getKey()).getFieldType();
                    break;
                case INLINE_ARRAY_DEF:
                    if (selector.getSelectorTypeCase() != Selector.SelectorTypeCase.INDEX
                            && selector.getSelectorTypeCase() != Selector.SelectorTypeCase.DYNAMIC) {
                        throw new InvalidExpressionException(String.format(
                                "Expected numeric index selector for Array type, got key selector '%s'",
                                selector.getKey()));
                    }
                    currentTypeDef = currentTypeDef.getInlineArrayDef().getArrayType();
                    break;
                case INLINE_MAP_DEF:
                    if (selector.getSelectorTypeCase() != Selector.SelectorTypeCase.KEY
                            && selector.getSelectorTypeCase() != Selector.SelectorTypeCase.INDEX
                            && selector.getSelectorTypeCase() != Selector.SelectorTypeCase.DYNAMIC) {
                        throw new InvalidExpressionException(
                                "Expected key selector for Map type, got an unset selector");
                    }
                    currentTypeDef = currentTypeDef.getInlineMapDef().getValueType();
                    break;
                case INLINE_STRUCT_DEF:
                    if (selector.getSelectorTypeCase() != Selector.SelectorTypeCase.KEY) {
                        throw new InvalidExpressionException("Expected key selector for inline Struct type");
                    }

                    StructFieldDefModel inlineFieldDef =
                            currentTypeDef.getInlineStructDef().getFields().get(selector.getKey());
                    if (inlineFieldDef == null) {
                        throw new InvalidExpressionException(String.format(
                                "could not find field '%s' on type %s", selector.getKey(), currentTypeDef));
                    }

                    currentTypeDef = inlineFieldDef.getFieldType();
                    break;
                case DEFINEDTYPE_NOT_SET:
                    break;
            }
        }

        return Optional.of(currentTypeDef);
    }

    /**
     * Validate that the given VariableValueModel is compatible with this type.
     * Throws a domain-level TypeValidationException on failure.
     */
    public void validateCompatibility(VariableValueModel value, ReadOnlyMetadataManager readOnlyMetadataManager)
            throws TypeValidationException {
        if (value.getValueType() == ValueCase.VALUE_NOT_SET) return;

        if (definedTypeCase == DefinedTypeCase.INLINE_ENUM_DEF) {
            if (value.getValueType() != ValueCase.ENUM
                    || !inlineEnumDef.contains(value.getEnumValue().getName())) {
                throw new TypeValidationException("Value is not a member of " + this);
            }
            Integer backingValue =
                    inlineEnumDef.backingValueOf(value.getEnumValue().getName());
            value.getEnumValue().setBackingValue(backingValue);
            return;
        }

        if (definedTypeCase == DefinedTypeCase.INLINE_STRUCT_DEF) {
            if (value.getValueType() != ValueCase.STRUCT) {
                throw new TypeValidationException(String.format(
                        "Value of type %s is not compatible with expected type %s", value.getTypeDefinition(), this));
            }

            try {
                value.getStruct().validateAgainstInlineStructDef(inlineStructDef, readOnlyMetadataManager);
            } catch (StructValidationException e) {
                throw new TypeValidationException(e, "Inline Struct validation failed: " + e.getMessage());
            }
            return;
        }

        if (definedTypeCase == DefinedTypeCase.INLINE_ARRAY_DEF && value.getValueType() != ValueCase.ARRAY) {
            throw new TypeValidationException(String.format(
                    "Value of type %s is not compatible with expected type %s", value.getTypeDefinition(), this));
        }
        if (definedTypeCase == DefinedTypeCase.INLINE_MAP_DEF && value.getValueType() != ValueCase.MAP) {
            throw new TypeValidationException(String.format(
                    "Value of type %s is not compatible with expected type %s", value.getTypeDefinition(), this));
        }

        TypeDefinitionModel other = value.getTypeDefinition();

        if (definedTypeCase != DefinedTypeCase.INLINE_ARRAY_DEF
                && definedTypeCase != DefinedTypeCase.INLINE_MAP_DEF
                && !isCompatibleWith(other)) {
            throw new TypeValidationException(
                    String.format("Value of type %s is not compatible with expected type %s", other, this));
        }

        switch (value.getValueType()) {
            case STRUCT:
                value.getStruct().validateAgainstStructDefId(this.getStructDefId(), readOnlyMetadataManager);
                break;
            case ARRAY:
                TypeDefinitionModel expectedElementType =
                        this.getInlineArrayDef().getArrayType();

                for (VariableValueModel item : value.getArray().getItems()) {
                    expectedElementType.validateCompatibility(item, readOnlyMetadataManager);
                }
                break;
            case MAP:
                TypeDefinitionModel expectedKeyType = this.getInlineMapDef().getKeyType();
                TypeDefinitionModel expectedValueType = this.getInlineMapDef().getValueType();

                for (MapModel.MapEntryModel entry : value.getMap().getEntries()) {
                    if (expectedKeyType != null && !expectedKeyType.isNull()) {
                        expectedKeyType.validateCompatibility(entry.getKey(), readOnlyMetadataManager);
                    }
                    if (expectedValueType != null && !expectedValueType.isNull()) {
                        expectedValueType.validateCompatibility(entry.getValue(), readOnlyMetadataManager);
                    }
                }
                break;
            case VALUE_NOT_SET:
                return;
            default:
        }
    }

    /**
     * Returns true if this type may replace {@code formerlyFrozen} as the declared type of a
     * frozen (PUBLIC_VAR / required entrypoint) variable across WfSpec revisions.
     *
     * <p>Unlike {@link #equals(Object)}, a StructDef-typed variable may advance to a newer
     * StructDef version, since StructDef versions evolve superset-compatibly. The fundamental
     * shape (primitive kind, struct name, array/map structure, masking) must stay identical.
     */
    public boolean isFrozenCompatibleWith(TypeDefinitionModel formerlyFrozen) {
        if (this.masked != formerlyFrozen.masked) {
            return false;
        }
        if (this.definedTypeCase != formerlyFrozen.definedTypeCase) {
            return false;
        }
        switch (this.definedTypeCase) {
            case PRIMITIVE_TYPE:
                return this.primitiveType == formerlyFrozen.primitiveType;
            case STRUCT_DEF_ID:
                // Same struct; allow moving forward to a newer (superset) StructDef version.
                return this.structDefId.getName().equals(formerlyFrozen.structDefId.getName())
                        && this.structDefId.getVersion() >= formerlyFrozen.structDefId.getVersion();
            case INLINE_ARRAY_DEF:
                return this.inlineArrayDef
                        .getArrayType()
                        .isFrozenCompatibleWith(
                                formerlyFrozen.getInlineArrayDef().getArrayType());
            case INLINE_MAP_DEF:
                return this.inlineMapDef
                                .getKeyType()
                                .isFrozenCompatibleWith(
                                        formerlyFrozen.getInlineMapDef().getKeyType())
                        && this.inlineMapDef
                                .getValueType()
                                .isFrozenCompatibleWith(
                                        formerlyFrozen.getInlineMapDef().getValueType());
            case INLINE_STRUCT_DEF:
                return this.inlineStructDef.equals(formerlyFrozen.inlineStructDef);
            case DEFINEDTYPE_NOT_SET:
            default:
                return this.equals(formerlyFrozen);
        }
    }

    /**
     * Returns true if this type can be assigned from the other type, without casting.
     */
    public boolean isCompatibleWith(TypeDefinitionModel other) {
        if (this.isNull() || other.isNull()) {
            return true;
        }

        if (this.getDefinedTypeCase() != other.getDefinedTypeCase()) {
            return false;
        }

        switch (this.getDefinedTypeCase()) {
            case PRIMITIVE_TYPE:
                return TypeCastingUtils.canBeType(other.getPrimitiveType(), this.getPrimitiveType());
            case STRUCT_DEF_ID:
                return this.getStructDefId()
                        .getName()
                        .equals(other.getStructDefId().getName());
            case INLINE_ARRAY_DEF:
                // If the other array's item type is undefined (reported for empty/native arrays),
                // treat it as a wildcard that is compatible with any array element type.
                if (other.getInlineArrayDef() == null
                        || other.getInlineArrayDef().getArrayType() == null
                        || other.getInlineArrayDef().getArrayType().isNull()) {
                    return true;
                }
                return this.getInlineArrayDef().equals(other.getInlineArrayDef());
            case INLINE_MAP_DEF:
                // If the other map's types are undefined (reported for empty/native maps),
                // treat it as a wildcard that is compatible with any map key/value types.
                if (other.getInlineMapDef() == null
                        || (other.getInlineMapDef().getKeyType() == null
                                && other.getInlineMapDef().getValueType() == null)
                        || ((other.getInlineMapDef().getKeyType() == null
                                        || other.getInlineMapDef().getKeyType().isNull())
                                && (other.getInlineMapDef().getValueType() == null
                                        || other.getInlineMapDef()
                                                .getValueType()
                                                .isNull()))) {
                    return true;
                }
                return this.getInlineMapDef().equals(other.getInlineMapDef());
            case INLINE_ENUM_DEF:
                return this.inlineEnumDef.equals(other.inlineEnumDef);
            case INLINE_STRUCT_DEF:
                return this.getInlineStructDef().equals(other.getInlineStructDef());
            case DEFINEDTYPE_NOT_SET:
            default:
                break;
        }

        return false;
    }

    @Override
    public String toString() {
        String result = "";

        switch (this.definedTypeCase) {
            case PRIMITIVE_TYPE:
                result = primitiveType.toString();
                break;
            case STRUCT_DEF_ID:
                result = String.format("Struct<%s,v%d>", structDefId.getName(), structDefId.getVersion());
                break;
            case INLINE_ENUM_DEF:
                result = "Enum" + inlineEnumDef.toProto().getMembersList();
                break;
            case INLINE_ARRAY_DEF:
                result = String.format("Array<%s>", inlineArrayDef.getArrayType());
                break;
            case INLINE_MAP_DEF:
                result = String.format("Map<%s, %s>", inlineMapDef.getKeyType(), inlineMapDef.getValueType());
                break;
            case INLINE_STRUCT_DEF:
                result = String.format(
                        "InlineStruct<%s>", inlineStructDef.getFields().keySet());
                break;
            case DEFINEDTYPE_NOT_SET:
            default:
                result = this.definedTypeCase.toString();
                break;
        }
        if (masked) result += " MASKED";
        return result;
    }

    /**
     * Performs casting of a VariableValueModel to this type.
     *
     * @param sourceValue The value to cast
     * @return A new VariableValueModel with the target type, or the original if no casting is needed
     * @throws IllegalArgumentException if casting is not supported for this type combination
     */
    public VariableValueModel applyCast(VariableValueModel sourceValue) {
        return TypeCastingUtils.applyCast(sourceValue, this.primitiveType);
    }
}
