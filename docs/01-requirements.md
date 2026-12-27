# Requirements Specification — iSM Timetables

**Document Status:** `PROPOSED` (Refined in Phase 2.1 — Pending Principal Architect and Project Owner Review)  
**Identifier Convention:**
- `FR-xxx` — Functional Requirement (`72` total)
- `NFR-xxx` — Non-Functional Requirement (`20` total)
- `BR-xxx` — Business Rule (`23` total)
- `CON-xxx` — Scheduling Constraint Catalog Entry (`20` Hard, `10` Soft)
- `AC-xxx` — Acceptance Criterion in Given/When/Then format (`40` Initial-Release ACs; deferred requirements tracked with explicit planned validation scope)
- `EC-xxx` — Edge Case (`15` total)
- `OQ-xxx` — Open Question / Decision Register (`20` total — recommended design baselines separated from unresolved owner/legal decisions)

**Priority Scale (MoSCoW):** `Must` | `Should` | `Could` | `Won't (V1)`  
**Release Scope:** `Initial` (V1.0) | `Advanced` (V1.1–V1.3) | `Future` (V2.0+)

---

## 1. Functional Requirements

### 1.1 School and Tenant Management

| ID | Requirement | Priority | Scope |
| --- | --- | --- | --- |
| `FR-001` | Register a new school tenant together with its initial School Principal account in a single atomic onboarding transaction. | Must | Initial |
| `FR-002` | Authenticate users via email and password using strong adaptive password hashing; support explicit logout and server-side session invalidation. | Must | Initial |
| `FR-003` | Support secure principal account recovery (password reset flow with expiring single-use tokens; email provider selection deferred per `OQ-017`). | Should | Initial |
| `FR-004` | Manage school profile metadata (official name, address, contact details, configurable timezone, school logo upload with file validation). | Must | Initial |
| `FR-005` | Enforce strict tenant isolation so authenticated principals can only read or modify resources belonging to their authorized school. | Must | Initial |
| `FR-006` | Create, activate, archive, and configure Academic Years and optional Academic Terms per school. | Must | Initial |
| `FR-007` | Support academic year rollover by copying school structure (standards, divisions, subjects, teachers) into a new draft academic year without mutating historical records. | Should | Advanced |
| `FR-008` | Configure working days per week and **variable period counts per day** (e.g., 8 periods Mon–Fri, 5 periods Saturday). | Must | Initial |
| `FR-009` | Configure exact start/end times for each daily period, plus non-instructional slots (Assembly, Recess, Lunch Breaks). | Must | Initial |
| `FR-010` | Configure school holidays and special working days on the academic calendar. | Should | Advanced |
| `FR-011` | Support multiple school shifts (e.g., Morning and Afternoon shifts) with independent bell schedules. | Won't (V1) | Future |

### 1.2 Principal Configuration

| ID | Requirement | Priority | Scope |
| --- | --- | --- | --- |
| `FR-012` | Capture principal teaching preferences during early school onboarding, treating administrative account ownership independently from teaching duties. | Must | Initial |
| `FR-013` | Allow the principal to teach **zero** periods per week or participate in the unified Teacher scheduling model via an optional linked Teacher record. | Must | Initial |
| `FR-014` | Configure principal weekly teaching limits (optional exact weekly target, optional preferred weekly target, maximum weekly cap, maximum daily cap, maximum consecutive periods). | Must | Initial |
| `FR-015` | Configure principal eligible subjects, assigned classes, unavailable days/periods, preferred teaching periods, and guaranteed administrative free time blocks. | Must | Initial |
| `FR-016` | Allow principal configuration updates at any time without mutating already-created generation snapshots or historical published timetables. | Must | Initial |

### 1.3 Standards and Divisions

| ID | Requirement | Priority | Scope |
| --- | --- | --- | --- |
| `FR-017` | Create, reorder, rename, and safely deactivate dynamic Standards (no hardcoded grade list or count). | Must | Initial |
| `FR-018` | Create dynamic Divisions per standard with automatic naming patterns (e.g., `G1`, `G2`, `A`, `B`) or custom class section names (e.g., `V-G1`). | Must | Initial |
| `FR-019` | Record optional student capacity and assigned homeroom per class section. | Should | Initial |
| `FR-020` | Define default subject requirements at the Standard level so all divisions inherit them automatically (e.g., `V-G1`, `V-G2`, `V-G3` inherit Standard V defaults). | Must | Initial |
| `FR-021` | Allow explicit **complete** Division-level override rows for class-subject requirements or class-specific unavailability without silently altering sibling divisions or losing overrides when Standard defaults change. | Should | Initial |
| `FR-022` | Configure class-specific unavailable/blocked periods (e.g., weekly club or sports hour). | Must | Initial |
| `FR-023` | Deactivate unused standards or divisions safely while preserving references from historical published timetables. | Must | Initial |

### 1.4 Subject Management

| ID | Requirement | Priority | Scope |
| --- | --- | --- | --- |
| `FR-024` | Create, edit, and safely deactivate Subjects with name, unique-per-school code, display color, and optional category (core, practical, elective, co-curricular). | Must | Initial |
| `FR-025` | Configure weekly period requirement, daily maximum periods per class, and minimum distinct days per week for each standard-subject (or complete division override). | Must | Initial |
| `FR-026` | Define explicit **lesson block requirements** (e.g., `7 total = 2 double + 3 single`, or `3 double + 1 single`, or `1 double + 5 single`), rejecting any configuration whose block sum does not equal the total weekly requirement without auto-rounding. | Must | Initial |
| `FR-027` | Support triple-period consecutive lesson blocks as an extensible block duration configuration. | Could | Advanced |
| `FR-028` | Configure preferred and restricted time slots per subject (e.g., difficult subjects preferred in morning periods, practicals restricted to lab hours). | Should | Initial |
| `FR-029` | Associate subjects with required room types/specialized laboratories (e.g., Physics Lab, Computer Lab). | Should | Advanced |

### 1.5 Teacher Management

| ID | Requirement | Priority | Scope |
| --- | --- | --- | --- |
| `FR-030` | Create, edit, and safely deactivate Teacher records identified by an immutable internal unique ID (allowing duplicate display names safely). | Must | Initial |
| `FR-031` | Classify employment type (`FULL_TIME`, `PART_TIME`, `VISITING`) and configure eligible subjects and applicable standards. | Must | Initial |
| `FR-032` | Configure daily max workload, weekly max workload, optional exact weekly target, optional preferred weekly target, minimum free periods, and max consecutive teaching periods. | Must | Initial |
| `FR-033` | Configure per-teacher availability matrix (allowed, unavailable/time-off, and preferred time slots). | Must | Initial |
| `FR-034` | Assign optional Class Teacher (homeroom owner) designation per class section. | Should | Initial |
| `FR-035` | Flag substitution eligibility and view per-teacher workload analytics (assigned vs. capacity vs. free periods). | Should | Advanced |

### 1.6 Teaching Assignments

| ID | Requirement | Priority | Scope |
| --- | --- | --- | --- |
| `FR-036` | Create and manage Teaching Assignments linking `(school, academicYear, teacher, subject, classSection, allocatedWeeklyPeriods)`. | Must | Initial |
| `FR-037` | Support one teacher teaching multiple subjects, multiple standards, and multiple divisions, and different teachers teaching the same subject in different divisions. | Must | Initial |
| `FR-038` | Reconcile assignment coverage per class-subject (highlighting missing/unassigned or over-assigned periods) and per teacher (highlighting capacity overloads). | Must | Initial |
| `FR-039` | Support shared teaching assignments and team teaching (multiple teachers assigned simultaneously to one lesson). | Won't (V1) | Future |

### 1.7 Generation and Validation

| ID | Requirement | Priority | Scope |
| --- | --- | --- | --- |
| `FR-040` | Execute pre-generation validation verifying configuration completeness, assignment reconciliation, block sums, teacher/class capacity bounds, unused-slot policies, and locked-lesson conflicts. | Must | Initial |
| `FR-041` | Provide structured feasibility diagnostics pointing to the offending class, teacher, subject, or rule before running the solver. | Must | Initial |
| `FR-042` | Capture an **immutable generation input snapshot** (tagged with current `schedulingConfigRevision`) and persist a **generation job** atomically prior to asynchronous execution. | Must | Initial |
| `FR-043` | Support idempotency keys on generation requests and reject or deduplicate conflicting duplicate submissions cleanly. | Must | Initial |
| `FR-044` | Execute scheduling asynchronously on bounded worker threads with configurable time limits, cancellation support, lease fencing, and controlled retries only for transient infrastructure faults. | Must | Initial |
| `FR-045` | Expose generation job execution `status` (`QUEUED`, `RUNNING`, `CANCEL_REQUESTED`, `SUCCEEDED`, `FAILED`, `CANCELLED`) separately from `outcome` (`OPTIMAL`, `FEASIBLE`, `TIMED_OUT_WITH_INCUMBENT`, `TIMED_OUT_NO_SOLUTION`, `INFEASIBLE`, `INVALID_INPUT`, `SOLVER_ERROR`, `EXECUTION_FAILURE`, `USER_CANCELLED`), enforcing strict state/outcome consistency. | Must | Initial |
| `FR-046` | Support requesting multiple valid timetable alternatives (using meaningful class-subject-teacher placement differences) and compute transparent weighted soft-constraint penalty scores. | Should | Initial |
| `FR-047` | Run an **independent deterministic validator** on every solver output before storing it as a verified candidate, and support explicit **revalidation** of stale candidates against the current configuration revision. | Must | Initial |
| `FR-048` | Display side-by-side candidate comparison and enforce **stale-candidate publication blocking**: candidates must match the current `schedulingConfigRevision` (via regeneration or auditable revalidation) before atomic publication. | Must | Initial |
| `FR-049` | Maintain immutable timetable version history (drafts, published, superseded) with frozen historical display labels, support immediate or non-conflicting future effective-date publication scopes, and support safe audit-logged rollback. | Must | Initial |
| `FR-050` | Support partial/minimum-change regeneration preserving locked lessons and minimizing perturbations relative to a base timetable. | Should | Advanced |

### 1.8 Timetable Management & Views

| ID | Requirement | Priority | Scope |
| --- | --- | --- | --- |
| `FR-051` | Render spreadsheet-style grids with sticky headers and subject/teacher color coding for: master school view, individual class, combined classes, individual teacher, combined teachers, and free-teachers view. | Must | Initial |
| `FR-052` | Render room timetable view showing room occupancy and unscheduled availability. | Should | Advanced |
| `FR-053` | Support filtering and searching timetable views by standard, division, teacher, subject, and day. | Must | Initial |
| `FR-054` | Support manual lecture swaps and edits (drag-and-drop / selection) with **backend-validated** live conflict detection (hard violations block save/publish; soft warnings highlighted). | Must | Initial |
| `FR-055` | Support client-side undo/redo stack for unsaved draft edit sessions and optimistic concurrency detection on save. | Should | Advanced |
| `FR-056` | Support locking/unlocking specific lesson slots so regeneration preserves them. | Must | Initial |
| `FR-057` | Keep Draft and Published timetables strictly separated until explicit principal publication. | Must | Initial |

### 1.9 Excel Imports, Exports, PDF & Printing

| ID | Requirement | Priority | Scope |
| --- | --- | --- | --- |
| `FR-058` | Provide downloadable Excel templates (`.xlsx`) for teachers, classes, subjects, teaching assignments, and teacher availability. | Should | Advanced |
| `FR-059` | Support Excel bulk imports with column mapping, preview, duplicate detection, row-level validation, detailed error reports, and atomic commit semantics. | Should | Advanced |
| `FR-060` | Enforce upload file-size limits, extension/MIME checks, formula-injection neutralization (prefixing unsafe leading `=`, `+`, `-`, `@` on exported strings), and safe parsing of untrusted spreadsheets. | Must | Initial (exports) / Advanced (imports) |
| `FR-061` | Export professionally styled Excel workbooks (`.xlsx`) via Apache POI: single combined master workbook, all teachers combined, individual teacher sheets, all classes combined, individual class sheets, and school branding header. | Must | Initial |
| `FR-062` | Export workload report, free-period report, room utilization report, and substitution report to Excel. | Should | Advanced |
| `FR-063` | Provide print-optimized browser HTML/CSS layouts supporting A3 and A4 paper sizes, landscape orientation, and clean page breaks per class/teacher. | Must | Initial |
| `FR-064` | Generate downloadable server-side PDF timetables and summary packs (library selection open per `OQ-019`). | Should | Initial |

### 1.10 Advanced & Future Product Features

| ID | Requirement | Priority | Scope |
| --- | --- | --- | --- |
| `FR-065` | Manage teacher absences, daily timetable exceptions, and smart substitution recommendations based on free slots, subject eligibility, and cover load fairness. | Won't (V1) | Advanced |
| `FR-066` | Support combined classes (multiple sections taught together), split student groups, and elective clusters. | Won't (V1) | Advanced |
| `FR-067` | Support laboratory/specialized room allocation and capacity matching inside CP-SAT. | Won't (V1) | Advanced |
| `FR-068` | Support alternating weeks (Week A / Week B), multiple buildings, and teacher travel-time buffers. | Won't (V1) | Future |
| `FR-069` | Support examination timetables, school events, room booking, attendance registers, and read-only sharing links. | Won't (V1) | Future |
| `FR-070` | Support multilingual UI, mobile-friendly access, and offline read access/sync. | Won't (V1) | Future |
| `FR-071` | Support AI-assisted rule configuration, natural-language conflict explanation, what-if simulation, and teacher headcount estimation. | Won't (V1) | Future |
| `FR-072` | Support commercial SaaS subscription billing (Razorpay), feature entitlements, tenant quotas, and email notifications. | Won't (V1) | Future |

---

## 2. Non-Functional Requirements & Verification Strategies

*(Targets marked **Proposed Target** are engineering design goals, NOT verified measurements. Zero tests have been executed yet.)*

| ID | Category | Requirement | Status / Target Basis | Proposed Verification Strategy |
| --- | --- | --- | --- | --- |
| `NFR-001` | Correctness | Zero hard-constraint violations allowed in any published timetable; independent validator runs on 100% of candidates. | Approved Requirement | Unit tests on validator + property/mutation tests injecting synthetic clashes + integration test blocking unverified publish. |
| `NFR-002` | Security | Argon2id/bcrypt password hashing; server-side cookie sessions (`HttpOnly`, `Secure`, `SameSite`, CSRF, fixation rotation); OWASP Top 10 protections; default-deny authZ. | Approved Requirement | Spring Security integration tests + cookie/CSRF header assertions + auth negative suite + dependency CVE scan in CI. |
| `NFR-003` | Tenant Isolation | Zero cross-school access across REST APIs, DB queries, jobs, snapshots, exports, and audit logs. | Approved Requirement | Testcontainers two-tenant (`School A` vs `School B`) negative suite testing GET/POST/PUT/DELETE/job-poll/publish/export. |
| `NFR-004` | Performance (API) | Standard CRUD and timetable read endpoints respond quickly under normal load (Proposed Target: p95 `< 300 ms` excluding large exports/solving). | Proposed Target | Local/CI HTTP load test (e.g., k6/Gatling) on seeded synthetic medium school; verify query plans & zero N+1 fetches. |
| `NFR-005` | Performance (Solver) | Medium reference school (22 classes, 44 teachers, 1,096 periods) solves within configurable bounded budget (**no guaranteed solve time; unbenchmarked**). | Proposed Target / Assumption | Execute `BM-01`–`BM-06` benchmarks recording time-to-first-feasible, score curve, peak RSS, and worker scaling. |
| `NFR-006` | Reliability | Generation jobs survive restarts; expired worker leases recover cleanly without corrupting published timetables. | Approved Requirement | Testcontainers integration test simulating expired lease, retry exhaustion, and late stale-worker commit (`0 rows`). |
| `NFR-007` | Availability | Published timetables remain readable when generation fails/times out; atomic publication swap. | Approved Requirement | Integration test injecting DB exception mid-publish transaction; assert prior published version remains active. |
| `NFR-008` | Scalability | Stateless HTTP API; bounded scheduling worker pool extractable to standalone worker nodes without domain rewrites. | Approved Requirement | Architecture unit test (ArchUnit) verifying `scheduler` has zero Spring/JPA imports + concurrency queue test. |
| `NFR-009` | Maintainability | Modular monolith boundaries, acyclic deps, strict TS, append-only Flyway migrations, ADRs synchronized. | Approved Requirement | ArchUnit boundary checks, `tsc --noEmit`, Flyway clean-migrate validation on Testcontainers, PR doc review. |
| `NFR-010` | Testability | Strong unit coverage on invariants & validator; real Postgres integration tests; Playwright E2E once UI exists. | Approved Requirement | CI test reports verifying unit + Testcontainers + Playwright suites pass against real schemas. |
| `NFR-011` | Auditability | Immutable audit trail for auth, config revisions, generation jobs, revalidations, manual edits, publications, and rollbacks. | Approved Requirement | Integration assertions confirming audit row creation (and zero update/delete endpoints on `audit_events`). |
| `NFR-012` | Data Integrity | PostgreSQL FKs (tenant composite FKs), UNIQUE, CHECK constraints, and optimistic locking (`@Version`). | Approved Requirement | Testcontainers SQL tests inserting cross-tenant FKs, negative counts, duplicate codes, and stale `@Version` updates. |
| `NFR-013` | Accessibility | Keyboard-navigable forms, sufficient contrast, non-color-only conflict markers, ARIA labels (target WCAG 2.1 AA). | Proposed Target | Automated accessibility audit (axe/Playwright) + manual keyboard traversal review on primary workflows. |
| `NFR-014` | Usability | Desktop-first responsive grid (tablet-readable); plain-English infeasibility & stale-candidate explanations. | Proposed Target | Task-completion walkthrough with synthetic school principal script + qualitative usability review. |
| `NFR-015` | Observability | Structured logs (requestId/jobId/non-PII schoolId), Actuator liveness/readiness, Micrometer job/solver metrics. | Approved Requirement | Integration checks asserting `/actuator/health` JSON, metric registration, and log-output secret-redaction check. |
| `NFR-016` | Recovery & Backup | Automated PostgreSQL backup/restore procedure tested before production launch (Proposed Target: RPO `<= 24 h`, RTO `<= 4 h`). | Proposed Target | Periodic restore drill into clean disposable PostgreSQL instance verifying schema, versions, and row counts. |
| `NFR-017` | Privacy | Real school spreadsheets/PII excluded from public repo; synthetic fixtures only; future deletion/export procedure. | Approved Requirement | `.gitignore` verification in GitHub Desktop + secret/PII scan checklist prior to releases. |
| `NFR-018` | Cost Efficiency | Initial development and temporary demos run on **₹0 budget** without credit cards or paid SaaS deps. | Approved Requirement | Dependency/cloud review confirming zero mandatory paid services or card-gated dependencies in dev/demo config. |
| `NFR-019` | Resource Mgmt | Bounded thread pools, solver time/memory caps, streamed Excel (`SXSSF`), upload size limits. | Approved Requirement | Containerized memory-cap smoke test (`BM-06`), oversized upload rejection test, and streaming export heap check. |
| `NFR-020` | Browser Support | Latest two major versions of Chrome, Edge, Firefox, Safari desktop; clean Chromium print preview. | Proposed Target | Playwright cross-browser smoke suite + manual A3/A4 landscape print-preview check. |

---

## 3. Business Rules

| ID | Rule | Related FR / CON |
| --- | --- | --- |
| `BR-001` | Every resource (except global user credentials and future platform catalogs) belongs to exactly one School tenant. | `FR-005` |
| `BR-002` | Client-supplied `schoolId` or `tenantId` is never trusted as proof of authorization; ownership is resolved strictly from authenticated membership. | `FR-005` |
| `BR-003` | A Principal may teach `0` periods/week. When teaching `> 0` periods, the principal participates as a standard `Teacher` entity in the solver. | `FR-013`, `FR-014` |
| `BR-004` | Teacher display names need not be unique; internal immutable UUID/IDs identify teachers everywhere. | `FR-030` |
| `BR-005` | For every effective class-subject requirement, the sum of configured lesson block durations (`Σ count × duration`) MUST equal total weekly required periods (e.g., `2×2+3×1=7`, `3×2+1×1=7`, `1×2+5×1=7`). Odd leftover periods are never auto-rounded or silently dropped. | `FR-026`, `CON-H13` |
| `BR-006` | Total allocated periods across teaching assignments for a `(classSection, subject)` must equal that class's effective required weekly periods before generation starts. | `FR-038`, `FR-040` |
| `BR-007` | Teacher workload separates **maximum weekly/daily caps** (hard upper bound), **optional exact weekly target** (hard equality if set), **optional preferred weekly target** (soft objective), and **minimum free periods** (hard if set). Imported `weekly_periods` require explicit semantics before acting as mandatory demand. | `FR-014`, `FR-032`, `OQ-001` |
| `BR-008` | Breaks, assembly, and non-instructional slots cannot hold lessons, consecutive blocks cannot span breaks/day boundaries, and breaks do not automatically satisfy guaranteed free teaching periods (`OQ-003`). | `FR-009`, `CON-H15`, `CON-H16` |
| `BR-009` | A solver timeout without a valid solution is NEVER classified or reported as `INFEASIBLE`. | `FR-045` |
| `BR-010` | No timetable containing any hard-constraint violation may ever be published. | `FR-047`, `NFR-001` |
| `BR-011` | Mandatory hard constraints cannot be silently downgraded to soft preferences by the solver or UI. | `CON-H01`–`CON-H20` |
| `BR-012` | Editing school configuration never modifies previously captured generation snapshots or already-published historical timetables. | `FR-016`, `FR-042` |
| `BR-013` | At most one `PUBLISHED` timetable version is effective for any `(school, academicPeriod, timetableScope)` at any instant. Future effective dates must not overlap conflicting active windows; swaps are atomic. | `FR-048`, `FR-049`, `OQ-008` |
| `BR-014` | Deactivating a teacher, subject, or class section referenced by historical timetables performs a soft deactivation, preserving historical integrity. | `FR-023`, `FR-030` |
| `BR-015` | Rolling back to an earlier timetable version creates a new audit-logged publication record rather than erasing version history. | `FR-049` |
| `BR-016` | Excel imports validate all rows before commit; default behavior is atomic (all-or-nothing) with downloadable row-level error reports. | `FR-059` |
| `BR-017` | Exported cell strings beginning with `=`, `+`, `-`, `@`, `\t`, or `\r` are neutralized against spreadsheet formula injection where plain text is intended. | `FR-060` |
| `BR-018` | Every **scheduling-relevant** configuration change increments `schedulingConfigRevision`. Purely **cosmetic** metadata changes (e.g., school address, UI display note) do not invalidate scheduling candidates. | `FR-016`, `FR-042`, `FR-048` |
| `BR-019` | A stale candidate (`candidate.validatedConfigRevision != current.schedulingConfigRevision`) remains inspectable, **but publication MUST be blocked** until the principal either regenerates or runs explicit **revalidation** producing an auditable validation record tied to the current revision. | `FR-047`, `FR-048` |
| `BR-020` | Publication checks `validatedConfigRevision == current.schedulingConfigRevision` and the active pointer `@Version` atomically inside the publish transaction; any concurrent scheduling change aborts publication safely (`409`). | `FR-048`, `FR-049`, `NFR-007` |
| `BR-021` | Published timetable versions freeze historical teacher names, subject names/codes, class labels, and display attributes so live renames never silently rewrite historical exports. | `FR-049`, `OQ-014` |
| `BR-022` | Only explicitly legal `(status, outcome, failureReason, candidatePresent, retryEligible, publishEligible)` combinations may be persisted for a generation job. Pre-validation `422` rejections never create a job row. | `FR-045`, `NFR-006` |
| `BR-023` | Division overrides store **complete** effective class-subject requirement rows. Updating a Standard default updates only non-overridden divisions — never silently overwriting existing division overrides. Removing an override explicitly restores Standard inheritance. | `FR-020`, `FR-021`, `OQ-007` |

---

## 4. Formal Scheduling Constraint Catalog

### 4.1 Hard Constraints (Zero Tolerance)

| ID | Name | Description | Category | Configurable | Example | Validation Approach | Failure Behavior |
| --- | --- | --- | --- | --- | --- | --- | --- |
| `CON-H01` | Teacher Collision Prevention | A teacher teaches at most 1 lesson in any time slot (unless future team/combined rule applies). | Collision | Fixed (Always On) | Teacher `T-01` cannot be in `V-G1` and `V-G2` Mon P2. | CP-SAT `AddAtMostOne` + independent validator map check. | Reject candidate; block publish. |
| `CON-H02` | Class Collision Prevention | A class section receives at most 1 lesson in any time slot. | Collision | Fixed | `V-G1` cannot have Math and Science Mon P1. | CP-SAT `AddAtMostOne` + validator. | Reject candidate; block publish. |
| `CON-H03` | Room Collision Prevention | An exclusive room/lab hosts at most 1 lesson per slot (when rooms are assigned). | Collision | Per school (Advanced) | Physics Lab cannot host two classes Tue P4. | CP-SAT `AddAtMostOne` + validator. | Reject candidate; block publish. |
| `CON-H04` | Exact Weekly Allocation | Every active teaching assignment receives its exact allocated weekly period count. | Coverage | Per assignment | `V-G1` Math gets exactly 7 periods/week. | CP-SAT equality sum + validator counter. | Reject candidate / flag pre-validation error. |
| `CON-H05` | Teacher Daily Capacity | A teacher never exceeds `maxDailyPeriods` on any working day. | Workload | Per teacher | Visiting teacher capped at 4/day. | CP-SAT daily sum `<= cap` + validator. | Pre-check lower bound; infeasible if violated. |
| `CON-H06` | Teacher Weekly Capacity & Exact Target | A teacher never exceeds `maxWeeklyPeriods`; if an optional exact weekly target is configured, assigned/scheduled total must equal it. | Workload | Per teacher | Full-time cap 33/wk; or exact 28/wk. | CP-SAT weekly sum (`<= cap`, optional `== target`) + validator. | Pre-check assignment sum vs cap/target before solve. |
| `CON-H07` | Principal Teaching Limits | Principal's linked Teacher record honors zero/exact/max daily, weekly, consecutive, and free-block rules. | Workload | Per school | Principal capped at 2/day, free P1 daily. | Same teacher constraints (unified model). | Pre-check + infeasible diagnostic naming principal. |
| `CON-H08` | Blocked Periods | Non-instructional/assembly/closed school slots hold zero lessons. | Calendar | Per calendar | Assembly Mon P1 cannot host Math. | Slot excluded from candidate domain + validator. | Reject candidate if occupied. |
| `CON-H09` | Teacher Unavailability | A teacher is never scheduled in slots marked unavailable / time-off. | Availability | Per teacher | Part-time teacher unavailable Thu–Fri. | Variable domain pruning + validator. | Pre-check available slots vs assigned periods. |
| `CON-H10` | Class Unavailability | A class is never scheduled in class-blocked slots. | Availability | Per class | `VI-G1` blocked Fri P8. | Domain pruning + validator. | Pre-check class open slots vs required periods. |
| `CON-H11` | Mandatory Free Periods | Required minimum free teaching periods per day/week (excluding breaks) are preserved. | Workload | Per teacher/principal | At least 1 free teaching period/day. | CP-SAT `assigned <= openSlots - minFree` + validator. | Pre-check + infeasible diagnostic. |
| `CON-H12` | Max Consecutive Periods | A teacher does not exceed configured consecutive instructional periods (break reset behavior configurable per `OQ-003`). | Workload | Per teacher/default | Max 3 consecutive teaching periods. | Sliding-window sum `<= maxConsec` + validator. | Reject candidate if run exceeds cap. |
| `CON-H13` | Mandatory Lesson Blocks | Exact requested counts of single/double/triple blocks are scheduled (total matches requirement). | Structure | Per class-subject | 2 double + 3 single = 7 periods. | Block-start boolean variables + validator. | Pre-check block sum; reject mismatched config. |
| `CON-H14` | Block Continuity | All periods of a multi-period block belong to the same assignment, class, teacher, and contiguous period indices. | Structure | Fixed | Double Science occupies `(Tue P3, Tue P4)`. | Atomic multi-slot block variable + validator. | Reject split block. |
| `CON-H15` | Break Boundaries | No multi-period block spans across a break, recess, lunch, or assembly slot. | Calendar | Fixed | Break after P4 ⇒ `(P4, P5)` invalid start. | Filter invalid block start slots + validator. | Reject candidate crossing break. |
| `CON-H16` | Day Boundaries | No multi-period block spans from the last period of day `d` to period 1 of day `d+1`. | Calendar | Fixed | `(Mon P8, Tue P1)` invalid. | Per-day block domain filtering + validator. | Reject candidate crossing day boundary. |
| `CON-H17` | Locked Lessons | Pinned lessons remain at their exact designated `(day, period, assignment)` slot. | Stability | Per lesson | Fixed school club Tue P7 locked. | Fix variable `= 1` + validator exact match. | Pre-check conflicting locks; infeasible diagnostic. |
| `CON-H18` | Assignment Eligibility | Only the assigned eligible teacher can deliver a lesson for a `(classSection, subject)`. | Eligibility | Fixed | Only qualified staff assigned to `X-G1` Physics. | Model built solely from valid assignments + validator. | Pre-validation error. |
| `CON-H19` | Valid School Calendar | All scheduled lessons fall within configured working days and that day's period count. | Calendar | Fixed | Sat has 5 periods ⇒ Sat P6 rejected. | Domain generation per day + validator. | Reject out-of-range slot. |
| `CON-H20` | Room Eligibility & Capacity | Room type matches subject requirement and room capacity ≥ class size (when rooming enabled). | Resource | Per subject/room (Advanced) | 40-student class needs room ≥ 40. | Eligible room domain filtering + validator. | Pre-check room pool capacity. |

### 4.2 Soft Constraints (Weighted Preferences)

| ID | Name | Description | Category | Configurable | Example | Validation / Scoring Approach | Failure Behavior |
| --- | --- | --- | --- | --- | --- | --- | --- |
| `CON-S01` | Balanced Daily Workload | Minimize variance / extremes in a teacher's daily taught periods. | Workload | Weight configurable | Prefer 4–5/day over 7 Mon & 1 Tue. | Penalty on daily deviation from avg/target. | Higher penalty; still valid. |
| `CON-S02` | Minimize Teacher Gaps | Minimize idle free periods sandwiched between taught periods on the same day. | Wellbeing | Weight configurable | Avoid teaching P1 & P6 with P2–P5 empty. | Penalty on internal gap indicators. | Higher penalty; still valid. |
| `CON-S03` | Subject Distribution Across Days | Spread weekly occurrences of a subject evenly across distinct working days. | Pedagogy | Weight configurable | 5 Math periods across 5 days, not 2+2+1. | Penalty on repeated same-day single lessons / missed distinct-day target. | Higher penalty; still valid. |
| `CON-S04` | Preferred Morning Subjects | Favor placing core/high-cognitive subjects in earlier periods. | Pedagogy | Per subject + weight | Prefer Math/Science in P1–P4. | Reward/penalty by slot rank. | Higher penalty; still valid. |
| `CON-S05` | Avoid Difficult Subjects Late | Penalize placing flagged heavy subjects in final periods of the day. | Pedagogy | Per subject + weight | Avoid Physics on last period. | Penalty for restricted-late slots. | Higher penalty; still valid. |
| `CON-S06` | Preferred Teacher Periods | Honor teachers' soft time preferences (and optional preferred weekly targets) when feasible. | Wellbeing | Per teacher + weight | Teacher prefers morning slots / ~24/wk. | Reward matching preferred slots / penalize deviation from preferred target. | Higher penalty; still valid. |
| `CON-S07` | Balanced Free-Period Spread | Distribute teachers' non-teaching periods evenly across the week. | Wellbeing | Weight configurable | Avoid all free periods clustered Friday. | Penalty on variance of daily free periods. | Higher penalty; still valid. |
| `CON-S08` | Minimal Change on Regeneration | Penalize moving unlocked lessons relative to a selected base timetable. | Stability | Weight configurable | Keep unchanged classes stable. | Hamming distance penalty vs base version. | Higher penalty; still valid. |
| `CON-S09` | Avoid Repeated Subjects Back-to-Back | Discourage unrequested consecutive repeats of the same subject in a class (outside mandatory blocks). | Pedagogy | Per subject + weight | Avoid two unrequested English singles adjacent. | Penalty on adjacent same-subject singles. | Higher penalty; still valid. |
| `CON-S10` | Balanced Resource Utilization | Spread lab/room bookings across periods to avoid peak congestion and leave buffer capacity. | Resource | Weight configurable (Advanced) | Avoid 100% labs booked only P2–P3. | Penalty on peak slot contention. | Higher penalty; still valid. |

---

## 5. Acceptance Criteria — Initial Release (`AC-001`–`AC-040`)

| ID | Scenario | Acceptance Criterion (Given / When / Then) | Linked FR / BR / CON |
| --- | --- | --- | --- |
| `AC-001` | School registration & isolation | **Given** School A is registered by Principal A and School B by Principal B, **When** Principal A requests a teacher/timetable ID belonging to School B (even supplying School B's `schoolId`), **Then** access is denied (`403`/`404`) with zero data leaked and an audit event recorded. | `FR-001`, `FR-005`, `BR-001`, `BR-002`, `NFR-003` |
| `AC-002` | Teacher double-booking prevention | **Given** a candidate timetable contains Teacher `T-01` in two classes during `(Mon, P2)`, **When** the independent validator runs, **Then** validation fails with `TEACHER_COLLISION` and publication is blocked. | `FR-047`, `CON-H01`, `BR-010` |
| `AC-003` | Principal zero teaching periods | **Given** the principal configures `teachingEnabled = false` (0 periods), **When** generation runs, **Then** no lesson is assigned to the principal and validation passes without requiring a teacher assignment for the principal. | `FR-013`, `BR-003` |
| `AC-004` | Principal daily max exceeded | **Given** a teaching principal sets `maxDailyPeriods = 2` and assignments require 12 periods across a 5-day week, **When** pre-generation validation runs, **Then** it fails immediately with a clear capacity violation (`12 > 5 × 2 = 10`). | `FR-014`, `FR-040`, `CON-H07` |
| `AC-005` | Teacher overloaded | **Given** Teacher `T-04` has `maxWeeklyPeriods = 24` and is assigned `27` periods, **When** pre-generation validation runs, **Then** generation is blocked naming `T-04`, assigned total (`27`), and cap (`24`). | `FR-032`, `FR-038`, `FR-040`, `CON-H06` |
| `AC-006` | Subject exceeds class open slots | **Given** `V-G1` has `48` open schedulable slots/week and required subject periods total `50`, **When** pre-generation validation runs, **Then** generation is blocked with class-slot deficit diagnostic (`-2`). | `FR-008`, `FR-040`, `CON-H04` |
| `AC-007` | Odd weekly count with doubles | **Given** Math requires `7` weekly periods, **When** configured as `2 double + 2 single` (`6 != 7`), **Then** saving/validation rejects the mismatch; **When** configured as `2 double + 3 single`, `3 double + 1 single`, or `1 double + 5 single` (`= 7`), **Then** it is accepted with zero dropped/rounded periods. | `FR-026`, `BR-005`, `CON-H13` |
| `AC-008` | Consecutive block crossing break | **Given** Recess occurs between P4 and P5, **When** the solver or a manual swap attempts to place a double lesson at `(P4, P5)`, **Then** the placement is excluded/rejected as breaking `CON-H15`, and breaks do not count as guaranteed free teaching periods. | `FR-009`, `BR-008`, `CON-H15` |
| `AC-009` | Missing teacher assignment | **Given** `V-G2` inherits Science (`5` periods) from Standard V but has `0` periods assigned to any teacher, **When** pre-generation validation runs, **Then** generation is blocked listing `(V-G2, Science, unassigned: 5)`. | `FR-020`, `FR-038`, `BR-006` |
| `AC-010` | Duplicate teacher names | **Given** two teachers share the name `A. Sharma` with distinct internal IDs `T-101` and `T-102`, **When** assignments, generation, and exports run, **Then** both teachers remain distinct with separate schedules and zero merged collisions. | `FR-030`, `BR-004` |
| `AC-011` | Teacher unavailability after generation | **Given** a timetable was generated from snapshot `S1` (`rev=4`), **When** a teacher is later marked unavailable on Monday (`rev=5`), **Then** `S1` and the historical timetable remain unchanged, while the candidate is flagged stale relative to live revision `5`. | `FR-016`, `FR-042`, `BR-012`, `BR-018` |
| `AC-012` | Conflicting locked lessons | **Given** two locked lessons pin the same teacher to `(Tue, P3)` in different classes, **When** pre-generation validation runs, **Then** generation is blocked identifying the conflicting lock IDs. | `FR-056`, `CON-H17`, `CON-H01` |
| `AC-013` | Simultaneous generation requests | **Given** a principal double-clicks Generate with the same `Idempotency-Key` (or submits two concurrent requests exceeding tenant concurrency = 1), **Then** the idempotent call returns the existing job and any conflicting second job is rejected cleanly (`409 Conflict`). | `FR-043`, `FR-044` |
| `AC-014` | Config edit during generation | **Given** Job `J1` is `RUNNING` on snapshot `S1`, **When** the principal modifies a subject's weekly count, **Then** `J1` finishes against immutable `S1` without error or mixing old/new inputs. | `FR-042`, `BR-012` |
| `AC-015` | Solver timeout without solution | **Given** a 30 s budget expires before any feasible solution is found, **When** the job finishes, **Then** `status=FAILED` and `outcome=TIMED_OUT_NO_SOLUTION` (NOT `INFEASIBLE`), with advice to increase budget or inspect tight constraints. | `FR-045`, `BR-009`, `BR-022` |
| `AC-016` | Worker interruption / crash | **Given** a worker dies mid-solve holding lease on Job `J2` (`attempt_no=1`), **When** the lease expires against DB `NOW()`, **Then** recovery re-queues (if retries left) or marks `FAILED`/`EXECUTION_FAILURE`, and a resurrected stale worker cannot overwrite newer state. | `FR-044`, `NFR-006`, `BR-022` |
| `AC-017` | Duplicate publication request | **Given** two concurrent publish calls target Candidate `C1` with identical idempotency/version, **When** processed, **Then** exactly one publication transition occurs and the active published pointer remains consistent with zero duplicate version rows. | `FR-048`, `BR-013`, `NFR-012` |
| `AC-018` | Formula injection protection | **Given** a teacher/note text starts with `=HYPERLINK(...)` or `+cmd`, **When** exported to Excel, **Then** the cell is written safely as escaped plain text (never evaluated as a live formula). | `FR-060`, `BR-017` |
| `AC-019` | Deactivated teacher in history | **Given** Teacher `T-07` appears in last year's published timetable, **When** the principal deactivates `T-07`, **Then** historical views still display `T-07`'s lessons while excluding `T-07` from new assignments. | `FR-023`, `FR-030`, `BR-014` |
| `AC-020` | Cancellation during generation | **Given** Job `J3` is `RUNNING`, **When** the principal requests cancellation, **Then** `status` becomes `CANCEL_REQUESTED`, solver stops cooperatively, final state is `CANCELLED`/`USER_CANCELLED`, and zero candidates are publishable. | `FR-044`, `FR-045`, `BR-022` |
| `AC-021` | Fewer alternatives than requested | **Given** the principal requests `3` distinct candidates (measured by real class-subject-teacher placements) but only `1` feasible solution exists/is found in budget, **When** the job finishes, **Then** it succeeds returning `1` verified candidate with a clear note. | `FR-046` |
| `AC-022` | Pre-validation vs solver invalid | **Given** a school config is missing assignments, **When** Generate is clicked, **Then** API returns `422` immediately with zero job row created; distinct from a runtime `MODEL_INVALID` bug mapped to `FAILED`/`SOLVER_ERROR`. | `FR-040`, `FR-045`, `BR-022` |
| `AC-023` | Principal account recovery | **Given** a registered principal requests password reset, **When** a single-use expiring token is issued (via abstracted `NotificationSender`, email provider deferred per `OQ-017`) and redeemed before expiry, **Then** password resets cleanly, token is invalidated, existing sessions expire, and re-using the token fails. | `FR-003`, `NFR-002` |
| `AC-024` | School profile & logo upload | **Given** an authenticated principal updates school name, timezone, and uploads a logo, **When** a valid PNG/JPEG within size cap is submitted, **Then** profile saves cleanly; **When** an oversized or spoofed non-image file is uploaded, **Then** server rejects it cleanly via MIME/magic-byte check. | `FR-004`, `NFR-002`, `EC-012` |
| `AC-025` | Browser print layout (A3/A4) | **Given** a published timetable exists, **When** the principal opens print preview for A3 or A4 landscape, **Then** navigation chrome is hidden, headers repeat neatly, and each class/teacher page breaks cleanly without clipped grid columns. | `FR-063`, `NFR-020` |
| `AC-026` | Server-side PDF export (conditional `OQ-019`) | **Given** a PDF library is selected and a published timetable exists, **When** the principal downloads the PDF pack, **Then** a valid, readable PDF containing frozen historical labels and zero clipped tables downloads within memory bounds. | `FR-064`, `BR-021`, `NFR-019` |
| `AC-027` | Stale candidate blocked from publish | **Given** Candidate `C1` was validated against `schedulingConfigRevision = 4` and a teacher's availability later changed (`rev = 5`), **When** the principal views `C1`, **Then** `C1` remains inspectable with a `STALE` badge, **but** clicking Publish is **blocked** (`409 STALE_CANDIDATE`) until regenerated or explicitly revalidated. | `FR-048`, `BR-018`, `BR-019` |
| `AC-028` | Explicit candidate revalidation | **Given** stale Candidate `C1` (`rev = 4`) is still feasible under current `rev = 5`, **When** the principal clicks **Revalidate**, **Then** the independent validator checks `C1` against current `rev = 5`, creates an auditable validation record tied to `rev = 5`, and enables publication; if any rule fails, publication stays blocked with exact violation diagnostics. | `FR-047`, `FR-048`, `BR-019`, `NFR-011` |
| `AC-029` | Concurrent config edit during publish | **Given** Candidate `C1` passed revalidation at `rev = 5` and publication begins, **When** another request commits a scheduling-relevant edit bumping live config to `rev = 6` before commit, **Then** the publish TX detects `rev != current`, aborts atomically (`409`), and leaves the prior published timetable untouched. | `FR-048`, `FR-049`, `BR-020`, `NFR-007` |
| `AC-030` | Cosmetic edit & frozen historical labels | **Given** Timetable `V1` is published when Teacher `T-07` is named `R. Patel`, **When** the principal updates a cosmetic school note (no revision bump) and renames `T-07` to `R. Patel-Shah`, **Then** `V1` exports continue displaying `R. Patel` (frozen snapshot label) and cosmetic edits do not mark candidates stale. | `FR-016`, `FR-049`, `BR-018`, `BR-021`, `EC-006` |
| `AC-031` | Session security & CSRF | **Given** cookie-based server-side authentication (`OQ-015`), **When** a principal logs in, **Then** session ID rotates (fixation protection), cookie carries `HttpOnly`, `SameSite`, and `Secure` (in HTTPS/prod), state-changing requests reject missing/invalid CSRF tokens, and logout invalidates the server session immediately. | `FR-002`, `NFR-002` |
| `AC-032` | Illegal job state/outcome guard | **Given** the job persistence layer enforces the compatibility matrix (`BR-022`), **When** code attempts to persist `CANCELLED` with a publishable candidate or `SUCCEEDED` with `INFEASIBLE`, **Then** the transition is rejected by domain/DB checks. | `FR-045`, `BR-022` |
| `AC-033` | Complete division override inheritance | **Given** Standard V defines Math = 7 periods and `V-G2` creates a complete override row (Math = 6 periods), **When** Standard V Math updates to 8 periods, **Then** `V-G1` and `V-G3` inherit `8`, while `V-G2` stays `6`; removing `V-G2`'s override explicitly restores `8`. | `FR-020`, `FR-021`, `BR-023` |
| `AC-034` | Manual draft edit & draft/published separation | **Given** Published `V1` is live and Draft `D2` is open, **When** the principal swaps two lessons in `D2`, **Then** backend validates hard constraints (blocking save on clash, warning on soft penalty) and `V1` remains completely unchanged until explicit publish. | `FR-054`, `FR-057`, `BR-010` |
| `AC-035` | Publication scope, multi-future cancel & rollback history | **Given** `A [Jan 1, Apr 1)`, `B [Apr 1, Jul 1)`, and `C [Jul 1, )` exist for `(School A, 2026–2027, WHOLE_SCHOOL)`, **When** the principal publishes overlapping scopes, **Then** overlap is rejected (`409`); **When** intermediate `B` is cancelled without `leaveGap`, **Then** `A` extends **only** to `Jul 1` keeping `C` intact; **When** final `C` is cancelled without `leaveGap`, **Then** predecessor reopens to infinity; explicit `leaveGap = true` leaves the window unscheduled; and rollback creates a new audit-logged publication preserving full version history. | `FR-048`, `FR-049`, `BR-013`, `BR-015` |
| `AC-036` | Academic year & variable daily layout | **Given** a principal activates `2026–2027` with Mon–Fri (8 periods) and Sat (5 periods) plus Assembly and Recess, **When** slot matrices are generated, **Then** Sat P6–P8 do not exist and breaks are non-schedulable. | `FR-006`, `FR-008`, `FR-009`, `EC-001` |
| `AC-037` | Dynamic standards, divisions & homeroom | **Given** a principal creates Standard `VIII` with 4 auto-named divisions (`VIII-G1`..`VIII-G4`), custom name override, student capacity, blocked sports slot, and class teacher `T-03`, **When** saved, **Then** all metadata persists without hardcoded grade limits and blocked slot prevents scheduling. | `FR-017`, `FR-018`, `FR-019`, `FR-022`, `FR-034`, `CON-H10` |
| `AC-038` | Subject/teacher rules & multi-assignments | **Given** subjects have unique-per-school codes, daily max, min distinct days, preferred slots, and teachers hold employment type (`FULL_TIME`/`PART_TIME`/`VISITING`) and availability matrices, **When** one teacher is assigned multiple subjects/divisions and different teachers teach the same subject across divisions, **Then** all save cleanly and School B may reuse the same subject code independently. | `FR-024`, `FR-025`, `FR-028`, `FR-031`, `FR-033`, `FR-036`, `FR-037` |
| `AC-039` | Principal onboarding & diagnostics | **Given** a new principal configures teaching caps, eligible subjects, unavailable slots, and guaranteed admin free time during onboarding, **When** pre-generation checks detect conflicts, **Then** structured diagnostics name the exact offending principal/teacher/class/subject IDs and rules. | `FR-012`, `FR-015`, `FR-041` |
| `AC-040` | Timetable views, filters & styled Excel | **Given** a published timetable exists, **When** the principal views master, class, combined class, teacher, combined teacher, and free-teacher grids with filters and exports Excel, **Then** sticky headers and color codes render accurately, and `.xlsx` download contains combined master plus individual styled class/teacher tabs. | `FR-051`, `FR-053`, `FR-061` |

---

## 6. Edge Cases Catalog

| ID | Edge Case | Expected System Handling |
| --- | --- | --- |
| `EC-001` | Variable weekday lengths (e.g., Saturday 5 periods, Mon–Fri 8 periods) | Slot matrix generated strictly per configured day; Sat P6–P8 never exist in domains. |
| `EC-002` | Double lesson required on a day with only 1 period left before break | That start slot is pruned from the double-block domain. |
| `EC-003` | Single teacher eligible for 2 classes at the exact same sole available slot | Pre-check or solver reports local resource bottleneck / infeasibility. |
| `EC-004` | School has 0 teachers or 0 subjects configured | Pre-validation blocks generation immediately with setup checklist errors. |
| `EC-005` | Teacher exact weekly target equals `0` (leave of absence) | Valid; treated as unavailable for all slots, no lessons assigned. |
| `EC-006` | Teacher/subject renamed or color changed after publication | Historical published versions freeze display labels/metadata (`BR-021`, `OQ-014`). |
| `EC-007` | Division override sets subject periods to `0` (opt-out) | Allowed; sibling divisions continue inheriting Standard default (`BR-023`). |
| `EC-008` | Time limit returns feasible incumbent (not proven optimal) | `status=SUCCEEDED`, `outcome=TIMED_OUT_WITH_INCUMBENT`, validated & marked with optimality-gap notice. |
| `EC-009` | Clock skew between worker threads on job lease expiry | Lease expiry evaluated exclusively against PostgreSQL database clock (`NOW()`). |
| `EC-010` | Duplicate Excel column headers or malicious `.xlsx` zip bomb | Import rejects file safely with decompression-ratio/size guard before full parsing. |
| `EC-011` | Manual swap moves a lesson onto a locked slot | Rejected by backend validation (`CON-H17`). |
| `EC-012` | Principal uploads oversized/non-image school logo | Rejected by server-side MIME/magic-byte and file-size check. |
| `EC-013` | Teacher capped at `6/day` over `5` working days listed with `33` weekly periods | Pre-validation flags impossibility (`33 > 5 × 6 = 30`) before invoking CP-SAT. |
| `EC-014` | Cancellation arrives milliseconds after solver finishes | Deterministic conditional DB `UPDATE` decides single winner (`SUCCEEDED` or `CANCELLED`), never mixed. |
| `EC-015` | Overlapping future effective dates on two published versions | DB/service check rejects overlapping publication scope with `409 Conflict` (`BR-013`). |

---

## 7. Full Functional Requirement Traceability Matrix (`FR-001`–`FR-072`)

### 7.1 Summary Counts
- **Total FRs:** `72`
- **Initial-Release FRs (V1.0):** **`51`** *(note: `FR-060` is `Initial` for exports and `Advanced` for imports — counted as Initial)*
- **Initial-Release FRs Covered by AC:** **`51 / 51`** (`100%` documented Initial AC coverage; **0 executed yet**)
- **Initial-Release FRs Uncovered:** **`0`**
- **Deferred FRs (`Advanced` / `Future`):** **`21`** (`14` Advanced + `7` Future)
- **Deferred Verification Gaps:** All `21` deferred FRs intentionally do **not** yet have finalized V1 Given/When/Then ACs; each lists its explicit **Planned Validation Scope** below.

### 7.2 Complete Matrix

| FR ID | Summary | Scope | BR / CON Links | AC / Planned Validation Scope | EC Links | Verification Strategy | Status |
| --- | --- | --- | --- | --- | --- | --- | --- |
| `FR-001` | School + principal atomic registration | Initial | `BR-001` | `AC-001` | — | Integration test (Testcontainers) | Covered (Doc) |
| `FR-002` | Auth login, logout, session invalidation | Initial | — | `AC-031` | — | Security integration test | Covered (Doc) |
| `FR-003` | Account recovery (single-use tokens) | Initial | — | `AC-023` | — | Integration test (stub sender) | Covered (Doc; SMTP deferred `OQ-017`) |
| `FR-004` | School profile, timezone, logo upload | Initial | `BR-018` | `AC-024`, `AC-030` | `EC-012` | API + file validation test | Covered (Doc) |
| `FR-005` | Strict tenant isolation | Initial | `BR-001`, `BR-002` | `AC-001` | — | Two-tenant negative suite | Covered (Doc) |
| `FR-006` | Academic years & terms | Initial | — | `AC-036` | — | CRUD + scoping integration test | Covered (Doc) |
| `FR-007` | Academic year rollover | Advanced | `BR-012` | *Deferred (V1.1): verify deep copy keeps prior year immutable* | — | Future integration test | Deferred |
| `FR-008` | Working days & variable period counts | Initial | `CON-H19` | `AC-006`, `AC-036` | `EC-001` | Unit + solver domain test | Covered (Doc) |
| `FR-009` | Period start/end times, breaks, assembly | Initial | `BR-008`, `CON-H08`, `CON-H15` | `AC-008`, `AC-036` | `EC-002` | Unit + overlap check test | Covered (Doc) |
| `FR-010` | Holidays & special working days | Advanced | — | *Deferred (V1.1): verify holiday calendar exceptions* | — | Future integration test | Deferred |
| `FR-011` | Multiple school shifts | Future | — | *Deferred (V3.0): independent shift bell matrices* | — | Future design & test | Deferred |
| `FR-012` | Early principal onboarding config | Initial | `BR-003` | `AC-039` | — | Playwright onboarding flow | Covered (Doc) |
| `FR-013` | Principal zero periods / linked Teacher | Initial | `BR-003` | `AC-003` | — | Unit + solver test | Covered (Doc) |
| `FR-014` | Principal workload limits | Initial | `BR-007`, `CON-H07` | `AC-004` | — | Pre-validation + solver test | Covered (Doc) |
| `FR-015` | Principal subjects, availability, admin free time | Initial | `CON-H07`, `CON-H11` | `AC-039` | — | Solver + validator test | Covered (Doc) |
| `FR-016` | Config updates preserve snapshots/history | Initial | `BR-012`, `BR-018` | `AC-011`, `AC-030` | `EC-006` | Integration test | Covered (Doc) |
| `FR-017` | Dynamic Standards CRUD/deactivate | Initial | `BR-014` | `AC-037` | — | API + DB test | Covered (Doc) |
| `FR-018` | Dynamic Divisions & class section naming | Initial | — | `AC-037` | — | API + UI test | Covered (Doc) |
| `FR-019` | Optional capacity & homeroom | Initial | — | `AC-037` | — | API CRUD test | Covered (Doc) |
| `FR-020` | Standard-level default inheritance | Initial | `BR-023` | `AC-009`, `AC-033` | — | Domain + integration test | Covered (Doc) |
| `FR-021` | Complete Division-level override rows | Initial | `BR-023` | `AC-033` | `EC-007` | Domain + integration test | Covered (Doc) |
| `FR-022` | Class-specific blocked periods | Initial | `CON-H10` | `AC-037` | — | Solver domain pruning test | Covered (Doc) |
| `FR-023` | Safe soft deactivation preserving history | Initial | `BR-014` | `AC-019` | — | Integration test w/ FK check | Covered (Doc) |
| `FR-024` | Subjects CRUD, unique-per-school code, color | Initial | `BR-014` | `AC-038` | — | Two-tenant unique test | Covered (Doc) |
| `FR-025` | Weekly req, daily max, min distinct days | Initial | `CON-S03` | `AC-038` | — | Validation + solver test | Covered (Doc) |
| `FR-026` | Explicit lesson block breakdown | Initial | `BR-005`, `CON-H13`, `CON-H14` | `AC-007` | `EC-002` | Exhaustive unit tests | Covered (Doc) |
| `FR-027` | Triple-period lesson blocks | Advanced | `CON-H13`, `CON-H14` | *Deferred (V1.1): contiguous 3-slot block domain test* | — | Future solver test | Deferred |
| `FR-028` | Preferred/restricted subject time slots | Initial | `CON-S04`, `CON-S05` | `AC-038` | — | Solver scoring unit test | Covered (Doc) |
| `FR-029` | Subject room/lab type requirement | Advanced | `CON-H20` | *Deferred (V1.2): room eligibility & capacity check* | — | Future solver test | Deferred |
| `FR-030` | Teachers w/ immutable internal ID | Initial | `BR-004`, `BR-014` | `AC-010`, `AC-019` | — | Unit + export test | Covered (Doc) |
| `FR-031` | Employment type & subject/std eligibility | Initial | `CON-H18` | `AC-038` | — | CRUD + validation test | Covered (Doc) |
| `FR-032` | Teacher caps, exact/preferred targets, min-free | Initial | `BR-007`, `CON-H05`, `CON-H06`, `CON-H11`, `CON-H12` | `AC-005` | `EC-005`, `EC-013` | Pre-val + solver tests | Covered (Doc) |
| `FR-033` | Teacher availability matrix | Initial | `CON-H09`, `CON-S06` | `AC-038` | `EC-003` | Domain pruning + validator test | Covered (Doc) |
| `FR-034` | Class teacher designation | Initial | — | `AC-037` | — | CRUD integration test | Covered (Doc) |
| `FR-035` | Substitution flag & workload analytics | Advanced | — | *Deferred (V1.2–V1.3): analytics calc & eligibility check* | — | Future unit + API test | Deferred |
| `FR-036` | Teaching assignments CRUD | Initial | `BR-006`, `CON-H18` | `AC-038` | — | Composite FK + API test | Covered (Doc) |
| `FR-037` | Multi-subject/std/div teacher assignments | Initial | `CON-H01`, `CON-H04` | `AC-038` | — | Solver + validator test | Covered (Doc) |
| `FR-038` | Assignment coverage & load reconciliation | Initial | `BR-006` | `AC-005`, `AC-009` | — | Pre-validation unit test | Covered (Doc) |
| `FR-039` | Team teaching / shared assignments | Future | — | *Deferred (V1.2+): multi-teacher cardinality model* | — | Future design & solver test | Deferred |
| `FR-040` | Pre-generation validation suite | Initial | `BR-005`, `BR-006`, `BR-007` | `AC-004`, `AC-005`, `AC-006`, `AC-022` | `EC-004`, `EC-013` | Comprehensive unit tests | Covered (Doc) |
| `FR-041` | Structured feasibility diagnostics | Initial | `BR-009` | `AC-039` | `EC-003` | API error-payload tests | Covered (Doc) |
| `FR-042` | Immutable snapshot + atomic job creation | Initial | `BR-012`, `BR-018` | `AC-011`, `AC-014` | — | Concurrent TX integration test | Covered (Doc) |
| `FR-043` | Idempotency keys & duplicate handling | Initial | — | `AC-013` | — | Concurrent POST integration test | Covered (Doc) |
| `FR-044` | Async bounded execution, retries, cancel | Initial | `NFR-006`, `NFR-019` | `AC-013`, `AC-016`, `AC-020` | `EC-009`, `EC-014` | Lease/fencing Testcontainers test | Covered (Doc) |
| `FR-045` | Separated `status` & `outcome` model | Initial | `BR-009`, `BR-022` | `AC-015`, `AC-020`, `AC-022`, `AC-032` | `EC-008` | State-matrix unit + DB test | Covered (Doc) |
| `FR-046` | Multiple distinct alternatives + scoring | Initial | `CON-S01`–`CON-S09` | `AC-021` | — | Solver diversity + scoring test | Covered (Doc) |
| `FR-047` | Independent validator & explicit revalidation | Initial | `BR-010`, `BR-019` | `AC-002`, `AC-028` | — | Mutation-tested validator suite | Covered (Doc) |
| `FR-048` | Candidate compare, stale block, atomic publish | Initial | `BR-013`, `BR-019`, `BR-020` | `AC-017`, `AC-027`, `AC-028`, `AC-029`, `AC-035` | — | Concurrent publish + stale tests | Covered (Doc) |
| `FR-049` | Version history, frozen labels, effective dates, rollback | Initial | `BR-013`, `BR-015`, `BR-021` | `AC-029`, `AC-030`, `AC-035` | `EC-006`, `EC-015` | History & export label test | Covered (Doc) |
| `FR-050` | Partial / minimum-change regeneration | Advanced | `CON-S08`, `CON-H17` | *Deferred (V1.1): Hamming distance vs base & lock respect* | — | Future solver test | Deferred |
| `FR-051` | Master/class/combined/teacher/free grids | Initial | — | `AC-040` | — | Playwright UI + render test | Covered (Doc) |
| `FR-052` | Room timetable view | Advanced | `CON-H03` | *Deferred (V1.2): room grid occupancy view* | — | Future UI test | Deferred |
| `FR-053` | Grid filtering & search | Initial | — | `AC-040` | — | UI filter test | Covered (Doc) |
| `FR-054` | Manual swaps w/ backend conflict checks | Initial | `BR-010`, `CON-H01`–`H17` | `AC-034` | `EC-011` | API validation + UI swap test | Covered (Doc) |
| `FR-055` | Client undo/redo & optimistic save | Advanced | `NFR-012` | *Deferred (V1.1): stack rollback & `409` save conflict* | — | Future Playwright test | Deferred |
| `FR-056` | Locking/unlocking lessons | Initial | `CON-H17` | `AC-012` | `EC-011` | Pre-val + solver lock test | Covered (Doc) |
| `FR-057` | Draft vs published separation | Initial | `BR-013` | `AC-034` | — | Integration test | Covered (Doc) |
| `FR-058` | Downloadable Excel import templates | Advanced | — | *Deferred (V1.3): valid header templates per entity* | — | Future POI test | Deferred |
| `FR-059` | Atomic Excel bulk imports w/ preview/errors | Advanced | `BR-016` | *Deferred (V1.3): row validation, all-or-nothing rollback, error xlsx* | `EC-010` | Future integration test | Deferred |
| `FR-060` | Upload safety & Excel formula-injection guard | Initial *(export)* | `BR-017` | `AC-018` *(export)*; *import zip-bomb deferred V1.3* | `EC-010` | Export escaping unit test | Covered (Doc — export; import deferred) |
| `FR-061` | Styled multi-sheet Excel exports (Apache POI) | Initial | `BR-017`, `BR-021` | `AC-040` | — | POI workbook structure & style test | Covered (Doc) |
| `FR-062` | Workload/free/room/substitution Excel reports | Advanced | — | *Deferred (V1.3): accurate report sums* | — | Future POI test | Deferred |
| `FR-063` | A3/A4 browser print-optimized CSS | Initial | — | `AC-025` | — | Playwright print-media check | Covered (Doc) |
| `FR-064` | Server-side PDF timetable export | Initial | `BR-021`, `NFR-019` | `AC-026` *(pending PDF lib `OQ-019`)* | — | PDF PoC + render check | Covered (Doc; lib open `OQ-019`) |
| `FR-065` | Teacher absence & smart substitutions | Advanced | — | *Deferred (V1.2): cover ranking & no double-booking* | — | Future feature spec & test | Deferred |
| `FR-066` | Combined classes, split groups, electives | Advanced | — | *Deferred (V1.2): joint-lesson solver constraints* | — | Future feature spec & test | Deferred |
| `FR-067` | Lab/specialized room scheduling in CP-SAT | Advanced | `CON-H03`, `CON-H20` | *Deferred (V1.2): room capacity & pool contention* | — | Future solver spec & test | Deferred |
| `FR-068` | Alternating weeks & multi-building travel | Future | — | *Deferred (V3.0): multi-week & travel buffers* | — | Future design | Deferred |
| `FR-069` | Exams, events, room booking, attendance | Future | — | *Deferred (V3.0): extended academic ops* | — | Future design | Deferred |
| `FR-070` | Multilingual, mobile, offline sync | Future | — | *Deferred (V2.0–V3.0): i18n & PWA sync* | — | Future design | Deferred |
| `FR-071` | AI rule drafting, explanations, what-if | Future | — | *Deferred (V2.1): deterministic validation of AI drafts* | — | Future design | Deferred |
| `FR-072` | Razorpay billing, entitlements, email alerts | Future | — | *Deferred (V2.0): webhook signature & quota checks* | — | Future design | Deferred |

---

## 8. Product Decision Register (`OQ-001`–`OQ-020`)

> **Legend:** `RECOMMENDED BASELINE` = Principal Architect recommended engineering default (NOT formally approved until owner signs off / PoC validates); `OPEN (OWNER/LEGAL)` = Requires explicit project-owner decision; `OPEN (TECHNICAL)` = Pending PoC, benchmark, or DB-design evaluation.

| ID | Decision Topic | Status | Recommended Architectural Baseline / Owner Note |
| --- | --- | --- | --- |
| `OQ-001` | Teacher workload & imported `weekly_periods` semantics | `RECOMMENDED BASELINE` | Model separately: max weekly/daily caps, optional exact weekly target (hard), optional preferred target (soft), min free periods. Same model for principal. Confirm actual import column meaning before treating `1,426` as mandatory demand. |
| `OQ-002` | Unused class slots policy | `RECOMMENDED BASELINE` | Configurable: complete occupancy, approved free/study periods, or prefer end-of-day. Never silently invent teaching assignments; distinguish class free vs teacher free slots. |
| `OQ-003` | Break & consecutive-period counter rules | `RECOMMENDED BASELINE` | Multi-period blocks never cross breaks. Break reset of consecutive teaching counter is configurable. Breaks do not auto-count as guaranteed free teaching periods. |
| `OQ-004` | Odd lesson block requirements | `RECOMMENDED BASELINE` | Explicit block decomposition (`2×2+3×1`, `3×2+1×1`, `1×2+5×1` for `7`). Reject invalid sums; never auto-round odd counts. |
| `OQ-005` | Lesson block ownership | `RECOMMENDED BASELINE` | Effective class-subject requirement owns weekly demand & block decomposition; teacher assignments reconcile against it. |
| `OQ-006` | Co-teaching / multi-teacher lessons | `RECOMMENDED BASELINE` (Deferred) | Defer full team teaching to Advanced release, avoiding rigid schema assumptions that block future join-table expansion. |
| `OQ-007` | Division override semantics | `RECOMMENDED BASELINE` | Complete effective override rows copied from Standard defaults. Standard updates touch only non-overridden divisions; removing override restores inheritance explicitly. |
| `OQ-008` | Publication effective dates | `RECOMMENDED BASELINE` | Design schema for immediate publication AND non-overlapping future effective dates scoped by `(school, academicPeriod, timetableScope)`. |
| `OQ-009` | Retention policy for drafts/candidates/snapshots | `OPEN (OWNER)` | Preserve published historical versions; use configurable retention for unselected candidates/expired drafts/temp artifacts. **No arbitrary durations locked before review.** |
| `OQ-010` | Generation job concurrency limits | `RECOMMENDED BASELINE` | Dev baseline: `1` active job/school, `1` active execution/dev instance; configurable global worker pool AND separate CP-SAT internal `num_search_workers`. Prod limits benchmark-driven. |
| `OQ-011` | Default solver time budgets | `OPEN (TECHNICAL)` | Configurable time budgets only; no guaranteed solve times until `BM-01`–`BM-06` benchmarks run. |
| `OQ-012` | Quality scoring & normalization | `RECOMMENDED BASELINE` | Hard feasibility gate + integer weighted soft penalties. Avoid misleading percentages; scores comparable only within identical rule profile/weights. |
| `OQ-013` | Alternative diversity threshold | `RECOMMENDED BASELINE` | Measure meaningful difference using actual `(class, subject, teacher, slot)` placements (not internal occurrence IDs). Accept that only 1 valid timetable may exist. |
| `OQ-014` | Historical published metadata | `RECOMMENDED BASELINE` | Freeze teacher names, subject labels, class labels, and display attributes inside published timetable versions. |
| `OQ-015` | Authentication session mechanism | `RECOMMENDED BASELINE` | Spring Security server-side sessions (`HttpOnly`, `Secure` in prod, `SameSite`, CSRF, fixation rotation, logout invalidation, expiry, membership check). Avoid JWT complexity initially. |
| `OQ-016` | PostgreSQL Row-Level Security (RLS) | `OPEN (TECHNICAL)` | Keep shared schema + app-layer isolation + composite FKs; evaluate RLS during Database Design phase as a separate defense layer (**not claimed implemented**). |
| `OQ-017` | Account recovery email provider | `OPEN (TECHNICAL)` | Plan email-based recovery behind provider abstraction; provider selection deferred (₹0 constraint). |
| `OQ-018` | Public repo `LICENSE` & source visibility | `OPEN (OWNER/LEGAL)` | Do **not** modify `LICENSE`. Tracked privately as an unresolved owner/legal decision (MIT vs. commercial source strategy). |
| `OQ-019` | PDF generation library | `OPEN (TECHNICAL)` | Evaluate compatibility, active maintenance, Java 21 warnings, and licensing (`io.github.openhtmltopdf` fork vs alternatives) during reporting PoC. |
| `OQ-020` | Hosting upgrade trigger (demo vs prod) | `OPEN (OWNER)` | Keep dev, temp demo, and production topologies separate; do not commit to a permanently free production environment. |
