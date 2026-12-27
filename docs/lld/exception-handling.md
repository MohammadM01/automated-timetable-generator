# Exception & Error-Handling Design — iSM Timetables

**Document Status:** `PROPOSED` (Phase 4 Design — HTTP Status Envelope Detailed Next in API Phase)

---

## 1. Core Principle: Do NOT Model Normal Outcomes as Exceptions
- **Typed Results (`sealed interface` / records):** Solver `INFEASIBLE`, `TIMED_OUT_NO_SOLUTION`, `TIMED_OUT_WITH_INCUMBENT`, `CANCELLED`, and `PreGenerationValidator` diagnostic lists are **expected domain outcomes**, returned as typed values (not thrown as stack-trace-heavy exceptions!).
- **Exceptions:** Reserved strictly for rejected commands, authorization failures, conflicts, corrupt invariants, and infrastructure faults.

---

## 2. Classification Matrix

| Category | Modeling Kind | Internal Error Code (Sample) | Retryable? | Log Level | Client Safety Rule |
| --- | --- | --- | --- | --- | --- |
| Input validation | Typed result / Exception | `VALIDATION_FAILED` | No | `INFO`/`DEBUG` | Field names + safe rule message |
| Domain rule violation (e.g., `BR-005` block sum) | Exception (`DomainRuleViolationException`) | `BLOCK_SUM_MISMATCH`, `ASSIGNMENT_OVER_CAPACITY`, `IMMUTABLE_VERSION` | No | `INFO` | Specific non-sensitive diagnostic |
| Authentication failure | Spring Security | `AUTH_INVALID_CREDENTIALS`, `AUTH_SESSION_EXPIRED` | No | `WARN` | Generic message (no user enumeration!) |
| Authorization / tenant mismatch | Exception (`AccessDeniedException`) | `AUTH_TENANT_DENIED` | No | `WARN` + Audit (`REQUIRES_NEW`) | Never reveal foreign ID existence |
| Missing resource | Exception (`ResourceNotFoundException`) | `RESOURCE_NOT_FOUND` | No | `INFO` | Safe generic message |
| Duplicate / idempotency conflict | Exception (`ConflictException`) | `IDEMPOTENCY_KEY_MISMATCH`, `ACTIVE_JOB_EXISTS` | No | `INFO` | Return existing job ID only on exact match |
| Optimistic lock / revision stale | Exception (`StaleStateException`) | `VERSION_CONFLICT`, `STALE_CANDIDATE`, `VALIDATION_STALE`, `EFFECTIVE_SCOPE_CONFLICT` | Reload & user retry | `INFO` | Explain what changed |
| Scheduling infeasibility | **Typed `SolveOutcome.Infeasible`** | `UNSAT_PROVEN` | **No** | `INFO` | Helpful constraint diagnostics |
| Solver timeout (no solution) | **Typed `SolveOutcome.TimedOutNoSolution`** | `TIME_LIMIT_REACHED` | Only w/ higher budget | `INFO` | Never say "infeasible" (`BR-009`)! |
| Native solver failure / `MODEL_INVALID` | **Typed `SolveOutcome.SolverError`** | `MODEL_INVALID`, `NATIVE_LIBRARY_ERROR` | **No** (bug/env) | `ERROR` | Safe notice + `correlationId` |
| Independent validator failure | **Typed `ValidationResult` → `SOLVER_ERROR`** | `INDEPENDENT_VALIDATION_FAILED` | **No** (bug) | `ERROR` (alert!) | Candidate discarded; never publishable |
| Database transient (`40001`/`40P01`) | Infrastructure Exception | `DB_TRANSIENT_CONFLICT` | **Yes** (bounded 2–3×) | `WARN` | Internal retry; `503` if exhausted |
| Export failure (size/OOM/IO) | Exception (`ExportException`) | `EXPORT_LIMIT_EXCEEDED`, `EXPORT_FAILED` | Safe user retry | `ERROR` | No stack trace or temp paths |

---

## 3. Security Hygiene
- Zero stack traces, SQL snippets, constraint internals, passwords, tokens, session IDs, or foreign tenant names in user-facing responses.
- Every error carries a **`correlationId`** linking the user's support message to structured server logs.
- Global `@RestControllerAdvice` (next phase API contract) maps categories cleanly to RFC 9457 `ProblemDetail`.
