# TaskFlow: Deployment Architecture, Dependency Baseline & Testing Strategy

**Document Version:** 1.4.5  
**Status:** Architecture Revision 1.4.5 — Final Cancellation and Documentation Consistency Audit  
**Author:** Principal Backend Engineer & Distributed Systems Architect  
**Project:** TaskFlow - Distributed Task Processing and Automation Platform  

---

## 1. Technology Baseline & Exact Dependency Management (Spring Boot 4.1.2)

TaskFlow's technology baseline is pinned to **Spring Boot 4.1.2** on **Java 21 LTS**. The primary source of dependency version resolution is the official `spring-boot-dependencies:4.1.2` BOM.

### 1.1 BOM-Managed Dependencies (Inherited Automatically)

| Dependency / Starter | Managed Version | BOM Origin | Compatibility & Rationale |
| :--- | :---: | :--- | :--- |
| **Spring Framework** | **7.0.10** | `spring-boot-dependencies:4.1.2` | Core runtime, JSpecify null-safety, modern HTTP clients. |
| **Spring Security** | **7.0.4** | `spring-boot-dependencies:4.1.2` | Filter chain architecture, method security, constant-time auth. |
| **Spring Data JPA** | **4.1.2** | `spring-boot-dependencies:4.1.2` | Clean repository interfaces, derived queries, and projections. |
| **Hibernate Core** | **7.4.1.Final** | `spring-boot-dependencies:4.1.2` | Native PostgreSQL 16 dialect, data-modifying CTE queries. |
| **Flyway Core & PG** | **11.0.0** | `spring-boot-dependencies:4.1.2` | Native PostgreSQL 16 DDL migration support. |
| **HikariCP** | **6.2.1** | `spring-boot-dependencies:4.1.2` | Connection pooling optimized for Java 21 Virtual Threads. |
| **PostgreSQL Driver** | **42.7.4** | `spring-boot-dependencies:4.1.2` | Modern non-blocking carrier JDBC driver. |
| **Micrometer Actuator** | **1.15.0** | `spring-boot-dependencies:4.1.2` | Prometheus metric telemetry and health indicators. |

### 1.2 Non-BOM & Manually Declared Dependencies

| Library / Component | Declared Version | Coordinates | Compatibility Justification |
| :--- | :---: | :--- | :--- |
| **Springdoc OpenAPI** | **3.1.0** | `org.springdoc:springdoc-openapi-starter-webmvc-ui` | **Mandatory Spring Boot 4 alignment:** `springdoc-openapi` 3.x is specifically designed for Spring Framework 7 / Boot 4.x. (v2.x is strictly incompatible). |
| **AWS SDK for Java v2** | **2.29.1** | `software.amazon.awssdk:bom:2.29.1` | Non-blocking S3 client with thread-safe pre-signed URL generation. Imported via Maven `<dependencyManagement>`. |
| **Testcontainers** | **1.20.2** | `org.testcontainers:testcontainers-bom:1.20.2` | Container orchestration for PostgreSQL 16, MinIO, and Toxiproxy. |

---

## 2. Realistic Performance Benchmark Qualification

To avoid ungrounded absolute assertions, performance targets in TaskFlow are defined as **Measurable Benchmark Targets** evaluated under a documented, representative workload:

### 2.1 Benchmark Environment Specifications
- **Database Engine:** PostgreSQL 16.4 running on dedicated host/container.
- **Hardware Profile:** 8 vCPU (x86_64 or Neoverse N1), 16 GB RAM, NVMe SSD storage ($> 3,000$ IOPS).
- **PostgreSQL Settings:** `shared_buffers = 2GB`, `work_mem = 64MB`, `max_connections = 100`, `synchronous_commit = off` (load test profile only).
- **Client/Worker Cluster:** 5 worker container instances, each configured with 16 execution slots (80 concurrent workers total).
- **Workload Dataset:**
  - Historical Completed Tasks: 1,000,000 rows.
  - Active Pending Backlog: 10,000 rows (distributed: 10% CRITICAL, 30% HIGH, 50% NORMAL, 10% LOW).

### 2.2 Measurable Performance Targets

| Metric | Target (Warm Cache) | Target (Cold Startup) | Measurement Tool & Condition |
| :--- | :---: | :---: | :--- |
| **Claim Latency (p50)** | $< 2\text{ ms}$ | $< 8\text{ ms}$ | Measured via Micrometer `taskflow.claim.duration` timer. |
| **Claim Latency (p95)** | $< 10\text{ ms}$ | $< 35\text{ ms}$ | Under sustained 80-worker contention. |
| **Claim Latency (p99)** | $< 25\text{ ms}$ | $< 75\text{ ms}$ | Includes lock acquisition and CTE execution. |
| **Peak Claim Throughput** | $> 1,500\text{ tasks/sec}$ | $> 500\text{ tasks/sec}$ | Gatling load generation against multi-lane backlog. |
| **Deadlock Occurrences** | **0** | **0** | PostgreSQL server log asserted for zero 40P01 errors. |
| **Contention Retry Rate** | $< 0.1\%$ | $< 0.5\%$ | Transactions retried due to serialization conflicts. |

### 2.3 Representative Benchmark Execution Plan & Planner Verification
Under representative benchmark conditions with active partial indexes:
- The expected execution plan for `idx_tasks_claimable_high`, `_normal`, and `_low` is an **Index Scan** with buffer hits $\ge 99\%$.
- A `Sort` node is not expected because index ordering satisfies `ORDER BY` directly.
- **Mandatory Empirical Verification:** Index selection is not assumed or guaranteed a priori. Literal lane-specific predicates make the corresponding partial indexes eligible for consideration. PostgreSQL's cost-based optimizer determines the actual access path. Index usage must be verified using `EXPLAIN (ANALYZE, BUFFERS)` with representative queue sizes, priority distributions, and the actual prepared/unprepared execution path intended for the application.
- Note: Administrative queries (e.g. daily DLQ reporting or audit aggregation) may perform sequential scans on historical completed rows; this is expected and does not impact worker polling latency.

---

## 3. Concurrency & Chaos Test Matrix

| Test Identifier | Test Scenario | Concurrency Level | Invariants Tested & Expected Outcomes |
| :--- | :--- | :---: | :--- |
| **TEST-CONC-01** | Multi-Worker Race on 500 Queued Tasks | 50 concurrent worker threads | Exactly 500 distinct tasks claimed (`COUNT(DISTINCT task_id) == 500`). Zero duplicate executions. Zero deadlocks. |
| **TEST-CONC-02** | Idempotency Submission Race | 20 threads submitting same key & payload | 1 thread inserts task (202 Accepted); 19 threads block on XID, unblock, and receive 200 OK (Idempotent-Replay: true). Zero duplicate tasks. |
| **TEST-CONC-03** | Completion vs Cancellation Race | Worker completion vs API cancel request | Linearization point: Whichever commits first wins. If cancel commits first, ordinary completion is rejected. If complete commits first, cancel returns 409 Conflict. |
| **TEST-CONC-04** | Stale Worker Fencing | Worker delayed past lease expiration | Expired worker completion matches 0 rows, throws `StaleWorkerLeaseException`, discards output. Newer worker's execution is preserved. |
| **TEST-CONC-05** | DLQ Replay Attempt Monotonicity | Task replayed after 3 failures | Replayed task receives `attempt_number = 4` via `next_attempt_number`. Historical attempts 1-3 preserved. Zero unique constraint violations. |
| **TEST-CONC-06** | Dual-Table Transactional Atomicity & Reaper Ownership | Simulated execution row mismatch during task state transition or reaper run | Mismatched update count (including task_id/fencing_token mismatch on zombie reclaim) triggers `DualTableAtomicityException`/`ReaperAtomicityException` and rollback. Task remains in original state; partial commit is prevented. |
| **TEST-CONC-07** | WRR Schedule Distribution & Complete Fallback | 1,000 tasks across High, Normal, Low queues with varying backlogs | Polling cycle adheres to 50% High (1,3,5,7,9), 30% Normal (2,6,8), 20% Low (4,10). Evaluates complete fallback (H->N->L, N->H->L, L->H->N) without starvation or premature idle sleep. |
| **TEST-CHAOS-01** | Real Worker Container Kill (`docker kill`) | Worker killed mid-execution | Process dies instantly without shutdown hooks. Zombie Reaper recovers tasks within 45s, increments fencing tokens, and re-queues. |
| **TEST-CHAOS-02** | Network Split-Brain via Toxiproxy | 45s latency injected to worker | Worker heartbeat lapses. Lease expires. Reaper reclaims task. Worker wakes up, is fenced out (0 rows updated), and terminates safely. |

---

## 4. Production Multi-Stage Dockerfile & Local Cluster Specification

### 4.1 Multi-Stage Dockerfile (Hardened Alpine JRE, Non-Root)
```dockerfile
# Stage 1: Build Stage
FROM eclipse-temurin:21-jdk-alpine AS builder
WORKDIR /workspace

RUN apk add --no-cache bash

COPY pom.xml .
COPY .mvn .mvn
COPY mvnw .
RUN ./mvnw dependency:go-offline -B

COPY src src
RUN ./mvnw clean package -DskipTests -B
RUN java -Djarmode=layertools -jar target/taskflow-platform-*.jar extract

# Stage 2: Hardened Runtime Image (Non-Root UID 10001)
FROM eclipse-temurin:21-jre-alpine AS runner
WORKDIR /app

RUN addgroup -S -g 10001 taskflow && \
    adduser -S -u 10001 -G taskflow -s /sbin/nologin taskflow

USER 10001:10001

COPY --chown=10001:10001 --from=builder /workspace/dependencies/ ./
COPY --chown=10001:10001 --from=builder /workspace/spring-boot-loader/ ./
COPY --chown=10001:10001 --from=builder /workspace/snapshot-dependencies/ ./
COPY --chown=10001:10001 --from=builder /workspace/application/ ./

EXPOSE 8080 8081

ENTRYPOINT ["java", \
    "-XX:+UseZGC", \
    "-XX:+ZGenerational", \
    "-XX:MaxRAMPercentage=75.0", \
    "-Djava.security.egd=file:/dev/./urandom", \
    "org.springframework.boot.loader.launch.JarLauncher"]
```

### 4.2 Local Cluster Environment (`docker-compose.yml`)
```yaml
version: '3.8'

services:
  postgres:
    image: postgres:16-alpine
    container_name: taskflow-postgres
    environment:
      POSTGRES_DB: ${POSTGRES_DB:-taskflow_db}
      POSTGRES_USER: ${POSTGRES_USER:-taskflow_dev}
      POSTGRES_PASSWORD: ${POSTGRES_PASSWORD:-dev_secret_change_in_prod}
    ports:
      - "5432:5432"
    volumes:
      - pgdata:/var/lib/postgresql/data
    healthcheck:
      test: ["CMD-SHELL", "pg_isready -U ${POSTGRES_USER:-taskflow_dev} -d ${POSTGRES_DB:-taskflow_db}"]
      interval: 5s
      timeout: 5s
      retries: 5

  minio:
    image: minio/minio:RELEASE.2024-01-01T00-00-00Z
    container_name: taskflow-minio
    command: server /data --console-address ":9001"
    environment:
      MINIO_ROOT_USER: ${MINIO_ROOT_USER:-minio_dev_admin}
      MINIO_ROOT_PASSWORD: ${MINIO_ROOT_PASSWORD:-dev_minio_change_in_prod}
    ports:
      - "9000:9000"
      - "9001:9001"
    volumes:
      - miniodata:/data
    healthcheck:
      test: ["CMD", "curl", "-f", "http://localhost:9000/minio/health/live"]
      interval: 5s
      timeout: 5s
      retries: 5

  taskflow-api:
    build: .
    container_name: taskflow-api
    depends_on:
      postgres:
        condition: service_healthy
      minio:
        condition: service_healthy
    environment:
      SPRING_PROFILES_ACTIVE: api,dev
      SPRING_DATASOURCE_URL: jdbc:postgresql://postgres:5432/${POSTGRES_DB:-taskflow_db}
      SPRING_DATASOURCE_USERNAME: ${POSTGRES_USER:-taskflow_dev}
      SPRING_DATASOURCE_PASSWORD: ${POSTGRES_PASSWORD:-dev_secret_change_in_prod}
      TASKFLOW_S3_ENDPOINT: http://minio:9000
      TASKFLOW_S3_ACCESS_KEY: ${MINIO_ROOT_USER:-minio_dev_admin}
      TASKFLOW_S3_SECRET_KEY: ${MINIO_ROOT_PASSWORD:-dev_minio_change_in_prod}
      TASKFLOW_WORKER_ENABLED: "false"
    ports:
      - "8080:8080"
    healthcheck:
      test: ["CMD", "wget", "-qO-", "http://localhost:8080/actuator/health"]
      interval: 10s
      timeout: 3s
      retries: 3

  taskflow-worker-1:
    build: .
    container_name: taskflow-worker-1
    depends_on:
      postgres:
        condition: service_healthy
      minio:
        condition: service_healthy
    environment:
      SPRING_PROFILES_ACTIVE: worker,dev
      SPRING_DATASOURCE_URL: jdbc:postgresql://postgres:5432/${POSTGRES_DB:-taskflow_db}
      SPRING_DATASOURCE_USERNAME: ${POSTGRES_USER:-taskflow_dev}
      SPRING_DATASOURCE_PASSWORD: ${POSTGRES_PASSWORD:-dev_secret_change_in_prod}
      TASKFLOW_S3_ENDPOINT: http://minio:9000
      TASKFLOW_S3_ACCESS_KEY: ${MINIO_ROOT_USER:-minio_dev_admin}
      TASKFLOW_S3_SECRET_KEY: ${MINIO_ROOT_PASSWORD:-dev_minio_change_in_prod}
      TASKFLOW_WORKER_ENABLED: "true"
      TASKFLOW_WORKER_CONCURRENCY: "16"
    ports:
      - "8081:8081"

volumes:
  pgdata:
  miniodata:
```
