# Diagram: Failure & Recovery Flow

**Document Status:** `PROPOSED`

## 1. Purpose
Documents how the platform detects, fences, and recovers from crashed workers, expired leases, stale delayed writes, timeouts, and validation failures without corrupting state.

## 2. Mermaid Diagram

```mermaid
flowchart TD
    Running["Job RUNNING (attempt_no = k, lease_owner = W1)"] --> Event{"What happened?"}

    Event -->|"Worker W1 crashes / OOM"| Sweeper["Lease Sweeper checks lease_expires_at < DB NOW()"]
    Sweeper --> RetryCheck{"attempt_no < max_attempts?"}
    RetryCheck -->|"Yes"| Requeue["TX: Reset to QUEUED (clear lease_owner)"]
    Requeue --> ClaimW2["Worker W2 claims (attempt_no = k + 1, lease_owner = W2)"]
    RetryCheck -->|"No"| FailMax["TX: Mark FAILED (outcome = EXECUTION_FAILURE) + Audit"]

    ClaimW2 --> StaleCheck["Delayed W1 tries TX3 write w/ attempt_no = k"]
    StaleCheck --> Fence["UPDATE ... WHERE attempt_no = k AND lease_owner = W1"]
    Fence -->|"0 rows affected"| Discard["Discard stale W1 result safely + log warning"]

    Event -->|"Wall-time budget reached"| TimeoutCheck{"Valid incumbent exists?"}
    TimeoutCheck -->|"Yes"| SaveInc["IndVal check -> SUCCEEDED (TIMED_OUT_WITH_INCUMBENT)"]
    TimeoutCheck -->|"No"| SaveTO["FAILED (TIMED_OUT_NO_SOLUTION) — NOT Infeasible!"]

    Event -->|"Independent Validator rejects"| Reject["Discard candidate -> FAILED (SOLVER_ERROR) + Alert"]
    Event -->|"Solver proves no solution"| Infeas["FAILED (INFEASIBLE) + Diagnostics"]
```

## 3. Step-by-Step Walkthrough
1. **Worker crash / OOM:** Sweeper compares `lease_expires_at` against PostgreSQL `NOW()` (avoiding host clock skew, `EC-009`). If retries remain, job returns to `QUEUED`; otherwise `FAILED` (`EXECUTION_FAILURE`).
2. **Stale worker fencing:** If crashed/paused Worker `W1` wakes up later and attempts to save results, the conditional `UPDATE` checking `(attempt_no, lease_owner)` matches `0` rows and discards the write harmlessly.
3. **Timeout:** Preserves a valid incumbent (`TIMED_OUT_WITH_INCUMBENT`) when available; otherwise records `TIMED_OUT_NO_SOLUTION` without mislabeling it infeasible.
4. **Independent Validator failure:** Rejects the candidate immediately, records `SOLVER_ERROR`, and leaves previously published timetables untouched.

## 4. Component Responsibilities
- **Lease Sweeper:** Lightweight periodic DB check finding expired `RUNNING` jobs.
- **PostgreSQL Clock (`NOW()`):** Single authoritative time source for lease expiry.
- **Fencing Token (`attempt_no` + `lease_owner`):** Prevents split-brain writes during retries.

## 5. Key Design Decisions
- Use database clock (`NOW()`) rather than JVM wall clocks for distributed-safe lease expiry.
- Bound retries strictly to transient infrastructure crashes (`EXECUTION_FAILURE`), never retrying proven `INFEASIBLE` or `INVALID_INPUT`.

## 6. Failure Scenarios
- Repeated OOM on a pathological school input → bounded retry cap stops infinite crash loops and surfaces `EXECUTION_FAILURE` for investigation.
- Published timetable unaffected during **every** failure branch above.

## 7. Short Interview Explanation
*"Every worker claim carries a fencing token — `attempt_no` plus `lease_owner` — backed by PostgreSQL's clock. If a worker hangs or gets OOM-killed, the sweeper reclaims the lease and increments `attempt_no`; if the old worker somehow wakes up late, its conditional write affects zero rows and can never corrupt newer state."*
