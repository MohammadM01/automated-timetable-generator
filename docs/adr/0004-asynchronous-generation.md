# ADR-0004: Asynchronous PostgreSQL-Backed Generation Jobs

- **Status:** `PROPOSED`
- **Date:** 2026-12-27

## Context
Solving a school timetable via CP-SAT can take seconds to minutes of sustained CPU and memory work, far exceeding acceptable synchronous HTTP request timeouts and database transaction durations.

## Problem
How should timetable generation requests be accepted, queued, executed, monitored, cancelled, and recovered across server restarts without introducing premature broker infrastructure?

## Decision
Execute timetable generation **asynchronously** via a **persistent PostgreSQL `generation_jobs` table** claimed by a bounded worker pool using `FOR UPDATE SKIP LOCKED`, lease expiry, `attempt_no` + `lease_owner` fencing tokens, and cooperative cancellation. Separate execution `status` from mathematical `outcome`.

## Alternatives Considered
1. **Synchronous HTTP Request:** *Rejected* — triggers browser/proxy timeouts, ties up Tomcat threads, risks losing work on refresh, and cannot cleanly enforce concurrency caps.
2. **In-Memory `@Async` / `ExecutorService` Only:** *Rejected* — server restarts/crashes drop running jobs silently and cannot support multi-node worker extraction later.
3. **Redis / RabbitMQ / Kafka:** *Deferred* — adds extra infrastructure, cost, operational complexity, and dual-write consistency problems (outbox needed) before throughput justifies it.

## Benefits
- Transactional enqueue: snapshot + `QUEUED` job commit together atomically (zero lost messages).
- Survives application restarts and crashes via lease expiration + bounded retries.
- Seamless future upgrade path: standalone worker containers poll the exact same table with zero broker rewrite.
- Zero extra ₹0-budget infrastructure dependencies.

## Disadvantages
- Periodic polling adds minor DB load (negligible at early SaaS job volumes).
- Slightly more state-machine logic than a bare in-memory thread pool (fencing tokens, sweeper).

## Security Implications
- Jobs carry `school_id` and `idempotency_key`; polling/cancellation endpoints verify tenant ownership strictly.
- Per-tenant concurrency limit (`1` active job default) defends against CPU denial-of-service by a single tenant.

## Performance Implications
- Short milliseconds-scale transactions (`TX1`, `TX2`, `TX3`); **zero DB connections held during CP-SAT execution**.
- Exact queue throughput and polling cadence remain unbenchmarked.

## Operational Consequences
- Requires monitoring queue depth, oldest queued age, stuck leases, and job outcome counters via Micrometer.

## Conditions for Revisiting
- Job arrival rates reaching sustained high frequency across hundreds of concurrent schools where DB polling contention becomes measurable.
- Complex multi-stage event pipelines genuinely warranting a dedicated message broker.
