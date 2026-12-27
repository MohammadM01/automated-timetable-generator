# Domain Boundaries — iSM Timetables

**Document Status:** `PROPOSED` (Logical Module Architecture — No Java packages created yet)

---

## 1. Purpose

iSM Timetables uses a **Modular Monolith** organized around clear domain boundaries rather than flat technical layers. This document defines each logical module's ownership, public operations, allowed/forbidden dependencies, transaction boundaries, and initial packaging strategy to prevent circular dependencies and preserve a clean extraction path for future scheduling workers.

---

## 2. Logical Module Catalog

| Module | Core Responsibility | Owned Data (Logical Tables) | Public Operations | Allowed Dependencies | Forbidden Dependencies | Transaction Boundary | Key Failure Cases |
| --- | --- | --- | --- | --- | --- | --- | --- |
| **Identity & Access** | User accounts, authentication, password hashing/reset, sessions, school membership, RBAC (`PRINCIPAL` initially). | `users`, `sessions`/tokens, `school_memberships`, `password_reset_tokens` | Authenticate, logout, resolve authorized `schoolId`, register principal + school link. | Audit (events) | Scheduling, Timetable, Reporting, Academic Structure | Short auth/session write TX | Invalid creds, expired token, revoked session, cross-tenant probe |
| **School Management** | School profile, branding logo metadata, school-wide settings, tenant status, config version counter. | `schools`, `school_settings`, `school_assets` | Create school, update profile/settings, bump `config_version`, fetch school summary. | Identity (membership check), Audit | Scheduling Engine internals, Timetable entries | Single-school metadata TX | Oversized/invalid logo, optimistic version conflict |
| **Academic Calendar** | Academic years, terms, working days, per-day period counts, bell times, breaks, assembly, holidays. | `academic_years`, `academic_terms`, `day_period_layouts`, `time_slots`, `holidays` | Configure calendar, resolve valid/break/blocked slot matrix, activate year/term. | School Management, Audit | Scheduling Engine internals, Timetable entries | Calendar update TX (checks active year) | Overlapping period times, zero open slots, day count mismatch |
| **Academic Structure** | Dynamic standards, divisions, class sections, subjects, standard-level requirements, lesson block specs, division overrides, class unavailability. | `standards`, `divisions`, `class_sections`, `subjects`, `subject_requirements`, `division_overrides`, `class_unavailability` | Manage standards/divisions/subjects, validate block sums (`BR-005`), resolve effective class requirements. | School Management, Academic Calendar, Audit | Teacher availability mutations, Timetable entries | Aggregate TX per standard/subject | Block sum mismatch, duplicate subject code, deleting referenced history |
| **Teacher Management** | Teacher profiles (incl. principal linked teacher record), employment type, subject/standard eligibility, workload caps, availability matrix, soft deactivation. | `teachers`, `teacher_eligibilities`, `teacher_workload_rules`, `teacher_availability` | Manage teachers, configure principal teaching limits, validate daily/weekly bounds, query active staff. | School Management, Academic Calendar, Academic Structure (subject/standard IDs), Audit | Timetable mutation internals, Generation worker | Per-teacher update TX | Over-constrained teacher availability, invalid negative caps |
| **Teaching Assignments** | Links `(teacher, subject, classSection, allocatedWeeklyPeriods)` for an academic year; reconciles coverage and workload totals. | `teaching_assignments` | Assign/unassign teacher periods, compute missing/over-assigned coverage, compute teacher load sums. | Academic Calendar, Academic Structure, Teacher Management, Audit | Scheduling Engine internals, Reporting | Assignment batch TX | Missing coverage, teacher cap exceeded, cross-tenant entity link |
| **Scheduling Rules** | Soft-constraint weights, subject/teacher slot preferences, mandatory free-period policies, locked lessons. | `scheduling_rule_profiles`, `slot_preferences`, `locked_lessons` | Manage rule weights, lock/unlock lessons, validate conflicting locks against calendar/assignments. | Academic Calendar, Academic Structure, Teacher Management, Teaching Assignments, Audit | Generation worker thread pools, Export | Rule profile TX | Conflicting locks on same teacher/class/slot |
| **Generation Jobs** | Pre-generation validation orchestration, immutable snapshot capture, job persistence, idempotency, leasing/fencing, retries, cancellation, status polling. | `generation_snapshots`, `generation_jobs` | Validate config, create snapshot+job atomically, claim job (`SKIP LOCKED`), heartbeat, cancel, recover expired leases. | School, Calendar, Structure, Teachers, Assignments, Rules, Scheduling Engine, Timetable Mgmt, Audit | Spring MVC controllers, Export | **Short TXs only** (Tx1: enqueue; Tx2: claim; Tx3: commit results; **NO TX during solve**) | Duplicate idempotency key, concurrency cap reached, lease expiry, stale worker write |
| **Scheduling Engine** *(Framework-Independent Java + Native OR-Tools Runtime)* | Four clear layers: (1) Java scheduling domain model/interfaces, (2) Java solver adapter, (3) **native OR-Tools CP-SAT runtime (JNI)**, and (4) **independent pure-Java result validator**. | **None** (stateless, zero DB tables) | `solve(Snapshot, ExecutionBudget, CancellationSignal) -> SolveOutcome`, `validate(Snapshot, Candidate) -> ValidationResult`. | Framework-independent domain DTOs / OR-Tools adapter boundary | **All** JPA/Spring MVC/Security/PostgreSQL/HTTP/other modules | None (in-memory only) | `INVALID_INPUT`, `INFEASIBLE`, timeout, native load failure, validator rejection |
| **Timetable Management** | Stores verified candidates, immutable timetable versions, multi-period occupancy slots, validations, effective-date publications, manual swaps, rollback. | `timetable_versions`, `scheduled_lessons`, `scheduled_lesson_slots`, `timetable_validations`, `timetable_publications` | Save verified candidates, fetch grid views (master/class/teacher/free), validate & save manual swaps, revalidate, publish atomically (`academic_years FOR UPDATE`), rollback. | Academic Structure, Teacher Management, Scheduling Engine (validator), Audit | Generation worker loop, Export formatting | Atomic publish TX (`academic_years FOR UPDATE` + GiST); edit TX | Hard violation on swap, stale candidate block (`409 STALE_CANDIDATE`), concurrent publish `409` |
| **Reporting & Export** | Generates styled `.xlsx` workbooks (Apache POI, formula-safe), print HTML DTOs, and PDF documents (library TBD). | None (or future `export_jobs` metadata) | Export master/class/teacher Excel, workload report, print layout data, PDF bytes. | Timetable Management, School Management, Teacher Management, Academic Structure (read-only) | Direct writes to domain tables, Scheduling Engine | Read-only (no write TX) | Oversized export memory spike, formula injection attempt |
| **Audit** | Append-only security, configuration, generation, edit, publication, and rollback events. | `audit_events` | Record immutable audit event; query paginated tenant-scoped audit trail. | None (leaf module — called via facade/events) | Every other domain module | Joins caller TX (or `REQUIRES_NEW` for security denials) | Audit write failure must not swallow critical auth denial |

### Future Modules (Deferred — Do Not Create in V1.0)

| Future Module | Scope |
| --- | --- |
| **Substitution Management** (V1.2) | Teacher absences, daily exceptions, smart cover suggestions, cover logs. |
| **Room & Resource Management** (V1.2) | Rooms, labs, capacities, room timetables, specialized equipment constraints. |
| **Billing & Subscriptions** (V2.0) | Razorpay integration, plans, invoices, tenant feature entitlements/quotas. |
| **Notifications** (V2.0) | Email delivery templates, password reset emails, job-complete alerts. |
| **AI Assistant** (V2.1) | Natural-language rule suggestions, conflict explanations, what-if drafts. |

---

## 3. Dependency Flow (Acyclic)

```mermaid
flowchart TD
    API["Web / API Layer"] --> IAM["Identity & Access"]
    API --> CFG["School, Calendar, Structure, Teachers, Assignments, Rules"]
    API --> JOBS["Generation Jobs"]
    API --> TT["Timetable Management"]
    API --> EXP["Reporting & Export"]

    CFG --> AUD["Audit"]
    IAM --> AUD
    JOBS --> CFG
    JOBS --> ENG["Scheduling Engine (Java Domain/Adapter + Native OR-Tools + Java Validator)"]
    JOBS --> TT
    JOBS --> AUD
    TT --> ENG
    TT --> CFG
    TT --> AUD
    EXP --> TT
    EXP --> CFG
```

- **Strict Rule:** Zero circular dependencies. `Scheduling Engine` is a **pure leaf** with zero knowledge of Spring, HTTP, JPA, or PostgreSQL — enabling direct extraction to a standalone worker container later.

---

## 4. Initial Implementation Boundary Grouping (Anti-Overengineering)

To keep the initial Modular Monolith maintainable without creating 12 tiny boilerplate packages prematurely, group the 12 logical modules into **7 cohesive top-level code boundaries** in the future backend phase:

1. **`identity`** — Identity & Access + tenant membership resolution (1 logical module).
2. **`schoolconfig`** — School Management, Academic Calendar, Academic Structure, Teacher Management, Teaching Assignments, Scheduling Rules (6 logical modules, internally separated by sub-package so boundaries remain enforceable).
3. **`generation`** — Pre-generation validator, immutable snapshot builder, persistent job runner, lease recovery & fencing (1 logical module).
4. **`scheduler`** — Framework-independent Java scheduling domain & interfaces, Java solver adapter wrapping the **native OR-Tools CP-SAT runtime**, and independent pure-Java result validator (1 logical module; **zero Spring/JPA dependencies**).
5. **`timetable`** — Candidate storage, revalidation records, version history, frozen labels, manual edits, atomic publication, read projections (1 logical module).
6. **`reporting`** — Export formatting: Apache POI Excel, print DTOs, PDF rendering (1 logical module; read-only).
7. **`audit`** — Append-only security, config-revision, job, revalidation, edit, publication & rollback audit trail (1 logical module; leaf).

*(Check: `1 + 6 + 1 + 1 + 1 + 1 + 1 = 12` logical modules mapped cleanly onto **`7`** top-level code boundaries.)*

These boundaries can split cleanly into independent modules/workers whenever team size or runtime profiling justifies it.

---

## Related Documentation

- [High-Level Design (HLD)](../03-hld.md)
- [Scheduling Engine Architecture](scheduling-engine.md)
- [Multi-Tenancy Architecture](multi-tenancy.md)
- [ADR-0001: Modular Monolith](../adr/0001-modular-monolith.md)
