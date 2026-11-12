package com.taskflow.domain.model;

import com.taskflow.domain.exception.DomainValidationException;

import java.util.Locale;

/**
 * Approved RBAC roles for TaskFlow principals.
 */
public enum TaskFlowRole {
    ROLE_CLIENT(true),
    ROLE_OPERATOR(true),
    ROLE_ADMIN(false);

    private final boolean assignableViaAdminApi;

    TaskFlowRole(boolean assignableViaAdminApi) {
        this.assignableViaAdminApi = assignableViaAdminApi;
    }

    public boolean isAssignableViaAdminApi() {
        return assignableViaAdminApi;
    }

    public static TaskFlowRole fromString(String rawRole) {
        if (rawRole == null || rawRole.isBlank()) {
            throw new DomainValidationException("Role cannot be null or blank");
        }
        try {
            return TaskFlowRole.valueOf(rawRole.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new DomainValidationException("Unsupported role: " + rawRole);
        }
    }
}

