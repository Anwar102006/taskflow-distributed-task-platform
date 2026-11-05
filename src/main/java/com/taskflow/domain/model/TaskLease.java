package com.taskflow.domain.model;

import com.taskflow.domain.exception.DomainValidationException;

import java.io.Serializable;
import java.time.Instant;

/**
 * Value object representing a distributed worker lease and fencing token.
 * <p>
 * Core Distributed Invariants:
 * 1. Fencing tokens are monotonically increasing.
 * 2. An execution lease expires strictly at leaseExpiresAt.
 * 3. Once a task reaches a terminal state, its lease is cleared.
 */
public record TaskLease(
        String owner,
        Instant expiresAt,
        long fencingToken
) implements Serializable {

    public TaskLease {
        if (fencingToken < 0) {
            throw new DomainValidationException("Fencing token cannot be negative: " + fencingToken);
        }
    }

    /**
     * Creates an unassigned lease (initial state before claim).
     */
    public static TaskLease unassigned() {
        return new TaskLease(null, null, 0L);
    }

    /**
     * Checks if this lease is currently assigned and unexpired relative to the given timestamp.
     */
    public boolean isValid(Instant now) {
        return owner != null && expiresAt != null && expiresAt.isAfter(now);
    }

    /**
     * Creates a newly acquired or renewed lease with a monotonically incremented fencing token.
     */
    public TaskLease claim(String newOwner, Instant newExpiresAt) {
        if (newOwner == null || newOwner.isBlank()) {
            throw new DomainValidationException("Lease owner cannot be null or blank");
        }
        if (newExpiresAt == null) {
            throw new DomainValidationException("Lease expiration cannot be null");
        }
        // Fencing token is strictly incremented
        return new TaskLease(newOwner, newExpiresAt, this.fencingToken + 1);
    }

    /**
     * Renews the lease expiration timestamp under the same owner and current fencing token.
     */
    public TaskLease renew(Instant newExpiresAt) {
        if (owner == null) {
            throw new DomainValidationException("Cannot renew an unassigned lease");
        }
        if (newExpiresAt == null) {
            throw new DomainValidationException("New lease expiration cannot be null");
        }
        return new TaskLease(this.owner, newExpiresAt, this.fencingToken);
    }

    /**
     * Releases the lease upon completion or failure.
     * The fencing token is preserved to maintain monotonicity for subsequent attempts.
     */
    public TaskLease release() {
        return new TaskLease(null, null, this.fencingToken);
    }
}

