# REST API Conventions — iSM Timetables

**Document Status:** `PROPOSED` (Phase 5 Design — Verified Against HTTP RFC 9110, RFC 9457, OpenAPI 3.1.1)

---

## 1. URL Design, Versioning & Naming

- **Base Path:** `/api/v1` (relative same-origin URL in OpenAPI `servers: [{ url: /api/v1 }]`).
- **Versioning Strategy:** URI major versioning (`/api/v1` → `/api/v2` only for breaking changes). Additive optional response fields and new endpoints are non-breaking inside `v1`.
- **Resource Naming:** Lowercase plural nouns with kebab-case segments (e.g., `/academic-years/{yearId}/class-sections`, `/generation-jobs/{jobId}/cancellation`).
- **Sub-resource / Action Naming:** Domain state transitions that do not fit pure field updates use explicit noun sub-resources via `POST`:
  - `POST /api/v1/generation-jobs/{jobId}/cancellation`
  - `POST /api/v1/timetables/{versionId}/swaps`
  - `POST /api/v1/timetables/{versionId}/revalidations`
  - `POST /api/v1/timetables/{versionId}/publications`
  - `POST /api/v1/publications/{publicationId}/cancellation`
  - `POST /api/v1/timetables/{versionId}/rollback`
- **No Client-Supplied `schoolId`:** Tenant scope resolves strictly from the authenticated server-side session and active `school_memberships` row (`BR-002`).
- **JSON Naming:** `camelCase` across all request/response bodies and query parameters.

---

## 2. HTTP Methods, Safety & Idempotency

| Method | Semantics | Safe? | Idempotent? | Typical Use in iSM Timetables |
| --- | --- | :---: | :---: | --- |
| `GET` | Read resource / collection / binary export | Yes | Yes | Profiles, lists, job polling, views, Excel/PDF downloads |
| `POST` | Create resource or trigger command/transition | No | Only w/ `Idempotency-Key` | Register, login, submit generation job, swap, publish, cancel |
| `PUT` | Complete replacement of resource/set | No | Yes | Calendar layout, school settings, logo upload, availability, block specs, overrides |
| `PATCH` | Partial update of selected fields | No | Yes (with revision guard) | School profile, standard/class/subject/teacher metadata, soft deactivation |
| `DELETE` | Remove resource or restore inheritance | No | Yes | Delete override (restore Standard), remove assignment, revoke session |

---

## 3. HTTP Status Codes & Distinction Rules

| Code | Meaning | When Used in iSM Timetables |
| --- | --- | --- |
| `200 OK` | Synchronous success w/ body | Reads, updates, swaps, publication success, **retrieving an `INFEASIBLE` or `FAILED` generation job resource** |
| `201 Created` | Resource created | Registration, year, standard, class, subject, teacher, assignment, cloned draft (`Location` header) |
| `202 Accepted` | Accepted for async/deferred action | `POST /generation-jobs` (`Location` header pointing to `/generation-jobs/{jobId}`), password recovery request |
| `204 No Content` | Success w/ empty body | Logout, password reset confirm, override delete (restore inheritance), assignment delete, session revoke |
| `400 Bad Request` | Malformed syntax / unreadable JSON / bad UUID or query param | Unparseable JSON, invalid `UUID`, unknown enum token |
| `401 Unauthorized` | Missing, invalid, or expired authentication session | Unauthenticated access to protected route, invalid login credentials |
| `403 Forbidden` | Authenticated, but denied authorization or CSRF failed | Missing/invalid `X-XSRF-TOKEN`, missing `PRINCIPAL` role, revoked membership |
| `404 Not Found` | Resource absent **or belongs to another school** | Prevents cross-school ID existence enumeration (`AC-001`) |
| `409 Conflict` | Domain/state/concurrency conflict | Duplicate code/email, `STALE_CANDIDATE`, `IMMUTABLE_VERSION`, `ACTIVE_JOB_EXISTS`, `IDEMPOTENCY_CONFLICT`, `PUBLICATION_CONFLICT` |
| `412 Precondition Failed` | `If-Match` ETag mismatch | Editing draft timetable or mutable resource with stale ETag |
| `413 Content Too Large` | Payload/upload exceeds server cap | Oversized logo upload or request body |
| `415 Unsupported Media Type` | Wrong `Content-Type` | Sending plain text/XML to JSON endpoint or spoofed upload |
| `422 Unprocessable Content` | Syntactically valid JSON violating validation or domain rules | Field validation errors, `BR-005` block sum mismatch, capacity exceeded, pre-generation failures (**no job created!**), invalid manual swap |
| `429 Too Many Requests` | Rate limit exceeded | Includes `Retry-After` header |
| `500 Internal Server Error` | Unexpected server fault | Safe generic RFC 9457 Problem Details + `correlationId` (zero stack traces!) |
| `503 Service Unavailable` | Dependency/capability unavailable | DB unreachable, exhausted pool, or PDF export disabled (`OQ-019`) |

**Key Distinction (Never Return `200` for Errors!):**
- Malformed JSON (`400`) vs. Field validation / domain rule failure (`422`) vs. Stale ETag (`412`) vs. Domain state conflict (`409`) vs. Mathematical infeasibility fetched via `GET /generation-jobs/{jobId}` (`200 OK` carrying `status: "FAILED", outcome: "INFEASIBLE"`!).

---

## 4. Filtering, Sorting & Pagination

- **Pagination Parameters (Collection Lists):** `?page=0&size=25` (0-indexed `page >= 0`, `size` default `25`, max `100`).
- **Response Envelope (`PageResponse<T>`):**
  ```json
  {
    "items": [],
    "page": 0,
    "size": 25,
    "totalElements": 44,
    "totalPages": 2
  }
  ```
- **Sorting:** `?sort=displayName,asc` (allowlisted field names **only** — never passed raw to SQL `ORDER BY`!).
- **Filtering:** Typed query params per endpoint (e.g., `?active=true&employmentType=FULL_TIME&search=Sharma`). Bounded search length (`max 100 chars`).
- **Non-Paginated Small Sets:** Standards, working days, academic years (`<= 50` rows) may return `{ "items": [...] }`.

---

## 5. Data Formats, Dates, Timezones & Identifiers

- **Identifiers:** UUIDv7 string (`format: uuid`, lowercase hyphenated RFC 9562). Never exposed sequential integers.
- **Calendar Dates:** ISO-8601 `YYYY-MM-DD` (`effectiveStartDate`, `effectiveEndDate`, `academicYear.startDate`).
- **Wall-Clock Period Times:** ISO-8601 local time `HH:mm` or `HH:mm:ss` (`08:15`, `09:00`) interpreted in the school's IANA timezone (`Asia/Kolkata`, etc.).
- **Timestamps (Events/Audits/Jobs):** ISO-8601 UTC instant (`2026-06-15T09:30:00Z`).
- **Null Representation (OpenAPI 3.1.1 / JSON Schema 2020-12):** Use `type: ["string", "null"]` (not deprecated OpenAPI 3.0 `nullable: true`). Omit unset optional request fields; preserve explicit `null` when clearing nullable fields on `PATCH`/`PUT`.

---

## 6. Headers, Content Negotiation & Correlation

| Header | Direction | Purpose |
| --- | --- | --- |
| `Content-Type` | Both | `application/json` (default), `multipart/form-data` (logo), `application/problem+json` (errors), `.xlsx`/`application/pdf` (exports) |
| `Accept` | Request | `application/json` or binary MIME for exports |
| `Cookie` / `Set-Cookie` | Both | `JSESSIONID` (`HttpOnly`, `SameSite=Lax`, `Secure` in prod) + `XSRF-TOKEN` (JS-readable) |
| `X-XSRF-TOKEN` | Request | Required on state-changing requests (`POST`/`PUT`/`PATCH`/`DELETE`) |
| `X-Correlation-Id` | Both | Optional client-supplied correlation UUID (validated length/charset); server echoes or generates UUIDv7 for log tracing |
| `Idempotency-Key` | Request | Required on `POST /generation-jobs` & `POST /timetables/{versionId}/publications` (`16–128` printable ASCII chars) |
| `ETag` / `If-Match` | Both | Quoted content/version token (e.g., `"v3"`, `"rev-5"`) for optimistic concurrency on edits/updates |
| `Location` | Response | Canonical URL for newly created resource (`201`) or async job status (`202`) |
| `Retry-After` | Response | Suggested polling/retry delay in seconds on `429`, `503`, and optional polling hint on `202` |
| `Cache-Control` | Response | `no-store` on all auth/tenant/export JSON and binary responses |
| `X-Content-Type-Options` | Response | `nosniff` |

---

## 7. Optimistic Concurrency & Idempotency Strategy

1. **Three Distinct Revision Axes (Never Conflated!):**
   - **`schedulingConfigRevision`** (`schools.scheduling_config_revision`): School-wide monotonic counter bumped on every **scheduling-relevant** config mutation (`BR-018`). Returned in config status, generation job snapshot, and timetable metadata.
   - **`contentRevision`** (`timetable_versions.content_revision`): Per-version monotonic counter bumped on every manual lesson edit/swap.
   - **Row Optimistic Lock (`ETag` / `version_lock`):** Prevents lost updates when two tabs edit the same mutable record (`teachers`, `class_sections`, `timetable_versions`, `timetable_publications`).
2. **Chosen Coherent Strategy:**
   - **Reads (`GET`)** of mutable aggregates return `ETag: "<revision>"`.
   - **Mutations (`PATCH`/`PUT`/`POST swaps`)** accept **`If-Match`** (preferred HTTP standard) — returning **`412 Precondition Failed`** if stale.
   - **Create-vs-Update `PUT` Resources (Phase 13.1):** On `subject_requirements` (`STANDARD` and `CLASS_OVERRIDE`), clients must explicitly signal intent: **`If-None-Match: *`** for create-only (`412` if already present, even if inactive) or **`If-Match`** for update/delete-only (`412` if stale/absent). Missing both headers returns **`428 Precondition Required`**; supplying both or an unsupported `If-None-Match` value returns **`400 Bad Request`**.
   - **Domain Commands (`POST /generation-jobs`, `POST /timetables/{versionId}/publications`)** require explicit `expectedConfigRevision` (and/or `expectedContentRevision`) in the request body **plus** `Idempotency-Key` header — returning **`409 STALE_CONFIGURATION` / `409 STALE_CANDIDATE`** if drifted.
3. **Idempotency Semantics:**
   - Same `(schoolId, idempotencyKey)` + **matching SHA-256 request fingerprint** → returns the existing job/publication (`200 OK` or `202 Accepted` w/ `Idempotency-Replayed: true`).
   - Same `(schoolId, idempotencyKey)` + **different payload fingerprint** → **`409 IDEMPOTENCY_CONFLICT`**.
