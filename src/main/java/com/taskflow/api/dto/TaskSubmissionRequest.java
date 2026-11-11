package com.taskflow.api.dto;

import com.taskflow.api.validation.JsonObject;
import com.taskflow.api.validation.StrictIntegerDeserializer;
import com.taskflow.api.validation.StrictOffsetDateTimeDeserializer;
import com.taskflow.api.validation.StrictStringDeserializer;
import com.taskflow.api.validation.ValidTaskPriority;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.annotation.JsonDeserialize;

import java.time.OffsetDateTime;

/**
 * REST API request DTO for {@code POST /api/v1/tasks}.
 */
public record TaskSubmissionRequest(
        @NotBlank(message = "taskType is required and must not be blank")
        @Size(max = 64, message = "taskType must not exceed 64 characters")
        @JsonDeserialize(using = StrictStringDeserializer.class)
        String taskType,

        @ValidTaskPriority
        @JsonDeserialize(using = StrictStringDeserializer.class)
        String priority,

        @JsonObject
        JsonNode payload,

        @JsonDeserialize(using = StrictOffsetDateTimeDeserializer.class)
        OffsetDateTime scheduledAt,

        @Positive(message = "timeoutSeconds must be a positive integer")
        @JsonDeserialize(using = StrictIntegerDeserializer.class)
        Integer timeoutSeconds,

        @Min(value = 0, message = "maxRetries must be a non-negative integer")
        @JsonDeserialize(using = StrictIntegerDeserializer.class)
        Integer maxRetries
) {
}

