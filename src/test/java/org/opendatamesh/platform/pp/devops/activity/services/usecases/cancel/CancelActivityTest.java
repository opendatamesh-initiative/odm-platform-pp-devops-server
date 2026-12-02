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
import java.util.ArrayList;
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
     * Feature: Cancel an activity
     *
     * Scenario: A running full-control task that DevOps no longer polls is closed by the cancel
     *   Given a full-control task is RUNNING with a provider run id
     *   And its run polling has expired: no DevOps instance records its outcome (for example after a restart)
     *   When the user cancels the activity and the executor accepts the stop
     *   Then the cancel marks the task CANCELED with the reason in its logs
     *   And advances the activity, which ends CANCELED
     */
    @Test
    void whenRunningTaskIsNoLongerPolledThenCancelClosesItAndAdvances() throws Exception {
        FakePersistence persistence = new FakePersistence(OBJECT_MAPPER.readTree("{}"));
        FakeExecutor executor = new FakeExecutor(persistence);
        persistence.polled = false;
        executor.endsRun = false;
        List<Activity> presented = new ArrayList<>();

        new CancelActivity(
                new CancelActivityCommand(ACTIVITY_UUID),
                presented::add,
                persistence,
                activityUuid -> persistence.activityStatus = ExecutionStatus.CANCELED,
                executor,
                new NoWaitPolling(),
                new DirectTransactions()
        ).execute();

        assertThat(executor.canceled).hasSize(1);
        assertThat(persistence.taskStatus).isEqualTo(ExecutionStatus.CANCELED);
        assertThat(persistence.savedLogs).singleElement()
                .satisfies(log -> assertThat(log.getContent()).isEqualTo("The task was canceled by the user."));
        assertThat(presented).singleElement()
                .satisfies(activity -> assertThat(activity.getStatus()).isEqualTo(ExecutionStatus.CANCELED));
    }

    /**
     * Scenario: A run nobody polls is closed even when the executor refuses the stop
     *   Given a full-control task is RUNNING with a provider run id
     *   And no DevOps poller records its outcome, because DevOps restarted and lost the executor secrets
     *   When the user cancels the activity and the executor cannot be asked to stop the run
     *   Then the cancel marks the task FAILED, with the lost secrets as the likely reason in its logs
     *   And advances the activity instead of answering an error
     */
    @Test
    void whenUnpolledRunCannotBeStoppedThenCancelClosesItAsFailed() throws Exception {
        FakePersistence persistence = new FakePersistence(OBJECT_MAPPER.readTree("{}"));
        FakeExecutor executor = new FakeExecutor(persistence);
        persistence.polled = false;
        executor.endsRun = false;
        executor.cancelResult = CancelRunResult.UNREACHABLE;
        List<Activity> presented = new ArrayList<>();

        new CancelActivity(
                new CancelActivityCommand(ACTIVITY_UUID),
                presented::add,
                persistence,
                activityUuid -> persistence.activityStatus = ExecutionStatus.FAILED,
                executor,
                new NoWaitPolling(),
                new DirectTransactions()
        ).execute();

        assertThat(persistence.taskStatus).isEqualTo(ExecutionStatus.FAILED);
        assertThat(persistence.savedLogs).singleElement()
                .satisfies(log -> assertThat(log.getContent()).isEqualTo("The task was canceled by the user. Its final result could not be retrieved."));
        assertThat(presented).singleElement()
                .satisfies(activity -> assertThat(activity.getStatus()).isEqualTo(ExecutionStatus.FAILED));
    }

    /**
     * Scenario: A polled run whose executor cannot be reached still fails the cancel
     *   Given a full-control task is RUNNING and this DevOps instance polls its run
     *   When the user cancels the activity and the executor cannot be reached
     *   Then the cancel answers an error and leaves the task RUNNING for its poller to record
     */
    @Test
    void whenPolledRunCannotBeStoppedThenCancelFails() throws Exception {
        FakePersistence persistence = new FakePersistence(OBJECT_MAPPER.readTree("{}"));
        FakeExecutor executor = new FakeExecutor(persistence);
        executor.endsRun = false;
        executor.cancelResult = CancelRunResult.UNREACHABLE;

        assertThatThrownBy(() -> new CancelActivity(
                new CancelActivityCommand(ACTIVITY_UUID),
                activity -> { },
                persistence,
                activityUuid -> { },
                executor,
                new NoWaitPolling(),
                new DirectTransactions()
        ).execute())
                .isInstanceOf(InternalException.class)
                .hasMessageContaining("could not be canceled");
        assertThat(persistence.taskStatus).isEqualTo(ExecutionStatus.RUNNING);
    }

    /**
     * Scenario: An unpolled run that already ended is recorded with its real outcome
     *   Given a full-control task is RUNNING and no DevOps poller records its outcome
     *   And the run has already ended with SUCCEEDED, and the executor can still be read
     *   When the user cancels the activity
     *   Then the task is marked SUCCEEDED with the reason in its logs
     */
    @Test
    void whenUnpolledRunAlreadyEndedThenCancelRecordsItsRealOutcome() throws Exception {
        FakePersistence persistence = new FakePersistence(OBJECT_MAPPER.readTree("{}"));
        FakeExecutor executor = new FakeExecutor(persistence);
        persistence.polled = false;
        executor.endsRun = false;
        executor.cancelResult = CancelRunResult.ALREADY_FINISHED;
        executor.runStatus = Optional.of(ExecutorRunStatus.SUCCEEDED);

        newCancel(persistence, executor).execute();

        assertThat(persistence.taskStatus).isEqualTo(ExecutionStatus.SUCCEEDED);
        assertThat(persistence.savedLogs).singleElement()
                .satisfies(log -> assertThat(log.getContent()).isEqualTo("The task had already finished when it was canceled."));
    }

    /**
     * Scenario: An unpolled run that already ended, whose status cannot be read, is marked FAILED
     *   Given a full-control task is RUNNING and no DevOps poller records its outcome
     *   And the run has already ended, but the executor cannot tell how
     *   When the user cancels the activity
     *   Then the task is marked FAILED, with an unknown outcome in its logs
     */
    @Test
    void whenUnpolledRunAlreadyEndedAndStatusUnreadableThenCancelMarksItFailed() throws Exception {
        FakePersistence persistence = new FakePersistence(OBJECT_MAPPER.readTree("{}"));
        FakeExecutor executor = new FakeExecutor(persistence);
        persistence.polled = false;
        executor.endsRun = false;
        executor.cancelResult = CancelRunResult.ALREADY_FINISHED;

        newCancel(persistence, executor).execute();

        assertThat(persistence.taskStatus).isEqualTo(ExecutionStatus.FAILED);
        assertThat(persistence.savedLogs).singleElement()
                .satisfies(log -> assertThat(log.getContent()).isEqualTo("The task was canceled by the user. Its final result could not be retrieved."));
    }

    private static CancelActivity newCancel(FakePersistence persistence, FakeExecutor executor) {
        return new CancelActivity(
                new CancelActivityCommand(ACTIVITY_UUID),
                activity -> { },
                persistence,
                activityUuid -> persistence.activityStatus = ExecutionStatus.CANCELED,
                executor,
                new NoWaitPolling(),
                new DirectTransactions()
        );
    }

    /**
     * Feature: Cancel an activity
     *
     * Scenario: The polling of a running task expires while the cancel waits (DevOps restarted)
     *   Given a full-control task is RUNNING and its run polling has not expired yet
     *   And the executor accepts the stop, but nobody polls the run any more
     *   When the user cancels the activity
     *   And the run polling expires while the cancel waits
     *   Then the cancel closes the task as CANCELED itself, instead of waiting for a poller that is gone
     *   And the activity ends CANCELED
     */
    @Test
    void whenRunPollingExpiresDuringTheWaitThenCancelClosesTheTask() throws Exception {
        FakePersistence persistence = new FakePersistence(OBJECT_MAPPER.readTree("{}"));
        FakeExecutor executor = new FakeExecutor(persistence);
        executor.endsRun = false;
        NoWaitPolling polling = new NoWaitPolling();
        polling.onWait = () -> persistence.polled = false;
        List<Activity> presented = new ArrayList<>();

        new CancelActivity(
                new CancelActivityCommand(ACTIVITY_UUID),
                presented::add,
                persistence,
                activityUuid -> persistence.activityStatus = ExecutionStatus.CANCELED,
                executor,
                polling,
                new DirectTransactions()
        ).execute();

        assertThat(persistence.taskStatus).isEqualTo(ExecutionStatus.CANCELED);
        assertThat(presented).singleElement()
                .satisfies(activity -> assertThat(activity.getStatus()).isEqualTo(ExecutionStatus.CANCELED));
    }

    /**
     * Stored activity with one task. Every read returns a fresh copy, as a detached read from the database would.
     */
    private static final class FakePersistence implements CancelActivityPersistenceOutboundPort {

        private final JsonNode executorParameters;
        private ExecutionStatus activityStatus = ExecutionStatus.RUNNING;
        private ExecutionStatus taskStatus = ExecutionStatus.RUNNING;
        private List<TaskLog> savedLogs = List.of();
        private boolean polled = true;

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

        @Override
        public Activity save(Activity activity) {
            Task task = activity.getTasks().get(0);
            taskStatus = task.getStatus();
            savedLogs = task.getLogs() == null ? List.of() : new ArrayList<>(task.getLogs());
            return activity;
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
            // A poller keeps the expiry ahead of now; a past expiry means nobody polls the run.
            task.setRunPollingExpiresAt(new Timestamp(System.currentTimeMillis() + (polled ? 600_000 : -1_000)));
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
        private boolean endsRun = true;
        private CancelRunResult cancelResult = CancelRunResult.POSTED;
        private Optional<ExecutorRunStatus> runStatus = Optional.empty();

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
            if (endsRun) {
                persistence.runCanceled();
            }
            return cancelResult;
        }

        @Override
        public Optional<ExecutorRunStatus> readRunStatus(Task task) {
            return runStatus;
        }
    }

    private static final class NoWaitPolling implements CancelActivityPollingOutboundPort {

        private Runnable onWait = () -> { };

        @Override
        public int maxStatusReads() {
            return 3;
        }

        @Override
        public void waitOnePollInterval() {
            onWait.run();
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
