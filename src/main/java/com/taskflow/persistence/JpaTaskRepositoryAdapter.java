package com.taskflow.persistence;

import com.taskflow.domain.model.Task;
import com.taskflow.domain.port.TaskRepository;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistence adapter bridging the {@link TaskRepository} domain port to PostgreSQL via Spring Data JPA.
 */
@Repository
public class JpaTaskRepositoryAdapter implements TaskRepository {

    private final SpringDataTaskJpaRepository jpaRepository;

    public JpaTaskRepositoryAdapter(SpringDataTaskJpaRepository jpaRepository) {
        this.jpaRepository = Objects.requireNonNull(jpaRepository, "jpaRepository cannot be null");
    }

    @Override
    @Transactional(rollbackFor = Throwable.class)
    public Task persistNew(Task task, boolean useDatabaseClockForSchedule) {
        Objects.requireNonNull(task, "task cannot be null");

        int rowsAffected;
        if (useDatabaseClockForSchedule) {
            rowsAffected = jpaRepository.insertWithDatabaseSchedule(
                    task.getId(),
                    task.getTaskType(),
                    task.getStatus().name(),
                    task.getPriorityRank(),
                    task.getPriority().name(),
                    task.getPayload(),
                    task.getTimeoutSeconds(),
                    task.getRetryCount(),
                    task.getMaxRetries(),
                    task.getNextAttemptNumber(),
                    task.getFencingToken(),
                    task.getCreatedBy(),
                    task.getTenantId(),
                    task.getCreatedByKeyId(),
                    task.getVersion()
            );
        } else {
            rowsAffected = jpaRepository.insertWithExplicitSchedule(
                    task.getId(),
                    task.getTaskType(),
                    task.getStatus().name(),
                    task.getPriorityRank(),
                    task.getPriority().name(),
                    task.getPayload(),
                    task.getScheduledAt(),
                    task.getTimeoutSeconds(),
                    task.getRetryCount(),
                    task.getMaxRetries(),
                    task.getNextAttemptNumber(),
                    task.getFencingToken(),
                    task.getCreatedBy(),
                    task.getTenantId(),
                    task.getCreatedByKeyId(),
                    task.getVersion()
            );
        }

        if (rowsAffected != 1) {
            throw new DataRetrievalFailureException(
                    String.format("Expected 1 task row to be inserted for task %s, but affected %d rows",
                            task.getId(), rowsAffected));
        }

        return jpaRepository.findById(task.getId())
                .orElseThrow(() -> new DataRetrievalFailureException(
                        "Inserted task could not be reloaded from persistence store: " + task.getId()));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Task> findById(UUID taskId) {
        Objects.requireNonNull(taskId, "taskId cannot be null");
        return jpaRepository.findById(taskId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Task> findByIdAndTenantId(UUID taskId, String tenantId) {
        Objects.requireNonNull(taskId, "taskId cannot be null");
        Objects.requireNonNull(tenantId, "tenantId cannot be null");
        return jpaRepository.findByIdAndTenantId(taskId, tenantId);
    }
}
