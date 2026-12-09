package io.littlehorse.common.model.getable.core.variable;

import com.google.protobuf.Message;
import io.littlehorse.common.LHSerializable;
import io.littlehorse.sdk.common.proto.Enum;
import io.littlehorse.server.streams.topology.core.ExecutionContext;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.Setter;

@Getter
@EqualsAndHashCode(callSuper = false)
public class EnumModel extends LHSerializable<Enum> implements Comparable<EnumModel> {
    private String name;

    @Setter
    private Integer backingValue;

    public EnumModel() {}

    public EnumModel(String name, Integer backingValue) {
        this.name = name;
        this.backingValue = backingValue;
    }

    @Override
    public Class<Enum> getProtoBaseClass() {
        return Enum.class;
    }

    @Override
    public void initFrom(Message proto, ExecutionContext context) {
        Enum value = (Enum) proto;
        name = value.getName();
        backingValue = value.hasBackingValue() ? value.getBackingValue() : null;
    }

    @Override
    public Enum.Builder toProto() {
        Enum.Builder out = Enum.newBuilder().setName(name);
        if (backingValue != null) {
            out.setBackingValue(backingValue);
        }
        return out;
    }

    @Override
    public int compareTo(EnumModel other) {
        if (backingValue == null || other.backingValue == null) {
            throw new IllegalStateException("Enum backing values must be resolved before comparison");
        }
        return Integer.compare(backingValue, other.backingValue);
    }
}
