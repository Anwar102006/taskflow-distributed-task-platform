package com.taskflow.domain.model;

import com.taskflow.domain.exception.DomainValidationException;
import com.taskflow.domain.exception.InvalidStateTransitionException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Task Aggregate Root.
 * Represents the lifecycle, priority, payload, and distributed lease ownership
 * of an asynchronous execution unit.
 */
@Entity
@Table(name = "tasks")
public class Task {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "task_type", nullable = false, length = 64)
    private String taskType;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private TaskStatus status;

    @Column(name = "priority_rank", nullable = false)
    private short priorityRank;

    @Enumerated(EnumType.STRING)
    @Column(name = "priority", nullable = false, length = 16)
    private TaskPriority priority;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "payload", nullable = false, columnDefinition = "jsonb")
    private String payload;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "result", columnDefinition = "jsonb")
    private String result;

    @Column(name = "scheduled_at", nullable = false)
    private Instant scheduledAt;

    @Column(name = "timeout_seconds", nullable = false)
    private int timeoutSeconds;

    @Column(name = "retry_count", nullable = false)
    private int retryCount;

    @Column(name = "max_retries", nullable = false)
    private int maxRetries;

    @Column(name = "next_attempt_number", nullable = false)
    private int nextAttemptNumber;

    @Column(name = "current_execution_id")
    private UUID currentExecutionId;

    @Column(name = "lease_owner", length = 64)
    private String leaseOwner;

    @Column(name = "lease_expires_at")
    private Instant leaseExpiresAt;

    @Column(name = "fencing_token", nullable = false)
    private long fencingToken;

    @Column(name = "created_by", nullable = false, length = 64)
    private String createdBy;

    @Column(name = "tenant_id", nullable = false, length = 64)
    private String tenantId;

    @Column(name = "created_by_key_id")
    private UUID createdByKeyId;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /**
     * Protected no-arg constructor for JPA/Hibernate.
     */
    protected Task() {
    }

    /**
     * Factory constructor for creating a new Task submission.
     */
    public static Task create(
            String taskType,
            TaskPriority priority,
            String payload,
            Instant scheduledAt,
            int timeoutSeconds,
            int maxRetries,
            String createdBy
    ) {
        return create(taskType, priority, payload, scheduledAt, timeoutSeconds, maxRetries, createdBy, "default", null);
    }

    /**
     * Factory constructor for creating a new authenticated, tenant-scoped Task submission.
     */
    public static Task create(
            String taskType,
            TaskPriority priority,
            String payload,
            Instant scheduledAt,
            int timeoutSeconds,
            int maxRetries,
            String createdBy,
            String tenantId,
            UUID createdByKeyId
    ) {
        if (taskType == null || taskType.isBlank()) {
            throw new DomainValidationException("taskType cannot be null or blank");
        }
        TaskPriority safePriority = priority != null ? priority : TaskPriority.NORMAL;
        Instant safeScheduledAt = scheduledAt != null ? scheduledAt : Instant.now();
        int safeTimeout = timeoutSeconds > 0 ? timeoutSeconds : 300;
        int safeMaxRetries = Math.max(0, maxRetries);
        String safeCreatedBy = (createdBy != null && !createdBy.isBlank()) ? createdBy : "SYSTEM";
        String safeTenantId = (tenantId != null && !tenantId.isBlank()) ? tenantId : "default";
        String safePayload = (payload != null && !payload.isBlank()) ? payload : "{}";

        Task task = new Task();
        task.id = UUID.randomUUID();
        task.taskType = taskType;
        task.status = TaskStatus.PENDING;
        task.priority = safePriority;
        task.priorityRank = safePriority.getRank();
        task.payload = safePayload;
        task.result = null;
        task.scheduledAt = safeScheduledAt;
        task.timeoutSeconds = safeTimeout;
        task.retryCount = 0;
        task.maxRetries = safeMaxRetries;
        task.nextAttemptNumber = 1;
        task.currentExecutionId = null;
        task.leaseOwner = null;
        task.leaseExpiresAt = null;
        task.fencingToken = 0L;
        task.createdBy = safeCreatedBy;
        task.tenantId = safeTenantId;
        task.createdByKeyId = createdByKeyId;
        task.version = 0L;
        Instant now = Instant.now();
        task.createdAt = now;
        task.updatedAt = now;

        task.validateInvariants();
        return task;
    }

    // --- Domain Lifecycle Invariants & State Transitions ---

    /**
     * Transitions task status according to the 7-state finite state machine.
     * Private to encapsulate lifecycle transitions and ensure all state mutations
     * flow exclusively through semantic methods (claim, complete, fail, requestCancellation, cancel, replayFromDeadLetter).
     */
    private void transitionTo(TaskStatus newStatus) {
        Objects.requireNonNull(newStatus, "newStatus cannot be null");
        if (this.status == TaskStatus.DEAD_LETTER && newStatus == TaskStatus.PENDING) {
            throw new InvalidStateTransitionException(this.status.name(), newStatus.name(),
                    String.format("Direct transition from DEAD_LETTER to PENDING via transitionTo() is prohibited; callers must invoke replayFromDeadLetter() to enforce counter and lifecycle reset invariants (Task %s)", this.id));
        }
        if (!this.status.canTransitionTo(newStatus)) {
            throw new InvalidStateTransitionException(this.status.name(), newStatus.name(),
                    String.format("State transition not allowed by TaskFlow lifecycle matrix (Task %s)", this.id));
        }
        applyStatusTransition(newStatus);
    }

    private void applyStatusTransition(TaskStatus newStatus) {
        this.status = newStatus;
        this.updatedAt = Instant.now();

        if (newStatus.isTerminal()) {
            // Invariant: Terminal tasks MUST have null lease owner and null lease expiration
            this.leaseOwner = null;
            this.leaseExpiresAt = null;
        }
    }

    /**
     * Atomically claims the task by a worker.
     * Invariants:
     * - Fencing token is monotonically incremented (+1).
     * - Attempt number is assigned from nextAttemptNumber, which is then incremented.
     * - Task transitions from PENDING or RETRY_WAIT to RUNNING.
     */
    public int claim(String workerId, UUID executionId, Instant leaseExpiration) {
        if (!this.status.isClaimable()) {
            throw new InvalidStateTransitionException(this.status.name(), TaskStatus.RUNNING.name(),
                    "Only PENDING or RETRY_WAIT tasks can be claimed");
        }
        if (workerId == null || workerId.isBlank()) {
            throw new DomainValidationException("workerId cannot be null or blank");
        }
        if (executionId == null) {
            throw new DomainValidationException("executionId cannot be null");
        }
        if (leaseExpiration == null) {
            throw new DomainValidationException("leaseExpiration cannot be null");
        }

        transitionTo(TaskStatus.RUNNING);
        int assignedAttempt = this.nextAttemptNumber;
        this.nextAttemptNumber++;
        this.fencingToken++;
        this.currentExecutionId = executionId;
        this.leaseOwner = workerId;
        this.leaseExpiresAt = leaseExpiration;
        this.updatedAt = Instant.now();

        validateInvariants();
        return assignedAttempt;
    }

    /**
     * Renews the active worker lease via periodic heartbeat.
     */
    public void renewHeartbeat(Instant newLeaseExpiration) {
        if (this.status != TaskStatus.RUNNING && this.status != TaskStatus.CANCEL_REQUESTED) {
            throw new InvalidStateTransitionException(this.status.name(), this.status.name(),
                    "Cannot renew heartbeat for task not in RUNNING or CANCEL_REQUESTED status");
        }
        if (newLeaseExpiration == null) {
            throw new DomainValidationException("newLeaseExpiration cannot be null");
        }
        this.leaseExpiresAt = newLeaseExpiration;
        this.updatedAt = Instant.now();
    }

    /**
     * Fenced task completion.
     */
    public void complete(String resultPayload) {
        if (this.status != TaskStatus.RUNNING) {
            throw new InvalidStateTransitionException(this.status.name(), TaskStatus.COMPLETED.name(),
                    "Only RUNNING tasks can transition to COMPLETED");
        }
        this.result = resultPayload != null ? resultPayload : "{}";
        transitionTo(TaskStatus.COMPLETED);
    }

    /**
     * Fenced failure handling.
     * Transitions to RETRY_WAIT if retries remain and error is retryable,
     * otherwise transitions to DEAD_LETTER.
     */
    public void fail(boolean retryable, Instant nextScheduledTime) {
        if (this.status != TaskStatus.RUNNING) {
            throw new InvalidStateTransitionException(this.status.name(), "FAILED",
                    "Only RUNNING tasks can record failure");
        }
        this.retryCount++;
        if (retryable && this.retryCount <= this.maxRetries) {
            transitionTo(TaskStatus.RETRY_WAIT);
            this.scheduledAt = nextScheduledTime != null ? nextScheduledTime : Instant.now();
        } else {
            transitionTo(TaskStatus.DEAD_LETTER);
        }
        this.leaseOwner = null;
        this.leaseExpiresAt = null;
        this.updatedAt = Instant.now();
        validateInvariants();
    }

    /**
     * Requests cancellation while task is executing.
     */
    public void requestCancellation() {
        if (this.status != TaskStatus.RUNNING) {
            throw new InvalidStateTransitionException(this.status.name(), TaskStatus.CANCEL_REQUESTED.name(),
                    "Cancellation request can only be set on RUNNING tasks");
        }
        transitionTo(TaskStatus.CANCEL_REQUESTED);
    }

    /**
     * Finalizes cancellation.
     */
    public void cancel() {
        if (this.status != TaskStatus.PENDING &&
            this.status != TaskStatus.RETRY_WAIT &&
            this.status != TaskStatus.CANCEL_REQUESTED) {
            throw new InvalidStateTransitionException(this.status.name(), TaskStatus.CANCELLED.name(),
                    "Cannot cancel task from status: " + this.status);
        }
        transitionTo(TaskStatus.CANCELLED);
    }

    /**
     * Operator manual replay from DEAD_LETTER.
     * Invariants:
     * - Status resets to PENDING (authorized solely via this replay method).
     * - retryCount resets to 0.
     * - nextAttemptNumber is PRESERVED without modification (monotonic lifetime attempt invariant).
     * - leaseOwner, leaseExpiresAt, currentExecutionId are cleared.
     * - Historical execution records are preserved.
     */
    public void replayFromDeadLetter(Instant newScheduledAt) {
        if (this.status != TaskStatus.DEAD_LETTER) {
            throw new InvalidStateTransitionException(this.status.name(), TaskStatus.PENDING.name(),
                    String.format("Only DEAD_LETTER tasks can be replayed; current status: %s (Task %s)", this.status, this.id));
        }
        applyStatusTransition(TaskStatus.PENDING);
        this.retryCount = 0;
        this.scheduledAt = newScheduledAt != null ? newScheduledAt : Instant.now();
        this.leaseOwner = null;
        this.leaseExpiresAt = null;
        this.currentExecutionId = null;
        this.updatedAt = Instant.now();
        validateInvariants();
    }

    /**
     * Enforces core domain and database CHECK constraint invariants.
     */
    public void validateInvariants() {
        if (priority == null || priorityRank != priority.getRank()) {
            throw new DomainValidationException("Priority and priority_rank mismatch: " + priority + " vs " + priorityRank);
        }
        if (retryCount < 0 || maxRetries < 0 || retryCount > maxRetries + 1) {
            throw new DomainValidationException(String.format(
                    "Violation of chk_tasks_retries: retryCount=%d, maxRetries=%d", retryCount, maxRetries));
        }
        if (nextAttemptNumber < 1) {
            throw new DomainValidationException("Violation of chk_tasks_attempts: nextAttemptNumber=" + nextAttemptNumber);
        }
        if (fencingToken < 0) {
            throw new DomainValidationException("Fencing token cannot be negative: " + fencingToken);
        }
        if (status.isTerminal()) {
            if (leaseOwner != null || leaseExpiresAt != null) {
                throw new DomainValidationException("Terminal task cannot hold active lease parameters");
            }
        }
        if (tenantId == null || tenantId.isBlank() || tenantId.length() > 64) {
            throw new DomainValidationException("tenantId must be non-blank and at most 64 characters");
        }
        if (createdBy == null || createdBy.isBlank() || createdBy.length() > 64) {
            throw new DomainValidationException("createdBy must be non-blank and at most 64 characters");
        }
    }

    // --- Getters ---

    public UUID getId() {
        return id;
    }

    public String getTaskType() {
        return taskType;
    }

    public TaskStatus getStatus() {
        return status;
    }

    public short getPriorityRank() {
        return priorityRank;
    }

    public TaskPriority getPriority() {
        return priority;
    }

    public String getPayload() {
        return payload;
    }

    public String getResult() {
        return result;
    }

    public Instant getScheduledAt() {
        return scheduledAt;
    }

    public int getTimeoutSeconds() {
        return timeoutSeconds;
    }

    public int getRetryCount() {
        return retryCount;
    }

    public int getMaxRetries() {
        return maxRetries;
    }

    public int getNextAttemptNumber() {
        return nextAttemptNumber;
    }

    public UUID getCurrentExecutionId() {
        return currentExecutionId;
    }

    public String getLeaseOwner() {
        return leaseOwner;
    }

    public Instant getLeaseExpiresAt() {
        return leaseExpiresAt;
    }

    public long getFencingToken() {
        return fencingToken;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public String getTenantId() {
        return tenantId;
    }

    public UUID getCreatedByKeyId() {
        return createdByKeyId;
    }

    public long getVersion() {
        return version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}

