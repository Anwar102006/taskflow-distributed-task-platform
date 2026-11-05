package com.taskflow.domain.model;

import java.util.EnumSet;
import java.util.Set;

/**
 * Historical Execution Attempt Status.
 * A task_executions record is mutable ONLY while status = RUNNING (for heartbeats).
 * Once transitioned to a terminal status (COMPLETED, FAILED, ABANDONED, CANCELLED),
 * it becomes permanently immutable.
 */
public enum ExecutionStatus {

    /**
     * In-Flight: Active attempt under lease renewal.
     */
    RUNNING,

    /**
     * Terminal: Execution finished successfully.
     */
    COMPLETED,

    /**
     * Terminal: Execution encountered an error (retryable or non-retryable).
     */
    FAILED,

    /**
     * Terminal: Worker crashed, missed lease heartbeat, and was reaped by Zombie Reaper.
     */
    ABANDONED,

    /**
     * Terminal: Execution was aborted due to cooperative cancellation or worker shutdown.
     */
    CANCELLED;

    private static final Set<ExecutionStatus> TERMINAL_STATES = EnumSet.of(COMPLETED, FAILED, ABANDONED, CANCELLED);

    /**
     * Checks if this execution status is terminal.
     */
    public boolean isTerminal() {
        return TERMINAL_STATES.contains(this);
    }

    /**
     * In accordance with Architecture specification: mutable only while RUNNING.
     */
    public boolean isMutable() {
        return this == RUNNING;
    }
}

