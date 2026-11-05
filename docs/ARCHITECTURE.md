# TaskFlow: High-Level Architecture & Component Design

**Document Version:** 1.4.5  
**Status:** Architecture Revision 1.4.5 — Final Cancellation and Documentation Consistency Audit  
**Author:** Principal Backend Engineer & Distributed Systems Architect  
**Project:** TaskFlow - Distributed Task Processing and Automation Platform  

---

## 1. Architectural Philosophy: The Modular Monolith

TaskFlow is designed as a **Modular Monolith** with decoupled execution boundaries. Rather than prematurely introducing distributed microservices—which introduces complex distributed transactions, network serialization tax, and operational friction—TaskFlow encapsulates distinct functional responsibilities within strict, decoupled layers and packages.

### 1.1 Dual-Runtime Topology
A single compiled artifact (`taskflow-platform.jar`) can be deployed in two operational topologies based on Spring active profiles (`SPRING_PROFILES_ACTIVE`):

1. **Unified Monolith (Profile: `all-in-one`):**
   - API controllers, poller schedulers, and background worker threads operate within the same JVM process.
   - Ideal for local development, test environments, and low-to-medium enterprise workloads ($< 2,000$ tasks/sec).
   
2. **Distributed Tier (Profiles: `api` and `worker`):**
   - **API Nodes (`SPRING_PROFILES_ACTIVE=api`):** Polling schedulers and worker threads are disabled (`taskflow.worker.enabled=false`). The JVM dedicates its resources entirely to HTTP connection handling, request validation, authentication, and atomic database writes. Emits `NOTIFY task_cancellation` on user cancel requests.
   - **Worker Nodes (`SPRING_PROFILES_ACTIVE=worker`):** Web server is disabled or restricted (`server.port=-1` or minimal actuator port). The JVM runs only the multi-lane polling engine, thread pools, task execution logic, heartbeat emitter, S3 artifact streaming, and the `PGNotificationListener` thread.
   - Both node types communicate purely through the shared, ACID-compliant PostgreSQL database and S3 storage.

```mermaid
graph TD
    subgraph "External Clients"
        ClientApp["Upstream Clients / Services"]
        AdminUser["SRE / Admin"]
    end

    subgraph "Edge / Ingress"
        LB["Load Balancer (ALB / Nginx)"]
    end

    subgraph "TaskFlow API Cluster (Profile: api)"
        API1["API Node 1<br/>REST / Auth / Validation / NOTIFY"]
        API2["API Node 2<br/>REST / Auth / Validation / NOTIFY"]
    end

    subgraph "TaskFlow Worker Cluster (Profile: worker)"
        W1["Worker Node 1<br/>Multi-Lane Poller / Virtual Threads / LISTEN"]
        W2["Worker Node 2<br/>Multi-Lane Poller / Virtual Threads / LISTEN"]
        W3["Worker Node 3 (Zombie Reaper)<br/>Multi-Lane Poller / Virtual Threads / Reaper"]
    end

    subgraph "Storage & Persistence"
        PG[(PostgreSQL 16 Primary<br/>Multi-Lane SKIP LOCKED / Fencing Tokens / JSONB)]
        S3[(AWS S3 / MinIO<br/>Artifacts & Binary Output)]
    end

    ClientApp -->|HTTP POST/GET| LB
    AdminUser -->|HTTP Admin/Actuator| LB
    LB --> API1
    LB --> API2

    API1 -->|Atomic Ingestion & NOTIFY| PG
    API2 -->|Atomic Ingestion & NOTIFY| PG

    W1 -->|Multi-Lane SKIP LOCKED & LISTEN| PG
    W2 -->|Multi-Lane SKIP LOCKED & LISTEN| PG
    W3 -->|Multi-Lane SKIP LOCKED & Reap| PG

    W1 -->|Upload Artifacts| S3
    W2 -->|Upload Artifacts| S3

    API1 -.->|Generate Pre-signed URL| S3
    API2 -.->|Generate Pre-signed URL| S3
```

---

## 2. Layered Architecture & Dependency Direction

TaskFlow enforces strict separation of concerns adhering to Clean / Hexagonal architecture principles. Dependencies flow inward toward the pure domain layer.

```mermaid
graph BT
    subgraph "Outer Layers (Adapters & Driving/Driven Infrastructure)"
        API["API / Presentation Layer<br/>(REST Controllers, DTOs, Handlers)"]
        WorkerLayer["Background Worker Layer<br/>(Pollers, Dispatchers, NotificationListener, Reapers)"]
        Persistence["Persistence Layer<br/>(Spring Data JPA, Native CTE Queries)"]
        Infra["Infrastructure Layer<br/>(AWS S3 SDK, Security, Clock)"]
    end

    subgraph "Application Layer (Use Cases & Orchestration)"
        AppServices["Application / Service Layer<br/>(TaskSubmissionService, ExecutionService, ArtifactService)"]
    end

    subgraph "Domain Layer (Core Business Rules)"
        Domain["Domain Layer<br/>(Task Aggregate, State Machine, Invariants, Events)"]
    end

    API --> AppServices
    WorkerLayer --> AppServices
    Persistence --> AppServices
    Infra --> AppServices

    AppServices --> Domain
    Persistence -.-> Domain
    WorkerLayer -.-> Domain
```

### 2.1 Detailed Layer Responsibilities

#### Layer 1: API / Presentation Layer (`com.taskflow.api`)
- Expose RESTful endpoints for task submission, querying, cancellation, artifact retrieval, and DLQ replay.
- Deserialize JSON requests into strict Request DTOs with Jakarta Bean Validation.
- Enforce standard headers (`Idempotency-Key`, `X-API-Key`, `X-Correlation-ID`).
- Translate domain exceptions into standard RFC-7807 Problem Details HTTP responses.
- Expose OpenAPI v3 documentation via Springdoc OpenAPI 3.1.0.

#### Layer 2: Application / Service Layer (`com.taskflow.application`)
- Orchestrate use cases: atomic task submission with idempotency reservation, state transitions, task cancellation, and artifact generation.
- Manage transaction boundaries (`@Transactional`).
- Publish cross-process cancellation notifications via PostgreSQL `NOTIFY`.
- Enforce security context checks and tenant isolation.

#### Layer 3: Domain Layer (`com.taskflow.domain`)
- Encapsulate core business entities: `Task`, `TaskExecution`, `TaskArtifact`, `WorkerNode`, `IdempotencyRecord`.
- Enforce domain invariants and state machine transitions (`PENDING`, `RUNNING`, `RETRY_WAIT`, `COMPLETED`, `DEAD_LETTER`, `CANCEL_REQUESTED`, `CANCELLED`).
- Maintain `next_attempt_number` for monotonic lifetime attempt sequences across retries and DLQ replays.
- Define domain interfaces (ports): `TaskRepository`, `TaskExecutionRepository`, `ArtifactStoragePort`, `ClockPort`.
- Pure business logic for retry calculation (exponential backoff with full jitter).

#### Layer 4: Infrastructure Layer (`com.taskflow.infrastructure`)
- Outbound port adapters: `S3ArtifactStorageService` via AWS S3 SDK v2.
- Spring Security configuration (API Key Filter with prefix indexing, constant-time verification, SecurityFilterChain).
- Single HikariCP connection pool configuration per process.
- Micrometer metrics, Actuator health indicators, and MDC logging decorators.

#### Layer 5: Persistence Layer (`com.taskflow.persistence`)
- Conventional JPA entities and Spring Data JPA repositories.
- Custom native SQL multi-step CTE repositories utilizing PostgreSQL `SELECT ... FOR UPDATE SKIP LOCKED` with explicit priority ranking.
- Flyway 11.x database migrations (`db/migration/V*__*.sql`).
- Fenced state updates (`UPDATE ... WHERE current_execution_id = ... AND fencing_token = ... AND lease_expires_at >= CLOCK_TIMESTAMP()`).

#### Layer 6: Background Worker Layer (`com.taskflow.worker`)
- Permit-first semaphore-gated 3-lane polling loops (`TaskPollingScheduler`) following a deterministic 10-cycle Weighted Round-Robin (WRR) schedule (50% High/Critical, 30% Normal, 20% Low) with complete work-conserving fallback (High scheduled: Normal, then Low; Normal scheduled: High, then Low; Low scheduled: High, then Normal).
- Execution coordination service enforcing dual-table transactional atomicity with explicit row-count validation (`tasksUpdated == execsUpdated`) and complete rollback on mismatch across all 6 coordination operations, enforcing strict execution ownership during Zombie Reaper recovery (`te.task_id = rt.id`, `te.status = 'RUNNING'`, `te.fencing_token = rt.old_fencing_token`).
- Cross-process `PGNotificationListener` thread listening on channel `task_cancellation`.
- Maintain worker node identity (`WorkerRegistrationService`), capturing hostname, PID, and local thread capacity.
- Workload-differentiated execution pools: Virtual Threads for I/O tasks; Platform Thread Pool for CPU tasks.
- Periodic lease renewal emitter (heartbeats) returning `task_status` with lease expiry enforcement.
- Autonomous Zombie Reaper recovering stale tasks and timed-out cancellation requests.

---

## 3. High-Level Workflows & Sequence Diagrams

### 3.1 Atomic Task Ingestion & Idempotent Submission

```mermaid
sequenceDiagram
    autonumber
    actor Client as API Client
    participant Controller as TaskController
    participant DB as PostgreSQL (Single Transaction)

    Client->>Controller: POST /api/v1/tasks (Header: Idempotency-Key, Body: TaskRequest)
    Controller->>Controller: Validate DTO (@Valid, schema check) & Compute SHA-256(Payload)
    
    Controller->>DB: BEGIN TRANSACTION (READ COMMITTED)
    Controller->>DB: INSERT INTO idempotency_keys (scope, key, request_hash, status='COMPLETED', expires_at)<br/>ON CONFLICT (scope, key) DO NOTHING;
    
    alt 1 Row Inserted (First Request)
        Controller->>DB: INSERT INTO tasks (id, task_type, status='PENDING', priority_rank, priority, payload, next_attempt_number=1)<br/>VALUES (:taskId, :type, 'PENDING', :rank, :priority, :payload, 1);
        Controller->>DB: UPDATE idempotency_keys SET task_id=:taskId, response_payload=:res<br/>WHERE scope=:scope AND key=:key;
        Controller->>DB: COMMIT TRANSACTION;
        Controller-->>Client: HTTP 202 Accepted (Location: /api/v1/tasks/{taskId})
    else 0 Rows Inserted (Key Exists / Duplicate Submission)
        Note over DB: Blocks on Transaction A's XID; unblocks on commit
        Controller->>DB: SELECT status, request_hash, task_id, response_payload FROM idempotency_keys WHERE scope=:scope AND key=:key;
        Controller->>DB: COMMIT TRANSACTION;
        alt Hash Mismatch
            Controller-->>Client: HTTP 409 Conflict (Payload mismatch for existing key)
        else Status == 'COMPLETED'
            Controller-->>Client: HTTP 200 OK (Cached response, Header: Idempotent-Replay: true)
        end
    end
```

### 3.2 Atomic Multi-Lane Batch Claim, Execution & Fenced Completion

```mermaid
sequenceDiagram
    autonumber
    participant Poller as TaskPoller
    participant Sem as Execution Semaphore
    participant DB as PostgreSQL
    participant Pool as Virtual Thread Pool
    participant Handler as TaskHandler (Business Logic)
    participant Heartbeat as Heartbeat Emitter
    participant S3 as AWS S3 Storage

    loop Polling Cycle
        Poller->>Sem: Try Acquire Permits
        alt Permits Acquired (N > 0)
            Poller->>DB: BEGIN TX<br/>Multi-Step CTE:<br/>1. SELECT id, next_attempt_number FROM tasks WHERE priority_rank in Lane ... FOR UPDATE SKIP LOCKED<br/>2. UPDATE tasks SET status='RUNNING', execution_id=gen_random_uuid(), next_attempt_number=next_attempt_number+1<br/>3. INSERT INTO task_executions (id, task_id, worker_id, attempt_number=next_attempt_number, status='RUNNING')<br/>COMMIT TX;
            
            DB-->>Poller: Return Claimed Tasks with distinct execution UUIDs & monotonic attempt numbers
            
            loop For Each Claimed Task
                Poller->>Pool: Dispatch Execution(task, fencingToken, executionId, attemptNumber)
                
                par Heartbeat Loop (Every 10s)
                    Heartbeat->>DB: UPDATE tasks SET lease_expires_at=NOW()+30s<br/>WHERE id=:id AND fencing_token=:token AND lease_expires_at >= NOW()<br/>RETURNING status AS task_status;<br/>UPDATE task_executions SET heartbeat_at=NOW();
                    DB-->>Heartbeat: Row Count Check & task_status
                    opt task_status == 'CANCEL_REQUESTED'
                        Heartbeat->>Pool: Interrupt local execution thread
                    end
                and Business Logic Execution
                    Pool->>Handler: execute(taskContext)
                    opt Produces Artifacts
                        Handler->>S3: Stream PutObject
                        Handler->>DB: INSERT INTO task_artifacts (execution_id, task_id, s3_key, checksum)
                    end
                end
                
                alt Success
                    Pool->>DB: Fenced Completion (Single TX):<br/>UPDATE tasks SET status='COMPLETED', result=:res<br/>WHERE id=:id AND fencing_token=:token AND status='RUNNING' AND lease_expires_at >= NOW();<br/>UPDATE task_executions SET status='COMPLETED', completed_at=NOW();
                    DB-->>Pool: Assert 1 task and 1 execution updated (If 0 -> StaleWorkerLeaseException)
                else Failure
                    Pool->>DB: Fenced Failure (Single TX):<br/>UPDATE tasks SET status='RETRY_WAIT' (or 'DEAD_LETTER')<br/>WHERE id=:id AND fencing_token=:token AND status='RUNNING' AND lease_expires_at >= NOW();<br/>UPDATE task_executions SET status='FAILED', completed_at=NOW();
                    DB-->>Pool: Assert 1 task and 1 execution updated
                end
                
                Pool->>Sem: Release 1 Permit (in finally block)
            end
        else Permits = 0
            Poller->>Poller: Skip Polling (Worker at Maximum Capacity)
        end
    end
```

---

## 4. Standardized Project Directory Structure

```text
taskflow-distributed-task-platform/
├── pom.xml                               # Root Maven configuration (Java 21, Spring Boot 4.1.2)
├── docker-compose.yml                    # Multi-container local infrastructure (Postgres 16, MinIO)
├── .env.example                          # Environment variable template with placeholders
├── Dockerfile                            # Multi-stage hardened non-root container build
├── README.md                             # Developer quickstart and execution manual
├── docs/                                 # Complete architecture specifications
│   ├── PRD.md                            # Product Requirements Document
│   ├── ARCHITECTURE.md                   # High-Level Architecture (This file)
│   ├── DATABASE_DESIGN.md                # Schema DDL, Indexes, ERD & Monotonic Attempt Sequence
│   ├── STATE_MACHINE_AND_LIFECYCLE.md    # FSM, Atomic Multi-Table CTEs, Leases & Fencing
│   ├── DISTRIBUTED_CONCURRENCY_AND_RESILIENCE.md # 3-Lane Polling, Idempotency Row Locking & Atomicity
│   ├── SECURITY_AND_STORAGE.md           # API Key Auth, Salted Hashing & S3 Pre-signed URLs
│   ├── DEPLOYMENT_AND_TESTING.md         # Chaos Testing, Testcontainers & Spring Boot 4.1.2 Baseline
│   ├── ROADMAP_RISKS_AND_ADRS.md         # ADRs, Risk Matrix, Roadmap & DoD
│   └── INDEX.md                          # Master Index & Architecture Blueprint
└── src/
    ├── main/
    │   ├── java/com/taskflow/
    │   │   ├── TaskFlowApplication.java  # Main Application Entrypoint
    │   │   ├── api/                      # Layer 1: API / Presentation
    │   │   ├── application/              # Layer 2: Application / Services
    │   │   ├── domain/                   # Layer 3: Domain Model & Business Rules
    │   │   ├── infrastructure/           # Layer 4: Infrastructure Adapters
    │   │   ├── persistence/              # Layer 5: Persistence & Database Access
    │   │   └── worker/                   # Layer 6: Background Worker Execution
    │   └── resources/
    │       ├── application.yml
    │       ├── application-dev.yml
    │       ├── application-api.yml
    │       ├── application-worker.yml
    │       ├── application-test.yml
    │       ├── logback-spring.xml
    │       └── db/migration/
    └── test/
        ├── java/com/taskflow/
        └── resources/
```
