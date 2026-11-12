package com.taskflow.api;

import com.taskflow.api.dto.CreateApiKeyRequest;
import com.taskflow.api.dto.CreateApiKeyResponse;
import com.taskflow.application.ApiKeyService;
import com.taskflow.application.TaskFlowPrincipal;
import com.taskflow.domain.model.TaskFlowRole;
import jakarta.validation.Valid;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Tenant-scoped administrative REST endpoints for API-key issuance and revocation.
 */
@RestController
@RequestMapping("/api/v1/admin/api-keys")
@ConditionalOnProperty(name = "taskflow.api.enabled", havingValue = "true", matchIfMissing = true)
@PreAuthorize("hasRole('ADMIN')")
public class AdminApiKeyController {

    private final ApiKeyService apiKeyService;

    public AdminApiKeyController(ApiKeyService apiKeyService) {
        this.apiKeyService = Objects.requireNonNull(apiKeyService, "apiKeyService cannot be null");
    }

    @PostMapping(
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE
    )
    public ResponseEntity<CreateApiKeyResponse> createApiKey(
            @Valid @RequestBody CreateApiKeyRequest request,
            @AuthenticationPrincipal TaskFlowPrincipal principal
    ) {
        if (principal == null) {
            throw new AuthenticationCredentialsNotFoundException("Authenticated TaskFlowPrincipal is required");
        }

        Set<TaskFlowRole> requestedRoles = request.roles().stream()
                .map(TaskFlowRole::fromString)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        Instant expiresAt = request.expiresAt() != null ? request.expiresAt().toInstant() : null;

        ApiKeyService.CreatedApiKeyResult result = apiKeyService.createClientOrOperatorKey(
                new ApiKeyService.CreateApiKeyCommand(
                        request.clientName(),
                        requestedRoles,
                        expiresAt,
                        principal.tenantId()
                )
        );

        Set<String> responseRoles = result.roles().stream()
                .map(TaskFlowRole::name)
                .collect(Collectors.toUnmodifiableSet());

        CreateApiKeyResponse response = new CreateApiKeyResponse(
                result.keyId(),
                result.keyPrefix(),
                result.clientName(),
                result.tenantId(),
                responseRoles,
                result.createdAt(),
                result.expiresAt(),
                result.apiKey()
        );

        URI location = URI.create("/api/v1/admin/api-keys/" + response.keyId());
        return ResponseEntity.created(location).body(response);
    }

    @PostMapping("/{id}/revoke")
    public ResponseEntity<Void> revokeApiKey(
            @PathVariable("id") UUID targetKeyId,
            @AuthenticationPrincipal TaskFlowPrincipal principal
    ) {
        if (principal == null) {
            throw new AuthenticationCredentialsNotFoundException("Authenticated TaskFlowPrincipal is required");
        }
        apiKeyService.revokeKey(targetKeyId, principal.keyId(), principal.tenantId());
        return ResponseEntity.noContent().build();
    }
}

