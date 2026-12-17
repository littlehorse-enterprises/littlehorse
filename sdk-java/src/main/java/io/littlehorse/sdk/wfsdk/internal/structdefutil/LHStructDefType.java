package io.littlehorse.sdk.wfsdk.internal.structdefutil;

import io.littlehorse.sdk.common.adapter.LHTypeAdapterRegistry;
import io.littlehorse.sdk.common.exception.StructDefCircularDependencyException;
import io.littlehorse.sdk.common.proto.InlineStructDef;
import io.littlehorse.sdk.common.proto.PutStructDefRequest;
import io.littlehorse.sdk.common.proto.StructDef;
import io.littlehorse.sdk.common.proto.StructDefId;
import io.littlehorse.sdk.common.proto.TypeDefinition;
import io.littlehorse.sdk.common.proto.TypeDefinition.DefinedTypeCase;
import io.littlehorse.sdk.worker.LHStructDef;
import io.littlehorse.sdk.worker.internal.util.PlaceholderUtil;
import java.beans.IntrospectionException;
import java.beans.Introspector;
import java.beans.PropertyDescriptor;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * LHStructDefType is a class that represents a StructDef type in the LittleHorse workflow SDK.
 *
 * It extends LHClassType and provides additional functionality specific to StructDefs, such as handling dependencies between StructDefs and generating StructDef definitions from Java classes.
 */
public class LHStructDefType extends LHClassType {
    private List<LHStructDefType> dependencyClasses;
    private InlineStructDef inlineStructDef;

    private List<LHStructProperty> structProperties;

    /**
     * Constructor for LHStructDefType that does not take a type adapter registry.
     *
     * If you want to use Type Adapters with your StructDef, use {@link #LHStructDefType(Class, LHTypeAdapterRegistry)} instead and provide an explicit type adapter registry.
     *
     * @param clazz The Java class representing the StructDef.
     */
    public LHStructDefType(Class<?> clazz) {
        this(clazz, LHTypeAdapterRegistry.empty());
    }

    /**
     * Constructor for LHStructDefType.
     * @param clazz The Java class representing the StructDef.
     * @param typeAdapterRegistry The type adapter registry to use when generating StructDef definitions from Java classes.
     */
    public LHStructDefType(Class<?> clazz, LHTypeAdapterRegistry typeAdapterRegistry) {
        this(clazz, typeAdapterRegistry, Map.of());
    }

    /**
     * Constructor for LHStructDefType that resolves placeholders in the {@code @LHStructDef} name.
     *
     * <p>The name provided in the {@code @LHStructDef} annotation may contain placeholders in the form
     * {@code ${PLACEHOLDER}}. Each placeholder is replaced by its corresponding value from the
     * {@code placeholderValues} map, identically to how {@code @LHTaskMethod} placeholders are resolved.
     *
     * @param clazz The Java class representing the StructDef.
     * @param typeAdapterRegistry The type adapter registry to use when generating StructDef definitions from Java classes.
     * @param placeholderValues Placeholder values used to resolve {@code ${...}} placeholders in the StructDef name.
     */
    public LHStructDefType(
            Class<?> clazz, LHTypeAdapterRegistry typeAdapterRegistry, Map<String, String> placeholderValues) {
        super(clazz, typeAdapterRegistry, placeholderValues);

        if (!clazz.isAnnotationPresent(LHStructDef.class)) {
            throw new IllegalArgumentException(
                    "Cannot create LHStructDefType, missing `@LHStructDef` annotation on provided class: "
                            + this.clazz);
        }

        // If this is a record, validate the canonical constructor for its components.
        if (this.clazz.isRecord()) {
            validateRecordCanonicalConstructor();
        }

        this.inlineStructDef = this.buildInlineStructDef();
    }

    public LHTypeAdapterRegistry getTypeAdapterRegistry() {
        return typeAdapterRegistry;
    }

    @Override
    public DefinedTypeCase getDefinedTypeCase() {
        return DefinedTypeCase.STRUCT_DEF_ID;
    }

    @Override
    public TypeDefinition getTypeDefinition() {
        return TypeDefinition.newBuilder()
                .setStructDefId(StructDefId.newBuilder()
                        .setName(this.getResolvedStructDefName())
                        .setVersion(-1)
                        .build())
                .build();
    }

    public StructDefId getStructDefId() {
        return StructDefId.newBuilder()
                .setName(this.getResolvedStructDefName())
                .setVersion(-1)
                .build();
    }

    private LHStructDef getStructDefAnnotation() {
        return this.clazz.getAnnotation(LHStructDef.class);
    }

    /**
     * Resolves the {@code @LHStructDef} name, replacing any {@code ${...}} placeholders with the
     * configured placeholder values.
     *
     * @return the resolved StructDef name
     */
    private String getResolvedStructDefName() {
        return PlaceholderUtil.replacePlaceholders(this.getStructDefAnnotation().value(), this.placeholderValues);
    }

    public PutStructDefRequest toPutStructDefRequest() {
        return PutStructDefRequest.newBuilder()
                .setName(this.getResolvedStructDefName())
                .setDescription(this.getStructDefAnnotation().description())
                .setStructDef(this.getInlineStructDef())
                .build();
    }

    public StructDef toStructDef() {
        LHStructDef annotation = this.getStructDefAnnotation();

        StructDef.Builder structDef = StructDef.newBuilder();
        structDef.setId(StructDefId.newBuilder().setName(this.getResolvedStructDefName()));
        structDef.setDescription(annotation.description());
        structDef.setStructDef(this.getInlineStructDef());

        return structDef.build();
    }

    public List<LHStructDefType> getDependencyClasses() {
        if (this.dependencyClasses == null) {
            this.dependencyClasses = collectDependencyClasses();
        }
        return Collections.unmodifiableList(this.dependencyClasses);
    }

    private List<LHStructDefType> collectDependencyClasses() {
        Set<LHClassType> visited = new HashSet<>();
        List<LHStructDefType> sortedList = new ArrayList<>();
        Set<LHClassType> tempMarked = new HashSet<>();

        try {
            detectCycle(visited, sortedList, tempMarked, new ArrayList<>());
        } catch (IntrospectionException e) {
            throw new IllegalStateException("Error ");
        }

        return sortedList;
    }

    private void detectCycle(
            Set<LHClassType> visited,
            List<LHStructDefType> sortedList,
            Set<LHClassType> tempMarked,
            List<LHClassType> currentPath)
            throws IntrospectionException {

        // If we've already visited this locally in a sibling field
        if (visited.contains(this)) {
            return;
        }

        currentPath.add(this);

        // If we've already visited this class in an ancestor...
        if (tempMarked.contains(this)) {
            throw new StructDefCircularDependencyException(buildCircularDependencyExceptionMessage(currentPath));
        }

        tempMarked.add(this);

        for (LHStructProperty property : this.getStructProperties()) {
            LHClassType coreType = getResolvedDependencyType(property.getPropertyType(typeAdapterRegistry));

            if (coreType instanceof LHPrimitiveType || coreType instanceof LHInlineEnumType) {
                continue;
            }
            if (coreType instanceof LHStructDefType) {
                LHStructDefType propertyCoreType = (LHStructDefType) coreType;
                propertyCoreType.detectCycle(visited, sortedList, tempMarked, currentPath);
            } else if (coreType instanceof LHInlineStructDefType) {
                detectInlineDependencies(
                        (LHInlineStructDefType) coreType, visited, sortedList, tempMarked, currentPath);
            } else {
                throw new IllegalArgumentException(
                        "Missing @LHStructDef annotation on non-primitive class used in an LHStructDef getter or setter: "
                                + coreType.getClassType().getCanonicalName());
            }
        }

        // Add the class to the result in topologically sorted order
        currentPath.remove(currentPath.size() - 1); // Remove from current path
        tempMarked.remove(this);
        visited.add(this);
        sortedList.add(this);
    }

    private LHClassType getResolvedDependencyType(LHClassType type) {
        if (type instanceof LHArrayType) {
            return getResolvedDependencyType(((LHArrayType) type).getResolvedComponentType());
        }
        if (type instanceof LHMapType) {
            return getResolvedDependencyType(((LHMapType) type).getResolvedValueType());
        }
        return type;
    }

    private void detectInlineDependencies(
            LHInlineStructDefType inlineType,
            Set<LHClassType> visited,
            List<LHStructDefType> sortedList,
            Set<LHClassType> tempMarked,
            List<LHClassType> currentPath)
            throws IntrospectionException {
        if (tempMarked.contains(inlineType)) {
            currentPath.add(inlineType);
            throw new StructDefCircularDependencyException(buildCircularDependencyExceptionMessage(currentPath));
        }

        tempMarked.add(inlineType);
        currentPath.add(inlineType);
        for (LHStructProperty property : inlineType.getStructProperties()) {
            LHClassType propertyType = getResolvedDependencyType(property.getPropertyType(typeAdapterRegistry));
            if (propertyType instanceof LHStructDefType) {
                ((LHStructDefType) propertyType).detectCycle(visited, sortedList, tempMarked, currentPath);
            } else if (propertyType instanceof LHInlineStructDefType) {
                detectInlineDependencies(
                        (LHInlineStructDefType) propertyType, visited, sortedList, tempMarked, currentPath);
            }
        }
        currentPath.remove(currentPath.size() - 1);
        tempMarked.remove(inlineType);
    }

    private static String buildCircularDependencyExceptionMessage(List<LHClassType> classList) {
        if (classList.isEmpty()) {
            throw new IllegalStateException(
                    "Tried to throw Circular Dependency exception but no classes found in class tree.");
        }

        StringBuilder stringBuilder = new StringBuilder();
        stringBuilder.append("Circular dependency found involving class: "
                + classList.get(classList.size() - 1).getClassType().getCanonicalName() + "\n");

        stringBuilder.append("\nDependency tree:\n");

        for (int i = 0; i < classList.size(); i++) {
            Class<?> visitedClass = classList.get(i).getClassType();
            stringBuilder
                    .append("  ".repeat(i))
                    .append("- ")
                    .append(visitedClass.getCanonicalName())
                    .append("\n");
        }
        return stringBuilder.toString();
    }

    /**
     * Gets the properties defined by a given StructDef class
     *
     * @return a list of {@LHStructProperty}s describing the properties of your
     *         StructDef class
     * @throws IntrospectionException if an exception occurs during the
     *                                introspection of your class
     */
    public List<LHStructProperty> getStructProperties() throws IntrospectionException {
        if (this.structProperties == null) {
            this.structProperties = this.buildStructProperties();
        }
        return this.structProperties;
    }

    private List<LHStructProperty> buildStructProperties() throws IntrospectionException {
        if (this.clazz.isRecord()) {
            return List.of(this.clazz.getRecordComponents()).stream()
                    .map((RecordComponent recordComponent) -> new LHStructProperty(recordComponent, this))
                    .filter((LHStructProperty property) -> !property.isIgnored())
                    .collect(Collectors.toUnmodifiableList());
        }

        return List.of(Introspector.getBeanInfo(this.clazz).getPropertyDescriptors()).stream()
                // Default property descriptor provided by Java, should be filtered out
                .filter((PropertyDescriptor pd) -> !"class".equals(pd.getName()))

                // Convert to our domain LHStructProperty class
                .map((PropertyDescriptor pd) -> new LHStructProperty(pd, this))

                // Property descriptors with the LHStructIgnore annotation should be skipped
                .filter((LHStructProperty property) -> !property.isIgnored())
                .collect(Collectors.toUnmodifiableList());
    }

    /**
     * Gets an InlineStructDef based on a given Java class
     *
     * @return an InlineStructDef representing the class stored in this LHClassType
     */
    public InlineStructDef getInlineStructDef() {
        return this.inlineStructDef;
    }

    private InlineStructDef buildInlineStructDef() {
        InlineStructDef.Builder inlineStructDef = InlineStructDef.newBuilder();

        try {
            for (LHStructProperty property : this.getStructProperties()) {
                inlineStructDef.putFields(property.getFieldName(), property.toStructFieldDef(typeAdapterRegistry));
            }
        } catch (IntrospectionException e) {
            throw new IllegalStateException("Cannot build InlineStructDef for type: " + this.clazz.getName(), e);
        }

        return inlineStructDef.build();
    }

    /**
     * Validate that the record class has a canonical constructor matching its record
     * components.
     *
     * <p>This method assumes `this.clazz` is a Java record and inspects its
     * {@link RecordComponent}s to build the expected canonical constructor
     * parameter types. It throws an {@link IllegalArgumentException} if the
     * canonical constructor is missing. The canonical constructor is required for
     * reflective deserialization and for creating default instances when no-arg
     * constructors are unavailable.
     */
    private void validateRecordCanonicalConstructor() {
        RecordComponent[] rcs = this.clazz.getRecordComponents();
        Class<?>[] paramTypes = new Class<?>[rcs.length];
        for (int i = 0; i < rcs.length; i++) {
            paramTypes[i] = rcs[i].getType();
        }

        try {
            this.clazz.getDeclaredConstructor(paramTypes);
        } catch (NoSuchMethodException e) {
            throw new IllegalArgumentException(
                    "Record class " + this.clazz.getName()
                            + " does not have the canonical constructor for its components",
                    e);
        }
    }
}
