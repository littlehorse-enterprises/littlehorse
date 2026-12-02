package io.littlehorse.common.model.getable.core.wfrun.subnoderun;

import com.google.protobuf.Message;
import io.littlehorse.common.LHConstants;
import io.littlehorse.common.LHSerializable;
import io.littlehorse.common.exceptions.LHVarSubError;
import io.littlehorse.common.exceptions.validation.InvalidExpressionException;
import io.littlehorse.common.exceptions.validation.TypeValidationException;
import io.littlehorse.common.model.getable.CoreObjectId;
import io.littlehorse.common.model.getable.core.noderun.NodeFailureException;
import io.littlehorse.common.model.getable.core.taskrun.TaskRunModel;
import io.littlehorse.common.model.getable.core.usertaskrun.UserTaskRunModel;
import io.littlehorse.common.model.getable.core.usertaskrun.usertaskevent.UserTaskEventModel;
import io.littlehorse.common.model.getable.core.variable.VariableValueModel;
import io.littlehorse.common.model.getable.core.wfrun.SubNodeRun;
import io.littlehorse.common.model.getable.core.wfrun.ThreadRunModel;
import io.littlehorse.common.model.getable.core.wfrun.failure.FailureModel;
import io.littlehorse.common.model.getable.global.formdef.FormDefModel;
import io.littlehorse.common.model.getable.global.formdef.FormDefReferenceModel;
import io.littlehorse.common.model.getable.global.formdef.FormModel;
import io.littlehorse.common.model.getable.global.structdef.StructDefModel;
import io.littlehorse.common.model.getable.global.wfspec.TypeDefinitionModel;
import io.littlehorse.common.model.getable.global.wfspec.node.NodeModel;
import io.littlehorse.common.model.getable.global.wfspec.node.subnode.UserTaskNodeModel;
import io.littlehorse.common.model.getable.global.wfspec.node.subnode.usertasks.UserTaskDefModel;
import io.littlehorse.common.model.getable.global.wfspec.variable.VariableAssignmentModel;
import io.littlehorse.common.model.getable.objectId.CheckpointIdModel;
import io.littlehorse.common.model.getable.objectId.UserTaskRunIdModel;
import io.littlehorse.sdk.common.LHLibUtil;
import io.littlehorse.sdk.common.proto.TaskNode.TaskToExecuteCase;
import io.littlehorse.sdk.common.proto.UserTaskNodeRun;
import io.littlehorse.sdk.common.proto.UserTaskRunStatus;
import io.littlehorse.server.streams.topology.core.CoreProcessorContext;
import io.littlehorse.server.streams.topology.core.ExecutionContext;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class UserTaskNodeRunModel extends SubNodeRun<UserTaskNodeRun> {

    private UserTaskRunIdModel userTaskRunId;
    private ExecutionContext executionContext;
    private CoreProcessorContext processorContext;

    public UserTaskNodeRunModel() {
        // used by lh deserializer
    }

    public UserTaskNodeRunModel(CoreProcessorContext processorContext) {
        this.executionContext = processorContext;
        this.processorContext = processorContext;
    }

    @Override
    public Class<UserTaskNodeRun> getProtoBaseClass() {
        return UserTaskNodeRun.class;
    }

    @Override
    public void initFrom(Message proto, ExecutionContext context) {
        UserTaskNodeRun p = (UserTaskNodeRun) proto;
        if (p.hasUserTaskRunId()) {
            userTaskRunId = LHSerializable.fromProto(p.getUserTaskRunId(), UserTaskRunIdModel.class, context);
        }
        this.executionContext = context;
        this.processorContext = context.castOnSupport(CoreProcessorContext.class);
    }

    @Override
    public UserTaskNodeRun.Builder toProto() {
        UserTaskNodeRun.Builder out = UserTaskNodeRun.newBuilder();

        if (userTaskRunId != null) out.setUserTaskRunId(userTaskRunId.toProto());

        return out;
    }

    @Override
    public boolean checkIfProcessingCompleted(CoreProcessorContext processorContext) throws NodeFailureException {
        UserTaskRunModel utr = processorContext.getableManager().get(userTaskRunId);
        if (utr.getFailureToThrowKenobi() != null) {
            NodeFailureException toThrow = new NodeFailureException(utr.getFailureToThrowKenobi());
            utr.setFailureToThrowKenobi(null);
            throw toThrow;
        }
        return (utr.getStatus() == UserTaskRunStatus.DONE);
    }

    @Override
    public Optional<VariableValueModel> getOutput(CoreProcessorContext processorContext) {
        UserTaskRunModel userTask = processorContext.getableManager().get(userTaskRunId);

        if (userTask.getStatus() != UserTaskRunStatus.DONE) {
            throw new IllegalStateException("Tried to get output of non-DONE user task");
        }

        UserTaskDefModel userTaskDef = processorContext.metadataManager().get(userTask.getUserTaskDefId());
        if (userTaskDef.getResultStructDefId() != null) {
            VariableValueModel outputModel = userTask.getOutput();
            if (outputModel == null) {
                throw new IllegalStateException("Completed Struct-backed UserTaskRun has no output");
            }
            try {
                new TypeDefinitionModel(
                                userTask.getResultStructDefId() != null
                                        ? userTask.getResultStructDefId()
                                        : userTaskDef.getResultStructDefId())
                        .validateCompatibility(outputModel, processorContext.metadataManager());
            } catch (TypeValidationException exn) {
                throw new IllegalStateException("Stored UserTaskRun output is invalid", exn);
            }
            return Optional.of(outputModel);
        }
        if (userTaskDef.getFields().isEmpty()) {
            return Optional.empty();
        }

        Map<String, Object> rawOutput = new HashMap<>();
        for (Map.Entry<String, VariableValueModel> entry : userTask.getResults().entrySet()) {
            rawOutput.put(entry.getKey(), entry.getValue().getVal());
        }
        return Optional.of(VariableValueModel.fromProto(LHLibUtil.objToVarVal(rawOutput), executionContext));
    }

    @Override
    public void arrive(Date time, CoreProcessorContext processorContext) throws NodeFailureException {
        // The UserTaskNode arrive() function should create a UserTaskRun.
        NodeModel node = getNodeRun().getNode();
        UserTaskNodeModel utn = node.getUserTaskNode();

        UserTaskDefModel utd =
                processorContext.service().getUserTaskDef(utn.getUserTaskDefName(), utn.getUserTaskDefVersion());
        if (utd == null) {
            // that means the UserTaskDef was deleted between now and the time that the
            // WfSpec was first created. Yikers!
            throw new NodeFailureException(
                    new FailureModel("Appears that UserTaskDef was deleted!", LHConstants.TASK_ERROR));
        }
        UserTaskRunModel out = new UserTaskRunModel(utd, utn, getNodeRun(), processorContext);
        if (utd.getResultStructDefId() != null) {
            StructDefModel latest = processorContext
                    .service()
                    .getStructDef(utd.getResultStructDefId().getName(), null);
            if (latest == null
                    || latest.getObjectId().getVersion()
                            < utd.getResultStructDefId().getVersion()) {
                throw new NodeFailureException(new FailureModel(
                        "No compatible StructDef found for UserTaskDef " + utd.getObjectId(), LHConstants.TASK_ERROR));
            }
            out.setResultStructDefId(latest.getObjectId());
        }
        if (utd.getFormDef() != null) {
            out.setForm(resolveForm(utd.getFormDef(), utn));
        }
        // Now we create a new UserTaskRun.

        userTaskRunId = out.getObjectId();
        out.onArrival(time);
        processorContext.getableManager().put(out);
    }

    private FormModel resolveForm(FormDefReferenceModel ref, UserTaskNodeModel utn) throws NodeFailureException {
        FormDefModel formDef = processorContext.service().getFormDef(ref);
        if (formDef == null) {
            throw new NodeFailureException(
                    new FailureModel("Appears that FormDef was deleted!", LHConstants.TASK_ERROR));
        }
        Map<String, VariableValueModel> values = new HashMap<>();
        for (Map.Entry<String, VariableAssignmentModel> entry :
                utn.getPlaceholders().entrySet()) {
            try {
                ThreadRunModel thread = getNodeRun().getThreadRun();
                VariableAssignmentModel assignment = entry.getValue();
                // Recheck stored WfSpecs too, including ones registered before masking validation changed.
                boolean masked = assignment.readsMaskedValue(
                                processorContext.metadataManager(),
                                thread.getThreadSpec().getWfSpec(),
                                thread.getThreadSpec().getName())
                        || usesMaskedDynamicTaskOutput(assignment, thread);
                VariableValueModel value =
                        masked ? new VariableValueModel(LHConstants.STRING_MASK) : thread.assignVariable(assignment);
                values.put(entry.getKey(), value);
            } catch (LHVarSubError | InvalidExpressionException exn) {
                throw new NodeFailureException(new FailureModel(
                        "Failed evaluating placeholder %s: %s".formatted(entry.getKey(), exn.getMessage()),
                        LHConstants.VAR_SUB_ERROR));
            }
        }
        return formDef.resolve(values);
    }

    private boolean usesMaskedDynamicTaskOutput(VariableAssignmentModel assignment, ThreadRunModel thread)
            throws LHVarSubError {
        for (String nodeName : assignment.getRequiredNodeNames()) {
            NodeModel sourceNode = thread.getThreadSpec().getNode(nodeName);
            if (sourceNode.getTaskNode() == null
                    || sourceNode.getTaskNode().getTaskToExecuteType() != TaskToExecuteCase.DYNAMIC_TASK) {
                continue;
            }
            TaskRunModel taskRun = processorContext
                    .getableManager()
                    .get(thread.getMostRecentNodeRun(nodeName).getTaskRun().getTaskRunId());
            if (taskRun == null) {
                throw new LHVarSubError(null, "TaskRun for node " + nodeName + " not found");
            }
            // Mask the entire placeholder, including formats and expressions, without changing operand types.
            var attempt = taskRun.getLatestAttempt();
            if (attempt.isMaskedValue()
                    || (attempt.getOutput() != null && attempt.getOutput().containsMaskedFields())) return true;
        }
        return false;
    }

    @Override
    public boolean maybeHalt(CoreProcessorContext processorContext) {
        UserTaskRunModel utr = processorContext.getableManager().get(userTaskRunId);
        utr.cancel();
        return true;
    }

    @Override
    public List<? extends CoreObjectId<?, ?, ?>> getCreatedSubGetableIds(CoreProcessorContext context) {
        if (userTaskRunId == null) return List.of();

        List<CoreObjectId<?, ?, ?>> out = new ArrayList<>();
        out.add(userTaskRunId);

        UserTaskRunModel userTaskRun = context.getableManager().get(userTaskRunId);
        if (userTaskRun == null) return out;

        for (int i = 0; i < userTaskRun.getEvents().size(); i++) {
            UserTaskEventModel event = userTaskRun.getEvents().get(i);
            if (event.getExecuted() != null) {
                TaskRunModel taskRun =
                        context.getableManager().get(event.getExecuted().getTaskRunId());
                if (taskRun != null) {
                    out.add(event.getExecuted().getTaskRunId());
                    for (int j = 0; j < taskRun.getTotalCheckpoints(); j++) {
                        out.add(new CheckpointIdModel(taskRun.getId(), j));
                    }
                }
            }
        }

        return out;
    }
}
