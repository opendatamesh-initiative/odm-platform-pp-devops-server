package org.opendatamesh.platform.pp.devops.activity.services.usecases.cancel;

import org.opendatamesh.platform.pp.devops.activity.entities.Task;
import org.opendatamesh.platform.pp.devops.activity.entities.TaskLog;
import org.opendatamesh.platform.pp.devops.executor.ExecutionMode;
import org.opendatamesh.platform.pp.devops.executor.ExecutorRunStatus;

import java.util.Optional;

interface CancelActivityExecutorOutboundPort {
    ExecutionMode findExecutionMode(String executorName);

    CancelRunResult cancelRun(Task task);

    /**
     * The run status the executor reports for the task. Empty when the executor cannot be read or answers
     * with no status or an unknown one: the cancel wait then keeps reading.
     */
    Optional<ExecutorRunStatus> readRunStatus(Task task);

    /** The run log, read once when the cancel records an ended run. Empty when there is none or it cannot be read. */
    Optional<TaskLog> readRunLog(Task task);
}
