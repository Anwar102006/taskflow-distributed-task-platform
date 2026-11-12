-- =============================================================================
-- TaskFlow Immutable Migration V2: Task Tenant Isolation & API-Key Ownership
-- Phase 2 Increment 2
-- =============================================================================

ALTER TABLE tasks
    ADD COLUMN tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    ADD COLUMN created_by_key_id UUID REFERENCES api_keys(id) ON DELETE SET NULL;

CREATE INDEX idx_tasks_tenant_id
    ON tasks (tenant_id, id);

