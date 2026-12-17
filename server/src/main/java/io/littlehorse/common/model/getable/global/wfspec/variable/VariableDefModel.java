package io.littlehorse.common.model.getable.global.wfspec.variable;

import com.google.protobuf.Message;
import io.littlehorse.common.LHSerializable;
import io.littlehorse.common.exceptions.LHValidationException;
import io.littlehorse.common.exceptions.LHVarSubError;
import io.littlehorse.common.exceptions.validation.InvalidVariableDefException;
import io.littlehorse.common.exceptions.validation.TypeValidationException;
import io.littlehorse.common.model.getable.core.taskrun.VarNameAndValModel;
import io.littlehorse.common.model.getable.core.variable.VariableValueModel;
import io.littlehorse.common.model.getable.global.structdef.StructDefValidationException;
import io.littlehorse.common.model.getable.global.wfspec.IngressTypeUtils;
import io.littlehorse.common.model.getable.global.wfspec.TypeDefinitionModel;
import io.littlehorse.sdk.common.proto.TypeDefinition.DefinedTypeCase;
import io.littlehorse.sdk.common.proto.VariableDef;
import io.littlehorse.server.streams.storeinternals.ReadOnlyMetadataManager;
import io.littlehorse.server.streams.topology.core.ExecutionContext;
import java.util.Optional;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;

@Getter
@Setter
@Slf4j
@EqualsAndHashCode(callSuper = false)
public class VariableDefModel extends LHSerializable<VariableDef> {

    private TypeDefinitionModel typeDef;
    private String name;
    private VariableValueModel defaultValue;

    public Class<VariableDef> getProtoBaseClass() {
        return VariableDef.class;
    }

    @Override
    public void initFrom(Message proto, ExecutionContext context) {
        VariableDef p = (VariableDef) proto;

        // Version 0.13.2 refactored the proto by:
        // - Deprecate VariableType.type and VariableType.masked
        // - Introduce the TypeDefinition, which wraps them.
        //
        // In this constructor we gracefully handle that migration in a compatible manner.
        //
        // Note that this means that servers newer than `0.13.2` don't work with *dashboards*
        // older than `0.13.2`, but clients older than `0.13.1` will continue to work. If this
        // was post-1.0, we would not modify the stored proto.
        if (p.hasType()) {
            log.debug("Detected a `VariableDef` from before 0.13.2!");
            this.typeDef = new TypeDefinitionModel(p.getType(), p.getMaskedValue());
        } else {
            // This means the proto is up-to-date, so we're all good.
            this.typeDef = LHSerializable.fromProto(p.getTypeDef(), TypeDefinitionModel.class, context);
        }

        name = p.getName();
        if (p.hasDefaultValue()) {
            defaultValue = VariableValueModel.fromProto(p.getDefaultValue(), context);
        }
    }

    public VariableDef.Builder toProto() {
        VariableDef.Builder out =
                VariableDef.newBuilder().setTypeDef(typeDef.toProto()).setName(name);

        if (defaultValue != null) out.setDefaultValue(defaultValue.toProto());
        return out;
    }

    public static VariableDefModel fromProto(VariableDef proto, ExecutionContext context) {
        VariableDefModel o = new VariableDefModel();
        o.initFrom(proto, context);
        return o;
    }

    public boolean isJson() {
        return typeDef.isJson();
    }

    public boolean isMaskedValue() {
        return typeDef.isMasked();
    }

    public void validateAndPin(ReadOnlyMetadataManager metadataManager)
            throws StructDefValidationException, InvalidVariableDefException {
        typeDef.validateAndPin(metadataManager);
        if (defaultValue != null) {
            resolveValue(defaultValue, metadataManager);
        }
    }

    public void resolveValue(VariableValueModel value, ReadOnlyMetadataManager metadataManager)
            throws InvalidVariableDefException {
        // Validate Enums and Enum arrays to hydrate their backing values.
        TypeDefinitionModel elementType = typeDef;
        while (elementType.getDefinedTypeCase() == DefinedTypeCase.INLINE_ARRAY_DEF) {
            elementType = elementType.getInlineArrayDef().getArrayType();
            if (elementType == null) return;
        }
        if (elementType.getDefinedTypeCase() == DefinedTypeCase.INLINE_ENUM_DEF) {
            validateValue(value, metadataManager);
        }
    }

    public void validateValue(VariableValueModel value, ReadOnlyMetadataManager metadataManager)
            throws InvalidVariableDefException {
        if (value.isNull()) return;

        try {
            IngressTypeUtils.applyExpectedTypeAndValidate(Optional.of(typeDef), value, metadataManager);
            return;
        } catch (TypeValidationException e) {
            throw new InvalidVariableDefException(this, e.getMessage());
        }
    }

    public VarNameAndValModel assignValue(VariableValueModel value, ReadOnlyMetadataManager metadataManager)
            throws LHVarSubError {
        try {
            validateValue(value, metadataManager);
            VariableValueModel finalValue = typeDef.applyCast(value);
            if (typeDef.isMasked()) {
                return new VarNameAndValModel(name, finalValue, true);
            }
            return new VarNameAndValModel(name, finalValue, false);
        } catch (LHValidationException e) {
            throw new LHVarSubError(e, e.getMessage());
        }
    }
}
