package io.littlehorse.common.model.getable.global.wfspec.variable;

import com.google.protobuf.Message;
import io.grpc.Status;
import io.littlehorse.common.LHSerializable;
import io.littlehorse.common.exceptions.LHApiException;
import io.littlehorse.common.exceptions.LHVarSubError;
import io.littlehorse.common.exceptions.validation.InvalidEdgeException;
import io.littlehorse.common.exceptions.validation.InvalidExpressionException;
import io.littlehorse.common.model.getable.core.variable.VariableValueModel;
import io.littlehorse.common.model.getable.core.wfrun.ThreadRunModel;
import io.littlehorse.common.model.getable.global.wfspec.ReturnTypeModel;
import io.littlehorse.common.model.getable.global.wfspec.TypeDefinitionModel;
import io.littlehorse.common.model.getable.global.wfspec.WfSpecModel;
import io.littlehorse.common.model.getable.global.wfspec.node.NodeModel;
import io.littlehorse.common.model.getable.global.wfspec.thread.ThreadSpecModel;
import io.littlehorse.common.model.getable.global.wfspec.variable.expression.ExpressionModel;
import io.littlehorse.common.util.TypeCastingUtils;
import io.littlehorse.sdk.common.proto.LHPath.Selector;
import io.littlehorse.sdk.common.proto.TaskNode.TaskToExecuteCase;
import io.littlehorse.sdk.common.proto.VariableAssignment;
import io.littlehorse.sdk.common.proto.VariableAssignment.PathCase;
import io.littlehorse.sdk.common.proto.VariableAssignment.SourceCase;
import io.littlehorse.sdk.common.proto.VariableType;
import io.littlehorse.server.streams.storeinternals.ReadOnlyMetadataManager;
import io.littlehorse.server.streams.topology.core.ExecutionContext;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Data
@EqualsAndHashCode(callSuper = false)
public class VariableAssignmentModel extends LHSerializable<VariableAssignment> {

    private PathCase pathCase;
    private String jsonPath;
    private LHPathModel lhPath;

    private SourceCase rhsSourceType;
    private String variableName;
    private VariableValueModel rhsLiteralValue;
    private FormatStringModel formatString;
    private NodeOutputReferenceModel nodeOutputReference;
    private ExpressionModel expression;
    private StructBuilderModel structBuilder;
    private SizeOfModel sizeOf;
    private MapBuilderModel mapBuilder;
    private TypeDefinitionModel targetType;

    public Class<VariableAssignment> getProtoBaseClass() {
        return VariableAssignment.class;
    }

    @Override
    public void initFrom(Message proto, ExecutionContext context) {
        VariableAssignment p = (VariableAssignment) proto;
        if (p.hasTargetType()) targetType = TypeDefinitionModel.fromProto(p.getTargetType(), context);

        pathCase = p.getPathCase();

        switch (pathCase) {
            case JSON_PATH:
                jsonPath = p.getJsonPath();
                break;
            case LH_PATH:
                lhPath = LHPathModel.fromProto(p.getLhPath(), context);
                break;
            case PATH_NOT_SET:
        }

        rhsSourceType = p.getSourceCase();
        switch (rhsSourceType) {
            case VARIABLE_NAME:
                variableName = p.getVariableName();
                break;
            case LITERAL_VALUE:
                rhsLiteralValue = VariableValueModel.fromProto(p.getLiteralValue(), context);
                break;
            case FORMAT_STRING:
                formatString = LHSerializable.fromProto(p.getFormatString(), FormatStringModel.class, context);
                break;
            case NODE_OUTPUT:
                nodeOutputReference =
                        LHSerializable.fromProto(p.getNodeOutput(), NodeOutputReferenceModel.class, context);
                break;
            case EXPRESSION:
                expression = LHSerializable.fromProto(p.getExpression(), ExpressionModel.class, context);
                break;
            case STRUCT_BUILDER:
                structBuilder = StructBuilderModel.fromProto(p.getStructBuilder(), context);
                break;
            case SIZE_OF:
                sizeOf = LHSerializable.fromProto(p.getSizeOf(), SizeOfModel.class, context);
                break;
            case MAP_BUILDER:
                mapBuilder = MapBuilderModel.fromProto(p.getMapBuilder(), context);
                break;
            case SOURCE_NOT_SET:
                // nothing to do;
        }
    }

    public VariableAssignment.Builder toProto() {
        VariableAssignment.Builder out = VariableAssignment.newBuilder();

        if (targetType != null) out.setTargetType(targetType.toProto());

        switch (pathCase) {
            case JSON_PATH:
                out.setJsonPath(jsonPath);
                break;
            case LH_PATH:
                out.setLhPath(lhPath.toProto());
                break;
            case PATH_NOT_SET:
        }

        switch (rhsSourceType) {
            case VARIABLE_NAME:
                out.setVariableName(variableName);
                break;
            case LITERAL_VALUE:
                out.setLiteralValue(rhsLiteralValue.toProto());
                break;
            case FORMAT_STRING:
                out.setFormatString(formatString.toProto());
                break;
            case NODE_OUTPUT:
                out.setNodeOutput(nodeOutputReference.toProto());
                break;
            case EXPRESSION:
                out.setExpression(expression.toProto());
                break;
            case STRUCT_BUILDER:
                out.setStructBuilder(structBuilder.toProto());
                break;
            case SIZE_OF:
                out.setSizeOf(sizeOf.toProto());
                break;
            case MAP_BUILDER:
                out.setMapBuilder(mapBuilder.toProto());
                break;
            case SOURCE_NOT_SET:
                // not possible.
        }

        return out;
    }

    public static VariableAssignmentModel fromProto(VariableAssignment proto, ExecutionContext context) {
        VariableAssignmentModel out = new VariableAssignmentModel();
        out.initFrom(proto, context);
        return out;
    }

    public Set<String> getRequiredWfRunVarNames() {
        Set<String> out = new HashSet<>();
        if (rhsSourceType == SourceCase.VARIABLE_NAME) {
            out.add(variableName);
        }
        if (rhsSourceType == SourceCase.FORMAT_STRING) {
            out.addAll(formatString.getFormat().getRequiredWfRunVarNames());
            for (VariableAssignmentModel arg : formatString.getArgs()) {
                out.addAll(arg.getRequiredWfRunVarNames());
            }
        } else if (rhsSourceType == SourceCase.STRUCT_BUILDER) {
            out.addAll(structBuilder.getRequiredWfRunVarNames());
        } else if (rhsSourceType == SourceCase.MAP_BUILDER) {
            out.addAll(mapBuilder.getRequiredWfRunVarNames());
        }
        if (lhPath != null) {
            for (VariableAssignmentModel dynamicAssignment : lhPath.getDynamicAssignments()) {
                out.addAll(dynamicAssignment.getRequiredWfRunVarNames());
            }
        }
        return out;
    }

    public Set<String> getRequiredNodeNames() {
        Set<String> out = new HashSet<>();
        if (rhsSourceType == SourceCase.NODE_OUTPUT) {
            out.add(nodeOutputReference.getNodeName());
        } else if (rhsSourceType == SourceCase.FORMAT_STRING) {
            out.addAll(formatString.getFormat().getRequiredNodeNames());
            for (VariableAssignmentModel arg : formatString.getArgs()) {
                out.addAll(arg.getRequiredNodeNames());
            }
        } else if (rhsSourceType == SourceCase.EXPRESSION) {
            out.addAll(expression.getLhs().getRequiredNodeNames());
            out.addAll(expression.getRhs().getRequiredNodeNames());
        } else if (rhsSourceType == SourceCase.STRUCT_BUILDER) {
            out.addAll(structBuilder.getRequiredNodeNames());
        }
        if (rhsSourceType == SourceCase.SIZE_OF) {
            out.addAll(sizeOf.getOperand().getRequiredNodeNames());
        }
        if (rhsSourceType == SourceCase.MAP_BUILDER) {
            out.addAll(mapBuilder.getRequiredNodeNames());
        }
        if (lhPath != null) {
            for (VariableAssignmentModel dynamicAssignment : lhPath.getDynamicAssignments()) {
                out.addAll(dynamicAssignment.getRequiredNodeNames());
            }
        }
        return out;
    }

    public Optional<TypeDefinitionModel> resolveType(
            ReadOnlyMetadataManager manager, WfSpecModel wfSpec, String threadSpecName)
            throws InvalidExpressionException {
        if (targetType != null) {
            return Optional.of(targetType);
        }
        return getSourceType(manager, wfSpec, threadSpecName);
    }

    public boolean canBeType(TypeDefinitionModel type, ThreadSpecModel tspec) {
        // Eww, gross...I really wish I designed strong typing into the system from day 1.
        if (jsonPath != null) return true;

        TypeDefinitionModel baseType = null;

        switch (rhsSourceType) {
            case VARIABLE_NAME:
                VariableDefModel varDef = tspec.getVarDef(variableName).getVarDef();

                // This will need to be refactored once we introduce Structs and StructDefs.
                baseType = varDef.getTypeDef();
                break;
            case LITERAL_VALUE:
                baseType = rhsLiteralValue.getTypeDefinition();
                break;
            case FORMAT_STRING:
                baseType = new TypeDefinitionModel(VariableType.STR);
                break;
            case NODE_OUTPUT:
            case EXPRESSION:
                // TODO (#1124): look at the node to determine if the output of the node
                // can be a given type.
                return true;
            case STRUCT_BUILDER:
                baseType = structBuilder.getTypeDefinition();
                break;
            case SIZE_OF:
                baseType = new TypeDefinitionModel(VariableType.INT);
                break;
            case MAP_BUILDER:
                if (mapBuilder.getMapType() != null) {
                    baseType = new TypeDefinitionModel(mapBuilder.getMapType());
                } else {
                    // The concrete type of an unstamped MapBuilder can't be resolved here without a
                    // metadata manager. Untyped/unresolvable map builders are rejected by
                    // MapBuilderModel.validate() during WfSpec registration, so this is a safe fallback.
                    return true;
                }
                break;
            case SOURCE_NOT_SET:
                // Poorly behaved clients (i.e. someone building a WfSpec by hand) could pass in
                // protobuf that does not set the source type. Instead of throwing an IllegalStateException
                // we should throw an error that will get propagated back to the client.
                //
                // The problem with this is that in this scope we lack context about which node has the
                // invalid VariableAssignment, so the client may have trouble determining the source. Still
                // it is better to return INVALID_ARGUMENT than INTERNAL.
                throw new LHApiException(Status.INVALID_ARGUMENT, "VariableAssignment passed with missing source");
        }

        return TypeCastingUtils.canBeType(baseType, type);
    }

    /**
     * Resolves the value of this VariableAssignment and applies casting if specified.
     * This method should be called during workflow execution to get the final typed value.
     *
     * @param sourceValue The resolved value before casting
     * @return The value after applying any specified casting
     * @throws LHVarSubError if casting fails
     */
    public VariableValueModel applyCast(VariableValueModel sourceValue) throws LHVarSubError {
        if (targetType == null) {
            return sourceValue;
        }

        try {
            return targetType.applyCast(sourceValue);
        } catch (IllegalArgumentException e) {
            throw new LHVarSubError(e, "Failed to cast value to " + targetType + ": " + e.getMessage());
        }
    }

    /**
     * Gets the source type of this VariableAssignment
     * This method resolves the actual type of the source value before any casting is applied.
     *
     * @param manager The metadata manager for resolving types
     * @param wfSpec The workflow specification
     * @param threadSpecName The thread specification name
     * @return The source type before any casting, or empty if it cannot be determined
     */
    public Optional<TypeDefinitionModel> getSourceType(
            ReadOnlyMetadataManager manager, WfSpecModel wfSpec, String threadSpecName)
            throws InvalidExpressionException {
        if (jsonPath != null) {
            // There is no way to know what this `VariableAssignment` resolves to if there is a jsonpath in use,
            // which is why I wish we could kill JSON_OBJ with fire. Unfortunately, people use it...
            return Optional.empty();
        }

        TypeDefinitionModel typeDef = null;

        switch (rhsSourceType) {
            case VARIABLE_NAME:
                typeDef = wfSpec.fetchThreadSpec(threadSpecName)
                        .getVarDef(variableName)
                        .getVarDef()
                        .getTypeDef();
                break;
            case LITERAL_VALUE:
                typeDef = rhsLiteralValue.getTypeDefinition();
                break;
            case FORMAT_STRING:
                typeDef = new TypeDefinitionModel(VariableType.STR);
                break;
            case NODE_OUTPUT:
                // TODO: handle here if nodeOutputType is a STRUCT and we access a field on it.
                NodeModel node = wfSpec.fetchThreadSpec(threadSpecName).getNode(nodeOutputReference.getNodeName());
                if (node == null) {
                    throw new InvalidExpressionException("Node " + nodeOutputReference.getNodeName()
                            + " not present in threadspec " + threadSpecName);
                }
                Optional<ReturnTypeModel> returnTypeOption = node.getOutputType(manager);
                if (returnTypeOption.isPresent()
                        && returnTypeOption.get().getOutputType().isPresent()) {
                    typeDef = returnTypeOption.get().getOutputType().get();
                }
                break;
            case EXPRESSION:
                // can be a given type.
                Optional<TypeDefinitionModel> expressionTypeDef =
                        expression.resolveTypeDefinition(manager, wfSpec, threadSpecName);
                if (expressionTypeDef.isPresent()) {
                    typeDef = expressionTypeDef.get();
                }
                break;
            case STRUCT_BUILDER:
                typeDef = structBuilder.getTypeDefinition();
                break;
            case SIZE_OF:
                Optional<TypeDefinitionModel> sizeOperandType =
                        sizeOf.getOperand().getSourceType(manager, wfSpec, threadSpecName);

                if (sizeOperandType.isPresent() && !isValidSizeOfOperand(sizeOperandType.get())) {
                    throw new InvalidExpressionException("size() only supports STR, ARRAY or JSON_ARR operands");
                }

                typeDef = new TypeDefinitionModel(VariableType.INT);
                break;
            case MAP_BUILDER:
                typeDef = mapBuilder
                        .resolveTypeDefinition(manager, wfSpec, threadSpecName)
                        .orElse(null);
                break;
            case SOURCE_NOT_SET:
                // Poorly behaved clients (i.e. someone building a WfSpec by hand) could pass in
                // protobuf that does not set the source type. Instead of throwing an IllegalStateException
                // we should throw an error that will get propagated back to the client.
                //
                // The problem with this is that in this scope we lack context about which node has the
                // invalid VariableAssignment, so the client may have trouble determining the source. Still
                // it is better to return INVALID_ARGUMENT than INTERNAL.
                throw new InvalidExpressionException("VariableAssignment passed with missing source");
        }

        if (lhPath != null) {
            lhPath.validateDynamicSelectors(typeDef, manager, wfSpec.fetchThreadSpec(threadSpecName));
            return typeDef.getNestedType(lhPath, manager);
        }

        return Optional.ofNullable(typeDef);
    }

    public boolean readsMaskedValue(ReadOnlyMetadataManager manager, WfSpecModel wfSpec, String threadSpecName)
            throws InvalidExpressionException {
        for (VariableAssignmentModel child : getChildAssignments()) {
            if (child.readsMaskedValue(manager, wfSpec, threadSpecName)) return true;
        }

        Optional<TypeDefinitionModel> type = sourceWithoutPath().getSourceType(manager, wfSpec, threadSpecName);
        if (type.isEmpty()) return false;
        if (type.get().isMasked()) return true;
        if (rhsSourceType == SourceCase.LITERAL_VALUE && rhsLiteralValue.containsMaskedFields()) return true;
        if (lhPath == null) return type.get().containsMaskedType(manager);

        for (Selector selector : lhPath.getPath()) {
            type = type.get().getNestedType(new LHPathModel(List.of(selector)), manager);
            if (type.isEmpty()) return false;
            if (type.get().isMasked()) return true;
        }
        return type.get().containsMaskedType(manager);
    }

    public void validateFormPlaceholderPaths(WfSpecModel wfSpec, String threadSpecName)
            throws InvalidExpressionException {
        if (rhsSourceType == SourceCase.NODE_OUTPUT && (lhPath != null || jsonPath != null)) {
            NodeModel sourceNode = wfSpec.fetchThreadSpec(threadSpecName).getNode(nodeOutputReference.getNodeName());
            if (sourceNode == null) {
                throw new InvalidExpressionException(
                        "Node " + nodeOutputReference.getNodeName() + " not present in threadspec " + threadSpecName);
            }
            if (sourceNode.getTaskNode() != null
                    && sourceNode.getTaskNode().getTaskToExecuteType() == TaskToExecuteCase.DYNAMIC_TASK) {
                throw new InvalidExpressionException(
                        "Form placeholders cannot access fields or paths on dynamic task output "
                                + nodeOutputReference.getNodeName() + "; pass the whole output instead");
            }
        }
        for (VariableAssignmentModel child : getChildAssignments()) {
            child.validateFormPlaceholderPaths(wfSpec, threadSpecName);
        }
    }

    private List<VariableAssignmentModel> getChildAssignments() {
        List<VariableAssignmentModel> children = new ArrayList<>();
        switch (rhsSourceType) {
            case FORMAT_STRING:
                children.add(formatString.getFormat());
                children.addAll(formatString.getArgs());
                break;
            case EXPRESSION:
                children.add(expression.getLhs());
                children.add(expression.getRhs());
                break;
            case SIZE_OF:
                children.add(sizeOf.getOperand());
                break;
            case STRUCT_BUILDER:
                children.addAll(structBuilder.getValue().getSimpleValues());
                break;
            case MAP_BUILDER:
                for (MapBuilderModel.MapBuilderEntryModel entry : mapBuilder.getEntries()) {
                    children.add(entry.getKey());
                    children.add(entry.getValue());
                }
                break;
            default:
        }
        if (lhPath != null) children.addAll(lhPath.getDynamicAssignments());

        return children;
    }

    private VariableAssignmentModel sourceWithoutPath() {
        if (lhPath == null && jsonPath == null) return this;
        VariableAssignmentModel source = new VariableAssignmentModel();
        source.pathCase = PathCase.PATH_NOT_SET;
        source.rhsSourceType = rhsSourceType;
        source.variableName = variableName;
        source.rhsLiteralValue = rhsLiteralValue;
        source.formatString = formatString;
        source.nodeOutputReference = nodeOutputReference;
        source.expression = expression;
        source.structBuilder = structBuilder;
        source.sizeOf = sizeOf;
        source.mapBuilder = mapBuilder;
        return source;
    }

    public boolean canBeType(VariableType type, ThreadSpecModel tspec) {
        return canBeType(new TypeDefinitionModel(type), tspec);
    }

    public void validate(NodeModel source, ReadOnlyMetadataManager manager, ThreadSpecModel threadSpec)
            throws InvalidEdgeException, InvalidExpressionException {
        if (expression != null) {
            expression.validate(source, manager, threadSpec);
        } else if (structBuilder != null) {
            structBuilder.validate(source, manager, threadSpec);
        } else if (mapBuilder != null) {
            mapBuilder.validate(source, manager, threadSpec);
        } else {
            Optional<TypeDefinitionModel> sourceType = getSourceType(manager, threadSpec.wfSpec, threadSpec.getName());
            if (sourceType.isEmpty()
                    || !sourceType.get().isCompatibleWith(new TypeDefinitionModel(VariableType.BOOL))) {
                throw new InvalidExpressionException(source.getName() + " Does not resolve to a BOOL value");
            }
        }
    }

    public boolean isSatisfied(ThreadRunModel threadRun) throws LHVarSubError {
        if (expression != null) {
            return expression.isSatisfied(threadRun);
        } else {
            return threadRun.assignVariable(this).getBoolVal();
        }
    }

    public Collection<String> getRequiredVariableNames() {
        final Set<String> out = new HashSet<>();
        if (expression != null) {
            out.addAll(expression.getLhs().getRequiredVariableNames());
            out.addAll(expression.getRhs().getRequiredVariableNames());
        } else if (rhsSourceType == SourceCase.VARIABLE_NAME) {
            out.add(variableName);
        } else if (rhsSourceType == SourceCase.SIZE_OF) {
            out.addAll(sizeOf.getOperand().getRequiredVariableNames());
        } else if (structBuilder != null) {
            out.addAll(structBuilder.getRequiredVariableNames());
        } else if (mapBuilder != null) {
            out.addAll(mapBuilder.getRequiredVariableNames());
        }
        if (lhPath != null) {
            for (VariableAssignmentModel dynamicAssignment : lhPath.getDynamicAssignments()) {
                out.addAll(dynamicAssignment.getRequiredVariableNames());
            }
        }
        return out;
    }

    private boolean isValidSizeOfOperand(TypeDefinitionModel operandType) {
        switch (operandType.getDefinedTypeCase()) {
            case INLINE_ARRAY_DEF:
                return true;
            case PRIMITIVE_TYPE:
                if (operandType.getPrimitiveType() == VariableType.JSON_ARR
                        || operandType.getPrimitiveType() == VariableType.STR) {
                    return true;
                }
                break;
            case INLINE_MAP_DEF:
            case STRUCT_DEF_ID:
            case DEFINEDTYPE_NOT_SET:
            default:
                break;
        }
        return false;
    }
}
