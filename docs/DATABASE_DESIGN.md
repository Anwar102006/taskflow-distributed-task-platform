# TaskFlow: Database Entity Proposal & Relational Schema Design

**Document Version:** 1.4.5  
**Status:** Architecture Revision 1.4.5 — Final Cancellation and Documentation Consistency Audit  
**Author:** Principal Backend Engineer & Distributed Systems Architect  
**Project:** TaskFlow - Distributed Task Processing and Automation Platform  

---

## 1. Relational Database Selection: PostgreSQL 16+

PostgreSQL 16 is the foundational persistence and distributed coordination engine for TaskFlow based on five core architectural capabilities:
1. **Row-Level Locking with `SKIP LOCKED`:** Enables atomic, zero-contention task claiming across multiple parallel worker nodes without external coordination brokers.
2. **Atomic Multi-Table Data-Modifying CTEs:** Supports multi-step atomic operations (such as batch claiming with individual UUID generation, monotonic attempt assignment, and execution log creation) inside a single SQL statement.
3. **Robust Transactional Isolation (ACID):** Ensures state transitions, execution attempt records, and idempotency states are committed atomically.
4. **Composite Foreign Key Referential Integrity:** Enforces cross-table referential integrity so that artifacts cannot reference mismatched tasks and executions.
5. **Deterministic Fencing via Conditional Updates:** Supports cryptographic fencing tokens and leases directly within SQL `UPDATE ... WHERE current_execution_id = ... AND fencing_token = ... AND lease_expires_at >= CLOCK_TIMESTAMP()`.

---

## 2. Entity-Relationship Diagram (ERD) — Revision 1.4.1

```mermaid
erDiagram
    TASKS ||--o{ TASK_EXECUTIONS : "has execution history"
    TASKS ||--o{ TASK_ARTIFACTS : "owns"
    TASK_EXECUTIONS ||--o{ TASK_ARTIFACTS : "produces (composite FK)"
    WORKER_NODES ||--o{ TASK_EXECUTIONS : "executes"
    IDEMPOTENCY_KEYS ||--o| TASKS : "deduplicates and references"
    API_KEYS ||--o{ TASKS : "submits"

    TASKS {
        uuid id PK
        varchar task_type
        varchar status
        smallint priority_rank
        varchar priority
        jsonb payload
        jsonb result
        timestamp scheduled_at
        integer timeout_seconds
        integer retry_count
        integer max_retries
        integer next_attempt_number
        uuid current_execution_id
        varchar lease_owner
        timestamp lease_expires_at
        bigint fencing_token
        varchar created_by
        bigint version
        timestamp created_at
        timestamp updated_at
    }

    TASK_EXECUTIONS {
        uuid id PK
        uuid task_id FK
        varchar worker_id FK
        bigint fencing_token
        integer attempt_number
        varchar status
        timestamp started_at
        timestamp completed_at
        timestamp heartbeat_at
        timestamp lease_expires_at
        text error_message
        text error_stack_trace
    }

    TASK_ARTIFACTS {
        uuid id PK
        uuid task_id FK
        uuid execution_id FK
        varchar file_name
        bigint file_size_bytes
        varchar content_type
        varchar s3_bucket
        varchar s3_key UK
        varchar checksum_sha256
        timestamp created_at
    }

    WORKER_NODES {
        varchar id PK
        varchar hostname
        varchar ip_address
        varchar status
        integer active_executions_count
        integer max_concurrency
        timestamp started_at
        timestamp last_heartbeat_at
    }

    IDEMPOTENCY_KEYS {
        varchar scope PK
        varchar key PK
        uuid task_id FK
        varchar request_hash
        varchar status
        jsonb response_payload
        timestamp created_at
        timestamp expires_at
    }

    API_KEYS {
        uuid id PK
        varchar key_prefix
        varchar salt
        varchar secret_hash UK
        varchar client_name
        varchar tenant_id
        varchar roles
        boolean is_active
        timestamp created_at
        timestamp expires_at
    }
```

---

## 3. Detailed Table Specifications & DDL (PostgreSQL 16)

### 3.1 Table: `tasks`
The central aggregate root capturing task metadata, execution status, scheduling parameters, lease ownership, and fencing tokens.

```sql
CREATE TABLE tasks (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    task_type VARCHAR(64) NOT NULL,
    status VARCHAR(32) NOT NULL,
    priority_rank SMALLINT NOT NULL DEFAULT 2,
    priority VARCHAR(16) NOT NULL DEFAULT 'NORMAL',
    payload JSONB NOT NULL DEFAULT '{}'::jsonb,
    result JSONB,
    scheduled_at TIMESTAMPTZ NOT NULL DEFAULT CLOCK_TIMESTAMP(),
    timeout_seconds INTEGER NOT NULL DEFAULT 300,
    retry_count INTEGER NOT NULL DEFAULT 0,
    max_retries INTEGER NOT NULL DEFAULT 3,
    next_attempt_number INTEGER NOT NULL DEFAULT 1,
    
    -- Distributed Worker Lease and Stale-Worker Fencing
    current_execution_id UUID,
    lease_owner VARCHAR(64),
    lease_expires_at TIMESTAMPTZ,
    fencing_token BIGINT NOT NULL DEFAULT 0,
    
    created_by VARCHAR(64) NOT NULL DEFAULT 'SYSTEM',
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CLOCK_TIMESTAMP(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CLOCK_TIMESTAMP(),

    CONSTRAINT chk_tasks_status CHECK (
        status IN ('PENDING', 'RUNNING', 'RETRY_WAIT', 'COMPLETED', 'DEAD_LETTER', 'CANCEL_REQUESTED', 'CANCELLED')
    ),
    CONSTRAINT chk_tasks_priority_mapping CHECK (
        (priority = 'CRITICAL' AND priority_rank = 4) OR
        (priority = 'HIGH'     AND priority_rank = 3) OR
        (priority = 'NORMAL'   AND priority_rank = 2) OR
        (priority = 'LOW'      AND priority_rank = 1)
    ),
    CONSTRAINT chk_tasks_retries CHECK (
        retry_count >= 0 AND max_retries >= 0 AND retry_count <= max_retries + 1
    ),
    CONSTRAINT chk_tasks_attempts CHECK (
        next_attempt_number >= 1
    )
);
```

### 3.2 Table: `task_executions`
Historical log of execution attempts. A record is mutable *only* while `status = 'RUNNING'` for heartbeat pulses and lease renewal; once it transitions to a terminal state (`COMPLETED`, `FAILED`, `ABANDONED`, `CANCELLED`), it becomes permanently immutable.

```sql
CREATE TABLE task_executions (
    id UUID PRIMARY KEY,
    task_id UUID NOT NULL REFERENCES tasks(id) ON DELETE CASCADE,
    worker_id VARCHAR(64) NOT NULL,
    fencing_token BIGINT NOT NULL,
    attempt_number INTEGER NOT NULL,
    status VARCHAR(32) NOT NULL,
    started_at TIMESTAMPTZ NOT NULL DEFAULT CLOCK_TIMESTAMP(),
    completed_at TIMESTAMPTZ,
    heartbeat_at TIMESTAMPTZ NOT NULL DEFAULT CLOCK_TIMESTAMP(),
    lease_expires_at TIMESTAMPTZ NOT NULL,
    error_message TEXT,
    error_stack_trace TEXT,

    CONSTRAINT chk_execution_status CHECK (
        status IN ('RUNNING', 'COMPLETED', 'FAILED', 'ABANDONED', 'CANCELLED')
    ),
    CONSTRAINT uq_task_attempt UNIQUE (task_id, attempt_number),
    -- Essential for composite foreign key constraint from task_artifacts:
    CONSTRAINT uq_execution_task UNIQUE (id, task_id)
);
```

### 3.3 Table: `task_artifacts`
Metadata for binary files (reports, archives, datasets) generated during execution and stored in S3/MinIO.

*Strict Referential Integrity:* A composite foreign key references `task_executions(id, task_id)`, mathematically guaranteeing that `task_artifacts.task_id` and `task_artifacts.execution_id` cannot refer to different logical tasks.

```sql
CREATE TABLE task_artifacts (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    task_id UUID NOT NULL,
    execution_id UUID NOT NULL,
    file_name VARCHAR(255) NOT NULL,
    file_size_bytes BIGINT NOT NULL,
    content_type VARCHAR(128) NOT NULL,
    s3_bucket VARCHAR(128) NOT NULL,
    s3_key VARCHAR(512) NOT NULL UNIQUE,
    checksum_sha256 VARCHAR(64) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CLOCK_TIMESTAMP(),

    CONSTRAINT fk_artifacts_execution_task 
        FOREIGN KEY (execution_id, task_id) 
        REFERENCES task_executions(id, task_id) 
        ON DELETE CASCADE
);
```

### 3.4 Table: `worker_nodes`
Dynamic cluster registry of active worker instances, their capacity, and liveness pulses.

```sql
CREATE TABLE worker_nodes (
    id VARCHAR(64) PRIMARY KEY,
    hostname VARCHAR(128) NOT NULL,
    ip_address VARCHAR(45) NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE',
    active_executions_count INTEGER NOT NULL DEFAULT 0,
    max_concurrency INTEGER NOT NULL DEFAULT 16,
    started_at TIMESTAMPTZ NOT NULL DEFAULT CLOCK_TIMESTAMP(),
    last_heartbeat_at TIMESTAMPTZ NOT NULL DEFAULT CLOCK_TIMESTAMP(),

    CONSTRAINT chk_worker_status CHECK (status IN ('ACTIVE', 'DRAINING', 'UNHEALTHY', 'TERMINATED'))
);
```

### 3.5 Table: `idempotency_keys`
Guarantees deduplication for task submission across network retries, scoped by tenant/client.

```sql
CREATE TABLE idempotency_keys (
    scope VARCHAR(64) NOT NULL DEFAULT 'DEFAULT_TENANT',
    key VARCHAR(128) NOT NULL,
    task_id UUID REFERENCES tasks(id) ON DELETE SET NULL,
    request_hash VARCHAR(64) NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'PENDING',
    response_payload JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CLOCK_TIMESTAMP(),
    expires_at TIMESTAMPTZ NOT NULL,

    PRIMARY KEY (scope, key),
    CONSTRAINT chk_idemp_status CHECK (status IN ('PENDING', 'COMPLETED', 'FAILED'))
);
```

### 3.6 Table: `api_keys`
Machine-to-machine authentication table storing salt, SHA-256 hash, prefix, and tenant authorization roles.

```sql
CREATE TABLE api_keys (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    key_prefix VARCHAR(16) NOT NULL,
    salt VARCHAR(32) NOT NULL,
    secret_hash VARCHAR(64) NOT NULL UNIQUE,
    client_name VARCHAR(128) NOT NULL,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    roles VARCHAR(255) NOT NULL DEFAULT 'ROLE_CLIENT',
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CLOCK_TIMESTAMP(),
    expires_at TIMESTAMPTZ
);
```

---

## 4. Indexing Strategy: Multi-Lane Partial Indexes

To provide dedicated index structures targeting claim latency under $5\text{ ms}$ (note: sub-5ms figures represent benchmark qualification targets, not verified performance results; actual latency must be empirically measured under the documented benchmark environment and measurement procedures in [DEPLOYMENT_AND_TESTING.md](DEPLOYMENT_AND_TESTING.md#2-realistic-performance-benchmark-qualification)) without breaking B-Tree sort ordering with runtime dynamic `CASE` expressions, TaskFlow establishes **Three Reconciled Partial Indexes** matching the multi-lane queries identically. Literal lane-specific predicates make the corresponding partial indexes eligible for consideration. PostgreSQL's cost-based optimizer determines the actual access path. Index usage must be verified using `EXPLAIN (ANALYZE, BUFFERS)` with representative queue sizes, priority distributions, and the actual prepared/unprepared execution path intended for the application:

```sql
-- 1. High-Priority Polling Lane (CRITICAL=4, HIGH=3)
CREATE INDEX idx_tasks_claimable_high ON tasks (priority_rank DESC, scheduled_at ASC, id ASC)
WHERE status IN ('PENDING', 'RETRY_WAIT') AND priority_rank >= 3;

-- 2. Normal-Priority Polling Lane (NORMAL=2)
CREATE INDEX idx_tasks_claimable_normal ON tasks (scheduled_at ASC, id ASC)
WHERE status IN ('PENDING', 'RETRY_WAIT') AND priority_rank = 2;

-- 3. Low-Priority Polling Lane (LOW=1)
CREATE INDEX idx_tasks_claimable_low ON tasks (scheduled_at ASC, id ASC)
WHERE status IN ('PENDING', 'RETRY_WAIT') AND priority_rank = 1;

-- 4. Zombie Reaper Index: Instantly identify RUNNING and CANCEL_REQUESTED tasks with expired leases
CREATE INDEX idx_tasks_lease_reaper ON tasks (lease_expires_at ASC)
WHERE status IN ('RUNNING', 'CANCEL_REQUESTED');

-- 5. Execution history lookup by task
CREATE INDEX idx_executions_task_attempt ON task_executions (task_id, attempt_number ASC);

-- 6. Idempotency key lookup and expiration cleanup index
CREATE INDEX idx_idempotency_expires ON idempotency_keys (expires_at ASC);

-- 7. API Key prefix indexed lookup for fast auth filter resolution
CREATE INDEX idx_api_keys_prefix ON api_keys (key_prefix)
WHERE is_active = TRUE;

-- 8. S3 Artifact lookup by task
CREATE INDEX idx_artifacts_task_id ON task_artifacts (task_id);
```

---

## 5. DLQ Replay Semantics & Monotonic Attempt Numbering

When a dead-lettered task is replayed via `POST /api/v1/dlq/{id}/replay`:
1. **Preservation of History:** All historical rows in `task_executions` remain completely untouched.
2. **Task State Reset:**
   ```sql
   UPDATE tasks
   SET status = 'PENDING',
       retry_count = 0,
       scheduled_at = CLOCK_TIMESTAMP(),
       updated_at = CLOCK_TIMESTAMP()
   WHERE id = :taskId
     AND status = 'DEAD_LETTER';
   ```
3. **Monotonic Attempt Sequence:**
   Notice that `next_attempt_number` is **NOT reset**. 
   If a task failed through attempts 1, 2, 3, and 4 before entering `DEAD_LETTER`, `next_attempt_number` remains at 5.
   When the replayed task is claimed by a worker, the new execution record is assigned `attempt_number = 5`.
   This mathematically guarantees that `uq_task_attempt UNIQUE (task_id, attempt_number)` is never violated on replay, and the execution history provides an unbroken chronological timeline of every attempt across the lifetime of the task.

---

## 6. Concurrent Idempotency Key Cleanup (Bounded CTE)

In PostgreSQL, executing `DELETE ... LIMIT N` is syntactically invalid. TaskFlow executes a safe, bounded Common Table Expression (CTE) with `SKIP LOCKED`:

```sql
WITH to_delete AS (
    SELECT scope, key
    FROM idempotency_keys
    WHERE expires_at < CLOCK_TIMESTAMP()
    ORDER BY expires_at ASC
    LIMIT :batchSize
    FOR UPDATE SKIP LOCKED
)
DELETE FROM idempotency_keys k
USING to_delete d
WHERE k.scope = d.scope AND k.key = d.key;
```

---

## 7. Deferred Table Partitioning Architecture (Future Roadmap)

While table partitioning on `task_executions` is deferred from Version 1 to preserve relational foreign key simplicity, future partitioning is architected as follows:
1. When scale exceeds 50 million executions, `task_executions` will be partitioned by range: `PARTITION BY RANGE (started_at)`.
2. The primary key will become composite: `PRIMARY KEY (id, started_at)`.
3. To maintain strict referential integrity without cross-partition scanning, `task_artifacts` will include `execution_started_at TIMESTAMPTZ NOT NULL`, referencing `task_executions(id, started_at)`.
