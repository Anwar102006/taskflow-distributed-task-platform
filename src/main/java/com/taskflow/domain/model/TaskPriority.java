package com.taskflow.domain.model;

import com.taskflow.domain.exception.DomainValidationException;

/**
 * Task Priority Enum with strict numeric ranking.
 * Bound to the PostgreSQL database CHECK constraint:
 * chk_tasks_priority_mapping:
 * (priority = 'CRITICAL' AND priority_rank = 4) OR
 * (priority = 'HIGH'     AND priority_rank = 3) OR
 * (priority = 'NORMAL'   AND priority_rank = 2) OR
 * (priority = 'LOW'      AND priority_rank = 1)
 */
public enum TaskPriority {

    LOW((short) 1),
    NORMAL((short) 2),
    HIGH((short) 3),
    CRITICAL((short) 4);

    private final short rank;

    TaskPriority(short rank) {
        this.rank = rank;
    }

    public short getRank() {
        return rank;
    }

    /**
     * Resolves Priority from numeric rank.
     *
     * @param rank the numeric priority rank (1..4)
     * @return the matching TaskPriority
     * @throws DomainValidationException if rank is unknown
     */
    public static TaskPriority fromRank(int rank) {
        return switch (rank) {
            case 1 -> LOW;
            case 2 -> NORMAL;
            case 3 -> HIGH;
            case 4 -> CRITICAL;
            default -> throw new DomainValidationException("Invalid priority rank: " + rank + ". Must be between 1 and 4.");
        };
    }

    /**
     * Resolves Priority safely from name with fallback.
     */
    public static TaskPriority parse(String name) {
        if (name == null || name.isBlank()) {
            return NORMAL;
        }
        try {
            return TaskPriority.valueOf(name.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new DomainValidationException("Unknown task priority: '" + name + "'. Permitted values: LOW, NORMAL, HIGH, CRITICAL");
        }
    }
}

