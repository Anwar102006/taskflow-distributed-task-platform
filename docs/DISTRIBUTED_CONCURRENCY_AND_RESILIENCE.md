# TaskFlow: Distributed Concurrency Control, Resilience & Concurrency Governance

**Document Version:** 1.4.5  
**Status:** Architecture Revision 1.4.5 — Final Cancellation and Documentation Consistency Audit  
**Author:** Principal Backend Engineer & Distributed Systems Architect  
**Project:** TaskFlow - Distributed Task Processing and Automation Platform  

---

## 1. Priority Fairness: Multi-Lane Weighted Round-Robin (WRR) Polling

In distributed task processing, workers must poll the backlog concurrently without colliding on the same tasks, blocking one another, or suffering priority starvation.

### 1.1 The Low-Priority Starvation Problem
In Architecture v1.2, a 2-lane model (High: $\ge 3$ vs Standard: $\le 2$) with integer percentage quotas (75% / 25%) was proposed. That design exhibited two critical mathematical defects:
1. **Integer Truncation under Small Capacities:** When a worker node has available capacity $N < 4$ (e.g. $N=1$ or $N=2$), integer allocation yields $\lfloor 0.25 \times 1 \rfloor = 0$ permits for the standard lane, completely breaking the 25% quota claim.
2. **Intra-Lane Starvation of `LOW` by `NORMAL`:** Grouping `NORMAL` (2) and `LOW` (1) into a single Standard Lane sorted by `priority_rank DESC` means that an uninterrupted stream of `NORMAL` tasks will still starve `LOW` tasks indefinitely.

### 1.2 Multi-Lane Polling with 10-Cycle Weighted Round-Robin Schedule
To ensure that `LOW` priority work receives dedicated polling opportunities even when `NORMAL` and `CRITICAL` traffic is continuous, TaskFlow establishes **Three Distinct Priority Lanes** evaluated via a deterministic **10-Cycle Weighted Round-Robin (WRR) Schedule**:

| Priority Lane | Priority Ranks Included | Partial Index Name | WRR Polling Frequency | Dedicated Cycles (1 to 10) |
| :--- | :--- | :--- | :---: | :--- |
| **High Lane (`LANE_HIGH`)** | `CRITICAL` (4), `HIGH` (3) | `idx_tasks_claimable_high` | **50% of cycles** | Cycles 1, 3, 5, 7, 9 (5 cycles) |
| **Normal Lane (`LANE_NORMAL`)** | `NORMAL` (2) | `idx_tasks_claimable_normal` | **30% of cycles** | Cycles 2, 6, 8 (3 cycles) |
| **Low Lane (`LANE_LOW`)** | `LOW` (1) | `idx_tasks_claimable_low` | **20% of cycles** | Cycles 4, 10 (2 cycles) |

#### Complete Work-Conserving Fallback Matrix
When a designated scheduled lane yields zero claimable tasks, the worker does not sleep immediately. Instead, it systematically attempts all three lanes within the same polling iteration according to the complete fallback chain below before sleeping.

> [!NOTE]
> **Distinction Between Immediate Fallback Conditions and Eventual Execution Assumptions:**
> The four immediate fallback conditions below govern local poller behavior within a single polling iteration on an individual worker node (determining whether to attempt alternative lanes before sleeping). They must not be conflated with the broader cluster-wide set of five operational liveness assumptions required for eventual execution attempts (Section 1.3 / PRD Section 2.2).

Local fallback polling requires four operational conditions:
1. **Active Poller Thread:** An active, unblocked worker poller thread progressing through polling cycles.
2. **Available Execution Capacity:** At least one concurrency permit held in the worker's execution `Semaphore`.
3. **Database Reachability:** PostgreSQL primary is reachable and accepting read/write transactions.
4. **Eligible Tasks Present:** Eligible, unblocked, and unleased tasks exist in the candidate queue.

Worker capacity is not stated to be unconditionally non-idle whenever tasks exist across the cluster, as local concurrency limits, lock contention, or thread allocation can prevent instant pickup:

| Scheduled Lane | Primary Attempt | Fallback 1 (if Primary Empty) | Fallback 2 (if Fallback 1 Empty) | Terminal Condition |
| :--- | :--- | :--- | :--- | :--- |
| **High Scheduled** (Cycles 1, 3, 5, 7, 9) | **High Lane** (`>= 3`) | **Normal Lane** (`= 2`) | **Low Lane** (`= 1`) | Stop on first claim; sleep if all 3 empty |
| **Normal Scheduled** (Cycles 2, 6, 8) | **Normal Lane** (`= 2`) | **High Lane** (`>= 3`) | **Low Lane** (`= 1`) | Stop on first claim; sleep if all 3 empty |
| **Low Scheduled** (Cycles 4, 10) | **Low Lane** (`= 1`) | **High Lane** (`>= 3`) | **Normal Lane** (`= 2`) | Stop on first claim; sleep if all 3 empty |

```mermaid
graph TD
    Poller[Worker Polling Loop] --> CapacityCheck{Permits > 0?}
    CapacityCheck -->|No| WaitPermit[Block / Sleep Awaiting Execution Permit]
    CapacityCheck -->|Yes| Cycle{Scheduled Cycle in 1..10}
    
    Cycle -->|Cycles 1, 3, 5, 7, 9: High Scheduled| H_Primary[1. Poll High Lane]
    H_Primary -->|Claimed > 0| Done[Dispatch Claimed Tasks & Advance Cycle]
    H_Primary -->|Empty| H_FB1[2. Fallback: Poll Normal Lane]
    H_FB1 -->|Claimed > 0| Done
    H_FB1 -->|Empty| H_FB2[3. Fallback: Poll Low Lane]
    H_FB2 -->|Claimed > 0| Done
    H_FB2 -->|Empty| SleepCycle[All 3 Lanes Empty -> Backoff Sleep & Advance Cycle]

    Cycle -->|Cycles 2, 6, 8: Normal Scheduled| N_Primary[1. Poll Normal Lane]
    N_Primary -->|Claimed > 0| Done
    N_Primary -->|Empty| N_FB1[2. Fallback: Poll High Lane]
    N_FB1 -->|Claimed > 0| Done
    N_FB1 -->|Empty| N_FB2[3. Fallback: Poll Low Lane]
    N_FB2 -->|Claimed > 0| Done
    N_FB2 -->|Empty| SleepCycle

    Cycle -->|Cycles 4, 10: Low Scheduled| L_Primary[1. Poll Low Lane]
    L_Primary -->|Claimed > 0| Done
    L_Primary -->|Empty| L_FB1[2. Fallback: Poll High Lane]
    L_FB1 -->|Claimed > 0| Done
    L_FB1 -->|Empty| L_FB2[3. Fallback: Poll Normal Lane]
    L_FB2 -->|Claimed > 0| Done
    L_FB2 -->|Empty| SleepCycle
```

### 1.3 Formal Definition of Polling Cycles & Fairness Semantics

To prevent ambiguous claims, the polling model and fairness guarantees are formally specified:

1. **State Ownership:** Polling cycle state belongs strictly to an **individual worker polling loop thread** (an instance of `TaskPollingScheduler`). It is maintained in memory via an uncoordinated local variable (e.g., `int cycleIndex`). There is zero cluster-wide coordination or distributed locking for cycle state.
2. **Cycle Index Mapping & Advancement:**
   - The worker maintains a zero-based index: $\text{cycleIndex} \in \{0, 1, \dots, 9\}$.
   - It maps to the 1-based canonical schedule via: $\text{cycle} = \text{cycleIndex} + 1$.
   - The counter advances unconditionally at the end of each completed polling iteration:
     $$\text{cycleIndex} = (\text{cycleIndex} + 1) \pmod{10}$$
     The counter advances regardless of whether the primary lane claimed tasks, a fallback lane claimed tasks, or all lanes were empty.
3. **Behavior When Worker Capacity is Exhausted:** Before evaluating the current schedule cycle or issuing any database query, the worker thread must acquire at least 1 permit from its execution `Semaphore`. If all execution slots are occupied ($N = 0$), the poller **halts/blocks awaiting an available permit without advancing the cycle counter**. The cycle counter advances only when active capacity allows a polling iteration to proceed.
4. **Schedule Mathematics & LOW Lane Progression:**
   - There are exactly **two dedicated LOW polling opportunities per ten cycles** (Cycles 4 and 10).
   - The schedule contains **six cycles between one LOW opportunity and the next** (from Cycle 4 to Cycle 10: Cycles 5, 6, 7, 8, and 9 intervene; Cycle 10 is the 6th cycle), followed by **four cycles across the schedule boundary** (from Cycle 10 to Cycle 4: Cycles 1, 2, and 3 intervene; Cycle 4 is the 4th cycle).
   - This establishes a **maximum scheduled gap of six cycles** between dedicated LOW polling opportunities, assuming the poller continues progressing with available capacity.
5. **Batch Claiming Impact on Throughput:** A cycle claims up to `:batchSize` tasks in a single query (default: 5). If a worker claims a batch of 5 High tasks on Cycle 1, those tasks will occupy worker slots until they finish. Therefore, cycle ratios (5:3:2) define **polling opportunity frequency**, not an instantaneous equal division of execution threads or execution time.
6. **Liveness Assumptions for Eventual Claiming:**
   TaskFlow does not assert unconditional eventual execution or guaranteed completion. Eventual execution attempts apply strictly to accepted, valid, non-cancelled tasks that remain eligible for execution (`status IN ('PENDING', 'RETRY_WAIT')`, `scheduled_at <= CLOCK_TIMESTAMP()`). Eventual execution is never promised for cancelled tasks (`CANCEL_REQUESTED`, `CANCELLED`), nor does TaskFlow claim exactly-once behavior. Eventual execution attempts require the following five mandatory operational liveness assumptions:
   1. **Active Worker Polling:** At least one healthy worker node maintains an active, unblocked polling thread progressing through priority polling cycles.
   2. **Available Execution Capacity:** At least one worker node maintains unallocated execution capacity (concurrency semaphore permits $\ge 1$).
   3. **PostgreSQL Availability, Connectivity & Durability Configuration:** The authoritative PostgreSQL primary database instance is reachable, accepting client connections, processing read/write transactions, and operating with a crash-safe durability configuration (`fsync = on`, `synchronous_commit = on`, and durable flushing to persistent non-volatile storage prior to transaction commit acknowledgement).
   4. **Eventual Release of Conflicting Locks:** Candidate task rows are not held permanently under uncommitted row locks, transactional lock leaks, or stalled concurrent transactions.
   5. **Bounded Duration of Transient Network Partitions & Outages:** Transient network partitions, database failovers, or node connectivity outages are temporary and bounded in duration, eventually recovering.
7. **Fairness Classification (Deterministic Polling vs Probabilistic Cluster Throughput):**
   - **Scheduled Periodic Polling Opportunities (Deterministic):** Every active worker with free capacity evaluates a scheduled polling opportunity against the `LOW` lane twice every 10 cycles (Cycles 4 and 10). However, a scheduled LOW-lane polling opportunity does not guarantee that PostgreSQL will select the LOW partial index. Literal lane-specific predicates make the corresponding partial indexes eligible for consideration. PostgreSQL's cost-based optimizer determines the actual access path. Index usage must be verified using `EXPLAIN (ANALYZE, BUFFERS)` with representative queue sizes, priority distributions, and the actual prepared/unprepared execution path intended for the application.
   - **Cluster-Wide Execution Throughput (Probabilistic / Best-Effort):** Because task execution durations vary (e.g. High tasks taking 10 minutes vs Low tasks taking 2 seconds) and arrival patterns are non-uniform across workers, **overall cluster-wide throughput allocation is probabilistic and best-effort**, not a strict real-time throughput quota.

### 1.4 Reconciled SQL Queries and Supporting Partial Indexes

All SQL predicates, ordering, partial index predicates, and index names match identically. Literal lane-specific predicates make the corresponding partial indexes eligible for consideration. PostgreSQL's cost-based optimizer determines the actual access path. Index usage must be verified using `EXPLAIN (ANALYZE, BUFFERS)` with representative queue sizes, priority distributions, and the actual prepared/unprepared execution path intended for the application:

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
        current_execution_id = gen_random_uuid(),
        lease_owner = :workerId,
        lease_expires_at = CLOCK_TIMESTAMP() + INTERVAL '30 SECONDS',
        fencing_token = t.fencing_token + 1,
        next_attempt_number = t.next_attempt_number + 1,
        updated_at = CLOCK_TIMESTAMP()
    FROM locked_tasks lt
    WHERE t.id = lt.id
    RETURNING t.id AS task_id, t.task_type, t.payload, t.timeout_seconds, t.current_execution_id AS execution_id,
              t.fencing_token, lt.next_attempt_number AS attempt_number, t.retry_count, t.max_retries,
              t.lease_owner AS worker_id, t.lease_expires_at
),
inserted_executions AS (
    INSERT INTO task_executions (id, task_id, worker_id, fencing_token, attempt_number, status, started_at, heartbeat_at, lease_expires_at)
    SELECT c.execution_id, c.task_id, c.worker_id, c.fencing_token, c.attempt_number, 'RUNNING', CLOCK_TIMESTAMP(), CLOCK_TIMESTAMP(), c.lease_expires_at
    FROM claimed c
    RETURNING id
)
SELECT c.*, (SELECT COUNT(*) FROM claimed) AS tasks_claimed, (SELECT COUNT(*) FROM inserted_executions) AS execs_inserted
FROM claimed c;
```
**Index:**
```sql
CREATE INDEX idx_tasks_claimable_high ON tasks (priority_rank DESC, scheduled_at ASC, id ASC)
WHERE status IN ('PENDING', 'RETRY_WAIT') AND priority_rank >= 3;
```

#### Lane 2: Normal Priority (`priority_rank = 2`)
```sql
WITH locked_tasks AS (
    SELECT id, next_attempt_number, retry_count
    FROM tasks
    WHERE status IN ('PENDING', 'RETRY_WAIT')
      AND priority_rank = 2
      AND scheduled_at <= CLOCK_TIMESTAMP()
    ORDER BY scheduled_at ASC, id ASC
    LIMIT :batchSize
    FOR UPDATE SKIP LOCKED
),
claimed AS (
    UPDATE tasks t
    SET status = 'RUNNING',
        current_execution_id = gen_random_uuid(),
        lease_owner = :workerId,
        lease_expires_at = CLOCK_TIMESTAMP() + INTERVAL '30 SECONDS',
        fencing_token = t.fencing_token + 1,
        next_attempt_number = t.next_attempt_number + 1,
        updated_at = CLOCK_TIMESTAMP()
    FROM locked_tasks lt
    WHERE t.id = lt.id
    RETURNING t.id AS task_id, t.task_type, t.payload, t.timeout_seconds, t.current_execution_id AS execution_id,
              t.fencing_token, lt.next_attempt_number AS attempt_number, t.retry_count, t.max_retries,
              t.lease_owner AS worker_id, t.lease_expires_at
),
inserted_executions AS (
    INSERT INTO task_executions (id, task_id, worker_id, fencing_token, attempt_number, status, started_at, heartbeat_at, lease_expires_at)
    SELECT c.execution_id, c.task_id, c.worker_id, c.fencing_token, c.attempt_number, 'RUNNING', CLOCK_TIMESTAMP(), CLOCK_TIMESTAMP(), c.lease_expires_at
    FROM claimed c
    RETURNING id
)
SELECT c.*, (SELECT COUNT(*) FROM claimed) AS tasks_claimed, (SELECT COUNT(*) FROM inserted_executions) AS execs_inserted
FROM claimed c;
```
**Index:**
```sql
CREATE INDEX idx_tasks_claimable_normal ON tasks (scheduled_at ASC, id ASC)
WHERE status IN ('PENDING', 'RETRY_WAIT') AND priority_rank = 2;
```

#### Lane 3: Low Priority (`priority_rank = 1`)
```sql
WITH locked_tasks AS (
    SELECT id, next_attempt_number, retry_count
    FROM tasks
    WHERE status IN ('PENDING', 'RETRY_WAIT')
      AND priority_rank = 1
      AND scheduled_at <= CLOCK_TIMESTAMP()
    ORDER BY scheduled_at ASC, id ASC
    LIMIT :batchSize
    FOR UPDATE SKIP LOCKED
),
claimed AS (
    UPDATE tasks t
    SET status = 'RUNNING',
        current_execution_id = gen_random_uuid(),
        lease_owner = :workerId,
        lease_expires_at = CLOCK_TIMESTAMP() + INTERVAL '30 SECONDS',
        fencing_token = t.fencing_token + 1,
        next_attempt_number = t.next_attempt_number + 1,
        updated_at = CLOCK_TIMESTAMP()
    FROM locked_tasks lt
    WHERE t.id = lt.id
    RETURNING t.id AS task_id, t.task_type, t.payload, t.timeout_seconds, t.current_execution_id AS execution_id,
              t.fencing_token, lt.next_attempt_number AS attempt_number, t.retry_count, t.max_retries,
              t.lease_owner AS worker_id, t.lease_expires_at
),
inserted_executions AS (
    INSERT INTO task_executions (id, task_id, worker_id, fencing_token, attempt_number, status, started_at, heartbeat_at, lease_expires_at)
    SELECT c.execution_id, c.task_id, c.worker_id, c.fencing_token, c.attempt_number, 'RUNNING', CLOCK_TIMESTAMP(), CLOCK_TIMESTAMP(), c.lease_expires_at
    FROM claimed c
    RETURNING id
)
SELECT c.*, (SELECT COUNT(*) FROM claimed) AS tasks_claimed, (SELECT COUNT(*) FROM inserted_executions) AS execs_inserted
FROM claimed c;
```
**Index:**
```sql
CREATE INDEX idx_tasks_claimable_low ON tasks (scheduled_at ASC, id ASC)
WHERE status IN ('PENDING', 'RETRY_WAIT') AND priority_rank = 1;
```

---

## 2. Idempotency Concurrency & Row Locking (READ COMMITTED)

In TaskFlow, idempotency reservation, task creation, and idempotency completion are unified into **one atomic database transaction**:

```sql
BEGIN TRANSACTION ISOLATION LEVEL READ COMMITTED;

INSERT INTO idempotency_keys (scope, key, request_hash, status, created_at, expires_at)
VALUES (:scope, :key, :requestHash, 'COMPLETED', CLOCK_TIMESTAMP(), CLOCK_TIMESTAMP() + INTERVAL '24 HOURS')
ON CONFLICT (scope, key) DO NOTHING;
```

### 2.1 Deep-Dive: PostgreSQL Unique Key Concurrency Mechanics
Under PostgreSQL `READ COMMITTED` isolation level, the behavior of concurrent duplicate submissions is governed by index-level row locks:

1. **Transaction A (First Ingestion Request):**
   - Executes `INSERT INTO idempotency_keys ... ON CONFLICT (scope, key) DO NOTHING`.
   - Inserts the new index entry and holds an exclusive tuple lock on `(scope, key)`.
   - Executes `INSERT INTO tasks (...)`.
   - Executes `UPDATE idempotency_keys SET task_id = :taskId, response_payload = :res WHERE scope = :scope AND key = :key`.
   - Commits transaction.

2. **Transaction B (Concurrent Duplicate Submission):**
   - Simultaneously attempts `INSERT INTO idempotency_keys ... ON CONFLICT (scope, key) DO NOTHING`.
   - PostgreSQL attempts to insert into the unique B-Tree index on `(scope, key)`.
   - The index detects an in-flight uncommitted transaction (Transaction A) holding the key.
   - **Transaction B immediately pauses and blocks (waits) on Transaction A's transaction ID (XID).**

3. **Outcome When Transaction A Commits:**
   - Transaction A commits all changes (`idempotency_keys` and `tasks`) atomically.
   - Transaction B unblocks. PostgreSQL evaluates the committed tuple.
   - The `ON CONFLICT DO NOTHING` clause takes effect: Transaction B inserts **0 rows** and returns.
   - Transaction B executes:
     ```sql
     SELECT status, request_hash, task_id, response_payload 
     FROM idempotency_keys 
     WHERE scope = :scope AND key = :key;
     ```
   - **Why `PENDING` is NEVER visible:** Because Transaction A performed reservation, task insertion, and set `status = 'COMPLETED'` in the **same transaction**, Transaction B sees the fully committed tuple with `status = 'COMPLETED'`.
   - If `request_hash == :requestHash`: Transaction B returns HTTP 200 OK with `Idempotent-Replay: true`.
   - If `request_hash != :requestHash`: Transaction B returns HTTP 409 Conflict.

4. **Outcome When Transaction A Rolls Back (or Crashes):**
   - If Transaction A crashes or encounters a validation failure, its transaction is aborted.
   - Transaction B unblocks. The conflicting tuple vanishes from the index.
   - Transaction B's `INSERT` succeeds (inserts 1 row). Transaction B becomes the primary creator, inserts the task, commits, and returns HTTP 202 Accepted.
   - **Zero orphaned records exist.**

---

## 3. Multi-Table Update Atomicity Enforcement across Operations

To ensure that `tasks` and `task_executions` remain synchronized across dual-table state mutations, all operations verify that expected row counts match and trigger rollback on mismatch. Complete service-level implementations and rollback conditions are documented in [`STATE_MACHINE_AND_LIFECYCLE.md` (Section 3: Complete Application Transaction Service Implementation)](STATE_MACHINE_AND_LIFECYCLE.md#3-complete-application-transaction-service-implementation):

| Operation | Tables Updated | Verification Invariant | Rollback Condition |
| :--- | :--- | :--- | :--- |
| **Batch Claim** | `tasks`, `task_executions` | $\text{tasks\_claimed} == \text{execs\_inserted}$ | Rollback if counts mismatch or zero. Empty claim returns cleanly without rollback. |
| **Heartbeat** | `tasks`, `task_executions` | $\text{tasks\_updated} == 1 \land \text{execs\_updated} == 1$ | Rollback and throw `StaleWorkerLeaseException`. Returns `task_status`. |
| **Completion** | `tasks`, `task_executions` | $\text{tasks\_updated} == 1 \land \text{execs\_updated} == 1$ | Rollback and throw `StaleWorkerLeaseException`. Requires `status = 'RUNNING'`. |
| **Failure** | `tasks`, `task_executions` | $\text{tasks\_updated} == 1 \land \text{execs\_updated} == 1$ | Rollback and throw `StaleWorkerLeaseException`. Commits `task_executions.status = 'FAILED'`. |
| **Cancel Finalize** | `tasks`, `task_executions` | $\text{tasks\_updated} == 1 \land \text{execs\_updated} == 1$ | Rollback if lease expired or ownership lost. |
| **Zombie Reaper** | `tasks`, `task_executions` | $\text{tasks\_reclaimed} == \text{execs\_reclaimed}$ | Rollback if counts diverge. Recovers expired runs and abandoned cancels. |
