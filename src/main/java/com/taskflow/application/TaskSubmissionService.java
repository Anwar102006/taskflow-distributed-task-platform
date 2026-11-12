package com.taskflow.application;

import com.taskflow.domain.model.Task;
import com.taskflow.domain.port.TaskRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

/**
 * Application service orchestrating validated task creation and durable persistence.
 */
@Service
public class TaskSubmissionService {

    private final TaskRepository taskRepository;

    public TaskSubmissionService(TaskRepository taskRepository) {
        this.taskRepository = Objects.requireNonNull(taskRepository, "taskRepository cannot be null");
    }

    /**
     * Validates domain invariants via {@link Task#create}, persists the task within a single
     * ACID transaction using PostgreSQL as the authoritative clock for default scheduling,
     * and returns the persisted submission summary.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Throwable.class)
    public TaskSubmissionResult submitTask(TaskSubmissionCommand command) {
        Objects.requireNonNull(command, "command cannot be null");

        boolean useDatabaseClockForSchedule = (command.scheduledAt() == null);

        Task domainTask = Task.create(
                command.taskType(),
                command.priority(),
                command.payloadJson(),
                command.scheduledAt(),
                command.timeoutSeconds(),
                command.maxRetries(),
                command.createdBy(),
                command.tenantId(),
                command.createdByKeyId()
        );

        Task persistedTask = taskRepository.persistNew(domainTask, useDatabaseClockForSchedule);
        return TaskSubmissionResult.fromDomain(persistedTask);
    }
}

