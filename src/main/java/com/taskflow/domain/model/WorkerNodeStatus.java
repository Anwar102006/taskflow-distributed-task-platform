package com.taskflow.domain.model;

/**
 * Worker Node Lifecycle Status.
 * Bound to database CHECK constraint: chk_worker_status.
 */
public enum WorkerNodeStatus {
    ACTIVE,
    DRAINING,
    UNHEALTHY,
    TERMINATED
}

