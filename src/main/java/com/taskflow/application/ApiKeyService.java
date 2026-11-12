package com.taskflow.application;

import com.taskflow.domain.exception.DomainValidationException;
import com.taskflow.domain.exception.ResourceNotFoundException;
import com.taskflow.domain.exception.SelfRevocationNotAllowedException;
import com.taskflow.domain.model.ApiKey;
import com.taskflow.domain.model.TaskFlowRole;
import com.taskflow.domain.port.ApiKeyRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Comparator;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Application service for tenant-scoped API key lifecycle management and CLI admin provisioning.
 */
@Service
public class ApiKeyService {

    private final ApiKeyRepository apiKeyRepository;
    private final ApiKeyCryptoService cryptoService;

    public ApiKeyService(
            ApiKeyRepository apiKeyRepository,
            ApiKeyCryptoService cryptoService
    ) {
        this.apiKeyRepository = Objects.requireNonNull(apiKeyRepository, "apiKeyRepository cannot be null");
        this.cryptoService = Objects.requireNonNull(cryptoService, "cryptoService cannot be null");
    }

    public record CreateApiKeyCommand(
            String clientName,
            Set<TaskFlowRole> roles,
            Instant expiresAt,
            String callerTenantId
    ) {
    }

    public record CreatedApiKeyResult(
            UUID keyId,
            String keyPrefix,
            String clientName,
            String tenantId,
            Set<TaskFlowRole> roles,
            Instant createdAt,
            Instant expiresAt,
            String apiKey
    ) {
        @Override
        public String toString() {
            return "CreatedApiKeyResult[keyId=" + keyId
                    + ", keyPrefix=" + keyPrefix
                    + ", clientName=" + clientName
                    + ", tenantId=" + tenantId
                    + ", roles=" + roles
                    + ", createdAt=" + createdAt
                    + ", expiresAt=" + expiresAt
                    + ", apiKey=REDACTED]";
        }
    }

    /**
     * Creates a non-admin API key scoped strictly to the authenticated administrator's tenant.
     * Assigning {@link TaskFlowRole#ROLE_ADMIN} via the API is prohibited.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Throwable.class)
    public CreatedApiKeyResult createClientOrOperatorKey(CreateApiKeyCommand command) {
        Objects.requireNonNull(command, "command cannot be null");
        String clientName = normalizeClientName(command.clientName());
        String tenantId = normalizeTenantId(command.callerTenantId());
        validateFutureExpiration(command.expiresAt());

        if (command.roles() == null || command.roles().isEmpty()) {
            throw new DomainValidationException("At least one role is required");
        }
        for (TaskFlowRole role : command.roles()) {
            if (role == null || !role.isAssignableViaAdminApi()) {
                throw new DomainValidationException(
                        "Only ROLE_CLIENT and ROLE_OPERATOR may be assigned via API; ROLE_ADMIN requires CLI provisioning");
            }
        }

        return persistNewApiKey(clientName, tenantId, Set.copyOf(command.roles()), command.expiresAt());
    }

    /**
     * Soft-revokes an API key inside the caller's tenant.
     * Self-revocation and cross-tenant key revocation are prohibited.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Throwable.class)
    public void revokeKey(UUID targetKeyId, UUID callerKeyId, String callerTenantId) {
        Objects.requireNonNull(targetKeyId, "targetKeyId cannot be null");
        Objects.requireNonNull(callerKeyId, "callerKeyId cannot be null");
        String tenantId = normalizeTenantId(callerTenantId);

        if (targetKeyId.equals(callerKeyId)) {
            throw new SelfRevocationNotAllowedException(
                    "Cannot revoke the API key currently authenticating the request");
        }

        int updated = apiKeyRepository.revokeByIdAndTenantId(targetKeyId, tenantId);
        if (updated == 0) {
            throw new ResourceNotFoundException("API key not found: " + targetKeyId);
        }
    }

    /**
     * Provisions an administrative API key exclusively via CLI bootstrap tooling.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Throwable.class)
    public CreatedApiKeyResult provisionAdminKey(String clientName, String tenantId, Instant expiresAt) {
        String safeClientName = (clientName != null && !clientName.isBlank())
                ? normalizeClientName(clientName)
                : "bootstrap-admin";
        String safeTenantId = (tenantId != null && !tenantId.isBlank())
                ? normalizeTenantId(tenantId)
                : "default";
        validateFutureExpiration(expiresAt);

        return persistNewApiKey(safeClientName, safeTenantId, Set.of(TaskFlowRole.ROLE_ADMIN), expiresAt);
    }

    private CreatedApiKeyResult persistNewApiKey(
            String clientName,
            String tenantId,
            Set<TaskFlowRole> roles,
            Instant expiresAt
    ) {
        ApiKeyCryptoService.GeneratedKeyMaterial material = cryptoService.generateKeyMaterial();
        String serializedRoles = roles.stream()
                .map(TaskFlowRole::name)
                .sorted(Comparator.naturalOrder())
                .collect(Collectors.joining(","));

        ApiKey domainKey = ApiKey.create(
                material.keyPrefix(),
                material.salt(),
                material.secretHash(),
                clientName,
                tenantId,
                serializedRoles,
                expiresAt
        );

        ApiKey persisted = apiKeyRepository.persistNew(domainKey);
        return new CreatedApiKeyResult(
                persisted.getId(),
                persisted.getKeyPrefix(),
                persisted.getClientName(),
                persisted.getTenantId(),
                roles,
                persisted.getCreatedAt(),
                persisted.getExpiresAt(),
                material.rawApiKey()
        );
    }

    private static String normalizeClientName(String clientName) {
        if (clientName == null || clientName.isBlank()) {
            throw new DomainValidationException("clientName cannot be null or blank");
        }
        String trimmed = clientName.trim();
        if (trimmed.length() > 128) {
            throw new DomainValidationException("clientName cannot exceed 128 characters");
        }
        return trimmed;
    }

    private static String normalizeTenantId(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new DomainValidationException("tenantId cannot be null or blank");
        }
        String trimmed = tenantId.trim();
        if (trimmed.length() > 64) {
            throw new DomainValidationException("tenantId cannot exceed 64 characters");
        }
        return trimmed;
    }

    private static void validateFutureExpiration(Instant expiresAt) {
        if (expiresAt != null && !expiresAt.isAfter(Instant.now())) {
            throw new DomainValidationException("expiresAt must be in the future");
        }
    }
}

