# Diagram: Asynchronous Generation API Sequence

**Document Status:** `PROPOSED` (Phase 5)

## 1. Purpose
Shows the HTTP contract lifecycle for submitting, polling, cancelling, and retrieving candidates from a PostgreSQL-backed CP-SAT generation job — with zero DB transaction held during solving.

## 2. Mermaid Diagram

```mermaid
sequenceDiagram
    actor Principal
    participant SPA as React SPA
    participant API as GenerationJobController
    participant DB as PostgreSQL
    participant Worker as GenerationWorker + CP-SAT

    Principal->>SPA: Click Generate Timetable
    SPA->>API: POST /generation-jobs (Idempotency-Key, expectedConfigRevision=12)
    API->>DB: Pre-validation (read-only)
    alt Invalid config (e.g., missing assignment)
        API-->>SPA: 422 PRE_GENERATION_FAILED (no job row created!)
    else Valid config
        API->>DB: TX1 REPEATABLE READ (snapshot + QUEUED job + audit)
        API-->>SPA: 202 Accepted (Location: /generation-jobs/{id}, Retry-After: 2)
    end
    Worker->>DB: TX2 FOR UPDATE SKIP LOCKED (claim + attempt=1 + token=1)
    Note over Worker: DB TX CLOSED during native OR-Tools solve + independent validator!
    loop Poll every 2-5 s
        SPA->>API: GET /generation-jobs/{id}
        API->>DB: Read status/outcome/stage
        API-->>SPA: 200 OK (status=RUNNING, stage=SOLVING)
    end
    opt Principal cancels
        SPA->>API: POST /generation-jobs/{id}/cancellation
        API->>DB: UPDATE status=CANCEL_REQUESTED
        API-->>SPA: 202 Accepted (CANCEL_REQUESTED)
    end
    Worker->>DB: TX3 conditional UPDATE (fencing_token=1) + save candidates + close attempt
    SPA->>API: GET /generation-jobs/{id}
    API-->>SPA: 200 OK (SUCCEEDED / FAILED / CANCELLED + outcome)
    SPA->>API: GET /generation-jobs/{id}/candidates
    API-->>SPA: 200 OK (verified candidate summaries)
```

## 3. Walkthrough
1. Pre-validation fails fast (`422`) without polluting `generation_jobs`.
2. Valid requests capture an atomic `REPEATABLE READ` snapshot + `QUEUED` job (`202 Accepted`).
3. Background worker claims via `SKIP LOCKED`, closes DB TX, runs native CP-SAT + independent validator, then commits via fencing-checked `TX3`.
4. Polling always returns `200 OK` for tenant-owned jobs — even when `outcome = INFEASIBLE`.

## 4. Component Responsibilities
- **API Controller:** Accepts bounded presets (`FAST`/`BALANCED`/`THOROUGH`) + `Idempotency-Key`.
- **Worker:** Separate Spring bean keeping DB connections free during solves.

## 5. Failure Behavior
- Expired browser session does **not** kill the worker job. Re-login + `GET /generation-jobs` reattaches seamlessly.

## 6. Key Engineering Decisions
- Stage-based progress avoids misleading percentage bars; `BR-022` prevents illegal `(status, outcome)` pairs.

## 7. Interview Explanation
*"`POST /generation-jobs` returns `202` with `Location` after `TX1` freezes an immutable snapshot. Polling always returns `200` with separated `status` and `outcome` so `INFEASIBLE` isn't confused with an HTTP `500` crash."*
