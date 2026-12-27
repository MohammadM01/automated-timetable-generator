# Generation Module LLD — iSM Timetables

**Document Status:** `PROPOSED` (Phase 4 Design — Illustrative Java Signatures Only)  
**Module:** `generation` | **Owned Tables:** `generation_snapshots`, `generation_jobs`, `generation_job_attempts`

---

## 1. End-to-End 10-Step Orchestration & Strict Transaction Boundaries

| Step | Owner | Transaction Boundary | Notes |
| ---: | --- | --- | --- |
| 1 | `GenerationJobController` | None | Bean Validation + extracts `Idempotency-Key` |
| 2 | `TenantContextResolver` + `SchoolAuthorizationService` | Read-only | Resolves `schoolId` from DB membership (`BR-002`) |
| 3 | `PreGenerationValidator` | Read-only (inside `TX1`) | Missing assignments, block sums, caps, 5-day vs `33/wk`, locks (`422`, **no job created!**) |
| 4 | `GenerationSnapshotFactory` | **`TX1` (`REPEATABLE READ`)** | Captures consistent MVCC snapshot + `schedulingConfigRevision` + SHA-256 (excludes contact PII) |
| 5 | `GenerationApplicationService` | **`TX1` (`REPEATABLE READ`)** | Checks idempotency (`UNIQUE (school_id, idempotency_key)` + fingerprint) & 1 active job/school; inserts `QUEUED` job + audit → returns `202` |
| 6 | `GenerationJobClaimService` | **`TX2` (`READ COMMITTED`)** | `FOR UPDATE SKIP LOCKED`, increments `attempt_no`/`fencing_token`, sets `lease_owner`/`lease_expires_at`, inserts **mutable attempt row** in `generation_job_attempts`, **releases DB conn!** |
| 7 | `GenerationWorker` → `SchedulingEngine` | **NO DB TX OPEN!** | Verifies SHA-256, builds `SchedulingProblem`, invokes CP-SAT adapter w/ read-only `CancellationToken` (while `GenerationWorker` retains `CancellationSource`) + `GenerationHeartbeatService` |
| 8 | `GenerationWorker` → `ScheduleValidator` | **NO DB TX OPEN!** | Runs **independent pure-Java validator** on every candidate (rejects any hard violation → `SOLVER_ERROR`) |
| 9 | `GenerationResultPersistenceService` | **`TX3` (`READ COMMITTED`)** | Conditional `UPDATE` verifying `(status, fencing_token, lease_owner)`, delegates candidate save to `TimetablePersistencePort`, closes attempt row, records audit |
| 10 | `GenerationStatusQueryService` | Read-only | Tenant-scoped polling DTO (`status`, `outcome`, `stopReason`, `failureReason`, progress) |

> **Spring Proxy Safety (Self-Invocation Avoidance):** `GenerationWorker` is a **separate Spring bean** invoking distinct transactional beans (`GenerationJobClaimService`, `GenerationHeartbeatService`, `GenerationResultPersistenceService`). A `@Transactional` method **never** calls another `@Transactional` method on `this`, eliminating silent proxy-bypass bugs and accidental long-running transactions!

---

## 2. Core Classes & Representative Signatures

```java
public class GenerationApplicationService {
    // @Transactional(isolation = Isolation.REPEATABLE_READ) — bounded retry on SQLState 40001
    public GenerationSubmissionResult submitGeneration(TenantContext ctx, GenerationRequest request);
}

public class GenerationJobClaimService {
    // @Transactional — uses FOR UPDATE SKIP LOCKED, inserts GenerationJobAttempt (mutable lifecycle row)
    public Optional<ClaimedGenerationJob> claimNextQueuedJob(String workerId, Duration leaseDuration);
}

public class GenerationHeartbeatService {
    // @Transactional — returns false if lease lost or CANCEL_REQUESTED detected
    public HeartbeatStatus renewLease(GenerationJobId jobId, long fencingToken, String workerId, Duration extendBy);
}

public class GenerationCancellationService {
    // @Transactional — QUEUED -> CANCELLED (USER_CANCELLED) OR RUNNING -> CANCEL_REQUESTED
    public CancellationResult requestCancellation(TenantContext ctx, GenerationJobId jobId);
}

public class GenerationRecoveryService {
    // @Scheduled sweeper — compares lease_expires_at against DB NOW(); closes attempt row & re-queues or fails
    public int recoverExpiredLeases();
}

public class GenerationResultPersistenceService {
    // @Transactional — fencing-checked TX3 commit (returns false & discards cleanly if stale worker!)
    public boolean persistTerminalResult(ClaimedGenerationJob claimed, SolveOutcome outcome, ValidationSummary validation);
}

public record GenerationResourcePolicy(
    int maxGlobalConcurrentJobs,   // dev baseline: 1 (OQ-010)
    int maxActiveJobsPerSchool,    // dev baseline: 1
    int maxSolverSearchWorkers,    // CP-SAT internal threads (separate from app workers!)
    Duration defaultTimeBudget,    // configurable (OQ-011)
    Duration maxAllowedTimeBudget,
    Duration leaseDuration,
    Duration heartbeatInterval,
    int maxAttempts                // default: 2 (infra crashes only)
) {}
```

---

## 3. Attempt History, Shutdown & Cancellation Semantics
- **`generation_job_attempts`:** **One mutable lifecycle row per attempt** — created on claim (`TX2`), updated **once** when finished/expired/cancelled, **never** deleted or overwritten by subsequent retries.
- **Cooperative Cancellation (Capability Separation):** `GenerationWorker` owns `CancellationSource` (with `requestCancel()`), polls `HeartbeatStatus.cancelRequested()` on a lightweight heartbeat schedule, and calls `cancellationSource.requestCancel()` — passing only the read-only `CancellationToken` (`isCancelled()`) into `SchedulingEngine.solve(...)`. Authenticated `POST /api/v1/generation-jobs/{jobId}/cancellation` updates DB state (`QUEUED` → `CANCELLED`, or `RUNNING` → `CANCEL_REQUESTED`); it never touches worker threads directly. Exact OR-Tools mid-search interruption before the first solution is flagged for PoC verification.
- **Graceful Shutdown:** On Spring `SmartLifecycle.stop()`, stop claiming new jobs, call `cancellationSource.requestCancel()` for active runs, await bounded drain timeout, and release executors cleanly so uncompleted leases recover safely on restart.

---

## Related Documentation
- [Generation Class Diagram](../diagrams/lld-generation-class-diagram.md)
- [Generation Sequence](../diagrams/lld-generation-sequence.md)
- [Cancellation & Stale Worker Sequence](../diagrams/lld-cancellation-sequence.md)
- [Concurrency Design](concurrency-design.md)
