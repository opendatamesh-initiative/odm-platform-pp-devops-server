package org.opendatamesh.platform.pp.devops.activity.services.usecases.cancel;

import org.opendatamesh.platform.pp.devops.activity.entities.Task;
import org.opendatamesh.platform.pp.devops.activity.entities.TaskLog;
import org.opendatamesh.platform.pp.devops.client.executor.ExecutorClient;
import org.opendatamesh.platform.pp.devops.client.executor.ExecutorClientFactory;
import org.opendatamesh.platform.pp.devops.client.executor.resources.ExecutorTaskCancelCommandRes;
import org.opendatamesh.platform.pp.devops.client.executor.resources.ExecutorTaskLogsCommandRes;
import org.opendatamesh.platform.pp.devops.client.executor.resources.ExecutorTaskLogsRes;
import org.opendatamesh.platform.pp.devops.client.executor.resources.ExecutorTaskStatusCommandRes;
import org.opendatamesh.platform.pp.devops.client.executor.resources.ExecutorTaskStatusRes;
import org.opendatamesh.platform.pp.devops.exceptions.InternalException;
import org.opendatamesh.platform.pp.devops.exceptions.client.ClientException;
import org.opendatamesh.platform.pp.devops.executor.ExecutionMode;
import org.opendatamesh.platform.pp.devops.executor.ExecutorRunStatus;
import org.opendatamesh.platform.pp.devops.executor.ExecutorServicesProperties;
import org.opendatamesh.platform.pp.devops.rest.v2.resources.activity.TaskMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.StringUtils;

import java.sql.Timestamp;
import java.util.Locale;
import java.util.Optional;

class CancelActivityExecutorOutboundPortImpl implements CancelActivityExecutorOutboundPort {

    private static final Logger logger = LoggerFactory.getLogger(CancelActivityExecutorOutboundPortImpl.class);
    private static final int MAX_CALLS = 3;

    private final ExecutorClientFactory executorClientFactory;
    private final ExecutorServicesProperties executorServicesProperties;
    private final TaskMapper taskMapper;

    CancelActivityExecutorOutboundPortImpl(ExecutorClientFactory executorClientFactory,
                                           ExecutorServicesProperties executorServicesProperties,
                                           TaskMapper taskMapper) {
        this.executorClientFactory = executorClientFactory;
        this.executorServicesProperties = executorServicesProperties;
        this.taskMapper = taskMapper;
    }

    @Override
    public ExecutionMode findExecutionMode(String executorName) {
        return executorServicesProperties.findExecutor(executorName)
                .map(executor -> executor.executionMode())
                .orElseThrow(() -> new InternalException("Executor " + executorName + " is not declared"));
    }

    @Override
    public CancelRunResult cancelRun(Task task) {
        ExecutorClient client = client(task);
        for (int attempt = 1; attempt <= MAX_CALLS; attempt++) {
            try {
                client.cancelTask(cancelCommand(task));
                return CancelRunResult.POSTED;
            } catch (ClientException exception) {
                if (exception.getCode() == 404 || exception.getCode() == 409) {
                    return CancelRunResult.ALREADY_FINISHED;
                }
                logger.warn("Executor cancel failed for task {} on attempt {} with status {}",
                        task.getUuid(), attempt, exception.getCode());
            } catch (RuntimeException ignored) {
                logger.warn("Executor cancel failed for task {} on attempt {}", task.getUuid(), attempt);
            }
        }
        return CancelRunResult.UNREACHABLE;
    }

    @Override
    public Optional<ExecutorRunStatus> readRunStatus(Task task) {
        ExecutorTaskStatusRes status;
        try {
            status = client(task).getTaskStatus(new ExecutorTaskStatusCommandRes(
                    taskMapper.jsonNodeToExecutorParameters(task.getExecutorParameters()),
                    task.getProviderRunId()
            ));
        } catch (RuntimeException readFailed) {
            logger.warn("Executor status read failed for task {} (run {}) during cancel",
                    task.getUuid(), task.getProviderRunId(), readFailed);
            return Optional.empty();
        }
        if (status == null || !StringUtils.hasText(status.getStatus())) {
            return Optional.empty();
        }
        try {
            return Optional.of(ExecutorRunStatus.valueOf(status.getStatus().trim().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException unknown) {
            logger.warn("Executor status {} is not a known run status for task {} during cancel",
                    status.getStatus(), task.getUuid());
            return Optional.empty();
        }
    }

    @Override
    public Optional<TaskLog> readRunLog(Task task) {
        ExecutorTaskLogsRes logs;
        try {
            logs = client(task).getTaskLogs(new ExecutorTaskLogsCommandRes(
                    taskMapper.jsonNodeToExecutorParameters(task.getExecutorParameters()),
                    task.getProviderRunId()
            ));
        } catch (RuntimeException readFailed) {
            logger.warn("Executor log read failed for task {} (run {}) during cancel",
                    task.getUuid(), task.getProviderRunId(), readFailed);
            return Optional.empty();
        }
        if (logs == null || !StringUtils.hasText(logs.getContent())) {
            return Optional.empty();
        }
        TaskLog log = new TaskLog();
        log.setContent(logs.getContent());
        log.setGeneratedAt(logs.getGeneratedAt() == null
                ? new Timestamp(System.currentTimeMillis())
                : new Timestamp(logs.getGeneratedAt().getTime()));
        return Optional.of(log);
    }

    private ExecutorClient client(Task task) {
        return executorClientFactory.getExecutorClient(task.getExecutorName(), task.getActivity().getUuid());
    }

    private ExecutorTaskCancelCommandRes cancelCommand(Task task) {
        return new ExecutorTaskCancelCommandRes(
                taskMapper.jsonNodeToExecutorParameters(task.getExecutorParameters()),
                task.getProviderRunId()
        );
    }
}
