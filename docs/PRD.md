# TaskFlow: Product Requirements Document (PRD)

**Document Version:** 1.4.5  
**Status:** Architecture Revision 1.4.5 — Final Cancellation and Documentation Consistency Audit  
**Author:** Principal Backend Engineer & Distributed Systems Architect  
**Project:** TaskFlow - Distributed Task Processing and Automation Platform  

---

## 1. Executive Summary & Problem Statement

Modern enterprise applications frequently need to execute computationally intensive, high-latency, or asynchronous workloads—such as batch data transformations, PDF/report generation, external API synchronizations, AI inference pipelines, and automated database backups. Executing these workloads within the context of synchronous HTTP request-response threads causes:
1. **Thread Starvation:** Web servers exhaust their I/O thread pools under moderate load.
2. **Cascading Timeouts:** Upstream clients encounter gateway timeouts (HTTP 504).
3. **Data Loss:** When an application instance crashes or restarts mid-execution, unpersisted or in-memory jobs are lost without trace.
4. **Lack of Observability:** No audit trail of task attempts, failure causes, execution duration, or intermediate artifacts.

**TaskFlow** is an enterprise-grade, production-oriented Distributed Task Processing and Automation Platform. It provides a fault-tolerant backend that accepts asynchronous tasks via secure REST APIs, persists them durably in PostgreSQL 16, schedules execution with priority and delayed triggers, distributes work across autonomous worker instances using multi-lane row-level locking (`SKIP LOCKED`) coupled with cryptographic fencing tokens and leases, manages intelligent retries with exponential backoff and full jitter, recovers abandoned/crashed tasks via an extended Zombie Reaper, and offloads generated binary artifacts to AWS S3 (or S3-compatible object stores).

---

## 2. Platform Delivery Semantics & Execution Model

A core principle of distributed systems engineering is precision regarding execution guarantees. TaskFlow adheres to rigorous delivery semantics:

### 2.1 Three-Phase Task Lifecycle Distinction
TaskFlow explicitly separates:
1. **Durable Task Submission (Delivery):** A task is received, validated, and durably written to PostgreSQL within a single atomic ACID transaction along with its idempotency reservation before HTTP 202 Accepted is returned. Once acknowledged, the task record is guaranteed never to be lost under standard database persistence and durability assumptions.
2. **Execution Attempts:** A worker node claims a lease on a task and invokes the registered `TaskHandler`. Each execution attempt is tracked as an individual record in `task_executions`.
3. **Successful Completion:** The `TaskHandler` finishes all business logic, streams any artifacts to S3, and commits the state transition to `COMPLETED` along with output metadata in an atomic transaction verifying valid lease ownership.

```mermaid
graph LR
    Sub[1. Durable Submission<br/>Atomic Idempotency + Task Insert] -->|Multi-Lane Claim Lease + Fencing Token| Att[2. Execution Attempt<br/>Worker Invokes Handler]
    Att -->|Success + Lease Valid| Comp[3. Successful Completion<br/>State Committed as COMPLETED]
    Att -->|Crash / Lease Timeout| Reclaim[Reclaimed by Zombie Reaper<br/>New Attempt Spawned]
    Reclaim --> Att
```

### 2.2 At-Least-Once Execution Attempts Under Operational Assumptions
TaskFlow does not assert unconditional eventual execution or guaranteed completion. Eventual execution attempts apply strictly to accepted, valid, non-cancelled tasks that remain eligible for execution (`status IN ('PENDING', 'RETRY_WAIT')`, `scheduled_at <= CLOCK_TIMESTAMP()`). Eventual execution is never promised for cancelled tasks (`CANCEL_REQUESTED`, `CANCELLED`), nor does TaskFlow claim exactly-once behavior.

Eventual execution attempts require the following five mandatory operational liveness assumptions:
1. **Active Worker Polling:** At least one healthy worker node maintains an active, unblocked polling thread progressing through priority polling cycles.
2. **Available Execution Capacity:** At least one worker node maintains unallocated execution capacity (concurrency semaphore permits $\ge 1$).
3. **PostgreSQL Availability, Connectivity & Durability Configuration:** The authoritative PostgreSQL primary database instance is reachable, accepting client connections, processing read/write transactions, and operating with a crash-safe durability configuration (`fsync = on`, `synchronous_commit = on`, and durable flushing to persistent non-volatile storage prior to transaction commit acknowledgement).
4. **Eventual Release of Conflicting Locks:** Candidate task rows are not held permanently under uncommitted row locks, transactional lock leaks, or stalled concurrent transactions.
5. **Bounded Duration of Transient Network Partitions & Outages:** Transient network partitions, database failovers, or node connectivity outages are temporary and bounded in duration, eventually recovering.

### 2.3 The Possibility of Duplicate Execution
**TaskFlow does NOT promise exactly-once execution.** In any distributed system where worker nodes can crash or experience network partitions independently of the central database:
- If a worker claims a task, performs an external non-transactional side effect (e.g., calling an external payment gateway or remote API), and then crashes or experiences a Stop-The-World (STW) JVM pause exceeding its lease timeout:
- The database lease will expire, and the **Zombie Reaper** will fence the old worker and re-queue the task for another worker.
- The new worker will execute the task again.
- **Therefore, duplicate execution attempts can occur under network partitions and host crashes.**

### 2.4 Idempotent Handler Requirement
Because duplicate execution attempts are an unavoidable reality of distributed systems:
- **All task handlers MUST be idempotent.**
- Handlers MUST use the platform-provided `taskId` or execution context as an idempotency key when invoking downstream external services.
- Database mutations executed within custom task handlers should utilize deterministic upserts (`INSERT ... ON CONFLICT DO UPDATE`) or state-verification checks.

### 2.5 Bounded Retries & Permanent Failure
- Retries are strictly bounded by `maxRetries` (default: 3, configurable per task).
- Once execution attempts reach `maxRetries + 1`, the task is permanently halted and transitioned to `DEAD_LETTER`.
- Non-retryable exceptions (e.g. malformed inputs, business rule violations) transition immediately to `DEAD_LETTER` without wasting retries.

### 2.6 Cancellation Semantics & Side-Effects Disclaimer
- A client may request cancellation at any time.
- If a task is in `PENDING` or `RETRY_WAIT`, it transitions immediately to `CANCELLED`.
- If a task is `RUNNING`, it transitions to `CANCEL_REQUESTED`. Cross-process cancellation notification is emitted via PostgreSQL `NOTIFY task_cancellation` (best-effort push signaling backed by periodic database heartbeat polling as a recovery mechanism under healthy operational conditions). The executing worker receives thread interruption.
- **Critical Disclaimer:** A cancellation request does **NOT** roll back external side effects that were already executed by the handler prior to cancellation. TaskFlow records what executed and marks the attempt as `CANCELLED`.

---

## 3. User Personas & Target Use Cases

| Persona | Role | Primary Objective | Key Interactions |
| :--- | :--- | :--- | :--- |
| **API Client System** | Upstream microservice or web frontend | Submit tasks asynchronously and poll or receive webhooks upon completion. | REST API (`POST /api/v1/tasks`, `GET /api/v1/tasks/{id}`), Idempotency headers. |
| **Platform Operator / SRE** | DevOps engineer or Site Reliability Engineer | Monitor system throughput, worker health, failure rates, queue backlog, and DLQ status. | Actuator metrics, Prometheus/Grafana, Health checks, Dead-Letter replay APIs. |
| **Task Handler Developer** | Backend engineer extending TaskFlow | Implement business logic for specific task types (e.g., `REPORT_GENERATION`, `DATA_INGESTION`). | Implementing the `TaskHandler` Java interface, registering domain handlers. |
| **Security Administrator** | Compliance & SecOps Officer | Ensure authentication, API key rotation, RBAC enforcement, and audit trail integrity. | API key provisioning, role assignment, audit log inspection. |

---

## 4. Functional Requirements (FR)

### FR-1: Task Ingestion & API Submission
- The platform MUST expose a REST endpoint `POST /api/v1/tasks` accepting JSON payloads containing:
  - `taskType` (String, required, matching a registered task handler).
  - `priority` (Enum: `LOW`, `NORMAL`, `HIGH`, `CRITICAL`; default `NORMAL`, mapped internally to numeric `priority_rank`: `LOW`=1, `NORMAL`=2, `HIGH`=3, `CRITICAL`=4 via strict database CHECK constraints).
  - `payload` (JSON object, task-specific input parameters, max 1MB).
  - `scheduledAt` (ISO-8601 timestamp, optional; defaults to immediate execution `CLOCK_TIMESTAMP()`).
  - `timeoutSeconds` (Integer, optional; task execution timeout limit, default 300).
  - `maxRetries` (Integer, optional; overrides default task-type retry ceiling, default 3).
- The platform MUST persist the task in `PENDING` state with `next_attempt_number = 1` and return HTTP 202 Accepted with a structured response containing the generated `taskId` (UUID) and current status.

### FR-2: Task Metadata & Payload Validation
- The platform MUST validate all incoming requests using Jakarta Bean Validation.
- For known task types, the platform MUST support JSON schema validation on the `payload` JSONB attribute before persisting the task. Invalid payloads MUST be rejected with HTTP 400 Bad Request with field-level error details.

### FR-3: Idempotent Submission with Atomic Reservation
- The platform MUST support the standard `Idempotency-Key` HTTP header.
- Idempotency records MUST be isolated by composite scope: `(scope, key)`, where `scope` represents the authenticated client/tenant ID.
- Idempotency reservation, task creation, and idempotency completion MUST occur within a **single atomic database transaction**.
- If a client resubmits a request with the same `Idempotency-Key` and matching payload SHA-256 hash within the deduplication window (default: 24 hours):
  - The system MUST NOT create a duplicate task.
  - The system MUST return the previously generated task details with an HTTP header `Idempotent-Replay: true`.
- If an idempotency key is reused with a *different* payload hash, the system MUST reject the request with HTTP 409 Conflict.

### FR-4: Task Lifecycle State Machine
- The platform MUST enforce a strict 7-state Finite State Machine on `tasks`:
  - `PENDING`: Task is registered and awaiting execution. Eligibility is evaluated by `scheduled_at <= CLOCK_TIMESTAMP()`.
  - `RUNNING`: Task is claimed by an active worker under an active lease and fencing token.
  - `RETRY_WAIT`: Task encountered a retryable failure; waiting for backoff delay before returning to claimable eligibility.
  - `COMPLETED`: Task successfully executed; output metadata and artifacts recorded.
  - `DEAD_LETTER`: Max retries exceeded or fatal non-retryable error occurred. Quarantined for manual triage.
  - `CANCEL_REQUESTED`: Task cancellation was requested while execution is in-flight.
  - `CANCELLED`: Execution was cleanly cancelled or aborted prior to completion.
- Note: `FAILED` is strictly an execution-level status in `task_executions`. Invalid state transitions MUST be rejected with `TaskStateTransitionException`.

### FR-5: Atomic Batch Claiming with Unique Execution Identity & Monotonic Attempts
- Workers MUST poll tasks using PostgreSQL row-level pessimistic locking (`SELECT ... FOR UPDATE SKIP LOCKED`).
- Polling across priority queues MUST adhere to a 10-cycle Weighted Round-Robin (WRR) schedule (50% High/Critical: cycles 1, 3, 5, 7, 9; 30% Normal: cycles 2, 6, 8; 20% Low: cycles 4, 10).
- When a scheduled lane is empty, workers MUST execute a complete work-conserving fallback within the same polling cycle:
  - High scheduled: fallback to Normal, then Low.
  - Normal scheduled: fallback to High, then Low.
  - Low scheduled: fallback to High, then Normal.
  The worker stops as soon as a lane yields claimed tasks, or halts/sleeps if all three lanes are empty.
- Queue ordering within each priority lane MUST be strictly deterministic using submission time: `ORDER BY scheduled_at ASC, id ASC` (or `ORDER BY priority_rank DESC, scheduled_at ASC, id ASC` for High Lane).
- Batch claiming MUST generate unique execution UUIDs (`gen_random_uuid()`), assign monotonic attempt numbers from `next_attempt_number`, and increment fencing tokens per row in a single atomic transaction. Application service layer MUST verify dual-table affected row counts before commit.

### FR-6: Worker Leases, Fencing Tokens & Stale-Worker Fencing
- When a worker claims a task, it MUST atomically obtain:
  - `execution_id` (new UUID for this specific execution attempt).
  - `lease_owner` (worker identifier string).
  - `lease_expires_at` (`CLOCK_TIMESTAMP() + INTERVAL '30 SECONDS'`).
  - `fencing_token` (monotonically incremented integer `fencing_token + 1`).
- While executing, the worker MUST renew its lease periodically (every 10s) updating `heartbeat_at` and extending `lease_expires_at`, provided `lease_expires_at >= CLOCK_TIMESTAMP()`.
- When completing or failing a task, the worker MUST execute a fenced database update verifying that `current_execution_id`, `fencing_token`, `lease_owner`, and `lease_expires_at >= CLOCK_TIMESTAMP()` match its assigned lease. If the lease expired, the update MUST affect 0 rows, and the stale worker MUST discard its result.

### FR-7: Zombie Task Reaper & Autonomous Recovery
- A background **Zombie Reaper** MUST periodically inspect tasks where `status IN ('RUNNING', 'CANCEL_REQUESTED')` and `lease_expires_at < CLOCK_TIMESTAMP()`.
- The reaper MUST fence the expired execution, mark `task_executions.status = 'ABANDONED'`, increment `retry_count`, and either:
  - Transition `RUNNING` tasks to `RETRY_WAIT` with exponential backoff if `retry_count < max_retries`.
  - Transition `RUNNING` tasks to `DEAD_LETTER` if retries are exhausted.
  - Transition `CANCEL_REQUESTED` tasks to `CANCELLED`.

### FR-8: Intelligent Retry & Exponential Backoff with Full Jitter
- When a task execution fails with a retryable exception:
  - The system MUST calculate backoff with full jitter:
    $$T_{\text{sleep}} = \text{UniformRandom}(0, \min(T_{\text{max}}, T_{\text{base}} \times 2^{\text{retry\_count}}))$$
  - The task MUST transition to `RETRY_WAIT` with `scheduled_at = CLOCK_TIMESTAMP() + T_{\text{sleep}}`.
- Non-retryable exceptions MUST transition immediately to `DEAD_LETTER`.

### FR-9: Dead-Letter Handling & Quarantine (DLQ)
- Tasks in `DEAD_LETTER` are excluded from normal worker polling.
- The platform MUST provide operator REST APIs to inspect quarantined tasks, inspect failure stack traces, and trigger replay (`POST /api/v1/dlq/{id}/replay`).
- DLQ replay resets `retry_count = 0` and `status = 'PENDING'`, while strictly preserving `next_attempt_number` and all historical rows in `task_executions`.

### FR-10: Delayed & Scheduled Execution
- Tasks submitted with a future `scheduledAt` reside in `PENDING` state with `scheduled_at > CLOCK_TIMESTAMP()`.
- They automatically become claimable when the database clock satisfies `scheduled_at <= CLOCK_TIMESTAMP()`.

### FR-11: Artifact Storage Integration (AWS S3 / MinIO)
- Binary output files generated during execution MUST be streamed directly to AWS S3 (or MinIO in dev/test).
- Artifact metadata MUST be stored in `task_artifacts` with a composite foreign key referencing `task_executions(id, task_id)`.
- Client downloads MUST be facilitated via time-limited S3 Pre-Signed URLs (`GET /api/v1/tasks/{id}/artifacts/{artifactId}/download`).

### FR-12: Cross-Process Cooperative Task Cancellation
- Clients can request cancellation via `POST /api/v1/tasks/{id}/cancel`.
- If the task is `RUNNING`, it transitions to `CANCEL_REQUESTED`, and cross-process notification is emitted via PostgreSQL `NOTIFY task_cancellation`.
- The worker receives the notification via `LISTEN task_cancellation` and interrupts the executing thread.
- As a recovery mechanism, the worker's periodic heartbeat checks `status == 'CANCEL_REQUESTED'` directly from the database (10-second target interval under healthy operational conditions) and interrupts the executing thread when PostgreSQL is reachable and the heartbeat mechanism is operational.

### FR-13: Execution History & Audit Trail Lifecycle
- Every attempt creates an execution row in `task_executions` capturing `execution_id`, `fencing_token`, `attempt_number`, `worker_id`, `started_at`, `heartbeat_at`, `completed_at`, `status`, `error_message`, and `error_stack_trace`.
- Execution records are **mutable while `status = 'RUNNING'`** for heartbeat timestamps and lease renewal, but become **permanently immutable once a terminal status (`COMPLETED`, `FAILED`, `ABANDONED`, `CANCELLED`) is committed**.

### FR-14: Security, Authentication & Role-Based Authorization
- Machine-to-machine authentication via `X-API-Key` header with format `tf_live_<keyPrefix>_<secret>`.
- Secret verification uses random salts and SHA-256 hashes (`secret_hash`) compared using constant-time string matching.
- Interactive endpoints support RBAC (`ROLE_CLIENT`, `ROLE_OPERATOR`, `ROLE_ADMIN`).
- Zero hardcoded production secrets.

### FR-15: Observability & Health Indicators
- Spring Boot Actuator endpoints: `/actuator/health`, `/actuator/metrics`, `/actuator/prometheus`.

### FR-16: Structured Logging & MDC Tracing
- Structured JSON logging via Logback with MDC populated with `taskId`, `executionId`, `workerId`, `fencingToken`, and `correlationId`.

### FR-17: OpenAPI / Swagger Documentation
- Interactive Swagger UI (`/swagger-ui.html`) and OpenAPI v3 JSON spec (`/v3/api-docs`) via Springdoc OpenAPI 3.1.0.

### FR-18: Worker Cluster Registration
- Worker instances register in `worker_nodes` table upon startup and emit node heartbeats every 30 seconds.

---

## 5. Non-Functional Requirements (NFR)

### NFR-1: Throughput & Latency (Target Benchmark Workload)
- Ingestion Latency: Target p99 $< 50\text{ ms}$ for `POST /api/v1/tasks` at 1,000 req/sec under documented benchmark hardware.
- Polling Latency: Worker poll queries target p95 $< 10\text{ ms}$, p99 $< 25\text{ ms}$ with eligible partial indexes `idx_tasks_claimable_high`, `_normal`, and `_low` (verified empirically via `EXPLAIN (ANALYZE, BUFFERS)` under representative benchmark conditions).

### NFR-2: Fault Tolerance & Crash Recovery
- Sudden worker termination (`SIGKILL` or host power off) MUST NOT corrupt queue state or cause permanent task loss.
- The Zombie Reaper MUST detect and recover un-heartbeated tasks within $2 \times \text{lease\_duration}$ (default: $< 60\text{ seconds}$).

### NFR-3: Concurrency Safety & Stale Worker Fencing
- Under 50 concurrent worker threads competing across multiple nodes, **zero tasks may be claimed simultaneously**.
- A worker whose lease has expired MUST be cryptographically fenced by the database; any delayed completion attempt by the stale worker MUST be rejected with zero rows updated.

### NFR-4: Bounded Execution & Resource Governance
- Virtual thread execution MUST be explicitly bounded by `Semaphore` permits acquired **before** polling tasks.
- Dedicated resource limits MUST separate CPU-bound handlers (bounded by platform core count) from I/O-bound handlers (virtual threads).

### NFR-5: Connection Pool Stability
- Single, optimally tuned HikariCP pool per JVM process. API and Worker deployments run in separate containers, providing natural process-level connection pool isolation.

### NFR-6: Technology Baseline
- **Runtime:** Java 21 LTS (Eclipse Temurin).
- **Framework:** Spring Boot 4.1.2.
- **Database:** PostgreSQL 16+.
- **Storage:** AWS SDK for Java v2 (2.29.x) / MinIO RELEASE.2024+.
- **Migrations:** Flyway 11.x.
- **Testing:** JUnit 5, AssertJ, Mockito, Testcontainers 1.20+.
