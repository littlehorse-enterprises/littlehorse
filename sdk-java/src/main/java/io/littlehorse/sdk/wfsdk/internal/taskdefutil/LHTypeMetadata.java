package io.littlehorse.sdk.wfsdk.internal.taskdefutil;

import io.littlehorse.sdk.common.exception.TaskSchemaMismatchError;
import io.littlehorse.sdk.common.proto.InlineStruct;
import io.littlehorse.sdk.common.proto.TypeDefinition.DefinedTypeCase;
import io.littlehorse.sdk.wfsdk.internal.structdefutil.LHClassType;
import io.littlehorse.sdk.worker.LHType;
import io.littlehorse.sdk.worker.internal.util.PlaceholderUtil;
import java.lang.reflect.AnnotatedElement;
import java.util.Map;
import java.util.Optional;
import lombok.Getter;

public final class LHTypeMetadata {

    enum ValidationContext {
        PARAMETER,
        RETURN_TYPE
    }

    private final boolean masked;

    @Getter
    private final boolean isLHArray;

    @Getter
    private final boolean isLHMap;

    @Getter
    private final boolean isInlineStruct;

    @Getter
    private final boolean isInlineEnum;

    private final String name;
    private final String structDefName;

    private LHTypeMetadata(
            boolean masked,
            boolean isLHArray,
            boolean isLHMap,
            boolean isInlineStruct,
            boolean isInlineEnum,
            String name,
            String structDefName) {
        this.masked = masked;
        this.isLHArray = isLHArray;
        this.isLHMap = isLHMap;
        this.isInlineStruct = isInlineStruct;
        this.isInlineEnum = isInlineEnum;
        this.name = name;
        this.structDefName = structDefName;
    }

    private LHTypeMetadata() {
        this(false, false, false, false, false, null, null);
    }

    public static LHTypeMetadata from(AnnotatedElement element, Map<String, String> placeholderValues) {
        Map<String, String> placeholders = placeholderValues == null ? Map.of() : placeholderValues;

        if (!element.isAnnotationPresent(LHType.class)) {
            return new LHTypeMetadata();
        }

        LHType typeAnnotation = element.getAnnotation(LHType.class);

        String parsedName = normalize(typeAnnotation.name());
        String parsedStructDefName = normalize(typeAnnotation.structDefName());
        if (parsedStructDefName != null) {
            parsedStructDefName = PlaceholderUtil.replacePlaceholders(parsedStructDefName, placeholders);
        }

        return new LHTypeMetadata(
                typeAnnotation.masked(),
                typeAnnotation.isLHArray(),
                typeAnnotation.isLHMap(),
                typeAnnotation.isInlineStruct(),
                typeAnnotation.isInlineEnum(),
                parsedName,
                parsedStructDefName);
    }

    boolean isMasked() {
        return masked;
    }

    Optional<String> getName() {
        return Optional.ofNullable(name);
    }

    Optional<String> getStructDefName() {
        return Optional.ofNullable(structDefName);
    }

    void validateStructDefNameUsage(Class<?> javaType, ValidationContext context, String contextName) {
        boolean isInlineStruct = InlineStruct.class.isAssignableFrom(javaType);

        if (isInlineStruct && structDefName == null) {
            throw new TaskSchemaMismatchError(buildMissingStructDefNameMessage(context, contextName, javaType));
        }

        if (!isInlineStruct && structDefName != null) {
            throw new TaskSchemaMismatchError(buildUnexpectedStructDefNameMessage(context, contextName, javaType));
        }
    }

    void validateLHArrayUsage(Class<?> javaType, ValidationContext context, String contextName) {
        if (!isLHArray) {
            return;
        }

        if (!javaType.isArray()) {
            throw new TaskSchemaMismatchError(buildUnexpectedLHArrayMessage(context, contextName, javaType));
        }
    }

    void validateLHMapUsage(Class<?> javaType, ValidationContext context, String contextName) {
        if (!isLHMap) {
            return;
        }

        if (!Map.class.isAssignableFrom(javaType)) {
            throw new TaskSchemaMismatchError(buildUnexpectedLHMapMessage(context, contextName, javaType));
        }
    }

    void validateInlineStructUsage(Class<?> javaType, ValidationContext context, String contextName) {
        if (!isInlineStruct) {
            return;
        }

        if (InlineStruct.class.isAssignableFrom(javaType)) {
            throw new TaskSchemaMismatchError("@LHType(isInlineStruct = true) cannot be used with InlineStruct "
                    + buildContextDescription(context, contextName));
        }
    }

    void validateInlineStructType(LHClassType classType, ValidationContext context, String contextName) {
        if (!isInlineStruct) {
            return;
        }

        if (classType == null || classType.getDefinedTypeCase() != DefinedTypeCase.INLINE_STRUCT_DEF) {
            throw new TaskSchemaMismatchError("@LHType(isInlineStruct = true) requires an unannotated POJO "
                    + buildContextDescription(context, contextName));
        }
    }

    void validateInlineEnumUsage(Class<?> javaType, ValidationContext context, String contextName) {
        if (isInlineEnum && !javaType.isEnum()) {
            throw new TaskSchemaMismatchError("@LHType(isInlineEnum = true) requires a Java enum "
                    + buildContextDescription(context, contextName));
        }
    }

    void validateInlineEnumType(LHClassType classType, ValidationContext context, String contextName) {
        if (!isInlineEnum) {
            return;
        }

        if (classType == null || classType.getDefinedTypeCase() != DefinedTypeCase.INLINE_ENUM_DEF) {
            throw new TaskSchemaMismatchError("@LHType(isInlineEnum = true) conflicts with resolved type "
                    + (classType == null ? "null" : classType.getDefinedTypeCase())
                    + " (for example, from a registered LHTypeAdapter) on "
                    + buildContextDescription(context, contextName));
        }
    }

    private static String buildContextDescription(ValidationContext context, String contextName) {
        return context == ValidationContext.PARAMETER
                ? "parameter " + contextName + "."
                : "return type for method " + contextName + ".";
    }

    private static String normalize(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }

        return value;
    }

    private static String buildMissingStructDefNameMessage(
            ValidationContext context, String contextName, Class<?> javaType) {
        if (context == ValidationContext.PARAMETER) {
            return "InlineStruct parameters must declare @LHType(structDefName = \"...\"). Parameter "
                    + contextName
                    + " of type "
                    + javaType.getName()
                    + " did not.";
        }

        return "Methods that return InlineStruct must declare @LHType(structDefName = \"...\"). Method "
                + contextName
                + " returns "
                + javaType.getName()
                + " but did not.";
    }

    private static String buildUnexpectedStructDefNameMessage(
            ValidationContext context, String contextName, Class<?> javaType) {
        String noun = context == ValidationContext.PARAMETER ? "parameter " : "return type for method ";

        return "@LHType(structDefName = ...) can only be used on InlineStruct parameters and return types. "
                + "Invalid "
                + noun
                + contextName
                + " with Java type "
                + javaType.getName()
                + ".";
    }

    private static String buildUnexpectedLHArrayMessage(
            ValidationContext context, String contextName, Class<?> javaType) {
        if (context == ValidationContext.PARAMETER) {
            return "@LHType(isLHArray = true) can only be used on array parameters. Invalid parameter "
                    + contextName
                    + " with Java type "
                    + javaType.getName()
                    + ".";
        }

        return "@LHType(isLHArray = true) can only be used on array return types. Invalid return type for method "
                + contextName
                + " with Java type "
                + javaType.getName()
                + ".";
    }

    private static String buildUnexpectedLHMapMessage(
            ValidationContext context, String contextName, Class<?> javaType) {
        if (context == ValidationContext.PARAMETER) {
            return "@LHType(isLHMap = true) can only be used on Map parameters. Invalid parameter "
                    + contextName
                    + " with Java type "
                    + javaType.getName()
                    + ".";
        }

        return "@LHType(isLHMap = true) can only be used on Map return types. Invalid return type for method "
                + contextName
                + " with Java type "
                + javaType.getName()
                + ".";
    }
}
