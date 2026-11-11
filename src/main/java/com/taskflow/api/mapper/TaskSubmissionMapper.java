package com.taskflow.api.mapper;

import com.taskflow.api.dto.TaskSubmissionRequest;
import com.taskflow.api.dto.TaskSubmissionResponse;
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

    private final JsonMapper jsonMapper;

    public TaskSubmissionMapper(JsonMapper jsonMapper) {
        this.jsonMapper = Objects.requireNonNull(jsonMapper, "jsonMapper cannot be null");
    }

    public TaskSubmissionCommand toCommand(TaskSubmissionRequest request) {
        Objects.requireNonNull(request, "request cannot be null");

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
                TaskSubmissionCommand.DEFAULT_CREATED_BY
        );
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

