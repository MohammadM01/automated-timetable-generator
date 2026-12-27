# Java Package Structure — iSM Timetables

**Document Status:** `PROPOSED` (Phase 4 Design — No Java Files Created Yet)

---

## 1. Namespace Decision

- **Base Package:** `io.github.mohammadm01.ismtimetables`
- **Rationale:** Honest, collision-free namespace derived from the project's public GitHub owner without assuming ownership of an unregistered commercial domain (e.g., `com.ismtimetables`). One clean IDE refactor later maps it to a registered domain once acquired.

---

## 2. Feature-Oriented Package Tree (7 Modules)

```text
io.github.mohammadm01.ismtimetables
├── IsmTimetablesApplication.java
├── shared/                      # STRICTLY minimal immutable IDs & value types ONLY (no services/entities!)
│   ├── id/                      # SchoolId, AcademicYearId, TeacherId, ClassSectionId, SubjectId, TimeSlotId, GenerationJobId, TimetableVersionId
│   ├── value/                   # WeeklyPeriodCount, LessonDuration, DateRange, SchedulingConfigRevision, ContentRevision
│   ├── error/                   # DomainErrorCode, DomainException hierarchy base
│   └── clock/                   # ClockConfig (injectable java.time.Clock bean)
├── identity/
│   ├── api/                     # AuthController, RegistrationController, request/response DTOs
│   ├── application/             # RegistrationService, SchoolMembershipService, TenantContextResolver, SchoolAuthorizationService, PasswordRecoveryService
│   ├── domain/                  # User, SchoolMembership, MemberRole, TenantContext, CurrentUser
│   ├── infrastructure/          # SpringSecurityConfig, SessionTenantFilter, NotificationSender (stub/future SMTP)
│   └── persistence/             # UserJpaEntity, SchoolMembershipJpaEntity, PasswordResetTokenJpaEntity, Spring Data repos
├── schoolconfig/
│   ├── api/                     # School, Calendar, Standard/Class, Subject, Teacher, Assignment, Rules controllers + DTOs
│   ├── application/             # SchoolOnboardingAdapter, SchoolConfigRevisionService, EffectiveRequirementResolver, TeachingAssignmentService, TeacherService, CalendarService, AcademicStructureService, SchedulingRulesService
│   ├── domain/                  # TeacherWorkloadPolicy, SubjectRequirement, LessonBlockSpecification, TimeSlot, AcademicYear, WorkingDayLayout, LockedLesson, PrincipalProfile
│   └── persistence/             # JPA entities + Spring Data repos (all tenant-scoped)
├── generation/
│   ├── api/                     # GenerationJobController + DTOs
│   ├── application/             # GenerationApplicationService, PreGenerationValidator, GenerationSnapshotFactory, GenerationJobClaimService, GenerationHeartbeatService, GenerationCancellationService, GenerationRecoveryService, GenerationResultPersistenceService, GenerationStatusQueryService
│   ├── domain/                  # GenerationJob, GenerationJobAttempt, GenerationSnapshot, GenerationJobStatus, GenerationOutcome, StopReason, FailureReason
│   ├── infrastructure/          # GenerationWorker, GenerationExecutorConfig, GenerationProperties
│   └── persistence/             # JPA entities + repos + native SKIP LOCKED query adapter
├── scheduler/                   # ★ ZERO Spring / JPA / Servlet / HTTP imports! ★
│   ├── api/                     # SchedulingEngine, ScheduleValidator interfaces + immutable problem/result/validation records
│   ├── model/                   # SchedulingProblem, SchedulingCandidate, SchedulingTeacher, SchedulingClass, SchedulingAssignment, SchedulingTimeSlot, LessonBlock, SolverOptions, SolverOutcome, SolverStopReason, SolutionScore, ConstraintViolation, ValidationResult, CancellationSignal
│   ├── cpsat/                   # CpSatSchedulingEngine, CpSatModelBuilder, DecisionVariableRegistry, CandidateSlotGenerator, LessonOccurrenceFactory, ObjectiveBuilder, CandidateDiversityPolicy, SolutionExtractor, SolverResultMapper, NativeLibraryInitializer
│   └── validator/               # DefaultScheduleValidator, OccupancyValidator, WorkloadValidator, WeeklyDemandValidator, LessonBlockValidator, AvailabilityValidator, LockedLessonValidator
├── timetable/
│   ├── api/                     # TimetableController, PublicationController + DTOs
│   ├── application/             # TimetablePersistenceAdapter, TimetableEditor, LectureSwapService, TimetableValidationService, PublicationService, TimetableQueryService, TimetableHistoryService, PublicationPolicy
│   ├── domain/                  # TimetableVersion, ScheduledLesson, LessonOccupancy, TimetableValidation, TimetablePublication, VersionKind, PublicationStatus
│   └── persistence/             # JPA entities + batch occupancy writer + repos
├── reporting/
│   ├── api/                     # ReportExportController + DTOs
│   ├── application/             # TimetableReportService, ReportDataAssembler
│   ├── domain/                  # ClassTimetableView, TeacherTimetableView, MasterTimetableView, TeacherWorkloadReport, FreePeriodReport, ExportRequest
│   └── infrastructure/          # ReportExporter, ExcelReportExporter (Apache POI SXSSF), PdfReportExporter (port, OQ-019), FormulaInjectionSanitizer
└── audit/
    ├── application/             # AuditService (implements AuditEventPort) + future SnapshotRetentionPort design
    ├── domain/                  # AuditEvent, AuditOutcome
    └── persistence/             # AuditEventJpaEntity, AuditEventRepository
```

---

## 3. Visibility, Dependency & Anti-Bloat Rules

1. **Feature-first over layer-first:** Keeps everything changing together in one directory; exposes clear module seams for future worker extraction (`scheduler` + `generation`).
2. **Public contracts vs. package-private:** Only module facades (`application/*Service`), public ports, and `api` DTOs / `domain` IDs are `public`. JPA entities, Spring Data repositories, and internal CP-SAT helpers default to **package-private** wherever Spring proxy rules allow.
3. **No giant `common/` or `utils/` dumping ground:** `shared/` holds **only** tiny immutable value/ID records, base error types, and `Clock`. Zero business services, zero JPA entities, zero Spring Security filters in `shared/`.
4. **Where cross-cutting concerns live:** Correlation ID filter, global `@RestControllerAdvice` (`ProblemDetail`), and OpenAPI config sit in a small top-level `web/` configuration package *(added only when HTTP layer exists)* — never scattered inside domain packages.
5. **Acyclic enforcement (future ArchUnit test — no dependency added now):**
   - `scheduler..` **must NOT** depend on `org.springframework..`, `jakarta.persistence..`, `identity..`, `schoolconfig..`, `generation..`, `timetable..`, `reporting..`, or `audit..`.
   - `audit..` **must NOT** depend on any business module.
   - Zero module may directly access another module's `persistence..` package!

---

## Related Documentation
- [Domain Boundaries](../architecture/domain-boundaries.md)
- [LLD Module Dependency Diagram](../diagrams/lld-module-dependencies.md)
