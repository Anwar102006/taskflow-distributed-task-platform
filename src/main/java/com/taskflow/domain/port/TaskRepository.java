package com.taskflow.domain.port;

import com.taskflow.domain.model.Task;

import java.util.Optional;
import java.util.UUID;

/**
 * Domain repository port for {@link Task} persistence operations.
 * <p>
 * Implementations reside in the persistence layer and translate domain persistence
 * operations into authoritative PostgreSQL statements.
 */
public interface TaskRepository {

    /**
     * Persists a newly submitted {@link Task} aggregate into the backing store.
     *
     * @param task                        validated domain aggregate in {@code PENDING} state
     * @param useDatabaseClockForSchedule when {@code true}, the database assigns {@code scheduled_at}
     *                                    from its authoritative clock ({@code CLOCK_TIMESTAMP()})
     * @return the persisted {@link Task} state hydrated with authoritative database timestamps
     */
    Task persistNew(Task task, boolean useDatabaseClockForSchedule);

    /**
     * Retrieves a task by its unique identifier.
     *
     * @param taskId unique task UUID
     * @return optional matching task
     */
    Optional<Task> findById(UUID taskId);

    /**
     * Retrieves a task strictly scoped to the specified tenant.
     *
     * @param taskId   unique task UUID
     * @param tenantId owning tenant identifier
     * @return optional matching task within the tenant
     */
    Optional<Task> findByIdAndTenantId(UUID taskId, String tenantId);
}

