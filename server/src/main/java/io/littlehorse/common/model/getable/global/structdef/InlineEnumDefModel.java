package io.littlehorse.common.model.getable.global.structdef;

import com.google.protobuf.Message;
import io.littlehorse.common.LHSerializable;
import io.littlehorse.sdk.common.proto.EnumMemberDef;
import io.littlehorse.sdk.common.proto.InlineEnumDef;
import io.littlehorse.server.streams.topology.core.ExecutionContext;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.EqualsAndHashCode;
import lombok.Getter;

@Getter
@EqualsAndHashCode(callSuper = false)
public class InlineEnumDefModel extends LHSerializable<InlineEnumDef> {
    private List<EnumMemberDefModel> members = new ArrayList<>();

    public InlineEnumDefModel() {}

    public InlineEnumDefModel(List<EnumMemberDefModel> members) {
        for (EnumMemberDefModel member : members) {
            this.members.add(new EnumMemberDefModel(member.getName(), member.getBackingValue()));
        }
    }

    public InlineEnumDefModel(InlineEnumDefModel other) {
        initFrom(other.toProto().build(), null);
    }

    // Declaration order determines implicit values, but only the resolved mapping defines identity.
    @EqualsAndHashCode.Include(replaces = "members")
    private Map<String, Long> resolvedMembers() {
        Map<String, Long> values = new HashMap<>();
        long next = 0;
        for (EnumMemberDefModel member : members) {
            long value = member.getBackingValue() == null ? next : member.getBackingValue();
            values.put(member.getName(), value);
            next = value + 1;
        }
        return values;
    }

    @Override
    public Class<InlineEnumDef> getProtoBaseClass() {
        return InlineEnumDef.class;
    }

    @Override
    public void initFrom(Message proto, ExecutionContext context) {
        members = new ArrayList<>();
        for (EnumMemberDef member : ((InlineEnumDef) proto).getMembersList()) {
            members.add(LHSerializable.fromProto(member, EnumMemberDefModel.class, context));
        }
    }

    @Override
    public InlineEnumDef.Builder toProto() {
        InlineEnumDef.Builder out = InlineEnumDef.newBuilder();
        members.forEach(member -> out.addMembers(member.toProto()));
        return out;
    }

    /** Resolves defaults using declaration order, checking overflow before narrowing to int32. */
    public void validate() throws StructDefValidationException {
        if (members.isEmpty()) {
            throw new StructDefValidationException("An Enum must have at least one member");
        }
        Set<String> names = new HashSet<>();
        Set<Long> values = new HashSet<>();
        List<EnumMemberDefModel> resolved = new ArrayList<>();
        long next = 0;
        for (EnumMemberDefModel member : members) {
            long value = member.getBackingValue() == null ? next : member.getBackingValue();
            if (value < 0 || value > Integer.MAX_VALUE) {
                throw new StructDefValidationException("Enum backing value must be a non-negative int32");
            }
            if (!names.add(member.getName()) || !values.add(value)) {
                throw new StructDefValidationException("Duplicate Enum member name or backing value");
            }
            EnumMemberDefModel resolvedMember = new EnumMemberDefModel(member.getName(), (int) value);
            resolved.add(resolvedMember);
            next = value + 1;
        }
        members = resolved;
    }

    public boolean contains(String name) {
        return members.stream().anyMatch(member -> member.getName().equals(name));
    }

    public int backingValueOf(String name) {
        long next = 0;
        for (EnumMemberDefModel member : members) {
            long value = member.getBackingValue() == null ? next : member.getBackingValue();
            // Avoid INT overflow.
            if (member.getName().equals(name)) {
                return Math.toIntExact(value);
            }
            next = value + 1;
        }
        throw new IllegalArgumentException("Unknown Enum member: " + name);
    }
}
