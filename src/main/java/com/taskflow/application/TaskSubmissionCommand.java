package com.taskflow.application;

import com.taskflow.domain.exception.DomainValidationException;
import com.taskflow.domain.model.TaskPriority;

import java.time.Instant;
import java.util.UUID;

/**
 * Application command encapsulating normalized parameters for submitting a new task.
 */
public record TaskSubmissionCommand(
        String taskType,
        TaskPriority priority,
        String payloadJson,
        Instant scheduledAt,
        int timeoutSeconds,
        int maxRetries,
        String createdBy,
        String tenantId,
        UUID createdByKeyId
) {

    public static final int DEFAULT_TIMEOUT_SECONDS = 300;
    public static final int DEFAULT_MAX_RETRIES = 3;
    public static final String DEFAULT_CREATED_BY = "SYSTEM";
    public static final String DEFAULT_TENANT_ID = "default";

    public TaskSubmissionCommand(
            String taskType,
            TaskPriority priority,
            String payloadJson,
            Instant scheduledAt,
            int timeoutSeconds,
            int maxRetries,
            String createdBy
    ) {
        this(taskType, priority, payloadJson, scheduledAt, timeoutSeconds, maxRetries, createdBy, DEFAULT_TENANT_ID, null);
    }

    public TaskSubmissionCommand {
        if (taskType == null || taskType.isBlank()) {
            throw new DomainValidationException("taskType cannot be null or blank");
        }
        if (taskType.length() > 64) {
            throw new DomainValidationException("taskType cannot exceed 64 characters");
        }
        if (payloadJson == null || payloadJson.isBlank()) {
            throw new DomainValidationException("payloadJson cannot be null or blank");
        }
        if (timeoutSeconds <= 0) {
            throw new DomainValidationException("timeoutSeconds must be positive");
        }
        if (maxRetries < 0) {
            throw new DomainValidationException("maxRetries cannot be negative");
        }
        priority = priority != null ? priority : TaskPriority.NORMAL;
        createdBy = (createdBy != null && !createdBy.isBlank()) ? createdBy : DEFAULT_CREATED_BY;
        if (createdBy.length() > 64) {
            throw new DomainValidationException("createdBy cannot exceed 64 characters");
        }
        tenantId = (tenantId != null && !tenantId.isBlank()) ? tenantId : DEFAULT_TENANT_ID;
        if (tenantId.length() > 64) {
            throw new DomainValidationException("tenantId cannot exceed 64 characters");
        }
    }
}

