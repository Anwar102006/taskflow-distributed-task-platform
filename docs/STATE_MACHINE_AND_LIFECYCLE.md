# TaskFlow: Task Lifecycle State Machine & Worker Execution Lifecycle

**Document Version:** 1.4.5  
**Status:** Architecture Revision 1.4.5 — Final Cancellation and Documentation Consistency Audit  
**Author:** Principal Backend Engineer & Distributed Systems Architect  
**Project:** TaskFlow - Distributed Task Processing and Automation Platform  

---

## 1. Task Lifecycle State Machine (Revision 1.4)

The Task lifecycle in TaskFlow is governed by a deterministic, formal Finite State Machine (FSM). 

*Core Architectural Invariant on `FAILED`:* `FAILED` is strictly an **execution-history outcome** (`task_executions.status = 'FAILED'`). The task aggregate on the `tasks` table transitions directly and atomically from `RUNNING` to either `RETRY_WAIT` (if `retry_count < max_retries` and error is retryable) or `DEAD_LETTER` (if retries are exhausted or error is non-retryable). This eliminates phantom intermediate states and guarantees atomic retry calculations.

### 1.1 State Definitions (`tasks` Table)

| State | Type | Description |
| :--- | :--- | :--- |
| `PENDING` | Active / Queued | Task is registered and awaiting execution. Eligible when `scheduled_at <= CLOCK_TIMESTAMP()`. |
| `RUNNING` | In-Flight | Task has been atomically claimed by an active worker under an active lease and fencing token. |
| `RETRY_WAIT` | Delayed / Backoff | Task encountered a transient retryable failure; waiting for backoff delay before returning to claimable eligibility. |
| `COMPLETED` | Terminal | Task finished successfully. Result payload and generated artifacts are durably persisted. |
| `DEAD_LETTER` | Terminal / Quarantined | Task exhausted all retry attempts or suffered a fatal non-retryable failure. Requires manual triage. |
| `CANCEL_REQUESTED` | In-Flight / Aborting | Client requested cancellation while task is executing. Cross-process cancellation signal emitted. |
| `CANCELLED` | Terminal | Task was cleanly cancelled prior to claim or aborted cooperatively during execution. |

### 1.2 State Transition Diagram

```mermaid
stateDiagram-v2
    [*] --> PENDING: Submit Task (Immediate or Delayed via scheduled_at)

    PENDING --> RUNNING: Worker Claims Lease (FOR UPDATE SKIP LOCKED)
    PENDING --> CANCELLED: User Cancels (Prior to Claim)

    RUNNING --> COMPLETED: Execution Succeeds & Lease Valid (Linearization Point)
    RUNNING --> RETRY_WAIT: Handler Throws Retryable Error & Retries Remaining
    RUNNING --> DEAD_LETTER: Handler Throws Non-Retryable Error OR Retries Exhausted
    RUNNING --> CANCEL_REQUESTED: User Cancels Running Task (Linearization Point)
    RUNNING --> RUNNING: Heartbeat Renews Lease (If lease_expires_at >= NOW)

    RETRY_WAIT --> RUNNING: Worker Claims Lease (when scheduled_at <= NOW)
    RETRY_WAIT --> CANCELLED: User Cancels while in Retry Backoff

    CANCEL_REQUESTED --> CANCELLED: Worker Acknowledges & Finalizes Cleanup (Lease Valid)
    CANCEL_REQUESTED --> CANCELLED: Zombie Reaper Recovers Abandoned Cancellation (Lease Expired)

    DEAD_LETTER --> PENDING: Operator Replays Task (Reset retry_count, Monotonic Attempt Preserved)

    COMPLETED --> [*]
    CANCELLED --> [*]
    DEAD_LETTER --> [*]
```

### 1.3 State Transition Validation Matrix

| From State | To State | Trigger / Condition | Concurrency & Invariant Enforcement |
| :--- | :--- | :--- | :--- |
| `NONE` | `PENDING` | Client submits task via `POST /api/v1/tasks`. | Initial submission. `retry_count = 0`, `next_attempt_number = 1`, `fencing_token = 0`. |
| `PENDING` | `RUNNING` | Worker claims batch via `SKIP LOCKED`. | Semaphore permits held; `execution_id` generated per row; `next_attempt_number` assigned & incremented; `fencing_token + 1`. |
| `PENDING` | `CANCELLED` | Client requests `/cancel` prior to claim. | Atomic update: `status = 'CANCELLED'`. Terminal state. |
| `RUNNING` | `COMPLETED` | Handler finishes successfully. | **Linearization Point:** Fenced atomic commit requires `status = 'RUNNING'` and `lease_expires_at >= CLOCK_TIMESTAMP()`. |
| `RUNNING` | `RETRY_WAIT` | Handler throws retryable error (`retry_count < max_retries`). | `retry_count + 1`, `scheduled_at = CLOCK_TIMESTAMP() + backoff_jitter`, execution status = `FAILED`. |
| `RUNNING` | `DEAD_LETTER` | Non-retryable error OR `retry_count >= max_retries`. | `retry_count + 1`, execution status = `FAILED`, lease cleared. |
| `RUNNING` | `CANCEL_REQUESTED` | Client requests `/cancel` while in-flight. | **Linearization Point:** Status set to `CANCEL_REQUESTED`; `NOTIFY task_cancellation` emitted. |
| `CANCEL_REQUESTED` | `CANCELLED` | Worker catches interrupt / exits cleanly. | Worker finalizes execution: requires `lease_expires_at >= CLOCK_TIMESTAMP()`. `tasks.status = 'CANCELLED'`, execution status = `CANCELLED`. |
| `CANCEL_REQUESTED` | `CANCELLED` | Worker crashed / lease expired. | Zombie Reaper forces finalization to `CANCELLED`; execution status = `ABANDONED`. |
| `RETRY_WAIT` | `RUNNING` | Database clock satisfies `scheduled_at <= NOW`. | Claimed by worker. Increments `fencing_token`. New `task_executions` attempt assigned `next_attempt_number`. |
| `RETRY_WAIT` | `CANCELLED` | Client requests `/cancel` while waiting. | Immediate transition to `CANCELLED`. |
| `DEAD_LETTER` | `PENDING` | Operator triggers `/replay` API. | `retry_count` reset to 0; `scheduled_at = CLOCK_TIMESTAMP()`; `next_attempt_number` NOT reset; history preserved. |

### 1.4 Terminal-State Invariants
Once a task enters a terminal state (`COMPLETED`, `DEAD_LETTER`, `CANCELLED`):
1. `lease_owner` MUST be `NULL`.
2. `lease_expires_at` MUST be `NULL`.
3. No further state transitions are permitted (except `DEAD_LETTER` -> `PENDING` via explicit operator replay).
4. No worker heartbeat, completion, or failure operation may modify a terminal task.

---

## 2. Cancellation Versus Completion Race (Deterministic Linearization Point)

When a client submits a cancellation request while a worker is completing a task, a race condition occurs. TaskFlow resolves this deterministically using the **atomic database state transition on the `tasks` row lock as the linearization point**:

```mermaid
sequenceDiagram
    autonumber
    actor Client as API Client
    participant API as TaskFlow API Node
    participant DB as PostgreSQL (Linearization Point)
    participant Worker as Worker Node

    Note over DB: Task status is RUNNING
    
    par Race Condition
        Worker->>DB: UPDATE tasks SET status='COMPLETED' WHERE id=:id AND status='RUNNING'
    and
        API->>DB: UPDATE tasks SET status='CANCEL_REQUESTED' WHERE id=:id AND status='RUNNING'
    end

    alt Case 1: Worker Completion Commits First
        Note over DB: Worker acquires row lock first -> status commits to COMPLETED
        DB-->>Worker: 1 row updated (SUCCESS)
        Note over DB: API executes update -> WHERE status='RUNNING' matches 0 rows!
        DB-->>API: 0 rows updated
        API-->>Client: HTTP 409 Conflict ("Task already completed")
    else Case 2: Cancellation Request Commits First
        Note over DB: API acquires row lock first -> status commits to CANCEL_REQUESTED
        DB-->>API: 1 row updated
        API-->>Client: HTTP 202 Accepted ("Cancellation Requested")
        Note over DB: Worker executes completion -> WHERE status='RUNNING' matches 0 rows!
        DB-->>Worker: 0 rows updated (REJECTED)
        Note over Worker: Worker detects completion rejection, catches cancellation, and finalizes CANCELLED
    end
```

### Deterministic Rules:
1. **Completion Linearization:** The completion SQL strictly requires `status = 'RUNNING'`. If cancellation committed `status = 'CANCEL_REQUESTED'` first, ordinary completion matches **0 rows and is rejected**. We do not infer that a worker completed before cancellation merely because it submits completion afterward.
2. **Cancellation Linearization:** If completion committed `status = 'COMPLETED'` first, the cancellation query matches **0 rows**. The API returns HTTP 409 Conflict.
3. **Cancellation Finalization & Reaper:** Once in `CANCEL_REQUESTED`, only the holding worker (if lease is valid) or the Zombie Reaper (if lease expired) can transition the task to `CANCELLED`.

---

## 3. Complete Application Transaction Service Implementation

Every operation updating both `tasks` and `task_executions` is executed within a single database transaction with explicit affected-row count verification and rollback enforcement.

### Transaction Rollback Behavior & Exception Handling
By default in Spring, `@Transactional` rolls back only on unchecked exceptions (`RuntimeException` and `Error`). In TaskFlow, all coordination methods are declared with `@Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Throwable.class)`. Any checked exception, database constraint failure, or custom atomicity exception forces an immediate, complete database rollback.

```java
package com.taskflow.worker.service;

import com.taskflow.domain.exception.*;
import com.taskflow.worker.model.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

@Service
public class TaskCoordinationService {

    private final TaskRepository taskRepository;
    private final TaskExecutionRepository executionRepository;

    public TaskCoordinationService(TaskRepository taskRepository, TaskExecutionRepository executionRepository) {
        this.taskRepository = taskRepository;
        this.executionRepository = executionRepository;
    }

    /**
     * 1. BATCH CLAIM TRANSACTION
     * Atomically locks tasks, generates per-row execution UUIDs, increments fencing tokens,
     * assigns monotonic attempt numbers, and creates execution records.
     * Delegates to lane-specific native repository queries with literal priority predicates.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Throwable.class)
    public List<ClaimedTaskRecord> claimBatch(PriorityLane lane, String workerId, int batchSize) {
        // Execute lane-specific atomic multi-step CTE with literal priority predicate
        List<ClaimedTaskRecord> claimedBatch = switch (lane) {
            case HIGH -> taskRepository.claimHighPriorityBatch(workerId, batchSize);
            case NORMAL -> taskRepository.claimNormalPriorityBatch(workerId, batchSize);
            case LOW -> taskRepository.claimLowPriorityBatch(workerId, batchSize);
        };

        // Explicit Empty Claim Case
        if (claimedBatch.isEmpty()) {
            return Collections.emptyList();
        }

        // Verification Invariant: Every claimed task MUST have exactly one corresponding execution record
        int tasksClaimedCount = claimedBatch.get(0).getTasksClaimedCount();
        int execsInsertedCount = claimedBatch.get(0).getExecsInsertedCount();

        if (tasksClaimedCount != execsInsertedCount || tasksClaimedCount != claimedBatch.size()) {
            throw new BatchClaimAtomicityException(String.format(
                "Batch claim atomicity violation in lane %s: claimed %d tasks but inserted %d execution records. Rolling back entire batch.",
                lane, tasksClaimedCount, execsInsertedCount
            ));
        }

        return claimedBatch;
    }

    /**
     * 2. HEARTBEAT TRANSACTION
     * Extends lease, updates execution heartbeat, and returns task status to detect CANCEL_REQUESTED.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Throwable.class)
    public HeartbeatResponse renewHeartbeat(UUID taskId, UUID executionId, long fencingToken, String workerId) {
        HeartbeatResult result = taskRepository.renewHeartbeatCte(taskId, executionId, fencingToken, workerId);

        // Case 1: Empty Result = Lost or Expired Lease
        if (result == null || (result.getTasksUpdated() == 0 && result.getExecsUpdated() == 0)) {
            throw new StaleWorkerLeaseException(String.format(
                "Heartbeat failed: worker %s lost lease for execution %s on task %s (lease expired or worker fenced).",
                workerId, executionId, taskId
            ));
        }

        // Case 2: Mismatched counts = Partial update failure -> Rollback
        if (result.getTasksUpdated() != 1 || result.getExecsUpdated() != 1) {
            throw new AtomicityViolationException(String.format(
                "Heartbeat atomicity violation: tasksUpdated=%d, execsUpdated=%d. Rolling back.",
                result.getTasksUpdated(), result.getExecsUpdated()
            ));
        }

        return new HeartbeatResponse(result.getTaskStatus(), result.getLeaseExpiresAt());
    }

    /**
     * 3. COMPLETION TRANSACTION
     * Commits result, clears lease, and finalizes execution history as COMPLETED.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Throwable.class)
    public void completeTask(UUID taskId, UUID executionId, long fencingToken, String workerId, String resultJson) {
        DualUpdateResult result = taskRepository.completeTaskCte(taskId, executionId, fencingToken, workerId, resultJson);

        if (result.getTasksUpdated() != 1 || result.getExecsUpdated() != 1) {
            throw new StaleWorkerLeaseException(String.format(
                "Completion rejected: expected exactly 1 task and 1 execution update, but got tasks=%d, execs=%d. " +
                "Task may have been cancelled or lease expired. Rolling back.",
                result.getTasksUpdated(), result.getExecsUpdated()
            ));
        }
    }

    /**
     * 4. FAILURE TRANSACTION
     * Atomically commits FAILED execution history and transitions task to RETRY_WAIT or DEAD_LETTER.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Throwable.class)
    public void failTask(UUID taskId, UUID executionId, long fencingToken, String workerId, 
                         boolean isRetryable, String errorMessage, String stackTrace, long backoffSeconds) {
        DualUpdateResult result = taskRepository.failTaskCte(
            taskId, executionId, fencingToken, workerId, isRetryable, errorMessage, stackTrace, backoffSeconds
        );

        if (result.getTasksUpdated() != 1 || result.getExecsUpdated() != 1) {
            throw new StaleWorkerLeaseException(String.format(
                "Failure update rejected: expected exactly 1 task and 1 execution update, but got tasks=%d, execs=%d. Rolling back.",
                result.getTasksUpdated(), result.getExecsUpdated()
            ));
        }
    }

    /**
     * 5. WORKER CANCELLATION FINALIZATION TRANSACTION
     * Commits cooperative cancellation by the executing worker holding a valid lease.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Throwable.class)
    public void finalizeWorkerCancellation(UUID taskId, UUID executionId, long fencingToken, String workerId) {
        DualUpdateResult result = taskRepository.finalizeWorkerCancelCte(taskId, executionId, fencingToken, workerId);

        if (result.getTasksUpdated() != 1 || result.getExecsUpdated() != 1) {
            throw new StaleWorkerLeaseException(String.format(
                "Cancellation finalization rejected: worker %s lost lease or ownership for execution %s on task %s. Rolling back.",
                workerId, executionId, taskId
            ));
        }
    }

    /**
     * 6. ZOMBIE REAPER RECOVERY TRANSACTION
     * Reclaims expired active tasks and abandoned cancellation requests.
     * Enforces strict execution ownership: te.id = rt.current_execution_id, te.task_id = rt.id,
     * te.status = 'RUNNING', te.fencing_token = rt.old_fencing_token.
     * Mismatches between reclaimed tasks and matching execution records roll back the entire batch.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Throwable.class)
    public int reapZombieTasks(int batchSize, long reaperBackoffSeconds) {
        ReaperResult result = taskRepository.reapZombieTasksCte(batchSize, reaperBackoffSeconds);

        if (result.getTasksReclaimed() == 0 && result.getExecsReclaimed() == 0) {
            return 0; // Clean idle cycle
        }

        // Strict Ownership Invariant: Every reclaimed task MUST have exactly one matching execution record
        if (result.getTasksReclaimed() != result.getExecsReclaimed()) {
            throw new ReaperAtomicityException(String.format(
                "Zombie Reaper atomicity mismatch: reclaimed %d tasks but updated %d matching executions (ownership or terminal conflict). Rolling back entire batch.",
                result.getTasksReclaimed(), result.getExecsReclaimed()
            ));
        }

        return result.getTasksReclaimed();
    }
}
```

---

## 4. Complete SQL Operations: Claim, Heartbeat, Complete, Fail, Cancel, Reap

### 4.1 Batch Claim SQL: Lane-Specific Queries & Supporting Partial Indexes

To make the dedicated partial indexes eligible for query planning without relying on parameter sniffing across prepared-statement generic bounds (`:minPriorityRank` to `:maxPriorityRank`), TaskFlow defines **three dedicated repository query methods** with compile-time literal predicates. Note that literal lane-specific predicates make the corresponding partial indexes eligible for consideration, but PostgreSQL's cost-based planner (CBO) ultimately determines the actual access path based on table statistics, cost estimates, and data distribution:

#### Lane 1: High Priority (`priority_rank >= 3`)
```sql
WITH locked_tasks AS (
    SELECT id, next_attempt_number, retry_count
    FROM tasks
    WHERE status IN ('PENDING', 'RETRY_WAIT')
      AND priority_rank >= 3
      AND scheduled_at <= CLOCK_TIMESTAMP()
    ORDER BY priority_rank DESC, scheduled_at ASC, id ASC
    LIMIT :batchSize
    FOR UPDATE SKIP LOCKED
),
claimed AS (
    UPDATE tasks t
    SET status = 'RUNNING',
        current_execution_id = gen_random_uuid(),         -- UNIQUE EXECUTION UUID PER ROW
        lease_owner = :workerId,
        lease_expires_at = CLOCK_TIMESTAMP() + INTERVAL '30 SECONDS',
        fencing_token = t.fencing_token + 1,               -- MONOTONIC FENCING TOKEN
        next_attempt_number = t.next_attempt_number + 1,   -- MONOTONIC LIFETIME ATTEMPT NUMBER
        updated_at = CLOCK_TIMESTAMP()
    FROM locked_tasks lt
    WHERE t.id = lt.id
    RETURNING 
        t.id AS task_id,
        t.task_type,
        t.payload,
        t.timeout_seconds,
        t.current_execution_id AS execution_id,
        t.fencing_token,
        lt.next_attempt_number AS attempt_number,          -- ASSIGNED ATTEMPT NUMBER FOR THIS RUN
        t.retry_count,
        t.max_retries,
        t.lease_owner AS worker_id,
        t.lease_expires_at
),
inserted_executions AS (
    INSERT INTO task_executions (
        id,
        task_id,
        worker_id,
        fencing_token,
        attempt_number,
        status,
        started_at,
        heartbeat_at,
        lease_expires_at
    )
    SELECT 
        c.execution_id,
        c.task_id,
        c.worker_id,
        c.fencing_token,
        c.attempt_number,
        'RUNNING',
        CLOCK_TIMESTAMP(),
        CLOCK_TIMESTAMP(),
        c.lease_expires_at
    FROM claimed c
    RETURNING id
)
SELECT 
    c.task_id,
    c.task_type,
    c.payload,
    c.timeout_seconds,
    c.execution_id,
    c.fencing_token,
    c.attempt_number,
    c.retry_count,
    c.max_retries,
    c.worker_id,
    c.lease_expires_at,
    (SELECT COUNT(*) FROM claimed) AS tasks_claimed_count,
    (SELECT COUNT(*) FROM inserted_executions) AS execs_inserted_count
FROM claimed c;
```
*Matching Index:* `CREATE INDEX idx_tasks_claimable_high ON tasks (priority_rank DESC, scheduled_at ASC, id ASC) WHERE status IN ('PENDING', 'RETRY_WAIT') AND priority_rank >= 3;`

#### Lane 2: Normal Priority (`priority_rank = 2`)
Uses identical CTE structure with `WHERE status IN ('PENDING', 'RETRY_WAIT') AND priority_rank = 2 AND scheduled_at <= CLOCK_TIMESTAMP() ORDER BY scheduled_at ASC, id ASC`.  
*Matching Index:* `CREATE INDEX idx_tasks_claimable_normal ON tasks (scheduled_at ASC, id ASC) WHERE status IN ('PENDING', 'RETRY_WAIT') AND priority_rank = 2;`

#### Lane 3: Low Priority (`priority_rank = 1`)
Uses identical CTE structure with `WHERE status IN ('PENDING', 'RETRY_WAIT') AND priority_rank = 1 AND scheduled_at <= CLOCK_TIMESTAMP() ORDER BY scheduled_at ASC, id ASC`.  
*Matching Index:* `CREATE INDEX idx_tasks_claimable_low ON tasks (scheduled_at ASC, id ASC) WHERE status IN ('PENDING', 'RETRY_WAIT') AND priority_rank = 1;`

> [!IMPORTANT]
> **Partial Index Eligibility and Planner Verification:** Parameterized generic queries (`priority_rank >= :min AND priority_rank <= :max`) prevent PostgreSQL's query planner from matching partial index predicates during generic prepared-statement plan generation. Hardcoding literal predicates (`priority_rank >= 3`, `= 2`, `= 1`) in dedicated repository query methods ensures that `idx_tasks_claimable_high`, `idx_tasks_claimable_normal`, and `idx_tasks_claimable_low` are eligible for planner consideration. Literal lane-specific predicates make the corresponding partial indexes eligible for consideration. PostgreSQL's cost-based optimizer determines the actual access path. Index usage must be verified using `EXPLAIN (ANALYZE, BUFFERS)` with representative queue sizes, priority distributions, and the actual prepared/unprepared execution path intended for the application.

### 4.2 Heartbeat & Lease Renewal SQL
```sql
WITH task_heartbeat AS (
    UPDATE tasks
    SET lease_expires_at = CLOCK_TIMESTAMP() + INTERVAL '30 SECONDS',
        updated_at = CLOCK_TIMESTAMP()
    WHERE id = :taskId
      AND current_execution_id = :executionId
      AND fencing_token = :fencingToken
      AND lease_owner = :workerId
      AND status IN ('RUNNING', 'CANCEL_REQUESTED')
      AND lease_expires_at >= CLOCK_TIMESTAMP() -- MUST NOT BE EXPIRED
    RETURNING id, status, lease_expires_at
),
exec_heartbeat AS (
    UPDATE task_executions te
    SET heartbeat_at = CLOCK_TIMESTAMP(),
        lease_expires_at = th.lease_expires_at
    FROM task_heartbeat th
    WHERE te.id = :executionId
      AND te.task_id = :taskId
      AND te.worker_id = :workerId
      AND te.status = 'RUNNING'
    RETURNING te.id
)
SELECT 
    th.status AS task_status,
    th.lease_expires_at,
    (SELECT COUNT(*) FROM task_heartbeat) AS tasks_updated,
    (SELECT COUNT(*) FROM exec_heartbeat) AS execs_updated
FROM task_heartbeat th;
```

### 4.3 Fenced Task Completion SQL
```sql
WITH completed_task AS (
    UPDATE tasks
    SET status = 'COMPLETED',
        result = :resultJson,
        lease_owner = NULL,
        lease_expires_at = NULL,
        updated_at = CLOCK_TIMESTAMP()
    WHERE id = :taskId
      AND current_execution_id = :executionId
      AND fencing_token = :fencingToken
      AND lease_owner = :workerId
      AND status = 'RUNNING'                     -- ORDINARY COMPLETION REQUIRES RUNNING
      AND lease_expires_at >= CLOCK_TIMESTAMP() -- FENCE: MUST HOLD VALID LEASE
    RETURNING id
),
completed_exec AS (
    UPDATE task_executions te
    SET status = 'COMPLETED',
        completed_at = CLOCK_TIMESTAMP()
    FROM completed_task ct
    WHERE te.id = :executionId
      AND te.task_id = :taskId
      AND te.worker_id = :workerId
      AND te.status = 'RUNNING'
    RETURNING te.id
)
SELECT 
    (SELECT COUNT(*) FROM completed_task) AS tasks_updated,
    (SELECT COUNT(*) FROM completed_exec) AS execs_updated;
```

### 4.4 Fenced Task Failure SQL
```sql
WITH failed_task AS (
    UPDATE tasks
    SET status = CASE 
            WHEN :isRetryable AND retry_count < max_retries THEN 'RETRY_WAIT'::VARCHAR 
            ELSE 'DEAD_LETTER'::VARCHAR 
        END,
        scheduled_at = CASE 
            WHEN :isRetryable AND retry_count < max_retries THEN CLOCK_TIMESTAMP() + (:backoffSeconds * INTERVAL '1 SECOND')
            ELSE scheduled_at 
        END,
        retry_count = retry_count + 1,
        lease_owner = NULL,
        lease_expires_at = NULL,
        updated_at = CLOCK_TIMESTAMP()
    WHERE id = :taskId
      AND current_execution_id = :executionId
      AND fencing_token = :fencingToken
      AND lease_owner = :workerId
      AND status = 'RUNNING'
      AND lease_expires_at >= CLOCK_TIMESTAMP()
    RETURNING id, status, retry_count
),
failed_exec AS (
    UPDATE task_executions te
    SET status = 'FAILED',
        completed_at = CLOCK_TIMESTAMP(),
        error_message = :errorMessage,
        error_stack_trace = :errorStackTrace
    FROM failed_task ft
    WHERE te.id = :executionId
      AND te.task_id = :taskId
      AND te.worker_id = :workerId
      AND te.status = 'RUNNING'
    RETURNING te.id
)
SELECT 
    ft.status AS new_task_status,
    ft.retry_count,
    (SELECT COUNT(*) FROM failed_task) AS tasks_updated,
    (SELECT COUNT(*) FROM failed_exec) AS execs_updated
FROM failed_task ft;
```

### 4.5 Worker Cancellation Finalization SQL
```sql
WITH cancelled_task AS (
    UPDATE tasks
    SET status = 'CANCELLED',
        lease_owner = NULL,
        lease_expires_at = NULL,
        updated_at = CLOCK_TIMESTAMP()
    WHERE id = :taskId
      AND current_execution_id = :executionId
      AND fencing_token = :fencingToken
      AND lease_owner = :workerId
      AND status = 'CANCEL_REQUESTED'
      AND lease_expires_at >= CLOCK_TIMESTAMP() -- FENCE: MUST NOT BE EXPIRED
    RETURNING id
),
cancelled_exec AS (
    UPDATE task_executions te
    SET status = 'CANCELLED',
        completed_at = CLOCK_TIMESTAMP(),
        error_message = 'Cancelled cooperatively by worker upon user request'
    FROM cancelled_task ct
    WHERE te.id = :executionId
      AND te.task_id = :taskId
      AND te.worker_id = :workerId
      AND te.status = 'RUNNING'
    RETURNING te.id
)
SELECT 
    (SELECT COUNT(*) FROM cancelled_task) AS tasks_updated,
    (SELECT COUNT(*) FROM cancelled_exec) AS execs_updated;
```

### 4.6 Zombie Reaper Recovery SQL (Expired Tasks & Abandoned Cancellations)
```sql
WITH expired_tasks AS (
    SELECT id, status, retry_count, max_retries, fencing_token, current_execution_id
    FROM tasks
    WHERE status IN ('RUNNING', 'CANCEL_REQUESTED')
      AND lease_expires_at < CLOCK_TIMESTAMP()
    ORDER BY lease_expires_at ASC
    LIMIT :batchSize
    FOR UPDATE SKIP LOCKED
),
reclaimed_tasks AS (
    UPDATE tasks t
    SET status = CASE 
            WHEN e.status = 'CANCEL_REQUESTED' THEN 'CANCELLED'::VARCHAR
            WHEN e.retry_count < e.max_retries THEN 'RETRY_WAIT'::VARCHAR 
            ELSE 'DEAD_LETTER'::VARCHAR 
        END,
        scheduled_at = CASE 
            WHEN e.status = 'CANCEL_REQUESTED' THEN t.scheduled_at
            WHEN e.retry_count < e.max_retries THEN CLOCK_TIMESTAMP() + (:reaperBackoffSeconds * INTERVAL '1 SECOND')
            ELSE t.scheduled_at 
        END,
        retry_count = CASE WHEN e.status = 'CANCEL_REQUESTED' THEN t.retry_count ELSE t.retry_count + 1 END,
        lease_owner = NULL,
        lease_expires_at = NULL,
        fencing_token = t.fencing_token + 1,
        updated_at = CLOCK_TIMESTAMP()
    FROM expired_tasks e
    WHERE t.id = e.id
    RETURNING t.id, e.current_execution_id, e.fencing_token AS old_fencing_token, t.status, e.status AS old_status
),
reclaimed_execs AS (
    UPDATE task_executions te
    SET status = 'ABANDONED',
        completed_at = CLOCK_TIMESTAMP(),
        error_message = CASE 
            WHEN rt.old_status = 'CANCEL_REQUESTED' THEN 'Worker unresponsive during CANCEL_REQUESTED; finalized by Zombie Reaper'
            ELSE 'Lease expired without heartbeat; reclaimed by Zombie Reaper'
        END
    FROM reclaimed_tasks rt
    WHERE te.id = rt.current_execution_id
      AND te.task_id = rt.id                           -- STRICT EXECUTION OWNERSHIP: MATCH TASK ID
      AND te.status = 'RUNNING'                        -- NEVER OVERWRITE TERMINAL EXECUTIONS
      AND te.fencing_token = rt.old_fencing_token      -- MATCH ORIGINAL FENCING TOKEN GENERATION
    RETURNING te.id
)
SELECT 
    (SELECT COUNT(*) FROM reclaimed_tasks) AS tasks_reclaimed,
    (SELECT COUNT(*) FROM reclaimed_execs) AS execs_reclaimed;
```

---

## 5. Cross-Process Cancellation & Notification Recovery

### 5.1 Architecture & Best-Effort Push Signaling vs Persisted State
- **Best-Effort `NOTIFY` Signaling vs Persisted Cancellation State:** PostgreSQL `LISTEN / NOTIFY` is strictly an asynchronous, best-effort in-memory signaling channel. It does not queue or persist messages in a database table. If a worker process experiences a transient network disconnect, connection reset, or is reconnecting when `NOTIFY` is emitted by an API node, the ephemeral signal is lost. In contrast, the cancellation intent is durably persisted in the database via `tasks.status = 'CANCEL_REQUESTED'`.
- **Heartbeat Polling as Recovery Mechanism:** The periodic worker heartbeat query ([Section 4.2](#42-heartbeat--lease-renewal-sql)) reads `tasks.status` directly from the database. When PostgreSQL is reachable and the worker's heartbeat mechanism is operational, polling heartbeats (configured with a 10-second target interval under healthy operational conditions) detect `status == 'CANCEL_REQUESTED'` and initiate local thread interruption, recovering missed push notifications.
- **Operational Bounds & Disclaimers:** The 10-second detection interval represents a design target under normal, healthy operational conditions. TaskFlow does not promise a fixed cancellation detection bound during database outages, connection pool starvation, Stop-The-World (STW) JVM pauses, stalled worker heartbeat threads, or operating system thread scheduling delays.

### 5.2 Worker Listener Reconnect Behavior
The `PGNotificationListener` runs in an independent daemon thread:
1. Opens a dedicated physical JDBC connection executing `LISTEN task_cancellation`.
2. Loops on `pgConnection.getNotifications(timeoutMs)`.
3. If an I/O error or disconnection occurs:
   - Logs warning: `"PostgreSQL notification connection dropped. Entering reconnect loop."`
   - Closes broken connection.
   - Applies exponential backoff (1s, 2s, 4s up to 15s).
   - Establishes a new JDBC connection and re-issues `LISTEN task_cancellation`.
   - During the reconnect window, active worker threads continue issuing periodic database heartbeats, providing a fallback path to detect cancellation when the database is reachable and worker threads are healthy.
4. **Targeted Thread Interruption:** Upon receiving a notification for `executionId`, the worker looks up `activeExecutions.get(executionId)` in its local thread map and calls `thread.interrupt()`. It **never** broadcasts interrupts to unrelated execution threads.
