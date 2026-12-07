package io.littlehorse.server;

import io.grpc.Context;
import io.grpc.Status;
import io.littlehorse.common.LHServerConfig;
import io.littlehorse.common.model.getable.core.events.WorkflowEventModel;
import io.littlehorse.common.model.getable.core.taskworkergroup.HostModel;
import io.littlehorse.common.model.getable.objectId.TaskDefIdModel;
import io.littlehorse.common.model.getable.objectId.TaskRunIdModel;
import io.littlehorse.common.model.getable.objectId.TenantIdModel;
import io.littlehorse.sdk.common.proto.LHHostInfo;
import io.littlehorse.server.auth.RequestAuthorizer;
import io.littlehorse.server.auth.internalport.InternalCallCredentials;
import io.littlehorse.server.interceptors.RequestBlocker;
import io.littlehorse.server.listener.ServerListenerConfig;
import io.littlehorse.server.monitoring.HealthService;
import io.littlehorse.server.monitoring.http.NettyStatusServer;
import io.littlehorse.server.monitoring.metrics.CommandProcessorMetrics;
import io.littlehorse.server.quotas.QuotaUsageReporter;
import io.littlehorse.server.quotas.RequestQuotaManager;
import io.littlehorse.server.streams.BackendInternalComms;
import io.littlehorse.server.streams.CommandSender;
import io.littlehorse.server.streams.ServerTopology;
import io.littlehorse.server.streams.ServerTopologyV2;
import io.littlehorse.server.streams.storeinternals.ScheduledTaskCounts;
import io.littlehorse.server.streams.taskqueue.PollTaskRequestObserver;
import io.littlehorse.server.streams.taskqueue.TaskQueueManager;
import io.littlehorse.server.streams.topology.core.CoreStoreProvider;
import io.littlehorse.server.streams.topology.core.RequestExecutionContext;
import io.littlehorse.server.streams.util.AsyncWaiters;
import io.littlehorse.server.streams.util.MetadataCache;
import io.micrometer.core.instrument.binder.grpc.MetricCollectingServerInterceptor;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.streams.KafkaStreams;
import org.apache.kafka.streams.KafkaStreams.CloseOptions;
import org.apache.kafka.streams.Topology;
import org.apache.kafka.streams.errors.StreamsUncaughtExceptionHandler;
import org.apache.kafka.streams.processor.TaskId;
import org.apache.logging.log4j.LogManager;

@Slf4j
public class LHServer {

    private LHServerConfig config;
    private TaskQueueManager taskQueueManager;

    private KafkaStreams coreStreams;
    private KafkaStreams timerStreams;

    private BackendInternalComms internalComms;
    private HealthService healthService;
    private Context.Key<RequestExecutionContext> contextKey = Context.key("executionContextKey");
    private final MetadataCache metadataCache;
    private final CoreStoreProvider coreStoreProvider;
    private final ExecutorService networkThreadpool;
    private final List<LHServerListener> listeners;
    private final CommandSender commandSender;
    private final LHInternalClient lhInternalClient;
    private final AsyncWaiters asyncWaiters = new AsyncWaiters();
    private final RequestBlocker requestBlocker = new RequestBlocker();
    private final RequestQuotaManager requestQuotaManager;
    private final QuotaUsageReporter quotaUsageReporter;
    private final CommandProcessorMetrics commandProcessorMetrics = new CommandProcessorMetrics();
    private final ScheduledTaskCounts scheduledTaskCounts = new ScheduledTaskCounts();

    public ScheduledTaskCounts scheduledTaskCounts() {
        return scheduledTaskCounts;
    }

    private RequestExecutionContext requestContext() {
        return contextKey.get();
    }

    public LHServer(LHServerConfig config) {
        this.metadataCache = new MetadataCache();
        this.config = config;
        this.networkThreadpool = Executors.newVirtualThreadPerTaskExecutor();
        this.taskQueueManager = new TaskQueueManager(this);
        this.lhInternalClient = new LHInternalClient(config.getInternalClientCreds(), this.networkThreadpool);
        // Kafka Streams Setup
        if (config.getLHInstanceId().isPresent()) {
            overrideStreamsProcessId("core");
            if (config.isTimerStreamsEnabled()) {
                overrideStreamsProcessId("timer");
            }
        }
        Topology coreTopology = new ServerTopologyV2(
                config, this, metadataCache, taskQueueManager, asyncWaiters, commandProcessorMetrics);
        this.coreStreams = new KafkaStreams(coreTopology, config.getCoreStreamsConfig());
        coreStreams.setUncaughtExceptionHandler(throwable -> {
            log.error("Uncaught exception for " + throwable.getMessage());
            return StreamsUncaughtExceptionHandler.StreamThreadExceptionResponse.SHUTDOWN_CLIENT;
        });

        if (config.isTimerStreamsEnabled()) {
            this.timerStreams =
                    new KafkaStreams(ServerTopology.initTimerTopology(config), config.getTimerStreamsConfig());
            timerStreams.setUncaughtExceptionHandler(throwable -> {
                log.error("Uncaught exception for " + throwable.getMessage());
                return StreamsUncaughtExceptionHandler.StreamThreadExceptionResponse.SHUTDOWN_CLIENT;
            });
        }

        coreStoreProvider = new CoreStoreProvider(this.coreStreams);
        this.internalComms = new BackendInternalComms(
                config,
                coreStreams,
                timerStreams,
                metadataCache,
                contextKey,
                coreStoreProvider,
                asyncWaiters,
                scheduledTaskCounts);

        // Health Server Setup
        this.healthService = new HealthService(
                new NettyStatusServer(),
                config,
                coreStreams,
                timerStreams,
                taskQueueManager,
                metadataCache,
                internalComms,
                commandProcessorMetrics);
        this.commandSender = new CommandSender(
                internalComms,
                networkThreadpool,
                internalComms.getCommandProducer(),
                internalComms.getTaskClaimProducer(),
                config.getStreamsSessionTimeout(),
                config,
                internalComms.getAsyncWaiters());
        this.quotaUsageReporter = new QuotaUsageReporter(internalComms.getCommandProducer(), config);
        this.requestQuotaManager = new RequestQuotaManager(internalComms, quotaUsageReporter);
        this.listeners = config.getListeners().stream()
                .map(s -> this.createListener(s, networkThreadpool))
                .toList();
    }

    private LHServerListener createListener(ServerListenerConfig listenerConfig, ExecutorService networkThreads) {
        return new LHServerListener(
                listenerConfig,
                taskQueueManager,
                internalComms,
                networkThreads,
                coreStoreProvider,
                metadataCache,
                List.of(
                        new MetricCollectingServerInterceptor(
                                healthService.getMeterRegistry(),
                                counter -> counter,
                                timer -> timer.serviceLevelObjectives(
                                        Duration.ofMillis(5),
                                        Duration.ofMillis(10),
                                        Duration.ofMillis(25),
                                        Duration.ofMillis(50),
                                        Duration.ofMillis(100),
                                        Duration.ofMillis(250),
                                        Duration.ofMillis(500),
                                        Duration.ofSeconds(1),
                                        Duration.ofSeconds(2),
                                        Duration.ofSeconds(5),
                                        Duration.ofSeconds(10),
                                        Duration.ofSeconds(30),
                                        Duration.ofSeconds(60)),
                                Status.Code.OK),
                        new RequestAuthorizer(contextKey, metadataCache, coreStoreProvider, config),
                        listenerConfig.getRequestAuthenticator(),
                        requestBlocker),
                contextKey,
                commandSender,
                requestQuotaManager,
                internalComms.getAsyncWaiters(),
                lhInternalClient);
    }

    public String getInstanceName() {
        return config.getLHInstanceName();
    }

    /**
     * Exposes the IQv1-backed store provider so that per-partition background workers can perform
     * reads off the Kafka Streams thread.
     */
    public CoreStoreProvider getCoreStoreProvider() {
        return coreStoreProvider;
    }

    /*
     * Sends a command to Kafka and simultaneously does a waitForProcessing() internal grpc call
     * that asynchronously waits for the command to be processed. It infers the request context from
     * the GRPC Context.
     */
    public void tryToReturnTaskToClient(TaskRunIdModel taskToClaim, PollTaskRequestObserver client) {
        commandSender.tryToClaimTaskAndReturnToClient(taskToClaim, client);
    }

    public void onTaskScheduled(
            TaskId streamsTaskId, TaskDefIdModel taskDef, TaskRunIdModel scheduledTask, TenantIdModel tenantId) {
        taskQueueManager.onTaskScheduled(streamsTaskId, taskDef, scheduledTask, tenantId);
    }

    public void drainPartitionTaskQueue(TaskId streamsTaskId) {
        taskQueueManager.drainPartition(streamsTaskId);
    }

    private void overrideStreamsProcessId(String topology) {
        String fakeUuid = String.format(
                "%08d-0000-0000-0000-000000000000", config.getLHInstanceId().get());
        String fileContent = String.format("{\"processId\":\"" + fakeUuid + "\"}");

        try {
            Path stateDir = Path.of(config.getStateDirectory());
            Path streamsDir = stateDir.resolve(config.getKafkaGroupId(topology));
            Path streamsMetadataFile = streamsDir.resolve("kafka-streams-process-metadata");
            if (!Files.exists(streamsMetadataFile.getParent())) {
                Files.createDirectories(streamsMetadataFile.getParent());
            }
            try (FileWriter writer = new FileWriter(streamsMetadataFile.toFile())) {
                writer.write(fileContent);
                log.info("Overwrote kafka-streams-process-metadata with content: {}", fileContent);
            }

        } catch (IOException exn) {
            throw new IllegalStateException("Failed overriding Streams Process ID", exn);
        }
    }

    public void start() throws IOException {
        healthService.start();
        coreStreams.start();
        if (timerStreams != null) {
            timerStreams.start();
        }
        internalComms.start();
        quotaUsageReporter.start();
        for (LHServerListener listener : listeners) {
            listener.start();
        }
    }

    public void close() {

        quotaUsageReporter.close();

        CountDownLatch streamLatch = new CountDownLatch(timerStreams != null ? 2 : 1);
        if (timerStreams != null) {
            new Thread(() -> {
                        log.info("Closing timer Kafka Streams");
                        timerStreams.close();
                        streamLatch.countDown();
                        log.info("Done closing timer Kafka Streams");
                    })
                    .start();
        }

        new Thread(() -> {
                    log.info("Closing core Kafka Streams");
                    coreStreams.close(new CloseOptions().leaveGroup(true));
                    streamLatch.countDown();
                    log.info("Done closing core Kafka Streams");
                })
                .start();
        try {
            streamLatch.await();
            log.info("Done shutting down all Kafka Stream threads");
        } catch (InterruptedException exn) {
            throw new IllegalStateException("Failed to shut down Kafka Stream threads", exn);
        }

        CountDownLatch latch = new CountDownLatch(2);

        new Thread(() -> {
                    log.info("Closing internalComms");
                    internalComms.close();
                    latch.countDown();
                    log.info("Done closing internalComms");
                })
                .start();

        new Thread(() -> {
                    log.info("Closing health service");
                    healthService.close();
                    latch.countDown();
                    log.info("Done closing health service");
                })
                .start();
        try {
            latch.await();
            log.info("Done closing internalComms and health service");
        } catch (InterruptedException exn) {
            throw new IllegalStateException("Failed to shut down internalComms and health service", exn);
        }

        for (LHServerListener listener : listeners) {
            log.info("Closing listener {}", listener);
            listener.close();
        }
        log.info("Done closing all listeners");
        LogManager.shutdown();
    }

    public Set<HostModel> getAllInternalHosts() {
        return internalComms.getAllInternalHosts();
    }

    public LHHostInfo getAdvertisedHost(
            HostModel host, String listenerName, InternalCallCredentials internalCredentials) {
        return internalComms.getAdvertisedHost(host, listenerName, internalCredentials);
    }

    public void onEventThrown(Collection<WorkflowEventModel> eventsToThrow, TenantIdModel tenantId) {
        internalComms.onWorkflowEventThrown(eventsToThrow, tenantId);
    }
}
