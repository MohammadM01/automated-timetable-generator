# Diagram: Generation Job Lifecycle

**Document Status:** `PROPOSED`

## 1. Purpose
Defines the canonical state machine for persistent generation jobs, explicitly separating **execution lifecycle (`status`)** from **scheduling outcome (`outcome`)** so documents and UI agree strictly.

## 2. Mermaid Diagram

```mermaid
stateDiagram-v2
    [*] --> QUEUED: TX1 Snapshot + Job created
    QUEUED --> CANCELLED: Cancel before claim (outcome=USER_CANCELLED)
    QUEUED --> RUNNING: TX2 Worker claims w/ lease & attempt_no

    RUNNING --> CANCEL_REQUESTED: Principal requests cancellation
    CANCEL_REQUESTED --> CANCELLED: Cooperative stop (outcome=USER_CANCELLED)
    CANCEL_REQUESTED --> SUCCEEDED: Solved before stop took effect
    CANCEL_REQUESTED --> FAILED: Fatal error during shutdown

    RUNNING --> QUEUED: Lease expired & attempt_no < max_attempts
    RUNNING --> SUCCEEDED: TX3 Validated (OPTIMAL / FEASIBLE / TIMED_OUT_WITH_INCUMBENT)
    RUNNING --> FAILED: TX3 Terminal (INFEASIBLE / TIMED_OUT_NO_SOLUTION / INVALID_INPUT / SOLVER_ERROR / EXECUTION_FAILURE)

    SUCCEEDED --> [*]
    FAILED --> [*]
    CANCELLED --> [*]
```

## 3. Step-by-Step Walkthrough
1. Job enters `QUEUED` inside `TX1` alongside its immutable input snapshot.
2. Cancellation before a worker picks it up transitions directly to `CANCELLED` (`USER_CANCELLED`).
3. Worker claim transitions to `RUNNING` with `lease_owner`, `lease_expires_at`, and incremented `attempt_no`.
4. While `RUNNING`, a cancel request sets `CANCEL_REQUESTED`; the solver callback polls and stops cooperatively.
5. If a worker crashes and `lease_expires_at < NOW()`, recovery either re-queues (`attempt_no < max_attempts`) or moves to `FAILED` (`EXECUTION_FAILURE`).
6. Successful validated runs finish in `SUCCEEDED` with outcome `OPTIMAL`, `FEASIBLE`, or `TIMED_OUT_WITH_INCUMBENT`.
7. Non-producing terminal runs finish in `FAILED` with explicit outcome (`INFEASIBLE`, `TIMED_OUT_NO_SOLUTION`, `INVALID_INPUT`, `SOLVER_ERROR`, or `EXECUTION_FAILURE`).

## 4. Component Responsibilities
- **Execution Status (`status`):** `QUEUED`, `RUNNING`, `CANCEL_REQUESTED`, `SUCCEEDED`, `FAILED`, `CANCELLED`.
- **Outcome (`outcome`):** `OPTIMAL`, `FEASIBLE`, `TIMED_OUT_WITH_INCUMBENT`, `TIMED_OUT_NO_SOLUTION`, `INFEASIBLE`, `INVALID_INPUT`, `SOLVER_ERROR`, `EXECUTION_FAILURE`, `USER_CANCELLED`.
- **UI Badge Mapping:** Compact labels (`INFEASIBLE`, `TIMED_OUT`, `CANCELLED`, etc.) derive strictly from `(status, outcome)`.

## 5. Key Design Decisions
- Separating execution lifecycle from solver outcome avoids conflating an OOM crash (`EXECUTION_FAILURE`) or timeout (`TIMED_OUT_NO_SOLUTION`) with a mathematical proof of impossibility (`INFEASIBLE`).
- Retries apply **only** to transient infrastructure/lease crashes — never blindly retrying `INFEASIBLE`, `INVALID_INPUT`, or `SOLVER_ERROR`.
- Only legal `(status, outcome, failureReason, candidatePresent, retryEligible, publishEligible)` combinations listed in [HLD — Job Status Compatibility Matrix](../03-hld.md#job-status--outcome-compatibility-matrix-br-022) may be persisted (`BR-022`); pre-validation `422` errors never create a job row.
- Timeout attribution compares monotonic elapsed time against `budgetNanos` and the cancel flag rather than relying solely on CP-SAT's raw status.

## 6. Failure Scenarios
- Race between cancellation and completion → handled cleanly by conditional `UPDATE` checking current status and fencing token; whichever commits first wins deterministically.
- Resurrected stale worker → `attempt_no` / `lease_owner` mismatch causes `0 rows affected`; stale output discarded safely.

## 7. Short Interview Explanation
*"We model job lifecycle and mathematical outcome as two separate axes. `status` tells ops whether the worker ran or crashed, while `outcome` tells the principal whether the schedule is optimal, timed out with a usable draft, timed out empty, or mathematically infeasible."*
