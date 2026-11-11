package com.taskflow.application;

import com.taskflow.domain.model.Task;
import com.taskflow.domain.model.TaskPriority;
import com.taskflow.domain.model.TaskStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * Application output view produced after a task has been durably persisted.
 */
public record TaskSubmissionResult(
        UUID taskId,
        TaskStatus status,
        String taskType,
        TaskPriority priority,
        Instant scheduledAt,
        Instant createdAt
) {

    public static TaskSubmissionResult fromDomain(Task task) {
        return new TaskSubmissionResult(
                task.getId(),
                task.getStatus(),
                task.getTaskType(),
                task.getPriority(),
                task.getScheduledAt(),
                task.getCreatedAt()
        );
    }
}

