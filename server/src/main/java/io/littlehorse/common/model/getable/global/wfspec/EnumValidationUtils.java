package io.littlehorse.common.model.getable.global.wfspec;

import io.littlehorse.common.exceptions.validation.TypeValidationException;
import io.littlehorse.common.model.getable.core.variable.VariableValueModel;
import io.littlehorse.common.model.getable.global.wfspec.variable.VariableAssignmentModel;
import io.littlehorse.sdk.common.proto.Comparator;
import io.littlehorse.sdk.common.proto.TypeDefinition;
import io.littlehorse.sdk.common.proto.VariableAssignment;
import io.littlehorse.server.streams.storeinternals.ReadOnlyMetadataManager;
import java.util.Optional;

/**
 * Validates and resolves Enum literals during workflow specification validation.
 */
public class EnumValidationUtils {

    public record ComparisonOperandTypes(TypeDefinitionModel lhsType, TypeDefinitionModel rhsType) {}

    /** Resolves Enum literal backing values and operand types using the other operand's declared type. */
    public static ComparisonOperandTypes validateEnumComparisonOperands(
            VariableAssignmentModel lhs,
            TypeDefinitionModel lhsType,
            Comparator comparator,
            VariableAssignmentModel rhs,
            TypeDefinitionModel rhsType,
            ReadOnlyMetadataManager metadataManager)
            throws TypeValidationException {
        if (comparator == Comparator.IN || comparator == Comparator.NOT_IN) {
            if (rhsType.getDefinedTypeCase() == TypeDefinition.DefinedTypeCase.INLINE_ARRAY_DEF) {
                lhsType = validateAndResolveEnumLiteral(
                                rhsType.getInlineArrayDef().getArrayType(), lhs, metadataManager)
                        .orElse(lhsType);
            }
        } else {
            rhsType =
                    validateAndResolveEnumLiteral(lhsType, rhs, metadataManager).orElse(rhsType);
            lhsType =
                    validateAndResolveEnumLiteral(rhsType, lhs, metadataManager).orElse(lhsType);
        }
        if (isUndeclaredEnumType(lhsType) || isUndeclaredEnumType(rhsType)) {
            throw new TypeValidationException("Cannot compare Enum literals without a declared Enum type definition.");
        }
        return new ComparisonOperandTypes(lhsType, rhsType);
    }

    /** Validates and resolves an Enum literal against a declared InlineEnumDef. */
    public static Optional<TypeDefinitionModel> validateAndResolveEnumLiteral(
            TypeDefinitionModel expectedType,
            VariableAssignmentModel assignment,
            ReadOnlyMetadataManager metadataManager)
            throws TypeValidationException {
        if (!hasDeclaredEnumType(expectedType) || !isPlainLiteral(assignment)) {
            return Optional.empty();
        }
        VariableValueModel literal = assignment.getRhsLiteralValue();
        if (literal == null || literal.isNull()) {
            return Optional.empty();
        }
        IngressTypeUtils.applyExpectedTypeAndValidate(Optional.of(expectedType), literal, metadataManager);
        return Optional.of(expectedType);
    }

    private static boolean isPlainLiteral(VariableAssignmentModel assignment) {
        return assignment != null
                && assignment.getRhsSourceType() == VariableAssignment.SourceCase.LITERAL_VALUE
                && assignment.getTargetType() == null
                && assignment.getPathCase() == VariableAssignment.PathCase.PATH_NOT_SET;
    }

    private static boolean hasDeclaredEnumType(TypeDefinitionModel type) {
        return type != null
                && type.getDefinedTypeCase() == TypeDefinition.DefinedTypeCase.INLINE_ENUM_DEF
                && type.getInlineEnumDef() != null
                && !type.getInlineEnumDef().getMembers().isEmpty();
    }

    private static boolean isUndeclaredEnumType(TypeDefinitionModel type) {
        return type != null
                && type.getDefinedTypeCase() == TypeDefinition.DefinedTypeCase.INLINE_ENUM_DEF
                && !hasDeclaredEnumType(type);
    }
}
