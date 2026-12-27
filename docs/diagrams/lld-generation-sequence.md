# LLD Diagram: End-to-End Asynchronous Generation Sequence

**Document Status:** `PROPOSED` (Phase 4 — Explicit TX1 / TX2 / No-TX / TX3 Boundaries)

## 1. Purpose
Traces the exact Java bean interactions and PostgreSQL transaction boundaries during timetable generation — proving CP-SAT never holds a DB transaction and never touches PostgreSQL directly.

## 2. Mermaid Diagram

```mermaid
sequenceDiagram
    actor Principal
    participant Ctrl as GenerationJobController
    participant App as GenerationApplicationService
    participant Pre as PreGenerationValidator
    participant Snap as GenerationSnapshotFactory
    participant DB as PostgreSQL
    participant Wrk as GenerationWorker
    participant Claim as GenerationJobClaimService
    participant Eng as CpSatSchedulingEngine
    participant Val as DefaultScheduleValidator
    participant Persist as GenerationResultPersistenceService
    participant TT as TimetablePersistencePort

    Principal->>Ctrl: POST /generation-jobs (Idempotency-Key)
    Ctrl->>App: submitGeneration(TenantContext, request)
    rect rgb(235, 245, 255)
        Note over App,DB: TX1 — REPEATABLE READ (single MVCC snapshot)
        App->>Pre: validate(schoolId, yearId)
        Pre-->>App: OK (else 422, no job created)
        App->>Snap: capture(schoolId, yearId, rev)
        App->>DB: Insert generation_snapshots + QUEUED generation_jobs + audit
    end
    Ctrl-->>Principal: 202 Accepted (jobId, QUEUED)

    rect rgb(235, 255, 240)
        Note over Wrk,DB: TX2 — READ COMMITTED (releases conn immediately!)
        Wrk->>Claim: claimNextQueuedJob(workerId, lease)
        Claim->>DB: SKIP LOCKED -> RUNNING, attempt++, token++, insert attempt row
        Claim-->>Wrk: ClaimedGenerationJob
    end

    Note over Wrk,Val: NO DATABASE TRANSACTION OPEN
    Wrk->>Eng: solve(problem, options, cancellation)
    Eng-->>Wrk: SolveOutcome (candidates / infeasible / timeout / error)
    opt Has candidate(s)
        Wrk->>Val: validate(problem, candidate)
        Val-->>Wrk: ValidationResult (zero OR-Tools imports)
    end

    rect rgb(255, 248, 230)
        Note over Wrk,DB: TX3 — READ COMMITTED (fencing-checked)
        Wrk->>Persist: persistTerminalResult(claimed, outcome, validation)
        Persist->>DB: Conditional UPDATE WHERE token & lease_owner match
        opt Verified SUCCEEDED
            Persist->>TT: persistVerifiedCandidates(...) [JDBC batch slots]
        end
        Persist->>DB: Close mutable attempt row + audit
    end
```

## 3. Walkthrough
1. `TX1` (`REPEATABLE READ`) prevents mixed-revision snapshots and atomically enqueues the job.
2. `TX2` (`SKIP LOCKED`) claims the job and immediately releases the JDBC connection.
3. Solver adapter + independent validator execute purely in memory (zero DB locks).
4. `TX3` checks `fencing_token` + `lease_owner` before writing verified candidates and closing the mutable attempt row.

## 4. Design Decisions
- Zero solver writes directly to PostgreSQL — `GenerationResultPersistenceService` + `TimetablePersistencePort` own persistence.
- `Principal` authorization resolved before `TX1` via `TenantContextResolver`.

## 5. Failure Scenarios
- Stale worker hits `TX3` → conditional `UPDATE` matches `0` rows → result discarded safely.
- `DefaultScheduleValidator` rejects a candidate → outcome becomes `FAILED` / `SOLVER_ERROR` (`INDEPENDENT_VALIDATION_FAILED`).

## 6. Interview Explanation
*"Notice the three tiny colored transaction boxes separated by an unlocked solver phase: `TX1` freezes config with `REPEATABLE READ`, `TX2` claims with `SKIP LOCKED`, the solve + independent validator hold zero DB connections, and `TX3` commits only if our fencing token still owns the job."*
