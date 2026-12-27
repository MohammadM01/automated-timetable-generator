# Low-Level Design (LLD) & Java Architecture — iSM Timetables

**Document Status:** `PROPOSED` (Phase 4 Design Only — Zero Java Source Files or SQL Created Yet)  
**Verified Baseline:** `72` FR (`51` Initial / `14` Advanced / `7` Future), `20` NFR, `23` BR, `20` CON-H, `10` CON-S, `40` AC, `15` EC, `20` OQ, `33` Core Tables (+ `2` Spring Session JDBC), `30` DB-IT Tests, `10` ADRs.  
**Proposed Base Package:** `io.github.mohammadm01.ismtimetables` *(matches public GitHub owner namespace; avoids assuming control of an unregistered commercial domain — easily renamed once a domain is registered).*

---

## 1. Purpose & Module Boundaries

This LLD bridges the approved HLD ([03-hld.md](03-hld.md)) and PostgreSQL design ([04-database-design.md](04-database-design.md)) directly into future Java 21 + Spring Boot implementation — preserving the **7 approved top-level backend module boundaries**:

1. **`identity`** — Global user identity, authentication/session bridge, school membership, `TenantContext`, authorization.
2. **`schoolconfig`** — School settings, calendar, standards/divisions, subjects/blocks, teachers/principal profile, workload policies, assignments, rule profiles, locks, `schedulingConfigRevision`.
3. **`generation`** — Pre-validation orchestration, immutable snapshot capture (`TX1`), persistent job queue, bounded worker, claiming (`TX2`), heartbeats, cancellation, recovery, result commit (`TX3`).
4. **`scheduler`** — Framework-independent Java scheduling domain + Java OR-Tools adapter + **native OR-Tools CP-SAT runtime (JNI)** + **independent pure-Java result validator** (zero Spring/JPA/DB imports!).
5. **`timetable`** — Candidates, drafts, edits/swaps, `scheduled_lesson_slots` materialization, `timetable_validations`, revalidation, atomic publication (`academic_years FOR UPDATE`), history, rollback, read queries.
6. **`reporting`** — Read-only report assembly, Excel (Apache POI `SXSSF` + formula-injection guard), print HTML DTOs, PDF port (`OQ-019`).
7. **`audit`** — Append-only security & business event recording, correlation IDs, controlled snapshot retention design.

---

## 2. Major Class & Interface Inventory (Representative Core Types)

| Class / Interface | Module | Responsibility | Primary Dependencies |
| --- | --- | --- | --- |
| `RegistrationService` | `identity` | Atomic school + user + settings + principal membership creation | `UserRepository`, `SchoolOnboardingPort`, `PasswordEncoder`, `AuditEventPort` |
| `TenantContextResolver` | `identity` | Resolves authoritative `TenantContext` from active DB membership (`BR-002`) | `SchoolMembershipRepository`, `CurrentUserProvider` |
| `SchoolAuthorizationService` | `identity` | Checks role + tenant membership on domain actions | `TenantContext`, `SchoolMembershipRepository` |
| `EffectiveRequirementResolver` | `schoolconfig` | Resolves Standard default vs complete `CLASS_OVERRIDE` + coverage (`BR-023`) | `SubjectRequirementRepository`, `ClassSectionRepository` |
| `TeachingAssignmentService` | `schoolconfig` | Locked write-skew-safe assignment CRUD (`class_sections` + sorted `teachers` `FOR UPDATE`) | `ClassSectionRepository`, `TeacherRepository`, `TeachingAssignmentRepository`, `ConfigRevisionService` |
| `SchoolConfigRevisionService` | `schoolconfig` | Atomically increments `schools.scheduling_config_revision` on scheduling edits (`BR-018`) | `SchoolRepository` |
| `GenerationApplicationService` | `generation` | Pre-val → `TX1` (`REPEATABLE READ`) snapshot + `QUEUED` job + idempotency | `PreGenerationValidator`, `GenerationSnapshotFactory`, `GenerationJobRepository` |
| `GenerationJobClaimService` | `generation` | `TX2` `SKIP LOCKED` claim, increments `attempt_no`/`fencing_token`, creates attempt row | `GenerationJobRepository`, `GenerationJobAttemptRepository` |
| `GenerationWorker` / `Executor` | `generation` | Runs solve + independent validation **outside DB TXs**; heartbeats & cancel signal | `SchedulingEngine`, `ScheduleValidator`, `GenerationHeartbeatService`, `GenerationResultPersistenceService` |
| `GenerationResultPersistenceService` | `generation` | `TX3` fencing-checked commit of candidates/validations/outcome + attempt close | `GenerationJobRepository`, `GenerationJobAttemptRepository`, `TimetablePersistencePort` |
| `GenerationRecoveryService` | `generation` | Sweeps expired leases (`NOW()`) and re-queues or fails per `max_attempts` | `GenerationJobRepository`, `GenerationJobAttemptRepository` |
| `SchedulingEngine` *(interface)* | `scheduler` | Framework-independent contract: `solve(problem, options, cancellationToken)` | `SchedulingProblem`, `SolverOptions`, `CancellationToken` |
| `CpSatSchedulingEngine` | `scheduler` | Java adapter orchestrating model build → native OR-Tools solve → extraction | `CpSatModelBuilder`, `SolutionExtractor`, `CandidateDiversityPolicy`, `NativeLibraryInitializer` |
| `ScheduleValidator` *(interface/impl)* | `scheduler` | Independent pure-Java checker (zero OR-Tools imports!) for all hard constraints & occupancy | `OccupancyValidator`, `WorkloadValidator`, `WeeklyDemandValidator`, `LessonBlockValidator`, `AvailabilityValidator`, `LockedLessonValidator` |
| `TimetableEditor` / `LectureSwapService` | `timetable` | Draft-only edits/swaps bumping `content_revision`, rejecting `PUBLISHED`/`SUPERSEDED` | `TimetableVersionRepository`, `ScheduleValidator`, `ScheduledLessonOccupancyWriter` |
| `TimetableValidationService` | `timetable` | Explicit revalidation against live rules, recording `timetable_validations` | `ScheduleValidator`, `SchoolConfigSnapshotPort`, `TimetableValidationRepository` |
| `PublicationService` | `timetable` | Atomic publish/cutover/cancel/rollback (`schools FOR SHARE` → `academic_years FOR UPDATE` → GiST) | `AcademicYearLockPort`, `TimetablePublicationRepository`, `TimetableVersionRepository`, `AuditEventPort` |
| `ReportDataAssembler` / `ExcelReportExporter` | `reporting` | Read-only DTO assembly + streamed Apache POI `.xlsx` w/ formula-injection escaping | `TimetableQueryPort`, `SchoolInfoPort` |
| `AuditService` | `audit` | Records non-PII immutable audit rows inside caller TX (or `REQUIRES_NEW` for auth denials) | `AuditEventRepository` |

---

## 3. Navigation to Phase 4 LLD Specifications

- **Core Architecture:** [Package Structure](lld/package-structure.md) | [Domain Model & Value Objects](lld/domain-model.md) | [Design Patterns & SOLID](lld/design-patterns.md)
- **Module Specs:** [Identity](lld/identity-module.md) | [School Config](lld/school-configuration-module.md) | [Generation](lld/generation-module.md) | [Scheduling Engine & CP-SAT](lld/scheduling-engine-module.md) | [Constraint Design Matrix](lld/constraint-design.md) | [Timetable](lld/timetable-module.md) | [Reporting](lld/reporting-module.md) | [Audit & Snapshot Cleanup](lld/audit-module.md)
- **Cross-Cutting:** [Persistence & Repositories](lld/persistence-design.md) | [Concurrency & Thread Safety](lld/concurrency-design.md) | [Exception Handling](lld/exception-handling.md) | [Testing & Traceability](lld/testing-and-testability.md)
- **LLD Diagrams (10):** [Module Deps](diagrams/lld-module-dependencies.md) | [Domain Classes](diagrams/lld-domain-class-diagram.md) | [Scheduling Classes](diagrams/lld-scheduling-class-diagram.md) | [Generation Classes](diagrams/lld-generation-class-diagram.md) | [Timetable Classes](diagrams/lld-timetable-class-diagram.md) | [Generation Seq](diagrams/lld-generation-sequence.md) | [Publication Seq](diagrams/lld-publication-sequence.md) | [Cancellation Seq](diagrams/lld-cancellation-sequence.md) | [Assignment Seq](diagrams/lld-teaching-assignment-sequence.md) | [Timetable State](diagrams/lld-timetable-state-machine.md)
