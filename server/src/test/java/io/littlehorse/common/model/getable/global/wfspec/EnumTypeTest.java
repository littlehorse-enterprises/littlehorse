package io.littlehorse.common.model.getable.global.wfspec;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.littlehorse.common.exceptions.LHVarSubError;
import io.littlehorse.common.exceptions.validation.TypeValidationException;
import io.littlehorse.common.model.getable.core.taskrun.VarNameAndValModel;
import io.littlehorse.common.model.getable.core.variable.ArrayModel;
import io.littlehorse.common.model.getable.core.variable.EnumModel;
import io.littlehorse.common.model.getable.core.variable.MapModel;
import io.littlehorse.common.model.getable.core.variable.StructFieldModel;
import io.littlehorse.common.model.getable.core.variable.VariableValueModel;
import io.littlehorse.common.model.getable.global.structdef.EnumMemberDefModel;
import io.littlehorse.common.model.getable.global.structdef.InlineArrayDefModel;
import io.littlehorse.common.model.getable.global.structdef.InlineEnumDefModel;
import io.littlehorse.common.model.getable.global.structdef.InlineMapDefModel;
import io.littlehorse.common.model.getable.global.structdef.StructDefValidationException;
import io.littlehorse.common.model.getable.global.wfspec.node.Comparer;
import io.littlehorse.common.model.getable.global.wfspec.variable.VariableDefModel;
import io.littlehorse.sdk.common.proto.Enum;
import io.littlehorse.sdk.common.proto.EnumMemberDef;
import io.littlehorse.sdk.common.proto.InlineStruct;
import io.littlehorse.sdk.common.proto.InlineStructDef;
import io.littlehorse.sdk.common.proto.Struct;
import io.littlehorse.sdk.common.proto.StructField;
import io.littlehorse.sdk.common.proto.StructFieldDef;
import io.littlehorse.sdk.common.proto.TypeDefinition;
import io.littlehorse.sdk.common.proto.VariableType;
import io.littlehorse.sdk.common.proto.VariableValue;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class EnumTypeTest {
    private static InlineEnumDefModel directionEnumType() {
        EnumMemberDefModel north = new EnumMemberDefModel("NORTH", null);
        EnumMemberDefModel east = new EnumMemberDefModel("EAST", 10);
        EnumMemberDefModel south = new EnumMemberDefModel("SOUTH", null);
        List<EnumMemberDefModel> members = List.of(north, east, south);
        return new InlineEnumDefModel(members);
    }

    private static VariableValueModel buildEnumValue(String name) {
        EnumModel enumValue = new EnumModel(name, null);
        return new VariableValueModel(enumValue);
    }

    private static TypeDefinitionModel buildEnumType(EnumMemberDefModel... members) {
        List<EnumMemberDefModel> memberList = List.of(members);
        InlineEnumDefModel enumDef = new InlineEnumDefModel(memberList);
        return new TypeDefinitionModel(enumDef);
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, Integer.MAX_VALUE})
    void replacesClientBackingValueAtIngress(int suppliedValue) throws Exception {
        InlineEnumDefModel enumDef = directionEnumType();
        TypeDefinitionModel type = new TypeDefinitionModel(enumDef);
        Optional<TypeDefinitionModel> expectedType = Optional.of(type);
        VariableValueModel value = buildEnumValue("EAST");
        EnumModel enumValue = value.getEnumValue();
        enumValue.setBackingValue(suppliedValue);

        IngressTypeUtils.applyExpectedTypeAndValidate(expectedType, value, null);

        VariableValueModel copy = value.getCopy();
        assertThat(enumValue.getBackingValue()).isEqualTo(10);
        assertThat(copy.getEnumValue().getBackingValue()).isEqualTo(10);
    }

    @Test
    void extendsEnumArrayDefaultUsingDeclaredElementType() throws Exception {
        InlineEnumDefModel enumDef = directionEnumType();
        TypeDefinitionModel elementType = new TypeDefinitionModel(enumDef);
        InlineArrayDefModel arrayDef = new InlineArrayDefModel(elementType);
        TypeDefinitionModel arrayType = new TypeDefinitionModel(arrayDef);
        ArrayList<VariableValueModel> items = new ArrayList<>();
        items.add(buildEnumValue("EAST"));
        ArrayModel array = new ArrayModel(items, null);
        VariableDefModel variable = new VariableDefModel();
        variable.setTypeDef(arrayType);
        variable.setDefaultValue(new VariableValueModel(array));

        variable.validateAndPin(null);
        VariableValueModel south = buildEnumValue("SOUTH");
        elementType.validateCompatibility(south, null);
        VariableValueModel extended = variable.getDefaultValue().extend(south);
        VariableValueModel result = extended.coerceToType(arrayType);

        assertThat(result.getArray().getItems())
                .extracting(item -> item.getEnumValue().getBackingValue())
                .containsExactly(10, 11);
    }

    @Test
    void resolvesBackingValuesInNestedArrays() throws Exception {
        InlineEnumDefModel enumDef = directionEnumType();
        TypeDefinitionModel elementType = new TypeDefinitionModel(enumDef);
        InlineArrayDefModel arrayDef = new InlineArrayDefModel(elementType);
        TypeDefinitionModel type = new TypeDefinitionModel(arrayDef);
        Optional<TypeDefinitionModel> expectedType = Optional.of(type);
        VariableValueModel item = buildEnumValue("SOUTH");
        EnumModel enumValue = item.getEnumValue();
        enumValue.setBackingValue(99);
        ArrayList<VariableValueModel> items = new ArrayList<>();
        items.add(item);
        ArrayModel arrayModel = new ArrayModel(items, null);
        VariableValueModel array = new VariableValueModel(arrayModel);

        IngressTypeUtils.applyExpectedTypeAndValidate(expectedType, array, null);

        VariableValueModel copy = array.getCopy();
        VariableValueModel copiedItem = copy.getArray().getItems().get(0);
        assertThat(copiedItem.getEnumValue().getBackingValue()).isEqualTo(11);

        VariableValueModel unknownItem = buildEnumValue("UNKNOWN");
        ArrayList<VariableValueModel> unknownItems = new ArrayList<>();
        unknownItems.add(unknownItem);
        ArrayModel unknownArrayModel = new ArrayModel(unknownItems, null);
        VariableValueModel unknownArray = new VariableValueModel(unknownArrayModel);
        assertThatThrownBy(() -> IngressTypeUtils.applyExpectedTypeAndValidate(expectedType, unknownArray, null))
                .isInstanceOf(TypeValidationException.class);
    }

    @Test
    void validatesAndResolvesEnumMapValuesAtIngress() throws Exception {
        InlineEnumDefModel enumDef = directionEnumType();
        TypeDefinitionModel valueType = new TypeDefinitionModel(enumDef);
        TypeDefinitionModel keyType = new TypeDefinitionModel(VariableType.STR);
        InlineMapDefModel mapDef = new InlineMapDefModel(keyType, valueType);
        TypeDefinitionModel type = new TypeDefinitionModel(mapDef);
        Optional<TypeDefinitionModel> expectedType = Optional.of(type);
        VariableValueModel key = new VariableValueModel("direction");
        VariableValueModel value = buildEnumValue("EAST");
        EnumModel enumValue = value.getEnumValue();
        enumValue.setBackingValue(99);
        MapModel.MapEntryModel entry = new MapModel.MapEntryModel(key, value);
        List<MapModel.MapEntryModel> entries = List.of(entry);
        MapModel mapModel = new MapModel(entries, null);
        VariableValueModel map = new VariableValueModel(mapModel);

        IngressTypeUtils.applyExpectedTypeAndValidate(expectedType, map, null);

        VariableValueModel copy = map.getCopy();
        MapModel.MapEntryModel copiedEntry = copy.getMap().getEntries().get(0);
        EnumModel storedEnum = copiedEntry.getValue().getEnumValue();
        assertThat(storedEnum.getName()).isEqualTo("EAST");
        assertThat(storedEnum.getBackingValue()).isEqualTo(10);

        VariableValueModel unknownValue = buildEnumValue("UNKNOWN");
        MapModel.MapEntryModel unknownEntry = new MapModel.MapEntryModel(key, unknownValue);
        List<MapModel.MapEntryModel> unknownEntries = List.of(unknownEntry);
        MapModel unknownMap = new MapModel(unknownEntries, null);
        VariableValueModel unknown = new VariableValueModel(unknownMap);
        assertThatThrownBy(() -> IngressTypeUtils.applyExpectedTypeAndValidate(expectedType, unknown, null))
                .isInstanceOf(TypeValidationException.class);
    }

    @Test
    void validatesAndResolvesEnumStructFieldsAtIngress() throws Exception {
        InlineEnumDefModel enumDef = directionEnumType();
        TypeDefinitionModel fieldType = new TypeDefinitionModel(enumDef);
        TypeDefinition fieldTypeProto = fieldType.toProto().build();
        StructFieldDef fieldDef =
                StructFieldDef.newBuilder().setFieldType(fieldTypeProto).build();
        InlineStructDef structDef =
                InlineStructDef.newBuilder().putFields("direction", fieldDef).build();
        TypeDefinition typeProto =
                TypeDefinition.newBuilder().setInlineStructDef(structDef).build();
        TypeDefinitionModel type = TypeDefinitionModel.fromProto(typeProto, null);
        Optional<TypeDefinitionModel> expectedType = Optional.of(type);

        VariableValueModel value = buildEnumValue("SOUTH");
        EnumModel enumValue = value.getEnumValue();
        enumValue.setBackingValue(99);
        VariableValue enumProto = value.toProto().build();
        StructField field = StructField.newBuilder().setValue(enumProto).build();
        InlineStruct fields =
                InlineStruct.newBuilder().putFields("direction", field).build();
        Struct structProto = Struct.newBuilder().setStruct(fields).build();
        VariableValue valueProto =
                VariableValue.newBuilder().setStruct(structProto).build();
        VariableValueModel struct = VariableValueModel.fromProto(valueProto, null);

        IngressTypeUtils.applyExpectedTypeAndValidate(expectedType, struct, null);

        VariableValueModel copy = struct.getCopy();
        StructFieldModel copiedField =
                copy.getStruct().getInlineStruct().getFields().get("direction");
        EnumModel storedEnum = copiedField.getValue().getEnumValue();
        assertThat(storedEnum.getName()).isEqualTo("SOUTH");
        assertThat(storedEnum.getBackingValue()).isEqualTo(11);

        VariableValueModel unknownValue = buildEnumValue("UNKNOWN");
        VariableValue unknownEnumProto = unknownValue.toProto().build();
        StructField unknownField =
                StructField.newBuilder().setValue(unknownEnumProto).build();
        InlineStruct unknownFields =
                fields.toBuilder().putFields("direction", unknownField).build();
        Struct unknownStruct = structProto.toBuilder().setStruct(unknownFields).build();
        VariableValue unknownProto =
                valueProto.toBuilder().setStruct(unknownStruct).build();
        VariableValueModel unknown = VariableValueModel.fromProto(unknownProto, null);
        assertThatThrownBy(() -> IngressTypeUtils.applyExpectedTypeAndValidate(expectedType, unknown, null))
                .isInstanceOf(TypeValidationException.class);
    }

    @Test
    void preservesResolvedBackingValuesForAssignments() throws Exception {
        InlineEnumDefModel enumDef = directionEnumType();
        TypeDefinitionModel type = new TypeDefinitionModel(enumDef);
        Optional<TypeDefinitionModel> expectedType = Optional.of(type);
        VariableValueModel supplied = buildEnumValue("EAST");
        IngressTypeUtils.applyExpectedTypeAndValidate(expectedType, supplied, null);

        VariableValueModel coerced = supplied.coerceToType(type);
        VariableValueModel cast = type.applyCast(supplied);
        assertThat(coerced.getEnumValue().getBackingValue()).isEqualTo(10);
        assertThat(cast).isSameAs(supplied);
    }

    @Test
    void preservesEnumValuesAndTypes() {
        VariableValueModel value = buildEnumValue("EAST");
        VariableValueModel valueCopy = value.getCopy();
        VariableValue valueProto = valueCopy.toProto().build();
        assertThat(valueProto.getEnum().getName()).isEqualTo("EAST");
        assertThat(value.getVal()).isNotNull();

        InlineEnumDefModel enumDef = directionEnumType();
        TypeDefinitionModel type = new TypeDefinitionModel(enumDef);
        TypeDefinition typeProto = type.toProto().build();
        TypeDefinitionModel typeCopy = new TypeDefinitionModel(type);
        assertThat(typeProto.getInlineEnumDef().getMembersCount()).isEqualTo(3);
        assertThat(typeCopy.toProto().build()).isEqualTo(typeProto);
    }

    @Test
    void typeCopyDoesNotShareMembersOrMemberDefinitions() {
        InlineEnumDefModel enumDef = directionEnumType();
        TypeDefinitionModel original = new TypeDefinitionModel(enumDef);
        TypeDefinition originalProto = original.toProto().build();
        TypeDefinitionModel copy = new TypeDefinitionModel(original);
        List<EnumMemberDefModel> copiedMembers = copy.getInlineEnumDef().getMembers();
        EnumMemberDefModel firstMember = copiedMembers.get(0);
        EnumMemberDefModel west = new EnumMemberDefModel("WEST", 99);
        EnumMemberDef westProto = west.toProto().build();

        firstMember.initFrom(westProto, null);
        copiedMembers.remove(1);

        assertThat(copy.toProto().build()).isNotEqualTo(originalProto);
        assertThat(original.toProto().build()).isEqualTo(originalProto);
    }

    @Test
    void comparesEnumIdentityAndNull() throws Exception {
        InlineEnumDefModel enumDef = directionEnumType();
        TypeDefinitionModel type = new TypeDefinitionModel(enumDef);
        Optional<TypeDefinitionModel> expectedType = Optional.of(type);
        VariableValueModel north = buildEnumValue("NORTH");
        VariableValueModel east = buildEnumValue("EAST");
        IngressTypeUtils.applyExpectedTypeAndValidate(expectedType, north, null);
        IngressTypeUtils.applyExpectedTypeAndValidate(expectedType, east, null);

        VariableValueModel northCopy = north.getCopy();
        VariableValueModel nullValue = new VariableValueModel();
        assertThat(Comparer.compare(north, northCopy)).isZero();
        assertThat(Comparer.compare(north, east)).isNotZero();
        assertThat(Comparer.compare(nullValue, north)).isNegative();
        assertThat(Comparer.compare(north, nullValue)).isPositive();

        VariableValueModel unresolvedNorth = buildEnumValue("NORTH");
        VariableValueModel unresolvedEast = buildEnumValue("EAST");
        assertThat(unresolvedNorth).isNotEqualTo(unresolvedEast);
    }

    @Test
    void resolvesImplicitBackingValues() throws Exception {
        InlineEnumDefModel enumDef = directionEnumType();
        TypeDefinitionModel type = new TypeDefinitionModel(enumDef);
        type.validateAndPin(null);

        TypeDefinition typeProto = type.toProto().build();
        List<EnumMemberDef> members = typeProto.getInlineEnumDef().getMembersList();
        assertThat(members).extracting(EnumMemberDef::getBackingValue).containsExactly(0, 10, 11);
    }

    @Test
    void rejectsInvalidDefinitions() {
        EnumMemberDefModel negative = new EnumMemberDefModel("N", -1);
        EnumMemberDefModel northZero = new EnumMemberDefModel("N", 0);
        EnumMemberDefModel northOne = new EnumMemberDefModel("N", 1);
        EnumMemberDefModel southZero = new EnumMemberDefModel("S", 0);
        EnumMemberDefModel southOne = new EnumMemberDefModel("S", 1);
        EnumMemberDefModel eastImplicit = new EnumMemberDefModel("E", null);
        EnumMemberDefModel northMax = new EnumMemberDefModel("N", Integer.MAX_VALUE);
        EnumMemberDefModel southImplicit = new EnumMemberDefModel("S", null);

        TypeDefinitionModel empty = buildEnumType();
        TypeDefinitionModel negativeBacking = buildEnumType(negative);
        TypeDefinitionModel duplicateNames = buildEnumType(northZero, northOne);
        TypeDefinitionModel duplicateValues = buildEnumType(northOne, southOne);
        TypeDefinitionModel implicitDuplicate = buildEnumType(northOne, southZero, eastImplicit);
        TypeDefinitionModel overflow = buildEnumType(northMax, southImplicit);
        List<TypeDefinitionModel> invalidTypes =
                List.of(empty, negativeBacking, duplicateNames, duplicateValues, implicitDuplicate, overflow);

        for (TypeDefinitionModel type : invalidTypes) {
            assertThatThrownBy(() -> type.validateAndPin(null)).isInstanceOf(StructDefValidationException.class);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"north", "UNKNOWN", ""})
    void rejectsUnknownMembers(String member) {
        InlineEnumDefModel enumDef = directionEnumType();
        TypeDefinitionModel type = new TypeDefinitionModel(enumDef);
        VariableValueModel value = buildEnumValue(member);

        assertThatThrownBy(() -> type.validateCompatibility(value, null)).isInstanceOf(TypeValidationException.class);
        assertThatThrownBy(() -> value.coerceToType(type)).isInstanceOf(LHVarSubError.class);
    }

    @Test
    void comparesResolvedMemberMappingsRegardlessOfDeclarationOrder() {
        InlineEnumDefModel enumDef = directionEnumType();
        TypeDefinitionModel type = new TypeDefinitionModel(enumDef);
        EnumMemberDefModel north = new EnumMemberDefModel("NORTH", 0);
        EnumMemberDefModel east = new EnumMemberDefModel("EAST", 10);
        EnumMemberDefModel south = new EnumMemberDefModel("SOUTH", 11);
        TypeDefinitionModel reordered = buildEnumType(south, east, north);
        EnumMemberDefModel implicitSouth = new EnumMemberDefModel("SOUTH", null);
        TypeDefinitionModel renumbered = buildEnumType(implicitSouth, east, north);

        assertThat(type.isCompatibleWith(reordered)).isTrue();
        assertThat(type.isCompatibleWith(renumbered)).isFalse();
    }

    @Test
    void requiresExactTypes() {
        InlineEnumDefModel enumDef = directionEnumType();
        TypeDefinitionModel type = new TypeDefinitionModel(enumDef);
        InlineEnumDefModel equivalentEnumDef = directionEnumType();
        TypeDefinitionModel equivalentType = new TypeDefinitionModel(equivalentEnumDef);
        EnumMemberDefModel northZero = new EnumMemberDefModel("NORTH", 0);
        TypeDefinitionModel subsetType = buildEnumType(northZero);
        EnumMemberDefModel northFive = new EnumMemberDefModel("NORTH", 5);
        EnumMemberDefModel eastTen = new EnumMemberDefModel("EAST", 10);
        EnumMemberDefModel southEleven = new EnumMemberDefModel("SOUTH", 11);
        TypeDefinitionModel differentBackingType = buildEnumType(northFive, eastTen, southEleven);

        assertThat(type.isCompatibleWith(equivalentType)).isTrue();
        assertThat(type.isCompatibleWith(subsetType)).isFalse();
        assertThat(type.isCompatibleWith(differentBackingType)).isFalse();
    }

    @Test
    void validatesEnumValuesThroughVariableAndReturnTypeHelpers() throws Exception {
        InlineEnumDefModel enumDef = directionEnumType();
        TypeDefinitionModel type = new TypeDefinitionModel(enumDef);
        Optional<TypeDefinitionModel> expectedType = Optional.of(type);
        VariableDefModel input = new VariableDefModel();
        input.setName("direction");
        input.setTypeDef(type);
        VariableValueModel north = buildEnumValue("NORTH");
        VarNameAndValModel assignment = input.assignValue(north, null);
        VariableValue assigned = assignment.toProto().getValue();
        Enum assignedEnum = assigned.getEnum();
        assertThat(assignedEnum.getName()).isEqualTo("NORTH");
        assertThat(assignedEnum.getBackingValue()).isZero();

        VariableValueModel south = buildEnumValue("SOUTH");
        IngressTypeUtils.applyExpectedTypeAndValidate(expectedType, south, null);
        ReturnTypeModel output = new ReturnTypeModel(type);
        VariableValueModel east = buildEnumValue("EAST");
        output.validateCompatibility(east, null);
        assertThat(east.getEnumValue().getBackingValue()).isEqualTo(10);
        VariableValueModel invalid = buildEnumValue("INVALID");
        assertThatThrownBy(() -> output.validateCompatibility(invalid, null))
                .isInstanceOf(TypeValidationException.class);
    }
}
