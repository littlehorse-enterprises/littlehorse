package io.littlehorse.server.streams.topology.core.processors;

import io.littlehorse.common.LHServerConfig;
import io.littlehorse.server.LHServer;
import io.littlehorse.server.monitoring.metrics.CommandProcessorMetrics;
import io.littlehorse.server.streams.ServerTopology;
import io.littlehorse.server.streams.storeinternals.ScheduledTaskCounts;
import io.littlehorse.server.streams.taskqueue.TaskQueueManager;
import io.littlehorse.server.streams.topology.core.CommandProcessorOutput;
import io.littlehorse.server.streams.util.AsyncWaiters;
import io.littlehorse.server.streams.util.MetadataCache;
import java.util.Objects;
import org.apache.kafka.streams.processor.api.ProcessorContext;

public class TimerCommandProcessor extends CommandProcessor {
    private final ScheduledTaskCounts counts;

    public TimerCommandProcessor(
            LHServerConfig config,
            LHServer server,
            MetadataCache metadataCache,
            TaskQueueManager globalTaskQueueManager,
            AsyncWaiters asyncWaiters,
            CommandProcessorMetrics metrics) {
        super(config, server, metadataCache, globalTaskQueueManager, asyncWaiters, metrics);
        this.counts = server.scheduledTaskCounts();
    }

    @Override
    public void init(final ProcessorContext<String, CommandProcessorOutput> ctx) {
        this.ctx = ctx;
        this.nativeStore = ctx.getStateStore(ServerTopology.CORE_STORE);
        this.globalStore = ctx.getStateStore(ServerTopology.GLOBAL_METADATA_STORE);
    }

    @Override
    protected ScheduledTaskCounts.Partition scheduledTaskCounts() {
        return Objects.requireNonNull(counts.activePartition(ctx.taskId().partition()));
    }
}
