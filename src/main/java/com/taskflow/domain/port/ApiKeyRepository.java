package com.taskflow.domain.port;

import com.taskflow.domain.model.ApiKey;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Domain repository port for {@link ApiKey} persistence and tenant-scoped administration.
 */
public interface ApiKeyRepository {

    /**
     * Persists a newly created {@link ApiKey} using PostgreSQL's authoritative clock for {@code created_at}.
     */
    ApiKey persistNew(ApiKey apiKey);

    /**
     * Finds active, non-expired keys matching the indexed key prefix using PostgreSQL {@code CLOCK_TIMESTAMP()}.
     */
    List<ApiKey> findActiveNonExpiredByPrefix(String keyPrefix);

    /**
     * Finds an API key strictly scoped to the given tenant.
     */
    Optional<ApiKey> findByIdAndTenantId(UUID id, String tenantId);

    /**
     * Soft-revokes an API key within the specified tenant.
     *
     * @return number of rows updated (1 if present in tenant, 0 if missing or outside tenant)
     */
    int revokeByIdAndTenantId(UUID id, String tenantId);
}

