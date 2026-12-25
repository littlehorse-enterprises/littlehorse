package io.littlehorse.common.model.getable.core.wfrun;

import com.google.protobuf.Message;
import io.grpc.Status;
import io.littlehorse.common.LHConstants;
import io.littlehorse.common.LHSerializable;
import io.littlehorse.common.exceptions.LHApiException;
import io.littlehorse.common.exceptions.LHValidationException;
import io.littlehorse.common.exceptions.MissingThreadRunException;
import io.littlehorse.common.exceptions.ThreadRunRescueFailedException;
import io.littlehorse.common.exceptions.UnRescuableThreadRunException;
import io.littlehorse.common.model.AbstractGetable;
import io.littlehorse.common.model.CoreGetable;
import io.littlehorse.common.model.CoreOutputTopicGetable;
import io.littlehorse.common.model.LHTimer;
import io.littlehorse.common.model.corecommand.CommandModel;
import io.littlehorse.common.model.corecommand.subcommand.ExternalEventTimeoutModel;
import io.littlehorse.common.model.corecommand.subcommand.InternalDeleteWfRunRequestModel;
import io.littlehorse.common.model.corecommand.subcommand.ResumeWfRunRequestModel;
import io.littlehorse.common.model.corecommand.subcommand.SleepNodeMaturedModel;
import io.littlehorse.common.model.corecommand.subcommand.StopWfRunRequestModel;
import io.littlehorse.common.model.getable.core.externalevent.ExternalEventModel;
import io.littlehorse.common.model.getable.core.noderun.NodeFailureException;
import io.littlehorse.common.model.getable.core.noderun.NodeRunModel;
import io.littlehorse.common.model.getable.core.variable.VariableValueModel;
import io.littlehorse.common.model.getable.core.wfrun.failure.FailureBeingHandledModel;
import io.littlehorse.common.model.getable.core.wfrun.failure.FailureModel;
import io.littlehorse.common.model.getable.core.wfrun.failure.PendingFailureHandlerModel;
import io.littlehorse.common.model.getable.core.wfrun.haltreason.ManualHaltModel;
import io.littlehorse.common.model.getable.global.migrations.MigrationVarsModel;
import io.littlehorse.common.model.getable.global.migrations.WorkflowMigrationPlanModel;
import io.littlehorse.common.model.getable.global.wfspec.WfSpecModel;
import io.littlehorse.common.model.getable.global.wfspec.WorkflowRetentionPolicyModel;
import io.littlehorse.common.model.getable.global.wfspec.thread.ThreadSpecModel;
import io.littlehorse.common.model.getable.objectId.InactiveThreadRunIdModel;
import io.littlehorse.common.model.getable.objectId.InlineWfSpecIdModel;
import io.littlehorse.common.model.getable.objectId.WfRunIdModel;
import io.littlehorse.common.model.getable.objectId.WfSpecIdModel;
import io.littlehorse.common.model.getable.objectId.WorkflowMigrationPlanIdModel;
import io.littlehorse.common.model.metadatacommand.OutputTopicConfigModel;
import io.littlehorse.common.proto.TagStorageType;
import io.littlehorse.common.util.LHUtil;
import io.littlehorse.sdk.common.proto.LHErrorType;
import io.littlehorse.sdk.common.proto.LHStatus;
import io.littlehorse.sdk.common.proto.MigrationVars;
import io.littlehorse.sdk.common.proto.NodeRun.NodeTypeCase;
import io.littlehorse.sdk.common.proto.OutputTopicConfig.OutputTopicRecordingLevel;
import io.littlehorse.sdk.common.proto.PendingFailureHandler;
import io.littlehorse.sdk.common.proto.PendingInterrupt;
import io.littlehorse.sdk.common.proto.ThreadHaltReason.ReasonCase;
import io.littlehorse.sdk.common.proto.ThreadRun;
import io.littlehorse.sdk.common.proto.ThreadType;
import io.littlehorse.sdk.common.proto.WfRun;
import io.littlehorse.sdk.common.proto.WfSpecId;
import io.littlehorse.server.streams.storeinternals.GetableIndex;
import io.littlehorse.server.streams.storeinternals.GetableManager;
import io.littlehorse.server.streams.storeinternals.ReadOnlyGetableManager;
import io.littlehorse.server.streams.storeinternals.ReadOnlyMetadataManager;
import io.littlehorse.server.streams.storeinternals.index.IndexedField;
import io.littlehorse.server.streams.topology.core.CoreProcessorContext;
import io.littlehorse.server.streams.topology.core.ExecutionContext;
import io.littlehorse.server.streams.topology.core.GetableUpdates;
import io.littlehorse.server.streams.topology.core.RequestExecutionContext;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.tuple.Pair;

@Slf4j
@Setter
@Getter
public class WfRunModel extends CoreGetable<WfRun> implements CoreOutputTopicGetable<WfRun> {

    private static final int NEAR_MAX_THREAD_RUNS_THRESHOLD_PERCENT = 90;

    private WfRunIdModel id;
    private WfSpecIdModel wfSpecId;
    private InlineWfSpecModel inlineWfSpec;
    private boolean inline;
    private List<WfSpecIdModel> oldWfSpecVersions = new ArrayList<>();

    // TODO: Iterate over all threadruns, archived included
    private int greatestThreadRunNumber;

    private int totalThreadRunNumber;

    public LHStatus status;

    public Date startTime;
    public Date endTime;

    // Using this directly is dangerous; better to use `WfRunModel#getThreadRun()`.
    @Getter(AccessLevel.NONE)
    private List<ThreadRunModel> threadRunsUseMeCarefully = new ArrayList<>();

    public List<PendingInterruptModel> pendingInterrupts = new ArrayList<>();
    public List<PendingFailureHandlerModel> pendingFailures = new ArrayList<>();
    private ParentTriggerReferenceModel parentTrigger;
    private ExecutionContext executionContext;
    private WorkflowMigrationPlanIdModel workflowMigrationPlanId;
    private Map<String, MigrationVarsModel> migrationVarsByThread = new HashMap<>();
    private LinkedList<Integer> threadRunQueue = new LinkedList<>();

    // Not in proto
    private int numAdvancesInThisCommand = 0;

    public WfRunModel() {}

    public WfRunModel(CoreProcessorContext processorContext) {
        this.executionContext = processorContext;
    }

    public void setWfSpecId(WfSpecIdModel wfSpecId) {
        if (!Objects.equals(this.wfSpecId, wfSpecId)) this.wfSpec = null;
        this.wfSpecId = wfSpecId;
        if (wfSpecId != null) {
            this.inlineWfSpec = null;
            this.inline = false;
        }
    }

    public void setInlineWfSpec(InlineWfSpecModel inlineWfSpec) {
        this.inlineWfSpec = inlineWfSpec;
        if (inlineWfSpec != null) {
            this.wfSpecId = null;
            this.inline = false;
            this.wfSpec = null;
        }
    }

    public void setInline(boolean inline) {
        this.inline = inline;
        this.wfSpec = null;
        if (inline) {
            this.wfSpecId = null;
            this.inlineWfSpec = null;
        }
    }

    public boolean isInline() {
        return inline || inlineWfSpec != null;
    }

    public Date getCreatedAt() {
        return startTime;
    }

    // K -> V
    @Override
    public List<GetableIndex<? extends AbstractGetable<?>>> getIndexConfigurations() {
        List<GetableIndex<? extends AbstractGetable<?>>> indexes = new ArrayList<>();
        if (wfSpecId != null) {
            indexes.addAll(List.of(
                    new GetableIndex<>(
                            List.of(Pair.of("wfSpecName", GetableIndex.ValueType.SINGLE)),
                            Optional.of(TagStorageType.LOCAL)),
                    new GetableIndex<>(
                            List.of(
                                    Pair.of("wfSpecName", GetableIndex.ValueType.SINGLE),
                                    Pair.of("status", GetableIndex.ValueType.SINGLE)),
                            Optional.of(TagStorageType.LOCAL)),
                    new GetableIndex<>(
                            List.of(Pair.of("wfSpecId", GetableIndex.ValueType.SINGLE)),
                            Optional.of(TagStorageType.LOCAL)),
                    new GetableIndex<>(
                            List.of(Pair.of("majorVersion", GetableIndex.ValueType.SINGLE)),
                            Optional.of(TagStorageType.LOCAL)),
                    new GetableIndex<>(
                            List.of(
                                    Pair.of("majorVersion", GetableIndex.ValueType.SINGLE),
                                    Pair.of("status", GetableIndex.ValueType.SINGLE)),
                            Optional.of(TagStorageType.LOCAL)),
                    new GetableIndex<>(
                            List.of(
                                    Pair.of("wfSpecId", GetableIndex.ValueType.SINGLE),
                                    Pair.of("status", GetableIndex.ValueType.SINGLE)),
                            Optional.of(TagStorageType.LOCAL))));
        }

        if (id != null && id.getParentWfRunId() != null) {
            indexes.add(new GetableIndex<>(
                    List.of(Pair.of("parentWfRunId", GetableIndex.ValueType.SINGLE)),
                    Optional.of(TagStorageType.LOCAL)));
            if (wfSpecId != null)
                indexes.add(new GetableIndex<>(
                        List.of(
                                Pair.of("wfSpecName", GetableIndex.ValueType.SINGLE),
                                Pair.of("parentWfRunId", GetableIndex.ValueType.SINGLE)),
                        Optional.of(TagStorageType.LOCAL)));
            indexes.add(new GetableIndex<>(
                    List.of(
                            Pair.of("status", GetableIndex.ValueType.SINGLE),
                            Pair.of("parentWfRunId", GetableIndex.ValueType.SINGLE)),
                    Optional.of(TagStorageType.LOCAL)));
            if (wfSpecId != null)
                indexes.add(new GetableIndex<>(
                        List.of(
                                Pair.of("wfSpecName", GetableIndex.ValueType.SINGLE),
                                Pair.of("status", GetableIndex.ValueType.SINGLE),
                                Pair.of("parentWfRunId", GetableIndex.ValueType.SINGLE)),
                        Optional.of(TagStorageType.LOCAL)));
        }

        return indexes;
    }

    @Override
    public List<IndexedField> getIndexValues(String key, Optional<TagStorageType> tagStorageType) {
        switch (key) {
            case "wfSpecName" -> {
                return List.of(new IndexedField(key, this.getWfSpecName(), tagStorageType.get()));
            }
            case "status" -> {
                return List.of(new IndexedField(key, this.getStatus().toString(), tagStorageType.get()));
            }
            case "majorVersion" -> {
                return List.of(new IndexedField(
                        key,
                        wfSpecId.getName() + "/" + LHUtil.toLHDbVersionFormat(wfSpecId.getMajorVersion()),
                        TagStorageType.LOCAL));
            }
            case "wfSpecId" -> {
                return List.of(new IndexedField(key, wfSpecId.toString(), TagStorageType.LOCAL));
            }
            case "parentWfRunId" -> {
                if (id.getParentWfRunId() != null) {
                    return List.of(new IndexedField(key, id.getParentWfRunId().toString(), tagStorageType.get()));
                }
            }
        }
        log.warn("Tried to get value for unknown index field {}", key);
        return List.of();
    }

    public WfSpecModel getWfSpec() {
        if (wfSpec == null) {
            if (inline) {
                ReadOnlyGetableManager manager = executionContext.support(CoreProcessorContext.class)
                        ? executionContext
                                .castOnSupport(CoreProcessorContext.class)
                                .getableManager()
                        : executionContext
                                .castOnSupport(RequestExecutionContext.class)
                                .getableManager();
                InlineWfSpecModel definition = manager.get(new InlineWfSpecIdModel(id));
                if (definition == null) throw new IllegalStateException("Missing inline definition for WfRun " + id);
                wfSpec = definition.asWfSpecModel();
            } else {
                wfSpec = inlineWfSpec == null
                        ? executionContext.service().getWfSpec(wfSpecId)
                        : inlineWfSpec.asWfSpecModel();
            }
        }
        return wfSpec;
    }

    public void setWfSpec(WfSpecModel spec) {
        this.wfSpec = spec;
    }

    public ThreadRunIterator getThreadRunIterator() {
        GetableManager getableManager =
                this.executionContext.castOnSupport(CoreProcessorContext.class).getableManager();
        return new ThreadRunIterator(this, threadRunsUseMeCarefully, greatestThreadRunNumber, getableManager);
    }

    public ThreadRunModel getThreadRun(int threadRunNumber) {
        if (threadRunNumber < 0) return null;

        ThreadRunModel localThreadRun = threadRunsUseMeCarefully.stream()
                .filter(thread -> thread.getNumber() == threadRunNumber)
                .findFirst()
                .orElse(null);

        if (localThreadRun != null) return localThreadRun;

        GetableManager getableManager =
                this.executionContext.castOnSupport(CoreProcessorContext.class).getableManager();

        // Pull up ThreadRun from GetableManager
        InactiveThreadRunModel potentialThreadRun =
                getableManager.get(new InactiveThreadRunIdModel(id, threadRunNumber));

        if (potentialThreadRun != null) {
            ThreadRunModel archivedThread = potentialThreadRun.getThreadRun();
            archivedThread.wfRun = this;
            return archivedThread;
        }

        return null;
    }

    @Override
    public void initFrom(Message p, ExecutionContext context) {
        WfRun proto = (WfRun) p;
        wfSpec = null;
        wfSpecId = null;
        inlineWfSpec = null;
        inline = false;
        id = LHSerializable.fromProto(proto.getId(), WfRunIdModel.class, context);
        switch (proto.getWfSpecSourceCase()) {
            case WF_SPEC_ID -> wfSpecId = LHSerializable.fromProto(proto.getWfSpecId(), WfSpecIdModel.class, context);
            case IS_INLINE -> {
                if (!proto.getIsInline()) {
                    throw new IllegalArgumentException("Inline workflow source flag must be true");
                }
                inline = true;
            }
            case WFSPECSOURCE_NOT_SET -> throw new IllegalArgumentException("WfRun has no workflow definition source");
        }
        status = proto.getStatus();
        startTime = LHUtil.fromProtoTs(proto.getStartTime());

        if (proto.hasEndTime()) {
            endTime = LHUtil.fromProtoTs(proto.getEndTime());
        }

        for (ThreadRun trpb : proto.getThreadRunsList()) {
            ThreadRunModel thr = ThreadRunModel.fromProto(trpb, context);
            thr.wfRun = this;
            threadRunsUseMeCarefully.add(thr);
        }
        for (PendingInterrupt pipb : proto.getPendingInterruptsList()) {
            pendingInterrupts.add(PendingInterruptModel.fromProto(pipb, context));
        }
        for (PendingFailureHandler pfhpb : proto.getPendingFailuresList()) {
            pendingFailures.add(PendingFailureHandlerModel.fromProto(pfhpb, context));
        }

        for (WfSpecId oldWfSpecId : proto.getOldWfSpecVersionsList()) {
            oldWfSpecVersions.add(LHSerializable.fromProto(oldWfSpecId, WfSpecIdModel.class, context));
        }
        if (proto.hasParentTrigger()) {
            parentTrigger = ParentTriggerReferenceModel.fromProto(proto.getParentTrigger(), context);
        }
        if (proto.hasWorkflowMigrationPlanId()) {
            workflowMigrationPlanId = LHSerializable.fromProto(
                    proto.getWorkflowMigrationPlanId(), WorkflowMigrationPlanIdModel.class, context);
        }
        migrationVarsByThread = new HashMap<>();
        for (Map.Entry<String, MigrationVars> entry :
                proto.getMigrationVariablesMap().entrySet()) {
            migrationVarsByThread.put(
                    entry.getKey(), LHSerializable.fromProto(entry.getValue(), MigrationVarsModel.class, context));
        }
        for (Integer threadRunNumber : proto.getThreadRunQueueList()) {
            threadRunQueue.add(threadRunNumber);
        }
        this.executionContext = context;
        this.greatestThreadRunNumber = proto.getGreatestThreadrunNumber();
    }

    @Override
    public boolean shouldProduceToOutputTopic(
            WfRun previousValue,
            ReadOnlyMetadataManager metadataManager,
            ReadOnlyGetableManager getableManager,
            OutputTopicConfigModel config) {
        if (config.getDefaultRecordingLevel() == OutputTopicRecordingLevel.NO_ENTITY_EVENTS) {
            return false;
        }

        return previousValue == null || previousValue.getStatus() != this.status;
    }

    @Override
    public WfRunIdModel getObjectId() {
        return id;
    }

    /*
     * Returns true if this WfRun is currently running. Due to the inheritance
     * structure of threads, we can determine this by simply checking if the
     * entrypoint thread is running.
     */
    public boolean isRunning() {
        return getThreadRun(0).isRunning();
    }

    @Override
    public WfRun.Builder toProto() {
        WfRun.Builder out =
                WfRun.newBuilder().setId(id.toProto()).setStatus(status).setStartTime(LHUtil.fromDate(startTime));

        if (wfSpecId != null && !isInline()) {
            out.setWfSpecId(wfSpecId.toProto());
        } else if (inline && wfSpecId == null && inlineWfSpec == null) {
            out.setIsInline(true);
        } else {
            throw new IllegalStateException("WfRun must have exactly one workflow definition source");
        }

        out.setGreatestThreadrunNumber(greatestThreadRunNumber);

        if (endTime != null) {
            out.setEndTime(LHUtil.fromDate(endTime));
        }

        for (ThreadRunModel threadRunModel : threadRunsUseMeCarefully) {
            out.addThreadRuns(threadRunModel.toProto());
        }

        for (PendingInterruptModel pi : pendingInterrupts) {
            out.addPendingInterrupts(pi.toProto());
        }

        for (PendingFailureHandlerModel pfh : pendingFailures) {
            out.addPendingFailures(pfh.toProto());
        }
        for (WfSpecIdModel oldWfSpec : oldWfSpecVersions) {
            out.addOldWfSpecVersions(oldWfSpec.toProto());
        }
        if (parentTrigger != null) {
            out.setParentTrigger(parentTrigger.toProto());
        }
        if (workflowMigrationPlanId != null) {
            out.setWorkflowMigrationPlanId(workflowMigrationPlanId.toProto().build());
        }
        for (Map.Entry<String, MigrationVarsModel> entry : migrationVarsByThread.entrySet()) {
            out.putMigrationVariables(entry.getKey(), entry.getValue().toProto().build());
        }
        for (Integer threadRunNumber : threadRunQueue) {
            out.addThreadRunQueue(threadRunNumber);
        }

        return out;
    }

    public Class<WfRun> getProtoBaseClass() {
        return WfRun.class;
    }

    // Below is used by scheduler

    private WfSpecModel wfSpec;

    public ThreadRunModel startThread(
            String threadName,
            Date start,
            Integer parentThreadId,
            Map<String, VariableValueModel> variables,
            ThreadType type)
            throws NodeFailureException {
        CoreProcessorContext processorContext = executionContext.castOnSupport(CoreProcessorContext.class);
        ThreadSpecModel tspec = getWfSpec().getThreadSpecs().get(threadName);
        if (tspec == null) {
            throw new RuntimeException("Invalid thread name, should be impossible");
        }

        int activeThreadRuns = executionContext.serverConfig().getActiveThreadRunsPerWfRun();
        boolean addThreadRunToQueue = (parentThreadId != null) && (threadRunsUseMeCarefully.size() >= activeThreadRuns);

        ThreadRunModel newThread = new ThreadRunModel(processorContext);
        newThread.parentThreadId = parentThreadId;
        newThread.setWfSpecId(wfSpecId);

        if (parentThreadId == null) {
            // then this is the entrypoint.
            this.greatestThreadRunNumber = 0;
            newThread.number = 0;
        } else {
            this.greatestThreadRunNumber++;
            newThread.number = this.greatestThreadRunNumber;

            ThreadRunModel parent = getThreadRun(parentThreadId);
            parent.getChildThreadIds().add(newThread.getNumber());
        }

        newThread.threadSpecName = threadName;
        newThread.currentNodePosition = -1; // this gets bumped when we start the thread

        newThread.wfRun = this;
        newThread.type = type;
        if (addThreadRunToQueue) {
            newThread.setStatus(LHStatus.STARTING);
            newThread.setStartTime(start);
            QueuedThreadRunInfoModel queuedThreadInfo = new QueuedThreadRunInfoModel(variables);
            InactiveThreadRunModel inactiveThreadRun = new InactiveThreadRunModel(newThread, queuedThreadInfo);
            threadRunQueue.add(newThread.number);
            processorContext.getableManager().put(inactiveThreadRun);
            return newThread;
        }
        threadRunsUseMeCarefully.add(newThread);

        newThread.createVariablesAndStart(variables);
        return newThread;
    }

    public ThreadRunModel startQueuedThreadRun(ThreadRunModel queuedThreadRun, Map<String, VariableValueModel> vars) {
        threadRunsUseMeCarefully.add(queuedThreadRun);
        queuedThreadRun.createVariablesAndStart(vars);
        return queuedThreadRun;
    }

    public String getWfSpecName() {
        return wfSpecId == null ? null : wfSpecId.getName();
    }

    public LHStatus getStatus() {
        return status;
    }

    private boolean startXnHandlersAndInterrupts(Date time) {
        boolean somethingChanged = false;
        somethingChanged = startInterrupts(time) || somethingChanged;
        somethingChanged = startXnHandlers(time) || somethingChanged;
        return somethingChanged;
    }

    private boolean startInterrupts(Date time) {
        CoreProcessorContext processorContext = executionContext.castOnSupport(CoreProcessorContext.class);
        boolean somethingChanged = false;

        // Current server behavior is that only one ThreadRun may be interrupted at a single time. This will be
        // configurable in the `WfSpec` in the future.

        List<PendingInterruptModel> interruptsToLaunchNow = new ArrayList<>();
        Set<Integer> threadsToInterruptNow = new HashSet<>();

        for (int i = pendingInterrupts.size() - 1; i >= 0; i--) {
            PendingInterruptModel pi = pendingInterrupts.get(i);
            ThreadRunModel toInterrupt = getThreadRun(pi.interruptedThreadId);

            if (!threadsToInterruptNow.contains(pi.interruptedThreadId)) {
                if (toInterrupt.maybeFinishHaltingProcess()) {
                    threadsToInterruptNow.add(pi.interruptedThreadId);
                    somethingChanged = true;
                    interruptsToLaunchNow.add(0, pi);
                    pendingInterrupts.remove(i);
                }
            }
        }

        for (PendingInterruptModel pi : interruptsToLaunchNow) {
            ThreadRunModel toInterrupt = getThreadRun(pi.interruptedThreadId);
            Map<String, VariableValueModel> vars;

            ThreadSpecModel iSpec = getWfSpec().getThreadSpecs().get(pi.handlerSpecName);
            if (iSpec.variableDefs.size() > 0) {
                vars = new HashMap<>();
                ExternalEventModel event = processorContext.getableManager().get(pi.externalEventId);
                vars.put(LHConstants.EXT_EVT_HANDLER_VAR, event.getContent());
            } else {
                vars = new HashMap<>();
            }
            ThreadRunModel interruptor;
            try {
                interruptor = startThread(pi.handlerSpecName, time, pi.interruptedThreadId, vars, ThreadType.INTERRUPT);
            } catch (NodeFailureException exn) {
                putFailureOnThreadRun(toInterrupt, exn.getFailure(), time, processorContext);
                continue;
            }
            interruptor.setInterruptTriggerId(pi.externalEventId);

            if (interruptor.status == LHStatus.ERROR) {
                putFailureOnThreadRun(
                        toInterrupt,
                        new FailureModel(
                                "Failed launching interrupt thread with id: " + interruptor.number,
                                LHConstants.CHILD_FAILURE),
                        time,
                        processorContext);
            } else {
                toInterrupt.acknowledgeInterruptStarted(pi, interruptor.number);
            }
        }

        return somethingChanged;
    }

    private boolean startXnHandlers(Date time) {
        boolean somethingChanged = false;

        for (int i = pendingFailures.size() - 1; i >= 0; i--) {
            PendingFailureHandlerModel pfh = pendingFailures.get(i);
            ThreadRunModel failedThr = getThreadRun(pfh.failedThreadRun);

            if (!failedThr.maybeFinishHaltingProcess()) {
                continue;
            }
            somethingChanged = true;
            pendingFailures.remove(i);
            Map<String, VariableValueModel> vars = new HashMap<>();

            ThreadSpecModel iSpec = getWfSpec().getThreadSpecs().get(pfh.handlerSpecName);
            if (iSpec.variableDefs.size() > 0) {
                FailureModel failure =
                        failedThr.getCurrentNodeRun().getLatestFailure().get();
                vars.put(LHConstants.EXT_EVT_HANDLER_VAR, failure.content);
            }

            ThreadRunModel fh;
            try {
                fh = startThread(pfh.handlerSpecName, time, pfh.failedThreadRun, vars, ThreadType.FAILURE_HANDLER);
            } catch (NodeFailureException exn) {
                putFailureOnThreadRun(
                        failedThr, exn.getFailure(), time, executionContext.castOnSupport(CoreProcessorContext.class));
                continue;
            }

            failedThr.getCurrentNodeRun().getFailureHandlerIds().add(fh.number);

            fh.failureBeingHandled = new FailureBeingHandledModel();
            fh.failureBeingHandled.setFailureNumber(
                    failedThr.getCurrentNodeRun().getFailures().size() - 1);
            fh.failureBeingHandled.setNodeRunPosition(failedThr.currentNodePosition);
            fh.failureBeingHandled.setThreadRunNumber(pfh.failedThreadRun);

            failedThr.getCurrentNodeRun().getLatestFailure().get().setFailureHandlerThreadRunId(fh.getNumber());

            if (fh.status == LHStatus.ERROR) {
                putFailureOnThreadRun(
                        failedThr,
                        new FailureModel(
                                "Failed launching exception handler thread with id: " + fh.number,
                                LHConstants.CHILD_FAILURE),
                        time,
                        executionContext.castOnSupport(CoreProcessorContext.class));
            } else {
                failedThr.acknowledgeXnHandlerStarted(pfh, fh.number);
            }
        }

        return somethingChanged;
    }

    private void putFailureOnThreadRun(
            ThreadRunModel threadToFail, FailureModel failure, Date time, CoreProcessorContext processorContext) {
        NodeRunModel nodeRun = threadToFail.getCurrentNodeRun();
        nodeRun.getFailures().add(failure);
        threadToFail.setStatus(failure.getStatus());
        threadToFail.setErrorMessage(failure.getMessage());
        nodeRun.maybeHalt(processorContext);
    }

    public void advance(Date time) {
        boolean statusChanged = true;
        // We repeatedly advance each thread until we have a run wherein the entire
        // WfRun is static, meaning that there are no more advances that can be made
        // without another Command coming in.
        while (statusChanged) {
            if (shouldForceArchiveCompletedThreadRuns()) {
                archiveCompletedThreadRuns(true);
            }

            if (++numAdvancesInThisCommand > LHConstants.MAX_STACK_FRAMES_PER_COMMAND) {
                putFailureOnThreadRun(
                        getThreadRun(0),
                        new FailureModel(
                                "Your WfSpec had a tight loop and exceeded the maximum iterations in one command.",
                                LHErrorType.INTERNAL_ERROR.toString()),
                        time,
                        null);
                transitionTo(LHStatus.ERROR);
                break;
            }

            if (this.threadRunsUseMeCarefully.size()
                    > this.executionContext.serverConfig().getActiveThreadRunsPerWfRun()) {
                putFailureOnThreadRun(
                        getThreadRun(0),
                        new FailureModel(
                                String.format(
                                        "WfRun would have %d ThreadRuns, exceeding the maximum number of ThreadRuns "
                                                + "per WfRun: %d. Reduce the number of spawned ThreadRuns or increase "
                                                + "LHS_X_ACTIVE_THREAD_RUNS_PER_WF_RUN.",
                                        this.threadRunsUseMeCarefully.size(),
                                        this.executionContext.serverConfig().getActiveThreadRunsPerWfRun()),
                                LHErrorType.INTERNAL_ERROR.toString()),
                        time,
                        null);
                transitionTo(LHStatus.ERROR);
                break;
            }

            statusChanged = maybeDequeThreadRun();
            statusChanged = startXnHandlersAndInterrupts(time) || statusChanged;
            // for (int i = threadRunsUseMeCarefully.size() - 1; i >= 0; i--) {
            for (int i = 0; i < threadRunsUseMeCarefully.size(); i++) {
                ThreadRunModel thread = threadRunsUseMeCarefully.get(i);
                if (workflowMigrationPlanId != null && thread.isMigrating(workflowMigrationPlanId)) {
                    statusChanged = thread.advance(time, workflowMigrationPlanId) || statusChanged;
                } else {
                    statusChanged = thread.advance(time, null) || statusChanged;
                }
            }

            if (workflowMigrationPlanId != null) {
                maybeDoneMigration();
            }
        }

        archiveCompletedThreadRuns(false);
    }

    // Migration is complete once no live ThreadRun is still operating on the old WfSpec. We cannot
    // key off the plan's threadMigrations: a threadSpec that has no migration plan can still spawn a
    // child thread whose threadSpec does, so the plan must stay active as long as any live thread is
    // on the old spec. Clearing earlier would strand such threads (and any children they spawn) on
    // the old spec forever.
    private void maybeDoneMigration() {
        if (workflowMigrationPlanId == null) {
            return;
        }

        WorkflowMigrationPlanModel workflowMigrationPlan =
                executionContext.metadataManager().get(workflowMigrationPlanId);
        if (workflowMigrationPlan == null) {
            return;
        }

        WfSpecIdModel oldWfSpecId = workflowMigrationPlan.getOldWfSpecId();

        ThreadRunIterator iterator = getThreadRunIterator();
        while (iterator.hasNext()) {
            ThreadRunModel threadRun = iterator.next();

            // Terminated threads will never advance again, so they can never migrate.
            if (threadRun.isTerminated()) {
                continue;
            }

            // A live thread still on the old spec can still reach a migration node, so the
            // migration is not complete yet.
            if (oldWfSpecId.equals(threadRun.getWfSpecId())) {
                return;
            }
        }

        workflowMigrationPlanId = null;
        migrationVarsByThread.clear();
    }

    private boolean maybeDequeThreadRun() {
        if (isTerminated() || threadRunQueue.isEmpty()) return false;

        boolean threadRunActivated = false;
        int activeThreadRunsPerWfRun = this.executionContext.serverConfig().getActiveThreadRunsPerWfRun();
        int numberOfThreadRunsInMem = threadRunsUseMeCarefully.size();
        GetableManager getableManager =
                this.executionContext.castOnSupport(CoreProcessorContext.class).getableManager();
        if (numberOfThreadRunsInMem >= activeThreadRunsPerWfRun) return false;

        List<Integer> deferred = new ArrayList<>();
        while (activeThreadRunsPerWfRun > numberOfThreadRunsInMem && !threadRunQueue.isEmpty()) {
            int threadRunNumber = threadRunQueue.removeFirst();
            InactiveThreadRunIdModel inactiveThreadRunId = new InactiveThreadRunIdModel(this.id, threadRunNumber);
            InactiveThreadRunModel inactiveThreadRun = getableManager.get(inactiveThreadRunId);
            if (inactiveThreadRun == null || inactiveThreadRun.getQueued() == null) {
                throw new LHApiException(
                        Status.INTERNAL,
                        "Queued ThreadRun " + threadRunNumber + " is missing its InactiveThreadRun/queued info");
            }
            ThreadRunModel queuedThreadRun = inactiveThreadRun.getThreadRun();
            queuedThreadRun.setWfRun(this);
            resolveQueuedThreadRunHaltReasons(queuedThreadRun);
            if (!queuedThreadRun.getHaltReasons().isEmpty()) {
                deferred.add(threadRunNumber);
                continue;
            }

            startQueuedThreadRun(queuedThreadRun, inactiveThreadRun.getQueued().getInputVars());
            threadRunActivated = true;
            getableManager.delete(inactiveThreadRunId);

            numberOfThreadRunsInMem = threadRunsUseMeCarefully.size();
        }
        threadRunQueue.addAll(0, deferred);
        return threadRunActivated;
    }

    private boolean resolveQueuedThreadRunHaltReasons(ThreadRunModel threadRun) {
        boolean reasonRemoved = threadRun.getHaltReasons().removeIf(reason -> switch (reason.getType()) {
            case PARENT_HALTED, INTERRUPTED, HANDLING_FAILURE -> reason.isResolved();
            default -> false;
        });
        if (reasonRemoved && threadRun.getHaltReasons().isEmpty()) {
            threadRun.setStatus(LHStatus.STARTING);
        }
        return reasonRemoved;
    }

    private boolean shouldForceArchiveCompletedThreadRuns() {
        int threshold = (this.executionContext.serverConfig().getActiveThreadRunsPerWfRun()
                        * NEAR_MAX_THREAD_RUNS_THRESHOLD_PERCENT)
                / 100;
        return this.threadRunsUseMeCarefully.size() >= threshold;
    }

    /**
     * Returns the number of active ThreadRuns held by this WfRun.
     */
    public int getActiveThreadRunCount() {
        return this.threadRunsUseMeCarefully.size();
    }

    private void archiveCompletedThreadRuns(boolean forceArchiveCompletedThreads) {
        Iterator<ThreadRunModel> threadRunIterator = threadRunsUseMeCarefully.iterator();
        GetableManager getableManager =
                this.executionContext.castOnSupport(CoreProcessorContext.class).getableManager();

        while (threadRunIterator.hasNext()) {
            ThreadRunModel threadRun = threadRunIterator.next();

            if (threadRun.getType() == ThreadType.ENTRYPOINT) continue;

            switch (threadRun.getStatus()) {
                case COMPLETED:
                    boolean shouldArchive = forceArchiveCompletedThreads;
                    if (!shouldArchive && threadRun.getThreadSpec().getRetentionPolicy() != null) {
                        shouldArchive =
                                threadRun.getThreadSpec().getRetentionPolicy().shouldGcThreadRun(threadRun);
                    }
                    if (shouldArchive) {
                        threadRunIterator.remove();
                        InactiveThreadRunModel inactiveThreadRunModel = new InactiveThreadRunModel(threadRun);
                        getableManager.put(inactiveThreadRunModel);
                    }
                    break;
                case ERROR:
                case EXCEPTION:
                case HALTED:
                case HALTING:
                case RUNNING:
                case STARTING:
                case UNRECOGNIZED:
                default:
                    break;
            }
        }
    }

    public void processExtEvtTimeout(ExternalEventTimeoutModel timeout) {
        CoreProcessorContext processorContext = executionContext.castOnSupport(CoreProcessorContext.class);
        ThreadRunModel handler = getThreadRun(timeout.getNodeRunId().getThreadRunNumber());
        handler.processExtEvtTimeout(timeout);
        advance(processorContext.currentCommand().getTime());
    }

    public void processExternalEvent(ExternalEventModel event) {
        // TODO LH-303: maybe if the event has a `threadRunNumber` and
        // `nodeRunPosition` set, it should do some validation here?
        for (ThreadRunModel thread : threadRunsUseMeCarefully) {
            thread.processExternalEvent(event);
        }
        advance(event.getCreatedAt());
    }

    public void processStopRequest(StopWfRunRequestModel req) {
        if (req.threadRunNumber > getGreatestThreadRunNumber() || req.threadRunNumber < 0) {
            throw new LHApiException(Status.INVALID_ARGUMENT, "Tried to stop a non-existent thread id.");
        }

        ThreadRunModel thread = getThreadRun(req.threadRunNumber);
        ThreadHaltReasonModel haltReason = new ThreadHaltReasonModel();
        haltReason.type = ReasonCase.MANUAL_HALT;
        haltReason.manualHalt = new ManualHaltModel();
        stop(thread, haltReason);
    }

    public void stop(ThreadRunModel thread, ThreadHaltReasonModel threadHaltReason) {
        // need to see if thread already is halted. If so, don't double halt it.
        for (ThreadHaltReasonModel reason : thread.haltReasons) {
            if (reason.type == ReasonCase.MANUAL_HALT) {
                return;
            }
        }
        thread.halt(threadHaltReason);
        this.advance(new Date()); // Seems like a good idea, why not?
    }

    public void rescueThreadRun(int threadRunNumber, boolean skipCurrentNode, CoreProcessorContext ctx)
            throws MissingThreadRunException, UnRescuableThreadRunException, ThreadRunRescueFailedException {
        validateCanRescueThreadRun(threadRunNumber, ctx);
        ThreadRunModel toRescue = getThreadRun(threadRunNumber);
        toRescue.rescue(skipCurrentNode, ctx);

        // If this WfRun is itself a child and we rescued its entrypoint, re-open the
        // parent WAIT_FOR_CHILD_WF node when the failure is still unhandled.
        if (threadRunNumber == 0 && parentTrigger != null && parentTrigger.getWaitingNodeRun() != null) {
            WfRunModel parentWfRun = ctx.getableManager().get(id.getParentWfRunId());
            parentWfRun.rescueThreadRun(parentTrigger.getWaitingNodeRun().getThreadRunNumber(), false, ctx);
        }
    }

    private void validateCanRescueThreadRun(int threadRunNumber, CoreProcessorContext ctx)
            throws MissingThreadRunException, UnRescuableThreadRunException {
        // Some validations
        if (threadRunNumber > getGreatestThreadRunNumber() || threadRunNumber < 0) {
            throw new MissingThreadRunException("Tried to rescue a non-existent thread id.");
        }

        ThreadRunModel toRescue = getThreadRun(threadRunNumber);
        if (toRescue == null) {
            throw new UnRescuableThreadRunException("Specified ThreadRun has been garbage-collected.");
        }
        if (toRescue.getStatus() != LHStatus.ERROR) {
            throw new UnRescuableThreadRunException(
                    "Specified ThreadRun has status %s, not ERROR".formatted(toRescue.getStatus()));
        }

        NodeRunModel failedNode = toRescue.getCurrentNodeRun();
        if (failedNode.getFailures().isEmpty()) {
            throw new IllegalStateException(
                    "This is a LH Bug: A ThreadRun can only fail if there is a Failure on its current NodeRun");
        }

        // Now we need to validate that the actual ERROR hasn't been handled by some exception handler somewhere.
        ThreadRunModel child = toRescue;
        while (child.getParent() != null) {
            ThreadRunModel parent = child.getParent();
            if (parent.handledFailedChildren.contains(child.getNumber())) {
                throw new UnRescuableThreadRunException(
                        "Parent of specified ThreadRun has already handled the failure");
            }
            child = parent;
        }

        // For child workflows, disallow rescue if parent has already handled this child failure.
        if (threadRunNumber == 0 && parentTrigger != null && parentTrigger.getWaitingNodeRun() != null) {
            NodeRunModel waitingNR = ctx.getableManager().get(parentTrigger.getWaitingNodeRun());
            if (waitingNR != null) {
                Optional<FailureModel> parentFailure = waitingNR.getLatestFailure();
                if (parentFailure.isPresent() && parentFailure.get().isProperlyHandled()) {
                    throw new UnRescuableThreadRunException("Parent WfRun has already handled the child failure");
                }
            }
        }
    }

    public void processResumeRequest(ResumeWfRunRequestModel req) {
        if (req.threadRunNumber > getGreatestThreadRunNumber() || req.threadRunNumber < 0) {
            throw new LHApiException(Status.INVALID_ARGUMENT, "Tried to resume a non-existent thread id.");
        }
        ThreadRunModel thread = getThreadRun(req.threadRunNumber);

        for (int i = thread.haltReasons.size() - 1; i >= 0; i--) {
            ThreadHaltReasonModel thr = thread.haltReasons.get(i);
            if (thr.type == ReasonCase.MANUAL_HALT) {
                thread.haltReasons.remove(i);
            }
        }
        if (threadRunQueue.contains(req.threadRunNumber)) {
            if (thread.haltReasons.isEmpty()) {
                thread.setStatus(LHStatus.STARTING);
            }
        }
        this.advance(new Date());
    }

    public void processSleepNodeMatured(SleepNodeMaturedModel req, Date time) throws LHValidationException {
        int threadRunNumber = req.getNodeRunId().getThreadRunNumber();
        int nodeRunPosition = req.getNodeRunId().getPosition();
        ThreadRunModel thread = getThreadRun(threadRunNumber);

        if (thread == null) {
            throw new LHValidationException(null, "Reference to nonexistent thread.");
        }

        if (nodeRunPosition > thread.currentNodePosition) {
            throw new LHValidationException(null, "Reference to nonexistent nodeRun");
        }

        if (nodeRunPosition != thread.currentNodePosition) {
            // Ignore stale timers for previous nodes.
            return;
        }

        NodeRunModel currentNodeRun = thread.getCurrentNodeRun();
        if (currentNodeRun.getType() == NodeTypeCase.SLEEP) {
            Date expectedTime = currentNodeRun.getSleepNodeRun().getMaturationTime();
            if (expectedTime != null && time.before(expectedTime)) {
                // Ignore outdated timer firing before the updated maturation time.
                return;
            }
        }

        thread.processSleepNodeMatured(req);
        advance(time);
    }

    public void transitionTo(LHStatus status) {
        CoreProcessorContext processorContext = executionContext.castOnSupport(CoreProcessorContext.class);
        LHStatus previousStatus = this.status;
        this.status = status;
        if (wfSpecId != null) {
            GetableUpdates.GetableStatusUpdate statusChanged;
            if (Objects.equals(status, LHStatus.COMPLETED)) {
                statusChanged = GetableUpdates.create(
                        wfSpecId, processorContext.authorization().tenantId(), previousStatus, status);
            } else {
                statusChanged = GetableUpdates.createEndEvent(
                        wfSpecId, processorContext.authorization().tenantId(), previousStatus, status, startTime);
            }
            processorContext.getableUpdates().dispatch(statusChanged);
        }

        WorkflowRetentionPolicyModel retentionPolicy = getWfSpec().getRetentionPolicy();
        if (retentionPolicy != null && isTerminated()) {
            Date terminationTime = retentionPolicy.scheduleTerminationFor(this);

            if (terminationTime != null) {
                LHTimer timer = new LHTimer();
                timer.partitionKey = id.getPartitionKey().get();
                timer.maturationTime = terminationTime;
                InternalDeleteWfRunRequestModel deleteWfRun = new InternalDeleteWfRunRequestModel();
                deleteWfRun.setWfRunId(id);
                deleteWfRun.setRetentionTerminationTime(endTime);

                CommandModel deleteWfRunCmd = new CommandModel();
                deleteWfRunCmd.setSubCommand(deleteWfRun);
                deleteWfRunCmd.time = timer.maturationTime;
                timer.payload = deleteWfRunCmd.toProto().build().toByteArray();
                processorContext.getTaskManager().scheduleTimer(timer);
            }
        }
        if (wfSpecId != null) {
            processorContext.metricsCollector().trackWorkflow(wfSpecId, previousStatus, status, startTime, endTime);
        }
    }

    public boolean isTerminated() {
        switch (status) {
            case COMPLETED:
            case ERROR:
            case EXCEPTION:
                return true;
            case STARTING:
            case RUNNING:
            case HALTED:
            case HALTING:
            case UNRECOGNIZED:
        }
        return false;
    }

    // As a precondition, the status of the calling thread must already be updated
    // to complete.
    public void handleThreadStatus(int threadRunNumber, Date time, LHStatus newStatus) {
        // WfRun Status is determined by the Entrypoint Thread
        if (threadRunNumber == 0) {
            // TODO: In the future, there may be some other lifecycle hooks here, such as forcibly
            // killing (or waiting for) any child threads. To be determined based on threading design.
            if (newStatus == LHStatus.COMPLETED) {
                endTime = time;
                transitionTo(LHStatus.COMPLETED);
                log.debug("Completed WfRun {} at {} ", id, new Date());
            } else if (newStatus == LHStatus.ERROR) {
                endTime = time;
                transitionTo(LHStatus.ERROR);
            } else if (newStatus == LHStatus.EXCEPTION) {
                endTime = time;
                transitionTo(LHStatus.EXCEPTION);
            } else {
                // The WfRun's status must always match the entrypoint ThreadRun.
                transitionTo(newStatus);
            }
        }

        if (endTime != null) {
            // wake up parent if parent exists
            if (id.getParentWfRunId() != null) {
                WfRunModel parent = executionContext
                        .castOnSupport(CoreProcessorContext.class)
                        .getableManager()
                        .get(id.getParentWfRunId());
                if (parent != null) parent.advance(time);
            }
        }

        // ThreadRuns depend on each other, for example Exception Handler Threads or
        // child threads, so we need to signal to the other threads that they might
        // want to wake up. Ding Ding Ding! Get out of bed. XD
        advance(time);
    }
}
