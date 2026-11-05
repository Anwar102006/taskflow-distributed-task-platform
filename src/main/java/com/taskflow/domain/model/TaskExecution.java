package com.taskflow.domain.model;

import com.taskflow.domain.exception.DomainValidationException;
import com.taskflow.domain.exception.InvalidStateTransitionException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * TaskExecution Entity.
 * Represents a discrete attempt to execute a Task by a specific worker node.
 * <p>
 * Core Domain Invariant:
 * An execution record is mutable ONLY while status = RUNNING (for heartbeat pulses and lease renewal).
 * Once it transitions to a terminal state (COMPLETED, FAILED, ABANDONED, CANCELLED),
 * it becomes permanently immutable.
 */
@Entity
@Table(name = "task_executions")
public class TaskExecution {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "task_id", nullable = false, updatable = false)
    private UUID taskId;

    @Column(name = "worker_id", nullable = false, updatable = false, length = 64)
    private String workerId;

    @Column(name = "fencing_token", nullable = false, updatable = false)
    private long fencingToken;

    @Column(name = "attempt_number", nullable = false, updatable = false)
    private int attemptNumber;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private ExecutionStatus status;

    @Column(name = "started_at", nullable = false, updatable = false)
    private Instant startedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "heartbeat_at", nullable = false)
    private Instant heartbeatAt;

    @Column(name = "lease_expires_at", nullable = false)
    private Instant leaseExpiresAt;

    @Column(name = "error_message", columnDefinition = "TEXT")
    private String errorMessage;

    @Column(name = "error_stack_trace", columnDefinition = "TEXT")
    private String errorStackTrace;

    /**
     * Protected no-arg constructor for JPA/Hibernate.
     */
    protected TaskExecution() {
    }

    /**
     * Factory constructor for creating a new TaskExecution upon claim.
     */
    public static TaskExecution start(
            UUID executionId,
            UUID taskId,
            String workerId,
            long fencingToken,
            int attemptNumber,
            Instant leaseExpiresAt
    ) {
        if (executionId == null) {
            throw new DomainValidationException("executionId cannot be null");
        }
        if (taskId == null) {
            throw new DomainValidationException("taskId cannot be null");
        }
        if (workerId == null || workerId.isBlank()) {
            throw new DomainValidationException("workerId cannot be null or blank");
        }
        if (attemptNumber < 1) {
            throw new DomainValidationException("attemptNumber must be >= 1");
        }
        if (leaseExpiresAt == null) {
            throw new DomainValidationException("leaseExpiresAt cannot be null");
        }

        TaskExecution execution = new TaskExecution();
        execution.id = executionId;
        execution.taskId = taskId;
        execution.workerId = workerId;
        execution.fencingToken = fencingToken;
        execution.attemptNumber = attemptNumber;
        execution.status = ExecutionStatus.RUNNING;
        Instant now = Instant.now();
        execution.startedAt = now;
        execution.heartbeatAt = now;
        execution.leaseExpiresAt = leaseExpiresAt;
        execution.completedAt = null;
        execution.errorMessage = null;
        execution.errorStackTrace = null;
        return execution;
    }

    /**
     * Renews the execution lease timestamp and heartbeat pulse.
     * Enforces the immutability invariant: permitted ONLY while in RUNNING state.
     */
    public void renewHeartbeat(Instant newLeaseExpiresAt) {
        assertMutable("Cannot renew heartbeat on terminal execution");
        if (newLeaseExpiresAt == null) {
            throw new DomainValidationException("newLeaseExpiresAt cannot be null");
        }
        this.heartbeatAt = Instant.now();
        this.leaseExpiresAt = newLeaseExpiresAt;
    }

    /**
     * Marks execution as successfully completed.
     */
    public void complete() {
        assertMutable("Cannot complete already terminal execution");
        this.status = ExecutionStatus.COMPLETED;
        this.completedAt = Instant.now();
    }

    /**
     * Marks execution as failed.
     */
    public void fail(String errorMessage, String errorStackTrace) {
        assertMutable("Cannot record failure on already terminal execution");
        this.status = ExecutionStatus.FAILED;
        this.completedAt = Instant.now();
        this.errorMessage = errorMessage;
        this.errorStackTrace = errorStackTrace;
    }

    /**
     * Marks execution as abandoned (e.g. recovered by Zombie Reaper after lease expiration).
     */
    public void abandon(String reason) {
        assertMutable("Cannot abandon already terminal execution");
        this.status = ExecutionStatus.ABANDONED;
        this.completedAt = Instant.now();
        this.errorMessage = reason != null ? reason : "Execution abandoned due to expired lease or worker crash";
    }

    /**
     * Marks execution as cancelled.
     */
    public void cancel() {
        assertMutable("Cannot cancel already terminal execution");
        this.status = ExecutionStatus.CANCELLED;
        this.completedAt = Instant.now();
    }

    private void assertMutable(String errorMsg) {
        if (!this.status.isMutable()) {
            throw new InvalidStateTransitionException(this.status.name(), "MUTATION",
                    errorMsg + " (Execution ID: " + this.id + ", status: " + this.status + ")");
        }
    }

    // --- Getters ---

    public UUID getId() {
        return id;
    }

    public UUID getTaskId() {
        return taskId;
    }

    public String getWorkerId() {
        return workerId;
    }

    public long getFencingToken() {
        return fencingToken;
    }

    public int getAttemptNumber() {
        return attemptNumber;
    }

    public ExecutionStatus getStatus() {
        return status;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }

    public Instant getHeartbeatAt() {
        return heartbeatAt;
    }

    public Instant getLeaseExpiresAt() {
        return leaseExpiresAt;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public String getErrorStackTrace() {
        return errorStackTrace;
    }
}

