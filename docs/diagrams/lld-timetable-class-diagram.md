# LLD Diagram: Timetable Version & Publication Class Diagram

**Document Status:** `PROPOSED` (Phase 4 — Authoritative `timetable_publications`, No Pointer Table)

## 1. Purpose
Shows `timetable` module aggregates, services, occupancy writing, validation binding, and publication lifecycle enforcing `BR-013`, `BR-019`, `BR-020`, and `BR-021`.

## 2. Mermaid Diagram

```mermaid
classDiagram
    class TimetableVersion {
        +TimetableVersionId id
        +VersionKind kind
        +SchedulingConfigRevision sourceConfigRev
        +SchedulingConfigRevision validatedConfigRev
        +ContentRevision contentRev
        +long versionLock
        +assertEditable()
    }
    class ScheduledLesson {
        +UUID id
        +ClassSectionId classSectionId
        +TeacherId teacherId
        +TimeSlotId startSlotId
        +LessonDuration duration
    }
    class LessonOccupancy {
        +TimeSlotId timeSlotId
        +int slotOffset
        +ClassSectionId classSectionId
        +TeacherId teacherId
        +LessonDuration duration
    }
    class TimetableValidation {
        +UUID id
        +ContentRevision validatedContentRev
        +SchedulingConfigRevision validatedConfigRev
        +boolean valid
        +int hardViolationCount
    }
    class TimetablePublication {
        +UUID id
        +String timetableScope
        +DateRange effectiveRange
        +PublicationStatus status
        +UUID validationRecordId
    }
    class LectureSwapService {
        +swapLessons(TenantContext, TimetableVersionId, SwapCommand) SwapResult
    }
    class TimetableValidationService {
        +revalidateAgainstCurrentConfig(TenantContext, TimetableVersionId) TimetableValidation
    }
    class PublicationService {
        +publish(TenantContext, PublishTimetableCommand) PublicationResult
        +cancelScheduledPublication(TenantContext, UUID) void
        +rollbackToVersion(TenantContext, TimetableVersionId, PublishMetadata) PublicationResult
    }
    class PublicationPolicy {
        +assertEligibleForPublish(version, validation, liveRev)
        +computeCutoverUpdate(existing, newRange)
    }

    TimetableVersion "1" *-- "0..*" ScheduledLesson : contains
    ScheduledLesson "1" *-- "1..3" LessonOccupancy : occupies
    TimetableVersion "1" --> "0..*" TimetableValidation : validatedBy
    TimetableVersion "1" --> "0..*" TimetablePublication : publishedAs
    TimetableValidation "1" --> "0..*" TimetablePublication : authorizes
    LectureSwapService ..> TimetableVersion : editsDraftOnly
    TimetableValidationService ..> TimetableValidation : creates
    PublicationService --> PublicationPolicy : enforces
    PublicationService ..> TimetablePublication : swapsAtomically
```

## 3. Walkthrough
- Editing a `DRAFT` via `LectureSwapService` rewrites `ScheduledLesson` + `LessonOccupancy` rows, increments `contentRev`, and clears stale `validatedConfigRev`.
- `PublicationService` consults `PublicationPolicy` under `schools FOR SHARE` → `academic_years FOR UPDATE` → `timetable_versions FOR UPDATE`, verifies both revisions match, freezes labels, and writes `TimetablePublication`.

## 4. Design Decisions
- Zero separate `publication_pointers` table — `timetable_publications` is the single authoritative record.
- `PUBLISHED`/`SUPERSEDED`/`ARCHIVED` versions reject direct edits (`assertEditable()`).

## 5. Failure Scenarios
- Editing a draft during revalidation → `validatedContentRev != contentRev` blocks stale publish (`409 VALIDATION_STALE`).

## 6. Interview Explanation
*"Validation records tie explicitly to both `contentRevision` and `configRevision`. Publishing checks both inside the `academic_years FOR UPDATE` transaction — editing a draft or changing teacher availability immediately invalidates publishing until revalidated."*
