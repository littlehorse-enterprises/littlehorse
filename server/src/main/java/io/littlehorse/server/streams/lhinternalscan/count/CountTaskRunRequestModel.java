package io.littlehorse.server.streams.lhinternalscan.count;

import com.google.protobuf.Message;
import io.grpc.Status;
import io.littlehorse.common.LHSerializable;
import io.littlehorse.common.exceptions.LHApiException;
import io.littlehorse.sdk.common.exception.LHSerdeException;
import io.littlehorse.sdk.common.proto.CountTaskRunRequest;
import io.littlehorse.sdk.common.proto.TaskStatus;
import io.littlehorse.server.streams.topology.core.ExecutionContext;

public class CountTaskRunRequestModel extends LHSerializable<CountTaskRunRequest> {

    private String taskDefName;
    private TaskStatus status;

    @Override
    public void initFrom(Message proto, ExecutionContext context) throws LHSerdeException {
        CountTaskRunRequest p = (CountTaskRunRequest) proto;
        taskDefName = p.getTaskDefName();
        status = p.getStatus();
    }

    @Override
    public CountTaskRunRequest.Builder toProto() {
        return CountTaskRunRequest.newBuilder().setTaskDefName(taskDefName).setStatus(status);
    }

    @Override
    public Class<CountTaskRunRequest> getProtoBaseClass() {
        return CountTaskRunRequest.class;
    }

    public String validatedTaskDefName() {
        if (taskDefName == null || taskDefName.isEmpty()) {
            throw new LHApiException(Status.INVALID_ARGUMENT, "taskDefName is required");
        }
        if (status != TaskStatus.TASK_SCHEDULED) {
            throw new LHApiException(
                    Status.INVALID_ARGUMENT, "Only TASK_SCHEDULED status is currently supported for counting TaskRuns");
        }
        return taskDefName;
    }
}
