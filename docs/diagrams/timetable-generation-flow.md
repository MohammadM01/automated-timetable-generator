# Diagram: Timetable Generation Flow

**Document Status:** `PROPOSED`

## 1. Purpose
Traces a complete asynchronous timetable generation request from principal click through pre-validation, immutable snapshot creation, bounded worker solving, independent verification, and candidate polling.

## 2. Mermaid Diagram

```mermaid
sequenceDiagram
    actor Principal
    participant SPA as React SPA
    participant API as Generation Controller
    participant Pre as Pre-Generation Validator
    participant DB as PostgreSQL
    participant Worker as Bounded Worker
    participant Solver as OR-Tools CP-SAT
    participant IndVal as Independent Validator

    Principal->>SPA: Click Generate Timetable
    SPA->>API: POST /api/v1/generation-jobs (Idempotency-Key)
    API->>Pre: Validate tenant config & lock conflicts
    alt Invalid input
        Pre-->>API: Diagnostic errors
        API-->>SPA: 422 Unprocessable Entity (no job created)
    else Valid input
        API->>DB: TX1: Insert immutable snapshot + QUEUED job
        DB-->>API: jobId committed
        API-->>SPA: 202 Accepted (jobId, QUEUED)
    end

    par Client polls status
        SPA->>API: GET /api/v1/generation-jobs/{jobId}
        API->>DB: Read job status & outcome
        API-->>SPA: status / progress / outcomes
    and Background execution (NO long DB TX)
        Worker->>DB: TX2: Claim QUEUED job (FOR UPDATE SKIP LOCKED + lease)
        DB-->>Worker: job + immutable snapshot + attempt_no
        Worker->>Solver: Solve snapshot within time budget & stop signal
        Solver-->>Worker: Raw solver status + candidate(s)
        alt Has candidate solution(s)
            Worker->>IndVal: Check all CON-H01..H20 independently
            IndVal-->>Worker: Pass / Violation report
        end
        Worker->>DB: TX3: Fencing check (attempt_no + lease_owner) + save candidates & outcome
        DB-->>Worker: Committed (or 0 rows if stale)
    end
```

## 3. Step-by-Step Walkthrough
1. Principal submits generation with an `Idempotency-Key` header.
2. Pre-generation validator checks completeness, block totals, capacity bounds, and lock collisions before allocating compute.
3. Invalid configs return `422` immediately without creating a job.
4. Valid configs commit an immutable snapshot + `QUEUED` job atomically (`TX1`) and return `202 Accepted`.
5. A bounded worker claims the job via `FOR UPDATE SKIP LOCKED` (`TX2`), releasing the DB connection before solving.
6. CP-SAT runs purely in memory on the frozen snapshot with a time budget and cancellation callback.
7. Every produced solution is verified independently (`IndVal`) against all hard constraints.
8. `TX3` verifies the fencing token (`attempt_no` + `lease_owner`) and stores verified candidates + explicit outcome classification.

## 4. Component Responsibilities
- **Pre-Generation Validator:** Fast necessary-condition checks & actionable user diagnostics.
- **Snapshot + Job Store:** Atomic immutability & idempotency (`UNIQUE (school_id, idempotency_key)`).
- **Worker + Solver:** CPU-bounded execution outside HTTP threads and DB transactions.
- **Independent Validator:** Zero-shared-code safety net blocking invalid publications.

## 5. Key Design Decisions
- **Zero DB transactions held during solve** (`TX2` and `TX3` are short milliseconds-scale transactions).
- Immutable snapshot guarantees mid-solve configuration edits never corrupt running jobs (`BR-012`).
- Timeout without solution maps to `TIMED_OUT_NO_SOLUTION` — never `INFEASIBLE` (`BR-009`).

## 6. Failure Scenarios
- Double-click on Generate → identical `Idempotency-Key` returns existing job ID.
- Second concurrent job for same school → rejected (`409`) by per-tenant concurrency cap (`1` default).
- Independent validator catches a bug → candidate discarded, outcome `SOLVER_ERROR`, incident logged.

## 7. Short Interview Explanation
*"Generation is split into three short DB transactions around an in-memory solve: TX1 atomically freezes inputs and queues the job, TX2 claims it with a lease and releases the connection, CP-SAT + an independent validator run with zero locks held, and TX3 commits results only if our fencing token still owns the lease."*
