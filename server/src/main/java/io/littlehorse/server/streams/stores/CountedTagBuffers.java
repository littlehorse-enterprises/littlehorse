package io.littlehorse.server.streams.stores;

import io.littlehorse.common.model.PartitionCountedTagModel;
import java.util.HashMap;
import java.util.Map;
import org.apache.kafka.streams.processor.TaskId;

/** Shares one counted-tag buffer until all command processors of a core task have closed. */
public class CountedTagBuffers {

    private final Map<TaskId, Entry> tasks = new HashMap<>();

    public synchronized PartitionLocalBuffer<PartitionCountedTagModel> acquire(TaskId taskId) {
        Entry entry = tasks.computeIfAbsent(taskId, ignored -> new Entry());
        entry.users++;
        return entry.buffer;
    }

    public synchronized void release(TaskId taskId, PartitionLocalBuffer<PartitionCountedTagModel> buffer) {
        Entry entry = tasks.get(taskId);
        if (entry != null && entry.buffer == buffer && --entry.users == 0) {
            tasks.remove(taskId);
        }
    }

    private static class Entry {
        private final PartitionLocalBuffer<PartitionCountedTagModel> buffer = new PartitionLocalBuffer<>();
        private int users;
    }
}
