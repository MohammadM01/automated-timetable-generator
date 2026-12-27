# LLD Diagram: Cancellation & Stale Worker Fencing Sequence

**Document Status:** `PROPOSED` (Phase 4)

## 1. Purpose
Demonstrates how cooperative cancellation, lease expiry, retry Attempt 2, and a resurrected stale Worker 1 interact safely without ever corrupting job state or publishing cancelled results.

## 2. Mermaid Diagram

```mermaid
sequenceDiagram
    actor Principal
    participant Cancel as GenerationCancellationService
    participant Sweep as GenerationRecoveryService
    participant DB as PostgreSQL
    participant W1 as Worker 1 (token=1)
    participant W2 as Worker 2 (token=2)

    Note over W1,DB: W1 holds RUNNING lease (attempt=1, token=1)
    alt Path A: Principal cancels while W1 running
        Principal->>Cancel: Cancel job
        Cancel->>DB: UPDATE status = CANCEL_REQUESTED (WHERE RUNNING)
        W1->>DB: Heartbeat renewLease(token=1)
        DB-->>W1: HeartbeatStatus(CANCEL_REQUESTED)
        W1->>W1: cancellationSource.requestCancel()
        W1->>DB: TX3 conditional UPDATE -> CANCELLED / USER_CANCELLED + close attempt=1
    else Path B: W1 stalls/crashes, lease expires, W2 retries, W1 wakes late
        Sweep->>DB: Find lease_expires_at < DB NOW()
        Sweep->>DB: Close attempt=1 (LEASE_EXPIRED) + reset QUEUED
        W2->>DB: TX2 SKIP LOCKED -> RUNNING (attempt=2, token=2, owner=W2)
        W1->>DB: Late TX3 UPDATE ... WHERE token=1 AND owner=W1
        DB-->>W1: 0 rows affected!
        W1->>W1: Discard stale result & log warning
        W2->>DB: TX3 UPDATE ... WHERE token=2 AND owner=W2
        DB-->>W2: 1 row updated -> SUCCEEDED + candidates persisted + close attempt=2
    end
```

## 3. Walkthrough
- **Cancellation:** Marks `CANCEL_REQUESTED` (job remains active in partial unique index until stopped!), worker detects it via heartbeat, stops cooperatively, and persists `CANCELLED` / `USER_CANCELLED` with zero publishable candidates.
- **Stale Worker:** When Worker 1's lease expires, `GenerationRecoveryService` closes Attempt 1 (`LEASE_EXPIRED`) and re-queues. Worker 2 claims with `fencing_token = 2`. When Worker 1 wakes late with `token = 1`, `TX3` updates `0` rows and discards everything cleanly.

## 4. Design Decisions
- Database clock (`NOW()`) drives expiry — zero JVM clock-skew bugs (`EC-009`).
- Mutable one-row-per-attempt `generation_job_attempts` keeps Attempt 1's `LEASE_EXPIRED` intact alongside Attempt 2's success.

## 5. Failure Scenarios
- Cancel arrives milliseconds after `W2` finishes → `Cancel` matches `0` rows (`status != 'RUNNING'`), returning the completed terminal state cleanly (`EC-014`).

## 6. Interview Explanation
*"Even if a paused worker wakes up ten minutes later and tries to commit valid candidates, PostgreSQL checks `fencing_token = 1 AND lease_owner = W1`, updates zero rows, and protects the retry's newer state completely."*
