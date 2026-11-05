package com.taskflow.domain.model;

import com.taskflow.domain.exception.DomainValidationException;

import java.io.Serializable;

/**
 * Value object governing task retry parameters and attempt numbering.
 * <p>
 * Core Distributed Invariants:
 * 1. retryCount must satisfy: 0 <= retryCount <= maxRetries + 1 (PostgreSQL check: chk_tasks_retries).
 * 2. nextAttemptNumber must satisfy: nextAttemptNumber >= 1 (PostgreSQL check: chk_tasks_attempts).
 * 3. Lifetime attempt numbering is independent of retry count:
 *    When replaying from DEAD_LETTER, retryCount is reset to 0, but nextAttemptNumber is NEVER reset.
 *    This guarantees unique (task_id, attempt_number) pairs across the entire history of the task.
 */
public record RetryPolicy(
        int retryCount,
        int maxRetries,
        int nextAttemptNumber
) implements Serializable {

    public RetryPolicy {
        if (retryCount < 0) {
            throw new DomainValidationException("retryCount cannot be negative: " + retryCount);
        }
        if (maxRetries < 0) {
            throw new DomainValidationException("maxRetries cannot be negative: " + maxRetries);
        }
        if (retryCount > maxRetries + 1) {
            throw new DomainValidationException(String.format(
                    "retryCount (%d) cannot exceed maxRetries + 1 (%d)", retryCount, maxRetries + 1));
        }
        if (nextAttemptNumber < 1) {
            throw new DomainValidationException("nextAttemptNumber must be >= 1: " + nextAttemptNumber);
        }
    }

    /**
     * Default retry policy for newly submitted tasks.
     */
    public static RetryPolicy defaultPolicy() {
        return new RetryPolicy(0, 3, 1);
    }

    public static RetryPolicy of(int maxRetries) {
        return new RetryPolicy(0, maxRetries, 1);
    }

    /**
     * Checks if further retry attempts remain before entering DEAD_LETTER.
     */
    public boolean hasRetriesRemaining() {
        return retryCount < maxRetries;
    }

    /**
     * Records a failure: increments retryCount and keeps attempt counter.
     */
    public RetryPolicy recordFailure() {
        return new RetryPolicy(this.retryCount + 1, this.maxRetries, this.nextAttemptNumber);
    }

    /**
     * Advances the monotonic attempt number when a worker claims the task.
     * Returns the attempt number to be assigned to the new execution record,
     * along with the updated RetryPolicy with nextAttemptNumber incremented.
     */
    public ClaimResult claimNextAttempt() {
        int currentAttempt = this.nextAttemptNumber;
        RetryPolicy nextPolicy = new RetryPolicy(this.retryCount, this.maxRetries, this.nextAttemptNumber + 1);
        return new ClaimResult(currentAttempt, nextPolicy);
    }

    /**
     * Resets retry count upon manual operator replay from DEAD_LETTER.
     * Crucially: nextAttemptNumber is PRESERVED, ensuring no collision with historical executions.
     */
    public RetryPolicy resetForReplay() {
        return new RetryPolicy(0, this.maxRetries, this.nextAttemptNumber);
    }

    public record ClaimResult(int assignedAttemptNumber, RetryPolicy updatedPolicy) {}
}

