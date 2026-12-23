package io.littlehorse.common.model.getable.global.wfspec.node.subnode;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import io.littlehorse.common.exceptions.LHVarSubError;
import io.littlehorse.common.model.getable.core.noderun.NodeRunModel;
import io.littlehorse.common.model.getable.core.variable.VariableValueModel;
import io.littlehorse.common.model.getable.core.wfrun.ThreadRunModel;
import io.littlehorse.common.model.getable.core.wfrun.WfRunModel;
import io.littlehorse.common.model.getable.global.wfspec.node.ThreadToWaitForModel;
import io.littlehorse.common.model.getable.global.wfspec.node.ThreadsToWaitForModel;
import io.littlehorse.common.model.getable.global.wfspec.variable.VariableAssignmentModel;
import io.littlehorse.sdk.common.proto.WaitForThreadsNode.ThreadsToWaitForCase;
import java.util.Date;
import org.junit.jupiter.api.Test;

class WaitForThreadsNodeModelTest {

    @Test
    void shouldRejectOverflowingThreadRunNumber() throws LHVarSubError {
        ThreadToWaitForModel target = new ThreadToWaitForModel();
        target.setThreadRunNumber(new VariableAssignmentModel());
        WaitForThreadsNodeModel node = new WaitForThreadsNodeModel();
        node.setType(ThreadsToWaitForCase.THREADS);
        node.setThreads(new ThreadsToWaitForModel());
        node.getThreads().getThreads().add(target);

        NodeRunModel nodeRun = mock(NodeRunModel.class);
        ThreadRunModel thread = mock(ThreadRunModel.class);
        WfRunModel wfRun = mock(WfRunModel.class);
        when(nodeRun.getThreadRun()).thenReturn(thread);
        when(thread.assignVariable(target.getThreadRunNumber())).thenReturn(new VariableValueModel(4_294_967_297L));
        when(thread.getWfRun()).thenReturn(wfRun);
        when(wfRun.getThreadRun(1)).thenReturn(mock(ThreadRunModel.class));

        assertThatThrownBy(() -> node.getThreadsToWaitFor(nodeRun, new Date(), null))
                .isInstanceOf(LHVarSubError.class);
    }
}
