package org.opendatamesh.platform.pp.devops.activity.services.usecases.cancel;

import org.opendatamesh.platform.pp.devops.activity.entities.Task;
import org.opendatamesh.platform.pp.devops.executor.ExecutionMode;
import org.opendatamesh.platform.pp.devops.executor.ExecutorRunStatus;

import java.util.Optional;

interface CancelActivityExecutorOutboundPort {
    /** The execution mode of a declared executor, or {@code null} when the executor is no longer declared. */
    ExecutionMode findExecutionMode(String executorName);

    /** Whether this DevOps instance is following the run of the task and will record its outcome. */
    boolean isRunFollowed(String taskUuid);

    CancelRunResult cancelRun(Task task);

    /**
     * The run status the executor reports, read once. Empty when it cannot be read (for example without the
     * executor secrets, after a restart) or is not a known status.
     */
    Optional<ExecutorRunStatus> readRunStatus(Task task);
}
