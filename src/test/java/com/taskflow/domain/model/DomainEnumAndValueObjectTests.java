package com.taskflow.domain.model;

import com.taskflow.domain.exception.DomainValidationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Domain Enums and Value Objects Verification")
class DomainEnumAndValueObjectTests {

    @Nested
    @DisplayName("TaskPriority Specification & CHECK Constraint Mapping")
    class PriorityTests {

        @Test
        @DisplayName("Priority ranks strictly match database CHECK constraint chk_tasks_priority_mapping")
        void priorityRanksMatchDatabaseConstraint() {
            assertThat(TaskPriority.CRITICAL.getRank()).isEqualTo((short) 4);
            assertThat(TaskPriority.HIGH.getRank()).isEqualTo((short) 3);
            assertThat(TaskPriority.NORMAL.getRank()).isEqualTo((short) 2);
            assertThat(TaskPriority.LOW.getRank()).isEqualTo((short) 1);
        }

        @Test
        @DisplayName("fromRank resolves each priority correctly")
        void resolvesFromRank() {
            assertThat(TaskPriority.fromRank(4)).isEqualTo(TaskPriority.CRITICAL);
            assertThat(TaskPriority.fromRank(3)).isEqualTo(TaskPriority.HIGH);
            assertThat(TaskPriority.fromRank(2)).isEqualTo(TaskPriority.NORMAL);
            assertThat(TaskPriority.fromRank(1)).isEqualTo(TaskPriority.LOW);
        }

        @Test
        @DisplayName("fromRank throws DomainValidationException on invalid rank")
        void invalidRankThrowsException() {
            assertThatThrownBy(() -> TaskPriority.fromRank(0))
                    .isInstanceOf(DomainValidationException.class)
                    .hasMessageContaining("Invalid priority rank");

            assertThatThrownBy(() -> TaskPriority.fromRank(5))
                    .isInstanceOf(DomainValidationException.class)
                    .hasMessageContaining("Invalid priority rank");
        }

        @Test
        @DisplayName("parse resolves valid names and throws on illegal names")
        void parseValidation() {
            assertThat(TaskPriority.parse("high")).isEqualTo(TaskPriority.HIGH);
            assertThat(TaskPriority.parse(null)).isEqualTo(TaskPriority.NORMAL);

            assertThatThrownBy(() -> TaskPriority.parse("URGENT"))
                    .isInstanceOf(DomainValidationException.class)
                    .hasMessageContaining("Unknown task priority");
        }
    }

    @Nested
    @DisplayName("TaskStatus FSM Classification & Transitions")
    class StatusTests {

        @Test
        @DisplayName("Terminal status classification is strictly preserved")
        void terminalStatesClassification() {
            assertThat(TaskStatus.COMPLETED.isTerminal()).isTrue();
            assertThat(TaskStatus.DEAD_LETTER.isTerminal()).isTrue();
            assertThat(TaskStatus.CANCELLED.isTerminal()).isTrue();

            assertThat(TaskStatus.PENDING.isTerminal()).isFalse();
            assertThat(TaskStatus.RUNNING.isTerminal()).isFalse();
            assertThat(TaskStatus.RETRY_WAIT.isTerminal()).isFalse();
            assertThat(TaskStatus.CANCEL_REQUESTED.isTerminal()).isFalse();
        }

        @Test
        @DisplayName("Claimable status classification is strictly preserved")
        void claimableStatesClassification() {
            assertThat(TaskStatus.PENDING.isClaimable()).isTrue();
            assertThat(TaskStatus.RETRY_WAIT.isClaimable()).isTrue();

            assertThat(TaskStatus.RUNNING.isClaimable()).isFalse();
            assertThat(TaskStatus.COMPLETED.isClaimable()).isFalse();
            assertThat(TaskStatus.DEAD_LETTER.isClaimable()).isFalse();
            assertThat(TaskStatus.CANCEL_REQUESTED.isClaimable()).isFalse();
            assertThat(TaskStatus.CANCELLED.isClaimable()).isFalse();
        }

        @Test
        @DisplayName("In-flight status classification is strictly preserved")
        void inFlightStatesClassification() {
            assertThat(TaskStatus.RUNNING.isInFlight()).isTrue();
            assertThat(TaskStatus.CANCEL_REQUESTED.isInFlight()).isTrue();

            assertThat(TaskStatus.PENDING.isInFlight()).isFalse();
            assertThat(TaskStatus.RETRY_WAIT.isInFlight()).isFalse();
            assertThat(TaskStatus.COMPLETED.isInFlight()).isFalse();
        }

        @Test
        @DisplayName("Valid FSM transitions follow approved matrix")
        void validTransitions() {
            // PENDING transitions
            assertThat(TaskStatus.PENDING.canTransitionTo(TaskStatus.RUNNING)).isTrue();
            assertThat(TaskStatus.PENDING.canTransitionTo(TaskStatus.CANCELLED)).isTrue();
            assertThat(TaskStatus.PENDING.canTransitionTo(TaskStatus.COMPLETED)).isFalse();

            // RUNNING transitions
            assertThat(TaskStatus.RUNNING.canTransitionTo(TaskStatus.COMPLETED)).isTrue();
            assertThat(TaskStatus.RUNNING.canTransitionTo(TaskStatus.RETRY_WAIT)).isTrue();
            assertThat(TaskStatus.RUNNING.canTransitionTo(TaskStatus.DEAD_LETTER)).isTrue();
            assertThat(TaskStatus.RUNNING.canTransitionTo(TaskStatus.CANCEL_REQUESTED)).isTrue();
            assertThat(TaskStatus.RUNNING.canTransitionTo(TaskStatus.RUNNING)).isTrue(); // heartbeat self-loop

            // RETRY_WAIT transitions
            assertThat(TaskStatus.RETRY_WAIT.canTransitionTo(TaskStatus.RUNNING)).isTrue();
            assertThat(TaskStatus.RETRY_WAIT.canTransitionTo(TaskStatus.CANCELLED)).isTrue();

            // CANCEL_REQUESTED transitions
            assertThat(TaskStatus.CANCEL_REQUESTED.canTransitionTo(TaskStatus.CANCELLED)).isTrue();
            assertThat(TaskStatus.CANCEL_REQUESTED.canTransitionTo(TaskStatus.COMPLETED)).isFalse();

            // DEAD_LETTER operator replay
            assertThat(TaskStatus.DEAD_LETTER.canTransitionTo(TaskStatus.PENDING)).isTrue();
            assertThat(TaskStatus.DEAD_LETTER.canTransitionTo(TaskStatus.RUNNING)).isFalse();

            // Terminal immutability
            assertThat(TaskStatus.COMPLETED.canTransitionTo(TaskStatus.PENDING)).isFalse();
            assertThat(TaskStatus.CANCELLED.canTransitionTo(TaskStatus.PENDING)).isFalse();
        }
    }

    @Nested
    @DisplayName("ExecutionStatus Immutability Invariants")
    class ExecutionStatusTests {

        @Test
        @DisplayName("Execution record is mutable strictly while RUNNING")
        void mutabilityRule() {
            assertThat(ExecutionStatus.RUNNING.isMutable()).isTrue();
            assertThat(ExecutionStatus.COMPLETED.isMutable()).isFalse();
            assertThat(ExecutionStatus.FAILED.isMutable()).isFalse();
            assertThat(ExecutionStatus.ABANDONED.isMutable()).isFalse();
            assertThat(ExecutionStatus.CANCELLED.isMutable()).isFalse();
        }

        @Test
        @DisplayName("Terminal statuses classification")
        void terminalClassification() {
            assertThat(ExecutionStatus.RUNNING.isTerminal()).isFalse();
            assertThat(ExecutionStatus.COMPLETED.isTerminal()).isTrue();
            assertThat(ExecutionStatus.FAILED.isTerminal()).isTrue();
            assertThat(ExecutionStatus.ABANDONED.isTerminal()).isTrue();
            assertThat(ExecutionStatus.CANCELLED.isTerminal()).isTrue();
        }
    }

    @Nested
    @DisplayName("TaskId and ExecutionId Value Object Verification")
    class IdentifierTests {

        @Test
        @DisplayName("TaskId validates null and formats correctly")
        void taskIdValidation() {
            UUID uuid = UUID.randomUUID();
            TaskId id = TaskId.of(uuid);
            assertThat(id.value()).isEqualTo(uuid);
            assertThat(id.toString()).isEqualTo(uuid.toString());

            assertThatThrownBy(() -> TaskId.of((UUID) null))
                    .isInstanceOf(DomainValidationException.class);

            assertThatThrownBy(() -> TaskId.of("not-a-uuid"))
                    .isInstanceOf(DomainValidationException.class);
        }

        @Test
        @DisplayName("ExecutionId validates null and formats correctly")
        void executionIdValidation() {
            UUID uuid = UUID.randomUUID();
            ExecutionId id = ExecutionId.of(uuid);
            assertThat(id.value()).isEqualTo(uuid);

            assertThatThrownBy(() -> ExecutionId.of((UUID) null))
                    .isInstanceOf(DomainValidationException.class);
        }
    }

    @Nested
    @DisplayName("TaskLease and Monotonic Fencing Token Invariants")
    class LeaseTests {

        @Test
        @DisplayName("Unassigned lease initializes with token 0 and null ownership")
        void unassignedLease() {
            TaskLease lease = TaskLease.unassigned();
            assertThat(lease.owner()).isNull();
            assertThat(lease.expiresAt()).isNull();
            assertThat(lease.fencingToken()).isEqualTo(0L);
            assertThat(lease.isValid(Instant.now())).isFalse();
        }

        @Test
        @DisplayName("Claiming a lease strictly increments the fencing token")
        void claimIncrementsFencingToken() {
            TaskLease unassigned = TaskLease.unassigned();
            Instant expiration1 = Instant.now().plus(30, ChronoUnit.SECONDS);

            TaskLease attempt1 = unassigned.claim("worker-1", expiration1);
            assertThat(attempt1.owner()).isEqualTo("worker-1");
            assertThat(attempt1.fencingToken()).isEqualTo(1L);
            assertThat(attempt1.isValid(Instant.now())).isTrue();

            Instant expiration2 = Instant.now().plus(30, ChronoUnit.SECONDS);
            TaskLease attempt2 = attempt1.claim("worker-2", expiration2);
            assertThat(attempt2.owner()).isEqualTo("worker-2");
            assertThat(attempt2.fencingToken()).isEqualTo(2L);
            assertThat(attempt2.fencingToken()).isGreaterThan(attempt1.fencingToken());
        }

        @Test
        @DisplayName("Release preserves fencing token for next attempt monotonicity")
        void releasePreservesToken() {
            TaskLease lease = TaskLease.unassigned().claim("worker-1", Instant.now().plus(30, ChronoUnit.SECONDS));
            TaskLease released = lease.release();
            assertThat(released.owner()).isNull();
            assertThat(released.expiresAt()).isNull();
            assertThat(released.fencingToken()).isEqualTo(1L);

            TaskLease nextClaim = released.claim("worker-2", Instant.now().plus(30, ChronoUnit.SECONDS));
            assertThat(nextClaim.fencingToken()).isEqualTo(2L);
        }
    }

    @Nested
    @DisplayName("RetryPolicy & Monotonic Attempt Numbering Invariants")
    class RetryPolicyTests {

        @Test
        @DisplayName("Satisfies chk_tasks_retries and chk_tasks_attempts database checks")
        void initialRetryPolicy() {
            RetryPolicy policy = RetryPolicy.defaultPolicy();
            assertThat(policy.retryCount()).isEqualTo(0);
            assertThat(policy.maxRetries()).isEqualTo(3);
            assertThat(policy.nextAttemptNumber()).isEqualTo(1);
            assertThat(policy.hasRetriesRemaining()).isTrue();
        }

        @Test
        @DisplayName("Replaying from DEAD_LETTER preserves lifetime nextAttemptNumber")
        void replayPreservesAttemptNumber() {
            RetryPolicy policy = new RetryPolicy(3, 3, 4);
            assertThat(policy.hasRetriesRemaining()).isFalse();

            // Replay from DLQ
            RetryPolicy replayed = policy.resetForReplay();
            assertThat(replayed.retryCount()).isEqualTo(0); // Reset for new retry lifecycle
            assertThat(replayed.maxRetries()).isEqualTo(3);
            assertThat(replayed.nextAttemptNumber()).isEqualTo(4); // PRESERVED: Lifetime monotonic invariant!
        }

        @Test
        @DisplayName("Claiming advances nextAttemptNumber monotonically")
        void claimAdvancesAttemptNumber() {
            RetryPolicy policy = RetryPolicy.defaultPolicy();
            RetryPolicy.ClaimResult result1 = policy.claimNextAttempt();
            assertThat(result1.assignedAttemptNumber()).isEqualTo(1);
            assertThat(result1.updatedPolicy().nextAttemptNumber()).isEqualTo(2);

            RetryPolicy.ClaimResult result2 = result1.updatedPolicy().claimNextAttempt();
            assertThat(result2.assignedAttemptNumber()).isEqualTo(2);
            assertThat(result2.updatedPolicy().nextAttemptNumber()).isEqualTo(3);
        }

        @Test
        @DisplayName("Violation of retry bounds throws DomainValidationException")
        void boundsValidation() {
            // retryCount > maxRetries + 1
            assertThatThrownBy(() -> new RetryPolicy(5, 3, 1))
                    .isInstanceOf(DomainValidationException.class)
                    .hasMessageContaining("cannot exceed maxRetries + 1");

            // negative retryCount
            assertThatThrownBy(() -> new RetryPolicy(-1, 3, 1))
                    .isInstanceOf(DomainValidationException.class);

            // nextAttemptNumber < 1
            assertThatThrownBy(() -> new RetryPolicy(0, 3, 0))
                    .isInstanceOf(DomainValidationException.class);
        }
    }
}

