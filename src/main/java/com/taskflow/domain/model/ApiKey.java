package com.taskflow.domain.model;

import com.taskflow.domain.exception.DomainValidationException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/**
 * ApiKey Entity.
 * Authentication credential storing prefix, salt, and SHA-256 hash.
 */
@Entity
@Table(name = "api_keys")
public class ApiKey {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "key_prefix", nullable = false, length = 16)
    private String keyPrefix;

    @Column(name = "salt", nullable = false, length = 32)
    private String salt;

    @Column(name = "secret_hash", nullable = false, unique = true, length = 64)
    private String secretHash;

    @Column(name = "client_name", nullable = false, length = 128)
    private String clientName;

    @Column(name = "tenant_id", nullable = false, length = 64)
    private String tenantId;

    @Column(name = "roles", nullable = false, length = 255)
    private String roles;

    @Column(name = "is_active", nullable = false)
    private boolean isActive;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "expires_at")
    private Instant expiresAt;

    protected ApiKey() {
    }

    public static ApiKey create(
            String keyPrefix,
            String salt,
            String secretHash,
            String clientName,
            String tenantId,
            String roles,
            Instant expiresAt
    ) {
        if (keyPrefix == null || keyPrefix.isBlank()) {
            throw new DomainValidationException("keyPrefix cannot be null or blank");
        }
        if (salt == null || salt.isBlank()) {
            throw new DomainValidationException("salt cannot be null or blank");
        }
        if (secretHash == null || secretHash.isBlank()) {
            throw new DomainValidationException("secretHash cannot be null or blank");
        }
        if (clientName == null || clientName.isBlank()) {
            throw new DomainValidationException("clientName cannot be null or blank");
        }
        if (clientName.length() > 64) {
            throw new DomainValidationException("clientName cannot exceed 64 characters");
        }

        ApiKey key = new ApiKey();
        key.id = UUID.randomUUID();
        key.keyPrefix = keyPrefix;
        key.salt = salt;
        key.secretHash = secretHash;
        key.clientName = clientName;
        key.tenantId = (tenantId != null && !tenantId.isBlank()) ? tenantId : "default";
        key.roles = (roles != null && !roles.isBlank()) ? roles : "ROLE_CLIENT";
        key.isActive = true;
        key.createdAt = Instant.now();
        key.expiresAt = expiresAt;
        return key;
    }

    public boolean isValid(Instant now) {
        if (!isActive) {
            return false;
        }
        return expiresAt == null || expiresAt.isAfter(now);
    }

    /**
     * Soft-revokes this API key.
     */
    public void revoke() {
        this.isActive = false;
    }

    public UUID getId() {
        return id;
    }

    public String getKeyPrefix() {
        return keyPrefix;
    }

    public String getSalt() {
        return salt;
    }

    public String getSecretHash() {
        return secretHash;
    }

    public String getClientName() {
        return clientName;
    }

    public String getTenantId() {
        return tenantId;
    }

    public String getRoles() {
        return roles;
    }

    public boolean isActive() {
        return isActive;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }
}

