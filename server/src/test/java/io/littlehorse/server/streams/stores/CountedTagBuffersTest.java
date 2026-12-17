package io.littlehorse.server.streams.stores;

import static org.assertj.core.api.Assertions.assertThat;

import io.littlehorse.common.model.PartitionCountedTagModel;
import io.littlehorse.common.model.getable.objectId.TenantIdModel;
import org.apache.kafka.streams.processor.TaskId;
import org.junit.jupiter.api.Test;

class CountedTagBuffersTest {

    private final CountedTagBuffers buffers = new CountedTagBuffers();
    private final TaskId task = new TaskId(0, 1);

    @Test
    void sharesPendingCountsUntilAllProcessorsClose() {
        var regular = buffers.acquire(task);
        var timer = buffers.acquire(task);
        PartitionCountedTagModel tag = tag();
        tag.decrement();
        regular.put(tag);

        timer.get(tag.getStoreKey()).increment();
        buffers.release(task, timer);

        assertThat(regular.drainAll())
                .extracting(PartitionCountedTagModel::getCount)
                .containsExactly(0L);
        var anotherProcessor = buffers.acquire(task);
        assertThat(anotherProcessor).isSameAs(regular);
        buffers.release(task, anotherProcessor);
        buffers.release(task, regular);
    }

    @Test
    void isolatesTasksWithTheSamePartitionNumber() {
        TaskId otherSubtopology = new TaskId(1, task.partition());
        var first = buffers.acquire(task);
        var second = buffers.acquire(otherSubtopology);
        PartitionCountedTagModel increment = tag();
        increment.increment();
        first.put(increment);
        PartitionCountedTagModel decrement = tag();
        decrement.decrement();
        second.put(decrement);

        assertThat(first.drainAll())
                .extracting(PartitionCountedTagModel::getCount)
                .containsExactly(1L);
        assertThat(second.drainAll())
                .extracting(PartitionCountedTagModel::getCount)
                .containsExactly(-1L);
        buffers.release(task, first);
        buffers.release(otherSubtopology, second);
    }

    @Test
    void startsFreshAfterTheLastProcessorClosesAndIgnoresStaleReleases() {
        var original = buffers.acquire(task);
        original.put(tag());
        buffers.release(task, original);

        var replacement = buffers.acquire(task);
        assertThat(replacement.hasEntries()).isFalse();
        buffers.release(task, original);
        var secondProcessor = buffers.acquire(task);

        assertThat(secondProcessor).isSameAs(replacement);
        buffers.release(task, replacement);
        buffers.release(task, secondProcessor);
    }

    private PartitionCountedTagModel tag() {
        return new PartitionCountedTagModel(new TenantIdModel("tenant"), "shared-task");
    }
}
