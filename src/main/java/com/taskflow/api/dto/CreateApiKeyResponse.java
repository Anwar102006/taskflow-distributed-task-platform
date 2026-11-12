package com.taskflow.api.dto;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/**
 * Response DTO returned once upon API-key creation.
 * The plaintext {@code apiKey} is never persisted and is omitted from {@link #toString()}.
 */
public record CreateApiKeyResponse(
        UUID keyId,
        String keyPrefix,
        String clientName,
        String tenantId,
        Set<String> roles,
        Instant createdAt,
        Instant expiresAt,
        String apiKey
) {
    @Override
    public String toString() {
        return "CreateApiKeyResponse[keyId=" + keyId
                + ", keyPrefix=" + keyPrefix
                + ", clientName=" + clientName
                + ", tenantId=" + tenantId
                + ", roles=" + roles
                + ", createdAt=" + createdAt
                + ", expiresAt=" + expiresAt
                + ", apiKey=REDACTED]";
    }
}

