package io.littlehorse.server.streams.storeinternals;

import com.google.protobuf.InvalidProtocolBufferException;
import io.grpc.Status;
import io.littlehorse.common.Storeable;
import io.littlehorse.common.exceptions.LHApiException;
import io.littlehorse.common.model.getable.core.taskrun.TaskRunModel;
import io.littlehorse.common.model.getable.objectId.TaskRunIdModel;
import io.littlehorse.common.model.getable.objectId.TenantIdModel;
import io.littlehorse.common.proto.GetableClassEnum;
import io.littlehorse.common.proto.StoreableType;
import io.littlehorse.common.proto.StoredGetablePb;
import io.littlehorse.common.util.LHUtil;
import io.littlehorse.sdk.common.proto.TaskRun;
import io.littlehorse.sdk.common.proto.TaskStatus;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.common.serialization.Serde;
import org.apache.kafka.common.serialization.Serdes;
import org.apache.kafka.common.utils.Bytes;
import org.apache.kafka.streams.state.KeyValueStore;
import org.apache.kafka.streams.state.ReadOnlyKeyValueStore;

/** Partition-local scheduled TaskRun counts, rebuilt whenever an active Streams task is initialized. */
@Slf4j
public final class ScheduledTaskCounts {
    // Separate from legacy counted tags, and sorts before any existing core-store keys.
    private static final String PREFIX = "!scheduled-task-counts-v1/";
    private static final String READY = PREFIX + "ready";
    private static final String GETABLE_PREFIX = Storeable.getSubstorePrefix(StoreableType.STORED_GETABLE);
    private static final String TASK_RUN_TYPE = GetableClassEnum.TASK_RUN.getNumber() + "/";
    private static final String GROUPED_PREFIX = GETABLE_PREFIX + Storeable.GROUPED_WF_RUN_PREFIX + "/";
    private static final int BATCH_SIZE = 500;
    private static final long BATCH_BUDGET_NS = Duration.ofMillis(10).toNanos();
    private static final Serde<Long> COUNT_SERDE = Serdes.Long();

    private final Map<Integer, Partition> active = new ConcurrentHashMap<>();

    public Partition assign(int partition) {
        var counts = new Partition(partition);
        active.put(partition, counts);
        log.info("Rebuilding scheduled task counts for core partition {}", partition);
        return counts;
    }

    public Partition activePartition(int partition) {
        return active.get(partition);
    }

    public void revoke(int partition, Partition counts) {
        active.remove(partition, counts);
    }

    public long get(int partition, ReadOnlyKeyValueStore<String, Bytes> store, TenantIdModel tenant, String task) {
        Partition counts = active.get(partition);
        if (counts == null || !counts.generation.equals(store.get(READY))) {
            throw new LHApiException(
                    Status.UNAVAILABLE, "Scheduled task counts are rebuilding on partition " + partition);
        }
        Bytes value = store.get(countKey(tenant.getId(), task));
        if (active.get(partition) != counts || !counts.generation.equals(store.get(READY))) {
            throw new LHApiException(Status.UNAVAILABLE, "Scheduled task counts moved to another partition owner");
        }
        return decodeCount(value);
    }

    private static String countKey(String tenant, String task) {
        return PREFIX + "counts/" + tenant + "/" + task;
    }

    private static void add(KeyValueStore<String, Bytes> store, String key, long delta) {
        long updated = decodeCount(store.get(key)) + delta;
        if (updated == 0) {
            store.delete(key);
        } else {
            store.put(key, Bytes.wrap(COUNT_SERDE.serializer().serialize(null, updated)));
        }
    }

    private static long decodeCount(Bytes value) {
        return value == null ? 0 : COUNT_SERDE.deserializer().deserialize(null, value.get());
    }

    public static final class Partition {
        private final int partition;
        private final Bytes generation = Bytes.wrap(UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8));
        private String cursor;
        private boolean cleared;
        private boolean complete;

        private Partition(int partition) {
            this.partition = partition;
        }

        public boolean rebuild(KeyValueStore<String, Bytes> store) {
            return rebuild(store, BATCH_SIZE);
        }

        boolean rebuild(KeyValueStore<String, Bytes> store, int batchSize) {
            if (complete) return true;
            long deadline = System.nanoTime() + BATCH_BUDGET_NS;
            if (!cleared) {
                store.delete(READY);
                try (var old = store.prefixScan(PREFIX, Serdes.String().serializer())) {
                    for (int i = 0; old.hasNext() && i < batchSize; i++) {
                        store.delete(old.next().key);
                        if (System.nanoTime() >= deadline) return false;
                    }
                    if (old.hasNext()) return false;
                }
                cleared = true;
            }

            // The cursor and all TaskRun writes advance on the same Streams thread.
            try (var entries = store.range(cursor == null ? null : cursor + '\0', null)) {
                for (int i = 0; entries.hasNext() && i < batchSize; i++) {
                    var entry = entries.next();
                    cursor = entry.key;
                    rebuildEntry(store, entry.key, entry.value);
                    if (System.nanoTime() >= deadline) return false;
                }
                if (entries.hasNext()) return false;
            }
            store.put(READY, generation);
            complete = true;
            log.info("Rebuilt scheduled task counts for core partition {}", partition);
            return true;
        }

        private void rebuildEntry(KeyValueStore<String, Bytes> store, String key, Bytes value) {
            int tenantEnd = key.indexOf('/');
            if (tenantEnd < 0) return;
            String tenant = key.substring(0, tenantEnd);
            String subkey = key.substring(tenantEnd + 1);
            if (subkey.startsWith(GETABLE_PREFIX + TASK_RUN_TYPE)) {
                String legacyId = subkey.substring((GETABLE_PREFIX + TASK_RUN_TYPE).length());
                int separator = legacyId.indexOf('/');
                if (separator < 0) throw new IllegalStateException("Invalid legacy TaskRun key: " + key);
                String grouped = tenant + "/" + GROUPED_PREFIX + legacyId.substring(0, separator) + "/" + GETABLE_PREFIX
                        + TASK_RUN_TYPE + legacyId.substring(separator + 1);
                if (store.get(grouped) != null) return;
            } else {
                if (!subkey.startsWith(GROUPED_PREFIX)) return;
                int workflowEnd = subkey.indexOf('/', GROUPED_PREFIX.length());
                if (workflowEnd < 0 || !subkey.startsWith(GETABLE_PREFIX + TASK_RUN_TYPE, workflowEnd + 1)) return;
            }
            try {
                TaskRun task =
                        TaskRun.parseFrom(StoredGetablePb.parseFrom(value.get()).getGetablePayload());
                if (task.getStatus() == TaskStatus.TASK_SCHEDULED) {
                    add(store, countKey(tenant, task.getTaskDefId().getName()), 1);
                }
            } catch (InvalidProtocolBufferException e) {
                throw new IllegalStateException("Cannot rebuild scheduled task counts from " + key, e);
            }
        }

        public void update(
                KeyValueStore<String, Bytes> store,
                TenantIdModel tenant,
                TaskRunIdModel id,
                TaskRun previous,
                TaskRunModel next) {
            if (!cleared) return;
            boolean wasScheduled = previous != null && previous.getStatus() == TaskStatus.TASK_SCHEDULED;
            boolean isScheduled = next != null && next.getStatus() == TaskStatus.TASK_SCHEDULED;
            if (!wasScheduled && !isScheduled) return;
            String key = tenant.getId() + "/" + GETABLE_PREFIX + id.getStoreableKey();
            boolean remove =
                    wasScheduled && (complete || counted(store.get(key) == null ? LHUtil.toLegacyFormat(key) : key));
            boolean insert = isScheduled && counted(key);
            if (remove
                    && insert
                    && previous.getTaskDefId()
                            .getName()
                            .equals(next.getTaskDefId().getName())) return;
            if (remove)
                add(store, countKey(tenant.getId(), previous.getTaskDefId().getName()), -1);
            if (insert) add(store, countKey(tenant.getId(), next.getTaskDefId().getName()), 1);
        }

        private boolean counted(String key) {
            return key != null && (complete || cursor != null && key.compareTo(cursor) <= 0);
        }
    }
}
