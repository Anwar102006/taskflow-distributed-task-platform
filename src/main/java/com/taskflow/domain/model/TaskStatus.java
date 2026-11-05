package com.taskflow.domain.model;

import java.util.EnumSet;
import java.util.Set;

/**
 * 7-State Finite State Machine (FSM) for TaskFlow Tasks.
 * In accordance with approved Architecture Revision 1.4.5:
 * PENDING, RUNNING, RETRY_WAIT, COMPLETED, DEAD_LETTER, CANCEL_REQUESTED, CANCELLED.
 */
public enum TaskStatus {

    /**
     * Active / Queued: Task is submitted and awaiting claim by an eligible worker.
     */
    PENDING,

    /**
     * In-Flight: Atomically claimed by a worker with an active lease and incremented fencing token.
     */
    RUNNING,

    /**
     * Delayed / Backoff: Task encountered a transient error; awaiting backoff window expiration.
     */
    RETRY_WAIT,

    /**
     * Terminal: Task finished successfully. Result payload durably committed.
     */
    COMPLETED,

    /**
     * Terminal / Quarantined: Task exhausted all retry attempts or suffered non-retryable failure.
     */
    DEAD_LETTER,

    /**
     * In-Flight / Aborting: Client requested cancellation while running; interrupt signal emitted.
     */
    CANCEL_REQUESTED,

    /**
     * Terminal: Task cleanly cancelled before claim or aborted cooperatively during execution.
     */
    CANCELLED;

    private static final Set<TaskStatus> TERMINAL_STATES = EnumSet.of(COMPLETED, DEAD_LETTER, CANCELLED);
    private static final Set<TaskStatus> CLAIMABLE_STATES = EnumSet.of(PENDING, RETRY_WAIT);
    private static final Set<TaskStatus> IN_FLIGHT_STATES = EnumSet.of(RUNNING, CANCEL_REQUESTED);

    /**
     * Checks if this status is a terminal state.
     * Terminal tasks have no active lease and cannot undergo further state transitions
     * (except DEAD_LETTER -> PENDING via explicit operator replay).
     */
    public boolean isTerminal() {
        return TERMINAL_STATES.contains(this);
    }

    /**
     * Checks if a task in this status is eligible for worker polling claim.
     */
    public boolean isClaimable() {
        return CLAIMABLE_STATES.contains(this);
    }

    /**
     * Checks if a task in this status is currently in-flight under a worker lease.
     */
    public boolean isInFlight() {
        return IN_FLIGHT_STATES.contains(this);
    }

    /**
     * Enforces the formal 7-state FSM transition validation matrix.
     *
     * @param target the target state
     * @return true if the transition is architecturally permitted
     */
    public boolean canTransitionTo(TaskStatus target) {
        if (target == null) {
            return false;
        }
        return switch (this) {
            case PENDING -> target == RUNNING || target == CANCELLED;
            case RUNNING -> target == COMPLETED
                    || target == RETRY_WAIT
                    || target == DEAD_LETTER
                    || target == CANCEL_REQUESTED
                    || target == RUNNING; // Heartbeat lease renewal self-transition
            case RETRY_WAIT -> target == RUNNING || target == CANCELLED;
            case CANCEL_REQUESTED -> target == CANCELLED;
            case DEAD_LETTER -> target == PENDING; // Operator manual replay
            case COMPLETED, CANCELLED -> false; // Strict terminal states
        };
    }
}

