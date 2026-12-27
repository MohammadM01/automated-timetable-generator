# API & Security Test Plan — iSM Timetables

**Document Status:** `PROPOSED` (Phase 5 Design — **Zero Tests Implemented or Executed Yet**)  
**Counts:** **`42` API Tests (`API-IT-001`–`042`)** + **`24` Security Tests (`SEC-IT-001`–`024`)** = **`66` Planned Tests** *(complementing `DB-IT-001`–`030` from Phase 3.1)*.

---

## 1. API Functional & Integration Test Plan (`API-IT-001`–`042`)

| ID | FR / AC | Preconditions | Operation | Expected Response | Expected DB Effect | Test Type |
| --- | --- | --- | --- | --- | --- | --- |
| `API-IT-001` | `FR-001`, `AC-001` | Fresh DB + CSRF cookie | `POST /auth/register` | `201`, `Location`, `PRINCIPAL` membership | User, school, settings, membership committed | Testcontainers |
| `API-IT-002` | `FR-001` | Email registered | `POST /auth/register` same email | `409 DUPLICATE_RESOURCE` | **Zero orphan school created** | Testcontainers |
| `API-IT-003` | `FR-002`, `AC-031` | Registered principal | `POST /auth/login` | `200`, `Set-Cookie` rotated `JSESSIONID` | Row in `spring_session` | Security + TC |
| `API-IT-004` | `FR-002` | Valid login | `POST /auth/logout` | `204`, cleared cookie | Session row deleted | Security + TC |
| `API-IT-005` | `FR-002` | Active session | `GET/DELETE /schools/current/sessions` | `200` (no raw SID) / `204` | Target session removed | Security + TC |
| `API-IT-006` | `FR-003`, `AC-023` | Existing & unknown emails | `POST /auth/password-recovery` | Uniform `202` both cases | Hashed token stored only for existing user | Integration (stub) |
| `API-IT-007` | `FR-003`, `AC-023` | Valid reset token | `POST /auth/password-reset` (2×) | `204` first, `422` second | Password updated; **all sessions revoked** | Integration |
| `API-IT-008` | `FR-004`, `AC-030` | School rev = 4 | `PATCH /school` (address/name) | `200`, `ETag` bumped | `schedulingConfigRevision` **stays 4** | Integration |
| `API-IT-009` | `FR-004`, `AC-024` | Valid PNG | `PUT /school/logo` | `200` | Asset stored safely | Spring MVC |
| `API-IT-010` | `FR-006`, `AC-036` | Principal auth | `POST /academic-years` + `/terms` | `201` | Year & term persisted | Integration |
| `API-IT-011` | `FR-008`/`009`, `AC-036` | Year exists | `PUT /calendar` (Mon 9, Fri 5, Break) & overlap attempt | `200` / `422` overlap / `409` referenced slot | `breakGroupNo` computed; rev bumped | Testcontainers |
| `API-IT-012` | `FR-017`/`023` | Year exists | `POST`/`PATCH` standard deactivate | `201`/`200` | Soft `is_active=false` | Integration |
| `API-IT-013` | `FR-018`/`019`/`022`/`034` | Standard exists | Class CRUD + `PUT /unavailability` | `201`/`200` | Blocked slot stored; rev bumped | Integration |
| `API-IT-014` | `FR-020`/`024`/`026`, `AC-007` | Standard V + Math | `PUT .../standards/.../subject-requirements/...` (`2×2+2×1` vs `2×2+3×1` = 7) | `422 INVALID_LESSON_BLOCK` then `200` | Block sum strictly verified | Spring MVC + TC |
| `API-IT-015` | `FR-021`, `AC-033` | Std V=7, V-G2 override=6 | Update Std V=8; `DELETE` V-G2 override | `200`; `204` | V-G1=8, V-G2 stays 6; after DELETE → 8 | Testcontainers |
| `API-IT-016` | `FR-030`, `AC-010`, `AC-019` | Principal auth | Create two `A. Sharma`, deactivate one | `201` both; `200` | Distinct UUIDs; history intact | Integration |
| `API-IT-017` | `FR-031`, `AC-038` | Teacher + subject | `PUT /eligibilities` w/ duplicate null std & partial null | Deduplicated / `422` | `NULLS NOT DISTINCT` enforced | Testcontainers |
| `API-IT-018` | `FR-032`/`033`, `AC-005` | Teacher exists | `PUT /workload-policy` (`exact > max`) & `PUT /availability` | `422 WORKLOAD_LIMIT_EXCEEDED` / `200` | Policy & rev updated | Integration |
| `API-IT-019` | `FR-012`–`015`, `AC-003`/`004` | Active year | `PUT /principal-profile` (`teachingEnabled=false` & `2/day` cap) | `200` | Unified teacher profile synced | Integration |
| `API-IT-020` | `FR-036`/`037` | Eligible teacher | `POST /teaching-assignments` | `201` | Assignment saved; rev bumped | Integration |
| `API-IT-021` | `FR-036`, `DB-IT-018` | Req=6, assigned=4 | 2 concurrent `POST` (`+2` each) | One `201`, one `422` | Total strictly `== 6` | Concurrency TC |
| `API-IT-022` | `FR-038`/`056`, `AC-012` | Missing assign / colliding lock | `GET /coverage` & `PUT /locked-lessons` | `200` gaps / `422` conflict | Zero corrupt locks | Integration |
| `API-IT-023` | `FR-040`/`041`, `AC-022` | Missing assignments | `POST /generation-jobs` | `422 PRE_GENERATION_FAILED` | **Zero `generation_jobs` row!** | Integration |
| `API-IT-024` | `FR-042`, `AC-014` | Valid config rev=12 | `POST /generation-jobs` + concurrent edit rev=13 | `202` + `Location` | Snapshot pinned at rev=12 | Concurrency TC |
| `API-IT-025` | `FR-043`, `AC-013` | Valid config | Same `Idempotency-Key` (same vs diff payload) + diff key active | `202` replay / `409 IDEMPOTENCY_CONFLICT` / `409 GENERATION_ALREADY_ACTIVE` | Exactly `1` job row | Concurrency TC |
| `API-IT-026` | `FR-045`, `AC-015`, `BR-022` | Finished job (`INFEASIBLE` / `TIMED_OUT_NO_SOLUTION`) | `GET /generation-jobs/{jobId}` | **`200 OK`** w/ separated `status` & `outcome` | Never mislabeled! | Integration |
| `API-IT-027` | `FR-044`, `AC-020` | `RUNNING` job | `POST .../cancellation` | `202 CANCEL_REQUESTED` → `CANCELLED` | Zero publishable candidates | Concurrency TC |
| `API-IT-028` | `FR-044`, `AC-016` | Expired worker lease | Recovery sweep + late stale `TX3` | Job recovered / `EXECUTION_FAILURE` | Stale commit updates `0` rows | Concurrency TC |
| `API-IT-029` | `FR-046`, `AC-021` | Only 1 solution exists (3 req) | `GET .../candidates` | `200` returning 1 candidate | Diagnostic warning included | Solver Contract |
| `API-IT-030` | `FR-048` | Job succeeded | `GET /timetables/{versionId}` | `200` + `ETag` | `isStale` accurate | Integration |
| `API-IT-031` | `FR-046` | 2 candidates w/ diff weights | `POST /timetables/compare` | `200` (`comparableWeights: false`) | Read-only | Integration |
| `API-IT-032` | `FR-054`/`056`/`057`, `AC-034` | Live `PUBLISHED` + `DRAFT` | Swap on `PUBLISHED` vs clash swap vs valid swap on `DRAFT` | `409 IMMUTABLE_VERSION` / `422` / `200` | `PUBLISHED` untouched; `DRAFT` rev++ | Testcontainers |
| `API-IT-033` | `FR-047`, `AC-028` | Stale candidate rev=4, live=5 | `POST .../revalidations` | `200` w/ new validation row | `validatedConfigRevision=5` if pass | Testcontainers |
| `API-IT-034` | `FR-048`, `AC-027`/`029` | Stale candidate rev=4, live=5 | `POST .../publications` | `409 STALE_CANDIDATE` | Prior active untouched | Testcontainers |
| `API-IT-035` | `FR-048`, `AC-017` | 2 valid candidates | Concurrent `POST .../publications` | One `200`, one `409 PUBLICATION_CONFLICT` | Single active range (GiST) | Concurrency TC |
| `API-IT-036` | `FR-049`, `AC-035` | `A [Jan,Apr)`, `B [Apr,Jul)`, `C [Jul,)` | Cancel `B` (`leaveGap=false` vs `true`) | `200` | `A` extends **only to `Jul 1`**, `C` intact! | Testcontainers |
| `API-IT-037` | `FR-049`, `AC-035` | `V1` superseded by `V2` | `POST /timetables/{V1}/rollback` | `200` | New audit-logged publication row | Testcontainers |
| `API-IT-038` | `FR-051`/`053`, `AC-040` | Published `V1` | Master/class/teacher/free views w/ filters | `200` | Frozen labels preserved | Integration |
| `API-IT-039` | `FR-060`/`061`, `AC-040` | Published `V1` | `GET .../exports/excel?scope=MASTER` | `200` valid `.xlsx`, `no-store`, `nosniff` | Read-only; no TX held during stream | POI Test |
| `API-IT-040` | `FR-064`, `OQ-019` | PDF disabled vs enabled | `GET .../exports/pdf` | `503 EXPORT_PDF_UNAVAILABLE` (or `200` PDF post-PoC) | Read-only | Spring MVC |
| `API-IT-041` | `FR-063`, `AC-025` | Published `V1` | `GET .../print-view` + browser print | `200` + clean A3/A4 landscape pages | Read-only | MVC + Playwright |
| `API-IT-042` | `NFR-011` | Audit events logged | `GET /audit-events` + `DELETE` probe | `200` paginated / `405` on mutate | Zero deletes possible | Integration |

---

## 2. Security Test Plan (`SEC-IT-001`–`024`)

| ID | Threat / OWASP | Scenario & Expected Result | Test Type |
| --- | --- | --- | --- |
| `SEC-IT-001` | `THR-01` (`API2`) | Invalid password / unknown email → identical generic `401 INVALID_CREDENTIALS` (no email enumeration!) | Spring Security |
| `SEC-IT-002` | `THR-02` (`API2`) | Login rotates `JSESSIONID`; cookie has `HttpOnly`, `SameSite=Lax`, `Secure` in prod profile | Spring Security |
| `SEC-IT-003` | `THR-03` (`API2`) | Missing `X-XSRF-TOKEN` on `POST`/`PUT`/`PATCH`/`DELETE` → `403 CSRF_TOKEN_INVALID` | Spring Security |
| `SEC-IT-004` | `THR-03` (`API2`) | Invalid/stale CSRF token → `403`; refreshing `/auth/csrf` yields valid token | Spring Security |
| `SEC-IT-005` | `THR-02` (`API2`) | User A calls `DELETE /sessions/{userBRef}` → `404`; session remains active | Security + TC |
| `SEC-IT-006` | `THR-06` (`API5`) | Revoked membership w/ active cookie calls protected API → immediately `403 ACCESS_DENIED` | Security + TC |
| `SEC-IT-007` | `THR-04` (`API1`) | School A probes School B `teacherId` (GET/PATCH/policy/avail) → `404` + audit logged | Two-Tenant TC |
| `SEC-IT-008` | `THR-04` (`API1`) | School A submits assignment/calendar referencing School B `yearId`/`classId` → `404`/`422` | Two-Tenant TC |
| `SEC-IT-009` | `THR-04` (`API1`) | School A calls `compareTimetables` w/ `[ownId, schoolBId]` → `404` (zero partial leak!) | Two-Tenant TC |
| `SEC-IT-010` | `THR-04` (`API1`) | School A calls `/exports/excel` on School B `versionId` → `404` | Two-Tenant TC |
| `SEC-IT-011` | `THR-04`/`10` (`API1`) | School A lists `/audit-events` → sees zero School B rows; DB role denies `UPDATE`/`DELETE` | Two-Tenant TC |
| `SEC-IT-012` | `THR-04` (`BR-002`) | School A sends spoofed `schoolId: schoolB` in JSON/header/query → ignored/rejected; scoped to School A | Two-Tenant TC |
| `SEC-IT-013` | `THR-05` (`API3`) | Crafted JSON sends `role`, `schoolId`, `versionKind`, `schedulingConfigRevision` → unbound/rejected | Spring MVC |
| `SEC-IT-014` | `THR-07` (`API4`) | School A tries cancelling School B job (`404`) + flooding `POST /generation-jobs` (`409`/`429`) | Security + TC |
| `SEC-IT-015` | `THR-09` (`API6`) | Non-principal / unauthenticated publish attempt → `401`/`403`; stale candidate → `409` | Security + TC |
| `SEC-IT-016` | `THR-01` (`API2`) | Rapid invalid logins trigger `429 RATE_LIMIT_EXCEEDED` + `Retry-After` | Spring MVC |
| `SEC-IT-017` | `THR-07` (`API4`) | Shared-school NAT test: School B users unaffected when School A exhausts per-school bucket | Integration |
| `SEC-IT-018` | `THR-07` (`API4`) | Sending raw `numSearchWorkers: 64` in generation JSON ignored/rejected; server enforces cap | Spring MVC |
| `SEC-IT-019` | `THR-12` (Upload) | Upload `.svg`, spoofed `.exe` renamed `.png`, or `5 MB` file to `/school/logo` → `415`/`413` | Spring MVC |
| `SEC-IT-020` | `THR-13` (Export) | Teacher named `=HYPERLINK("http://x")` exported → cell starts w/ `'=` safe literal | Unit + POI |
| `SEC-IT-021` | `THR-08`/`16` | Export filename traversal attempt / PDF external URL SSRF test → sanitized / blocked | Unit + MVC |
| `SEC-IT-022` | `THR-11` (`API8`) | Forced unexpected 500 error → RFC 9457 safe message + `correlationId` (zero stack/SQL!) | Spring MVC |
| `SEC-IT-023` | `THR-11`/`15` (`API8`/`9`) | Probe `/actuator/env`, `/actuator/beans`, `/actuator/heapdump` & undocumented route → `404`/`403` | Spring Security |
| `SEC-IT-024` | `THR-02` (Headers) | Verify `CSP`, `nosniff`, `DENY`, `Referrer-Policy`, `no-store`, `HSTS` (prod), & React XSS escaping | MVC + Playwright |
