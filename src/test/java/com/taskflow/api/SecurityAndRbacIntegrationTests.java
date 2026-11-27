package com.taskflow.api;

import com.taskflow.application.ApiKeyCryptoService;
import com.taskflow.application.ApiKeyService;
import com.taskflow.domain.model.ApiKey;
import com.taskflow.domain.model.TaskFlowRole;
import com.taskflow.domain.port.ApiKeyRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
@DisplayName("API-Key Authentication, RBAC & Tenant Isolation Integration Tests")
class SecurityAndRbacIntegrationTests {

    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("taskflow_sec_test")
            .withUsername("taskflow_sec_user")
            .withPassword("taskflow_sec_pw");

    @DynamicPropertySource
    static void configureDatasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private JsonMapper jsonMapper;

    @Autowired
    private ApiKeyService apiKeyService;

    @Autowired
    private ApiKeyRepository apiKeyRepository;

    @MockitoSpyBean
    private ApiKeyCryptoService cryptoService;

    private MockMvc mockMvc;
    private ApiKeyService.CreatedApiKeyResult adminTenantA;
    private ApiKeyService.CreatedApiKeyResult clientTenantA;
    private ApiKeyService.CreatedApiKeyResult operatorTenantA;
    private ApiKeyService.CreatedApiKeyResult adminTenantB;
    private ApiKeyService.CreatedApiKeyResult clientTenantB;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(springSecurity())
                .build();
        jdbcTemplate.execute("DELETE FROM tasks");
        jdbcTemplate.execute("DELETE FROM api_keys");

        adminTenantA = apiKeyService.provisionAdminKey("admin-a", "tenant-a", null);
        clientTenantA = apiKeyService.createClientOrOperatorKey(new ApiKeyService.CreateApiKeyCommand(
                "client-a", Set.of(TaskFlowRole.ROLE_CLIENT), null, "tenant-a"));
        operatorTenantA = apiKeyService.createClientOrOperatorKey(new ApiKeyService.CreateApiKeyCommand(
                "operator-a", Set.of(TaskFlowRole.ROLE_OPERATOR), null, "tenant-a"));
        adminTenantB = apiKeyService.provisionAdminKey("admin-b", "tenant-b", null);
        clientTenantB = apiKeyService.createClientOrOperatorKey(new ApiKeyService.CreateApiKeyCommand(
                "client-b", Set.of(TaskFlowRole.ROLE_CLIENT), null, "tenant-b"));
        clearInvocations(cryptoService);
    }

    @Test
    @DisplayName("Missing, Bearer, malformed, unknown-prefix, wrong-secret, revoked, and expired credentials all return generic 401")
    void invalidCredentialsAllReturnGeneric401() throws Exception {
        String payload = """
                {
                  "taskType": "AUTH_CHECK",
                  "payload": {"ok": true}
                }
                """;

        // 1. Missing header
        mockMvc.perform(post("/api/v1/tasks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.title").value("Unauthorized"))
                .andExpect(jsonPath("$.detail").value("Authentication with a valid X-API-Key credential is required."));

        // 2. Bearer token ignored -> 401
        mockMvc.perform(post("/api/v1/tasks")
                        .header("Authorization", "Bearer " + clientTenantA.apiKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        // 3. Malformed X-API-Key
        mockMvc.perform(post("/api/v1/tasks")
                        .header("X-API-Key", "not-a-valid-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        // 4. Unknown prefix invokes dummy verification and returns generic 401
        String unknownPrefixKey = "tf_live_ffffffffffff_" + clientTenantA.apiKey().substring("tf_live_0123456789ab_".length());
        mockMvc.perform(post("/api/v1/tasks")
                        .header("X-API-Key", unknownPrefixKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("Authentication with a valid X-API-Key credential is required."));
        verify(cryptoService, atLeastOnce()).performDummyVerification(anyString());

        // 5. Wrong secret for valid prefix
        String wrongSecretKey = "tf_live_" + clientTenantA.keyPrefix() + "_WrongSecretToken12345678901234567890123456";
        mockMvc.perform(post("/api/v1/tasks")
                        .header("X-API-Key", wrongSecretKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("Authentication with a valid X-API-Key credential is required."));

        // 6. Expired key (DB clock authoritative)
        ApiKeyCryptoService.GeneratedKeyMaterial expiredMat = cryptoService.generateKeyMaterial();
        ApiKey expiredDomainKey = ApiKey.create(
                expiredMat.keyPrefix(),
                expiredMat.salt(),
                expiredMat.secretHash(),
                "expired-client",
                "tenant-a",
                "ROLE_CLIENT",
                Instant.now().minus(5, ChronoUnit.MINUTES)
        );
        apiKeyRepository.persistNew(expiredDomainKey);
        mockMvc.perform(post("/api/v1/tasks")
                        .header("X-API-Key", expiredMat.rawApiKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("Authentication with a valid X-API-Key credential is required."));
    }

    @Test
    @DisplayName("RBAC enforces task submission (CLIENT/ADMIN allowed, OPERATOR denied) and admin endpoints (ADMIN only)")
    void enforcesRoleMatrixAcrossEndpoints() throws Exception {
        String taskBody = """
                {
                  "taskType": "RBAC_TASK",
                  "payload": {"item": 1}
                }
                """;
        String createKeyBody = """
                {
                  "clientName": "unauthorized-attempt",
                  "roles": ["ROLE_CLIENT"]
                }
                """;

        // OPERATOR denied task submission -> 403
        mockMvc.perform(post("/api/v1/tasks")
                        .header("X-API-Key", operatorTenantA.apiKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(taskBody))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.title").value("Forbidden"));

        // CLIENT and OPERATOR denied admin endpoints -> 403
        mockMvc.perform(post("/api/v1/admin/api-keys")
                        .header("X-API-Key", clientTenantA.apiKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createKeyBody))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        mockMvc.perform(post("/api/v1/admin/api-keys")
                        .header("X-API-Key", operatorTenantA.apiKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createKeyBody))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        mockMvc.perform(post("/api/v1/admin/api-keys/" + clientTenantA.keyId() + "/revoke")
                        .header("X-API-Key", clientTenantA.apiKey()))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        // ADMIN allowed task submission -> 202
        mockMvc.perform(post("/api/v1/tasks")
                        .header("X-API-Key", adminTenantA.apiKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(taskBody))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PENDING"));
    }

    @Test
    @DisplayName("Task submission ignores spoofed client headers/fields and binds principal tenantId, clientName, and keyId")
    void ignoresSpoofedTenantAndOwner() throws Exception {
        String spoofedBody = """
                {
                  "taskType": "SPOOF_ATTEMPT",
                  "payload": {"check": "isolation"},
                  "tenantId": "tenant-evil",
                  "createdBy": "fake-admin"
                }
                """;

        MvcResult result = mockMvc.perform(post("/api/v1/tasks")
                        .header("X-API-Key", clientTenantA.apiKey())
                        .header("X-Tenant-Id", "tenant-evil")
                        .header("X-User", "fake-admin")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(spoofedBody))
                .andExpect(status().isAccepted())
                .andReturn();

        UUID taskId = UUID.fromString(jsonMapper.readTree(result.getResponse().getContentAsString()).get("taskId").asString());

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT tenant_id, created_by, created_by_key_id FROM tasks WHERE id = ?",
                taskId
        );
        assertThat(row.get("tenant_id")).isEqualTo("tenant-a");
        assertThat(row.get("created_by")).isEqualTo("client-a");
        assertThat(row.get("created_by_key_id")).isEqualTo(clientTenantA.keyId());
    }

    @Test
    @DisplayName("Admin creates key in own tenant, rejects ROLE_ADMIN creation, and newly issued key authenticates immediately")
    void adminKeyCreationLifecycleAndEscalationRejection() throws Exception {
        // Attempt ROLE_ADMIN via API -> 400
        mockMvc.perform(post("/api/v1/admin/api-keys")
                        .header("X-API-Key", adminTenantA.apiKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "clientName": "escalated-admin",
                                  "roles": ["ROLE_ADMIN"]
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        // Valid ROLE_CLIENT key issuance (ignoring spoofed tenantId in body)
        MvcResult createResult = mockMvc.perform(post("/api/v1/admin/api-keys")
                        .header("X-API-Key", adminTenantA.apiKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "clientName": "issued-svc",
                                  "roles": ["ROLE_CLIENT"],
                                  "tenantId": "tenant-b"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.tenantId").value("tenant-a"))
                .andExpect(jsonPath("$.clientName").value("issued-svc"))
                .andExpect(jsonPath("$.apiKey").isString())
                .andReturn();

        JsonNode createdJson = jsonMapper.readTree(createResult.getResponse().getContentAsString());
        UUID issuedKeyId = UUID.fromString(createdJson.get("keyId").asString());
        String issuedPlaintextKey = createdJson.get("apiKey").asString();

        // Plaintext secret is never stored in DB
        Map<String, Object> dbRow = jdbcTemplate.queryForMap(
                "SELECT key_prefix, salt, secret_hash, tenant_id, is_active FROM api_keys WHERE id = ?",
                issuedKeyId
        );
        assertThat(dbRow.get("tenant_id")).isEqualTo("tenant-a");
        assertThat(dbRow.get("is_active")).isEqualTo(true);
        assertThat((String) dbRow.get("secret_hash")).isNotEqualTo(issuedPlaintextKey);

        // Issued key immediately authenticates task submission
        mockMvc.perform(post("/api/v1/tasks")
                        .header("X-API-Key", issuedPlaintextKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "taskType": "ISSUED_KEY_TASK",
                                  "payload": {"step": 1}
                                }
                                """))
                .andExpect(status().isAccepted());
    }

    @Test
    @DisplayName("Revocation disables key immediately, prevents self-revocation (409), and hides cross-tenant keys (404)")
    void revocationSelfProtectionAndCrossTenantIsolation() throws Exception {
        // Self-revocation blocked with 409
        mockMvc.perform(post("/api/v1/admin/api-keys/" + adminTenantA.keyId() + "/revoke")
                        .header("X-API-Key", adminTenantA.apiKey()))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        Boolean adminStillActive = jdbcTemplate.queryForObject(
                "SELECT is_active FROM api_keys WHERE id = ?", Boolean.class, adminTenantA.keyId());
        assertThat(adminStillActive).isTrue();

        // Cross-tenant revocation returns 404 and leaves target key active
        mockMvc.perform(post("/api/v1/admin/api-keys/" + clientTenantB.keyId() + "/revoke")
                        .header("X-API-Key", adminTenantA.apiKey()))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        Boolean tenantBStillActive = jdbcTemplate.queryForObject(
                "SELECT is_active FROM api_keys WHERE id = ?", Boolean.class, clientTenantB.keyId());
        assertThat(tenantBStillActive).isTrue();

        // Nonexistent UUID returns 404 identically
        mockMvc.perform(post("/api/v1/admin/api-keys/" + UUID.randomUUID() + "/revoke")
                        .header("X-API-Key", adminTenantA.apiKey()))
                .andExpect(status().isNotFound());

        // Same-tenant revocation succeeds with 204 and immediately blocks revoked key with 401
        mockMvc.perform(post("/api/v1/admin/api-keys/" + clientTenantA.keyId() + "/revoke")
                        .header("X-API-Key", adminTenantA.apiKey()))
                .andExpect(status().isNoContent());

        Boolean tenantAActiveAfter = jdbcTemplate.queryForObject(
                "SELECT is_active FROM api_keys WHERE id = ?", Boolean.class, clientTenantA.keyId());
        assertThat(tenantAActiveAfter).isFalse();

        mockMvc.perform(post("/api/v1/tasks")
                        .header("X-API-Key", clientTenantA.apiKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "taskType": "AFTER_REVOKE",
                                  "payload": {"test": true}
                                }
                                """))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        // Admin in tenant B still operates independently
        mockMvc.perform(post("/api/v1/admin/api-keys/" + clientTenantB.keyId() + "/revoke")
                        .header("X-API-Key", adminTenantB.apiKey()))
                .andExpect(status().isNoContent());
    }

    @Test
    @DisplayName("Client name validation enforces 64-character limit at key creation (400) and preserves exact attribution without truncation")
    void clientNameAttributionEnforces64CharsAndPreservesExactAttribution() throws Exception {
        String name65 = "c".repeat(65);
        String name64 = "k".repeat(64);

        // 1. Client name exceeding 64 characters is rejected at API-key creation time with 400 Problem Details
        mockMvc.perform(post("/api/v1/admin/api-keys")
                        .header("X-API-Key", adminTenantA.apiKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(String.format("""
                                {
                                  "clientName": "%s",
                                  "roles": ["ROLE_CLIENT"]
                                }
                                """, name65)))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title").value("Validation Failed"))
                .andExpect(jsonPath("$.errors[*].field", org.hamcrest.Matchers.hasItem("clientName")));

        // 2. Exact 64-character client name is accepted and persisted without modification
        MvcResult createResult = mockMvc.perform(post("/api/v1/admin/api-keys")
                        .header("X-API-Key", adminTenantA.apiKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(String.format("""
                                {
                                  "clientName": "%s",
                                  "roles": ["ROLE_CLIENT"]
                                }
                                """, name64)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.clientName").value(name64))
                .andReturn();

        JsonNode createdJson = jsonMapper.readTree(createResult.getResponse().getContentAsString());
        UUID issuedKeyId = UUID.fromString(createdJson.get("keyId").asString());
        String issuedPlaintextKey = createdJson.get("apiKey").asString();

        String persistedClientName = jdbcTemplate.queryForObject(
                "SELECT client_name FROM api_keys WHERE id = ?", String.class, issuedKeyId);
        assertThat(persistedClientName).isEqualTo(name64);
        assertThat(persistedClientName).hasSize(64);

        // 3. Submitting a task with this key preserves exact attribution in tasks.created_by without silent truncation
        MvcResult taskResult = mockMvc.perform(post("/api/v1/tasks")
                        .header("X-API-Key", issuedPlaintextKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "taskType": "EXACT_ATTRIBUTION_CHECK",
                                  "payload": {"audit": "exact"}
                                }
                                """))
                .andExpect(status().isAccepted())
                .andReturn();

        UUID taskId = UUID.fromString(jsonMapper.readTree(taskResult.getResponse().getContentAsString()).get("taskId").asString());
        Map<String, Object> taskRow = jdbcTemplate.queryForMap(
                "SELECT created_by, tenant_id, created_by_key_id FROM tasks WHERE id = ?", taskId);

        assertThat(taskRow.get("created_by")).isEqualTo(name64);
        assertThat(((String) taskRow.get("created_by"))).hasSize(64);
        assertThat(taskRow.get("tenant_id")).isEqualTo("tenant-a");
        assertThat(taskRow.get("created_by_key_id")).isEqualTo(issuedKeyId);
    }
}

