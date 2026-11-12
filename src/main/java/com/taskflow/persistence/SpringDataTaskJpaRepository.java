package com.taskflow.persistence;

import com.taskflow.domain.model.Task;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Spring Data JPA repository for {@link Task} persistence and PostgreSQL-authoritative inserts.
 */
public interface SpringDataTaskJpaRepository extends JpaRepository<Task, UUID> {

    Optional<Task> findByIdAndTenantId(UUID id, String tenantId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            WITH db_clock AS (SELECT CLOCK_TIMESTAMP() AS now_ts)
            INSERT INTO tasks (
                id, task_type, status, priority_rank, priority, payload,
                scheduled_at, timeout_seconds, retry_count, max_retries, next_attempt_number,
                fencing_token, created_by, tenant_id, created_by_key_id, version, created_at, updated_at
            )
            SELECT
                :id, :taskType, :status, :priorityRank, :priority, CAST(:payload AS jsonb),
                db_clock.now_ts, :timeoutSeconds, :retryCount, :maxRetries, :nextAttemptNumber,
                :fencingToken, :createdBy, :tenantId, CAST(:createdByKeyId AS uuid), :version, db_clock.now_ts, db_clock.now_ts
            FROM db_clock
            """, nativeQuery = true)
    int insertWithDatabaseSchedule(
            @Param("id") UUID id,
            @Param("taskType") String taskType,
            @Param("status") String status,
            @Param("priorityRank") short priorityRank,
            @Param("priority") String priority,
            @Param("payload") String payload,
            @Param("timeoutSeconds") int timeoutSeconds,
            @Param("retryCount") int retryCount,
            @Param("maxRetries") int maxRetries,
            @Param("nextAttemptNumber") int nextAttemptNumber,
            @Param("fencingToken") long fencingToken,
            @Param("createdBy") String createdBy,
            @Param("tenantId") String tenantId,
            @Param("createdByKeyId") UUID createdByKeyId,
            @Param("version") long version
    );

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            WITH db_clock AS (SELECT CLOCK_TIMESTAMP() AS now_ts)
            INSERT INTO tasks (
                id, task_type, status, priority_rank, priority, payload,
                scheduled_at, timeout_seconds, retry_count, max_retries, next_attempt_number,
                fencing_token, created_by, tenant_id, created_by_key_id, version, created_at, updated_at
            )
            SELECT
                :id, :taskType, :status, :priorityRank, :priority, CAST(:payload AS jsonb),
                :scheduledAt, :timeoutSeconds, :retryCount, :maxRetries, :nextAttemptNumber,
                :fencingToken, :createdBy, :tenantId, CAST(:createdByKeyId AS uuid), :version, db_clock.now_ts, db_clock.now_ts
            FROM db_clock
            """, nativeQuery = true)
    int insertWithExplicitSchedule(
            @Param("id") UUID id,
            @Param("taskType") String taskType,
            @Param("status") String status,
            @Param("priorityRank") short priorityRank,
            @Param("priority") String priority,
            @Param("payload") String payload,
            @Param("scheduledAt") Instant scheduledAt,
            @Param("timeoutSeconds") int timeoutSeconds,
            @Param("retryCount") int retryCount,
            @Param("maxRetries") int maxRetries,
            @Param("nextAttemptNumber") int nextAttemptNumber,
            @Param("fencingToken") long fencingToken,
            @Param("createdBy") String createdBy,
            @Param("tenantId") String tenantId,
            @Param("createdByKeyId") UUID createdByKeyId,
            @Param("version") long version
    );
}

