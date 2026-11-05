package com.taskflow.domain.model;

import com.taskflow.domain.exception.DomainValidationException;

import java.io.Serializable;
import java.util.UUID;

/**
 * Strongly-typed TaskExecution Identifier value object.
 */
public record ExecutionId(UUID value) implements Serializable {

    public ExecutionId {
        if (value == null) {
            throw new DomainValidationException("ExecutionId value cannot be null");
        }
    }

    public static ExecutionId generate() {
        return new ExecutionId(UUID.randomUUID());
    }

    public static ExecutionId of(UUID uuid) {
        return new ExecutionId(uuid);
    }

    public static ExecutionId of(String uuidString) {
        if (uuidString == null || uuidString.isBlank()) {
            throw new DomainValidationException("ExecutionId string cannot be null or blank");
        }
        try {
            return new ExecutionId(UUID.fromString(uuidString.trim()));
        } catch (IllegalArgumentException e) {
            throw new DomainValidationException("Invalid UUID format for ExecutionId: " + uuidString);
        }
    }

    @Override
    public String toString() {
        return value.toString();
    }
}

