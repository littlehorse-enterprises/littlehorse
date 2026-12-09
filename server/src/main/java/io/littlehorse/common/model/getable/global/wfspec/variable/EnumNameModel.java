package io.littlehorse.common.model.getable.global.wfspec.variable;

import com.google.protobuf.Message;
import io.littlehorse.common.LHSerializable;
import io.littlehorse.sdk.common.proto.VariableAssignment.EnumName;
import io.littlehorse.server.streams.topology.core.ExecutionContext;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@EqualsAndHashCode(callSuper = false)
public class EnumNameModel extends LHSerializable<EnumName> {

    private VariableAssignmentModel operand;

    @Override
    public Class<EnumName> getProtoBaseClass() {
        return EnumName.class;
    }

    @Override
    public EnumName.Builder toProto() {
        return EnumName.newBuilder().setOperand(operand.toProto());
    }

    @Override
    public void initFrom(Message proto, ExecutionContext context) {
        EnumName p = (EnumName) proto;
        operand = VariableAssignmentModel.fromProto(p.getOperand(), context);
    }
}
