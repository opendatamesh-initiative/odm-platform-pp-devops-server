package org.opendatamesh.platform.pp.devops.activity.services.usecases.cancel;

import com.fasterxml.jackson.databind.JsonNode;
import org.opendatamesh.platform.pp.devops.activity.entities.Activity;
import org.opendatamesh.platform.pp.devops.activity.entities.ExecutionStatus;
import org.opendatamesh.platform.pp.devops.activity.entities.Task;
import org.opendatamesh.platform.pp.devops.activity.entities.TaskLog;
import org.opendatamesh.platform.pp.devops.exceptions.BadRequestException;
import org.opendatamesh.platform.pp.devops.exceptions.InternalException;
import org.opendatamesh.platform.pp.devops.exceptions.NotFoundException;
import org.opendatamesh.platform.pp.devops.executor.ExecutionMode;
import org.opendatamesh.platform.pp.devops.executor.ExecutorRunStatus;
import org.opendatamesh.platform.pp.devops.utils.usecases.TransactionalOutboundPort;
import org.opendatamesh.platform.pp.devops.utils.usecases.UseCase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.StringUtils;

import java.sql.Timestamp;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Cancels every pending task. A running full-control task is asked to stop on its executor.
 * A running instrumented task is left running and is not sent to an executor.
 * When any running task is instrumented, this cancel does not call Advance Activity.
 * Record Task Status does, and this class only reads until the activity is terminal.
 * When every running task is full control, a task that has already left running may advance the activity,
 * and the wait still advances an open activity that has no running task.
 * A running full-control task that no DevOps instance follows any more (its follow lease has expired: after a
 * restart, or after its follower stopped on an error) is closed by the cancel itself, with the reason in its logs;
 * so is a running task whose executor is no longer declared.
 */
class CancelActivity implements UseCase {

    private static final Logger logger = LoggerFactory.getLogger(CancelActivity.class);

    // Task log messages written by the cancel. They are read by users: no implementation details.
    private static final String CANCELED_BY_USER = "The task was canceled by the user.";
    private static final String RESULT_UNKNOWN = "The task was canceled by the user. Its final result could not be retrieved.";
    private static final String ALREADY_FINISHED = "The task had already finished when it was canceled.";

    private static final Duration PROVIDER_RUN_ID_DEADLINE = Duration.ofSeconds(300);

    private final CancelActivityCommand command;
    private final CancelActivityPresenter presenter;
    private final CancelActivityPersistenceOutboundPort persistencePort;
    private final CancelActivityAdvanceActivityOutboundPort advancePort;
    private final CancelActivityExecutorOutboundPort executorPort;
    private final CancelActivityPollingOutboundPort pollingPort;
    private final TransactionalOutboundPort transactionalPort;

    CancelActivity(CancelActivityCommand command,
                   CancelActivityPresenter presenter,
                   CancelActivityPersistenceOutboundPort persistencePort,
                   CancelActivityAdvanceActivityOutboundPort advancePort,
                   CancelActivityExecutorOutboundPort executorPort,
                   CancelActivityPollingOutboundPort pollingPort,
                   TransactionalOutboundPort transactionalPort) {
        this.command = command;
        this.presenter = presenter;
        this.persistencePort = persistencePort;
        this.advancePort = advancePort;
        this.executorPort = executorPort;
        this.pollingPort = pollingPort;
        this.transactionalPort = transactionalPort;
    }

    @Override
    public void execute() {
        validateCommand();
        List<String> runningTaskUuids = transactionalPort.doInTransactionWithResults(
                ignored -> cancelTasksThatHaveNotStarted(), null);
        if (runningTaskUuids.isEmpty()) {
            closeAndPresent();
            return;
        }
        List<ClassifiedRunningTask> runningTasks = classifyRunningTasks(runningTaskUuids);
        CancelClose close = runningTasks.stream().anyMatch(task -> task.kind() == RunningTaskKind.INSTRUMENTED)
                ? CancelClose.RECORD_TASK_STATUS_CLOSES
                : CancelClose.CANCEL_MAY_ADVANCE;
        for (ClassifiedRunningTask task : runningTasks) {
            stopRunningTask(task, close);
        }
        waitUntilActivityIsTerminal(close);
    }

    private void validateCommand() {
        if (command == null || !StringUtils.hasText(command.activityUuid())) {
            throw new BadRequestException("Activity UUID is required");
        }
    }

    private List<String> cancelTasksThatHaveNotStarted() {
        Activity activity = persistencePort.findForUpdate(command.activityUuid());
        refuseWhenAlreadyTerminated(activity);
        Timestamp finishedAt = now();
        List<String> runningTaskUuids = new ArrayList<>();
        for (Task task : tasksInSortOrder(activity)) {
            if (task.getStatus() == ExecutionStatus.PENDING) {
                task.setStatus(ExecutionStatus.CANCELED);
                task.setFinishedAt(finishedAt);
            } else if (task.getStatus() == ExecutionStatus.RUNNING) {
                runningTaskUuids.add(task.getUuid());
            }
        }
        persistencePort.save(activity);
        return runningTaskUuids;
    }

    private void refuseWhenAlreadyTerminated(Activity activity) {
        if (isTerminal(activity.getStatus())) {
            throw new BadRequestException(
                    "Activity " + activity.getUuid() + " has already terminated with status " + activity.getStatus()
            );
        }
    }

    private void closeAndPresent() {
        advancePort.advanceActivity(command.activityUuid());
        presenter.presentCancelCompleted(loadActivity(command.activityUuid()));
    }

    private List<ClassifiedRunningTask> classifyRunningTasks(List<String> taskUuids) {
        List<ClassifiedRunningTask> classified = new ArrayList<>();
        for (String taskUuid : taskUuids) {
            TaskSnapshot task = readTask(taskUuid);
            ExecutionMode mode = executorPort.findExecutionMode(task.executorName());
            RunningTaskKind kind = mode == ExecutionMode.INSTRUMENTED ? RunningTaskKind.INSTRUMENTED
                    : mode == ExecutionMode.FULL_CONTROL ? RunningTaskKind.FULL_CONTROL
                    : RunningTaskKind.UNDECLARED_EXECUTOR;
            classified.add(new ClassifiedRunningTask(taskUuid, kind));
        }
        return classified;
    }

    private void stopRunningTask(ClassifiedRunningTask task, CancelClose close) {
        switch (task.kind()) {
            case INSTRUMENTED -> leaveInstrumentedTaskRunning();
            case FULL_CONTROL -> stopFullControlTask(task.taskUuid(), close);
            case UNDECLARED_EXECUTOR -> closeUnfollowedTask(task.taskUuid(), ExecutionStatus.FAILED, RESULT_UNKNOWN,
                    "its executor is no longer declared, so the run could not be asked to stop");
        }
    }

    private void leaveInstrumentedTaskRunning() {
        // The task stays RUNNING. This cancel does not open an executor client and does not advance.
    }

    /**
     * Asks the executor to stop the run. When no instance holds the task's follow lease any more (after a restart,
     * or after its follower stopped on an error), nobody else will record how it ended, so the cancel closes it.
     */
    private void stopFullControlTask(String taskUuid, CancelClose close) {
        // Execute Task takes the follow lease in the same transaction that makes the task RUNNING, so a RUNNING task
        // without a valid lease has nobody left to store its provider run id: waiting for it would only delay the close.
        TaskSnapshot snapshot = readTask(taskUuid);
        boolean followed = snapshot.isFollowed();
        TaskSnapshot task = followed ? waitForProviderRunId(taskUuid) : snapshot;
        if (task.status() != ExecutionStatus.RUNNING) {
            if (close == CancelClose.CANCEL_MAY_ADVANCE && !isTerminal(loadActivity(command.activityUuid()).getStatus())) {
                advancePort.advanceActivity(command.activityUuid());
            }
            return;
        }
        if (!StringUtils.hasText(task.providerRunId())) {
            if (followed) {
                throw new InternalException("Activity " + command.activityUuid() + " running task could not be canceled");
            }
            closeUnfollowedTask(taskUuid, ExecutionStatus.FAILED, RESULT_UNKNOWN,
                    "it was RUNNING without a provider run id and nobody was following it");
            return;
        }
        CancelRunResult result = executorPort.cancelRun(task.asTask(command.activityUuid()));
        if (followed) {
            if (result == CancelRunResult.UNREACHABLE) {
                throw new InternalException("Activity " + command.activityUuid() + " running task could not be canceled");
            }
            return;
        }
        // Nobody follows the run, so a failed stop cannot be retried by anyone either. The usual cause is a
        // DevOps restart: the executor secrets were held in memory and the executor now refuses the call.
        if (result == CancelRunResult.UNREACHABLE) {
            closeUnfollowedTask(taskUuid, ExecutionStatus.FAILED, RESULT_UNKNOWN, "nobody was following run "
                    + task.providerRunId() + " and executor " + task.executorName() + " could not be asked to stop it"
                    + " (after a restart the executor secrets are lost); the run may still be going on");
            return;
        }
        if (result == CancelRunResult.POSTED) {
            closeUnfollowedTask(taskUuid, ExecutionStatus.CANCELED, CANCELED_BY_USER, "executor "
                    + task.executorName() + " accepted to stop run " + task.providerRunId() + ", which nobody was following");
        } else {
            closeEndedUnfollowedTask(task);
        }
    }

    /** Records how the run really ended when the executor can still tell, FAILED with the reason otherwise. */
    private void closeEndedUnfollowedTask(TaskSnapshot task) {
        ExecutionStatus status = executorPort.readRunStatus(task.asTask(command.activityUuid()))
                .map(CancelActivity::toTerminalStatus)
                .orElse(null);
        if (status != null) {
            closeUnfollowedTask(task.taskUuid(), status, ALREADY_FINISHED, "run " + task.providerRunId()
                    + " had already ended with " + status + " while nobody was following it");
            return;
        }
        closeUnfollowedTask(task.taskUuid(), ExecutionStatus.FAILED, RESULT_UNKNOWN, "run " + task.providerRunId()
                + " had already ended while nobody was following it, and its status could not be read");
    }

    private static ExecutionStatus toTerminalStatus(ExecutorRunStatus runStatus) {
        return switch (runStatus) {
            case SUCCEEDED -> ExecutionStatus.SUCCEEDED;
            case FAILED -> ExecutionStatus.FAILED;
            case CANCELED -> ExecutionStatus.CANCELED;
            case RUNNING -> null;
        };
    }

    /**
     * Closes a task nobody else will record. The user reads {@code userMessage} in the task logs; the
     * technical reason stays in the service log, for whoever operates DevOps.
     */
    private void closeUnfollowedTask(String taskUuid, ExecutionStatus status, String userMessage, String technicalReason) {
        logger.warn("Cancel of activity {} closes task {} as {}: {}", command.activityUuid(), taskUuid, status,
                technicalReason);
        String reason = userMessage;
        transactionalPort.doInTransaction(() -> {
            Activity activity = persistencePort.findForUpdate(command.activityUuid());
            Task task = findTask(activity, taskUuid);
            if (task.getStatus() != ExecutionStatus.RUNNING) {
                return;
            }
            Timestamp finishedAt = now();
            TaskLog log = new TaskLog();
            log.setContent(reason);
            log.setGeneratedAt(finishedAt);
            log.setTask(task);
            if (task.getLogs() == null) {
                task.setLogs(new ArrayList<>());
            }
            task.getLogs().add(log);
            task.setStatus(status);
            task.setFinishedAt(finishedAt);
            persistencePort.save(activity);
        });
    }

    private TaskSnapshot waitForProviderRunId(String taskUuid) {
        long deadline = System.nanoTime() + PROVIDER_RUN_ID_DEADLINE.toNanos();
        TaskSnapshot task = readTask(taskUuid);
        while (task.status() == ExecutionStatus.RUNNING
                && !StringUtils.hasText(task.providerRunId())
                && System.nanoTime() < deadline) {
            pollingPort.waitOneSecond();
            task = readTask(taskUuid);
        }
        return task;
    }

    private void waitUntilActivityIsTerminal(CancelClose close) {
        int max = pollingPort.maxStatusReads();
        for (int read = 1; read <= max; read++) {
            Activity activity = loadActivity(command.activityUuid());
            if (isTerminal(activity.getStatus())) {
                presenter.presentCancelCompleted(activity);
                return;
            }
            if (close == CancelClose.CANCEL_MAY_ADVANCE && !anyTaskRunning(activity) && isOpen(activity.getStatus())) {
                advancePort.advanceActivity(command.activityUuid());
                activity = loadActivity(command.activityUuid());
                if (isTerminal(activity.getStatus())) {
                    presenter.presentCancelCompleted(activity);
                    return;
                }
            }
            if (read < max) {
                pollingPort.waitOnePollInterval();
            }
        }
        throw new InternalException("Activity " + command.activityUuid() + " did not reach a terminal status");
    }

    /** A committed, detached copy: read-committed, so these reads never abort Execute Task's serializable writes. */
    private Activity loadActivity(String activityUuid) {
        return transactionalPort.doInReadCommittedTransaction(persistencePort::findDetached, activityUuid);
    }

    private TaskSnapshot readTask(String taskUuid) {
        Activity activity = loadActivity(command.activityUuid());
        Task task = findTask(activity, taskUuid);
        return new TaskSnapshot(task.getUuid(), task.getExecutorName(), task.getExecutorParameters(),
                task.getProviderRunId(), task.getStatus(), task.getFollowLeaseUntil());
    }

    private Task findTask(Activity activity, String taskUuid) {
        if (activity.getTasks() != null) {
            for (Task task : activity.getTasks()) {
                if (taskUuid.equals(task.getUuid())) {
                    return task;
                }
            }
        }
        throw new NotFoundException("Task " + taskUuid + " not found in activity " + activity.getUuid());
    }

    private List<Task> tasksInSortOrder(Activity activity) {
        List<Task> tasks = new ArrayList<>();
        if (activity.getTasks() != null) {
            tasks.addAll(activity.getTasks());
        }
        tasks.sort(Comparator.comparing(Task::getSortOrder, Comparator.nullsLast(Comparator.naturalOrder())));
        return tasks;
    }

    private static boolean anyTaskRunning(Activity activity) {
        if (activity.getTasks() == null) {
            return false;
        }
        return activity.getTasks().stream().anyMatch(task -> task.getStatus() == ExecutionStatus.RUNNING);
    }

    private static boolean isTerminal(ExecutionStatus status) {
        return status == ExecutionStatus.SUCCEEDED
                || status == ExecutionStatus.FAILED
                || status == ExecutionStatus.CANCELED;
    }

    private static boolean isOpen(ExecutionStatus status) {
        return status == ExecutionStatus.PENDING || status == ExecutionStatus.RUNNING;
    }

    private static Timestamp now() {
        return new Timestamp(System.currentTimeMillis());
    }

    private enum RunningTaskKind {
        INSTRUMENTED,
        FULL_CONTROL,
        UNDECLARED_EXECUTOR
    }

    private enum CancelClose {
        RECORD_TASK_STATUS_CLOSES,
        CANCEL_MAY_ADVANCE
    }

    private record ClassifiedRunningTask(String taskUuid, RunningTaskKind kind) {
    }

    private record TaskSnapshot(String taskUuid, String executorName, JsonNode executorParameters,
                                String providerRunId, ExecutionStatus status, Timestamp followLeaseUntil) {

        /** A DevOps instance (this one or another) holds a valid lease: it will record how the run ends. */
        private boolean isFollowed() {
            return followLeaseUntil != null && followLeaseUntil.getTime() > System.currentTimeMillis();
        }

        private Task asTask(String activityUuid) {
            Activity activity = new Activity();
            activity.setUuid(activityUuid);
            Task task = new Task();
            task.setUuid(taskUuid);
            task.setExecutorName(executorName);
            task.setExecutorParameters(executorParameters);
            task.setProviderRunId(providerRunId);
            task.setStatus(status);
            task.setActivity(activity);
            return task;
        }
    }
}
