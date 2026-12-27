# Testing Strategy & LLD Traceability Matrix — iSM Timetables

**Document Status:** `PROPOSED` (Phase 4 Design — **Zero Tests Executed Yet**)

---

## 1. Test Categories & Real vs. Double Strategy

| Category | Scope | Dependencies | Examples |
| --- | --- | --- | --- |
| **1. Unit tests** | Value objects, `LessonBlockSpecification`, `WorkloadLimit`, `FormulaInjectionSanitizer` | Pure JUnit 5 (no Spring) | Block sums (`7=2×2+3×1`), `5×6<33`, sheet-name dedup |
| **2. Domain tests** | `EffectiveRequirementResolver`, `PublicationPolicy`, `GenerationJob` state transitions | Pure JUnit 5 | `BR-022` illegal transitions, open-ended cutover math |
| **3. Parameterized tests** | Edge-case matrices (`@CsvSource` / `@MethodSource`) | JUnit 5 | Weekday lengths, block decompositions, unsafe Excel prefixes |
| **4. Property-based tests** *(optional)* | Randomized valid inputs → verify validator invariants & break boundaries | Pure Java / JUnit | Random swap mutations always caught by validator |
| **5. Repository integration** | Tenant-scoped queries, projections, pagination, composite FKs | **Real PostgreSQL (Testcontainers)** | `DB-IT-001`–`DB-IT-008`, `DB-IT-010`–`016` |
| **6. Testcontainers full-stack** | Flyway + Hibernate `ddl-auto=validate` + GiST + triggers + `SKIP LOCKED` | **Real PostgreSQL (Testcontainers)** | `DB-IT-001`–`DB-IT-030` |
| **7. Concurrency tests** | `CountDownLatch` parallel threads racing real DB locks | **Real PostgreSQL** | `DB-IT-018`, `DB-IT-019`, `DB-IT-021`–`023`, `DB-IT-028` |
| **8. Security tests** | `HttpOnly`/CSRF/fixation rotation, revoked membership, cross-tenant IDOR | Spring Security Test + Testcontainers | `AC-001`, `AC-031`, `DB-IT-029`, `DB-IT-030` |
| **9. Solver adapter contract** | Real OR-Tools JNI loading + feasible/infeasible/timeout/diversity | **Real native OR-Tools** (bounded budget) | Tiny `2T/2C`, break-edge, 5-day `33/wk`, Docker `glibc` |
| **10. Independent validator tests** | Mutation checks (drop occupancy row, cross break, double-book) | Pure JUnit 5 (zero OR-Tools) | `CON-H01`–`H19` |
| **11. End-to-end tests** | Principal browser flows, grids, print CSS | Playwright (future UI phase) | Onboarding → Generate → Publish → Export |

**Fakes vs. Real Dependencies:**
- Use `FakeSchedulingEngine` for fast `generation` orchestration tests; test **`CpSatSchedulingEngine`** separately in real solver contract tests!
- **Never** mock PostgreSQL for locking, GiST, `UNIQUE NULLS NOT DISTINCT`, `SKIP LOCKED`, or trigger behavior — always run Testcontainers!

---

## 2. Complete `51` Initial-Release Functional Requirement LLD Traceability

| FR | Module | Primary Class / Service | Key Operation | Persistence / DB-IT | AuthZ | AC | Planned Test Type |
| --- | --- | --- | --- | --- | --- | --- | --- |
| `FR-001` | `identity` | `RegistrationService` | `registerSchoolWithPrincipal` | `users`, `schools`, `memberships` | Public | `AC-001` | Integration |
| `FR-002` | `identity` | Spring Security + `SessionTenantFilter` | login/logout/session | `spring_session` | Public/Auth | `AC-031` | Security Int |
| `FR-003` | `identity` | `PasswordRecoveryService` | `requestReset`/`confirmReset` | `password_reset_tokens` | Public | `AC-023` | Unit + Int (stub) |
| `FR-004` | `schoolconfig` | `SchoolService` | `updateProfile`/`uploadLogo` | `schools`, `school_assets` | Principal | `AC-024`, `AC-030` | API + File Test |
| `FR-005` | `identity` | `TenantContextResolver` / `SchoolAuthZ` | `resolveForCurrentRequest` | `school_memberships`, `DB-IT-001`/`003` | Principal | `AC-001` | Security + TC |
| `FR-006` | `schoolconfig` | `CalendarService` | `createOrActivateYear` | `academic_years`, `terms` | Principal | `AC-036` | Integration |
| `FR-008` | `schoolconfig` | `CalendarService` | `saveWorkingDayLayouts` | `working_day_layouts` | Principal | `AC-006`, `AC-036` | Unit + Int |
| `FR-009` | `schoolconfig` | `CalendarService` | `saveTimeSlots` | `time_slots` (GiST) | Principal | `AC-008`, `AC-036` | TC + Unit |
| `FR-012` | `schoolconfig` | `TeacherService` | `configurePrincipalOnboarding` | `teachers`, `workload_policies` | Principal | `AC-039` | E2E + Int |
| `FR-013` | `schoolconfig` | `TeacherService` | `setPrincipalTeachingEnabled` | `teachers`, `school_memberships` | Principal | `AC-003` | Unit + Solver |
| `FR-014` | `schoolconfig` | `TeacherService` | `upsertWorkloadPolicy` | `teacher_workload_policies`, `DB-IT-008` | Principal | `AC-004` | Unit + TC |
| `FR-015` | `schoolconfig` | `TeacherService` | `updatePrincipalRules` | `teacher_slot_preferences` | Principal | `AC-039` | Solver + Val |
| `FR-016` | `schoolconfig` | `SchoolConfigRevisionService` | `bump` (vs cosmetic skip) | `schools.scheduling_config_revision` | Principal | `AC-011`, `AC-030` | Integration |
| `FR-017` | `schoolconfig` | `AcademicStructureService` | `manageStandard` | `standards` | Principal | `AC-037` | Integration |
| `FR-018` | `schoolconfig` | `AcademicStructureService` | `manageClassSection` | `class_sections` | Principal | `AC-037` | Integration |
| `FR-019` | `schoolconfig` | `AcademicStructureService` | `updateCapacityAndHomeroom` | `class_sections` | Principal | `AC-037` | Integration |
| `FR-020` | `schoolconfig` | `EffectiveRequirementResolver` | `resolveForYear` | `subject_requirements`, `DB-IT-004` | Principal | `AC-009`, `AC-033` | Domain + TC |
| `FR-021` | `schoolconfig` | `SubjectRequirementService` | `createOrUpdateOverride`/`remove` | `subject_requirements`, `DB-IT-005`/`007` | Principal | `AC-033` | Domain + TC |
| `FR-022` | `schoolconfig` | `AcademicStructureService` | `saveClassUnavailability` | `class_unavailability`, `DB-IT-002` | Principal | `AC-037` | TC + Solver |
| `FR-023` | `schoolconfig` | `AcademicStructureService` | `deactivateStandardOrClass` | `is_active`, `DB-IT-029` | Principal | `AC-019` | TC (`RESTRICT`) |
| `FR-024` | `schoolconfig` | `SubjectService` | `manageSubject` | `subjects` | Principal | `AC-038` | TC (2-tenant) |
| `FR-025` | `schoolconfig` | `SubjectRequirementService` | `upsertStandardDefault` | `subject_requirements` | Principal | `AC-038` | Unit + Solver |
| `FR-026` | `schoolconfig` | `SubjectRequirementService` | `validateBlockSum` (`BR-005`) | `lesson_block_specs`, `DB-IT-009` | Principal | `AC-007` | Parameterized |
| `FR-028` | `schoolconfig` | `SubjectRequirementService` | `saveSubjectSlotPrefs` | `subject_slot_preferences` | Principal | `AC-038` | Unit + Solver |
| `FR-030` | `schoolconfig` | `TeacherService` | `registerTeacher`/`deactivate` | `teachers`, `DB-IT-029` | Principal | `AC-010`, `AC-019` | Unit + TC |
| `FR-031` | `schoolconfig` | `TeacherService` | `updateEligibilities` | `teacher_subject_eligibilities`, `DB-IT-006` | Principal | `AC-038` | TC (`NULLS NOT DISTINCT`) |
| `FR-032` | `schoolconfig` | `TeacherService` | `upsertWorkloadPolicy` | `teacher_workload_policies`, `DB-IT-008` | Principal | `AC-005` | Unit + Solver |
| `FR-033` | `schoolconfig` | `TeacherService` | `saveSlotPreferences` | `teacher_slot_preferences` | Principal | `AC-038` | Domain + Val |
| `FR-034` | `schoolconfig` | `AcademicStructureService` | `assignClassTeacher` | `class_sections.class_teacher_id` | Principal | `AC-037` | Integration |
| `FR-036` | `schoolconfig` | `TeachingAssignmentService` | `assignOrUpdate` | `teaching_assignments`, `DB-IT-001` | Principal | `AC-038` | TC + Concurrency |
| `FR-037` | `schoolconfig` | `TeachingAssignmentService` | `assignOrUpdate` (multi) | `teaching_assignments` | Principal | `AC-038` | Solver + Val |
| `FR-038` | `schoolconfig` | `EffectiveRequirementResolver` | `reconcile` | `teaching_assignments`, `DB-IT-018` | Principal | `AC-005`, `AC-009` | Unit + Concurrency |
| `FR-040` | `generation` | `PreGenerationValidator` | `validateConfiguration` | Read-only config load | Principal | `AC-004`–`006`, `AC-022` | Unit |
| `FR-041` | `generation` | `PreGenerationValidator` | structured diagnostic list | Read-only config load | Principal | `AC-039` | Unit + API |
| `FR-042` | `generation` | `GenerationSnapshotFactory` | `capture` (`TX1 REPEATABLE READ`) | `generation_snapshots`, `DB-IT-025` | Principal | `AC-011`, `AC-014` | TC + Concurrency |
| `FR-043` | `generation` | `GenerationApplicationService` | `submitGeneration` | `generation_jobs`, `DB-IT-019`/`020` | Principal | `AC-013` | Concurrency TC |
| `FR-044` | `generation` | `GenerationWorker`/`Claim`/`Recovery` | `TX2`/`solve`/`TX3`/`sweep` | `generation_job_attempts`, `DB-IT-021`–`023` | Principal/Worker | `AC-013`, `016`, `020` | Concurrency TC |
| `FR-045` | `generation` | `SolverResultMapper` / `GenerationJob` | state/outcome map | `BR-022 CHECK`, `DB-IT-024` | Principal | `AC-015`, `020`, `022`, `032` | Unit + TC |
| `FR-046` | `scheduler` | `CandidateDiversityPolicy` / `ObjectiveBuilder` | multi-candidate loop | `timetable_versions` | Principal | `AC-021` | Solver Contract |
| `FR-047` | `scheduler` + `timetable` | `DefaultScheduleValidator` / `TimetableValidationService` | `validate` / `revalidate` | `timetable_validations`, `DB-IT-014`/`027` | Principal/Worker | `AC-002`, `AC-028` | Mutation + TC |
| `FR-048` | `timetable` | `PublicationService` | `publish` (`academic_years FOR UPDATE`) | `timetable_publications`, `DB-IT-026`/`028` | Principal | `AC-017`, `027`–`029`, `035` | Concurrency TC |
| `FR-049` | `timetable` | `PublicationService` / `HistoryService` | `rollbackToVersion` + freeze | `timetable_versions`, `DB-IT-029` | Principal | `AC-029`, `030`, `035` | TC + Export |
| `FR-051` | `timetable` | `TimetableQueryService` | grid view projections | `scheduled_lesson_slots` | Principal | `AC-040` | Int + E2E |
| `FR-053` | `timetable` | `TimetableQueryService` | filtered grid queries | `scheduled_lesson_slots` | Principal | `AC-040` | Int + E2E |
| `FR-054` | `timetable` | `LectureSwapService` | `swapLessons` | `scheduled_lessons`, `slots`, `DB-IT-010`–`017` | Principal | `AC-034` | Val + TC |
| `FR-056` | `schoolconfig` + `timetable` | `SchedulingRulesService` | lock/unlock lessons | `locked_lessons` | Principal | `AC-012` | Unit + Solver |
| `FR-057` | `timetable` | `TimetableEditor` | draft-only guard | `version_kind CHECK` | Principal | `AC-034` | Unit + Int |
| `FR-060` | `reporting` | `FormulaInjectionSanitizer` | `sanitizeTextCell` *(export)* | None *(import V1.3)* | Principal | `AC-018` | Parameterized |
| `FR-061` | `reporting` | `ExcelReportExporter` | `export` (`SXSSF`) | Read-only | Principal | `AC-040` | POI Int |
| `FR-063` | `reporting` + FE | `ReportDataAssembler` + print CSS | print DTOs | Read-only | Principal | `AC-025` | Playwright |
| `FR-064` | `reporting` | `PdfReportExporter` *(port, `OQ-019`)* | `export` | Read-only | Principal | `AC-026` | PDF PoC |

*(Constraint matrix for all `20` hard + `10` soft constraints lives in [constraint-design.md](constraint-design.md).)*
