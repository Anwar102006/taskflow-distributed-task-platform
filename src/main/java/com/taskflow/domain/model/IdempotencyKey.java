package com.taskflow.domain.model;

import com.taskflow.domain.exception.DomainValidationException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/**
 * IdempotencyKey Entity.
 * Guarantees duplicate submission prevention scoped by tenant and key.
 */
@Entity
@Table(name = "idempotency_keys")
@IdClass(IdempotencyKeyId.class)
public class IdempotencyKey {

    @Id
    @Column(name = "scope", nullable = false, length = 64)
    private String scope;

    @Id
    @Column(name = "key", nullable = false, length = 128)
    private String key;

    @Column(name = "task_id")
    private UUID taskId;

    @Column(name = "request_hash", nullable = false, length = 64)
    private String requestHash;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private IdempotencyStatus status;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "response_payload", columnDefinition = "jsonb")
    private String responsePayload;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    protected IdempotencyKey() {
    }

    public static IdempotencyKey create(
            String scope,
            String key,
            UUID taskId,
            String requestHash,
            Instant expiresAt
    ) {
        if (key == null || key.isBlank()) {
            throw new DomainValidationException("Idempotency key cannot be null or blank");
        }
        if (requestHash == null || requestHash.isBlank()) {
            throw new DomainValidationException("requestHash cannot be null or blank");
        }
        if (expiresAt == null) {
            throw new DomainValidationException("expiresAt cannot be null");
        }

        IdempotencyKey record = new IdempotencyKey();
        record.scope = (scope != null && !scope.isBlank()) ? scope : "DEFAULT_TENANT";
        record.key = key;
        record.taskId = taskId;
        record.requestHash = requestHash;
        record.status = IdempotencyStatus.PENDING;
        record.responsePayload = null;
        record.createdAt = Instant.now();
        record.expiresAt = expiresAt;
        return record;
    }

    public void complete(String responsePayload) {
        this.status = IdempotencyStatus.COMPLETED;
        this.responsePayload = responsePayload;
    }

    public void fail() {
        this.status = IdempotencyStatus.FAILED;
    }

    public String getScope() {
        return scope;
    }

    public String getKey() {
        return key;
    }

    public UUID getTaskId() {
        return taskId;
    }

    public String getRequestHash() {
        return requestHash;
    }

    public IdempotencyStatus getStatus() {
        return status;
    }

    public String getResponsePayload() {
        return responsePayload;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }
}

