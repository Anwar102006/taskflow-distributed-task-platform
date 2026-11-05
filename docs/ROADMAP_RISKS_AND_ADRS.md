# TaskFlow: Architectural Decisions, Risk Analysis, Revision Log & Roadmap

**Document Version:** 1.4.5  
**Status:** Architecture Revision 1.4.5 — Final Cancellation and Documentation Consistency Audit  
**Author:** Principal Backend Engineer & Distributed Systems Architect  
**Project:** TaskFlow - Distributed Task Processing and Automation Platform  

---

## 1. Architecture Revision 1.4.5 Change Log & Blocker-Resolution Matrix

Following the Revision 1.4.4 review, final consistency items regarding cancellation guarantees, eventual-execution assumptions, and SQL example hygiene were resolved:

| Defect / Consistency Item | Severity | Revision 1.4.4 State | Revision 1.4.5 Resolution | Architectural Reason |
| :--- | :---: | :--- | :--- | :--- |
| **Cancellation Detection Guarantees** | **Critical** | Stated that heartbeat polling "guarantees zero lost cancellation signals" and detects cancellation within $\le 10\text{ s}$. | Delineated best-effort in-memory `NOTIFY` signaling from persisted database state (`tasks.status = 'CANCEL_REQUESTED'`). Qualified heartbeat polling as a recovery mechanism when PostgreSQL is reachable and the heartbeat thread is operational. Reframed 10s detection as a target under healthy operational conditions, removing fixed bounds during database outages or thread stalls. | Prevents unconditional latency promises during network partitions, database outages, or thread scheduling delays. |
| **Eventual Execution Assumptions Harmonization** | **High** | Eventual-execution liveness lists varied slightly in phrasing and described WAL retention alone as durability. | Harmonized into a single identical 5-item list across `PRD.md`, `architecture_overview.md`, and `DISTRIBUTED_CONCURRENCY_AND_RESILIENCE.md`, specifying accurate PostgreSQL durability (`fsync = on`, `synchronous_commit = on`, durable non-volatile disk flushing before commit acknowledgement). Clearly separated the 4 local fallback conditions from the 5 cluster-wide eventual execution assumptions. | Establishes absolute cross-document semantic consistency and rigorous database persistence standards. |
| **Zombie Reaper SQL Example Cleanup** | **Medium** | Section 4.6 of `STATE_MACHINE_AND_LIFECYCLE.md` contained a duplicated SQL fragment and extra closing code fence. | Cleaned up Section 4.6 SQL to ensure exactly one SQL statement ending and one closing code fence without stray fragments outside the block. | Preserves pristine code block structure and prevents copy-paste syntax defects. |

### Historical Architecture Revision 1.4.4 Blocker Resolution Log

Following the Revision 1.4.3 review, the remaining packaging and wording defects have been corrected:

| Defect / Consistency Item | Severity | Revision 1.4.3 State | Revision 1.4.4 Resolution | Architectural Reason |
| :--- | :---: | :--- | :--- | :--- |
| **Archive Structure & Directory Entries** | **Blocker** | Archive included 10 Markdown files, but directory entries required strict verification. | Rebuilt `docs.zip` to contain exactly the ten specified Markdown files (`architecture_overview.md` at root, 9 files under `docs/`), excluding directory entries from file count and excluding `docs/architecture_overview.md`. Verified via `testzip()`. | Ensures strict compatibility with automated archive processing and deployment unpackers. |
| **ADR-005 Transactional Consistency Wording** | **Blocker** | ADR-005 stated "Guarantees absolute transactional consistency". | Replaced with qualified wording: consistency is enforced across parent task aggregates and child execution records for the specified coordination operations via application-level transactional row-count verification and rollback on mismatch. | Avoids implying transaction guarantees beyond documented boundaries and database isolation behavior. |
| **Benchmark Targets Qualification** | **Blocker** | Sub-5ms figures in `DATABASE_DESIGN.md` and ADR-006 lacked explicit qualification as benchmark targets and cross-reference to testing procedures. | Explicitly qualified all sub-5ms figures as benchmark targets rather than achieved performance results, adding cross-references to the benchmark environment and measurement procedures in `DEPLOYMENT_AND_TESTING.md`. | Maintains empirical rigor; prevents conflating design goals with verified benchmark metrics. |
| **At-Least-Once Delivery Semantics** | **Blocker** | `PRD.md` stated at-least-once execution attempts without fully qualifying eligibility and lock release assumptions. | Clarified in `PRD.md` that eventual execution attempts apply strictly to accepted, valid, non-cancelled tasks that remain eligible for execution under explicit operational assumptions (active poller, capacity, DB connectivity, eventual lock release). Explicitly reiterated exclusion of cancelled tasks and no exactly-once claims. | Provides unambiguous distributed systems semantics aligned with the 7-state finite state machine. |

### Historical Architecture Revision 1.4.3 Blocker Resolution Log

Following the Revision 1.4.2 engineering review, final archive packaging and claim consistency qualifications have been executed:

| Blocker / Defect | Severity | Revision 1.4.2 State | Revision 1.4.3 Resolution | Architectural Reason |
| :--- | :---: | :--- | :--- | :--- |
| **Archive Structure & Packaging Integrity** | **Blocker** | `docs.zip` contained duplicated `architecture_overview.md` under `docs/` or omitted it from archive root. | Rebuilt `docs.zip` containing exactly ten verified files: `architecture_overview.md` at root, and nine specification documents under `docs/`. Verified zero zip corruption, correct CRCs, and calculated actual SHA-256 hash. | Establishes a pristine, standardized archive structure adhering to deployment packaging specifications. |
| **Partial-Index & Performance Overclaims** | **Blocker** | Documents asserted guaranteed index scans ("preserves pure B-Tree index scans", queries execute in $< 2\text{ ms}$ or $< 5\text{ ms}$), and claimed scheduled LOW-lane polling guaranteed index selection. | Corrected all overclaims across all specifications: clarified that scheduled LOW opportunities do not guarantee index selection; removed "pure B-tree index scan" guarantees; reframed sub-2ms / sub-5ms latencies strictly as benchmark targets; enforced canonical phrasing: *Literal lane-specific predicates make the corresponding partial indexes eligible for consideration. PostgreSQL's cost-based optimizer determines the actual access path. Index usage must be verified using `EXPLAIN (ANALYZE, BUFFERS)` with representative queue sizes, priority distributions, and the actual prepared/unprepared execution path intended for the application.* | Accurately describes PostgreSQL cost-based optimizer (CBO) query planning semantics and prevents unverified performance promises. |
| **Work-Conserving Polling Claims Qualification** | **Consistency** | Stated that worker capacity "can never be idle whenever tasks exist" or "guarantees zero idle capacity". | Formally qualified fallback: poller systematically evaluates all three priority lanes before sleeping, subject to four operational liveness conditions: (1) active poller thread, (2) available execution capacity permits, (3) database reachability/connection availability, and (4) eligible unblocked tasks in the queue. | Acknowledges real-world distributed system bounds (concurrency limits, connection pool exhaustion, row locking) without claiming absolute zero idle capacity. |

### Historical Architecture Revision 1.4.1 Blocker Resolution Log

Following the Revision 1.4.1 engineering review, all remaining consistency items, reaper execution ownership verifications, and schedule mathematics have been corrected:

| Blocker / Defect | Severity | Revision 1.4 State | Revision 1.4.1 Resolution | Architectural Reason |
| :--- | :---: | :--- | :--- | :--- |
| **Zombie Reaper Execution Ownership Verification** | **Critical** | Reaper execution CTE matched only `te.id = rt.current_execution_id`. | Strengthened `UPDATE task_executions` to verify `te.id = rt.current_execution_id`, `te.task_id = rt.id`, `te.status = 'RUNNING'`, and `te.fencing_token = rt.old_fencing_token`. Propagated identity fields from `expired_tasks` through `reclaimed_tasks`. Service transaction rolls back entire batch if `tasksReclaimed != execsReclaimed`. | Prevents the Zombie Reaper from ever overwriting execution records belonging to another task or executions that are already in a terminal state (`COMPLETED`, `FAILED`, `CANCELLED`). Enforces absolute parent/child identity matching. |
| **Complete WRR Fallback Chain** | **High** | Fallback was partially defined; some paths stopped while other populated lanes existed. | Formally specified complete work-conserving fallback chains for all three scheduled lanes: High scheduled: Normal, then Low; Normal scheduled: High, then Low; Low scheduled: High, then Normal. Poller stops upon claiming work or sleeps only after all three lanes have been checked. | Ensures workers attempt all three lanes before sleeping, subject to active polling threads, available capacity permits, database reachability, and eligible unblocked tasks. |
| **WRR Schedule Mathematics & Liveness Assumptions** | **High** | Inaccurately stated "LOW lane every 5th polling cycle"; lacked explicit counter state mapping and capacity blocking definition. | Corrected mathematics: two dedicated LOW polling opportunities per ten cycles; six cycles between one LOW opportunity and the next (from cycle 4 to 10: 5,6,7,8,9), followed by four cycles across boundary (from cycle 10 to 4: 1,2,3); max gap of six cycles. Defined zero-based mapping $\text{cycle} = \text{cycleIndex} + 1$, unconditional iteration advancement, and poller blocking on semaphore before cycle evaluation. Replaced unconditional execution claims with four explicit operational liveness assumptions. | Grounds scheduling behavior in rigorous mathematics and realistic distributed-systems operational constraints. |
| **Partial Index Repository Strategy** | **Medium** | Generic batch claim SQL in lifecycle doc conflicted with lane-specific SQL in resilience doc. | Established three dedicated repository query methods (`claimHighPriorityBatch`, `claimNormalPriorityBatch`, `claimLowPriorityBatch`) with compile-time literal predicates (`priority_rank >= 3`, `= 2`, `= 1`) matching `idx_tasks_claimable_high`, `_normal`, and `_low`. Documented that parameterized bounds cannot guarantee partial-index matching in PostgreSQL prepared plans. | Makes dedicated partial indexes eligible for consideration on initial parse without parameter sniffing degradation; specifies empirical verification via EXPLAIN (ANALYZE, BUFFERS) under representative workloads. |
| **Documentation Reference Repair** | **Medium** | Stale line numbers (`#L90-L245`, `#L450-L650`), incorrect section references (Section 5 vs 3), and operation count mismatch (8 vs 6). | Repaired all cross-document references: updated `INDEX.md`, `architecture_overview.md`, and `DISTRIBUTED_CONCURRENCY_AND_RESILIENCE.md` to point to Section 3 of `STATE_MACHINE_AND_LIFECYCLE.md`; corrected dual-table coordination operations count to 6; converted volatile line-number anchors to stable section-heading links. | Eliminates broken links and guarantees document suite navigation integrity. |

### Historical Architecture Revision 1.4 Blocker Resolution Log

| Blocker / Defect | Severity | Revision 1.3 State | Revision 1.4 Resolution | Architectural Reason |
| :--- | :---: | :--- | :--- | :--- |
| **Transactional Atomicity Across All 6 Operations** | **Blocker** | Row-count verification pattern defined conceptually, but full Java transaction pseudocode provided only for completion. | Implemented complete `@Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Throwable.class)` pseudocode for all 6 operations: `claimBatch`, `renewHeartbeat`, `completeTask`, `failTask`, `finalizeWorkerCancellation`, `reapZombieTasks`. Enforces `tasksUpdated == execsUpdated` and complete rollback on mismatch. | In PostgreSQL, data-modifying CTEs do not fail when an inner UPDATE matches 0 rows. Application service layer must explicitly verify affected row counts and abort the transaction to prevent dual-table divergence. |
| **WRR 10-Cycle Schedule Contradiction** | **Blocker** | Text, tables, and ADRs had contradictory High-lane assignments (e.g. 1, 3, 5, 7, 8 vs 1, 3, 5, 7, 9). | Reconciled across all documents to the canonical 10-cycle schedule: High/Critical: cycles 1, 3, 5, 7, 9 (50%); Normal: cycles 2, 6, 8 (30%); Low: cycles 4, 10 (20%). Defined cycle advancement (local modulo counter), batch size effects, and work-conserving yield. | Establishes deterministic polling allocation, prevents low-lane starvation, and maintains consistent documentation across specifications. |
| **Priority Index Name Discrepancy** | **Blocker** | `DATABASE_DESIGN.md` used `idx_tasks_claimable_standard` with `<= 2`, while `DISTRIBUTED_CONCURRENCY_AND_RESILIENCE.md` queried `priority_rank = 2` with `idx_tasks_claimable_normal`. | Aligned schema DDL and polling queries to 3 distinct partial indexes: `idx_tasks_claimable_high` (`>= 3`), `idx_tasks_claimable_normal` (`= 2`), and `idx_tasks_claimable_low` (`= 1`). | Ensures PostgreSQL B-Tree partial index predicates match worker queries exactly without dynamic runtime `Sort` nodes or index scans scanning unrelated priority rows. |
| **Root-Level Architecture Overview Artifact** | **Blocker** | Artifact was generated only in system transcript/brain directory and was omitted from repository root and `docs.zip`. | Reconciled and saved directly to repository root as `architecture_overview.md`, packaged into `docs.zip` alongside `/docs`. | Provides immediate, self-contained architectural reference at the root of the workspace. |

### Historical Architecture Revision 1.3 Change Log

Following a targeted engineering and PostgreSQL concurrency audit of Architecture v1.2, the following architectural corrections were applied across the platform specifications:

| Issue | Severity | Original Design (v1.2) | Revised Design (v1.3) | Architectural Reason |
| :--- | :---: | :--- | :--- | :--- |
| **Atomic Multi-Table Updates** | **Critical** | Assumed data-modifying CTEs automatically guarantee expected row counts across tables. | Established the Row Count Verification Pattern: all dual-table updates assert $\text{tasks\_updated} == 1 \land \text{execs\_updated} == 1$, rolling back transaction completely on any mismatch. Batch claim asserts $\text{tasks\_claimed} == \text{execs\_inserted}$. | PostgreSQL data-modifying CTEs do not fail a statement if one CTE updates 1 row and another updates 0 rows unless an explicit constraint is violated. Application/stored transaction verification is mandatory. |
| **DLQ Replay & Attempt Numbering** | **Critical** | Calculated `attempt_number = retry_count + 1`. Resetting `retry_count = 0` on DLQ replay caused attempt number collision on `UNIQUE(task_id, attempt_number)`. | Introduced monotonic task-level `next_attempt_number INTEGER NOT NULL DEFAULT 1`. Incremented atomically during claim. Never reset on DLQ replay. Historical execution rows strictly preserved. | `retry_count` represents transient retry attempts within an execution cycle, whereas `attempt_number` is a monotonic lifetime sequence. Decoupling them prevents duplicate key collisions on replay. |
| **Cancellation Heartbeat & Push Recovery** | **Critical** | Heartbeat query did not return task status. `NOTIFY` was assumed to be durable. | Heartbeat query explicitly returns `th.status AS task_status`. Worker detects `CANCEL_REQUESTED` on periodic heartbeat even if `NOTIFY` is dropped. Dedicated listener reconnect loop with exponential backoff. Clarified `NOTIFY` as best-effort push. | PostgreSQL `LISTEN / NOTIFY` is an in-memory, best-effort pub/sub mechanism that drops messages during disconnects. Periodic heartbeat polling against the database row provides the durable safety net. |
| **Cancellation Finalization Ownership** | **Critical** | Worker cancellation query lacked lease expiry check, allowing expired workers to finalize cancellations. | Finalization strictly requires `current_execution_id`, `fencing_token`, `lease_owner`, `status = 'CANCEL_REQUESTED'`, and `lease_expires_at >= CLOCK_TIMESTAMP()`. Expired cancellations finalized exclusively by Zombie Reaper. | Fencing invariants must apply uniformly to cancellation finalization to prevent stale workers from writing state after lease expiry. |
| **Cancellation vs Completion Linearization** | **High** | Completion query allowed `status IN ('RUNNING', 'CANCEL_REQUESTED')`, inferring worker completed before cancel. | Linearization point: Whichever commits status update first wins. Ordinary completion strictly requires `status = 'RUNNING'`. If `CANCEL_REQUESTED` committed first, completion is rejected (0 rows updated). Worker catches interrupt and finalizes cancel. | Establishes a deterministic, non-ambiguous linearization point in the database row lock. |
| **Priority Fairness & Low-Priority Progress** | **High** | 2-lane 75/25 quota broke under capacities $N < 4$, and continuous `NORMAL` traffic starved `LOW` within standard lane. | Established 3 distinct priority lanes (High $\ge 3$, Normal $= 2$, Low $= 1$) polled via a 10-cycle Weighted Round-Robin (WRR) schedule (H: 50%, N: 30%, L: 20%) with work-conserving yield. Queue age based on eligibility time. | Eliminates fractional permit bugs for small capacities ($N \ge 1$) and schedules dedicated polling cycles for `LOW` priority tasks even when `NORMAL` is saturated. |
| **Priority Schema Integrity** | **High** | `priority_rank SMALLINT` and `priority VARCHAR(16)` stored independently without cross-validation. | Added database CHECK constraint `chk_tasks_priority_mapping` strictly binding string priority to numeric rank: (CRITICAL, 4), (HIGH, 3), (NORMAL, 2), (LOW, 1). | Eliminates contradictory priority representations at the database engine level while retaining human-readable string values for API responses. |
| **Idempotency Concurrency Explanation** | **Medium** | Implied `PENDING` response branch could be seen during concurrent submissions under single-transaction ingestion. | Clarified PostgreSQL MVCC row-locking: Concurrent insert blocks on Transaction A's XID. On commit, unblocks, inserts 0 rows, queries existing tuple, and sees `COMPLETED` immediately. On rollback, unblocks and inserts 1 row as creator. | Precise alignment with PostgreSQL `READ COMMITTED` unique constraint locking internals. |
| **Dependency Management Verification** | **Required** | Invented version ranges (e.g. `2026.x`) and lacked exact BOM version provenance. | Pinned baseline to **Spring Boot 4.1.2** with dependencies resolved from `spring-boot-dependencies:4.1.2` (Spring Framework 7.0.10, Security 7.0.4, Hibernate 7.4.1.Final, Flyway 11.0.0, HikariCP 6.2.1). Non-BOM dependencies explicitly documented (`springdoc-openapi:3.1.0`, AWS SDK 2.29.1). | Guarantees deterministic, reproducible Maven dependency resolution without guessing unmanaged version strings. |
| **Performance Benchmark Qualification** | **Medium** | Absolute latency claims (e.g. "always $< 5\text{ ms}$, zero sequential scans") without workload context. | Replaced with Measurable Benchmark Targets evaluated under a documented hardware environment (8 vCPU, 16 GB RAM, 1M historical rows, 10k active backlog, 80 concurrent workers): p50 $< 2\text{ ms}$, p95 $< 10\text{ ms}$, p99 $< 25\text{ ms}$. | Grounds performance criteria in empirical engineering metrics and explains representative index execution plans. |

---

## 2. Updated Architectural Decision Records (ADRs)

### ADR-001: Multi-Lane Task Coordination via PostgreSQL `SKIP LOCKED` with Fencing Tokens
- **Status:** ACCEPTED (Updated in Revision 1.3)
- **Context:** Coordinate concurrent distributed workers without external message brokers.
- **Decision:** Use PostgreSQL 16 multi-lane `SELECT ... FOR UPDATE SKIP LOCKED` combined with explicit numeric `priority_rank`, valid leases (`lease_expires_at >= CLOCK_TIMESTAMP()`), and monotonically incrementing `fencing_token`.
- **Why Selected:** Preserves single-source-of-truth transactional consistency; eliminates the dual-write problem. Fencing tokens and valid lease checks prevent stale workers from corrupting database state.

### ADR-002: Cross-Process Cancellation via PostgreSQL `LISTEN / NOTIFY` with Heartbeat Safety Net
- **Status:** ACCEPTED (Updated in Revision 1.4.5)
- **Context:** Delivering cancellation interrupts across isolated JVM processes (API containers to Worker containers).
- **Decision:** Use PostgreSQL native `NOTIFY task_cancellation` channel coupled with dedicated worker `PGNotificationListener` threads for fast push signaling (benchmark target sub-10ms), backed by persisted database state (`status = 'CANCEL_REQUESTED'`) and periodic heartbeat polling as a recovery mechanism.
- **Why Selected:** Delivers low-latency push notifications across container boundaries during normal operation while acknowledging that `NOTIFY` is best-effort in-memory pub/sub. Distinguishes ephemeral push events from persisted database state: heartbeat polling inspects `tasks.status` on each renewal (10-second target interval under healthy operational conditions), recovering missed notifications when the worker heartbeat thread is operational and PostgreSQL is reachable. Does not promise a fixed detection bound during database outages, JVM GC pauses, or stalled heartbeat execution.

### ADR-003: 3-Lane Weighted Round-Robin Priority Polling Schedule (50/30/20) with Complete Fallback
- **Status:** ACCEPTED (Updated in Revision 1.4.3)
- **Context:** Balancing priority queueing against starvation without breaking PostgreSQL B-Tree partial indexes.
- **Decision:** Establish three indexed polling lanes (High $\ge 3$, Normal $= 2$, Low $= 1$) polled via a canonical 10-cycle schedule (High: cycles 1, 3, 5, 7, 9; Normal: cycles 2, 6, 8; Low: cycles 4, 10). Each worker thread maintains an independent local zero-based counter $\text{cycleIndex} = (\text{cycleIndex} + 1) \pmod{10}$, mapping to 1-based cycles $\text{cycle} = \text{cycleIndex} + 1$. If worker capacity is exhausted, the poller blocks on the semaphore before evaluating the cycle, preserving counter state. When the scheduled lane is empty, the worker executes complete work-conserving fallback (High scheduled: Normal then Low; Normal scheduled: High then Low; Low scheduled: High then Normal) stopping on first claimed batch.
- **Why Selected:** Eliminates fractional permit bugs for worker capacities from 1 upward, schedules dedicated LOW lane polling opportunities (maximum scheduled gap of 6 cycles), and ensures workers attempt all three priority lanes before sleeping, subject to four operational liveness conditions (active poller thread, available execution capacity permits, database reachability, and eligible unblocked tasks in the queue). Literal lane-specific predicates make the corresponding partial indexes eligible for consideration (`idx_tasks_claimable_high`, `_normal`, `_low`), while PostgreSQL's cost-based optimizer determines the actual access path, which must be verified empirically using `EXPLAIN (ANALYZE, BUFFERS)` with representative queue sizes, priority distributions, and the actual prepared/unprepared execution path intended for the application.

### ADR-004: Monotonic Lifetime Attempt Numbering (`next_attempt_number`)
- **Status:** ACCEPTED (Added in Revision 1.3)
- **Context:** Assigning attempt numbers across retries and DLQ replays without violating `UNIQUE(task_id, attempt_number)`.
- **Decision:** Add a task-level `next_attempt_number INTEGER NOT NULL DEFAULT 1`. Increment atomically on claim. Never reset on DLQ replay. Decouple `retry_count` (transient cycle counter) from lifetime attempt numbering.
- **Why Selected:** Completely prevents unique constraint collisions on DLQ replay while preserving an unbroken chronological audit trail of all historical execution attempts.

### ADR-005: Application-Level Dual-Table Transactional Row Count Verification Pattern & Reaper Ownership
- **Status:** ACCEPTED (Updated in Revision 1.4.4)
- **Context:** Ensuring updates to `tasks` and `task_executions` never diverge.
- **Decision:** Enforce service-level transactional verification across all 6 coordination operations (`claimBatch`, `renewHeartbeat`, `completeTask`, `failTask`, `finalizeWorkerCancellation`, `reapZombieTasks`). Annotate with `@Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Throwable.class)`. Assert that the number of task rows updated equals the number of execution rows updated/inserted. Zombie Reaper strictly verifies execution ownership (`te.task_id = rt.id`, `te.status = 'RUNNING'`, `te.fencing_token = rt.old_fencing_token`). Issue immediate `ROLLBACK` on mismatch.
- **Why Selected:** Enforces consistency across parent task aggregates and child execution history records for the specified coordination operations through transactional row-count verification and rollback on mismatch, bridging the PostgreSQL CTE limitation where multi-table statements succeed silently when inner updates affect 0 rows, and preventing the reaper from corrupting executions from other tasks or terminal states. Does not imply guarantees beyond the documented transaction boundaries and database isolation behavior.

### ADR-006: Decoupled Short Database Transactions with Fenced State Updates
- **Status:** ACCEPTED (Updated in Revision 1.4.4)
- **Context:** Transaction management during task execution.
- **Decision:** Restrict database transactions strictly to the claim phase and completion phase, with benchmark targets of $< 5\text{ ms}$ (note: sub-5ms figures are benchmark qualification targets, not verified performance results; actual latency must be empirically measured under the documented benchmark environment and measurement procedures in [`DEPLOYMENT_AND_TESTING.md`](DEPLOYMENT_AND_TESTING.md#2-realistic-performance-benchmark-qualification)). All task business logic executes outside transactions. Completion queries enforce `WHERE current_execution_id = :id AND fencing_token = :token AND status = 'RUNNING' AND lease_expires_at >= CLOCK_TIMESTAMP()`.
- **Why Selected:** Prevents long-running jobs from exhausting the HikariCP connection pool. Fencing ensures stale or expired transactions update 0 rows.

### ADR-007: Hybrid Storage Architecture (PostgreSQL JSONB + Amazon S3)
- **Status:** ACCEPTED
- **Context:** Storing payloads, results, and generated binary files.
- **Decision:** Store small structured metadata in PostgreSQL JSONB ($< 1\text{ MB}$); stream all binary outputs to AWS S3/MinIO and distribute time-limited Pre-Signed URLs to clients.
- **Why Selected:** Protects PostgreSQL buffer pool cache from memory bloat and allows clients to download gigabyte artifacts directly from S3 without consuming application server memory.

### ADR-008: Conventional PostgreSQL Tables with Composite Referential Integrity
- **Status:** ACCEPTED
- **Context:** Schema management and table partitioning strategy.
- **Decision:** Use Flyway migrations with conventional PostgreSQL tables for Version 1. Enforce composite foreign key `(execution_id, task_id)` on `task_artifacts` referencing `task_executions(id, task_id)`. Defer table partitioning until data volume demands composite partitioning.
- **Why Selected:** Preserves absolute referential integrity across tasks, executions, and artifacts while avoiding complex cross-partition constraints in v1.

### ADR-009: Cryptographic API Keys with Salted SHA-256 and Indexed Prefix
- **Status:** ACCEPTED
- **Context:** Machine-to-machine authentication.
- **Decision:** Issue structured API keys (`tf_live_<prefix>_<secret>`) with 256 bits of entropy. Store random salt and salted SHA-256 hash. Query by indexed prefix and verify using `MessageDigest.isEqual()` constant-time comparison.
- **Why Selected:** Provides single-index lookup performance, timing-attack immunity, and total security against database credential dumps without hardcoding secrets.

### ADR-010: Single HikariCP Connection Pool Per Process with Container Profile Isolation
- **Status:** ACCEPTED
- **Context:** Database connection pool architecture.
- **Decision:** Configure a single, optimally sized HikariCP connection pool per JVM process. Isolate API and Worker pools by deploying them in separate container runtime profiles.
- **Why Selected:** Eliminates Spring multi-datasource routing complexity in Version 1 while achieving true physical connection pool isolation between ingestion and worker workloads.

### ADR-011: Framework Baseline: Spring Boot 4.1.2 on Java 21 LTS
- **Status:** ACCEPTED (Updated in Revision 1.3)
- **Context:** Selecting framework and runtime baseline.
- **Decision:** Standardize on Spring Boot 4.1.2 (released October 23, 2026), Java 21 LTS, Spring Framework 7.0.10, Hibernate 7.4.1.Final, Flyway 11.0.0, and Springdoc OpenAPI 3.1.0.
- **Why Selected:** Provides long-term production support, native Jakarta EE 11 alignment, Generational ZGC, and Virtual Thread non-blocking carrier compatibility.

---

## 3. Comprehensive Risk Analysis & Mitigation Matrix

| Risk ID | Risk Description | Severity | Likelihood | Mitigation Strategy |
| :--- | :--- | :---: | :---: | :--- |
| **RSK-01** | **Database Polling Overhead:** Continuous polling queries consume excessive database CPU during idle periods. | Medium | Medium | Multi-lane partial indexes target claim query latency $< 2\text{ ms}$ p50 under benchmark conditions. Literal lane-specific predicates make the corresponding partial indexes eligible for consideration; PostgreSQL's cost-based optimizer determines the actual access path, verified via `EXPLAIN (ANALYZE, BUFFERS)`. Adaptive dynamic polling backs off from 500ms to 5,000ms when all three lanes are empty. |
| **RSK-02** | **Clock Skew Across Distributed Nodes:** Inconsistent system clocks cause premature execution or inaccurate lease evaluations. | High | Low | Never rely on JVM application clocks. Strictly use PostgreSQL's authoritative database clock (`CLOCK_TIMESTAMP()`) for all `scheduled_at`, `lease_expires_at`, and heartbeat timestamps. |
| **RSK-03** | **Stale Worker Corrupts State After GC Pause:** Worker resumes after lease expiry and overwrites newer execution results. | Critical | Medium | Cryptographic Fencing Tokens + Valid Lease Check: Monotonically increasing `fencing_token` and `lease_expires_at >= CLOCK_TIMESTAMP()` checked on all completion updates. Stale worker matches 0 rows and throws `StaleWorkerLeaseException`. |
| **RSK-04** | **Priority Starvation:** Heavy flood of `CRITICAL` or `NORMAL` tasks starves `LOW` priority tasks indefinitely. | High | Medium | Multi-lane weighted round-robin polling: Low Lane is allocated 20% of polling cycles (Cycles 4 & 10 in 10-cycle schedule), providing dedicated polling opportunities (maximum scheduled gap of 6 cycles when active capacity allows progress). |
| **RSK-05** | **Virtual Thread Carrier Pinning:** Third-party libraries executing `synchronized` blocks inside virtual threads pin carrier OS threads. | High | Medium | Replace `synchronized` with `ReentrantLock` in all codebase paths. Run integration tests with `-Djdk.tracePinnedThreads=full`. Dependencies verified for Loom compatibility (PostgreSQL JDBC 42.7.4, AWS SDK v2). |
| **RSK-06** | **Deadlocks Outside `SKIP LOCKED`:** Concurrent foreign key checks or table-level locks cause unexpected deadlocks. | Medium | Low | Ensure all claim and completion transactions touch only required rows in deterministic order. Avoid cross-table locking in background worker transactions. |
| **RSK-07** | **Orphan S3 Objects on Worker Abrupt Death:** Worker crashes after uploading an artifact to S3 but before committing the database record. | Low | Medium | Deterministic S3 object keys incorporating task and execution UUIDs. Automated S3 bucket lifecycle rules delete uncommitted objects after 7 days. |
| **RSK-08** | **Springdoc OpenAPI 3.x API Versioning Schema Merging:** Spring Boot 4 native API versioning may merge multi-version endpoints under identical paths into a single `oneOf` schema. | Medium | Medium | Configure explicit `GroupedOpenApi` bean definitions per API version to isolate documentation schemas. |

---

## 4. Phase-Wise Implementation Roadmap (Revision 1.3)

```mermaid
gantt
    title TaskFlow Implementation Roadmap (Revision 1.3)
    dateFormat YYYY-MM-DD
    section Phase 1: Foundation
    Scaffolding, Spring Boot 4.1.2 & Domain :p1, 2026-11-06, 3d
    Flyway Schema & Docker Infrastructure :p2, 2026-11-09, 2d

    section Phase 2: Ingestion & Security
    REST API & Bean Validation :p3, 2026-11-11, 3d
    Atomic Idempotency & Salted API Key Auth :p4, 2026-11-14, 3d

    section Phase 3: Worker & Fencing
    Permit-First Gating & 3-Lane WRR Poller :p5, 2026-11-17, 3d
    Worker Leases, Fencing Tokens & LISTEN/NOTIFY :p6, 2026-11-20, 3d

    section Phase 4: Resilience & Recovery
    Retry Engine, Backoff Jitter & DLQ Replay :p7, 2026-11-23, 3d
    Zombie Reaper & Abandoned Cancel Recovery :p8, 2026-11-26, 3d

    section Phase 5: Storage
    AWS S3 / MinIO & Pre-Signed URLs :p9, 2026-11-29, 3d

    section Phase 6: Observability
    Actuator, Prometheus & OpenAPI Docs :p10, 2026-12-02, 2d

    section Phase 7: Verification & Chaos
    50-Worker Race, Container Kill & Benchmark :p11, 2026-12-04, 4d
```

---

## 5. Definition of Done (DoD) for Each Phase

A phase is declared complete **only** when all of the following quality gates are verified:

1. **Compilation & Quality Analysis:** `mvn clean verify` passes with zero errors, zero compiler warnings, and zero SpotBugs/Checkstyle violations under Java 21 and Spring Boot 4.1.2.
2. **Unit & Slice Coverage:**
   - Unit test line coverage $> 85\%$ across domain and application layers.
   - All state machine transitions (valid and invalid), monotonic attempt increments, and backoff jitter calculations mathematically asserted.
3. **Integration Verification with Testcontainers:**
   - 100% of integration tests pass against real PostgreSQL 16 and MinIO containers. Mocking of database or object storage is strictly prohibited.
4. **Mandatory Concurrency & Chaos Tests (Phases 3, 4, 7):**
   - 50 competing workers claiming 500 tasks with zero duplicate claims and zero deadlocks.
   - Stale worker fencing verified: worker delayed past lease expiration matches 0 rows and throws `StaleWorkerLeaseException`.
   - Cross-process cancellation verified: API `NOTIFY` interrupts worker thread in separate container, and heartbeat fallback triggers interruption (10-second target under healthy operational conditions) if `NOTIFY` is dropped.
   - Real container termination (`docker kill`) executed mid-run, asserting automated Zombie Reaper recovery within 45 seconds.
   - DLQ replay verified: task replayed after 3 failures receives monotonic attempt 4; historical attempts 1-3 preserved.
5. **Database Migration Integrity:**
   - All schema changes versioned in Flyway (`V*__*.sql`). Hibernate `ddl-auto` is set to `validate`.
6. **Zero Secrets in Code:**
   - Zero hardcoded credentials or API keys. All configuration backed by environment variables and `.env.example`.

---

## 6. Architecture Validation Checklist (Revision 1.4.5)

- [x] **Archive Structure & Packaging Integrity:** Rebuilt `docs.zip` containing exactly ten verified Markdown files (`architecture_overview.md` at root and nine specification documents under `docs/`), excluding directory entries from file counts and excluding `docs/architecture_overview.md`. Verified integrity via `testzip()` and calculated actual SHA-256 hash.
- [x] **Cancellation Detection Guarantees Qualified:** Delineated best-effort in-memory `NOTIFY` signaling from persisted database state (`tasks.status = 'CANCEL_REQUESTED'`); qualified heartbeat polling as a recovery mechanism when PostgreSQL is reachable and the heartbeat thread is operational; qualified 10-second detection as a target under healthy operational conditions without unconditional latency guarantees during database outages or thread stalls.
- [x] **Eventual Execution Assumptions Harmonized:** Enforced an identical 5-item operational liveness list across `PRD.md`, `architecture_overview.md`, and `DISTRIBUTED_CONCURRENCY_AND_RESILIENCE.md`, specifying accurate PostgreSQL durability (`fsync = on`, `synchronous_commit = on`, durable non-volatile disk flushing before commit acknowledgement) and distinguishing the 4 local fallback conditions from the 5 cluster-wide eventual execution assumptions.
- [x] **Zombie Reaper SQL Cleaned:** Resolved trailing SQL duplication and extra code fence in `STATE_MACHINE_AND_LIFECYCLE.md` Section 4.6 while strictly preserving execution ownership verification and batch count matching.
- [x] **ADR-005 Qualified Consistency Wording:** Clarified that consistency is enforced strictly for the specified coordination operations via row-count verification and rollback on mismatch within documented transaction boundaries.
- [x] **Qualified Benchmark Targets in Schema & ADRs:** Explicitly stated in `DATABASE_DESIGN.md` and ADR-006 that sub-5ms figures are benchmark targets, referencing `DEPLOYMENT_AND_TESTING.md`.
- [x] **Rigorous At-Least-Once Semantics in PRD:** Clarified that eventual execution attempts apply strictly to accepted, valid, non-cancelled tasks that remain eligible under stated assumptions (active poller, available capacity, DB connectivity, eventual lock release).
- [x] **Partial-Index & Performance Claim Consistency:** Canonical phrasing applied across all specifications. Removed all claims of "pure B-tree index scans" and guaranteed sub-2ms / sub-5ms execution. Reframed latencies as benchmark targets verified via `EXPLAIN (ANALYZE, BUFFERS)`.
- [x] **Qualified Work-Conserving Polling Claims:** Explicitly documented that fallback attempts all three lanes before sleeping, subject to the four operational liveness conditions (active poller thread, available execution capacity permits, database reachability, and eligible unblocked tasks).
- [x] **Zombie Reaper Execution Ownership Verification:** Reaping CTE explicitly verifies `te.id = rt.current_execution_id`, `te.task_id = rt.id`, `te.status = 'RUNNING'`, and `te.fencing_token = rt.old_fencing_token`. Propagates old fencing token; rolls back batch on count mismatch.
- [x] **Complete WRR Work-Conserving Fallback:** Deterministic fallback chains for all three priority lanes (High: Normal then Low; Normal: High then Low; Low: High then Normal) stopping on first claim.
- [x] **Rigorous WRR Cycle Mathematics & Liveness:** Corrected 10-cycle progression (two LOW opportunities per ten cycles, gaps of 6 and 4 cycles), local uncoordinated modulo index, semaphore capacity blocking, and explicit operational liveness assumptions.
- [x] **Compile-Time Literal Partial-Index Query Strategy:** Dedicated repository query methods with literal predicates (`priority_rank >= 3`, `= 2`, `= 1`) making partial indexes eligible for planner consideration; empirical verification required via `EXPLAIN (ANALYZE, BUFFERS)` under representative workloads.
- [x] **Complete Application-Level Transactional Atomicity:** Java service-level `@Transactional` implementation defined for all 6 operations (`claimBatch`, `renewHeartbeat`, `completeTask`, `failTask`, `finalizeWorkerCancellation`, `reapZombieTasks`); asserts `tasksUpdated == execsUpdated` and explicitly triggers rollback on mismatch.
- [x] **Canonical WRR 10-Cycle Schedule:** Strict reconciliation across all documents: High 50% (cycles 1, 3, 5, 7, 9), Normal 30% (cycles 2, 6, 8), Low 20% (cycles 4, 10).
- [x] **Priority Index Alignment:** 3 distinct partial indexes: `idx_tasks_claimable_high`, `idx_tasks_claimable_normal`, `idx_tasks_claimable_low` matched exactly in DDL and worker queries.
- [x] **DLQ Replay & Monotonic Attempts:** `next_attempt_number` counter on `tasks`; incremented atomically during claim; never reset on replay; zero duplicate key collisions.
- [x] **Cancellation Heartbeat & Push Recovery:** `th.status AS task_status` returned in heartbeat; worker detects `CANCEL_REQUESTED` and interrupts local thread; dedicated listener reconnect loop; `NOTIFY` documented as best-effort push signaling; 10s detection qualified as target under healthy operational conditions.
- [x] **Cancellation Finalization Ownership:** Worker finalization query checks ownership, status, and valid lease; Zombie Reaper exclusively handles expired cancellations.
- [x] **Cancellation vs Completion Linearization:** Linearization point on database row lock; whichever commits first wins; ordinary completion rejected if `CANCEL_REQUESTED` committed.
- [x] **Priority Schema Integrity:** Database CHECK constraint `chk_tasks_priority_mapping` binds string priority to numeric rank.
- [x] **Idempotency Concurrency:** PostgreSQL MVCC row-locking explained under READ COMMITTED; XID blocking; unblocking behavior on commit vs rollback.
- [x] **Dependency Management:** Spring Boot 4.1.2 BOM managed dependencies verified; non-BOM dependencies declared with explicit rationale.
- [x] **Performance Benchmark Qualification:** Measurable benchmark environment, dataset, cache conditions, and target latency/throughput defined.

---

## 7. Explicit List of Remaining Unresolved Technical Risks

1. **Extreme Worker Polling Scaling ($> 100$ nodes):** While the multi-lane partial indexes and adaptive polling mitigate load in v1, high worker node counts will eventually require PostgreSQL `LISTEN / NOTIFY` on task creation to eliminate polling loops entirely.
2. **Historical Execution Log Growth ($> 50\text{M}$ rows):** Deferring partitioning in v1 simplifies foreign keys. Once execution records reach high volume, composite key range partitioning `(id, started_at)` will be required.
3. **Distributed Third-Party Side-Effect Rollback:** Database fencing guarantees state consistency in PostgreSQL, but cannot roll back external HTTP/payment side effects if a worker is cancelled or reclaimed mid-execution. Handlers must pass `taskId` as an external idempotency key.
4. **Springdoc OpenAPI 3.x API Versioning Schema Merging:** Spring Boot 4 native API versioning may merge multi-version endpoints under identical paths into a single `oneOf` schema in Swagger UI unless explicit `GroupedOpenApi` beans are declared.
