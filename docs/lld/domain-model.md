# Domain Model & Value Objects — iSM Timetables

**Document Status:** `PROPOSED` (Phase 4 Design)

---

## 1. Classification Rules (Why Not 1 Class per Table)

| Kind | Meaning | Java Representation | Mutability |
| --- | --- | --- | --- |
| **Aggregate Root** | Consistency boundary enforcing invariants + `@Version` | Standard Java class | Controlled mutability via domain methods |
| **Domain Entity** | Identity-bearing object inside an aggregate | Standard Java class | Controlled |
| **Value Object** | Identity-less concept validated on construction | **Java 21 `record`** | **Strictly immutable** |
| **Persistence Entity** | Hibernate ORM row mapping (`persistence` pkg) | Mutable class *(never a `record`!)* | ORM-managed |
| **DTO / Command / Query** | Boundary data transfer | **Java 21 `record`** | **Strictly immutable** |
| **Domain / App Service** | Stateless orchestration / multi-aggregate policy | Spring bean (or pure class in `scheduler`) | Stateless, thread-safe |
| **Result / State Union** | Exhaustive typed outcome without throwing | **Java 21 `sealed interface` + `record`s** | Immutable |

> **Rule:** Never use Java `record`s as mutable JPA `@Entity` classes (Hibernate proxies and dirty-checking require non-final mutable fields and a no-arg constructor).

---

## 2. Core Value Objects (Pragmatic Selection — No Pointless Wrappers)

| Value Object | Wraps / Fields | Invariant Enforced in Compact Constructor | Prevents This Real Bug |
| --- | --- | --- | --- |
| `SchoolId` | `UUID value` | Non-null | Swapping `schoolId` with `teacherId` / `yearId` in 6-arg methods |
| `AcademicYearId` | `UUID value` | Non-null | Passing `classId` where `yearId` expected |
| `TeacherId` | `UUID value` | Non-null | Mixing teacher IDs with user IDs (`BR-003`) |
| `ClassSectionId` | `UUID value` | Non-null | Mixing standard IDs with class section IDs |
| `SubjectId` | `UUID value` | Non-null | Argument transposition |
| `TimeSlotId` | `UUID value` | Non-null | Mixing `sequence_no` ints with UUID slot IDs |
| `GenerationJobId` | `UUID value` | Non-null | Mixing job IDs with snapshot/version IDs |
| `TimetableVersionId` | `UUID value` | Non-null | Mixing candidate IDs with publication IDs |
| `WeeklyPeriodCount` | `int value` | `value >= 0` | Negative period counts |
| `LessonDuration` | `int periods` | `1 <= periods <= 3` | Zero-duration or 10-period corrupt blocks |
| `LessonBlockSpecification` | `LessonDuration duration, int count` | `count > 0` | Zero/negative block counts (`BR-005`) |
| `WorkloadLimit` | `int maxDaily, int maxWeekly, Integer exactTarget, Integer preferredTarget, Integer minFreeDay, Integer minFreeWeek, Integer maxConsecutive` | Non-negative; `exactTarget <= maxWeekly` if present | Impossible cap/target combos (`OQ-001`) |
| `SchedulingConfigRevision` | `long value` | `value >= 0` | Confusing config revision with content revision! |
| `ContentRevision` | `long value` | `value >= 1` | Passing `configRevision` where `contentRevision` expected! |
| `DateRange` | `LocalDate startInclusive, LocalDate endExclusive` *(nullable = open-ended)* | `endExclusive == null \|\| startInclusive.isBefore(endExclusive)` | Inverted/empty publication ranges |

*(Skipped wrappers that add boilerplate without safety: `TeacherName`, `SchoolAddress`, `ReasonText`, `ColorHex` — plain validated Strings via Bean Validation suffice.)*

---

## 3. Aggregate Roots & Domain Concepts

| Concept | Classification | Owning Module | Notes |
| --- | --- | --- | --- |
| `User` | Aggregate Root | `identity` | Global account; holds hashed password & active flag |
| `SchoolMembership` | Aggregate Root | `identity` | Links `User` ↔ `School` + role + optional `TeacherId` |
| `School` | Aggregate Root | `schoolconfig` | Tenant root; owns `schedulingConfigRevision` & `SchoolSettings` |
| `AcademicYear` | Aggregate Root | `schoolconfig` | Owns `AcademicTerm` list, `WorkingDayLayout`, and `TimeSlot`s |
| `Standard` | Aggregate Root | `schoolconfig` | Grade level (`Standard V`) |
| `ClassSection` | Aggregate Root | `schoolconfig` | `V-G1` (`divisionLabel` attribute; **locking root for assignment write skew!**) |
| `Subject` | Aggregate Root | `schoolconfig` | Unique-per-school code catalog |
| `SubjectRequirement` | Aggregate Root | `schoolconfig` | `STANDARD` default OR complete `CLASS_OVERRIDE`; owns `LessonBlockSpecification`s |
| `Teacher` | Aggregate Root | `schoolconfig` | Permanent staff identity (immutable UUID, non-unique name; `isPrincipalProfile` unified model!) |
| `TeacherWorkloadPolicy` | Entity (year-scoped) | `schoolconfig` | Holds `WorkloadLimit` for `(school, year, teacher)` |
| `TeacherAvailability` | Value/Rule Matrix | `schoolconfig` | Unified `UNAVAILABLE` / `PREFERRED` / `ADMIN_FREE_REQUIRED` slot prefs |
| `TeachingAssignment` | Aggregate Root | `schoolconfig` | Links `(classSection, subject, teacher, allocatedWeeklyPeriods)` |
| `SchedulingRuleProfile` | Aggregate Root | `schoolconfig` | Soft weights (`CON-S01..S10`) & validated params |
| `LockedLesson` | Entity | `schoolconfig` | Pinned `(assignment, startSlot, duration)` |
| `GenerationSnapshot` | Immutable Record/Entity | `generation` | Frozen config + SHA-256 + schema version |
| `GenerationJob` | Aggregate Root | `generation` | State machine enforcing `BR-022`; owns `GenerationJobAttempt` lifecycle rows |
| `TimetableVersion` | Aggregate Root | `timetable` | Owns `ScheduledLesson`s & materialized `LessonOccupancy` rows (`contentRevision`!) |
| `TimetableValidation` | Immutable Record | `timetable` | Binds `(contentRevision, configRevision, validatorVersion, violations)` |
| `TimetablePublication` | Aggregate Root | `timetable` | `WHOLE_SCHOOL` `DateRange` history & status |
| `AuditEvent` | Immutable Record | `audit` | Non-PII security/business log |

*(Note: `Principal` is **not** a separate entity — it is a `User` holding `SchoolMembership(role = PRINCIPAL)` optionally linked to a `Teacher(isPrincipalProfile = true)`!)*

---

## 4. Representative Sealed Interface Example (No Exception Abuse for Outcomes)

```java
// Illustrative Java 21 contract (not a source file)
public sealed interface SolveOutcome permits
    SolveOutcome.Optimal,
    SolveOutcome.Feasible,
    SolveOutcome.TimedOutWithIncumbent,
    SolveOutcome.TimedOutNoSolution,
    SolveOutcome.Infeasible,
    SolveOutcome.SolverError,
    SolveOutcome.Cancelled {

    record Optimal(List<SchedulingCandidate> candidates, SolverMetrics metrics) implements SolveOutcome {}
    record Feasible(List<SchedulingCandidate> candidates, SolverMetrics metrics) implements SolveOutcome {}
    record TimedOutWithIncumbent(List<SchedulingCandidate> candidates, SolverMetrics metrics) implements SolveOutcome {}
    record TimedOutNoSolution(SolverMetrics metrics, List<String> diagnostics) implements SolveOutcome {}
    record Infeasible(List<String> diagnostics) implements SolveOutcome {}
    record SolverError(String code, String safeDetail) implements SolveOutcome {}
    record Cancelled(SolverMetrics metrics) implements SolveOutcome {}
}
```
Java 21 exhaustive `switch` expressions force the persistence mapper to handle **every single outcome** at compile time — eliminating forgotten branches!

---

## Related Documentation
- [Core Domain Class Diagram](../diagrams/lld-domain-class-diagram.md)
- [Database Data Dictionary](../database/data-dictionary.md)
