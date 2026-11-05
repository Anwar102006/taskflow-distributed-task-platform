package com.taskflow.domain.model;

import com.taskflow.domain.exception.DomainValidationException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * WorkerNode Entity.
 * Tracks cluster membership, capacity, and heartbeat pulses for a worker instance.
 */
@Entity
@Table(name = "worker_nodes")
public class WorkerNode {

    @Id
    @Column(name = "id", nullable = false, length = 64)
    private String id;

    @Column(name = "hostname", nullable = false, length = 128)
    private String hostname;

    @Column(name = "ip_address", nullable = false, length = 45)
    private String ipAddress;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private WorkerNodeStatus status;

    @Column(name = "active_executions_count", nullable = false)
    private int activeExecutionsCount;

    @Column(name = "max_concurrency", nullable = false)
    private int maxConcurrency;

    @Column(name = "started_at", nullable = false, updatable = false)
    private Instant startedAt;

    @Column(name = "last_heartbeat_at", nullable = false)
    private Instant lastHeartbeatAt;

    protected WorkerNode() {
    }

    public static WorkerNode register(String id, String hostname, String ipAddress, int maxConcurrency) {
        if (id == null || id.isBlank()) {
            throw new DomainValidationException("WorkerNode id cannot be null or blank");
        }
        if (hostname == null || hostname.isBlank()) {
            throw new DomainValidationException("hostname cannot be null or blank");
        }
        if (ipAddress == null || ipAddress.isBlank()) {
            throw new DomainValidationException("ipAddress cannot be null or blank");
        }
        if (maxConcurrency <= 0) {
            throw new DomainValidationException("maxConcurrency must be positive");
        }

        WorkerNode node = new WorkerNode();
        node.id = id;
        node.hostname = hostname;
        node.ipAddress = ipAddress;
        node.status = WorkerNodeStatus.ACTIVE;
        node.activeExecutionsCount = 0;
        node.maxConcurrency = maxConcurrency;
        Instant now = Instant.now();
        node.startedAt = now;
        node.lastHeartbeatAt = now;
        return node;
    }

    public void heartbeat(int activeExecutions) {
        this.activeExecutionsCount = Math.max(0, activeExecutions);
        this.lastHeartbeatAt = Instant.now();
    }

    public void setStatus(WorkerNodeStatus status) {
        if (status == null) {
            throw new DomainValidationException("WorkerNodeStatus cannot be null");
        }
        this.status = status;
    }

    public String getId() {
        return id;
    }

    public String getHostname() {
        return hostname;
    }

    public String getIpAddress() {
        return ipAddress;
    }

    public WorkerNodeStatus getStatus() {
        return status;
    }

    public int getActiveExecutionsCount() {
        return activeExecutionsCount;
    }

    public int getMaxConcurrency() {
        return maxConcurrency;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public Instant getLastHeartbeatAt() {
        return lastHeartbeatAt;
    }
}

