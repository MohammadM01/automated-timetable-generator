# Standardized Error Catalog (RFC 9457 Problem Details) — iSM Timetables

**Document Status:** `PROPOSED` (Phase 5 Design — `application/problem+json`)

---

## 1. Problem Details Envelope Schema

Every `4xx` / `5xx` error response returns `Content-Type: application/problem+json` conforming to **RFC 9457**:

```json
{
  "type": "https://ism-timetables.example/errors/validation-failed",
  "title": "Validation failed",
  "status": 422,
  "detail": "Lesson block durations must sum to the configured weekly period requirement.",
  "instance": "/api/v1/academic-years/0193.../standards/0193.../subject-requirements/0193...",
  "errorCode": "INVALID_LESSON_BLOCK",
  "correlationId": "0193a8f1-9b30-7c4d-8f12-9012345678ab",
  "fieldErrors": [
    { "field": "blocks", "code": "BLOCK_SUM_MISMATCH", "message": "Sum of blocks (6) must equal weeklyPeriods (7)." }
  ],
  "violations": []
}
```

> **Strict Safety Guarantee:** Responses **never** include Java stack traces, SQL queries, Hibernate/PostgreSQL constraint names, internal filesystem paths, raw passwords/tokens/cookies, or foreign school entity existence signals.

---

## 2. Complete Error Code Catalog (`30` Rows Covering `33` Canonical Codes)

| `errorCode` | HTTP Status | Cause | Safe User-Facing Message | Internal Diagnostic (Logged Only) | Retry Eligible | Frontend Behavior | AC / Rule |
| --- | :---: | --- | --- | --- | :---: | --- | --- |
| `AUTHENTICATION_REQUIRED` | `401` | No valid session cookie | Please sign in to continue. | Missing/expired `spring_session` | After login | Redirect to login preserving target route | `AC-031` |
| `INVALID_CREDENTIALS` | `401` | Wrong email or password | Invalid email or password. | Failed hash check (no email echo!) | Yes (user) | Show inline form error; count toward lockout | `FR-002` |
| `SESSION_EXPIRED` | `401` | Session idle/max lifetime hit | Your session has expired. Please sign in again. | Expired session row | After login | Prompt sign-in; keep local draft warning | `AC-031` |
| `ACCESS_DENIED` | `403` | Authenticated, lacks role/active membership | You do not have permission to perform this action. | `principal` check / revoked membership | No | Show access denied panel | `AC-001` |
| `CSRF_TOKEN_INVALID` | `403` | Missing/mismatched `X-XSRF-TOKEN` | Security verification failed. Refresh and try again. | CSRF token mismatch | After `/csrf` | Refresh token via `/auth/csrf`, retry **once** | `AC-031` |
| `MALFORMED_REQUEST` | `400` | Invalid JSON, UUID, enum, or query format | The request could not be read. Check your inputs. | Jackson/type parse error | No (fix input) | Highlight bad request banner | — |
| `METHOD_NOT_ALLOWED` *(Phase 14)* | `405` | Unsupported HTTP verb on a mapped endpoint | This HTTP method is not supported for the requested resource. | `HttpRequestMethodNotSupportedException` (+ `Allow` header) | No | Client route bug alert | — |
| `VALIDATION_FAILED` | `422` | Bean Validation / field constraint error | One or more fields are invalid. | Field binding summary | No (fix input) | Bind `fieldErrors` to RHF inputs | — |
| `INVALID_LESSON_BLOCK` | `422` | `Σ(duration × count) != weeklyPeriods` or bad duration | Lesson blocks must equal the total weekly periods. | Class/subject/block sum | No (fix input) | Show exact sum vs required | `AC-007`, `BR-005` |
| `ASSIGNMENT_CAPACITY_EXCEEDED` | `422` | Assignment pushes class-subject above required or teacher over cap | Assignment exceeds allowed weekly demand or teacher capacity. | Recomputed sums under lock | No (fix input) | Show deficit/overload numbers | `AC-005`, `BR-006` |
| `WORKLOAD_LIMIT_EXCEEDED` | `422` | Teacher/principal exact target > max cap or impossible daily×days | Configured workload target cannot be met within daily/weekly limits. | Policy bounds | No (fix input) | Inline policy error | `AC-004`, `EC-013` |
| `PRE_GENERATION_FAILED` | `422` | Missing assignments, zero open slots, conflicting locks, `5×6<33` | Timetable generation could not start. Fix the listed configuration issues. | Full diagnostic list (**no job created!**) | No (fix config) | Render clickable diagnostic checklist | `AC-004`–`006`, `AC-009`, `AC-022` |
| `INSUFFICIENT_CLASS_CAPACITY` | `422` | Class required periods exceed open teaching slots | Required periods exceed available teaching slots for this class. | `classSectionId`, open vs required | No (fix config) | Highlight offending class | `AC-006` |
| `HARD_CONSTRAINT_VIOLATION` | `422` | Manual draft swap breaks teacher/class/break/lock rule | This move creates a scheduling conflict and was not saved. | Violation codes + slot IDs | No (undo move) | Highlight conflicting cells | `AC-034`, `BR-010` |
| `INVALID_RESET_TOKEN` | `422` | Expired, used, or unknown password reset token | This password reset link is invalid or has expired. | Token hash lookup miss | No (request new) | Prompt requesting new reset email | `AC-023` |
| `RESOURCE_NOT_FOUND` | `404` | Absent entity **or cross-school ID** | The requested resource was not found. | True reason (absent vs foreign tenant) logged internally | No | Show 404 state without leaking tenant | `AC-001` |
| `DUPLICATE_RESOURCE` | `409` | Unique email, subject code, class name, override exists | A record with these details already exists. | Unique key category | No (edit) | Inline duplicate field error | `FR-024`, `FR-001` |
| `STALE_CONFIGURATION` | `409` | `expectedConfigRevision != live` on generation submit | School configuration changed since you loaded this page. Review and retry. | Expected vs live rev | Reload & retry | Refresh config status & prompt retry | `BR-018` |
| `STALE_CANDIDATE` | `409` | Candidate validated against old `schedulingConfigRevision` | This timetable is outdated because scheduling rules changed. Regenerate or revalidate before publishing. | Candidate vs live rev | After revalidate | Show `STALE` badge + Revalidate CTA | `AC-027`, `BR-019` |
| `VALIDATION_STALE` | `409` | Validation missing/failed or `validatedContentRevision != contentRevision` | Run validation on the latest draft before publishing. | Revision mismatch | After revalidate | Show Revalidate CTA | `AC-028`, `BR-020` |
| `PRECONDITION_FAILED` | `412` | `If-Match` ETag mismatch on mutable resource, or `If-None-Match: *` when resource already exists | This item was updated in another session or already exists. Reload to see the latest version. | Expected vs current ETag / existing row | Reload & retry | Prompt reload/merge | `NFR-012` |
| `PRECONDITION_REQUIRED` *(Phase 10 / 13.1)* | `428` | Missing `If-Match` (or `If-None-Match: *` on create-capable `PUT`) header on versioned mutation | An If-Match or If-None-Match ETag header is required to mutate this resource. | Header absent | Fetch ETag & retry | Reload resource | `NFR-012` |
| `ARCHIVED_ACADEMIC_YEAR` / `INVALID_YEAR_TRANSITION` *(Phase 10)* | `409` | Mutating archived year or illegal status transition | Archived academic years cannot be modified. | Year status check | No | Read-only banner | `FR-006` |
| `IMMUTABLE_VERSION` | `409` | Attempted direct edit on `CANDIDATE`/`PUBLISHED`/`SUPERSEDED`/`ARCHIVED` | Published or archived timetables cannot be edited directly. Clone it to a draft first. | `versionKind` | No (clone) | Offer "Create Draft Copy" action | `AC-034`, `BR-012` |
| `GENERATION_ALREADY_ACTIVE` | `409` | School already has `QUEUED`/`RUNNING`/`CANCEL_REQUESTED` job | A timetable generation job is already in progress for your school. | Existing active `jobId` | Wait / cancel | Link to active job progress view | `AC-013`, `OQ-010` |
| `IDEMPOTENCY_CONFLICT` | `409` | Reused `Idempotency-Key` with different request payload | This request key was already used with different options. | SHA-256 fingerprint mismatch | New key | Generate new key on deliberate resubmit | `AC-013`, `FR-043` |
| `INVALID_JOB_TRANSITION` | `409` | Illegal cancel/state transition (e.g., cancelling already finished job) | This job can no longer be modified in its current state. | Current `status` | Refresh job | Sync UI to terminal state | `AC-032`, `BR-022` |
| `PUBLICATION_CONFLICT` | `409` | Overlapping effective date range or concurrent publish race | Another publication conflicts with the selected effective dates. | GiST conflict / lock race | Reload & adjust | Show active/scheduled timeline | `AC-035`, `BR-013` |
| `DEPENDENT_RESOURCE_CONFLICT` | `409` | Deleting/changing item referenced by locks/assignments/published history | Cannot remove this item while active references exist. Deactivate it instead. | FK usage category | No (deactivate) | Suggest soft deactivation | `AC-019`, `BR-014` |
| `FILE_TOO_LARGE` / `UNSUPPORTED_MEDIA_TYPE` | `413` / `415` | Logo exceeds cap or wrong/spoofed MIME magic bytes | Please upload a valid PNG or JPEG image within the size limit. | Size/magic check failure | Fix file | Show allowed format & MB limit | `AC-024`, `EC-012` |
| `RATE_LIMIT_EXCEEDED` | `429` | Rate bucket exhausted | Too many requests. Please wait before trying again. | Bucket key + limit name | After `Retry-After` | Disable button w/ countdown timer | `NFR-002` |
| `EXPORT_FAILED` / `EXPORT_PDF_UNAVAILABLE` | `500` / `503` | Stream error / PDF library disabled (`OQ-019`) | Export could not be completed. Try again later or use browser print. | Exception class & job meta | Yes (later) | Offer Print Preview fallback | `FR-064`, `OQ-019` |
| `INTERNAL_ERROR` / `SERVICE_UNAVAILABLE` | `500` / `503` | Unexpected fault or DB unavailable | Something went wrong on our side. Share the reference ID if the issue persists. | Full exception w/ `correlationId` | Yes (bounded) | Show safe error card w/ `correlationId` | `NFR-015` |

---

## 3. Domain Outcome Note (Not HTTP Errors!)
Retrieving a generation job (`GET /api/v1/generation-jobs/{jobId}`) whose solver returned `INFEASIBLE`, `TIMED_OUT_NO_SOLUTION`, `SOLVER_ERROR`, or `USER_CANCELLED` returns **`200 OK`** with the job resource carrying `status`, `outcome`, `stopReason`, `failureReason`, and safe `diagnostics` — **never** an HTTP `500` or `422` transport error.
