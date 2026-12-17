package io.littlehorse.common.model.getable.global.structdef;

import com.google.protobuf.Message;
import io.littlehorse.common.LHSerializable;
import io.littlehorse.sdk.common.proto.EnumMemberDef;
import io.littlehorse.server.streams.topology.core.ExecutionContext;
import lombok.EqualsAndHashCode;
import lombok.Getter;

@Getter
@EqualsAndHashCode(callSuper = false)
public class EnumMemberDefModel extends LHSerializable<EnumMemberDef> {
    private String name;
    private Integer backingValue;

    public EnumMemberDefModel() {}

    public EnumMemberDefModel(String name, Integer backingValue) {
        this.name = name;
        this.backingValue = backingValue;
    }

    @Override
    public Class<EnumMemberDef> getProtoBaseClass() {
        return EnumMemberDef.class;
    }

    @Override
    public void initFrom(Message proto, ExecutionContext context) {
        EnumMemberDef member = (EnumMemberDef) proto;
        name = member.getName();
        backingValue = member.hasBackingValue() ? member.getBackingValue() : null;
    }

    @Override
    public EnumMemberDef.Builder toProto() {
        EnumMemberDef.Builder out = EnumMemberDef.newBuilder().setName(name);
        if (backingValue != null) {
            out.setBackingValue(backingValue);
        }
        return out;
    }
}
