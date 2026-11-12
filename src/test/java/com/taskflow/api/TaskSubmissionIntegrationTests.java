package com.taskflow.api;

import com.taskflow.application.ApiKeyService;
import com.taskflow.domain.model.Task;
import com.taskflow.domain.model.TaskFlowRole;
import com.taskflow.domain.model.TaskPriority;
import com.taskflow.domain.model.TaskStatus;
import com.taskflow.domain.port.TaskRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
@DisplayName("POST /api/v1/tasks End-to-End PostgreSQL Testcontainers Integration Tests")
class TaskSubmissionIntegrationTests {

    @Container
    static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("taskflow_int_test")
            .withUsername("taskflow_test_user")
            .withPassword("taskflow_test_pw");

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
    private TaskRepository taskRepository;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private ApiKeyService apiKeyService;

    private MockMvc mockMvc;
    private ApiKeyService.CreatedApiKeyResult clientKey;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(springSecurity())
                .build();
        jdbcTemplate.execute("DELETE FROM tasks");
        jdbcTemplate.execute("DELETE FROM api_keys");
        clientKey = apiKeyService.createClientOrOperatorKey(new ApiKeyService.CreateApiKeyCommand(
                "integration-client",
                Set.of(TaskFlowRole.ROLE_CLIENT),
                null,
                "tenant-int"
        ));
    }

    @Test
    @DisplayName("Valid POST /api/v1/tasks persists task in PostgreSQL 16 with authoritative DB timestamps")
    void validSubmissionPersistsToPostgresWithAuthoritativeClock() throws Exception {
        String requestJson = """
                {
                  "taskType": "INVOICE_PDF_RENDER",
                  "priority": "HIGH",
                  "payload": {
                    "invoiceId": "INV-2026-0099",
                    "lineItems": 3
                  },
                  "timeoutSeconds": 180,
                  "maxRetries": 4
                }
                """;

        MvcResult result = mockMvc.perform(post("/api/v1/tasks")
                        .header("X-API-Key", clientKey.apiKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestJson))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.taskId").isNotEmpty())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.taskType").value("INVOICE_PDF_RENDER"))
                .andExpect(jsonPath("$.priority").value("HIGH"))
                .andExpect(jsonPath("$.scheduledAt").isNotEmpty())
                .andExpect(jsonPath("$.createdAt").isNotEmpty())
                .andReturn();

        JsonNode body = jsonMapper.readTree(result.getResponse().getContentAsString());
        UUID taskId = UUID.fromString(body.get("taskId").asString());
        assertThat(result.getResponse().getHeader("Location")).isEqualTo("/api/v1/tasks/" + taskId);

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT id, task_type, status, priority, priority_rank, payload::text AS payload_text, "
                        + "scheduled_at, timeout_seconds, retry_count, max_retries, next_attempt_number, "
                        + "fencing_token, created_by, tenant_id, created_by_key_id, version, created_at, updated_at "
                        + "FROM tasks WHERE id = ?",
                taskId
        );

        assertThat(row.get("task_type")).isEqualTo("INVOICE_PDF_RENDER");
        assertThat(row.get("status")).isEqualTo("PENDING");
        assertThat(row.get("priority")).isEqualTo("HIGH");
        assertThat(((Number) row.get("priority_rank")).shortValue()).isEqualTo((short) 3);
        assertThat(((Number) row.get("timeout_seconds")).intValue()).isEqualTo(180);
        assertThat(((Number) row.get("retry_count")).intValue()).isEqualTo(0);
        assertThat(((Number) row.get("max_retries")).intValue()).isEqualTo(4);
        assertThat(((Number) row.get("next_attempt_number")).intValue()).isEqualTo(1);
        assertThat(((Number) row.get("fencing_token")).longValue()).isEqualTo(0L);
        assertThat(row.get("created_by")).isEqualTo("integration-client");
        assertThat(row.get("tenant_id")).isEqualTo("tenant-int");
        assertThat(row.get("created_by_key_id")).isEqualTo(clientKey.keyId());
        assertThat(((Number) row.get("version")).longValue()).isEqualTo(0L);

        JsonNode persistedPayload = jsonMapper.readTree((String) row.get("payload_text"));
        assertThat(persistedPayload.get("invoiceId").asString()).isEqualTo("INV-2026-0099");
        assertThat(persistedPayload.get("lineItems").asInt()).isEqualTo(3);

        // Verify PostgreSQL db_clock.now_ts assigned identical authoritative scheduled_at and created_at
        Instant dbScheduledAt = ((Timestamp) row.get("scheduled_at")).toInstant();
        Instant dbCreatedAt = ((Timestamp) row.get("created_at")).toInstant();
        Instant dbUpdatedAt = ((Timestamp) row.get("updated_at")).toInstant();

        assertThat(dbScheduledAt).isEqualTo(dbCreatedAt);
        assertThat(dbUpdatedAt).isEqualTo(dbCreatedAt);
        assertThat(Instant.parse(body.get("scheduledAt").asString())).isEqualTo(dbScheduledAt);
        assertThat(Instant.parse(body.get("createdAt").asString())).isEqualTo(dbCreatedAt);
    }

    @Test
    @DisplayName("Omitted optional fields persist with NORMAL priority, default timeout 300, maxRetries 3, and DB clock")
    void omittedOptionalFieldsPersistApprovedDefaults() throws Exception {
        String requestJson = """
                {
                  "taskType": "HEARTBEAT_PING",
                  "payload": {}
                }
                """;

        MvcResult result = mockMvc.perform(post("/api/v1/tasks")
                        .header("X-API-Key", clientKey.apiKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestJson))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.priority").value("NORMAL"))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn();

        JsonNode body = jsonMapper.readTree(result.getResponse().getContentAsString());
        UUID taskId = UUID.fromString(body.get("taskId").asString());

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT priority, priority_rank, timeout_seconds, max_retries, status, payload::text AS payload_text "
                        + "FROM tasks WHERE id = ?",
                taskId
        );

        assertThat(row.get("priority")).isEqualTo("NORMAL");
        assertThat(((Number) row.get("priority_rank")).shortValue()).isEqualTo((short) 2);
        assertThat(((Number) row.get("timeout_seconds")).intValue()).isEqualTo(300);
        assertThat(((Number) row.get("max_retries")).intValue()).isEqualTo(3);
        assertThat(row.get("status")).isEqualTo("PENDING");
        assertThat(jsonMapper.readTree((String) row.get("payload_text")).isEmpty()).isTrue();
    }

    @Test
    @DisplayName("Future scheduled task persists with PENDING status and normalized UTC scheduled_at")
    void futureScheduledTaskPersistsAsPending() throws Exception {
        String requestJson = """
                {
                  "taskType": "DELAYED_DIGEST",
                  "priority": "LOW",
                  "scheduledAt": "2032-08-15T14:30:00+05:30",
                  "payload": {"digest": "weekly"}
                }
                """;

        MvcResult result = mockMvc.perform(post("/api/v1/tasks")
                        .header("X-API-Key", clientKey.apiKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestJson))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.priority").value("LOW"))
                .andExpect(jsonPath("$.scheduledAt").value("2032-08-15T09:00:00Z"))
                .andReturn();

        JsonNode body = jsonMapper.readTree(result.getResponse().getContentAsString());
        UUID taskId = UUID.fromString(body.get("taskId").asString());

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT status, priority, priority_rank, scheduled_at, created_at FROM tasks WHERE id = ?",
                taskId
        );

        Instant dbScheduledAt = ((Timestamp) row.get("scheduled_at")).toInstant();
        Instant dbCreatedAt = ((Timestamp) row.get("created_at")).toInstant();

        assertThat(row.get("status")).isEqualTo("PENDING");
        assertThat(row.get("priority")).isEqualTo("LOW");
        assertThat(((Number) row.get("priority_rank")).shortValue()).isEqualTo((short) 1);
        assertThat(dbScheduledAt).isEqualTo(Instant.parse("2032-08-15T09:00:00Z"));
        assertThat(dbCreatedAt).isBefore(dbScheduledAt);
    }

    @Test
    @DisplayName("Invalid requests are rejected by full Spring MVC stack with RFC 7807 ProblemDetail and zero DB writes")
    void invalidRequestsProduceProblemDetailAndDoNotPersist() throws Exception {
        mockMvc.perform(post("/api/v1/tasks")
                        .header("X-API-Key", clientKey.apiKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "taskType": "",
                                  "priority": "INVALID",
                                  "payload": ["not", "an", "object"],
                                  "timeoutSeconds": 0,
                                  "maxRetries": -2
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title").value("Validation Failed"))
                .andExpect(jsonPath("$.errors[*].field", hasItem("taskType")))
                .andExpect(jsonPath("$.errors[*].field", hasItem("priority")))
                .andExpect(jsonPath("$.errors[*].field", hasItem("payload")))
                .andExpect(jsonPath("$.errors[*].field", hasItem("timeoutSeconds")))
                .andExpect(jsonPath("$.errors[*].field", hasItem("maxRetries")));

        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM tasks", Integer.class);
        assertThat(count).isZero();
    }

    @Test
    @DisplayName("Database constraint/persistence errors abort cleanly without leaving duplicate or partial state")
    void duplicatePersistenceFailureThrowsAndPreservesOriginalRow() {
        Task first = Task.create(
                "IDEMPOTENCY_CHECK",
                TaskPriority.NORMAL,
                "{\"step\":1}",
                null,
                300,
                3,
                "SYSTEM"
        );
        Task persisted = taskRepository.persistNew(first, true);
        assertThat(persisted.getStatus()).isEqualTo(TaskStatus.PENDING);

        // Attempting to persist a task with colliding primary key triggers real PostgreSQL constraint failure
        assertThatThrownBy(() -> taskRepository.persistNew(first, true))
                .isInstanceOf(DataIntegrityViolationException.class);

        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM tasks WHERE id = ?", Integer.class, first.getId());
        assertThat(count).isEqualTo(1);
    }

    @Test
    @DisplayName("Transaction boundary rolls back PostgreSQL insert cleanly when failure occurs mid-transaction")
    void transactionRollbackLeavesNoPersistedTask() {
        Task candidate = Task.create(
                "ROLLBACK_CHECK",
                TaskPriority.HIGH,
                "{\"rollback\":true}",
                null,
                300,
                3,
                "SYSTEM"
        );

        assertThatThrownBy(() -> transactionTemplate.executeWithoutResult(status -> {
            taskRepository.persistNew(candidate, true);
            throw new IllegalStateException("Simulated post-insert failure");
        })).isInstanceOf(IllegalStateException.class);

        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM tasks WHERE id = ?", Integer.class, candidate.getId());
        assertThat(count).isZero();
    }
}
