# ADR-0018: Dual-Mode Timetable Generation (`REQUEST_BOUND` vs `BACKGROUND_WORKER`)

- **Status:** `APPROVED` / `IMPLEMENTED` / `LOCALLY VERIFIED`
- **Date:** 2026-12-31
- **Phase:** F15.1 — Production Reliability, Cold Start & Generation Engine Stability

## Context

In `BACKGROUND_WORKER` mode (Phase 15.5), `GenerationWorkerManager` spawns daemon threads that poll PostgreSQL every `400 ms` and execute CP-SAT solving asynchronously after `POST /api/v1/generation-jobs` returns `202 Accepted`.

While ideal for persistent container VMs, on **Vercel Fluid Compute (Hobby)** (₹0, **2 GB RAM / 1 vCPU**, **300s max HTTP request duration**, **4 active CPU-hours/mo**):
1. Background daemon threads are not guaranteed to continue running after the HTTP response completes.
2. Continuous `400 ms` polling creates unnecessary idle queries against Neon PostgreSQL (preventing scale-to-zero and consuming CU-hours).

## Decision

Introduce a configurable execution mode via `ism.generation.execution-mode` (`GENERATION_EXECUTION_MODE`):

1. **`BACKGROUND_WORKER`** (default in `application.yml` for local dev, tests, and persistent Docker hosts): unchanged daemon worker pool + scheduled lease recovery.
2. **`REQUEST_BOUND`** (default in `application-prod.yml` for Vercel):
   - `GenerationWorkerManager.start()` does **not** spawn daemon polling threads or background schedulers.
   - `POST /api/v1/generation-jobs` persists the immutable snapshot and returns `QUEUED` immediately (preserving idempotency keys and duplicate-submit protection).
   - Frontend calls `POST /api/v1/generation-jobs/{jobId}/execute`, which atomically claims the job via `GenerationJobStore.claimSpecificJob(...)` (fenced by `lease_token`, strictly scoped to `school_id`), solves **outside** any DB transaction, independently validates every alternative, and persists results atomically.
   - `GET /api/v1/generation-jobs`, `GET /api/v1/generation-jobs/{jobId}`, and `POST .../execute` invoke lightweight tenant-scoped `recoverExpiredLeasesForSchool(...)` on demand so interrupted jobs never remain stuck permanently.
   - UI exposes a **Resume** action for `QUEUED` jobs after refresh/disconnect.

Both modes share the exact same `GenerationWorkerManager.executeClaimed(...)` path, scheduling engine, and `IndependentScheduleValidator`.

## Consequences

- **Positive:** Zero idle DB polling on Neon, zero orphaned daemon threads on Vercel, full compatibility with Vercel's 300s / 2 GB Fluid Compute ceiling, zero duplicate alternatives under concurrent `/execute`, zero paid dependencies.
- **Trade-off:** If a serverless instance dies mid-job, recovery occurs on the next incoming API read/execute request for that school rather than via a background cron sweep.
- **Migration:** None required (`V1`–`V15` unchanged).
