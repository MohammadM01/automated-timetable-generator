# LLD Diagram: Timetable Version Lifecycle State Machine

**Document Status:** `PROPOSED` (Phase 4)

## 1. Purpose
Shows all valid `timetable_versions.version_kind` states and transitions, highlighting where edits are permitted, when revalidation is required, and why published history stays immutable.

## 2. Mermaid Diagram

```mermaid
stateDiagram-v2
    [*] --> CANDIDATE: TX3 Verified solver output (GENERATION)
    CANDIDATE --> DRAFT: Clone / begin manual edit
    [*] --> DRAFT: Create blank manual draft

    CANDIDATE --> PUBLISHED: Atomic publish (both revs match + valid + GiST)
    DRAFT --> DRAFT: Manual swap (contentRev++, clears stale validatedConfigRev)
    DRAFT --> PUBLISHED: Validate/Revalidate + atomic publish

    PUBLISHED --> SUPERSEDED: Replaced by newer ACTIVE publication
    PUBLISHED --> PUBLISHED: Rollback target re-published via new publication row
    SUPERSEDED --> ARCHIVED: Optional archival policy (OQ-009)
    CANDIDATE --> ARCHIVED: Unselected / expired (eligible for purge per OQ-009)
    DRAFT --> ARCHIVED: Abandoned draft

    ARCHIVED --> [*]
```

## 3. Walkthrough
1. Verified solver outputs arrive as **`CANDIDATE`** (already checked by `DefaultScheduleValidator`).
2. Manual swaps/edits operate **only** on **`DRAFT`** (cloning a `CANDIDATE` if needed), bumping `contentRevision` and requiring fresh validation.
3. Promoting to **`PUBLISHED`** freezes historical display labels (`BR-021`) and inserts an `ACTIVE`/`SCHEDULED` row in `timetable_publications`.
4. Subsequent replacements move prior active version to **`SUPERSEDED`** — never erasing history (`ON DELETE RESTRICT`).

## 4. Design Decisions
- Forbidden: mutating `PUBLISHED`, `SUPERSEDED`, or `ARCHIVED` directly (`409 IMMUTABLE_VERSION`).
- Forbidden: publishing without `validatedContentRev == contentRev` AND `validatedConfigRev == liveConfigRev` (`BR-019`, `BR-020`).

## 5. Failure Scenarios
- Trying to roll back to `V1` creates a **new** `timetable_publications` record + audit event while keeping `V2`'s superseded history intact.

## 6. Interview Explanation
*"Only `DRAFT` versions are mutable. Once published, a timetable's lessons and display labels freeze permanently — future changes happen in a cloned draft and promote atomically via `timetable_publications`."*
