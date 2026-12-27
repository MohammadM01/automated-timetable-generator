# Diagram: Timetable Publication Flow

**Document Status:** `PROPOSED` (Refined in Phase 2.1 — Hard Stale-Candidate Block & Revalidation)

## 1. Purpose
Shows how a verified timetable candidate is safely promoted to the active `PUBLISHED` timetable version inside one atomic transaction, **blocking stale candidates** until regenerated or explicitly revalidated against the current `schedulingConfigRevision`.

## 2. Mermaid Diagram

```mermaid
sequenceDiagram
    actor Principal
    participant SPA as React SPA
    participant API as Timetable Controller
    participant TT as Timetable Service
    participant IndVal as Independent Validator
    participant DB as PostgreSQL
    participant Aud as Audit Module

    Principal->>SPA: Open verified candidate C1
    alt C1 is STALE (validatedConfigRevision != live schedulingConfigRevision)
        Principal->>SPA: Click Revalidate (or Regenerate)
        SPA->>API: POST /api/v1/timetables/{versionId}/revalidate
        API->>TT: Load C1 + current live scheduling rules
        TT->>IndVal: Check C1 against live revision R_cur
        alt Hard rule violated under R_cur
            IndVal-->>TT: Violation list
            TT-->>API: 422 Cannot revalidate (show violations; publish stays blocked)
        else Valid under R_cur
            TT->>DB: TX: Save auditable validation record + set validatedConfigRevision = R_cur
            TT->>Aud: Append CANDIDATE_REVALIDATED event
            TT-->>API: 200 OK (now eligible for publish)
        end
    end

    Principal->>SPA: Click Publish (immediate or future effectiveFrom)
    SPA->>API: POST /api/v1/timetables/{versionId}/publish (Idempotency-Key, expectedPointerVersion, expectedConfigRevision)
    API->>TT: Publish C1 for authorized schoolId & scope
    TT->>DB: BEGIN TX: Lock publication_pointer & read live schedulingConfigRevision
    alt Candidate not validated or validatedConfigRevision != live revision
        TT-->>API: 409 STALE_CANDIDATE (publication blocked)
    else Concurrent pointer @Version mismatch
        TT-->>API: 409 VERSION_CONFLICT (reload latest state)
    else Overlapping effective date range in scope
        TT-->>API: 409 EFFECTIVE_SCOPE_CONFLICT
    else Eligible to publish
        TT->>DB: Freeze display labels (teacher/subject/class names) if not yet frozen
        TT->>DB: Transition prior PUBLISHED -> SUPERSEDED (when immediate)
        TT->>DB: Mark C1 PUBLISHED + update active publication_pointer (@Version++)
        TT->>Aud: Append TIMETABLE_PUBLISHED event
        TT->>DB: COMMIT TX
        DB-->>TT: Committed atomically
        TT-->>API: 200 OK (activeVersionId, effectiveFrom)
        API-->>SPA: Published confirmation (views & exports enabled)
    end
```

## 3. Step-by-Step Walkthrough
1. If a candidate's `validatedConfigRevision` lags behind live `schedulingConfigRevision`, the UI marks it `STALE` and disables direct publication (still inspectable).
2. The principal may regenerate or explicitly click **Revalidate**, which runs the independent validator against current rules and records an auditable validation event tied to `R_cur`.
3. Clicking **Publish** enters one short atomic DB transaction verifying: tenant ownership, passing independent validation, `validatedConfigRevision == live schedulingConfigRevision`, pointer `@Version`, and non-overlapping effective dates (`BR-013`).
4. On success, display labels are frozen (`BR-021`), the previous published version becomes `SUPERSEDED` (for immediate scope), the pointer swaps atomically, and an audit row is appended.

## 4. Component Responsibilities
- **Timetable Service:** Enforces stale-candidate blocking, revalidation orchestration, effective-scope exclusivity, and optimistic locking.
- **Independent Validator:** Re-checks candidate integrity against live rules when revalidating.
- **PostgreSQL:** Enforces atomic swap, `@Version`, and non-overlapping effective scope constraints.
- **Audit Module:** Immutable record of revalidations, publications, and rollbacks.

## 5. Key Design Decisions
- **A warning alone is insufficient** — stale candidates are strictly **blocked** from publishing until regenerated or revalidated (`BR-019`).
- **Cosmetic edits** do not bump `schedulingConfigRevision`; only scheduling-relevant edits do (`BR-018`).
- **Frozen labels** prevent live teacher/subject renames from silently rewriting historical exports (`BR-021`, `OQ-014`).

## 6. Failure Scenarios
- Concurrent scheduling-relevant edit commits between Revalidate and Publish → Publish TX detects `validatedConfigRevision != live` and aborts cleanly (`409`); prior published timetable stays live (`AC-029`).
- Duplicate publish click → idempotency key / `@Version` guarantees single transition (`AC-017`).

## 7. Short Interview Explanation
*"We never publish with just a warning. Every scheduling edit bumps `schedulingConfigRevision`, and publish atomically checks that the candidate's `validatedConfigRevision` matches live config plus the pointer's `@Version`. If anything shifted concurrently, the transaction aborts and the school's previous live timetable never breaks."*
