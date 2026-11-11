package com.taskflow.api.dto;

import com.taskflow.domain.model.TaskPriority;
import com.taskflow.domain.model.TaskStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * REST API response DTO returned with HTTP 202 Accepted upon durable task ingestion.
 */
public record TaskSubmissionResponse(
        UUID taskId,
        TaskStatus status,
        String taskType,
        TaskPriority priority,
        Instant scheduledAt,
        Instant createdAt
) {
}

