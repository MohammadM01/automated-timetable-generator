# ADR-0010: Job Concurrency, Leasing, Fencing & Attempt History

- **Status:** `PROPOSED`
- **Date:** 2026-12-27

## Context
Long-running CP-SAT solves must run outside HTTP threads and database transactions, tolerate server crashes and cancellation races, cap per-school active jobs, prevent duplicate runs, and retain diagnostic history across retries.

## Problem
How do we persist and coordinate asynchronous scheduling jobs reliably using PostgreSQL alone (zero Redis/Kafka/RabbitMQ)?

## Decision
Use **`generation_jobs`** + **`generation_job_attempts`** (**one mutable lifecycle row per attempt**: inserted on claim, updated once on terminal outcome, never deleted/overwritten by retries) with:
- Partial unique index `uq_gen_jobs_one_active_per_school` enforcing at most 1 active job (`QUEUED`, `RUNNING`, `CANCEL_REQUESTED`) per school.
- `UNIQUE (school_id, idempotency_key)` + `request_fingerprint` for safe retry deduplication.
- SQL `CHECK` constraint enforcing the legal `BR-022` `(status, outcome, failure_reason)` compatibility matrix.
- `FOR UPDATE SKIP LOCKED` claiming (`TX2`) releasing DB connections immediately before CP-SAT runs.
- PostgreSQL `NOW()`-based `lease_expires_at` + periodic heartbeats + strictly monotonic **`fencing_token`** checked on every heartbeat and `TX3` completion write.
- Separate app-level worker concurrency limit from CP-SAT internal `num_search_workers` (`OQ-010`).

## Alternatives Considered
1. **Single `generation_jobs` table overwriting error fields on retry:** *Rejected* — loses diagnostic evidence of why attempt 1 crashed before attempt 2 succeeded/failed.
2. **External message broker (Redis/RabbitMQ/Kafka):** *Deferred* — adds ₹0-budget violation, dual-write outbox complexity, and operational burden before load justifies it (`ADR-0004`).
3. **JVM wall-clock lease expiry:** *Rejected* — clock skew between containers causes premature steals or stuck leases (`EC-009`).

## Benefits
- Atomic enqueue (`TX1` `REPEATABLE READ` snapshot + job), crash-safe recovery, zero split-brain writes, clean retry history.
- Future standalone worker containers poll the exact same tables unchanged.

## Disadvantages
- Slightly richer claiming/sweeper SQL and partial indexes.
- Requires small periodic poll interval (negligible load at early SaaS job volumes).

## Security Implications
- Jobs remain tenant-scoped; cancellation/status endpoints verify `school_id` ownership strictly.

## Performance Implications
- Partial index on `WHERE status = 'QUEUED'` keeps claim scans constant and tiny regardless of historical job count.

## Operational Consequences
- Sweeper monitors `lease_expires_at < NOW()` and retries only transient infrastructure failures (never `INFEASIBLE` or `SOLVER_ERROR`).

## Conditions for Revisiting
- Sustained high-frequency job arrivals across hundreds of concurrent schools causing measurable polling contention.
