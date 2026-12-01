package org.opendatamesh.platform.pp.devops.activity.services.usecases.cancel;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.opendatamesh.platform.pp.devops.activity.entities.Activity;
import org.opendatamesh.platform.pp.devops.activity.entities.ExecutionStatus;
import org.opendatamesh.platform.pp.devops.activity.entities.Task;
import org.opendatamesh.platform.pp.devops.activity.entities.TaskLog;
import org.opendatamesh.platform.pp.devops.exceptions.InternalException;
import org.opendatamesh.platform.pp.devops.executor.ExecutionMode;
import org.opendatamesh.platform.pp.devops.executor.ExecutorRunStatus;
import org.opendatamesh.platform.pp.devops.utils.usecases.TransactionalOutboundPort;

import java.sql.Timestamp;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Cancel Activity with hand-written ports: what the use case hands to the executor port for a running task.
 */
class CancelActivityTest {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final String ACTIVITY_UUID = "activity-uuid";
    private static final String TASK_UUID = "task-uuid";

    /**
     * Feature: Cancel an activity
     *
     * Scenario: The cancel of a RUNNING full-control task carries the task's stored executor parameters
     *   Given a full-control task is RUNNING with a provider run id and stored executor parameters
     *   When the user cancels the activity
     *   Then the executor port receives that task with its executor name, provider run id and executor parameters
     *   And the cancel completes with the CANCELED activity
     */
    @Test
    void whenRunningFullControlTaskIsCanceledThenExecutorReceivesItsExecutorParameters() throws Exception {
        JsonNode executorParameters = OBJECT_MAPPER.readTree(
                "{\"dataProductRepo\":{\"providerBaseUrl\":\"https://gitlab.com\",\"externalIdentifier\":\"87917409\"},"
                        + "\"ref\":{\"name\":\"main\",\"type\":\"BRANCH\"}}");
        FakePersistence persistence = new FakePersistence(executorParameters);
        FakeExecutor executor = new FakeExecutor(persistence);
        List<Activity> presented = new ArrayList<>();

        new CancelActivity(
                new CancelActivityCommand(ACTIVITY_UUID),
                presented::add,
                persistence,
                activityUuid -> { },
                executor,
                new NoWaitPolling(),
                new DirectTransactions()
        ).execute();

        assertThat(executor.canceled).singleElement().satisfies(task -> {
            assertThat(task.getUuid()).isEqualTo(TASK_UUID);
            assertThat(task.getExecutorName()).isEqualTo("gitlab");
            assertThat(task.getProviderRunId()).isEqualTo("42");
            assertThat(task.getExecutorParameters()).isEqualTo(executorParameters);
            assertThat(task.getActivity().getUuid()).isEqualTo(ACTIVITY_UUID);
        });
        assertThat(presented).singleElement()
                .satisfies(activity -> assertThat(activity.getStatus()).isEqualTo(ExecutionStatus.CANCELED));
    }

    /**
     * Scenario: A run that ended while nothing was following it is recorded by the cancel
     *   Given a full-control task is RUNNING, but DevOps restarted and no Execute Task poll follows it
     *   And the run has already ended on the provider with SUCCEEDED
     *   When the user cancels the activity
     *   Then the executor answers that the run has already finished
     *   And the cancel records the task as SUCCEEDED with the run log
     *   And Advance Activity closes the activity, and the cancel completes
     */
    @Test
    void whenRunAlreadyEndedAndNobodyFollowsItThenCancelRecordsItsOutcome() throws Exception {
        FakePersistence persistence = new FakePersistence(OBJECT_MAPPER.readTree("{}"));
        ScriptedExecutor executor = new ScriptedExecutor(CancelRunResult.ALREADY_FINISHED, ExecutorRunStatus.SUCCEEDED);
        List<Activity> presented = new ArrayList<>();

        newCancel(persistence, executor, presented).execute();

        assertThat(persistence.taskStatus).isEqualTo(ExecutionStatus.SUCCEEDED);
        assertThat(persistence.taskFinishedAt).isNotNull();
        assertThat(persistence.logs).extracting(TaskLog::getContent).containsExactly("pipeline log");
        assertThat(presented).singleElement()
                .satisfies(activity -> assertThat(activity.getStatus()).isEqualTo(ExecutionStatus.CANCELED));
    }

    /**
     * Scenario: A run stopped by the cancel post, with nothing else following it, is recorded by the cancel
     *   Given a full-control task is RUNNING and no Execute Task poll follows it
     *   When the user cancels the activity
     *   And the executor reports the run RUNNING, then CANCELED
     *   Then the cancel records the task as CANCELED and the activity closes
     */
    @Test
    void whenPostedRunEndsAndNobodyFollowsItThenCancelRecordsItsOutcome() throws Exception {
        FakePersistence persistence = new FakePersistence(OBJECT_MAPPER.readTree("{}"));
        ScriptedExecutor executor = new ScriptedExecutor(CancelRunResult.POSTED,
                ExecutorRunStatus.RUNNING, ExecutorRunStatus.CANCELED);
        List<Activity> presented = new ArrayList<>();

        newCancel(persistence, executor, presented).execute();

        assertThat(executor.statusReads).isEqualTo(2);
        assertThat(persistence.taskStatus).isEqualTo(ExecutionStatus.CANCELED);
        assertThat(presented).singleElement()
                .satisfies(activity -> assertThat(activity.getStatus()).isEqualTo(ExecutionStatus.CANCELED));
    }

    /**
     * Scenario: An unreadable run status leaves the task RUNNING
     *   Given a full-control task is RUNNING and no Execute Task poll follows it
     *   And the executor cannot report the run status
     *   When the user cancels the activity
     *   Then the task stays RUNNING and the cancel fails once the wait is over
     */
    @Test
    void whenRunStatusCannotBeReadThenTaskStaysRunning() throws Exception {
        FakePersistence persistence = new FakePersistence(OBJECT_MAPPER.readTree("{}"));
        ScriptedExecutor executor = new ScriptedExecutor(CancelRunResult.ALREADY_FINISHED);

        assertThatThrownBy(() -> newCancel(persistence, executor, new ArrayList<>()).execute())
                .isInstanceOf(InternalException.class)
                .hasMessageContaining("did not reach a terminal status");
        assertThat(persistence.taskStatus).isEqualTo(ExecutionStatus.RUNNING);
        assertThat(persistence.logs).isEmpty();
    }

    private static CancelActivity newCancel(FakePersistence persistence, CancelActivityExecutorOutboundPort executor,
                                            List<Activity> presented) {
        return new CancelActivity(
                new CancelActivityCommand(ACTIVITY_UUID),
                presented::add,
                persistence,
                persistence::advance,
                executor,
                new NoWaitPolling(),
                new DirectTransactions()
        );
    }

    /**
     * Stored activity with one task. Every read returns a fresh copy, as a detached read from the database would.
     */
    private static final class FakePersistence implements CancelActivityPersistenceOutboundPort {

        private final JsonNode executorParameters;
        private ExecutionStatus activityStatus = ExecutionStatus.RUNNING;
        private ExecutionStatus taskStatus = ExecutionStatus.RUNNING;
        private Timestamp taskFinishedAt;
        private final List<TaskLog> logs = new ArrayList<>();

        FakePersistence(JsonNode executorParameters) {
            this.executorParameters = executorParameters;
        }

        void runCanceled() {
            activityStatus = ExecutionStatus.CANCELED;
            taskStatus = ExecutionStatus.CANCELED;
        }

        @Override
        public Activity findForUpdate(String uuid) {
            return stored();
        }

        /** Keeps what a write changed on the single task, as the database would. */
        @Override
        public Activity save(Activity activity) {
            Task task = activity.getTasks().get(0);
            taskStatus = task.getStatus();
            taskFinishedAt = task.getFinishedAt();
            logs.clear();
            logs.addAll(task.getLogs());
            return activity;
        }

        /** Advance Activity as far as the cancel needs it: an activity with no running task closes as CANCELED. */
        void advance(String activityUuid) {
            if (taskStatus != ExecutionStatus.RUNNING) {
                activityStatus = ExecutionStatus.CANCELED;
            }
        }

        @Override
        public Activity findDetached(String uuid) {
            return stored();
        }

        private Activity stored() {
            Activity activity = new Activity();
            activity.setUuid(ACTIVITY_UUID);
            activity.setStatus(activityStatus);
            Task task = new Task();
            task.setUuid(TASK_UUID);
            task.setActivity(activity);
            task.setSortOrder(0);
            task.setStatus(taskStatus);
            task.setExecutorName("gitlab");
            task.setExecutorParameters(executorParameters.deepCopy());
            task.setProviderRunId("42");
            task.setFinishedAt(taskFinishedAt);
            task.setLogs(new ArrayList<>(logs));
            activity.setTasks(new ArrayList<>(List.of(task)));
            return activity;
        }
    }

    /**
     * Full-control executor that accepts the cancel and ends the run at once.
     */
    private static final class FakeExecutor implements CancelActivityExecutorOutboundPort {

        private final FakePersistence persistence;
        private final List<Task> canceled = new ArrayList<>();

        FakeExecutor(FakePersistence persistence) {
            this.persistence = persistence;
        }

        @Override
        public ExecutionMode findExecutionMode(String executorName) {
            return ExecutionMode.FULL_CONTROL;
        }

        @Override
        public CancelRunResult cancelRun(Task task) {
            canceled.add(task);
            persistence.runCanceled();
            return CancelRunResult.POSTED;
        }

        @Override
        public Optional<ExecutorRunStatus> readRunStatus(Task task) {
            return Optional.of(ExecutorRunStatus.CANCELED);
        }

        @Override
        public Optional<TaskLog> readRunLog(Task task) {
            return Optional.empty();
        }
    }

    /**
     * Full-control executor whose cancel answer and run statuses are scripted. Nothing in DevOps follows the run,
     * so only the cancel can record its outcome. An exhausted script reads as an unreadable status.
     */
    private static final class ScriptedExecutor implements CancelActivityExecutorOutboundPort {

        private final CancelRunResult cancelResult;
        private final Deque<ExecutorRunStatus> statuses;
        private int statusReads;

        ScriptedExecutor(CancelRunResult cancelResult, ExecutorRunStatus... statuses) {
            this.cancelResult = cancelResult;
            this.statuses = new ArrayDeque<>(List.of(statuses));
        }

        @Override
        public ExecutionMode findExecutionMode(String executorName) {
            return ExecutionMode.FULL_CONTROL;
        }

        @Override
        public CancelRunResult cancelRun(Task task) {
            return cancelResult;
        }

        @Override
        public Optional<ExecutorRunStatus> readRunStatus(Task task) {
            statusReads++;
            return Optional.ofNullable(statuses.poll());
        }

        @Override
        public Optional<TaskLog> readRunLog(Task task) {
            TaskLog log = new TaskLog();
            log.setContent("pipeline log");
            return Optional.of(log);
        }
    }

    private static final class NoWaitPolling implements CancelActivityPollingOutboundPort {

        @Override
        public int maxStatusReads() {
            return 3;
        }

        @Override
        public void waitOnePollInterval() {
        }

        @Override
        public void waitOneSecond() {
        }
    }

    private static final class DirectTransactions implements TransactionalOutboundPort {

        @Override
        public void doInTransaction(Runnable runnable) {
            runnable.run();
        }

        @Override
        public <T, R> R doInTransactionWithResults(Function<T, R> function, T arg) {
            return function.apply(arg);
        }
    }
}
