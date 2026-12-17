package io.littlehorse.common.model.getable.core.wfrun.subnoderun;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.google.protobuf.InvalidProtocolBufferException;
import io.littlehorse.TestUtil;
import io.littlehorse.common.LHConstants;
import io.littlehorse.common.model.CountedTagModel;
import io.littlehorse.common.model.LHTimer;
import io.littlehorse.common.model.getable.core.taskrun.TaskRunModel;
import io.littlehorse.common.proto.Command;
import io.littlehorse.sdk.common.proto.CountTaskRunRequest;
import io.littlehorse.sdk.common.proto.TaskStatus;
import io.littlehorse.sdk.common.proto.WfRun;
import io.littlehorse.server.AbstractWorkflowExecutionTest;
import io.littlehorse.server.monitoring.metrics.CommandProcessorMetrics;
import io.littlehorse.server.streams.ServerTopology;
import io.littlehorse.server.streams.lhinternalscan.count.CountTaskRunRequestModel;
import io.littlehorse.server.streams.stores.ReadOnlyTenantScopedStore;
import io.littlehorse.server.streams.topology.core.processors.TimerCommandProcessor;
import io.littlehorse.server.streams.util.AsyncWaiters;
import io.littlehorse.server.streams.util.HeadersUtil;
import io.littlehorse.server.streams.util.MetadataCache;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.apache.kafka.streams.processor.api.Record;
import org.junit.jupiter.api.TestTemplate;

public class CountedTagAggregationTest extends AbstractWorkflowExecutionTest {

    @TestTemplate
    void countsTasksOnlyOnceOnTheFirstFlush() throws InvalidProtocolBufferException {
        seedMetadata(TestUtil.taskDef("shared-task"));
        startWorkflow(thread -> thread.execute("shared-task"), Map.of());

        assertThat(flushScheduledTaskCount()).isEqualTo(1);
        assertThat(flushScheduledTaskCount()).isEqualTo(1);
    }

    @TestTemplate
    void countsScheduledTasksWhenATimerSchedulesBetweenAClaimAndTheCountFlush() throws InvalidProtocolBufferException {
        seedMetadata(TestUtil.taskDef("shared-task"));
        // Complete startup replay before exercising the normal count-flush cycle.
        assertThat(flushScheduledTaskCount()).isZero();

        WfRun immediate = startWorkflow(thread -> thread.execute("shared-task"), Map.of());
        WfRun delayed = startWorkflow(
                thread -> {
                    thread.sleepSeconds(1);
                    thread.execute("shared-task");
                },
                Map.of());
        ForwardedCommand wakeDelayedWorkflow = forwardedCommands().getFirst();
        assertThat(wakeDelayedWorkflow.command().hasSleepNodeMatured()).isTrue();

        List<Long> counts = new ArrayList<>();
        counts.add(flushScheduledTaskCount());

        assertThat(claimTask(currentTask(immediate)).hasResult()).isTrue();
        // Deliver the sleep through the timer processor, sharing the regular processor's store.
        TimerCommandProcessor timerProcessor = new TimerCommandProcessor(
                config,
                server,
                new MetadataCache(),
                taskQueueManager,
                new AsyncWaiters(),
                mock(CommandProcessorMetrics.class));
        timerProcessor.init(streamsContext);
        try {
            timerProcessor.process(new Record<>(
                    wakeDelayedWorkflow.partitionKey(),
                    wakeDelayedWorkflow.command(),
                    commandTime.toEpochMilli(),
                    HeadersUtil.metadataHeadersFor(tenantId, principalId)));
        } finally {
            timerProcessor.close();
        }

        TaskRunModel delayedTask = currentTask(delayed);
        assertThat(delayedTask.getStatus()).isEqualTo(TaskStatus.TASK_SCHEDULED);
        counts.add(flushScheduledTaskCount());

        assertThat(claimTask(delayedTask).hasResult()).isTrue();
        counts.add(flushScheduledTaskCount());

        assertThat(counts)
                .as("scheduled task counts after scheduling A, claiming A and scheduling B, then claiming B")
                .containsExactly(1L, 1L, 0L);
    }

    private long flushScheduledTaskCount() throws InvalidProtocolBufferException {
        int firstForward = streamsContext.forwarded().size();
        streamsContext.scheduledPunctuators().getFirst().getPunctuator().punctuate(commandTime.toEpochMilli());
        commandTime = commandTime.plus(LHConstants.PARTITION_METRICS_PUNCTUATOR_INTERVAL);

        // Apply only count updates emitted by this flush, as the repartition topic would.
        var updates = List.copyOf(streamsContext
                .forwarded()
                .subList(firstForward, streamsContext.forwarded().size()));
        for (var update : updates) {
            if (update.record().value().getPayload() instanceof LHTimer timer) {
                Command command = Command.parseFrom(timer.getPayload());
                if (command.hasUpdateCountedTag()) {
                    processWithoutResponse(
                            update.record().key(),
                            payload -> payload.setUpdateCountedTag(command.getUpdateCountedTag()));
                }
            }
        }

        CountTaskRunRequestModel request = new CountTaskRunRequestModel();
        request.initFrom(
                CountTaskRunRequest.newBuilder()
                        .setTaskDefName("shared-task")
                        .setStatus(TaskStatus.TASK_SCHEDULED)
                        .build(),
                readContext());
        ReadOnlyTenantScopedStore store = ReadOnlyTenantScopedStore.newInstance(
                streamsContext.getStateStore(ServerTopology.CORE_STORE), tenantId, readContext());
        CountedTagModel count = store.get(request.internalCount().getPartitionKey(), CountedTagModel.class);
        return count == null ? 0 : count.getCount();
    }
}
