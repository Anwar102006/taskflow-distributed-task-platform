package com.taskflow.domain.model;

/**
 * Status of an idempotency key reservation.
 * Bound to database CHECK constraint: chk_idemp_status.
 */
public enum IdempotencyStatus {
    PENDING,
    COMPLETED,
    FAILED
}

