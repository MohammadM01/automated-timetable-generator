# Asynchronous Timetable Generation API — iSM Timetables

**Document Status:** `PROPOSED` (Phase 5 Design) | **Base Path:** `/api/v1` | **OpenAPI:** [openapi.yaml](openapi.yaml)

---

## 1. Endpoint Summary (`5` Operations)

All endpoints require authenticated active `PRINCIPAL` membership; `POST` mutations require `X-XSRF-TOKEN`.

| Method | Path | `operationId` | Status Codes | Owning Service | FR / BR / AC |
| --- | --- | --- | --- | --- | --- |
| `POST` | `/generation-jobs` | `submitGenerationJob` | `202` (`Location` + `Retry-After`), `400`, `401`, `403`, `409`, `422`, `429`, `503` | `GenerationApplicationService` | `FR-040`–`FR-045`, `AC-013`, `AC-022` |
| `GET` | `/generation-jobs` | `listGenerationJobs` | `200`, `401` | `GenerationStatusQueryService` | `FR-045` |
| `GET` | `/generation-jobs/{jobId}` | `getGenerationJob` | `200` *(even when `FAILED`/`INFEASIBLE`!)*, `401`, `404`, `429` | `GenerationStatusQueryService` | `FR-045`, `BR-009`, `BR-022`, `AC-015` |
| `POST` | `/generation-jobs/{jobId}/cancellation` | `cancelGenerationJob` | `202`, `401`, `403`, `404`, `409` | `GenerationCancellationService` | `FR-044`, `AC-020`, `EC-014` |
| `GET` | `/generation-jobs/{jobId}/candidates` | `listJobCandidates` | `200`, `401`, `404` | `TimetableQueryService` | `FR-046`–`FR-048`, `AC-021` |

> **Security & Resource Protection:** Unrestricted native solver parameters (CPU threads, RAM caps, raw protobuf flags) are **NOT** exposed. Clients select only server-bounded presets (`FAST`, `BALANCED`, `THOROUGH`) and `requestedAlternatives` (`1..5`).

---

## 2. Complete Synthetic End-to-End Examples

### A. Submission (`POST /api/v1/generation-jobs`)
Headers: `Idempotency-Key: gen-2026-t1-0193a8e0-req-0001`, `X-XSRF-TOKEN: <token>`
```json
{
  "academicYearId": "0193a8e0-1000-7000-8000-000000000001",
  "expectedConfigRevision": 12,
  "requestedAlternatives": 3,
  "solverPreset": "BALANCED",
  "ruleProfileId": "0193a8e0-2000-7000-8000-000000000010"
}
```
**Response (`202 Accepted`):**
`Location: /api/v1/generation-jobs/0193a8f0-3000-7000-8000-000000000099`, `Retry-After: 2`
```json
{
  "jobId": "0193a8f0-3000-7000-8000-000000000099",
  "academicYearId": "0193a8e0-1000-7000-8000-000000000001",
  "snapshotId": "0193a8f0-4000-7000-8000-000000000099",
  "sourceConfigRevision": 12,
  "status": "QUEUED",
  "outcome": null,
  "stopReason": null,
  "failureReason": null,
  "stage": "QUEUED",
  "requestedAlternatives": 3,
  "candidateCount": 0,
  "candidatePresent": false,
  "retryEligible": false,
  "publishEligible": false,
  "attemptNo": 0,
  "createdAt": "2026-06-15T09:00:00Z",
  "startedAt": null,
  "completedAt": null,
  "cancelRequestedAt": null,
  "diagnostics": []
}
```

### B. Polling (`GET /api/v1/generation-jobs/0193a8f0-...` — `200 OK`)
```json
{
  "jobId": "0193a8f0-3000-7000-8000-000000000099",
  "academicYearId": "0193a8e0-1000-7000-8000-000000000001",
  "snapshotId": "0193a8f0-4000-7000-8000-000000000099",
  "sourceConfigRevision": 12,
  "status": "RUNNING",
  "outcome": null,
  "stopReason": null,
  "failureReason": null,
  "stage": "SOLVING",
  "requestedAlternatives": 3,
  "candidateCount": 0,
  "candidatePresent": false,
  "retryEligible": false,
  "publishEligible": false,
  "attemptNo": 1,
  "createdAt": "2026-06-15T09:00:00Z",
  "startedAt": "2026-06-15T09:00:02Z",
  "completedAt": null,
  "cancelRequestedAt": null,
  "diagnostics": []
}
```
*(Progress is honest **stage-based** — `QUEUED → LOADING_SNAPSHOT → BUILDING_MODEL → SOLVING → VALIDATING → SAVING_CANDIDATES → FINISHED` — never a fake percentage!)*

### C. Completion (`200 OK` — Success w/ Incumbent Timeout Example, or Fewer Alternatives)
```json
{
  "jobId": "0193a8f0-3000-7000-8000-000000000099",
  "academicYearId": "0193a8e0-1000-7000-8000-000000000001",
  "snapshotId": "0193a8f0-4000-7000-8000-000000000099",
  "sourceConfigRevision": 12,
  "status": "SUCCEEDED",
  "outcome": "TIMED_OUT_WITH_INCUMBENT",
  "stopReason": "TIME_LIMIT_REACHED",
  "failureReason": null,
  "stage": "FINISHED",
  "requestedAlternatives": 3,
  "candidateCount": 2,
  "candidatePresent": true,
  "retryEligible": false,
  "publishEligible": true,
  "attemptNo": 1,
  "createdAt": "2026-06-15T09:00:00Z",
  "startedAt": "2026-06-15T09:00:02Z",
  "completedAt": "2026-06-15T09:01:02Z",
  "cancelRequestedAt": null,
  "diagnostics": [
    {
      "code": "FEWER_ALTERNATIVES_FOUND",
      "severity": "WARNING",
      "message": "2 verified candidate timetables were found before the time limit (3 requested).",
      "entityType": null,
      "entityId": null,
      "ruleRef": "FR-046"
    }
  ]
}
```

### D. Proven Infeasibility (`200 OK` — **NOT** HTTP 422/500!)
```json
{
  "jobId": "0193a8f0-3000-7000-8000-000000000105",
  "status": "FAILED",
  "outcome": "INFEASIBLE",
  "stopReason": "NATURAL_COMPLETION",
  "failureReason": "UNSAT_PROVEN",
  "stage": "FINISHED",
  "candidateCount": 0,
  "candidatePresent": false,
  "retryEligible": false,
  "publishEligible": false,
  "diagnostics": [
    { "code": "UNSAT_PROVEN", "severity": "ERROR", "message": "No valid timetable satisfies all current hard constraints.", "ruleRef": "CON-H01..H19" }
  ]
}
```

### E. Cancellation (`POST /api/v1/generation-jobs/{jobId}/cancellation` → `202 Accepted`)
```json
{
  "jobId": "0193a8f0-3000-7000-8000-000000000099",
  "status": "CANCEL_REQUESTED",
  "outcome": null,
  "stopReason": null,
  "failureReason": null,
  "stage": "SOLVING",
  "candidateCount": 0,
  "candidatePresent": false,
  "retryEligible": false,
  "publishEligible": false,
  "cancelRequestedAt": "2026-06-15T09:00:18Z",
  "diagnostics": []
}
```

---

## 3. Polling, Browser Refresh, Session Expiry & Edge Cases
- **Suggested Polling:** `2 s` initially, backing off to `5 s` after `30 s`, stopping immediately on terminal status (`SUCCEEDED`, `FAILED`, `CANCELLED`).
- **Browser Refresh / Reconnect:** Frontend calls `GET /api/v1/generation-jobs?status=RUNNING` (or `QUEUED`/`CANCEL_REQUESTED`) to reattach to the active school job seamlessly.
- **Session Expiry During Solve:** The backend worker runs independently of HTTP sessions — solving completes safely and persists verified candidates; the principal sees them upon signing back in!
- **Active Job / Idempotency Conflict:** Same key + identical fingerprint replays existing job (`202`); same key + different payload → **`409 IDEMPOTENCY_CONFLICT`**; different key while another active job exists → **`409 GENERATION_ALREADY_ACTIVE`** (`OQ-010`).
- **Pre-Validation Failure:** Missing assignments, `5×6 < 33`, block sum mismatch, or conflicting locks return **`422 PRE_GENERATION_FAILED`** synchronously with **zero** job record created (`BR-022`).
- **Planned Tests:** `API-IT-023`–`029`, `DB-IT-019`–`025`, `SEC-IT-014`.
