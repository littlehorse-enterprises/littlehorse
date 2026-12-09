package io.littlehorse.sdk.wfsdk.internal.structdefutil;

import io.littlehorse.sdk.common.LHLibUtil;
import io.littlehorse.sdk.common.adapter.LHTypeAdapterRegistry;
import io.littlehorse.sdk.common.exception.LHSerdeException;
import io.littlehorse.sdk.common.proto.StructFieldDef;
import io.littlehorse.sdk.common.proto.TypeDefinition;
import io.littlehorse.sdk.common.proto.VariableValue;
import io.littlehorse.sdk.worker.LHStructField;
import io.littlehorse.sdk.worker.LHStructIgnore;
import io.littlehorse.sdk.worker.LHStructOneOf;
import java.beans.PropertyDescriptor;
import java.lang.annotation.Annotation;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;

@Slf4j
public class LHStructProperty {
    private final PropertyDescriptor pd;
    private final RecordComponent recordComponent;

    @Getter
    private final String propertyName;

    @Getter
    private final String fieldName;

    @Getter
    private final boolean masked;

    @Getter
    private final boolean ignored;

    @Getter
    private final boolean isNullable;

    @Getter
    private final String description;

    private final LHClassType parentStructDef;

    public LHStructProperty(PropertyDescriptor pd, LHClassType parentStructDef) {
        this.pd = Objects.requireNonNull(pd);
        this.recordComponent = null;
        this.parentStructDef = parentStructDef;
        this.propertyName = pd.getName();

        this.fieldName = findFieldName();
        this.masked = findIsMasked();
        this.ignored = findIsIgnored();
        this.isNullable = findIsNullable();
        this.description = findDescription();
    }

    public LHStructProperty(RecordComponent recordComponent, LHClassType parentStructDef) {
        this.pd = null;
        this.recordComponent = Objects.requireNonNull(recordComponent);
        this.parentStructDef = parentStructDef;
        this.propertyName = recordComponent.getName();

        this.fieldName = findFieldName();
        this.masked = findIsMasked();
        this.ignored = findIsIgnored();
        this.isNullable = findIsNullable();
        this.description = findDescription();
    }

    public VariableValue getValueFrom(Object o) throws LHSerdeException {
        return getValueFrom(o, LHTypeAdapterRegistry.empty());
    }

    public VariableValue getValueFrom(Object o, LHTypeAdapterRegistry typeAdapterRegistry) throws LHSerdeException {
        return getValueFrom(o, typeAdapterRegistry, java.util.Map.of());
    }

    public VariableValue getValueFrom(
            Object o, LHTypeAdapterRegistry typeAdapterRegistry, java.util.Map<String, String> placeholderValues)
            throws LHSerdeException {
        Method readMethod = getReadMethod();
        if (readMethod == null) {
            throw new IllegalStateException(
                    "No read method for property " + this.fieldName + " found on object of type: " + o.getClass());
        }

        try {
            Object val = readMethod.invoke(o);
            if (val == null) return null;

            if (isNativeArray() && val.getClass().isArray()) {
                return LHLibUtil.objToVarValAsNativeArray(
                        val, getPropertyTypeClass(), typeAdapterRegistry, placeholderValues);
            }

            if (isNativeMap() && val instanceof Map) {
                LHMapType mapType = resolveMapType(typeAdapterRegistry);
                return LHLibUtil.objToVarValAsNativeMap(
                        val,
                        mapType.getTypeDefinition().getInlineMapDef(),
                        typeAdapterRegistry,
                        mapType.getKeyClass(),
                        mapType.getValueClass(),
                        placeholderValues);
            }

            LHClassType propertyType = getPropertyType(typeAdapterRegistry);
            if (propertyType instanceof LHInlineStructDefType) {
                return LHLibUtil.objToVarValAsStruct(
                        val, getPropertyTypeClass(), typeAdapterRegistry, placeholderValues);
            }
            if (propertyType instanceof LHInlineEnumType enumType) {
                return enumType.toVariableValue(val);
            }
            return LHLibUtil.objToVarVal(val, getPropertyTypeClass(), typeAdapterRegistry, placeholderValues);
        } catch (LHSerdeException | IllegalAccessException | InvocationTargetException e) {
            throw new LHSerdeException(
                    e, "Failed getting value of property " + this.fieldName + "from object of type: " + o.getClass());
        }
    }

    public void setValueTo(Object o, VariableValue v) throws LHSerdeException {
        setValueTo(o, v, LHTypeAdapterRegistry.empty());
    }

    public void setValueTo(Object o, VariableValue v, LHTypeAdapterRegistry typeAdapterRegistry)
            throws LHSerdeException {
        setValueTo(o, v, typeAdapterRegistry, java.util.Map.of());
    }

    public void setValueTo(
            Object o,
            VariableValue v,
            LHTypeAdapterRegistry typeAdapterRegistry,
            java.util.Map<String, String> placeholderValues)
            throws LHSerdeException {
        Method writeMethod = getWriteMethod();
        if (writeMethod == null) {
            throw new IllegalStateException(String.format(
                    "No write method for property [%s] found on object of type [%s]", this.fieldName, o.getClass()));
        }

        try {
            writeMethod.invoke(o, deserializeValue(v, typeAdapterRegistry, placeholderValues));
        } catch (IllegalAccessException | InvocationTargetException e) {
            throw new LHSerdeException(
                    e,
                    String.format(
                            "Failed setting value of property [%s] from object of type", this.fieldName, o.getClass()));
        }
    }

    /** Deserializes this property without StructDef placeholder values. */
    public Object deserializeValue(VariableValue value, LHTypeAdapterRegistry typeAdapterRegistry) {
        return deserializeValue(value, typeAdapterRegistry, Map.of());
    }

    /**
     * Deserializes this property for setters and record constructor arguments.
     *
     * <p>Map conversion belongs here because the accessor retains generic key and value types that are erased from
     * {@code Map.class}. Placeholder values are passed through to nested structs.
     */
    public Object deserializeValue(
            VariableValue value, LHTypeAdapterRegistry typeAdapterRegistry, Map<String, String> placeholderValues) {
        if (isNativeMap() && value.getValueCase() == VariableValue.ValueCase.MAP) {
            LHMapType mapType = resolveMapType(typeAdapterRegistry);
            return LHLibUtil.varValToNativeMap(
                    value, mapType.getKeyClass(), mapType.getValueClass(), typeAdapterRegistry, placeholderValues);
        }
        return LHLibUtil.varValToObj(value, getPropertyTypeClass(), typeAdapterRegistry, placeholderValues);
    }

    /**
     * Converts the LHStructProperty to a StructFieldDef
     * @return a StructFieldDef representing this property
     */
    public StructFieldDef toStructFieldDef() {
        return toStructFieldDef(LHTypeAdapterRegistry.empty());
    }

    public StructFieldDef toStructFieldDef(LHTypeAdapterRegistry typeAdapterRegistry) {
        String group = getOneofGroup();
        if (group != null && (getPropertyTypeClass().isPrimitive() || isNullable)) {
            throw new IllegalArgumentException("Oneof alternative " + this + " must be a non-nullable reference type");
        }
        TypeDefinition typeDef = resolveValidatedFieldType(typeAdapterRegistry);

        StructFieldDef.Builder fieldDef =
                StructFieldDef.newBuilder().setFieldType(typeDef).setIsNullable(isNullable);

        Optional<VariableValue> defaultValue = this.getDefaultValue(typeAdapterRegistry);
        if (group != null) {
            if (defaultValue.isPresent())
                throw new IllegalArgumentException("Oneof alternative " + this + " cannot have a default");
            fieldDef.setOneofGroup(group);
        }
        if (defaultValue.isPresent()) {
            fieldDef.setDefaultValue(defaultValue.get());
        }

        if (description != null && !description.isBlank()) {
            fieldDef.setDescription(description);
        }

        return fieldDef.build();
    }

    private TypeDefinition resolveValidatedFieldType(LHTypeAdapterRegistry typeAdapterRegistry) {
        LHClassType propertyClass;
        try {
            propertyClass = this.getPropertyType(typeAdapterRegistry);

            LHTypeConstraintValidator.ensureNoJsonPrimitiveTypes(propertyClass.getTypeDefinition());
        } catch (IllegalArgumentException | ForbiddenJsonTypeException ex) {
            throw new IllegalArgumentException(
                    String.format(
                            "Invalid StructDef field [%s] on class %s: %s",
                            this.fieldName, this.parentStructDef.getClassType().getCanonicalName(), ex.getMessage()),
                    ex);
        }

        TypeDefinition typeDef = propertyClass.getTypeDefinition().toBuilder()
                .setMasked(this.isMasked())
                .build();

        return typeDef;
    }

    public Optional<VariableValue> getDefaultValue() {
        return getDefaultValue(LHTypeAdapterRegistry.empty());
    }

    public Optional<VariableValue> getDefaultValue(LHTypeAdapterRegistry typeAdapterRegistry) {
        try {
            Object defaultInstance = parentStructDef.createInstance();

            return Optional.ofNullable(getValueFrom(defaultInstance, typeAdapterRegistry));
        } catch (Exception e) {
            log.warn(String.format(
                    "Unable to retrieve default value for Struct Property %s. Blank constructor may not be visible.",
                    this));
            return Optional.empty();
        }
    }

    /**
     * Gets the LHClassType for a given PropertyDescriptor
     * @param pd A PropertyDescriptor representing your Java Beans property
     * @return An optional LHClassType, which will be empty if the property contains the LHStructIgnore annotation on its getter or setters
     */
    public LHClassType getPropertyType() {
        return getPropertyType(LHTypeAdapterRegistry.empty());
    }

    public LHClassType getPropertyType(LHTypeAdapterRegistry typeAdapterRegistry) {
        Map<String, String> placeholderValues = parentStructDef.getPlaceholderValues();

        if (isNativeArray()) {
            return new LHArrayType(
                    getPropertyTypeClass(),
                    typeAdapterRegistry,
                    placeholderValues,
                    LHClassType.ResolutionContext.STRUCT_MEMBER);
        }

        if (isNativeMap()) {
            return resolveMapType(typeAdapterRegistry);
        }

        return LHClassType.resolve(
                getPropertyTypeClass(),
                typeAdapterRegistry,
                placeholderValues,
                LHClassType.ResolutionContext.STRUCT_MEMBER);
    }

    public boolean isOneofHelper() {
        return getPropertyTypeClass().isAnnotationPresent(LHStructOneOf.class);
    }

    public String getOneofGroup() {
        LHStructOneOf annotation = getAnnotation(LHStructOneOf.class);
        java.util.Set<String> groups = new java.util.HashSet<>();
        if (recordComponent != null && recordComponent.isAnnotationPresent(LHStructOneOf.class))
            groups.add(recordComponent.getAnnotation(LHStructOneOf.class).group());
        for (Method method : new Method[] {getReadMethod(), getWriteMethod()}) {
            if (method != null && method.isAnnotationPresent(LHStructOneOf.class))
                groups.add(method.getAnnotation(LHStructOneOf.class).group());
        }
        LHStructOneOf fieldAnnotation = getAnnotationFromField(LHStructOneOf.class);
        if (fieldAnnotation != null) groups.add(fieldAnnotation.group());
        if (groups.size() > 1) throw new IllegalArgumentException("Conflicting oneof groups for " + this);
        boolean helperMember = parentStructDef.getClassType().isAnnotationPresent(LHStructOneOf.class);
        if (helperMember && (annotation != null || isOneofHelper())) {
            throw new IllegalArgumentException(
                    "Oneof helper " + parentStructDef + " cannot also declare field groups or helper properties");
        }
        if (helperMember) return "choice"; // Replaced by the containing property's serialized name.
        if (annotation == null) return null;
        if (isOneofHelper())
            throw new IllegalArgumentException("Oneof helper property " + this + " cannot also declare a field group");
        LHStructSchema.validateGroupName(annotation.group());
        return annotation.group();
    }

    private boolean isNativeArray() {
        return getPropertyTypeClass().isArray() && !byte[].class.equals(getPropertyTypeClass());
    }

    private boolean isNativeMap() {
        return Map.class.isAssignableFrom(getPropertyTypeClass());
    }

    private LHMapType resolveMapType(LHTypeAdapterRegistry typeAdapterRegistry) {
        Type genericType = null;
        Method readMethod = getReadMethod();
        if (readMethod != null) {
            genericType = readMethod.getGenericReturnType();
        }

        if (genericType instanceof ParameterizedType) {
            ParameterizedType paramType = (ParameterizedType) genericType;
            Type[] typeArgs = paramType.getActualTypeArguments();
            if (typeArgs.length == 2 && typeArgs[0] instanceof Class && typeArgs[1] instanceof Class) {
                return new LHMapType(
                        (Class<?>) typeArgs[0],
                        (Class<?>) typeArgs[1],
                        typeAdapterRegistry,
                        parentStructDef.getPlaceholderValues(),
                        LHClassType.ResolutionContext.STRUCT_MEMBER);
            }
        }

        throw new IllegalArgumentException(
                "Map property '" + fieldName + "' must declare generic type parameters (e.g. Map<String, Integer>). "
                        + "Raw or wildcard Map types are not supported.");
    }

    /// The following methods are used to find annotations on the property, whether they are on the getter, setter, or
    // field itself.
    private <T extends Annotation> T getAnnotation(Class<T> annotationClass) {
        if (this.recordComponent != null && this.recordComponent.isAnnotationPresent(annotationClass)) {
            return this.recordComponent.getAnnotation(annotationClass);
        }

        if ((hasReadMethod() && getReadMethod().isAnnotationPresent(annotationClass))) {
            return getReadMethod().getAnnotation(annotationClass);
        }
        if ((hasWriteMethod() && getWriteMethod().isAnnotationPresent(annotationClass))) {
            return getWriteMethod().getAnnotation(annotationClass);
        }

        return getAnnotationFromField(annotationClass);
    }

    private <T extends Annotation> T getAnnotationFromField(Class<T> annotationClass) {
        for (String fieldName : getCandidateFieldNames()) {
            Field field = getFieldFromClassHierarchy(fieldName);

            if (field != null && field.isAnnotationPresent(annotationClass)) {
                return field.getAnnotation(annotationClass);
            }
        }

        return null;
    }

    private List<String> getCandidateFieldNames() {
        List<String> fieldNames = new ArrayList<>();
        fieldNames.add(propertyName);

        if (getPropertyTypeClass() == boolean.class || getPropertyTypeClass() == Boolean.class) {
            fieldNames.add("is" + Character.toUpperCase(propertyName.charAt(0)) + propertyName.substring(1));
        }

        return fieldNames;
    }

    private Field getFieldFromClassHierarchy(String fieldName) {
        Class<?> currentClass = this.parentStructDef.getClassType();

        while (currentClass != null) {
            try {
                return currentClass.getDeclaredField(fieldName);
            } catch (NoSuchFieldException ignored) {
                currentClass = currentClass.getSuperclass();
            }
        }

        return null;
    }

    private boolean findIsIgnored() {
        return getAnnotation(LHStructIgnore.class) != null;
    }

    private boolean findIsMasked() {
        LHStructField lhStructField = getAnnotation(LHStructField.class);

        if (lhStructField == null) return false;

        return lhStructField.masked();
    }

    private String findFieldName() {
        LHStructField lhStructField = getAnnotation(LHStructField.class);

        if (lhStructField == null || lhStructField.name().isBlank()) return propertyName;

        return lhStructField.name();
    }

    private boolean findIsNullable() {
        LHStructField lhStructField = getAnnotation(LHStructField.class);

        if (lhStructField == null) return false;

        return lhStructField.isNullable();
    }

    private String findDescription() {
        LHStructField lhStructField = getAnnotation(LHStructField.class);

        if (lhStructField == null) return "";

        return lhStructField.description();
    }

    void validateOneofHelperAccessors() {
        if (!hasReadMethod() || !hasWriteMethod()) {
            throw new IllegalArgumentException(String.format(
                    "Oneof helper property %s.%s requires a public %s",
                    parentStructDef.getClassType().getName(), propertyName, hasReadMethod() ? "setter" : "getter"));
        }
    }

    private boolean hasReadMethod() {
        return getReadMethod() != null;
    }

    private boolean hasWriteMethod() {
        return getWriteMethod() != null;
    }

    private Method getReadMethod() {
        if (this.recordComponent != null) {
            return this.recordComponent.getAccessor();
        }

        return this.pd.getReadMethod();
    }

    private Method getWriteMethod() {
        if (this.recordComponent != null) {
            return null;
        }

        return this.pd.getWriteMethod();
    }

    Class<?> getPropertyTypeClass() {
        if (this.recordComponent != null) {
            return this.recordComponent.getType();
        }

        return this.pd.getPropertyType();
    }

    @Override
    public String toString() {
        return this.parentStructDef.toString() + ": " + this.fieldName;
    }
}
