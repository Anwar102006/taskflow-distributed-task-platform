package com.taskflow.domain.model;

import com.taskflow.domain.exception.DomainValidationException;
import com.taskflow.domain.exception.InvalidStateTransitionException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("TaskExecution Lifecycle & Immutability Verification")
class TaskExecutionLifecycleTests {

    @Test
    @DisplayName("Starts in RUNNING status with immutable identity fields")
    void startExecution() {
        UUID execId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        Instant leaseExp = Instant.now().plus(30, ChronoUnit.SECONDS);

        TaskExecution execution = TaskExecution.start(execId, taskId, "worker-1", 10L, 2, leaseExp);

        assertThat(execution.getId()).isEqualTo(execId);
        assertThat(execution.getTaskId()).isEqualTo(taskId);
        assertThat(execution.getWorkerId()).isEqualTo("worker-1");
        assertThat(execution.getFencingToken()).isEqualTo(10L);
        assertThat(execution.getAttemptNumber()).isEqualTo(2);
        assertThat(execution.getStatus()).isEqualTo(ExecutionStatus.RUNNING);
        assertThat(execution.getLeaseExpiresAt()).isEqualTo(leaseExp);
        assertThat(execution.getCompletedAt()).isNull();
    }

    @Test
    @DisplayName("Heartbeat renewal updates lease and heartbeat timestamps while RUNNING")
    void renewHeartbeatWhileRunning() {
        TaskExecution execution = TaskExecution.start(
                UUID.randomUUID(), UUID.randomUUID(), "worker-1", 1L, 1, Instant.now().plus(30, ChronoUnit.SECONDS)
        );

        Instant newExpiry = Instant.now().plus(60, ChronoUnit.SECONDS);
        execution.renewHeartbeat(newExpiry);

        assertThat(execution.getLeaseExpiresAt()).isEqualTo(newExpiry);
        assertThat(execution.getHeartbeatAt()).isNotNull();
    }

    @Test
    @DisplayName("Terminal completion freezes execution record; subsequent mutations are strictly rejected")
    void terminalImmutabilityEnforced() {
        TaskExecution execution = TaskExecution.start(
                UUID.randomUUID(), UUID.randomUUID(), "worker-1", 1L, 1, Instant.now().plus(30, ChronoUnit.SECONDS)
        );

        execution.complete();
        assertThat(execution.getStatus()).isEqualTo(ExecutionStatus.COMPLETED);
        assertThat(execution.getCompletedAt()).isNotNull();

        // Mutating a completed execution must throw InvalidStateTransitionException
        assertThatThrownBy(() -> execution.renewHeartbeat(Instant.now().plus(90, ChronoUnit.SECONDS)))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("Cannot renew heartbeat on terminal execution");

        assertThatThrownBy(execution::complete)
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("Cannot complete already terminal execution");

        assertThatThrownBy(() -> execution.fail("error", "stack"))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("Cannot record failure on already terminal execution");

        assertThatThrownBy(() -> execution.abandon("crash"))
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("Cannot abandon already terminal execution");

        assertThatThrownBy(execution::cancel)
                .isInstanceOf(InvalidStateTransitionException.class)
                .hasMessageContaining("Cannot cancel already terminal execution");
    }

    @Test
    @DisplayName("Execution validation rejects invalid attempt number or null identity")
    void executionInputValidation() {
        assertThatThrownBy(() -> TaskExecution.start(null, UUID.randomUUID(), "w1", 1L, 1, Instant.now()))
                .isInstanceOf(DomainValidationException.class);

        assertThatThrownBy(() -> TaskExecution.start(UUID.randomUUID(), null, "w1", 1L, 1, Instant.now()))
                .isInstanceOf(DomainValidationException.class);

        assertThatThrownBy(() -> TaskExecution.start(UUID.randomUUID(), UUID.randomUUID(), " ", 1L, 1, Instant.now()))
                .isInstanceOf(DomainValidationException.class);

        assertThatThrownBy(() -> TaskExecution.start(UUID.randomUUID(), UUID.randomUUID(), "w1", 1L, 0, Instant.now()))
                .isInstanceOf(DomainValidationException.class)
                .hasMessageContaining("attemptNumber must be >= 1");
    }
}

