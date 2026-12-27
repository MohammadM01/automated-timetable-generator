# High-Level Design (HLD) — iSM Timetables

**Document Status:** `PROPOSED` (Initial Architecture — Not Yet Implemented)  
**Architecture Style:** Modular Monolith with Isolated Scheduling Engine and Persistent Async Jobs

---

## 1. Architectural Objectives

1. **Scheduling correctness first:** Zero hard-constraint violations in any published timetable via CP-SAT solving + independent validation.
2. **Strict multi-tenant safety:** School-level isolation enforced across API, domain, DB, jobs, exports, and audit trails.
3. **Resilience for long-running work:** Persistent PostgreSQL-backed jobs and immutable snapshots prevent lost work, torn inputs, or blocked HTTP threads.
4. **Simplicity for a small team:** Avoid premature microservices, Kafka, Redis, or Kubernetes while keeping clean module seams so heavy scheduling workers can be extracted later.
5. **Commercial & ₹0-dev readiness:** Runs locally in Docker Compose today, supports temporary low-cost demos, and scales cleanly onto dedicated compute when schools onboard.

---

## 2. System Context & External Actors

- **Primary Actor:** **School Principal** using a desktop web browser.
- **System Boundary:** **iSM Timetables** (React SPA + Spring Boot Modular Monolith + PostgreSQL).
- **Future External Systems (Deferred):** Email delivery provider (password resets/notifications), Razorpay (subscription billing), object storage (school logos/archived exports), AI assistance API.

Detailed diagram: [diagrams/system-context.md](diagrams/system-context.md).

---

## 3. Architecture Style: Modular Monolith

All backend domain modules live inside a **single deployable Spring Boot application** communicating via clean Java service interfaces (facades) and Spring application events, backed by one **PostgreSQL** database.

**Why this fits iSM Timetables:**
- Eliminates distributed transactions, network serialization overhead, and multi-service deployment costs.
- Matches a small team operating on a ₹0 development budget.
- Keeps the **Scheduling Domain & Interfaces** framework-independent Java (`Snapshot -> Candidate[]`), isolating the **Java Solver Adapter** and **native OR-Tools runtime** so future extraction to standalone worker containers stays clean when CPU contention justifies it.

---

## 4. Logical Components & Responsibilities

| Component | Layer | Responsibility |
| --- | --- | --- |
| **React + TypeScript SPA** | Presentation | Onboarding, config screens, timetable grid views, candidate comparison, manual edits, triggers exports & print stylesheets. Never connects directly to PostgreSQL. |
| **Spring Security & Web Layer** | Edge / API | AuthN/AuthZ, session/token verification, tenant context resolution from DB membership, rate limiting, Bean Validation, DTO mapping, RFC 9457 error responses. |
| **Domain Modules** | Application / Domain | School, Calendar, Principal/Teacher, Academic Structure, Assignments, Rules, Timetable Management, Audit (see [Domain Boundaries](architecture/domain-boundaries.md)). |
| **Generation Job Coordinator** | Application | Pre-generation validation, immutable snapshot serialization, atomic job persistence, idempotency, concurrency limits, status polling, cancellation requests. |
| **Bounded Background Worker** | Execution (in-process initially) | Claims `QUEUED` jobs with lease fencing, enforces timeouts & heartbeats, invokes solver + validator outside DB transactions, persists results atomically. |
| **OR-Tools CP-SAT Solver** | Pure Scheduling Engine | Builds sparse CP-SAT model from snapshot, runs bounded solve, maps solver status faithfully (`OPTIMAL`, `FEASIBLE`, `INFEASIBLE`, `TIMED_OUT_*`, `SOLVER_ERROR`). |
| **Independent Validator** | Pure Verification | Checks every candidate from scratch against all `CON-H01`–`CON-H20` hard constraints without sharing CP-SAT constraint-building code. |
| **Reporting & Export Module** | Infrastructure / Output | Streamed `.xlsx` generation (Apache POI + formula injection guard), PDF rendering (library TBD per `OQ-019`), print DTOs. |
| **PostgreSQL** | Persistence | System of record: tenant configs, memberships, immutable snapshots, jobs, timetable versions/entries, audit logs. |

---

## 5. Primary HLD User Flow

```mermaid
flowchart TD
    P["School Principal"] --> B["Web Browser"]
    B --> FE["React + TypeScript SPA"]
    FE <-->|"HTTPS REST JSON (Cookie Session + CSRF)"| SEC["Spring Security (AuthN, Session & Tenant Context)"]

    subgraph Monolith["Spring Boot Modular Monolith (Single Deployable Boundary)"]
        SEC --> API["REST Controllers & DTO Validation"]
        API --> APP["Authorized Application Services"]
        APP --> CFG["School Config Modules (School, Calendar, Structure, Teachers, Assignments, Rules)"]
        APP --> TT["Timetable Queries, Edits & Publication"]
        APP --> EXP["Reporting & Export (Excel / PDF / Print DTO)"]
        APP --> VAL_PRE["Pre-Generation Validator"]
        VAL_PRE --> JOB_SVC["Generation Job Service (Snapshot + Enqueue)"]
        WRK["Bounded Background Worker (In-Process)"] --> ADAPTER["Java Solver Adapter (Scheduling Domain Interfaces)"]
        ADAPTER --> SOLVER["OR-Tools CP-SAT Runtime (Native JNI Libraries)"]
        SOLVER --> VAL_IND["Independent Result Validator (Pure Java)"]
        VAL_IND --> CAND_SVC["Candidate Persistence Service"]
        APP --> AUD["Audit Module"]
    end

    CFG <-->|"JPA / SQL (Short TX)"| DB[("PostgreSQL (Domain Data, Config Revisions, Snapshots, Jobs, Versions, Audit)")]
    JOB_SVC -->|"TX1: Immutable Snapshot + QUEUED Job"| DB
    DB -->|"TX2: Claim w/ Lease (FOR UPDATE SKIP LOCKED)"| WRK
    CAND_SVC -->|"TX3: Fence Check + Save Verified Candidates"| DB
    TT <-->|"Atomic Publish / Query (Short TX)"| DB
    EXP -->|"Read-Only Queries"| DB
    AUD -->|"Append-Only Writes"| DB
    EXP -.->|"Streamed XLSX / PDF via API"| API
```

> **Important Flow Rule:** The React SPA **never** communicates directly with PostgreSQL or the solver. Every read (including timetable views), write, generation poll, publication, and export download routes strictly through **Spring Security → Spring Boot API → Authorized Application Services → PostgreSQL**. No external message broker or separate solver service exists initially.

### Numbered End-to-End Walkthrough

1. The principal opens iSM Timetables in a web browser.
2. React loads the SPA shell and checks authentication status.
3. The principal registers a new school or signs in.
4. Spring Security validates credentials (hashed password) and establishes the session.
5. Account and school membership are verified in PostgreSQL (resolving authoritative `schoolId`).
6. The principal lands on the school dashboard.
7. The principal configures school metadata, timezone, working days, daily period counts, and breaks.
8. The principal configures personal teaching limits (0 periods or active teacher profile + free admin blocks).
9. Standards, divisions, subjects (with lesson blocks), teachers, and availability windows are configured.
10. Teaching assignments link teachers, subjects, and class sections; totals reconcile against requirements.
11. The principal clicks **Generate Timetable** (sending an `Idempotency-Key`).
12. Backend verifies tenant authorization and executes pre-generation validation (completeness, block sums, capacities, lock conflicts).
13. On valid input, an **immutable generation snapshot** is captured atomically.
14. A persistent generation job (`QUEUED`) is inserted in the same DB transaction.
15. A bounded background worker claims the job using a lease + fencing token (no long DB transaction held).
16. Google OR-Tools CP-SAT solves the scheduling model under configured time/worker limits.
17. The **independent validator** verifies every hard constraint on each produced solution.
18. Verified candidates and soft-constraint scores are persisted transactionally.
19. The principal polls job status and compares valid alternatives side by side.
20. The principal selects one verified candidate and publishes it atomically (prior published version becomes superseded).
21. The app displays master, class, teacher, and free-teacher timetable views.
22. Styled Excel workbooks, PDF packs, and A3/A4 browser print views become available for download.

**Unsuccessful Paths:**
- Step 12 fails → immediate `422` diagnostic payload pointing to missing assignments, overloaded teachers, or bad block totals (**no job created**).
- Step 16 proves `INFEASIBLE` → job marked `INFEASIBLE` with conflict hints; published timetable untouched.
- Step 16 hits timeout without incumbent → job marked `TIMED_OUT_NO_SOLUTION` (never labeled `INFEASIBLE`).
- Step 17 detects a hard violation → candidate rejected, incident logged, job marked `SOLVER_ERROR`/`FAILED`; never publishable.
- Step 20 encounters version conflict → `409 Conflict`; previous published timetable remains live.

Detailed workflow diagrams live under `docs/diagrams/`.

---

## 6. Module Boundaries & Data Ownership

- **Domain Boundaries:** 12 logical modules grouped into **7 initial code boundaries** (`identity`, `schoolconfig`, `generation`, `scheduler`, `timetable`, `reporting`, `audit`). Full map in [architecture/domain-boundaries.md](architecture/domain-boundaries.md).
- **End-to-End User Flow:** Complete 30-stage walkthrough in [architecture/end-to-end-user-flow.md](architecture/end-to-end-user-flow.md).
- **Identity & Access** owns user accounts, password hashes, sessions, school memberships.
- **School & Academic Calendar** owns school profile, academic years/terms, working days, period slots, breaks.
- **Academic Structure** owns standards, divisions, class sections, subjects, block specs, overrides.
- **Teacher Management** owns teacher profiles (incl. principal linked teacher record), availability matrices, workload limits.
- **Teaching Assignments** owns `(teacher, subject, classSection, allocatedPeriods)` mappings.
- **Scheduling Rules** owns constraint weights, preferences, locked lessons.
- **Generation Jobs** owns immutable input snapshots, job lifecycle rows, leases, retry counts.
- **Scheduling Engine** owns zero database tables (framework-independent Java scheduling domain + Java solver adapter + native OR-Tools CP-SAT runtime + independent pure-Java result validator).
- **Timetable Management** owns timetable versions, candidates, entries, publication pointer.
- **Reporting & Export** owns export formatting (reads committed projections only).
- **Audit** owns append-only security and business event logs.

---

## 7. Communication Patterns & Request Lifecycle

- **Browser ↔ API:** JSON over HTTPS REST (`/api/v1/...`), synchronous for CRUD, views, and pre-validation.
- **Generation Trigger:** Asynchronous `202 Accepted` returning `{ jobId, status: "QUEUED" }`. Client polls `GET /api/v1/generation-jobs/{jobId}` with modest backoff (SSE/WebSockets deferred until justified).
- **Internal Modules:** In-process method calls across explicit public facades; domain events for decoupled side effects (e.g., recording audit logs).
- **Request Lifecycle:** Correlation ID Filter → Rate Limit → Spring Security AuthN → Tenant Membership Resolver → Controller DTO Validation → Transactional Application Service → Response DTO (no JPA entity leaks).

---

## 8. Authentication, Authorization & Security Boundaries

- **Authentication (`OQ-015` Recommended Baseline):** Email + password hashed with Argon2id/bcrypt using **Spring Security server-side sessions** (`HttpOnly`, `Secure` under HTTPS/production, appropriate `SameSite` policy, CSRF protection, session fixation rotation, explicit logout invalidation, configurable expiration, and active membership re-check). Avoids unnecessary JWT rotation complexity for the initial browser SPA.
- **Authorization:** Default-deny Spring Security filter chain. Every endpoint verifies `PRINCIPAL` role **and** DB-backed school membership.
- **Tenant Isolation:** `schoolId` derived strictly from authenticated context — client-supplied `schoolId` ignored or rejected on mismatch (full design in [architecture/multi-tenancy.md](architecture/multi-tenancy.md)). PostgreSQL RLS remains an **unevaluated defense layer** for the Database Design phase (`OQ-016` — not claimed implemented).
- **Upload / Export Security:** Strict MIME/magic-byte validation on logos and future `.xlsx` imports, zip-bomb decompression guards, and CSV/Excel formula-injection neutralization (`BR-017`).
- **Rate Limiting:** Protect auth endpoints (brute-force), generation trigger (CPU abuse), and export endpoints (memory abuse).

---

## 9. Asynchronous Generation Job Architecture

### Separated Execution State vs. Solver Outcome

Separating **job execution lifecycle** (`status`) from **scheduling outcome** (`outcome`) prevents conflating infrastructure failures with mathematical infeasibility:

- **Execution Lifecycle States:** `QUEUED` → `RUNNING` → (`SUCCEEDED` | `FAILED` | `CANCELLED`), with `CANCEL_REQUESTED` as cooperative transition while `RUNNING`.
- **Outcome Classification (populated on completion/failure):**
  - `OPTIMAL` — Proven optimal feasible solution(s), independently validated.
  - `FEASIBLE` — Valid solution(s) found, optimality not proven (no timeout issue).
  - `TIMED_OUT_WITH_INCUMBENT` — Budget elapsed; valid verified incumbent returned.
  - `TIMED_OUT_NO_SOLUTION` — Budget elapsed; zero valid solutions (NOT proof of infeasibility).
  - `INFEASIBLE` — Solver proved no valid assignment exists for the snapshot.
  - `INVALID_INPUT` — Rejected before/at solver boundary.
  - `SOLVER_ERROR` — Model construction error or validator rejection.
  - `EXECUTION_FAILURE` — Unexpected crash/OOM/exhausted retries.
  - `USER_CANCELLED` — Stopped cooperatively after `CANCEL_REQUESTED`.

*(For compact UI summaries, badges may display `QUEUED`, `RUNNING`, `SUCCEEDED`, `INFEASIBLE`, `TIMED_OUT`, `FAILED`, `CANCEL_REQUESTED`, `CANCELLED` directly mapped from `(status, outcome)`.)*

### Job Status / Outcome Compatibility Matrix (`BR-022`)

Only the combinations below are legal in PostgreSQL (`generation_jobs`). **Impossible combinations** (e.g., `CANCELLED` with a publishable candidate, or `SUCCEEDED` with `INFEASIBLE`) must be rejected by domain rules and DB `CHECK` constraints. *(Pre-validation rejections return `422` immediately and **never** create a job row.)*

| Scenario | `status` | `outcome` | `failureReason` | Candidate Present? | Retry Eligible? | Publish Eligible? |
| --- | --- | --- | --- | --- | --- | --- |
| Queued | `QUEUED` | `null` | `null` | No | N/A | No |
| Running | `RUNNING` | `null` | `null` | No | N/A | No |
| Cancellation requested | `CANCEL_REQUESTED` | `null` | `null` | No | N/A | No |
| Cancelled (pre-claim or stopped) | `CANCELLED` | `USER_CANCELLED` | `null` | **No** | No | **No** |
| Successful feasible | `SUCCEEDED` | `FEASIBLE` | `null` | Yes (verified) | No | Yes *(if current rev)* |
| Successful optimal | `SUCCEEDED` | `OPTIMAL` | `null` | Yes (verified) | No | Yes *(if current rev)* |
| Timed out w/ valid incumbent | `SUCCEEDED` | `TIMED_OUT_WITH_INCUMBENT` | `TIME_LIMIT_REACHED` | Yes (verified) | No | Yes *(if current rev)* |
| Timed out w/o candidate | `FAILED` | `TIMED_OUT_NO_SOLUTION` | `TIME_LIMIT_REACHED` | No | No *(user adjusts budget)* | No |
| Proven infeasible | `FAILED` | `INFEASIBLE` | `UNSAT_PROVEN` | No | **No** | No |
| Invalid solver model (`MODEL_INVALID`) | `FAILED` | `SOLVER_ERROR` | `MODEL_INVALID` | No | **No** *(code bug)* | No |
| Independent validator failure | `FAILED` | `SOLVER_ERROR` | `INDEPENDENT_VALIDATION_FAILED` | **No** *(discarded)* | **No** *(code bug)* | **No** |
| Infrastructure failure (DB/IO/crash) | `FAILED` | `EXECUTION_FAILURE` | `INFRA_ERROR` | No | Only before `max_attempts` | No |
| Worker interruption / OOM | `QUEUED` *(retry)* or `FAILED` | `null` *(retry)* or `EXECUTION_FAILURE` | `WORKER_INTERRUPTED` | No | Yes *(if `attempt_no < max`)* | No |
| Lease expiry detected by sweeper | `QUEUED` *(retry)* or `FAILED` | `null` *(retry)* or `EXECUTION_FAILURE` | `LEASE_EXPIRED` | No | Yes *(if `attempt_no < max`)* | No |
| Stale worker late completion | *Ignored* | *Unchanged* | *Unchanged (log only)* | **No** *(discarded)* | N/A | **No** |

**Timeout Attribution:** Raw CP-SAT status (`FEASIBLE` or `UNKNOWN`) does not explain *why* search halted. The worker compares monotonic elapsed time (`System.nanoTime()`) against `budgetNanos` and inspects the cooperative cancel flag to assign `stopReason ∈ {NATURAL_COMPLETION, TIME_LIMIT_REACHED, CANCEL_SIGNALLED, ERROR}` before mapping final `(status, outcome)`.

**Two Distinct Concurrency Controls (`OQ-010`):**
1. **Application-level worker concurrency:** max jobs claimed concurrently (`1` per school, `1` active per dev instance; configurable global limit in prod).
2. **CP-SAT internal parallelism (`num_search_workers`):** solver threads spawned *inside* one job. Keeping both independently bounded prevents CPU/off-heap RAM oversubscription.

**Failure / Race Handling:**
- **Cancellation race:** Deterministic conditional `UPDATE` checking current `status` and fencing token decides a single winner (`SUCCEEDED` or `CANCELLED`).
- **Failed final persistence (`TX3`):** If `TX3` rolls back transiently, the worker retries the short persistence TX (still holding valid unexpired lease); if lease expires first, the sweeper re-queues or fails the job safely.
- **Duplicate requests:** `UNIQUE (school_id, idempotency_key)` returns existing job; distinct keys while `1` active job already runs for that school return `409 Conflict`.

### Reliability Mechanisms

| Mechanism | Purpose | Initial (V1.0) vs. Later |
| --- | --- | --- |
| Atomic job + snapshot TX | Prevents orphaned jobs or mismatched config | **V1.0 Required** |
| Idempotency key (`UNIQUE (school_id, idempotency_key)`) | Deduplicates double-clicks / network retries | **V1.0 Required** |
| Global & per-tenant concurrency caps | Protects CPU & prevents starvation (`1`/school, `1`/dev instance) | **V1.0 Required** |
| DB-based claiming (`FOR UPDATE SKIP LOCKED`) | Safe multi-worker claiming without Redis/Kafka | **V1.0 Required** |
| Lease expiry + `lease_owner` / `attempt_no` fencing | Prevents resurrected stale workers from overwriting newer state | **V1.0 Required** |
| Periodic heartbeat timestamp | Detects hung solver processes during long runs | **V1.0 Recommended** |
| Bounded retries | Retries transient infrastructure crashes only (never `INFEASIBLE`/`SOLVER_ERROR`) | **V1.0 Required** (e.g., max 2 attempts) |
| Cooperative cancellation | Sets `CANCEL_REQUESTED`; solver callback polls & stops gracefully | **V1.0 Required** |
| Fair weighted scheduling across tenants | Prevents large schools monopolizing multi-node pools | **Later** (SaaS scale) |

**Critical Rule:** **Never hold a database transaction open while CP-SAT executes.** Transaction 1 enqueues; Transaction 2 claims & releases the connection; CP-SAT + validator run in memory; Transaction 3 verifies the fencing token (`attempt_no` + `lease_owner`) and commits atomically.

---

## 10. Configuration Revisions, Historical Data, Stale Candidates & Publication

### Scheduling-Relevant vs. Cosmetic Changes (`BR-018`)
- **Scheduling-Relevant Changes** (bump `schedulingConfigRevision`): calendar working days, period counts/breaks, teacher availability/caps/principal teaching limits, standards/divisions/overrides, subject weekly totals/blocks/slot preferences, teaching assignments, locked lessons, rule weights/policies.
- **Cosmetic Metadata Changes** (do **NOT** bump `schedulingConfigRevision`): school contact address, UI notes, logo update, non-scheduling descriptions.

### Stale Candidate & Publication Policy (`BR-019`, `BR-020`, `BR-021`)
A simple warning is **not** sufficient for publication safety:
1. Every candidate references its original immutable `generation_snapshot` (recording `sourceConfigRevision`).
2. Every scheduling-relevant edit increments the school's `schedulingConfigRevision` atomically.
3. Comparing `candidate.validatedConfigRevision` against live `schedulingConfigRevision` determines staleness.
4. A stale candidate remains **inspectable and exportable as a marked draft**, never silently deleted.
5. **Publication is hard-blocked (`409 STALE_CANDIDATE`)** whenever `validatedConfigRevision != current.schedulingConfigRevision`.
6. The principal may either **regenerate** a fresh candidate or explicitly request **revalidation** against current configuration.
7. Successful revalidation runs the independent validator against the current rules and writes an **auditable validation record** updating `validatedConfigRevision` (if any hard rule fails, publication remains blocked with exact violation diagnostics).
8. Inside the publish transaction, PostgreSQL verifies **atomically**: (a) candidate passed validation, (b) `validatedConfigRevision == current.schedulingConfigRevision`, (c) publication pointer `@Version` matches, and (d) no overlapping effective date range exists (`BR-013`).
9. Concurrent scheduling-relevant edits during publish cause immediate rollback (`409`).
10. Any failed publication leaves the **prior published timetable intact and active**.

### Historical Data & Frozen Labels
- **Published timetable versions** freeze historical teacher names, subject names/codes, class labels, and display attributes (`BR-021`, `OQ-014`). Renaming a teacher today never silently rewrites last term's PDF/Excel export.
- Deactivating a teacher/class/subject uses soft deactivation (`BR-014`) preserving historical references.
- **Effective-date publication scopes (`OQ-008`):** Support immediate publication and non-overlapping future effective dates scoped by `(school, academicPeriod, timetableScope)`.
- **Optimistic Locking:** `@Version` columns protect configuration aggregates, manual draft edits, and publication pointers from lost updates.
- **Reproducibility Caveat:** Storing input snapshots, solver version, seed, time budget, and worker count maximizes auditability, **but** multi-threaded CP-SAT solving does not guarantee bit-identical output across different CPU counts, OS platforms, or library versions.
- **Caching:** Initially unnecessary beyond HTTP cache headers for static SPA assets and browser-side TanStack Query caching. Do not introduce Redis until measured read bottlenecks justify cache invalidation complexity.

---

## 11. Failure Recovery, Observability & Resource Management

- **Worker Crash Recovery:** A lightweight scheduled sweeper queries `RUNNING` jobs whose `lease_expires_at < NOW()` (using PostgreSQL's clock to avoid host skew). If `attempt_no < max_attempts`, job returns to `QUEUED` with incremented attempt; otherwise marked `FAILED` (`EXECUTION_FAILURE`).
- **Stale Worker Protection:** When a delayed worker tries to write results, `UPDATE ... WHERE id = ? AND status = 'RUNNING' AND attempt_no = ? AND lease_owner = ?` affects `0` rows → discarded safely.
- **Observability:**
  - Structured JSON logs with `requestId`, `jobId`, non-PII `schoolId` UUID, `outcome`, `durationMs`.
  - Spring Boot Actuator (`/actuator/health/liveness`, `/actuator/health/readiness`).
  - Micrometer metrics: job queue depth, solve duration histogram, outcomes counter, validator failure counter, HTTP latency.
- **Resource Bounds:** Bounded solver thread pool, configurable `max_time_in_seconds`, bounded `num_search_workers`, streamed Excel exports (`SXSSF`), upload size limits, HikariCP pool sized cleanly for short transactions.

---

## 12. Deployment Topology & Future Evolution

### Initial Local Development Topology (₹0)
- Docker Compose runs PostgreSQL (and optionally containerized backend build for OR-Tools `glibc` testing).
- Vite dev server runs React locally (proxying `/api` to Spring Boot on `8080`).

### Temporary Public Demo Topology (₹0, No Credit Card)
- **Frontend:** Cloudflare Pages (static React build, unlimited bandwidth, no card).
- **Backend:** Render Free Docker Web Service (`512 MB` RAM, ~`0.1` vCPU, sleeps after 15 min idle; **demo-only**, tightly capped JVM + solver threads).
- **Database:** Neon Free Postgres (no 30-day expiry, scales to zero; HikariCP configured for wake-up retries).

### Future Production SaaS Topology (Paid Infrastructure When Justified)
- Load-balanced stateless Spring Boot API container(s).
- **Extracted dedicated Scheduling Worker container(s)** with multi-core CPUs and 2–4+ GB RAM polling the exact same PostgreSQL job table (`FOR UPDATE SKIP LOCKED`) — zero message broker needed initially.
- Managed PostgreSQL with automated backups, point-in-time recovery, and read replicas if needed.
- Object storage for logos/exported archives, transactional email provider, and Razorpay billing integration behind an isolated billing module.

---

## 13. Major Trade-Offs & Known Limitations

| Decision | Benefit | Trade-Off / Limitation |
| --- | --- | --- |
| Modular Monolith over Microservices | Fast dev, ACID transactions, zero distributed ops | API and solver share RAM/CPU until workers are extracted. |
| PostgreSQL job table over Redis/RabbitMQ/Kafka | Fewer moving parts, zero extra cost, transactional enqueue | Polling overhead (negligible at low-to-medium job rates); revisit at high throughput. |
| Shared-schema multi-tenancy | Lowest cost, simple migrations | Stronger discipline required to prevent cross-tenant bugs (mitigate with tests + optional RLS). |
| Immutable JSON snapshot per job | Zero torn reads, full audit trail | Modest storage growth (`~175 KB` raw per job; compress + retain by policy). |
| Independent validator duplicating rules | Catches modeling bugs & guarantees zero invalid publishes | Extra maintenance whenever a new hard constraint is added. |
| ₹0 demo hosting constraints | Keeps dev cost ₹0 | Free compute tiers (`512 MB`, `0.1` vCPU) cannot showcase production solver speed. |

---

## 14. Outstanding Decisions

Key decisions tracked in [01-requirements.md — Open Questions](01-requirements.md#8-open-questions): `OQ-001` (exact vs. capacity teacher periods), `OQ-010`–`OQ-013` (concurrency/time budgets/scoring/diversity), `OQ-015` (session vs. JWT), `OQ-016` (PostgreSQL RLS), `OQ-019` (PDF library), `OQ-020` (production hosting trigger).

---

## Related Documentation

- [Domain Boundaries](architecture/domain-boundaries.md)
- [Scheduling Engine Architecture](architecture/scheduling-engine.md)
- [Multi-Tenancy Architecture](architecture/multi-tenancy.md)
- [ADRs](adr/README.md)
- [System Context Diagram](diagrams/system-context.md) | [HLD Diagram](diagrams/high-level-architecture.md) | [Generation Flow](diagrams/timetable-generation-flow.md) | [Job Lifecycle](diagrams/generation-job-lifecycle.md)
