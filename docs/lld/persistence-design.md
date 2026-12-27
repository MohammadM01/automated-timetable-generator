# Persistence & Repository Design — iSM Timetables

**Document Status:** `PROPOSED` (Phase 4 Design — No JPA Entities or SQL Created Yet)

---

## 1. Domain Objects vs. JPA Entities (Pragmatic Separation)
- **`scheduler` & `reporting` DTOs:** Always pure immutable records — zero JPA annotations.
- **Core domain aggregates** (`GenerationJob`, `TimetableVersion`, `SubjectRequirement`, `TeachingAssignment`): Domain models live in `domain/`; mutable Hibernate `@Entity` classes live in `persistence/` with explicit mappers where domain invariants warrant isolation (avoid double-mapping trivial reference rows unnecessarily — pragmatic balance!).

---

## 2. Repository Ownership (Aggregate-Oriented, NOT 1-Repo-Per-Table!)
Avoid creating 33 boilerplate repositories. Group around aggregate roots and query needs:
- **`identity`:** `UserRepository`, `SchoolMembershipRepository`, `PasswordResetTokenRepository`
- **`schoolconfig`:** `SchoolRepository` (incl. settings), `SchoolAssetRepository`, `AcademicYearRepository` (incl. terms/day layouts/slots), `StandardRepository`, `ClassSectionRepository` (incl. unavailability), `SubjectRepository`, `SubjectRequirementRepository` (owns `lesson_block_specs` & slot prefs), `TeacherRepository` (owns workload policy, eligibilities, slot prefs), `TeachingAssignmentRepository` (incl. `locked_lessons`), `SchedulingRuleProfileRepository`
- **`generation`:** `GenerationSnapshotRepository`, `GenerationJobRepository` (incl. native `SKIP LOCKED` & recovery queries), `GenerationJobAttemptRepository`
- **`timetable`:** `TimetableVersionRepository` (owns `scheduled_lessons` & JDBC-batched `scheduled_lesson_slots`), `TimetableValidationRepository`, `TimetablePublicationRepository`
- **`audit`:** `AuditEventRepository`

---

## 3. Pragmatic Handling of the 7-Column Composite FK (`scheduled_lesson_slots`)
**Problem:** Mapping a 7-column composite FK (`school_id, academic_year_id, timetable_version_id, scheduled_lesson_id, class_section_id, teacher_id, duration_periods`) as a Hibernate `@ManyToOne` with `@JoinColumns` creates awkward, brittle object graphs and slows batch writes.

**Recommended Strategy:**
- **Flyway owns and enforces** the exact 7-column composite FK, `CHECK (slot_offset >= 0 AND slot_offset < duration_periods)`, and `UNIQUE` collision constraints inside PostgreSQL.
- **Java writes `scheduled_lessons` + `scheduled_lesson_slots`** via explicit **JDBC batch inserts** (`JdbcClient` / `JdbcTemplate.batchUpdate`, e.g., batch size `250`) inside one atomic TX passing scalar UUID columns directly — zero Hibernate composite-key graph gymnastics and blazing fast insert of `1,096` occupancy rows!
- Hibernate maps `scheduled_lessons` cleanly for standard reads while `TimetableQueryService` uses flat **DTO record projections** (`JPQL` / `JdbcClient`) eliminating N+1 queries and lazy-loading leaks.

---

## 4. Preallocated UUIDv7 vs. Hibernate Generated IDs
- Do **not** assume a Hibernate-generated `@UuidGenerator(style = VERSION_7)` ID is populated before `persist()`!
- For **standard single-entity inserts**, Hibernate 7's `@UuidGenerator(style = UuidGenerator.Style.VERSION_7)` populates the ID cleanly on `persist()` before SQL `INSERT`.
- For **bulk JDBC parent-child inserts** (`scheduled_lessons` → `scheduled_lesson_slots`, `generation_snapshots` → `generation_jobs`), generate RFC 9562 UUIDv7 explicitly inside a tiny domain `IdGenerator` port before insert (so child rows immediately know parent `lessonId` without round-trips). Verify exact Hibernate/library choice during scaffolding (`ADR-0007`).

---

## 5. Performance, Locking & Exception Translation
- **Tenant-scoped queries only:** Every repository method on tenant tables requires `SchoolId` explicitly (zero public bare `findById(UUID)` on external services).
- **Optimistic & Pessimistic locking:** `@Version` (`version_lock`) on editable aggregates; native `SELECT ... FOR UPDATE` / `SKIP LOCKED` for assignment reconciliation, publication lock (`academic_years`), and job claiming.
- **Pagination:** Keyset or bounded `PageRequest` (`maxPageSize = 100`) on list/audit endpoints.
- **Zero N+1 & Lazy pitfalls:** Keep `spring.jpa.open-in-view=false`; fetch grid views with single joined projections.
- **DB Exception Translation:** Map `DataIntegrityViolationException` (`SQLState 23505` / `23503` / `23514` / `23P01` GiST exclusion) & `ObjectOptimisticLockingFailureException` strictly by **constraint name** into typed domain exceptions (`ConflictException`, `ValidationException`) — never leak raw SQL or table names to clients!

---

## Related Documentation
- [Database Design Overview](../04-database-design.md)
- [ADR-0007: UUIDv7](../adr/0007-database-identifier-strategy.md) | [ADR-0008: Composite Keys](../adr/0008-relational-integrity-and-tenant-isolation.md)
