package com.taskflow.api.mapper;

import com.taskflow.api.dto.TaskSubmissionRequest;
import com.taskflow.api.dto.TaskSubmissionResponse;
import com.taskflow.application.TaskFlowPrincipal;
import com.taskflow.application.TaskSubmissionCommand;
import com.taskflow.application.TaskSubmissionResult;
import com.taskflow.domain.model.TaskPriority;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.Objects;

/**
 * Translates between HTTP presentation DTOs and application layer commands/results.
 */
@Component
public class TaskSubmissionMapper {

    private static final int TASK_CREATED_BY_MAX_LENGTH = 64;
    private final JsonMapper jsonMapper;

    public TaskSubmissionMapper(JsonMapper jsonMapper) {
        this.jsonMapper = Objects.requireNonNull(jsonMapper, "jsonMapper cannot be null");
    }

    public TaskSubmissionCommand toCommand(TaskSubmissionRequest request, TaskFlowPrincipal principal) {
        Objects.requireNonNull(request, "request cannot be null");
        Objects.requireNonNull(principal, "principal cannot be null");

        TaskPriority priority = TaskPriority.parse(request.priority());
        String payloadJson = jsonMapper.writeValueAsString(request.payload());
        Instant scheduledAt = request.scheduledAt() != null ? request.scheduledAt().toInstant() : null;
        int timeoutSeconds = request.timeoutSeconds() != null
                ? request.timeoutSeconds()
                : TaskSubmissionCommand.DEFAULT_TIMEOUT_SECONDS;
        int maxRetries = request.maxRetries() != null
                ? request.maxRetries()
                : TaskSubmissionCommand.DEFAULT_MAX_RETRIES;

        return new TaskSubmissionCommand(
                request.taskType(),
                priority,
                payloadJson,
                scheduledAt,
                timeoutSeconds,
                maxRetries,
                normalizeCreatedBy(principal.clientName()),
                principal.tenantId(),
                principal.keyId()
        );
    }

    private static String normalizeCreatedBy(String clientName) {
        if (clientName == null || clientName.isBlank()) {
            return TaskSubmissionCommand.DEFAULT_CREATED_BY;
        }
        String trimmed = clientName.trim();
        return trimmed.length() <= TASK_CREATED_BY_MAX_LENGTH
                ? trimmed
                : trimmed.substring(0, TASK_CREATED_BY_MAX_LENGTH);
    }

    public TaskSubmissionResponse toResponse(TaskSubmissionResult result) {
        Objects.requireNonNull(result, "result cannot be null");

        return new TaskSubmissionResponse(
                result.taskId(),
                result.status(),
                result.taskType(),
                result.priority(),
                result.scheduledAt(),
                result.createdAt()
        );
    }
}

