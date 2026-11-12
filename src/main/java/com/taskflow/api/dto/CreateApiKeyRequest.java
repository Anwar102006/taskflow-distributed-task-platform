package com.taskflow.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * Request DTO for administrative API-key creation.
 * Tenant ownership is derived strictly from the authenticated administrator principal.
 */
public record CreateApiKeyRequest(
        @NotBlank(message = "clientName is required and must not be blank")
        @Size(max = 128, message = "clientName must not exceed 128 characters")
        String clientName,

        @NotEmpty(message = "At least one role is required")
        List<@NotBlank(message = "Role entries must not be blank") String> roles,

        OffsetDateTime expiresAt
) {
}

