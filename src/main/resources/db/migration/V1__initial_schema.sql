-- TaskFlow Initial Schema Migration
-- Database: PostgreSQL 16+
-- Flyway Version: 11.0.0
-- Architecture Baseline: Revision 1.4.5

-- 1. Tasks Table (Central Aggregate Root)
CREATE TABLE tasks (
    id UUID DEFAULT gen_random_uuid() PRIMARY KEY,
    task_type VARCHAR(64) NOT NULL,
    status VARCHAR(32) NOT NULL,
    priority_rank SMALLINT NOT NULL DEFAULT 2,
    priority VARCHAR(16) NOT NULL DEFAULT 'NORMAL',
    payload JSONB NOT NULL DEFAULT '{}',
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

-- 2. Task Executions Table (Historical Execution Log)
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
    CONSTRAINT uq_execution_task UNIQUE (id, task_id)
);

-- 3. Task Artifacts Table (Binary Metadata)
CREATE TABLE task_artifacts (
    id UUID DEFAULT gen_random_uuid() PRIMARY KEY,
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

-- 4. Worker Nodes Table (Cluster Membership Registry)
CREATE TABLE worker_nodes (
    id VARCHAR(64) PRIMARY KEY,
    hostname VARCHAR(128) NOT NULL,
    ip_address VARCHAR(45) NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE',
    active_executions_count INTEGER NOT NULL DEFAULT 0,
    max_concurrency INTEGER NOT NULL DEFAULT 16,
    started_at TIMESTAMPTZ NOT NULL DEFAULT CLOCK_TIMESTAMP(),
    last_heartbeat_at TIMESTAMPTZ NOT NULL DEFAULT CLOCK_TIMESTAMP(),

    CONSTRAINT chk_worker_status CHECK (
        status IN ('ACTIVE', 'DRAINING', 'UNHEALTHY', 'TERMINATED')
    )
);

-- 5. Idempotency Keys Table (Deduplication Store)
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
    CONSTRAINT chk_idemp_status CHECK (
        status IN ('PENDING', 'COMPLETED', 'FAILED')
    )
);

-- 6. API Keys Table (Authentication & RBAC)
CREATE TABLE api_keys (
    id UUID DEFAULT gen_random_uuid() PRIMARY KEY,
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

-- Indexes: Multi-Lane Partial Indexes & Lookups

-- High-Priority Polling Lane (CRITICAL=4, HIGH=3)
CREATE INDEX idx_tasks_claimable_high ON tasks (priority_rank DESC, scheduled_at ASC, id ASC)
WHERE status IN ('PENDING', 'RETRY_WAIT') AND priority_rank >= 3;

-- Normal-Priority Polling Lane (NORMAL=2)
CREATE INDEX idx_tasks_claimable_normal ON tasks (scheduled_at ASC, id ASC)
WHERE status IN ('PENDING', 'RETRY_WAIT') AND priority_rank = 2;

-- Low-Priority Polling Lane (LOW=1)
CREATE INDEX idx_tasks_claimable_low ON tasks (scheduled_at ASC, id ASC)
WHERE status IN ('PENDING', 'RETRY_WAIT') AND priority_rank = 1;

-- Zombie Reaper Index (RUNNING and CANCEL_REQUESTED tasks with expired leases)
CREATE INDEX idx_tasks_lease_reaper ON tasks (lease_expires_at ASC)
WHERE status IN ('RUNNING', 'CANCEL_REQUESTED');

-- Execution history lookup by task
CREATE INDEX idx_executions_task_attempt ON task_executions (task_id, attempt_number ASC);

-- Idempotency key expiration cleanup index
CREATE INDEX idx_idempotency_expires ON idempotency_keys (expires_at ASC);

-- API Key prefix indexed lookup for auth filter resolution
CREATE INDEX idx_api_keys_prefix ON api_keys (key_prefix)
WHERE is_active = TRUE;

-- S3 Artifact lookup by task
CREATE INDEX idx_artifacts_task_id ON task_artifacts (task_id);

