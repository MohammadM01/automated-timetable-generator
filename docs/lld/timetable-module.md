# Timetable Management Module LLD — iSM Timetables

**Document Status:** `PROPOSED` (Phase 4 Design — Illustrative Java Signatures Only)  
**Module:** `timetable` | **Owned Tables:** `timetable_versions`, `scheduled_lessons`, `scheduled_lesson_slots`, `timetable_validations`, `timetable_publications`  
*(Authoritative publication lookup = **`timetable_publications`**; NO `publication_pointers` table!)*

---

## 1. Core Classes & Responsibilities

```java
public interface TimetablePersistencePort {
    // Called inside generation TX3 (same transaction as fencing check!)
    List<TimetableVersionId> persistVerifiedCandidates(
        SchoolId schoolId, AcademicYearId yearId, GenerationJobId jobId,
        UUID snapshotId, SchedulingConfigRevision sourceRev,
        List<ValidatedCandidate> candidates);
}

public class LectureSwapService {
    // Draft-only (rejects PUBLISHED/SUPERSEDED -> 409 IMMUTABLE_VERSION)
    // Swaps two lessons atomically, rewrites scheduled_lesson_slots, bumps contentRevision,
    // runs ScheduleValidator (hard violation rolls back w/ 422!), clears stale validatedConfigRevision
    public SwapResult swapLessons(TenantContext ctx, TimetableVersionId versionId, SwapCommand cmd);
}

public class TimetableValidationService {
    // Explicit revalidation against live rules (AC-028): validates in memory, persists timetable_validations
    public TimetableValidation revalidateAgainstCurrentConfig(TenantContext ctx, TimetableVersionId versionId);
}

public class PublicationService {
    // Global lock order: schools (FOR SHARE) -> academic_years (FOR UPDATE) -> timetable_versions (FOR UPDATE)
    // Checks: WHOLE_SCHOOL scope, is_valid, validated_content_revision == content_revision,
    //         validated_config_revision == schools.scheduling_config_revision,
    //         effective_range non-overlapping (GiST ex_pub_no_overlap)
    // Freezes historical labels (BR-021) + writes audit_events
    public PublicationResult publish(TenantContext ctx, PublishTimetableCommand cmd);
    public CancelPublicationResult cancelScheduledPublication(
        TenantContext ctx, UUID publicationId, CancelPublicationCommand cmd);
    public PublicationResult rollbackToVersion(TenantContext ctx, TimetableVersionId targetVersionId, PublishMetadata meta);
}

public class TimetableQueryService {
    // Read-only DTO projections: master, class, combined classes, teacher, combined teachers, free teachers
    public MasterTimetableDto getActivePublished(TenantContext ctx, AcademicYearId yearId, LocalDate onDate);
    public ClassTimetableDto getClassView(TenantContext ctx, TimetableVersionId versionId, ClassSectionId classId);
    public TeacherTimetableDto getTeacherView(TenantContext ctx, TimetableVersionId versionId, TeacherId teacherId);
    public FreeTeachersDto getFreeTeachers(TenantContext ctx, TimetableVersionId versionId, TimeSlotId slotId);
}
```

---

## 2. Lifecycle & Allowed State Transitions

- **`VersionKind`:** `CANDIDATE` → `DRAFT` (editable copy or direct draft) → `PUBLISHED` → `SUPERSEDED` → `ARCHIVED`.
- **Forbidden Transitions:**
  - Editing `PUBLISHED`, `SUPERSEDED`, or `ARCHIVED` directly → **`409 IMMUTABLE_VERSION`** (must clone into new `DRAFT`).
  - Publishing any version whose latest `timetable_validations` is missing, failed, or mismatched on **either** `content_revision` OR `scheduling_config_revision` → **`409 STALE_CANDIDATE` / `409 VALIDATION_STALE`**.
  - Direct deletion of any version referenced by `timetable_publications` (`ON DELETE RESTRICT`).

---

## 3. Publication Scope, Multiple Future Publications & Gap Prevention (V1.0)
- **Scope:** Locked strictly to **`WHOLE_SCHOOL`** per `(school_id, academic_year_id)` in V1.0.
- **Immediate replacement (`newStart <= oldStart`):** Inside `academic_years FOR UPDATE`, prior overlapping `ACTIVE`/`SCHEDULED` row is marked `SUPERSEDED` (excluded from GiST), new row inserted.
- **Open-ended cutover (`newStart > oldStart`):** Truncates existing `[Jun 15, )` to `[Jun 15, Oct 1)`, inserts new `SCHEDULED` row `[Oct 1, )`, and links `replaced_by_publication_id` atomically.
- **Cancelling a `SCHEDULED` publication with multiple future publications (Phase 5 Carry-Forward Fix!):**
  Suppose the active/scheduled timeline contains:
  - **Publication A:** `[2026-01-01, 2026-04-01)` *(truncated predecessor)*
  - **Publication B:** `[2026-04-01, 2026-07-01)` *(`SCHEDULED` — being cancelled)*
  - **Publication C:** `[2026-07-01, )` *(`SCHEDULED` — next future publication)*

  When `B` is cancelled, **`A` MUST extend ONLY up to `min(nextSuccessor.lower(), ∞)` = `2026-07-01` (`[2026-01-01, 2026-07-01)`), leaving `C [2026-07-01, )` completely intact!** It must **never** blindly reopen `A` indefinitely!

| Scenario | Behavior Under `academic_years FOR UPDATE` |
| --- | --- |
| **Immediate replacement** | Old row → `SUPERSEDED`; new row inserted covering `[newStart, newEndOrInfinity)`. |
| **Cancel intermediate future pub (`B` before `C`)** | `B` → `CANCELLED`. If `leaveGap == false` and predecessor `A` exists, extend `A`'s upper bound strictly to `nextScheduled.lower()` (`2026-07-01`). `C` remains untouched. |
| **Cancel final future pub (`C`, no successor)** | `C` → `CANCELLED`. If `leaveGap == false` and predecessor `B` exists, restore `B`'s upper bound to `infinity` (`[2026-04-01, )`). |
| **No predecessor available** | Earliest `SCHEDULED` row → `CANCELLED`; dates before next publication remain unscheduled (reported explicitly in response). |
| **Explicitly authorized timetable gap** | Principal explicitly passes `leaveGap = true` (confirmation flag); predecessor is **not** extended, leaving the cancelled window intentionally unscheduled. |
| **Concurrent publication edit/cancel** | Serialized by `schools (FOR SHARE)` → `academic_years (FOR UPDATE)` → `timetable_publications` `@Version` + GiST `ex_pub_no_overlap`; stale concurrent requests fail with `409 PUBLICATION_CONFLICT`. |

---

## 4. Testing Strategy
- Unit tests for `PublicationPolicy` (gap prevention, cutover math, revision mismatch, immutability checks).
- Integration tests covering `DB-IT-010`–`DB-IT-017`, `DB-IT-026`–`DB-IT-029` (multi-period occupancy, stale publish block, concurrent publish, GiST overlap, frozen historical labels).

---

## Related Documentation
- [Timetable Class Diagram](../diagrams/lld-timetable-class-diagram.md)
- [Timetable Publication Sequence](../diagrams/lld-publication-sequence.md)
- [Timetable Lifecycle State Machine](../diagrams/lld-timetable-state-machine.md)
