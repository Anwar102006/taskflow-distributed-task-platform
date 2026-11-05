package com.taskflow.domain.model;

import com.taskflow.domain.exception.DomainValidationException;

import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

/**
 * Strongly-typed Task Identifier value object.
 */
public record TaskId(UUID value) implements Serializable {

    public TaskId {
        if (value == null) {
            throw new DomainValidationException("TaskId value cannot be null");
        }
    }

    public static TaskId generate() {
        return new TaskId(UUID.randomUUID());
    }

    public static TaskId of(UUID uuid) {
        return new TaskId(uuid);
    }

    public static TaskId of(String uuidString) {
        if (uuidString == null || uuidString.isBlank()) {
            throw new DomainValidationException("TaskId string cannot be null or blank");
        }
        try {
            return new TaskId(UUID.fromString(uuidString.trim()));
        } catch (IllegalArgumentException e) {
            throw new DomainValidationException("Invalid UUID format for TaskId: " + uuidString);
        }
    }

    @Override
    public String toString() {
        return value.toString();
    }
}

