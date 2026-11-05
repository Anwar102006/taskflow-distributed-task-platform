# TaskFlow: Distributed Task Processing & Automation Platform
## Architecture Specification & System Blueprint — Revision 1.4.5

**Document Version:** 1.4.5 (Final Cancellation and Documentation Consistency Audit)  
**Author:** Principal Backend Engineer & Distributed Systems Architect  
**Platform Baseline:** Java 21 LTS, Spring Boot 4.1.2, PostgreSQL 16+, AWS S3 / MinIO, Docker Compose, Testcontainers  
**Date:** November 2026  

---

## 1. Executive Summary & Revision 1.4.5 Blocker-Resolution Matrix

Following the Revision 1.4.4 review, final consistency items regarding cancellation guarantees, eventual-execution assumptions, and SQL example hygiene were resolved across the specification suite under [`docs/`](docs/):

| Defect / Consistency Item | Severity | Revision 1.4.4 State | Revision 1.4.5 Resolution | Architectural Reason |
| :--- | :---: | :--- | :--- | :--- |
| **Cancellation Detection Guarantees** | **Critical** | Stated that heartbeat polling "guarantees zero lost cancellation signals" and detects cancellation within $\le 10\text{ s}$. | Delineated best-effort in-memory `NOTIFY` signaling from persisted database state (`tasks.status = 'CANCEL_REQUESTED'`). Qualified heartbeat polling as a recovery mechanism when PostgreSQL is reachable and the heartbeat thread is operational. Reframed 10s detection as a target under healthy operational conditions, removing fixed bounds during database outages or thread stalls. | Prevents unconditional latency promises during network partitions, database outages, or thread scheduling delays. |
| **Eventual Execution Assumptions Harmonization** | **High** | Eventual-execution liveness lists varied slightly in phrasing and described WAL retention alone as durability. | Harmonized into a single identical 5-item list across `PRD.md`, `architecture_overview.md`, and `DISTRIBUTED_CONCURRENCY_AND_RESILIENCE.md`, specifying accurate PostgreSQL durability (`fsync = on`, `synchronous_commit = on`, durable non-volatile disk flushing before commit acknowledgement). Clearly separated the 4 local fallback conditions from the 5 cluster-wide eventual execution assumptions. | Establishes absolute cross-document semantic consistency and rigorous database persistence standards. |
| **Zombie Reaper SQL Example Cleanup** | **Medium** | Section 4.6 of `STATE_MACHINE_AND_LIFECYCLE.md` contained a duplicated SQL fragment and extra closing code fence. | Cleaned up Section 4.6 SQL to ensure exactly one SQL statement ending and one closing code fence without stray fragments outside the block. | Preserves pristine code block structure and prevents copy-paste syntax defects. |

### Historical Architecture Revision 1.4.4 Blocker Resolution Log

Following the Revision 1.4.3 review, the remaining packaging and wording defects have been corrected across the specification suite under [`docs/`](docs/):

| Defect / Consistency Item | Severity | Revision 1.4.3 State | Revision 1.4.4 Resolution | Architectural Reason |
| :--- | :---: | :--- | :--- | :--- |
| **Archive Structure & Directory Entries** | **Blocker** | Archive included 10 Markdown files, but directory entries required strict verification. | Rebuilt `docs.zip` to contain exactly the ten specified Markdown files (`architecture_overview.md` at root, 9 files under `docs/`), excluding directory entries from file count and excluding `docs/architecture_overview.md`. Verified via `testzip()`. | Ensures strict compatibility with automated archive processing and deployment unpackers. |
| **ADR-005 Transactional Consistency Wording** | **Blocker** | ADR-005 stated "Guarantees absolute transactional consistency". | Replaced with qualified wording: consistency is enforced across parent task aggregates and child execution records for the specified coordination operations via application-level transactional row-count verification and rollback on mismatch. | Avoids implying transaction guarantees beyond documented boundaries and database isolation behavior. |
| **Benchmark Targets Qualification** | **Blocker** | Sub-5ms figures in `DATABASE_DESIGN.md` and ADR-006 lacked explicit qualification as benchmark targets and cross-reference to testing procedures. | Explicitly qualified all sub-5ms figures as benchmark targets rather than achieved performance results, adding cross-references to the benchmark environment and measurement procedures in `DEPLOYMENT_AND_TESTING.md`. | Maintains empirical rigor; prevents conflating design goals with verified benchmark metrics. |
| **At-Least-Once Delivery Semantics** | **Blocker** | `PRD.md` stated at-least-once execution attempts without fully qualifying eligibility and lock release assumptions. | Clarified in `PRD.md` that eventual execution attempts apply strictly to accepted, valid, non-cancelled tasks that remain eligible for execution under explicit operational assumptions (active poller, capacity, DB connectivity, eventual lock release). Explicitly reiterated exclusion of cancelled tasks and no exactly-once claims. | Provides unambiguous distributed systems semantics aligned with the 7-state finite state machine. |

### Historical Architecture Revision 1.4.3 Blocker Resolution Log

Following the Revision 1.4.2 engineering review, final archive packaging and claim consistency qualifications have been executed across the specification suite under [`docs/`](docs/):

| Blocker / Defect | Severity | Revision 1.4.2 State | Revision 1.4.3 Resolution | Architectural Reason |
| :--- | :---: | :--- | :--- | :--- |
| **Archive Structure & Packaging Integrity** | **Blocker** | `docs.zip` contained duplicated `architecture_overview.md` under `docs/` or omitted it from archive root. | Rebuilt `docs.zip` containing exactly ten verified files: `architecture_overview.md` at root, and nine specification documents under `docs/`. Verified zero zip corruption, correct CRCs, and calculated actual SHA-256 hash. | Establishes a pristine, standardized archive structure adhering to deployment packaging specifications. |
| **Partial-Index & Performance Overclaims** | **Blocker** | Documents asserted guaranteed index scans ("preserves pure B-Tree index scans", queries execute in $< 2\text{ ms}$ or $< 5\text{ ms}$), and claimed scheduled LOW-lane polling guaranteed index selection. | Corrected all overclaims across all specifications: clarified that scheduled LOW opportunities do not guarantee index selection; removed "pure B-tree index scan" guarantees; reframed sub-2ms / sub-5ms latencies strictly as benchmark targets; enforced canonical phrasing: *Literal lane-specific predicates make the corresponding partial indexes eligible for consideration. PostgreSQL's cost-based optimizer determines the actual access path. Index usage must be verified using `EXPLAIN (ANALYZE, BUFFERS)` with representative queue sizes, priority distributions, and the actual prepared/unprepared execution path intended for the application.* | Accurately describes PostgreSQL cost-based optimizer (CBO) query planning semantics and prevents unverified performance promises. |
| **Work-Conserving Polling Claims Qualification** | **Consistency** | Stated that worker capacity "can never be idle whenever tasks exist" or "guarantees zero idle capacity". | Formally qualified fallback: poller systematically evaluates all three priority lanes before sleeping, subject to four operational liveness conditions: (1) active poller thread, (2) available execution capacity permits, (3) database reachability/connection availability, and (4) eligible unblocked tasks in the queue. | Acknowledges real-world distributed system bounds (concurrency limits, connection pool exhaustion, row locking) without claiming absolute zero idle capacity. |

### Historical Architecture Revision 1.4.1 Blocker Resolution Log

Following the Revision 1.4.1 engineering review, all remaining consistency items, reaper execution ownership verifications, schedule mathematics, and non-portable documentation references have been corrected across the specification suite under [`docs/`](docs/):

| Blocker / Defect | Severity | Revision 1.4 State | Revision 1.4.1 Resolution | Architectural Reason |
| :--- | :---: | :--- | :--- | :--- |
| **Zombie Reaper Execution Ownership Verification** | **Critical** | Reaper execution CTE matched only `te.id = rt.current_execution_id`. | Strengthened `UPDATE task_executions` to verify `te.id = rt.current_execution_id`, `te.task_id = rt.id`, `te.status = 'RUNNING'`, and `te.fencing_token = rt.old_fencing_token`. Propagated identity fields from `expired_tasks` through `reclaimed_tasks`. Service transaction rolls back entire batch if `tasksReclaimed != execsReclaimed`. | Prevents the Zombie Reaper from ever overwriting execution records belonging to another task or executions that are already in a terminal state (`COMPLETED`, `FAILED`, `CANCELLED`). Enforces absolute parent/child identity matching. |
| **Complete WRR Fallback Chain** | **High** | Fallback was partially defined; some paths stopped while other populated lanes existed. | Formally specified complete work-conserving fallback chains for all three scheduled lanes: High scheduled: Normal, then Low; Normal scheduled: High, then Low; Low scheduled: High, then Normal. Poller stops upon claiming work or sleeps only after all three lanes have been checked. | Ensures workers attempt all three lanes before sleeping, subject to active polling threads, available capacity permits, database reachability, and eligible unblocked tasks. |
| **WRR Schedule Mathematics & Liveness Assumptions** | **High** | Inaccurately stated "LOW lane every 5th polling cycle"; lacked explicit counter state mapping and capacity blocking definition. | Corrected mathematics: two dedicated LOW polling opportunities per ten cycles; six cycles between one LOW opportunity and the next (from cycle 4 to 10: 5,6,7,8,9), followed by four cycles across boundary (from cycle 10 to 4: 1,2,3); max gap of six cycles. Defined zero-based mapping $\text{cycle} = \text{cycleIndex} + 1$, unconditional iteration advancement, and poller blocking on semaphore before cycle evaluation. Replaced unconditional execution claims with four explicit operational liveness assumptions. | Grounds scheduling behavior in rigorous mathematics and realistic distributed-systems operational constraints. |
| **Partial Index Repository Strategy** | **Medium** | Generic batch claim SQL in lifecycle doc conflicted with lane-specific SQL in resilience doc. | Established three dedicated repository query methods (`claimHighPriorityBatch`, `claimNormalPriorityBatch`, `claimLowPriorityBatch`) with compile-time literal predicates (`priority_rank >= 3`, `= 2`, `= 1`) matching `idx_tasks_claimable_high`, `_normal`, and `_low`. Documented that parameterized bounds cannot guarantee partial-index matching in PostgreSQL prepared plans. | Makes dedicated partial indexes eligible for consideration on initial parse without parameter sniffing degradation; specifies empirical verification via EXPLAIN (ANALYZE, BUFFERS) under representative workloads. |
| **Documentation Reference Repair** | **Medium** | Stale line numbers (`#L90-L245`, `#L450-L650`), incorrect section references (Section 5 vs 3), and operation count mismatch (8 vs 6). | Repaired all cross-document references: updated `INDEX.md`, `architecture_overview.md`, and `DISTRIBUTED_CONCURRENCY_AND_RESILIENCE.md` to point to Section 3 of `STATE_MACHINE_AND_LIFECYCLE.md`; corrected dual-table coordination operations count to 6; converted volatile line-number anchors and absolute file URLs to stable repository-relative Markdown links. | Eliminates broken links and guarantees document suite navigation integrity across all platforms. |

---

## 2. Priority Scheduling & Weighted Round-Robin (WRR) Governance

TaskFlow partitions queue polling into three discrete priority lanes backed by dedicated B-Tree partial indexes:
- **High Lane (`priority_rank >= 3`):** Evaluates `CRITICAL` (4) and `HIGH` (3) tasks via `idx_tasks_claimable_high`.
- **Normal Lane (`priority_rank = 2`):** Evaluates standard `NORMAL` (2) tasks via `idx_tasks_claimable_normal`.
- **Low Lane (`priority_rank = 1`):** Evaluates background `LOW` (1) tasks via `idx_tasks_claimable_low`.

### 2.1 The Canonical 10-Cycle Schedule & Mathematics
Each individual worker thread (`TaskPollingScheduler`) maintains a private, uncoordinated zero-based local counter:
$$\text{cycleIndex} \in \{0, 1, \dots, 9\}, \quad \text{cycle} = \text{cycleIndex} + 1$$

Over every 10 consecutive polling cycles, polling opportunities are deterministically allocated:

| Cycle | Target Priority Lane | Target Priority Levels | Target Ratio |
| :---: | :--- | :--- | :---: |
| **1** | **High Lane** | `CRITICAL` (4) & `HIGH` (3) | **50%** |
| **2** | **Normal Lane** | `NORMAL` (2) | 30% |
| **3** | **High Lane** | `CRITICAL` (4) & `HIGH` (3) | **50%** |
| **4** | **Low Lane** | `LOW` (1) | 20% |
| **5** | **High Lane** | `CRITICAL` (4) & `HIGH` (3) | **50%** |
| **6** | **Normal Lane** | `NORMAL` (2) | 30% |
| **7** | **High Lane** | `CRITICAL` (4) & `HIGH` (3) | **50%** |
| **8** | **Normal Lane** | `NORMAL` (2) | 30% |
| **9** | **High Lane** | `CRITICAL` (4) & `HIGH` (3) | **50%** |
| **10** | **Low Lane** | `LOW` (1) | 20% |

- **Dedicated LOW Polling Opportunities:** Exactly two dedicated cycles per ten cycles (Cycles 4 and 10).
- **Cycle Gaps:** Six cycles between Cycle 4 and Cycle 10 (Cycles 5, 6, 7, 8, 9 intervene), followed by four cycles across the boundary from Cycle 10 to Cycle 4 (Cycles 1, 2, 3 intervene). Maximum scheduled gap is six cycles.
- **Counter Advancement & Capacity Blocking:** The worker checks its execution `Semaphore` *before* evaluating the cycle. If permits $N = 0$, the poller halts awaiting capacity without advancing `cycleIndex`. Once permits are available, the cycle is evaluated, and `cycleIndex = (cycleIndex + 1) % 10` advances unconditionally at the end of the iteration.

### 2.2 Complete Work-Conserving Fallback Matrix
When a designated scheduled lane yields zero claimable tasks, the worker does not sleep immediately. Instead, it systematically attempts all three lanes within the same polling iteration according to the complete fallback chain below before sleeping.

> [!NOTE]
> **Distinction Between Immediate Fallback Conditions and Eventual Execution Assumptions:**
> The four immediate fallback conditions below govern local poller behavior within a single polling iteration on an individual worker node (determining whether to attempt alternative lanes before sleeping). They must not be conflated with the broader cluster-wide set of five operational liveness assumptions required for eventual execution attempts ([Section 2.3](#23-operational-liveness-assumptions-for-eventual-claiming) / [PRD Section 2.2](docs/PRD.md#22-at-least-once-execution-attempts-under-operational-assumptions)).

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

### 2.3 Operational Liveness Assumptions for Eventual Claiming
TaskFlow does not assert unconditional eventual execution or guaranteed completion. Eventual execution attempts apply strictly to accepted, valid, non-cancelled tasks that remain eligible for execution (`status IN ('PENDING', 'RETRY_WAIT')`, `scheduled_at <= CLOCK_TIMESTAMP()`). Eventual execution is never promised for cancelled tasks (`CANCEL_REQUESTED`, `CANCELLED`), nor does TaskFlow claim exactly-once behavior. Eventual execution attempts require the following five mandatory operational liveness assumptions:
1. **Active Worker Polling:** At least one healthy worker node maintains an active, unblocked polling thread progressing through priority polling cycles.
2. **Available Execution Capacity:** At least one worker node maintains unallocated execution capacity (concurrency semaphore permits $\ge 1$).
3. **PostgreSQL Availability, Connectivity & Durability Configuration:** The authoritative PostgreSQL primary database instance is reachable, accepting client connections, processing read/write transactions, and operating with a crash-safe durability configuration (`fsync = on`, `synchronous_commit = on`, and durable flushing to persistent non-volatile storage prior to transaction commit acknowledgement).
4. **Eventual Release of Conflicting Locks:** Candidate task rows are not held permanently under uncommitted row locks, transactional lock leaks, or stalled concurrent transactions.
5. **Bounded Duration of Transient Network Partitions & Outages:** Transient network partitions, database failovers, or node connectivity outages are temporary and bounded in duration, eventually recovering.

---

## 3. Complete SQL Operations & Transactional Verification

### 3.1 Lane-Specific Batch Claim SQL (Literal Predicates Matching Partial Indexes)

To make the dedicated partial indexes `idx_tasks_claimable_high`, `idx_tasks_claimable_normal`, and `idx_tasks_claimable_low` eligible for query planning without relying on parameter sniffing across prepared-statement generic bounds, TaskFlow implements three dedicated repository queries with compile-time literal predicates. Literal lane-specific predicates make the corresponding partial indexes eligible for consideration. PostgreSQL's cost-based optimizer determines the actual access path. Index usage must be verified using `EXPLAIN (ANALYZE, BUFFERS)` with representative queue sizes, priority distributions, and the actual prepared/unprepared execution path intended for the application:

#### High Lane Query (`priority_rank >= 3`)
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
*(Normal and Low lane queries use identical structure with `priority_rank = 2` and `priority_rank = 1` ordered by `scheduled_at ASC, id ASC`).*

### 3.2 Heartbeat & Lease Renewal SQL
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

### 3.3 Completion SQL (Linearized on `status = 'RUNNING'`)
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
      AND lease_expires_at >= CLOCK_TIMESTAMP() -- MUST HOLD VALID LEASE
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

### 3.4 Strengthened Zombie Reaper Recovery SQL (Strict Execution Ownership)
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

## 4. Application-Level Transaction Service Implementation

The full transactional Java service implementation enforcing dual-table atomicity across all 6 coordination operations is documented in [`docs/STATE_MACHINE_AND_LIFECYCLE.md` (Section 3: Complete Application Transaction Service Implementation)](docs/STATE_MACHINE_AND_LIFECYCLE.md#3-complete-application-transaction-service-implementation).

Every operation:
1. Runs inside `@Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Throwable.class)`.
2. Validates that `tasksUpdated == execsUpdated` (or `tasksClaimed == execsInserted`, `tasksReclaimed == execsReclaimed`).
3. Explicitly throws an unchecked exception triggering full database rollback on mismatch.
4. Prevents task lease renewal or status mutation from committing without its corresponding execution record.

---

## 5. Explicit List of Remaining Genuine Technical Risks

1. **Extreme Worker Polling Scaling ($> 100$ nodes):** While the 3-lane partial indexes and adaptive polling mitigate load in v1, high worker node counts will eventually require PostgreSQL `LISTEN / NOTIFY` on task creation to eliminate polling loops entirely.
2. **Historical Execution Log Growth ($> 50\text{M}$ rows):** Deferring partitioning in v1 simplifies foreign keys. Once execution records reach high volume, composite key range partitioning `(id, started_at)` will be required.
3. **Distributed Third-Party Side-Effect Rollback:** Database fencing guarantees state consistency in PostgreSQL, but cannot roll back external HTTP/payment side effects if a worker is cancelled or reclaimed mid-execution. Handlers must pass `taskId` as an external idempotency key.
4. **Springdoc OpenAPI 3.x API Versioning Schema Merging:** Spring Boot 4 native API versioning may merge multi-version endpoints under identical paths into a single `oneOf` schema in Swagger UI unless explicit `GroupedOpenApi` beans are declared.

