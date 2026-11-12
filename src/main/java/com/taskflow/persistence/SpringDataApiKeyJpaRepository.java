package com.taskflow.persistence;

import com.taskflow.domain.model.ApiKey;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Spring Data JPA repository for {@link ApiKey} persistence, PostgreSQL clock validation,
 * and tenant-scoped administration.
 */
public interface SpringDataApiKeyJpaRepository extends JpaRepository<ApiKey, UUID> {

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            WITH db_clock AS (SELECT CLOCK_TIMESTAMP() AS now_ts)
            INSERT INTO api_keys (
                id, key_prefix, salt, secret_hash, client_name, tenant_id, roles, is_active, created_at, expires_at
            )
            SELECT
                :id, :keyPrefix, :salt, :secretHash, :clientName, :tenantId, :roles, :isActive, db_clock.now_ts, CAST(:expiresAt AS timestamptz)
            FROM db_clock
            """, nativeQuery = true)
    int insertApiKey(
            @Param("id") UUID id,
            @Param("keyPrefix") String keyPrefix,
            @Param("salt") String salt,
            @Param("secretHash") String secretHash,
            @Param("clientName") String clientName,
            @Param("tenantId") String tenantId,
            @Param("roles") String roles,
            @Param("isActive") boolean isActive,
            @Param("expiresAt") Instant expiresAt
    );

    @Query(value = """
            SELECT *
            FROM api_keys
            WHERE key_prefix = :keyPrefix
              AND is_active = TRUE
              AND (expires_at IS NULL OR expires_at > CLOCK_TIMESTAMP())
            """, nativeQuery = true)
    List<ApiKey> findActiveNonExpiredByPrefix(@Param("keyPrefix") String keyPrefix);

    Optional<ApiKey> findByIdAndTenantId(UUID id, String tenantId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            UPDATE api_keys
            SET is_active = FALSE
            WHERE id = :id
              AND tenant_id = :tenantId
            """, nativeQuery = true)
    int revokeByIdAndTenantId(@Param("id") UUID id, @Param("tenantId") String tenantId);
}

