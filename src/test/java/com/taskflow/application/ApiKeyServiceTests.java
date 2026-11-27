package com.taskflow.application;

import com.taskflow.domain.exception.DomainValidationException;
import com.taskflow.domain.exception.ResourceNotFoundException;
import com.taskflow.domain.exception.SelfRevocationNotAllowedException;
import com.taskflow.domain.model.ApiKey;
import com.taskflow.domain.model.TaskFlowRole;
import com.taskflow.domain.port.ApiKeyRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("ApiKeyService Unit Verification")
class ApiKeyServiceTests {

    @Mock
    private ApiKeyRepository apiKeyRepository;

    private ApiKeyCryptoService cryptoService;
    private ApiKeyService apiKeyService;

    @BeforeEach
    void setUp() {
        cryptoService = new ApiKeyCryptoService();
        apiKeyService = new ApiKeyService(apiKeyRepository, cryptoService);
    }

    @Test
    @DisplayName("Creates client/operator key strictly within caller tenant and never stores raw secret")
    void createsClientOrOperatorKeyInCallerTenant() {
        when(apiKeyRepository.persistNew(any(ApiKey.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        ApiKeyService.CreatedApiKeyResult created = apiKeyService.createClientOrOperatorKey(
                new ApiKeyService.CreateApiKeyCommand(
                        "orders-worker-client",
                        Set.of(TaskFlowRole.ROLE_CLIENT, TaskFlowRole.ROLE_OPERATOR),
                        Instant.now().plus(30, ChronoUnit.DAYS),
                        "tenant-acme"
                )
        );

        ArgumentCaptor<ApiKey> captor = ArgumentCaptor.forClass(ApiKey.class);
        verify(apiKeyRepository).persistNew(captor.capture());
        ApiKey persisted = captor.getValue();

        assertThat(persisted.getTenantId()).isEqualTo("tenant-acme");
        assertThat(persisted.getRoles()).isEqualTo("ROLE_CLIENT,ROLE_OPERATOR");
        assertThat(persisted.getSecretHash()).doesNotContain(created.apiKey());
        assertThat(created.apiKey()).startsWith("tf_live_" + persisted.getKeyPrefix() + "_");
        assertThat(created.toString()).doesNotContain(created.apiKey());
    }

    @Test
    @DisplayName("Assigning ROLE_ADMIN via API service is prohibited")
    void prohibitsRoleAdminViaApi() {
        assertThatThrownBy(() -> apiKeyService.createClientOrOperatorKey(
                new ApiKeyService.CreateApiKeyCommand(
                        "escalated-client",
                        Set.of(TaskFlowRole.ROLE_ADMIN),
                        null,
                        "tenant-acme"
                )
        )).isInstanceOf(DomainValidationException.class)
                .hasMessageContaining("ROLE_ADMIN");

        verifyNoInteractions(apiKeyRepository);
    }

    @Test
    @DisplayName("Self-revocation is rejected before querying persistence")
    void preventsSelfRevocation() {
        UUID keyId = UUID.randomUUID();
        assertThatThrownBy(() -> apiKeyService.revokeKey(keyId, keyId, "tenant-acme"))
                .isInstanceOf(SelfRevocationNotAllowedException.class);

        verifyNoInteractions(apiKeyRepository);
    }

    @Test
    @DisplayName("Missing or cross-tenant revocation throws ResourceNotFoundException")
    void crossTenantOrMissingRevocationThrowsNotFound() {
        UUID targetId = UUID.randomUUID();
        UUID callerId = UUID.randomUUID();
        when(apiKeyRepository.revokeByIdAndTenantId(targetId, "tenant-a")).thenReturn(0);

        assertThatThrownBy(() -> apiKeyService.revokeKey(targetId, callerId, "tenant-a"))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("CLI admin provisioning creates ROLE_ADMIN key with defaults")
    void provisionsAdminKey() {
        when(apiKeyRepository.persistNew(any(ApiKey.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        ApiKeyService.CreatedApiKeyResult result = apiKeyService.provisionAdminKey(null, null, null);

        assertThat(result.clientName()).isEqualTo("bootstrap-admin");
        assertThat(result.tenantId()).isEqualTo("default");
        assertThat(result.roles()).containsExactly(TaskFlowRole.ROLE_ADMIN);
        assertThat(result.apiKey()).startsWith("tf_live_");
    }

    @Test
    @DisplayName("Client name of exact 64 characters is accepted and persisted without modification")
    void exact64CharClientNameIsPersistedWithoutTruncation() {
        when(apiKeyRepository.persistNew(any(ApiKey.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        String exact64Name = "a".repeat(64);
        ApiKeyService.CreatedApiKeyResult result = apiKeyService.createClientOrOperatorKey(
                new ApiKeyService.CreateApiKeyCommand(
                        exact64Name,
                        Set.of(TaskFlowRole.ROLE_CLIENT),
                        null,
                        "tenant-acme"
                )
        );

        assertThat(result.clientName()).isEqualTo(exact64Name);
        assertThat(result.clientName().length()).isEqualTo(64);
    }

    @Test
    @DisplayName("Client name exceeding 64 characters is rejected at API-key creation time")
    void clientNameExceeding64CharsIsRejected() {
        String name65 = "a".repeat(65);
        assertThatThrownBy(() -> apiKeyService.createClientOrOperatorKey(
                new ApiKeyService.CreateApiKeyCommand(
                        name65,
                        Set.of(TaskFlowRole.ROLE_CLIENT),
                        null,
                        "tenant-acme"
                )
        )).isInstanceOf(DomainValidationException.class)
                .hasMessageContaining("clientName cannot exceed 64 characters");

        verifyNoInteractions(apiKeyRepository);
    }

    @Test
    @DisplayName("CLI admin provisioning rejects client name exceeding 64 characters")
    void cliAdminProvisioningRejectsClientNameExceeding64Chars() {
        String name65 = "admin-".concat("x".repeat(60)); // 66 chars
        assertThatThrownBy(() -> apiKeyService.provisionAdminKey(name65, "default", null))
                .isInstanceOf(DomainValidationException.class)
                .hasMessageContaining("clientName cannot exceed 64 characters");

        verifyNoInteractions(apiKeyRepository);
    }
}

