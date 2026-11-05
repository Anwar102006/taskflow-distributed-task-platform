package com.taskflow.domain.model;

import com.taskflow.domain.exception.DomainValidationException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/**
 * TaskArtifact Entity.
 * Metadata for binary artifacts produced during a task execution and stored in S3/MinIO.
 */
@Entity
@Table(name = "task_artifacts")
public class TaskArtifact {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "task_id", nullable = false, updatable = false)
    private UUID taskId;

    @Column(name = "execution_id", nullable = false, updatable = false)
    private UUID executionId;

    @Column(name = "file_name", nullable = false, length = 255)
    private String fileName;

    @Column(name = "file_size_bytes", nullable = false)
    private long fileSizeBytes;

    @Column(name = "content_type", nullable = false, length = 128)
    private String contentType;

    @Column(name = "s3_bucket", nullable = false, length = 128)
    private String s3Bucket;

    @Column(name = "s3_key", nullable = false, unique = true, length = 512)
    private String s3Key;

    @Column(name = "checksum_sha256", nullable = false, length = 64)
    private String checksumSha256;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected TaskArtifact() {
    }

    public static TaskArtifact create(
            UUID taskId,
            UUID executionId,
            String fileName,
            long fileSizeBytes,
            String contentType,
            String s3Bucket,
            String s3Key,
            String checksumSha256
    ) {
        if (taskId == null) {
            throw new DomainValidationException("taskId cannot be null");
        }
        if (executionId == null) {
            throw new DomainValidationException("executionId cannot be null");
        }
        if (fileName == null || fileName.isBlank()) {
            throw new DomainValidationException("fileName cannot be null or blank");
        }
        if (fileSizeBytes < 0) {
            throw new DomainValidationException("fileSizeBytes cannot be negative");
        }
        if (s3Bucket == null || s3Bucket.isBlank()) {
            throw new DomainValidationException("s3Bucket cannot be null or blank");
        }
        if (s3Key == null || s3Key.isBlank()) {
            throw new DomainValidationException("s3Key cannot be null or blank");
        }
        if (checksumSha256 == null || checksumSha256.isBlank()) {
            throw new DomainValidationException("checksumSha256 cannot be null or blank");
        }

        TaskArtifact artifact = new TaskArtifact();
        artifact.id = UUID.randomUUID();
        artifact.taskId = taskId;
        artifact.executionId = executionId;
        artifact.fileName = fileName;
        artifact.fileSizeBytes = fileSizeBytes;
        artifact.contentType = contentType != null ? contentType : "application/octet-stream";
        artifact.s3Bucket = s3Bucket;
        artifact.s3Key = s3Key;
        artifact.checksumSha256 = checksumSha256;
        artifact.createdAt = Instant.now();
        return artifact;
    }

    public UUID getId() {
        return id;
    }

    public UUID getTaskId() {
        return taskId;
    }

    public UUID getExecutionId() {
        return executionId;
    }

    public String getFileName() {
        return fileName;
    }

    public long getFileSizeBytes() {
        return fileSizeBytes;
    }

    public String getContentType() {
        return contentType;
    }

    public String getS3Bucket() {
        return s3Bucket;
    }

    public String getS3Key() {
        return s3Key;
    }

    public String getChecksumSha256() {
        return checksumSha256;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}

