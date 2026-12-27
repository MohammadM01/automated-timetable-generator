# LLD Diagram: Timetable Publication Sequence

**Document Status:** `PROPOSED` (Phase 4 — `academic_years FOR UPDATE` + Both Revisions Checked)

## 1. Purpose
Shows exact bean calls, lock order, revision verification, frozen label capture, and open-ended `daterange` cutover inside the atomic publication transaction.

## 2. Mermaid Diagram

```mermaid
sequenceDiagram
    actor Principal
    participant Ctrl as PublicationController
    participant Pub as PublicationService
    participant Pol as PublicationPolicy
    participant DB as PostgreSQL
    participant Aud as AuditService

    Principal->>Ctrl: POST /timetables/{versionId}/publish (Idempotency-Key, effectiveRange)
    Ctrl->>Pub: publish(TenantContext, PublishTimetableCommand)
    rect rgb(235, 245, 255)
        Note over Pub,DB: Single Atomic TX — Global Lock Order
        Pub->>DB: SELECT schools FOR SHARE (live schedulingConfigRevision)
        Pub->>DB: SELECT academic_years FOR UPDATE (authoritative publish lock)
        Pub->>DB: SELECT timetable_versions FOR UPDATE (contentRevision, versionKind)
        Pub->>DB: SELECT latest timetable_validations (valid, both revisions)
        Pub->>Pol: assertEligibleForPublish(version, validation, liveConfigRev)
        alt Stale config rev OR content rev mismatch OR invalid
            Pub-->>Ctrl: 409 STALE_CANDIDATE / VALIDATION_STALE
        else Eligible
            Pub->>DB: SELECT active/scheduled timetable_publications (WHOLE_SCHOOL)
            Pub->>Pol: computeCutoverUpdate(existing, newRange)
            Pub->>DB: Truncate/SUPERSEDE prior row + INSERT new timetable_publications (GiST check)
            Pub->>DB: Freeze historical labels + mark version PUBLISHED
            Pub->>Aud: record(TIMETABLE_PUBLISHED) [same TX]
            Pub->>DB: COMMIT
        end
    end
    Ctrl-->>Principal: 200 OK (publicationId, effectiveRange)
```

## 3. Walkthrough
1. Lock order strictly follows `schools (FOR SHARE)` → `academic_years (FOR UPDATE)` → `timetable_versions (FOR UPDATE)`.
2. `PublicationPolicy` confirms `isValid == true`, `validatedContentRev == contentRev`, and `validatedConfigRev == liveConfigRev`.
3. Existing open-ended `ACTIVE` range `[Jun 15, )` is truncated cleanly to `[Jun 15, Oct 1)` or marked `SUPERSEDED` (immediate replace), guarded by GiST `ex_pub_no_overlap`.
4. Historical display labels freeze (`BR-021`) and `audit_events` commits atomically.

## 4. Design Decisions
- Locking `academic_years FOR UPDATE` serializes concurrent publishes even when **zero** active publication row exists yet!
- Cancelling a future `SCHEDULED` row extends its predecessor **only up to the next scheduled publication's start date** (or open-ended if no successor exists), unless the principal explicitly confirms leaving a gap (`leaveGap = true`). Example: with `A [Jan 1, Apr 1)`, `B [Apr 1, Jul 1)`, `C [Jul 1, )`, cancelling `B` extends `A` to `[Jan 1, Jul 1)` leaving `C` intact.

## 5. Failure Scenarios
- Concurrent scheduling edit arrives mid-TX → `schools FOR SHARE` blocks/detects revision mismatch → `409 STALE_CANDIDATE`, prior live timetable untouched.

## 6. Interview Explanation
*"We never lock a non-existent row. Locking `academic_years FOR UPDATE` serializes first-time and concurrent publishes deterministically, checks both `contentRevision` and `schedulingConfigRevision`, enforces non-overlapping `daterange`s with GiST, and freezes labels atomically."*
