package io.littlehorse.common.model.getable.global.wfspec;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.mock;

import io.littlehorse.common.LHSerializable;
import io.littlehorse.common.exceptions.LHVarSubError;
import io.littlehorse.common.exceptions.validation.InvalidEdgeException;
import io.littlehorse.common.exceptions.validation.InvalidMutationException;
import io.littlehorse.common.exceptions.validation.TypeValidationException;
import io.littlehorse.common.model.getable.core.variable.ArrayModel;
import io.littlehorse.common.model.getable.core.variable.EnumModel;
import io.littlehorse.common.model.getable.core.variable.VariableValueModel;
import io.littlehorse.common.model.getable.core.wfrun.VariableAssignerFunc;
import io.littlehorse.common.model.getable.global.structdef.EnumMemberDefModel;
import io.littlehorse.common.model.getable.global.structdef.InlineArrayDefModel;
import io.littlehorse.common.model.getable.global.structdef.InlineEnumDefModel;
import io.littlehorse.common.model.getable.global.wfspec.node.Comparer;
import io.littlehorse.common.model.getable.global.wfspec.node.LegacyEdgeConditionModel;
import io.littlehorse.common.model.getable.global.wfspec.node.NodeModel;
import io.littlehorse.common.model.getable.global.wfspec.thread.ThreadSpecModel;
import io.littlehorse.common.model.getable.global.wfspec.thread.ThreadVarDefModel;
import io.littlehorse.common.model.getable.global.wfspec.variable.VariableAssignmentModel;
import io.littlehorse.common.model.getable.global.wfspec.variable.VariableDefModel;
import io.littlehorse.common.model.getable.global.wfspec.variable.VariableMutationModel;
import io.littlehorse.common.model.getable.global.wfspec.variable.expression.ExpressionModel;
import io.littlehorse.sdk.common.proto.Comparator;
import io.littlehorse.sdk.common.proto.LegacyEdgeCondition;
import io.littlehorse.sdk.common.proto.VariableAssignment;
import io.littlehorse.sdk.common.proto.VariableMutation;
import io.littlehorse.sdk.common.proto.VariableMutationType;
import io.littlehorse.sdk.common.proto.VariableValue;
import io.littlehorse.sdk.common.proto.WfRunVariableAccessLevel;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class EnumComparisonTest {
    private static InlineEnumDefModel directionEnumType() {
        // Backing-value order deliberately differs from lexical and declaration order.
        EnumMemberDefModel north = new EnumMemberDefModel("NORTH", 20);
        EnumMemberDefModel east = new EnumMemberDefModel("EAST", 10);
        EnumMemberDefModel south = new EnumMemberDefModel("SOUTH", null);
        List<EnumMemberDefModel> members = List.of(north, east, south);
        return new InlineEnumDefModel(members);
    }

    private static InlineEnumDefModel otherDirectionEnumType() {
        EnumMemberDefModel north = new EnumMemberDefModel("NORTH", 5);
        EnumMemberDefModel east = new EnumMemberDefModel("EAST", 10);
        EnumMemberDefModel south = new EnumMemberDefModel("SOUTH", 11);
        List<EnumMemberDefModel> members = List.of(north, east, south);
        return new InlineEnumDefModel(members);
    }

    private static VariableValueModel buildEnumValue(String name) {
        EnumModel enumValue = new EnumModel(name, null);
        return new VariableValueModel(enumValue);
    }

    private static VariableAssignment buildEnumLiteralOperand(String name) {
        VariableValueModel value = buildEnumValue(name);
        VariableValue valueProto = value.toProto().build();
        return VariableAssignment.newBuilder().setLiteralValue(valueProto).build();
    }

    private static VariableAssignment buildEnumLiteralOperand(String name, int backingValue) {
        EnumModel enumValue = new EnumModel(name, backingValue);
        VariableValueModel value = new VariableValueModel(enumValue);
        VariableValue valueProto = value.toProto().build();
        return VariableAssignment.newBuilder().setLiteralValue(valueProto).build();
    }

    private static VariableAssignment buildVarOperand(String varName) {
        return VariableAssignment.newBuilder().setVariableName(varName).build();
    }

    private static ThreadVarDefModel buildThreadVarDef(String name, TypeDefinitionModel typeDef) {
        VariableDefModel varDef = new VariableDefModel();
        varDef.setName(name);
        varDef.setTypeDef(typeDef);

        ThreadVarDefModel threadVarDef = new ThreadVarDefModel();
        threadVarDef.setAccessLevel(WfRunVariableAccessLevel.PRIVATE_VAR);
        threadVarDef.setVarDef(varDef);
        return threadVarDef;
    }

    private static ThreadSpecModel directionThreadSpec() {
        InlineEnumDefModel directionEnum = directionEnumType();
        TypeDefinitionModel directionType = new TypeDefinitionModel(directionEnum);
        InlineEnumDefModel otherDirectionEnum = otherDirectionEnumType();
        TypeDefinitionModel otherDirectionType = new TypeDefinitionModel(otherDirectionEnum);
        InlineArrayDefModel directionArrayDef = new InlineArrayDefModel(directionType);
        TypeDefinitionModel directionArrayType = new TypeDefinitionModel(directionArrayDef);

        ThreadVarDefModel directionVar = buildThreadVarDef("direction", directionType);
        ThreadVarDefModel otherDirectionVar = buildThreadVarDef("otherDirection", otherDirectionType);
        ThreadVarDefModel directionsVar = buildThreadVarDef("directions", directionArrayType);

        ThreadSpecModel threadSpec = new ThreadSpecModel();
        threadSpec.setName("entrypoint");
        threadSpec.setVariableDefs(List.of(directionVar, otherDirectionVar, directionsVar));

        WfSpecModel wfSpec = new WfSpecModel();
        wfSpec.setThreadSpecs(Map.of("entrypoint", threadSpec));
        threadSpec.setWfSpec(wfSpec);
        return threadSpec;
    }

    private static VariableValueModel buildValidatedEnumArray(List<String> names, TypeDefinitionModel elementType)
            throws TypeValidationException {
        ArrayList<VariableValueModel> items = new ArrayList<>();
        for (String name : names) {
            items.add(buildEnumValue(name));
        }
        InlineArrayDefModel arrayDef = new InlineArrayDefModel(elementType);
        TypeDefinitionModel arrayType = new TypeDefinitionModel(arrayDef);
        Optional<TypeDefinitionModel> expectedType = Optional.of(arrayType);
        ArrayModel arrayModel = new ArrayModel(items, null);
        VariableValueModel arrayValue = new VariableValueModel(arrayModel);
        IngressTypeUtils.applyExpectedTypeAndValidate(expectedType, arrayValue, null);
        return arrayValue;
    }

    private static VariableAssignment buildValidatedEnumOperand(String name, TypeDefinitionModel type)
            throws TypeValidationException {
        VariableValueModel value = name.equals("NULL") ? new VariableValueModel() : buildEnumValue(name);
        Optional<TypeDefinitionModel> expectedType = Optional.of(type);
        IngressTypeUtils.applyExpectedTypeAndValidate(expectedType, value, null);
        VariableValue valueProto = value.toProto().build();
        return VariableAssignment.newBuilder().setLiteralValue(valueProto).build();
    }

    @Test
    void legacyConditionsCompareResolvedEnumMembers() throws Exception {
        ThreadSpecModel threadSpec = directionThreadSpec();
        NodeModel node = mock(NodeModel.class);
        VariableAssignment left = buildVarOperand("direction");
        VariableAssignment right = buildEnumLiteralOperand("NORTH");
        LegacyEdgeCondition conditionProto = LegacyEdgeCondition.newBuilder()
                .setLeft(left)
                .setRight(right)
                .setComparator(Comparator.LESS_THAN)
                .build();
        LegacyEdgeConditionModel condition = LegacyEdgeConditionModel.fromProto(conditionProto, null);
        condition.validate(node, null, threadSpec);

        LegacyEdgeCondition storedProto = condition.toProto().build();
        LegacyEdgeConditionModel stored = LegacyEdgeConditionModel.fromProto(storedProto, null);
        VariableValueModel rightValue = stored.right.getRhsLiteralValue();

        InlineEnumDefModel enumDef = directionEnumType();
        TypeDefinitionModel type = new TypeDefinitionModel(enumDef);
        Optional<TypeDefinitionModel> expectedType = Optional.of(type);
        VariableValueModel eastValue = buildEnumValue("EAST");
        IngressTypeUtils.applyExpectedTypeAndValidate(expectedType, eastValue, null);

        assertThat(rightValue.getEnumValue().getBackingValue()).isEqualTo(20);
        assertThat(Comparer.compare(eastValue, rightValue)).isNegative();
    }

    @Test
    void comparesPersistedValuesWithoutDeclaredType() throws Exception {
        InlineEnumDefModel enumDef = directionEnumType();
        TypeDefinitionModel type = new TypeDefinitionModel(enumDef);
        Optional<TypeDefinitionModel> expectedType = Optional.of(type);
        VariableValueModel east = buildEnumValue("EAST");
        VariableValueModel north = buildEnumValue("NORTH");
        IngressTypeUtils.applyExpectedTypeAndValidate(expectedType, east, null);
        IngressTypeUtils.applyExpectedTypeAndValidate(expectedType, north, null);

        VariableValueModel eastCopy = east.getCopy();
        VariableValueModel northCopy = north.getCopy();
        VariableValueModel anotherEastCopy = east.getCopy();
        assertThat(Comparer.compare(eastCopy, northCopy)).isNegative();
        assertThat(Comparer.compare(northCopy, eastCopy)).isPositive();
        assertThat(Comparer.compare(eastCopy, anotherEastCopy)).isZero();
    }

    @Test
    void rejectsComparingUnresolvedEnumMembers() {
        VariableValueModel north = buildEnumValue("NORTH");
        VariableValueModel east = buildEnumValue("EAST");
        assertThatThrownBy(() -> Comparer.compare(north, east)).isInstanceOf(LHVarSubError.class);
    }

    @ParameterizedTest
    @CsvSource({
        "EQUALS,EAST,EAST,true",
        "EQUALS,EAST,NORTH,false",
        "EQUALS,NORTH,EAST,false",
        "EQUALS,NULL,EAST,false",
        "EQUALS,EAST,NULL,false",
        "EQUALS,NULL,NULL,true",
        "NOT_EQUALS,EAST,EAST,false",
        "NOT_EQUALS,EAST,NORTH,true",
        "NOT_EQUALS,NORTH,EAST,true",
        "NOT_EQUALS,NULL,EAST,true",
        "NOT_EQUALS,EAST,NULL,true",
        "NOT_EQUALS,NULL,NULL,false",
        "LESS_THAN,EAST,NORTH,true",
        "LESS_THAN,NORTH,EAST,false",
        "LESS_THAN,EAST,EAST,false",
        "GREATER_THAN,NORTH,EAST,true",
        "GREATER_THAN,EAST,NORTH,false",
        "GREATER_THAN,EAST,EAST,false",
        "LESS_THAN_EQ,EAST,NORTH,true",
        "LESS_THAN_EQ,NORTH,EAST,false",
        "LESS_THAN_EQ,EAST,EAST,true",
        "GREATER_THAN_EQ,NORTH,EAST,true",
        "GREATER_THAN_EQ,EAST,NORTH,false",
        "GREATER_THAN_EQ,EAST,EAST,true",
        "LESS_THAN,EAST,SOUTH,true",
        "GREATER_THAN,SOUTH,EAST,true",
        "LESS_THAN,SOUTH,NORTH,true",
        "LESS_THAN,NORTH,SOUTH,false",
        "GREATER_THAN,NORTH,SOUTH,true",
        "GREATER_THAN,SOUTH,NORTH,false",
        "LESS_THAN_EQ,SOUTH,NORTH,true",
        "LESS_THAN_EQ,NORTH,SOUTH,false",
        "GREATER_THAN_EQ,NORTH,SOUTH,true",
        "GREATER_THAN_EQ,SOUTH,NORTH,false",
        "LESS_THAN,NULL,EAST,true",
        "GREATER_THAN,EAST,NULL,true",
        "LESS_THAN,NULL,NULL,false",
        "LESS_THAN_EQ,NULL,NULL,true",
        "GREATER_THAN_EQ,NULL,NULL,true"
    })
    void comparesBackingValues(Comparator comparator, String left, String right, boolean expected) throws Exception {
        InlineEnumDefModel enumDef = directionEnumType();
        TypeDefinitionModel type = new TypeDefinitionModel(enumDef);
        type.validateAndPin(null);
        VariableAssignment lhs = buildValidatedEnumOperand(left, type);
        VariableAssignment rhs = buildValidatedEnumOperand(right, type);
        VariableAssignment.Expression expressionProto = VariableAssignment.Expression.newBuilder()
                .setLhs(lhs)
                .setRhs(rhs)
                .setComparator(comparator)
                .build();
        ExpressionModel expression = LHSerializable.fromProto(expressionProto, ExpressionModel.class, null);

        // Verify comparisons use the ingress-resolved backing values preserved in protobuf.
        VariableAssignment.Expression storedProto = expression.toProto().build();
        ExpressionModel restored = LHSerializable.fromProto(storedProto, ExpressionModel.class, null);
        assertThat(restored.isSatisfied(VariableAssignmentModel::getRhsLiteralValue))
                .isEqualTo(expected);
    }

    @Test
    void expressionValidateHydratesRightAndLeftEnumLiteralsAndOverwritesForgedBackingValues() throws Exception {
        ThreadSpecModel threadSpec = directionThreadSpec();
        NodeModel node = mock(NodeModel.class);
        VariableAssignment directionVar = buildVarOperand("direction");
        VariableAssignment forgedSouth = buildEnumLiteralOperand("SOUTH", 999);

        VariableAssignment.Expression rightLiteralProto = VariableAssignment.Expression.newBuilder()
                .setLhs(directionVar)
                .setRhs(forgedSouth)
                .setComparator(Comparator.GREATER_THAN)
                .build();
        ExpressionModel rightLiteralExpr = LHSerializable.fromProto(rightLiteralProto, ExpressionModel.class, null);
        rightLiteralExpr.validate(node, null, threadSpec);

        assertThat(rightLiteralExpr.getRhs().getRhsLiteralValue().getEnumValue().getBackingValue())
                .isEqualTo(11);

        VariableAssignment forgedNorth = buildEnumLiteralOperand("NORTH", 0);
        VariableAssignment.Expression leftLiteralProto = VariableAssignment.Expression.newBuilder()
                .setLhs(forgedNorth)
                .setRhs(directionVar)
                .setComparator(Comparator.GREATER_THAN)
                .build();
        ExpressionModel leftLiteralExpr = LHSerializable.fromProto(leftLiteralProto, ExpressionModel.class, null);
        leftLiteralExpr.validate(node, null, threadSpec);

        assertThat(leftLiteralExpr.getLhs().getRhsLiteralValue().getEnumValue().getBackingValue())
                .isEqualTo(20);
    }

    @ParameterizedTest
    @CsvSource({"IN,SOUTH,999,11,true", "IN,NORTH,0,20,false", "NOT_IN,EAST,999,10,false", "NOT_IN,NORTH,0,20,true"})
    void expressionValidateSupportsInAndNotInAgainstEnumArrays(
            Comparator comparator, String member, int suppliedBackingValue, int expectedBackingValue, boolean expected)
            throws Exception {
        ThreadSpecModel threadSpec = directionThreadSpec();
        NodeModel node = mock(NodeModel.class);
        VariableAssignment directionsVar = buildVarOperand("directions");
        InlineEnumDefModel directionEnum = directionEnumType();
        TypeDefinitionModel directionType = new TypeDefinitionModel(directionEnum);
        VariableValueModel directionsArray = buildValidatedEnumArray(List.of("EAST", "SOUTH"), directionType);
        VariableAssignerFunc variableResolver =
                assn -> assn.getRhsSourceType() == VariableAssignment.SourceCase.VARIABLE_NAME
                        ? directionsArray
                        : assn.getRhsLiteralValue();

        VariableAssignment literalOperand = buildEnumLiteralOperand(member, suppliedBackingValue);
        VariableAssignment.Expression exprProto = VariableAssignment.Expression.newBuilder()
                .setLhs(literalOperand)
                .setRhs(directionsVar)
                .setComparator(comparator)
                .build();
        ExpressionModel expression = LHSerializable.fromProto(exprProto, ExpressionModel.class, null);
        expression.validate(node, null, threadSpec);

        assertThat(expression.getLhs().getRhsLiteralValue().getEnumValue().getBackingValue())
                .isEqualTo(expectedBackingValue);
        assertThat(expression.isSatisfied(variableResolver)).isEqualTo(expected);
    }

    @Test
    void expressionValidateRejectsUnknownEnumMemberInArrayMembership() {
        ThreadSpecModel threadSpec = directionThreadSpec();
        NodeModel node = mock(NodeModel.class);
        VariableAssignment directionsVar = buildVarOperand("directions");
        VariableAssignment unknownLiteral = buildEnumLiteralOperand("UNKNOWN");

        VariableAssignment.Expression badInProto = VariableAssignment.Expression.newBuilder()
                .setLhs(unknownLiteral)
                .setRhs(directionsVar)
                .setComparator(Comparator.IN)
                .build();
        ExpressionModel badInExpr = LHSerializable.fromProto(badInProto, ExpressionModel.class, null);
        assertThatThrownBy(() -> badInExpr.validate(node, null, threadSpec)).isInstanceOf(InvalidEdgeException.class);
    }

    @Test
    void expressionValidateRejectsUnknownMembersAndIncompatibleEnumDefinitions() {
        ThreadSpecModel threadSpec = directionThreadSpec();
        NodeModel node = mock(NodeModel.class);
        VariableAssignment directionVar = buildVarOperand("direction");
        VariableAssignment otherDirectionVar = buildVarOperand("otherDirection");
        VariableAssignment unknownLiteral = buildEnumLiteralOperand("UNKNOWN");

        VariableAssignment.Expression unknownRhsProto = VariableAssignment.Expression.newBuilder()
                .setLhs(directionVar)
                .setRhs(unknownLiteral)
                .setComparator(Comparator.EQUALS)
                .build();
        ExpressionModel unknownRhsExpr = LHSerializable.fromProto(unknownRhsProto, ExpressionModel.class, null);
        assertThatThrownBy(() -> unknownRhsExpr.validate(node, null, threadSpec))
                .isInstanceOf(InvalidEdgeException.class);

        VariableAssignment.Expression unknownLhsProto = VariableAssignment.Expression.newBuilder()
                .setLhs(unknownLiteral)
                .setRhs(directionVar)
                .setComparator(Comparator.EQUALS)
                .build();
        ExpressionModel unknownLhsExpr = LHSerializable.fromProto(unknownLhsProto, ExpressionModel.class, null);
        assertThatThrownBy(() -> unknownLhsExpr.validate(node, null, threadSpec))
                .isInstanceOf(InvalidEdgeException.class);

        VariableAssignment.Expression incompatibleProto = VariableAssignment.Expression.newBuilder()
                .setLhs(directionVar)
                .setRhs(otherDirectionVar)
                .setComparator(Comparator.LESS_THAN)
                .build();
        ExpressionModel incompatibleExpr = LHSerializable.fromProto(incompatibleProto, ExpressionModel.class, null);
        assertThatThrownBy(() -> incompatibleExpr.validate(node, null, threadSpec))
                .isInstanceOf(InvalidEdgeException.class);
    }

    @Test
    void legacyConditionValidateHydratesRightAndLeftEnumLiteralsAndOverwritesForgedBackingValues() throws Exception {
        ThreadSpecModel threadSpec = directionThreadSpec();
        NodeModel node = mock(NodeModel.class);
        VariableAssignment directionVar = buildVarOperand("direction");

        VariableAssignment forgedEast = buildEnumLiteralOperand("EAST", 999);
        LegacyEdgeCondition rightProto = LegacyEdgeCondition.newBuilder()
                .setLeft(directionVar)
                .setRight(forgedEast)
                .setComparator(Comparator.GREATER_THAN)
                .build();
        LegacyEdgeConditionModel rightCondition = LegacyEdgeConditionModel.fromProto(rightProto, null);
        rightCondition.validate(node, null, threadSpec);
        assertThat(rightCondition.right.getRhsLiteralValue().getEnumValue().getBackingValue())
                .isEqualTo(10);

        VariableAssignment forgedNorth = buildEnumLiteralOperand("NORTH", 0);
        LegacyEdgeCondition leftProto = LegacyEdgeCondition.newBuilder()
                .setLeft(forgedNorth)
                .setRight(directionVar)
                .setComparator(Comparator.GREATER_THAN)
                .build();
        LegacyEdgeConditionModel leftCondition = LegacyEdgeConditionModel.fromProto(leftProto, null);
        leftCondition.validate(node, null, threadSpec);
        assertThat(leftCondition.left.getRhsLiteralValue().getEnumValue().getBackingValue())
                .isEqualTo(20);
    }

    @Test
    void legacyConditionValidateSupportsInAndNotInAgainstEnumArrays() throws Exception {
        ThreadSpecModel threadSpec = directionThreadSpec();
        NodeModel node = mock(NodeModel.class);
        VariableAssignment directionsVar = buildVarOperand("directions");

        VariableAssignment literalSouth = buildEnumLiteralOperand("SOUTH");
        LegacyEdgeCondition inProto = LegacyEdgeCondition.newBuilder()
                .setLeft(literalSouth)
                .setRight(directionsVar)
                .setComparator(Comparator.IN)
                .build();
        LegacyEdgeConditionModel inCondition = LegacyEdgeConditionModel.fromProto(inProto, null);
        inCondition.validate(node, null, threadSpec);
        assertThat(inCondition.left.getRhsLiteralValue().getEnumValue().getBackingValue())
                .isEqualTo(11);

        VariableAssignment literalEast = buildEnumLiteralOperand("EAST");
        LegacyEdgeCondition notInProto = LegacyEdgeCondition.newBuilder()
                .setLeft(literalEast)
                .setRight(directionsVar)
                .setComparator(Comparator.NOT_IN)
                .build();
        LegacyEdgeConditionModel notInCondition = LegacyEdgeConditionModel.fromProto(notInProto, null);
        notInCondition.validate(node, null, threadSpec);
        assertThat(notInCondition.left.getRhsLiteralValue().getEnumValue().getBackingValue())
                .isEqualTo(10);
    }

    @Test
    void legacyConditionValidateRejectsUnknownMembersAndIncompatibleEnumDefinitions() {
        ThreadSpecModel threadSpec = directionThreadSpec();
        NodeModel node = mock(NodeModel.class);
        VariableAssignment directionVar = buildVarOperand("direction");
        VariableAssignment otherDirectionVar = buildVarOperand("otherDirection");
        VariableAssignment unknownLiteral = buildEnumLiteralOperand("UNKNOWN");

        LegacyEdgeCondition unknownProto = LegacyEdgeCondition.newBuilder()
                .setLeft(directionVar)
                .setRight(unknownLiteral)
                .setComparator(Comparator.EQUALS)
                .build();
        LegacyEdgeConditionModel unknownCondition = LegacyEdgeConditionModel.fromProto(unknownProto, null);
        assertThatThrownBy(() -> unknownCondition.validate(node, null, threadSpec))
                .isInstanceOf(InvalidEdgeException.class);

        LegacyEdgeCondition incompatibleProto = LegacyEdgeCondition.newBuilder()
                .setLeft(directionVar)
                .setRight(otherDirectionVar)
                .setComparator(Comparator.EQUALS)
                .build();
        LegacyEdgeConditionModel incompatibleCondition = LegacyEdgeConditionModel.fromProto(incompatibleProto, null);
        assertThatThrownBy(() -> incompatibleCondition.validate(node, null, threadSpec))
                .isInstanceOf(InvalidEdgeException.class);
    }

    @Test
    void mutationValidateHydratesEnumLiteralAndRejectsInvalidValues() throws Exception {
        ThreadSpecModel threadSpec = directionThreadSpec();
        NodeModel node = mock(NodeModel.class);
        VariableAssignment literalSouth = buildEnumLiteralOperand("SOUTH");
        VariableMutation proto = VariableMutation.newBuilder()
                .setLhsName("direction")
                .setOperation(VariableMutationType.ASSIGN)
                .setRhsAssignment(literalSouth)
                .build();
        VariableMutationModel mutation = VariableMutationModel.fromProto(proto, null);
        mutation.validate(node, null, threadSpec);

        assertThat(mutation.getRhsRhsAssignment()
                        .getRhsLiteralValue()
                        .getEnumValue()
                        .getBackingValue())
                .isEqualTo(11);

        VariableAssignment unknownLiteral = buildEnumLiteralOperand("UNKNOWN");
        VariableMutation badProto =
                proto.toBuilder().setRhsAssignment(unknownLiteral).build();
        VariableMutationModel badMutation = VariableMutationModel.fromProto(badProto, null);
        assertThatThrownBy(() -> badMutation.validate(node, null, threadSpec))
                .isInstanceOf(InvalidMutationException.class);
    }

    @Test
    void expressionValidateHydratesEnumComparisonsInsideAndOr() throws Exception {
        ThreadSpecModel threadSpec = directionThreadSpec();
        NodeModel node = mock(NodeModel.class);
        VariableAssignment directionVar = buildVarOperand("direction");
        VariableAssignment literalEast = buildEnumLiteralOperand("EAST");
        VariableAssignment.Expression innerProto = VariableAssignment.Expression.newBuilder()
                .setLhs(directionVar)
                .setRhs(literalEast)
                .setComparator(Comparator.GREATER_THAN)
                .build();
        VariableAssignment innerOperand =
                VariableAssignment.newBuilder().setExpression(innerProto).build();
        VariableValue trueValue = VariableValue.newBuilder().setBool(true).build();
        VariableAssignment trueOperand =
                VariableAssignment.newBuilder().setLiteralValue(trueValue).build();

        VariableAssignment.Expression andProto = VariableAssignment.Expression.newBuilder()
                .setLhs(innerOperand)
                .setRhs(trueOperand)
                .setMutationType(VariableMutationType.AND)
                .build();
        ExpressionModel andExpr = LHSerializable.fromProto(andProto, ExpressionModel.class, null);
        andExpr.validate(node, null, threadSpec);

        ExpressionModel validatedInner = andExpr.getLhs().getExpression();
        assertThat(validatedInner.getRhs().getRhsLiteralValue().getEnumValue().getBackingValue())
                .isEqualTo(10);
    }

    @Test
    void expressionValidateRejectsInvalidEnumComparisonInsideAndOr() {
        ThreadSpecModel threadSpec = directionThreadSpec();
        NodeModel node = mock(NodeModel.class);
        VariableAssignment directionVar = buildVarOperand("direction");
        VariableValue trueValue = VariableValue.newBuilder().setBool(true).build();
        VariableAssignment trueOperand =
                VariableAssignment.newBuilder().setLiteralValue(trueValue).build();

        VariableAssignment unknownLiteral = buildEnumLiteralOperand("UNKNOWN");
        VariableAssignment.Expression badInnerProto = VariableAssignment.Expression.newBuilder()
                .setLhs(directionVar)
                .setRhs(unknownLiteral)
                .setComparator(Comparator.EQUALS)
                .build();
        VariableAssignment badInnerOperand =
                VariableAssignment.newBuilder().setExpression(badInnerProto).build();
        VariableAssignment.Expression badOrProto = VariableAssignment.Expression.newBuilder()
                .setLhs(trueOperand)
                .setRhs(badInnerOperand)
                .setMutationType(VariableMutationType.OR)
                .build();
        ExpressionModel badOrExpr = LHSerializable.fromProto(badOrProto, ExpressionModel.class, null);
        assertThatThrownBy(() -> badOrExpr.validate(node, null, threadSpec)).isInstanceOf(InvalidEdgeException.class);
    }

    @Test
    void comparisonValidateRejectsTwoEnumLiteralsWithoutDeclaredType() {
        ThreadSpecModel threadSpec = directionThreadSpec();
        NodeModel node = mock(NodeModel.class);
        VariableAssignment unknownA = buildEnumLiteralOperand("UNKNOWN_A", 999);
        VariableAssignment unknownB = buildEnumLiteralOperand("UNKNOWN_B", 999);

        VariableAssignment.Expression exprProto = VariableAssignment.Expression.newBuilder()
                .setLhs(unknownA)
                .setRhs(unknownB)
                .setComparator(Comparator.EQUALS)
                .build();
        ExpressionModel expr = LHSerializable.fromProto(exprProto, ExpressionModel.class, null);
        assertThatThrownBy(() -> expr.validate(node, null, threadSpec)).isInstanceOf(InvalidEdgeException.class);

        LegacyEdgeCondition legacyProto = LegacyEdgeCondition.newBuilder()
                .setLeft(unknownA)
                .setRight(unknownB)
                .setComparator(Comparator.EQUALS)
                .build();
        LegacyEdgeConditionModel legacyCondition = LegacyEdgeConditionModel.fromProto(legacyProto, null);
        assertThatThrownBy(() -> legacyCondition.validate(node, null, threadSpec))
                .isInstanceOf(InvalidEdgeException.class);
    }

    @Test
    void mutationValidateHydratesEnumLiteralsForArrayExtendAndRemoveIfPresent() throws Exception {
        ThreadSpecModel threadSpec = directionThreadSpec();
        NodeModel node = mock(NodeModel.class);

        VariableAssignment forgedEast = buildEnumLiteralOperand("EAST", 999);
        VariableMutation extendProto = VariableMutation.newBuilder()
                .setLhsName("directions")
                .setOperation(VariableMutationType.EXTEND)
                .setRhsAssignment(forgedEast)
                .build();
        VariableMutationModel extendMutation = VariableMutationModel.fromProto(extendProto, null);
        extendMutation.validate(node, null, threadSpec);
        assertThat(extendMutation
                        .getRhsRhsAssignment()
                        .getRhsLiteralValue()
                        .getEnumValue()
                        .getBackingValue())
                .isEqualTo(10);

        VariableAssignment forgedSouth = buildEnumLiteralOperand("SOUTH", 999);
        VariableMutation removeProto = VariableMutation.newBuilder()
                .setLhsName("directions")
                .setOperation(VariableMutationType.REMOVE_IF_PRESENT)
                .setRhsAssignment(forgedSouth)
                .build();
        VariableMutationModel removeMutation = VariableMutationModel.fromProto(removeProto, null);
        removeMutation.validate(node, null, threadSpec);
        assertThat(removeMutation
                        .getRhsRhsAssignment()
                        .getRhsLiteralValue()
                        .getEnumValue()
                        .getBackingValue())
                .isEqualTo(11);
    }

    @Test
    void mutationValidateRejectsUnknownEnumLiteralForArrayExtend() {
        ThreadSpecModel threadSpec = directionThreadSpec();
        NodeModel node = mock(NodeModel.class);
        VariableAssignment unknownLiteral = buildEnumLiteralOperand("UNKNOWN");
        VariableMutation badExtendProto = VariableMutation.newBuilder()
                .setLhsName("directions")
                .setOperation(VariableMutationType.EXTEND)
                .setRhsAssignment(unknownLiteral)
                .build();
        VariableMutationModel badExtendMutation = VariableMutationModel.fromProto(badExtendProto, null);
        assertThatThrownBy(() -> badExtendMutation.validate(node, null, threadSpec))
                .isInstanceOf(InvalidMutationException.class);
    }
}
