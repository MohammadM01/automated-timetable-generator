# LLD Diagram: Generation Orchestration Class Diagram

**Document Status:** `PROPOSED` (Phase 4)

## 1. Purpose
Shows the collaborating Spring beans separating **TX1** (enqueue), **TX2** (claim), **non-TX solving**, **heartbeat**, **recovery**, and **TX3** (fence-checked commit) so `@Transactional` self-invocation bugs are impossible.

## 2. Mermaid Diagram

```mermaid
classDiagram
    class GenerationJobController {
        +submitGeneration(Request, IdempotencyKey)
        +getStatus(jobId)
        +cancel(jobId)
    }
    class GenerationApplicationService {
        +submitGeneration(TenantContext, GenerationRequest) GenerationSubmissionResult
    }
    class PreGenerationValidator {
        +validate(SchoolId, AcademicYearId) PreValidationResult
    }
    class GenerationSnapshotFactory {
        +capture(SchoolId, AcademicYearId) GenerationSnapshot
    }
    class GenerationWorker {
        -GenerationResourcePolicy policy
        +executeLoop()
    }
    class GenerationJobClaimService {
        +claimNextQueuedJob(workerId, leaseDuration) Optional~ClaimedGenerationJob~
    }
    class GenerationHeartbeatService {
        +renewLease(jobId, fencingToken, workerId) HeartbeatStatus
    }
    class GenerationResultPersistenceService {
        +persistTerminalResult(claimed, outcome, validation) boolean
    }
    class GenerationRecoveryService {
        +recoverExpiredLeases() int
    }
    class GenerationCancellationService {
        +requestCancellation(TenantContext, GenerationJobId) CancellationResult
    }
    class SchedulingEngine {
        <<interface>>
    }
    class ScheduleValidator {
        <<interface>>
    }

    GenerationJobController --> GenerationApplicationService
    GenerationJobController --> GenerationCancellationService
    GenerationApplicationService --> PreGenerationValidator
    GenerationApplicationService --> GenerationSnapshotFactory
    GenerationWorker --> GenerationJobClaimService : TX2
    GenerationWorker --> SchedulingEngine : noTx
    GenerationWorker --> ScheduleValidator : noTx
    GenerationWorker --> GenerationHeartbeatService : shortTx
    GenerationWorker --> GenerationResultPersistenceService : TX3
```

## 3. Walkthrough
- Each transactional boundary lives on its own bean (`GenerationApplicationService`, `GenerationJobClaimService`, `GenerationHeartbeatService`, `GenerationResultPersistenceService`, `GenerationRecoveryService`).
- `GenerationWorker` orchestrates calls **without** holding an enclosing `@Transactional`.

## 4. Design Decisions
- Avoids Spring AOP self-invocation traps (`this.claim()` bypassing `@Transactional`).
- Keeps solver & validator cleanly outside JDBC connection checkouts.

## 5. Failure Scenarios
- Worker dies mid-solve → `GenerationRecoveryService` expires lease against DB `NOW()`, closes the mutable attempt row, and re-queues or fails.

## 6. Interview Explanation
*"Instead of one giant `@Transactional` method wrapping the solver, we split enqueue (`TX1`), claim (`TX2`), heartbeat, and commit (`TX3`) into separate Spring beans orchestrated by a non-transactional `GenerationWorker` — zero open DB connections during CP-SAT."*
