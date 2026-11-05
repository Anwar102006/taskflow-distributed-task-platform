# TaskFlow: Distributed Task Processing & Automation Platform
## Master Architecture & Engineering Specification Index — Revision 1.4.5

**System Title:** TaskFlow  
**Role:** Principal Backend Engineer & Distributed Systems Architect  
**Specification Version:** 1.4.5 (Final Cancellation and Documentation Consistency Audit)  
**Status:** Architecture Revision 1.4.5 Validated  
**Date:** November 2026  

---

## 1. Document Suite Navigation

All architectural specifications are modularized under the [`docs/`](.) directory:

| # | Architecture Document | Core Topics Covered (Revision 1.4.5 Updates) |
| :---: | :--- | :--- |
| **1** | [**`PRD.md`**](PRD.md) | **Product Requirements Document (PRD)**<br/>• Problem statement & executive summary<br/>• Rigorous three-phase delivery semantics & execution model<br/>• At-least-once execution attempts strictly for accepted, valid, non-cancelled eligible tasks<br/>• Harmonized 5-item liveness assumptions with accurate durability (`fsync = on`, `synchronous_commit = on`)<br/>• Qualified push notification & heartbeat cancellation recovery under healthy conditions<br/>• 7 formal task states (`FAILED` as execution status)<br/>• Execution history mutability clarified (mutable in `RUNNING`, frozen post-terminal)<br/>• Spring Boot 4.1.2 and Java 21 LTS technology baseline |
| **2** | [**`ARCHITECTURE.md`**](ARCHITECTURE.md) | **High-Level Architecture & Component Design**<br/>• Modular monolith with dual runtime profiles (`api` vs `worker`)<br/>• 6-Layer Clean Architecture & unidirectional dependency direction<br/>• Cross-process cancellation via PostgreSQL `LISTEN / NOTIFY` backed by heartbeat polling<br/>• Monotonic lifetime attempt numbering and batch claim sequence diagrams<br/>• Transactional atomicity coordination and reaper execution ownership in Worker Layer |
| **3** | [**`DATABASE_DESIGN.md`**](DATABASE_DESIGN.md) | **Database Entity Proposal & Relational Schema**<br/>• Entity-Relationship Diagram (ERD)<br/>• PostgreSQL 16 DDL for `tasks`, `task_executions`, `task_artifacts`, etc.<br/>• Monotonic `next_attempt_number` counter preventing DLQ replay collision<br/>• CHECK constraint `chk_tasks_priority_mapping` binding string to rank<br/>• Reconciled partial indexes: `idx_tasks_claimable_high`, `_normal`, `_low`<br/>• Sub-5ms figures qualified as benchmark targets referencing testing suite |
| **4** | [**`STATE_MACHINE_AND_LIFECYCLE.md`**](STATE_MACHINE_AND_LIFECYCLE.md) | **State Machine & Worker Execution Lifecycle**<br/>• 7-state FSM (`PENDING`, `RUNNING`, `RETRY_WAIT`, `COMPLETED`, `DEAD_LETTER`, `CANCEL_REQUESTED`, `CANCELLED`)<br/>• Complete Java transactional pseudocode (`TaskCoordinationService`, Section 3) for all 6 operations<br/>• Strengthened Zombie Reaper execution ownership (`te.task_id = rt.id`, `te.status = 'RUNNING'`, `te.fencing_token = rt.old_fencing_token`) with cleaned SQL<br/>• Dual-table row count verification and rollback behavior on mismatch<br/>• Lane-specific batch claim SQL making partial indexes eligible for cost-based planner consideration<br/>• Fenced heartbeat returning `task_status` with lease expiry enforcement<br/>• Delineated best-effort `NOTIFY` from persisted database state; 10s detection target under healthy conditions<br/>• Deterministic linearization point for completion vs cancellation races |
| **5** | [**`DISTRIBUTED_CONCURRENCY_AND_RESILIENCE.md`**](DISTRIBUTED_CONCURRENCY_AND_RESILIENCE.md) | **Concurrency Control, Resilience & Concurrency Governance**<br/>• Canonical 10-cycle WRR priority polling schedule (50% High: 1,3,5,7,9; 30% Normal: 2,6,8; 20% Low: 4,10)<br/>• Complete work-conserving fallback matrix (H->N->L; N->H->L; L->H->N) with 4 local fallback conditions clearly separated from cluster-wide liveness<br/>• Harmonized 5-item operational liveness assumptions with accurate durability (`fsync = on`, `synchronous_commit = on`)<br/>• Rigorous schedule mathematics: two LOW opportunities per ten cycles, gaps of 6 and 4 cycles<br/>• Local uncoordinated counter progression, capacity blocking, and explicit liveness assumptions<br/>• Canonical partial index eligibility & CBO verification phrasing<br/>• Multi-table update atomicity enforcement across all 6 dual-table coordination operations |
| **6** | [**`SECURITY_AND_STORAGE.md`**](SECURITY_AND_STORAGE.md) | **Security Architecture & S3 Artifact Storage**<br/>• STRIDE threat analysis & mitigations<br/>• Structured API keys (`tf_live_*`) with 256 bits entropy, random salts & SHA-256<br/>• Constant-time verification (`MessageDigest.isEqual`)<br/>• Secure one-time console admin bootstrapping; zero hardcoded secrets<br/>• AWS S3 / MinIO integration & Pre-Signed URL download flow |
| **7** | [**`DEPLOYMENT_AND_TESTING.md`**](DEPLOYMENT_AND_TESTING.md) | **Deployment Architecture, Baseline & Testing Strategy**<br/>• Spring Boot 4.1.2 BOM managed dependencies verified; non-BOM dependencies declared<br/>• Realistic performance benchmark qualification (environment, dataset, cache conditions, p50/p95/p99 targets)<br/>• Empirical index selection verification via `EXPLAIN (ANALYZE, BUFFERS)`<br/>• Mandatory 9-scenario concurrency and chaos test matrix with Testcontainers<br/>• Multi-stage Dockerfile (non-root UID 10001, Generational ZGC, Alpine JRE) |
| **8** | [**`ROADMAP_RISKS_AND_ADRS.md`**](ROADMAP_RISKS_AND_ADRS.md) | **Architectural Decisions, Risks, Change Log & Roadmap**<br/>• Revision 1.4.5 Change Log & Blocker-Resolution Matrix<br/>• 11 Architectural Decision Records (ADR-001 to ADR-011) with qualified ADR-002 cancellation & ADR-005/006 wording<br/>• Risk analysis & mitigation matrix (RSK-01 to RSK-08) with benchmark targets<br/>• 7-Phase implementation roadmap & measurable Definition of Done (DoD)<br/>• Architecture validation checklist & explicit list of remaining technical risks |

---

## 2. Requirement Cross-Reference Matrix (Revision 1.4.5)

| Requirement | Primary Document | Specific Section |
| :--- | :--- | :--- |
| **1. Product Requirements Document** | [`PRD.md`](PRD.md) | Sections 1 & 2 |
| **2. Functional Requirements** | [`PRD.md`](PRD.md) | Section 4 (FR-1 through FR-18) |
| **3. Non-Functional Requirements** | [`PRD.md`](PRD.md) | Section 5 (NFR-1 through NFR-6) |
| **4. High-Level Architecture** | [`ARCHITECTURE.md`](ARCHITECTURE.md) | Section 1 (Modular Monolith Topology) |
| **5. Detailed Component Responsibilities** | [`ARCHITECTURE.md`](ARCHITECTURE.md) | Section 2 (6-Layer Architecture) |
| **6. Database Entity Proposal** | [`DATABASE_DESIGN.md`](DATABASE_DESIGN.md) | Sections 2 & 3 (ERD & DDL) |
| **7. Task Lifecycle State Machine** | [`STATE_MACHINE_AND_LIFECYCLE.md`](STATE_MACHINE_AND_LIFECYCLE.md) | Section 1 (7-State FSM Matrix) |
| **8. Worker Execution Lifecycle & Fencing** | [`STATE_MACHINE_AND_LIFECYCLE.md`](STATE_MACHINE_AND_LIFECYCLE.md) | Sections 3 & 4 (Batch Claim, Leases, Fencing) |
| **9. Complete Transactional Atomicity (6 Ops)** | [`STATE_MACHINE_AND_LIFECYCLE.md`](STATE_MACHINE_AND_LIFECYCLE.md) | Section 3 (`TaskCoordinationService` Implementation) |
| **10. Cross-Process Cancellation & Linearization** | [`STATE_MACHINE_AND_LIFECYCLE.md`](STATE_MACHINE_AND_LIFECYCLE.md) | Sections 2, 4, & 5 (LISTEN/NOTIFY & Races) |
| **11. Retry & Failure-Handling Strategy** | [`STATE_MACHINE_AND_LIFECYCLE.md`](STATE_MACHINE_AND_LIFECYCLE.md) | Section 4.4 (Atomic Fenced Failure) |
| **12. Concurrency-Control & 10-Cycle WRR** | [`DISTRIBUTED_CONCURRENCY_AND_RESILIENCE.md`](DISTRIBUTED_CONCURRENCY_AND_RESILIENCE.md) | Section 1 (10-Cycle WRR Polling, Complete Fallback) |
| **13. Idempotency Concurrency & MVCC** | [`DISTRIBUTED_CONCURRENCY_AND_RESILIENCE.md`](DISTRIBUTED_CONCURRENCY_AND_RESILIENCE.md) | Section 2 (Atomic TX & Row Locking) |
| **14. Atomic Multi-Table Update Pattern** | [`DISTRIBUTED_CONCURRENCY_AND_RESILIENCE.md`](DISTRIBUTED_CONCURRENCY_AND_RESILIENCE.md) | Section 3 (Verification Invariants across 6 Ops) |
| **15. Security Architecture** | [`SECURITY_AND_STORAGE.md`](SECURITY_AND_STORAGE.md) | Sections 1, 2, & 3 (Salted SHA-256, RBAC) |
| **16. Technology Baseline (Spring Boot 4.1.2)** | [`DEPLOYMENT_AND_TESTING.md`](DEPLOYMENT_AND_TESTING.md) | Section 1 (Dependency Matrix) |
| **17. Performance Benchmark Qualification** | [`DEPLOYMENT_AND_TESTING.md`](DEPLOYMENT_AND_TESTING.md) | Section 2 (Empirical Environment & Targets) |
| **18. Project Folder Structure** | [`ARCHITECTURE.md`](ARCHITECTURE.md) | Section 4 (Standardized Directory Tree) |
| **19. Phase-Wise Implementation Roadmap** | [`ROADMAP_RISKS_AND_ADRS.md`](ROADMAP_RISKS_AND_ADRS.md) | Section 4 (Phases 1 through 7) |
| **20. Architectural Risks and Trade-offs** | [`ROADMAP_RISKS_AND_ADRS.md`](ROADMAP_RISKS_AND_ADRS.md) | Section 3 (Risk Matrix RSK-01 to RSK-08) |
| **21. Definition of Done for Each Phase** | [`ROADMAP_RISKS_AND_ADRS.md`](ROADMAP_RISKS_AND_ADRS.md) | Section 5 (Measurable Quality Gates) |
| **Revision 1.4.5 Blocker Resolution Matrix** | [`ROADMAP_RISKS_AND_ADRS.md`](ROADMAP_RISKS_AND_ADRS.md) | Section 1 (Blocker-Resolution Matrix) |
| **Architectural Decision Records (ADRs)** | [`ROADMAP_RISKS_AND_ADRS.md`](ROADMAP_RISKS_AND_ADRS.md) | Section 2 (ADR-001 through ADR-011) |
| **Remaining Unresolved Technical Risks** | [`ROADMAP_RISKS_AND_ADRS.md`](ROADMAP_RISKS_AND_ADRS.md) | Section 7 |
