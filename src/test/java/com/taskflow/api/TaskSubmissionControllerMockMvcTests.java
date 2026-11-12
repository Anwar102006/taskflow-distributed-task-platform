package com.taskflow.api;

import com.taskflow.api.mapper.TaskSubmissionMapper;
import com.taskflow.application.TaskFlowPrincipal;
import com.taskflow.application.TaskSubmissionCommand;
import com.taskflow.application.TaskSubmissionResult;
import com.taskflow.application.TaskSubmissionService;
import com.taskflow.domain.model.TaskFlowRole;
import com.taskflow.domain.model.TaskPriority;
import com.taskflow.domain.model.TaskStatus;
import com.taskflow.infrastructure.security.ApiKeyAuthenticationToken;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.http.converter.json.ProblemDetailJacksonMixin;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.validation.beanvalidation.LocalValidatorFactoryBean;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
@DisplayName("POST /api/v1/tasks MockMvc HTTP Contract & RFC 7807 Tests")
class TaskSubmissionControllerMockMvcTests {

    private MockMvc mockMvc;

    @Mock
    private TaskSubmissionService taskSubmissionService;

    private JsonMapper jsonMapper;

    @BeforeEach
    void setUp() {
        jsonMapper = JsonMapper.builder()
                .addMixIn(ProblemDetail.class, ProblemDetailJacksonMixin.class)
                .build();

        LocalValidatorFactoryBean validator = new LocalValidatorFactoryBean();
        validator.afterPropertiesSet();

        TaskSubmissionMapper mapper = new TaskSubmissionMapper(jsonMapper);
        TaskController controller = new TaskController(taskSubmissionService, mapper);
        GlobalExceptionHandler exceptionHandler = new GlobalExceptionHandler();

        TaskFlowPrincipal testPrincipal = new TaskFlowPrincipal(
                UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"),
                "0123456789ab",
                "test-client",
                "default",
                Set.of(TaskFlowRole.ROLE_CLIENT)
        );
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new ApiKeyAuthenticationToken(testPrincipal));
        SecurityContextHolder.setContext(context);

        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(exceptionHandler)
                .setValidator(validator)
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setMessageConverters(new JacksonJsonHttpMessageConverter(jsonMapper))
                .build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("Successful task submission returns HTTP 202 Accepted, Location header, and structured body")
    void submitValidTaskReturns202Accepted() throws Exception {
        UUID generatedId = UUID.fromString("11111111-2222-3333-4444-555555555555");
        Instant dbScheduled = Instant.parse("2026-11-11T16:00:00Z");
        Instant dbCreated = Instant.parse("2026-11-11T16:00:00Z");

        when(taskSubmissionService.submitTask(any(TaskSubmissionCommand.class)))
                .thenReturn(new TaskSubmissionResult(
                        generatedId,
                        TaskStatus.PENDING,
                        "EMAIL_NOTIFICATION",
                        TaskPriority.HIGH,
                        dbScheduled,
                        dbCreated
                ));

        String requestBody = """
                {
                  "taskType": "EMAIL_NOTIFICATION",
                  "priority": "HIGH",
                  "payload": {
                    "recipient": "user@example.com",
                    "templateId": 42
                  },
                  "timeoutSeconds": 120,
                  "maxRetries": 5
                }
                """;

        mockMvc.perform(post("/api/v1/tasks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody))
                .andExpect(status().isAccepted())
                .andExpect(header().string("Location", "/api/v1/tasks/" + generatedId))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.taskId").value(generatedId.toString()))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.taskType").value("EMAIL_NOTIFICATION"))
                .andExpect(jsonPath("$.priority").value("HIGH"))
                .andExpect(jsonPath("$.scheduledAt").value("2026-11-11T16:00:00Z"))
                .andExpect(jsonPath("$.createdAt").value("2026-11-11T16:00:00Z"));

        ArgumentCaptor<TaskSubmissionCommand> commandCaptor = ArgumentCaptor.forClass(TaskSubmissionCommand.class);
        verify(taskSubmissionService).submitTask(commandCaptor.capture());
        TaskSubmissionCommand captured = commandCaptor.getValue();
        assertThat(captured.taskType()).isEqualTo("EMAIL_NOTIFICATION");
        assertThat(captured.priority()).isEqualTo(TaskPriority.HIGH);
        assertThat(captured.scheduledAt()).isNull();
        assertThat(captured.timeoutSeconds()).isEqualTo(120);
        assertThat(captured.maxRetries()).isEqualTo(5);
    }

    @Test
    @DisplayName("Omitted optional fields default priority=NORMAL, scheduledAt=null, timeoutSeconds=300, maxRetries=3")
    void optionalFieldsApplyApprovedDefaults() throws Exception {
        UUID generatedId = UUID.randomUUID();
        Instant now = Instant.parse("2026-11-11T16:05:00Z");

        when(taskSubmissionService.submitTask(any(TaskSubmissionCommand.class)))
                .thenAnswer(invocation -> {
                    TaskSubmissionCommand cmd = invocation.getArgument(0);
                    return new TaskSubmissionResult(
                            generatedId,
                            TaskStatus.PENDING,
                            cmd.taskType(),
                            cmd.priority(),
                            now,
                            now
                    );
                });

        String requestBody = """
                {
                  "taskType": "DATA_SYNC",
                  "payload": {}
                }
                """;

        mockMvc.perform(post("/api/v1/tasks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.priority").value("NORMAL"))
                .andExpect(jsonPath("$.status").value("PENDING"));

        ArgumentCaptor<TaskSubmissionCommand> captor = ArgumentCaptor.forClass(TaskSubmissionCommand.class);
        verify(taskSubmissionService).submitTask(captor.capture());
        assertThat(captor.getValue().priority()).isEqualTo(TaskPriority.NORMAL);
        assertThat(captor.getValue().scheduledAt()).isNull();
        assertThat(captor.getValue().timeoutSeconds()).isEqualTo(300);
        assertThat(captor.getValue().maxRetries()).isEqualTo(3);
    }

    @Test
    @DisplayName("Future scheduledAt with timezone offset is normalized to UTC Instant and uses PENDING status")
    void futureScheduledTaskUsesPendingStatus() throws Exception {
        UUID generatedId = UUID.randomUUID();
        Instant expectedUtc = Instant.parse("2030-05-01T10:00:00Z");

        when(taskSubmissionService.submitTask(any(TaskSubmissionCommand.class)))
                .thenAnswer(invocation -> {
                    TaskSubmissionCommand cmd = invocation.getArgument(0);
                    return new TaskSubmissionResult(
                            generatedId,
                            TaskStatus.PENDING,
                            cmd.taskType(),
                            cmd.priority(),
                            cmd.scheduledAt(),
                            Instant.parse("2026-11-11T16:00:00Z")
                    );
                });

        String requestBody = """
                {
                  "taskType": "BILLING_CLOSEOUT",
                  "scheduledAt": "2030-05-01T12:00:00+02:00",
                  "payload": {"month": "2030-05"},
                  "maxRetries": 0
                }
                """;

        mockMvc.perform(post("/api/v1/tasks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.scheduledAt").value("2030-05-01T10:00:00Z"));

        ArgumentCaptor<TaskSubmissionCommand> captor = ArgumentCaptor.forClass(TaskSubmissionCommand.class);
        verify(taskSubmissionService).submitTask(captor.capture());
        assertThat(captor.getValue().scheduledAt()).isEqualTo(expectedUtc);
        assertThat(captor.getValue().maxRetries()).isEqualTo(0);
    }

    @Test
    @DisplayName("Missing, blank, oversized, or non-string taskType is rejected with RFC 7807 validation details")
    void invalidTaskTypeRejected() throws Exception {
        // Missing taskType
        mockMvc.perform(post("/api/v1/tasks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "payload": {"k": "v"} }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.title").value("Validation Failed"))
                .andExpect(jsonPath("$.errors[*].field", hasItem("taskType")));

        // Blank taskType
        mockMvc.perform(post("/api/v1/tasks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "taskType": "   ", "payload": {"k": "v"} }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[*].field", hasItem("taskType")));

        // Over 64 characters
        String tooLong = "A".repeat(65);
        mockMvc.perform(post("/api/v1/tasks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "taskType": "%s", "payload": {} }
                                """.formatted(tooLong)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[*].field", hasItem("taskType")));

        // Non-string JSON number
        mockMvc.perform(post("/api/v1/tasks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "taskType": 123, "payload": {} }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errors[*].field", hasItem("taskType")));

        verifyNoInteractions(taskSubmissionService);
    }

    @Test
    @DisplayName("Invalid priority values (unknown string, blank, lowercase, or number) are rejected")
    void invalidPriorityRejected() throws Exception {
        for (String badPriorityJson : new String[]{
                "\"URGENT\"", "\"\"", "\"high\"", "0", "true"
        }) {
            mockMvc.perform(post("/api/v1/tasks")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    { "taskType": "JOB", "priority": %s, "payload": {} }
                                    """.formatted(badPriorityJson)))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status").value(400))
                    .andExpect(jsonPath("$.errors[*].field", hasItem("priority")));
        }

        verifyNoInteractions(taskSubmissionService);
    }

    @Test
    @DisplayName("Invalid payload root types (missing, null, array, string, number, boolean) are rejected")
    void invalidPayloadRootTypeRejected() throws Exception {
        // Missing payload field
        mockMvc.perform(post("/api/v1/tasks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "taskType": "JOB" }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.errors[*].field", hasItem("payload")));

        // Non-object root values
        for (String invalidPayload : new String[]{
                "null", "[1, 2, 3]", "\"plain string\"", "42", "true"
        }) {
            mockMvc.perform(post("/api/v1/tasks")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    { "taskType": "JOB", "payload": %s }
                                    """.formatted(invalidPayload)))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.errors[*].field", hasItem("payload")));
        }

        verifyNoInteractions(taskSubmissionService);
    }

    @Test
    @DisplayName("Invalid scheduledAt timestamps (missing offset, empty, malformed, epoch number) are rejected")
    void invalidScheduledAtRejected() throws Exception {
        for (String invalidTimestamp : new String[]{
                "\"2027-01-15T10:15:30\"",
                "\"not-a-timestamp\"",
                "\"\"",
                "1700000000"
        }) {
            mockMvc.perform(post("/api/v1/tasks")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    { "taskType": "JOB", "scheduledAt": %s, "payload": {} }
                                    """.formatted(invalidTimestamp)))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status").value(400))
                    .andExpect(jsonPath("$.errors[*].field", hasItem("scheduledAt")));
        }

        verifyNoInteractions(taskSubmissionService);
    }

    @Test
    @DisplayName("Invalid timeoutSeconds and maxRetries (zero, negative, float, string) are rejected")
    void invalidTimeoutAndMaxRetriesRejected() throws Exception {
        // timeoutSeconds <= 0
        for (String badTimeout : new String[]{"0", "-10", "10.5", "\"abc\""}) {
            mockMvc.perform(post("/api/v1/tasks")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    { "taskType": "JOB", "timeoutSeconds": %s, "payload": {} }
                                    """.formatted(badTimeout)))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.errors[*].field", hasItem("timeoutSeconds")));
        }

        // maxRetries < 0 or non-integer
        for (String badRetries : new String[]{"-1", "-99", "1.5", "\"three\""}) {
            mockMvc.perform(post("/api/v1/tasks")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    { "taskType": "JOB", "maxRetries": %s, "payload": {} }
                                    """.formatted(badRetries)))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.errors[*].field", hasItem("maxRetries")));
        }

        verifyNoInteractions(taskSubmissionService);
    }

    @Test
    @DisplayName("Malformed JSON or non-object request body returns structured RFC 7807 error without leaks")
    void malformedJsonReturnsStructuredProblemDetail() throws Exception {
        for (String brokenBody : new String[]{
                "{ \"taskType\": \"JOB\", ",
                "",
                "[1, 2, 3]",
                "\"just a string\""
        }) {
            mockMvc.perform(post("/api/v1/tasks")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(brokenBody))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status").value(400))
                    .andExpect(jsonPath("$.title").value("Malformed Request Body"))
                    .andExpect(jsonPath("$.type").value("urn:taskflow:problem:malformed-request"))
                    .andExpect(jsonPath("$.instance").value("/api/v1/tasks"))
                    .andExpect(content().string(not(containsString("tools.jackson"))))
                    .andExpect(content().string(not(containsString("com.taskflow"))));
        }

        verifyNoInteractions(taskSubmissionService);
    }

    @Test
    @DisplayName("Persistence failures return sanitized 5xx ProblemDetail without SQL, URL, or credential leaks")
    void persistenceFailuresReturnSanitizedProblemDetail() throws Exception {
        String validRequest = """
                {
                  "taskType": "EMAIL_NOTIFICATION",
                  "payload": {"to": "user@example.com"}
                }
                """;

        // 1. Non-transient persistence exception with sensitive SQL details
        when(taskSubmissionService.submitTask(any(TaskSubmissionCommand.class)))
                .thenThrow(new DataIntegrityViolationException(
                        "ERROR: duplicate key violates constraint chk_tasks_status on INSERT INTO tasks password=secret"));

        mockMvc.perform(post("/api/v1/tasks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validRequest))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.title").value("Persistence Failure"))
                .andExpect(content().string(not(containsString("INSERT INTO"))))
                .andExpect(content().string(not(containsString("chk_tasks_status"))))
                .andExpect(content().string(not(containsString("secret"))));

        // 2. Transient DB connectivity failure with sensitive JDBC string
        when(taskSubmissionService.submitTask(any(TaskSubmissionCommand.class)))
                .thenThrow(new DataAccessResourceFailureException(
                        "Connection refused: jdbc:postgresql://localhost:5432/taskflow?password=super_secret_pw"));

        mockMvc.perform(post("/api/v1/tasks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(validRequest))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.title").value("Database Unavailable"))
                .andExpect(content().string(not(containsString("jdbc:postgresql"))))
                .andExpect(content().string(not(containsString("super_secret_pw"))));
    }

    @Test
    @DisplayName("Unexpected server error returns sanitized HTTP 500 ProblemDetail")
    void unexpectedServerErrorReturnsSanitizedProblemDetail() throws Exception {
        when(taskSubmissionService.submitTask(any(TaskSubmissionCommand.class)))
                .thenThrow(new IllegalStateException("Internal secret pointer at com.taskflow.SecretImpl:42"));

        mockMvc.perform(post("/api/v1/tasks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "taskType": "JOB", "payload": {} }
                                """))
                .andExpect(status().isInternalServerError())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(500))
                .andExpect(jsonPath("$.title").value("Internal Server Error"))
                .andExpect(jsonPath("$.detail").value("An unexpected internal error occurred."))
                .andExpect(content().string(not(containsString("SecretImpl"))))
                .andExpect(content().string(not(containsString("IllegalStateException"))));
    }
}

