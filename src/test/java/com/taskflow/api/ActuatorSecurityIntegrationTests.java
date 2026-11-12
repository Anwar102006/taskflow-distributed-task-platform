package com.taskflow.api;

import com.taskflow.application.ApiKeyService;
import com.taskflow.domain.model.TaskFlowRole;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.Set;

import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "management.server.port=")
@ActiveProfiles("test")
@Testcontainers
@DisplayName("Actuator Health Security & Minimal Exposure Verification")
class ActuatorSecurityIntegrationTests {

    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("taskflow_actuator_test")
            .withUsername("taskflow_act_user")
            .withPassword("taskflow_act_pw");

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
    private ApiKeyService apiKeyService;

    private MockMvc mockMvc;
    private ApiKeyService.CreatedApiKeyResult adminKey;
    private ApiKeyService.CreatedApiKeyResult clientKey;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(springSecurity())
                .build();
        jdbcTemplate.execute("DELETE FROM tasks");
        jdbcTemplate.execute("DELETE FROM api_keys");

        adminKey = apiKeyService.provisionAdminKey("act-admin", "default", null);
        clientKey = apiKeyService.createClientOrOperatorKey(new ApiKeyService.CreateApiKeyCommand(
                "act-client", Set.of(TaskFlowRole.ROLE_CLIENT), null, "default"));
    }

    @Test
    @DisplayName("/actuator/health exposes only minimal status unauthenticated and details to authorized ROLE_ADMIN callers")
    void healthEndpointExposureAndDetailsRestriction() throws Exception {
        // Unauthenticated: 200 UP with NO details/components
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components").doesNotExist());

        // Non-admin (ROLE_CLIENT): 200 UP without admin-restricted components
        mockMvc.perform(get("/actuator/health")
                        .header("X-API-Key", clientKey.apiKey()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components").doesNotExist());

        // Admin caller: 200 UP WITH health component details
        mockMvc.perform(get("/actuator/health")
                        .header("X-API-Key", adminKey.apiKey()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components").exists());
    }

    @Test
    @DisplayName("Sensitive actuator endpoints (/info, /metrics, /prometheus) are not exposed")
    void otherActuatorEndpointsNotExposed() throws Exception {
        mockMvc.perform(get("/actuator/info"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/actuator/metrics"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/actuator/info").header("X-API-Key", adminKey.apiKey()))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/actuator/metrics").header("X-API-Key", adminKey.apiKey()))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/actuator/prometheus").header("X-API-Key", adminKey.apiKey()))
                .andExpect(status().isNotFound());
    }
}

