package com.taskflow.domain.model;

import com.taskflow.domain.exception.DomainValidationException;
import com.taskflow.domain.exception.InvalidStateTransitionException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Task Domain Lifecycle Invariants Verification")
class TaskDomainLifecycleInvariantTests {

    @Test
    @DisplayName("Newly created task satisfies all initial database and lifecycle constraints")
    void newTaskInitialState() {
        Task task = Task.create(
                "PDF_INVOICE_GENERATION",
                TaskPriority.HIGH,
                "{\"invoiceId\": \"INV-1001\"}",
                Instant.now(),
                120,
                3,
                "TEST_SUITE"
        );

        assertThat(task.getId()).isNotNull();
        assertThat(task.getStatus()).isEqualTo(TaskStatus.PENDING);
        assertThat(task.getPriority()).isEqualTo(TaskPriority.HIGH);
        assertThat(task.getPriorityRank()).isEqualTo((short) 3);
        assertThat(task.getRetryCount()).isEqualTo(0);
        assertThat(task.getMaxRetries()).isEqualTo(3);
        assertThat(task.getNextAttemptNumber()).isEqualTo(1);
        assertThat(task.getFencingToken()).isEqualTo(0L);
        assertThat(task.getLeaseOwner()).isNull();
        assertThat(task.getLeaseExpiresAt()).isNull();
        assertThat(task.getCurrentExecutionId()).isNull();
    }

    @Test
    @DisplayName("Worker claim increments fencing token, assigns attempt number, and enters RUNNING state")
    void workerClaimTransitionsAndIncrements() {
        Task task = Task.create("REPORT", TaskPriority.NORMAL, "{}", Instant.now(), 60, 3, "CLIENT");
        UUID execId1 = UUID.randomUUID();
        Instant leaseExp1 = Instant.now().plus(30, ChronoUnit.SECONDS);

        int attempt = task.claim("worker-node-1", execId1, leaseExp1);

        assertThat(attempt).isEqualTo(1);
        assertThat(task.getStatus()).isEqualTo(TaskStatus.RUNNING);
        assertThat(task.getFencingToken()).isEqualTo(1L);
        assertThat(task.getNextAttemptNumber()).isEqualTo(2);
        assertThat(task.getLeaseOwner()).isEqualTo("worker-node-1");
        assertThat(task.getLeaseExpiresAt()).isEqualTo(leaseExp1);
        assertThat(task.getCurrentExecutionId()).isEqualTo(execId1);
    }

    @Test
    @DisplayName("Terminal completion clears lease ownership and records result payload")
    void completionClearsLease() {
        Task task = Task.create("JOB", TaskPriority.LOW, "{}", Instant.now(), 60, 3, "USER");
        task.claim("w-1", UUID.randomUUID(), Instant.now().plus(30, ChronoUnit.SECONDS));

        task.complete("{\"status\": \"OK\", \"bytesProcessed\": 1024}");

        assertThat(task.getStatus()).isEqualTo(TaskStatus.COMPLETED);
        assertThat(task.getResult()).isEqualTo("{\"status\": \"OK\", \"bytesProcessed\": 1024}");
        assertThat(task.getLeaseOwner()).isNull();
        assertThat(task.getLeaseExpiresAt()).isNull();
    }

    @Test
    @DisplayName("Completion is rejected if task is not in RUNNING state (Linearization Point)")
    void completionRejectedIfNotRunning() {
        Task task = Task.create("JOB", TaskPriority.NORMAL, "{}", Instant.now(), 60, 3, "USER");

        // Still PENDING
        assertThatThrownBy(() -> task.complete("{}"))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("Only RUNNING tasks can transition to COMPLETED");
    }

    @Test
    @DisplayName("Transient failure with remaining retries transitions to RETRY_WAIT and increments retryCount")
    void retryableFailureTransitionsToRetryWait() {
        Task task = Task.create("JOB", TaskPriority.NORMAL, "{}", Instant.now(), 60, 3, "USER");
        task.claim("w-1", UUID.randomUUID(), Instant.now().plus(30, ChronoUnit.SECONDS));

        Instant backoffTime = Instant.now().plus(10, ChronoUnit.SECONDS);
        task.fail(true, backoffTime);

        assertThat(task.getStatus()).isEqualTo(TaskStatus.RETRY_WAIT);
        assertThat(task.getRetryCount()).isEqualTo(1);
        assertThat(task.getScheduledAt()).isEqualTo(backoffTime);
        assertThat(task.getLeaseOwner()).isNull();
        assertThat(task.getLeaseExpiresAt()).isNull();
    }

    @Test
    @DisplayName("Non-retryable failure or exhausted retries transitions to DEAD_LETTER")
    void exhaustedRetriesTransitionsToDeadLetter() {
        Task task = Task.create("JOB", TaskPriority.NORMAL, "{}", Instant.now(), 60, 1, "USER");

        // Attempt 1 -> Fail retryable
        task.claim("w-1", UUID.randomUUID(), Instant.now().plus(30, ChronoUnit.SECONDS));
        task.fail(true, Instant.now().plus(5, ChronoUnit.SECONDS));
        assertThat(task.getStatus()).isEqualTo(TaskStatus.RETRY_WAIT);
        assertThat(task.getRetryCount()).isEqualTo(1);

        // Attempt 2 -> Fail again -> retries exhausted (retryCount becomes 2 > maxRetries 1)
        task.claim("w-1", UUID.randomUUID(), Instant.now().plus(30, ChronoUnit.SECONDS));
        task.fail(true, Instant.now().plus(5, ChronoUnit.SECONDS));
        assertThat(task.getStatus()).isEqualTo(TaskStatus.DEAD_LETTER);
        assertThat(task.getRetryCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("Replay from DEAD_LETTER resets retryCount to 0 but preserves monotonic nextAttemptNumber")
    void replayFromDlqPreservesLifetimeAttemptNumber() {
        Task task = Task.create("JOB", TaskPriority.HIGH, "{}", Instant.now(), 60, 1, "ADMIN");

        // Exhaust retries to reach DEAD_LETTER
        task.claim("w-1", UUID.randomUUID(), Instant.now().plus(30, ChronoUnit.SECONDS));
        task.fail(true, Instant.now());
        task.claim("w-1", UUID.randomUUID(), Instant.now().plus(30, ChronoUnit.SECONDS));
        task.fail(true, Instant.now());

        assertThat(task.getStatus()).isEqualTo(TaskStatus.DEAD_LETTER);
        assertThat(task.getRetryCount()).isEqualTo(2);
        assertThat(task.getNextAttemptNumber()).isEqualTo(3); // Attempt 1 & 2 claimed

        // Operator replays from DEAD_LETTER
        Instant replayTime = Instant.now();
        task.replayFromDeadLetter(replayTime);

        assertThat(task.getStatus()).isEqualTo(TaskStatus.PENDING);
        assertThat(task.getRetryCount()).isEqualTo(0); // Reset for new retry attempts
        assertThat(task.getNextAttemptNumber()).isEqualTo(3); // PRESERVED: Next execution gets attempt 3!
        assertThat(task.getScheduledAt()).isEqualTo(replayTime);

        // Next worker claims replayed task
        int replayedAttempt = task.claim("w-2", UUID.randomUUID(), Instant.now().plus(30, ChronoUnit.SECONDS));
        assertThat(replayedAttempt).isEqualTo(3);
        assertThat(task.getNextAttemptNumber()).isEqualTo(4);
    }

    @Test
    @DisplayName("Reflection verification: transitionTo and applyStatusTransition are strictly private")
    void transitionToAndApplyStatusTransitionMethodsArePrivate() throws Exception {
        Method transitionMethod = Task.class.getDeclaredMethod("transitionTo", TaskStatus.class);
        assertThat(Modifier.isPrivate(transitionMethod.getModifiers()))
                .as("transitionTo(TaskStatus) must have strictly private visibility")
                .isTrue();
        assertThat(Modifier.isPublic(transitionMethod.getModifiers()))
                .as("transitionTo(TaskStatus) must not be public")
                .isFalse();

        Method applyMethod = Task.class.getDeclaredMethod("applyStatusTransition", TaskStatus.class);
        assertThat(Modifier.isPrivate(applyMethod.getModifiers()))
                .as("applyStatusTransition(TaskStatus) must have strictly private visibility")
                .isTrue();
        assertThat(Modifier.isPublic(applyMethod.getModifiers()))
                .as("applyStatusTransition(TaskStatus) must not be public")
                .isFalse();
    }

    @Test
    @DisplayName("Reflective attempt to transition DEAD_LETTER to PENDING via transitionTo() is strictly rejected")
    void reflectiveDeadLetterToPendingViaTransitionToIsRejected() throws Exception {
        Task task = Task.create("JOB", TaskPriority.HIGH, "{}", Instant.now(), 60, 1, "ADMIN");

        // Force task into DEAD_LETTER by exhausting retries
        task.claim("w-1", UUID.randomUUID(), Instant.now().plus(30, ChronoUnit.SECONDS));
        task.fail(true, Instant.now());
        task.claim("w-1", UUID.randomUUID(), Instant.now().plus(30, ChronoUnit.SECONDS));
        task.fail(true, Instant.now());
        assertThat(task.getStatus()).isEqualTo(TaskStatus.DEAD_LETTER);

        Method transitionMethod = Task.class.getDeclaredMethod("transitionTo", TaskStatus.class);
        transitionMethod.setAccessible(true);

        assertThatThrownBy(() -> {
            try {
                transitionMethod.invoke(task, TaskStatus.PENDING);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        }).isInstanceOf(InvalidStateTransitionException.class)
          .hasMessageContaining("Direct transition from DEAD_LETTER to PENDING via transitionTo() is prohibited")
          .hasMessageContaining("callers must invoke replayFromDeadLetter()");

        // Task must remain in DEAD_LETTER
        assertThat(task.getStatus()).isEqualTo(TaskStatus.DEAD_LETTER);
    }

    @Test
    @DisplayName("replayFromDeadLetter is rejected if task is not in DEAD_LETTER status")
    void replayFromDeadLetterRejectsNonDeadLetterTasks() {
        Task pendingTask = Task.create("JOB", TaskPriority.NORMAL, "{}", Instant.now(), 60, 3, "USER");
        assertThatThrownBy(() -> pendingTask.replayFromDeadLetter(Instant.now()))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("Only DEAD_LETTER tasks can be replayed");

        Task runningTask = Task.create("JOB", TaskPriority.NORMAL, "{}", Instant.now(), 60, 3, "USER");
        runningTask.claim("w-1", UUID.randomUUID(), Instant.now().plus(30, ChronoUnit.SECONDS));
        assertThatThrownBy(() -> runningTask.replayFromDeadLetter(Instant.now()))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("Only DEAD_LETTER tasks can be replayed");
    }

    @Test
    @DisplayName("Historical execution numbering cannot collide after replay: monotonic nextAttemptNumber guarantee")
    void historicalExecutionNumberingCannotCollideAfterReplay() throws Exception {
        Task task = Task.create("DATA_SYNC", TaskPriority.CRITICAL, "{}", Instant.now(), 120, 2, "REPLAY_AUDITOR");

        // 1. Initial lifecycle: Run 3 attempts until DEAD_LETTER
        // Attempt 1
        int attempt1 = task.claim("worker-a", UUID.randomUUID(), Instant.now().plus(30, ChronoUnit.SECONDS));
        assertThat(attempt1).isEqualTo(1);
        task.fail(true, Instant.now());
        assertThat(task.getRetryCount()).isEqualTo(1);

        // Attempt 2
        int attempt2 = task.claim("worker-a", UUID.randomUUID(), Instant.now().plus(30, ChronoUnit.SECONDS));
        assertThat(attempt2).isEqualTo(2);
        task.fail(true, Instant.now());
        assertThat(task.getRetryCount()).isEqualTo(2);

        // Attempt 3 (Final retry exhaustion: maxRetries=2, retryCount becomes 3)
        int attempt3 = task.claim("worker-a", UUID.randomUUID(), Instant.now().plus(30, ChronoUnit.SECONDS));
        assertThat(attempt3).isEqualTo(3);
        task.fail(true, Instant.now());

        // Verify task is quarantined in DEAD_LETTER
        assertThat(task.getStatus()).isEqualTo(TaskStatus.DEAD_LETTER);
        assertThat(task.getRetryCount()).isEqualTo(3);
        assertThat(task.getNextAttemptNumber()).isEqualTo(4);

        Set<Integer> historicalAttempts = Set.of(attempt1, attempt2, attempt3);
        assertThat(historicalAttempts).containsExactlyInAnyOrder(1, 2, 3);

        // 2. Direct transitionTo(PENDING) is forbidden (method is private; reflection call throws exception)
        Method transitionMethod = Task.class.getDeclaredMethod("transitionTo", TaskStatus.class);
        transitionMethod.setAccessible(true);
        assertThatThrownBy(() -> {
            try {
                transitionMethod.invoke(task, TaskStatus.PENDING);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        }).isInstanceOf(InvalidStateTransitionException.class);

        // 3. Authorized replay via replayFromDeadLetter()
        Instant scheduledReplay = Instant.now().plus(1, ChronoUnit.MINUTES);
        task.replayFromDeadLetter(scheduledReplay);

        // 4. Assert invariants post-replay:
        assertThat(task.getStatus()).isEqualTo(TaskStatus.PENDING);
        assertThat(task.getRetryCount()).isEqualTo(0); // Reset to 0
        assertThat(task.getNextAttemptNumber()).isEqualTo(4); // Strictly preserved at 4
        assertThat(task.getScheduledAt()).isEqualTo(scheduledReplay);
        assertThat(task.getLeaseOwner()).isNull();
        assertThat(task.getLeaseExpiresAt()).isNull();
        assertThat(task.getCurrentExecutionId()).isNull();

        // 5. Worker claims task after replay
        int postReplayAttempt1 = task.claim("worker-b", UUID.randomUUID(), Instant.now().plus(30, ChronoUnit.SECONDS));
        assertThat(postReplayAttempt1).isEqualTo(4);
        assertThat(task.getNextAttemptNumber()).isEqualTo(5);

        task.fail(true, Instant.now());
        assertThat(task.getRetryCount()).isEqualTo(1);

        int postReplayAttempt2 = task.claim("worker-c", UUID.randomUUID(), Instant.now().plus(30, ChronoUnit.SECONDS));
        assertThat(postReplayAttempt2).isEqualTo(5);
        assertThat(task.getNextAttemptNumber()).isEqualTo(6);

        Set<Integer> postReplayAttempts = Set.of(postReplayAttempt1, postReplayAttempt2);

        // 6. Prove execution attempt numbers NEVER collide
        for (Integer postAttempt : postReplayAttempts) {
            assertThat(historicalAttempts).doesNotContain(postAttempt);
            assertThat(postAttempt).isGreaterThan(attempt3);
        }
    }

    @Test
    @DisplayName("Non-retryable failure transitions immediately to DEAD_LETTER regardless of retry count")
    void nonRetryableFailureTransitionsDirectlyToDeadLetter() {
        Task task = Task.create("JOB", TaskPriority.NORMAL, "{}", Instant.now(), 60, 5, "USER");
        task.claim("w-1", UUID.randomUUID(), Instant.now().plus(30, ChronoUnit.SECONDS));

        // Attempt 1 fails with retryable = false
        task.fail(false, null);

        assertThat(task.getStatus()).isEqualTo(TaskStatus.DEAD_LETTER);
        assertThat(task.getRetryCount()).isEqualTo(1);
        assertThat(task.getLeaseOwner()).isNull();
        assertThat(task.getLeaseExpiresAt()).isNull();
    }

    @Test
    @DisplayName("Heartbeat renewal is allowed only while in RUNNING or CANCEL_REQUESTED status")
    void heartbeatRenewalValidation() {
        Task task = Task.create("JOB", TaskPriority.NORMAL, "{}", Instant.now(), 60, 3, "USER");
        task.claim("w-1", UUID.randomUUID(), Instant.now().plus(30, ChronoUnit.SECONDS));

        Instant newExpiry = Instant.now().plus(60, ChronoUnit.SECONDS);
        task.renewHeartbeat(newExpiry);
        assertThat(task.getLeaseExpiresAt()).isEqualTo(newExpiry);

        task.complete("{}");
        assertThatThrownBy(() -> task.renewHeartbeat(Instant.now().plus(90, ChronoUnit.SECONDS)))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("Cannot renew heartbeat");
    }

    @Test
    @DisplayName("Cancellation request moves RUNNING task to CANCEL_REQUESTED")
    void cancellationLifecycle() {
        Task task = Task.create("JOB", TaskPriority.NORMAL, "{}", Instant.now(), 60, 3, "USER");
        task.claim("w-1", UUID.randomUUID(), Instant.now().plus(30, ChronoUnit.SECONDS));

        task.requestCancellation();
        assertThat(task.getStatus()).isEqualTo(TaskStatus.CANCEL_REQUESTED);

        task.cancel();
        assertThat(task.getStatus()).isEqualTo(TaskStatus.CANCELLED);
        assertThat(task.getLeaseOwner()).isNull();
        assertThat(task.getLeaseExpiresAt()).isNull();
    }

    @Test
    @DisplayName("Invalid lifecycle operations cannot bypass semantic domain methods")
    void invalidLifecycleOperationsCannotBypassSemanticMethods() {
        // 1. Cannot transition to COMPLETED without calling complete() on a RUNNING task
        Task pendingTask = Task.create("TASK", TaskPriority.NORMAL, "{}", Instant.now(), 60, 3, "USER");
        assertThatThrownBy(() -> pendingTask.complete("{}"))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("Only RUNNING tasks can transition to COMPLETED");

        // 2. Cannot transition to RETRY_WAIT or DEAD_LETTER without calling fail() on a RUNNING task
        assertThatThrownBy(() -> pendingTask.fail(true, Instant.now()))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("Only RUNNING tasks can record failure");

        // 3. Cannot transition to RUNNING without claim() parameters (workerId, executionId, lease)
        assertThatThrownBy(() -> pendingTask.claim(null, UUID.randomUUID(), Instant.now()))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> pendingTask.claim("w-1", null, Instant.now()))
                .isInstanceOf(DomainValidationException.class);
        assertThatThrownBy(() -> pendingTask.claim("w-1", UUID.randomUUID(), null))
                .isInstanceOf(DomainValidationException.class);

        // 4. Cannot cancel a RUNNING task directly without cooperative requestCancellation()
        Task runningTask = Task.create("TASK", TaskPriority.NORMAL, "{}", Instant.now(), 60, 3, "USER");
        runningTask.claim("w-1", UUID.randomUUID(), Instant.now().plus(30, ChronoUnit.SECONDS));
        assertThatThrownBy(runningTask::cancel)
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("Cannot cancel task from status: RUNNING");

        // 5. Cannot complete an already CANCELLED task
        runningTask.requestCancellation();
        runningTask.cancel();
        assertThatThrownBy(() -> runningTask.complete("{}"))
                .isInstanceOf(InvalidStateTransitionException.class);

        // 6. Cannot claim a completed or cancelled task
        assertThatThrownBy(() -> runningTask.claim("w-2", UUID.randomUUID(), Instant.now().plus(30, ChronoUnit.SECONDS)))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("Only PENDING or RETRY_WAIT tasks can be claimed");
    }
}
