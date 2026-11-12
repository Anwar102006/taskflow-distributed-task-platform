package com.taskflow.application;

import com.taskflow.domain.model.TaskFlowRole;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Authenticated API-key caller identity attached to the Spring Security context.
 * Never holds plaintext secrets, salts, or hashes.
 */
public record TaskFlowPrincipal(
        UUID keyId,
        String keyPrefix,
        String clientName,
        String tenantId,
        Set<TaskFlowRole> roles
) {

    public TaskFlowPrincipal {
        Objects.requireNonNull(keyId, "keyId cannot be null");
        if (keyPrefix == null || keyPrefix.isBlank()) {
            throw new IllegalArgumentException("keyPrefix cannot be null or blank");
        }
        if (clientName == null || clientName.isBlank()) {
            throw new IllegalArgumentException("clientName cannot be null or blank");
        }
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId cannot be null or blank");
        }
        roles = roles != null ? Set.copyOf(roles) : Set.of();
    }
}

