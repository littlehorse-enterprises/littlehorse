package io.littlehorse.sdk.wfsdk.internal.structdefutil;

import io.littlehorse.sdk.common.adapter.LHTypeAdapterRegistry;
import io.littlehorse.sdk.common.proto.InlineStructDef;
import io.littlehorse.sdk.common.proto.TypeDefinition;
import io.littlehorse.sdk.common.proto.TypeDefinition.DefinedTypeCase;
import io.littlehorse.sdk.worker.LHStructOneOf;
import java.beans.IntrospectionException;
import java.beans.Introspector;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

public final class LHInlineStructDefType extends LHClassType {

    private final InlineStructDef inlineStructDef;
    private List<LHStructProperty> structProperties;

    LHInlineStructDefType(
            Class<?> clazz, LHTypeAdapterRegistry typeAdapterRegistry, Map<String, String> placeholderValues) {
        super(clazz, typeAdapterRegistry, placeholderValues);
        this.inlineStructDef = buildInlineStructDef();
    }

    @Override
    public DefinedTypeCase getDefinedTypeCase() {
        return DefinedTypeCase.INLINE_STRUCT_DEF;
    }

    @Override
    public TypeDefinition getTypeDefinition() {
        return TypeDefinition.newBuilder().setInlineStructDef(inlineStructDef).build();
    }

    public List<LHStructProperty> getStructProperties() throws IntrospectionException {
        if (structProperties == null) {
            if (clazz.isRecord()) {
                List<LHStructProperty> components = getRecordComponentProperties();
                // Ordinary inline records have always registered and written their JavaBean properties.
                if (clazz.isAnnotationPresent(LHStructOneOf.class)
                        || components.stream().anyMatch(p -> p.isOneofHelper() || p.getOneofGroup() != null)) {
                    structProperties = components;
                    return structProperties;
                }
            }
            structProperties = getBeanProperties();
        }
        return structProperties;
    }

    public List<LHStructProperty> getRecordReadProperties(Set<String> wireFields) throws IntrospectionException {
        List<LHStructProperty> properties = getStructProperties();
        if (properties.stream().anyMatch(p -> p.isOneofHelper() || p.getOneofGroup() != null)) {
            return properties;
        }
        Set<String> beanNames =
                properties.stream().map(LHStructProperty::getFieldName).collect(Collectors.toSet());
        if (beanNames.equals(wireFields)) return properties;

        List<LHStructProperty> components = getRecordComponentProperties();
        if (!wireFields.containsAll(beanNames)) return components;

        // A complete component payload may include extra fields from a newer writer.
        if (components.stream().allMatch(p -> wireFields.contains(p.getFieldName()))) return components;

        // An empty legacy schema also matches every partial component payload. If a component
        // is present, use the component reader so it can report the missing required field.
        if (beanNames.isEmpty() && components.stream().anyMatch(p -> wireFields.contains(p.getFieldName()))) {
            return components;
        }
        return properties;
    }

    private List<LHStructProperty> getRecordComponentProperties() {
        return Arrays.stream(clazz.getRecordComponents())
                .map(component -> new LHStructProperty(component, this))
                .filter(property -> !property.isIgnored())
                .toList();
    }

    private List<LHStructProperty> getBeanProperties() throws IntrospectionException {
        return List.of(Introspector.getBeanInfo(clazz).getPropertyDescriptors()).stream()
                .filter(property -> !"class".equals(property.getName()))
                .map(property -> new LHStructProperty(property, this))
                .filter(property -> !property.isIgnored())
                .collect(Collectors.toUnmodifiableList());
    }

    private InlineStructDef buildInlineStructDef() {
        try {
            return LHStructSchema.build(clazz, getStructProperties(), typeAdapterRegistry);
        } catch (IntrospectionException e) {
            throw new IllegalStateException("Cannot build InlineStructDef for type: " + clazz.getName(), e);
        }
    }
}
