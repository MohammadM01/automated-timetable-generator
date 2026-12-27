# End-to-End User Flow — iSM Timetables

**Document Status:** `PROPOSED` (Phase 2.1 — Complete 30-Stage Journey)

> Every browser-to-database interaction flows strictly through **Spring Security → Spring Boot API → Authorized Application Services → PostgreSQL**. The React SPA never accesses PostgreSQL directly.

---

## 1. Visual Overview (Sequence Diagrams)

### Part A — Onboarding, Setup & Configuration (Stages 1–14)

```mermaid
sequenceDiagram
    actor Principal
    participant SPA as React SPA
    participant SEC as Spring Security
    participant CFG as SchoolConfig Services
    participant DB as PostgreSQL

    Principal->>SPA: Open website (1)
    SPA-->>Principal: Load SPA shell (2)
    Principal->>SPA: Register or log in (3)
    SPA->>SEC: HTTPS POST /auth/register or /login
    SEC->>DB: Verify hashed password & active school_memberships (4-5)
    SEC-->>SPA: 200 OK (HttpOnly session cookie + CSRF token)
    SPA-->>Principal: Dashboard (6)
    Principal->>SPA: Configure principal limits, calendar, teachers, standards/divisions, subjects, assignments & rules (7-14)
    SPA->>CFG: HTTPS REST CRUD (DTOs + Zod/Bean Validation)
    CFG->>DB: Short TX saves + bump schedulingConfigRevision on scheduling edits
    CFG-->>SPA: Updated config & reconciliation summary
```

### Part B — Generation, Verification, Publication & Revision (Stages 15–30)

```mermaid
sequenceDiagram
    actor Principal
    participant SPA as React SPA
    participant API as Generation / Timetable / Export API
    participant DB as PostgreSQL
    participant WRK as Bounded Worker + CP-SAT + IndVal

    Principal->>SPA: Click Generate Timetable (15-16)
    SPA->>API: POST /generation-jobs (Idempotency-Key)
    API->>DB: Pre-validate; TX1 immutable snapshot + QUEUED job (17-18)
    API-->>SPA: 202 Accepted (jobId)
    WRK->>DB: TX2 Claim w/ lease (SKIP LOCKED), release conn (19)
    Note over WRK: In-memory CP-SAT model + solve + IndVal (20-22)
    WRK->>DB: TX3 Fence check + persist verified candidates (23)
    SPA->>API: Poll status & compare alternatives (24)
    Principal->>SPA: Choose candidate & click Publish (25)
    API->>DB: Atomic publish checks (rev, @Version, scope, frozen labels) (26-27)
    API-->>SPA: Published confirmation (views & Excel/PDF/print enabled) (28-29)
    Principal->>SPA: Later edit -> bumps revision, creates revised draft (30)
```

---

## 2. Stage-by-Stage Engineering Breakdown (Stages 1–30)

| # | User Action | Frontend Responsibility | Backend Responsibility | Database Involvement | Validation | Possible Failure | Expected User-Facing Response |
| ---: | --- | --- | --- | --- | --- | --- | --- |
| 1 | Principal opens website | Browser requests static SPA bundle | Served by static host / edge CDN | None | TLS/HTTPS check | Network/DNS outage | Friendly offline/retry message |
| 2 | Frontend loads | Hydrates React router, checks `/auth/me` | Returns `401` if anonymous or user summary | Session lookup if cookie present | Cookie validity | Expired session | Redirect smoothly to login |
| 3 | Principal registers or logs in | Form validation (Zod), submits email/password | Auth controller routes to Identity module | Read/create `users` + `school_memberships` | Email format, password policy | Weak password / duplicate email / brute force | Clear field error or generic `401` (`429` if rate-limited) |
| 4 | Authentication verified | Stores minimal session state in memory (no secrets in localStorage) | Verifies Argon2id/bcrypt hash, rotates session ID (fixation protection) | Persist server session record | Credential match & account active | Wrong creds / locked account | Generic invalid-credentials notice |
| 5 | School membership established | Loads active school summary | Resolves `TenantContext.schoolId` strictly from DB membership | `SELECT` active membership row | Membership active | Missing/revoked membership | `403` access-denied message |
| 6 | Dashboard loads | Displays setup checklist, active year, published status | Aggregates summary DTO for `schoolId` | Tenant-scoped read queries | Tenant scoping | DB unavailable (`503`) | Setup checklist or retry banner |
| 7 | Principal configures teaching limits | Principal onboarding card (`0` periods OR teaching rules) | Creates/updates optional linked `Teacher` record (`BR-003`) | `teachers`, `teacher_workload_rules`, bump revision | Non-negative caps, daily ≤ open slots | Impossible cap (`12 > 5×2`) | Inline cap violation warning |
| 8 | School calendar configured | Working days, variable daily periods, breaks, assembly UI | Validates non-overlapping bell slots & break boundaries | `academic_years`, `day_period_layouts`, `time_slots`, bump revision | Valid time ordering, ≥ 1 open slot | Overlapping recess / 0 periods | Specific slot overlap error |
| 9 | Teachers entered (or future bulk import) | Teacher form w/ availability matrix (no unique-name requirement) | Generates immutable internal UUIDs, saves caps & availability | `teachers`, `teacher_eligibilities`, `teacher_availability`, bump revision | Employment type, valid slot refs | Duplicate import row *(V1.3)* | Saved confirmation / row error report |
| 10 | Standards & divisions created | Dynamic grade/division builder (`V-G1..V-G3`) | Creates records without hardcoded grade limits | `standards`, `divisions`, `class_sections`, bump revision | Unique division name within standard | Duplicate section label | Field-level conflict message |
| 11 | Subjects configured | Subject CRUD w/ unique-per-school code, color, category | Validates code uniqueness scoped by `school_id` | `subjects`, bump revision (if rule-relevant) | Required name/code | Duplicate code in same school | `409` duplicate subject code |
| 12 | Weekly subject requirements defined | Block breakdown builder (`2 dbl + 3 sgl = 7`) & override toggle | Checks `Σ(duration×count) == total` (`BR-005`), saves complete override row (`BR-023`) | `subject_requirements` / `division_overrides`, bump revision | Exact block sum (no auto-rounding) | Odd leftover mismatch (`6 != 7`) | Exact deficit/surplus diagnostic |
| 13 | Teacher assignments established | Matrix linking teacher × subject × class × periods | Reconciles class-subject coverage & teacher load sums | `teaching_assignments`, bump revision | Cross-tenant FK check, eligible teacher | Overloaded teacher / missing class periods | Highlighted unassigned/overloaded badges |
| 14 | Scheduling rules configured | Soft weights, preferred slots, optional locked lessons | Validates lock clashes against teacher/class/breaks | `scheduling_rule_profiles`, `slot_preferences`, `locked_lessons`, bump revision | Conflicting locks, valid weights | Two locks book same teacher in 1 slot | Reject save naming conflicting locks |
| 15 | Pre-validation executes | Shows checklist & "Check Readiness" results | Checks completeness, capacities, 5-day vs `33/wk` (`EC-013`), blocks, locks | Read-only config load | All necessary-condition rules | Deficit/overload/lock conflict | Actionable `422` diagnostics with links |
| 16 | Generation requested | Sends `POST /generation-jobs` with `Idempotency-Key` | Checks AuthZ, rate limit, active-job cap (`1`/school) | Unique `(school_id, idempotency_key)` check | Tenant cap & idempotency | Duplicate active job | Existing `jobId` returned or `409 Conflict` |
| 17 | Immutable snapshot created | — (backend internal) | Serializes frozen config + `sourceConfigRevision` | `TX1` inserts `generation_snapshots` | Schema version stamp | Serialization error | `500` safe error (zero partial job) |
| 18 | Persistent job queued | Shows queued badge, begins polite polling | Inserts `QUEUED` job row atomically with snapshot | Same `TX1` commits `generation_jobs` | Legal initial state (`BR-022`) | DB rollback | Error toast; safe to retry |
| 19 | Background worker claims job | Polls `GET /generation-jobs/{id}` | Claims via `FOR UPDATE SKIP LOCKED`, sets lease & `attempt_no`, **releases DB conn** | `TX2` short update | Unclaimed `QUEUED` row | Worker crash → lease expires & recovers | Status transitions to `RUNNING` |
| 20 | CP-SAT constructs model | Shows running progress indicator | Preprocesses & prunes domains; builds sparse variables & hard/soft constraints | None (pure memory) | `MODEL_INVALID` guard | Buggy constraint → `SOLVER_ERROR` | Safe error notice + reference ID |
| 21 | Solver searches for schedules | Displays elapsed timer & **Cancel** button | Runs CP-SAT w/ time budget, `num_search_workers`, cancel callback, `stopReason` | Optional lightweight heartbeat | Timeout ≠ Infeasible (`BR-009`) | `INFEASIBLE` / `TIMED_OUT_NO_SOLUTION` / `CANCELLED` | Distinct clear outcome message |
| 22 | Independent validation occurs | — (backend internal) | Pure-Java checker verifies `CON-H01`–`CON-H20` from scratch | None (pure memory) | Zero hard violations (`BR-010`) | Hard violation caught → `SOLVER_ERROR` | Candidate rejected; never publishable |
| 23 | Valid candidates persisted | Loads candidate list & score breakdowns | `TX3` verifies `(attempt_no, lease_owner)` fencing token & stores verified candidates | `TX3` commits `timetable_versions`, `entries`, job `SUCCEEDED` | Fencing check (`0 rows` if stale) | Stale worker / transient TX fault | Shows `1..N` verified candidates + scores |
| 24 | Principal compares options | Side-by-side grid, gaps, daily spread, penalty breakdown | Serves comparable candidate projections | Tenant-scoped read queries | Same `configRevision` warning | Fewer alternatives than requested (`AC-021`) | Honest note showing available options |
| 25 | Principal chooses a candidate | Reviews `STALE` badge if config changed; clicks Publish | Revalidates if requested (`AC-028`) or prepares publish payload | Optional revalidation record | `validatedConfigRevision == live` | Stale candidate clicked | Direct publish blocked; prompt Revalidate or Regenerate |
| 26 | Publication checks occur | Sends `expectedPointerVersion` & `expectedConfigRevision` | Atomic TX checks IndVal pass, rev match, `@Version`, effective date overlap (`BR-013`) | `SELECT ... FOR UPDATE` pointer + live revision | Zero hard clashes, zero scope overlap | Concurrent edit / conflict | `409` safe abort; live timetable untouched |
| 27 | Timetable published | Updates dashboard to show active published version | Freezes display labels (`BR-021`), swaps old `PUBLISHED` → `SUPERSEDED`, appends audit | Single atomic commit TX | DB unique/version checks | DB error rolls back TX completely | Published confirmation w/ timestamp |
| 28 | Teacher & class views available | Master, class, combined, teacher, free-teacher sticky grids w/ filters | Serves tenant-scoped read DTOs via API | Indexed queries on `(school_id, version_id)` | Authorized membership | Unauthorized foreign ID (`403`/`404`) | Clean interactive grids |
| 29 | Reports downloaded | Triggers `.xlsx`, PDF *(per `OQ-019`)*, or A3/A4 browser print | Streams POI workbook w/ formula-injection escaping (`BR-017`) & frozen labels | Read-only queries | File size/memory bounds | Export timeout / memory guard | Styled file download / clean print pages |
| 30 | Subsequent changes create revised drafts | Edits live config or swaps draft lessons w/ conflict check | Bumps `schedulingConfigRevision` (marks older unpublished candidates stale) while keeping `V1` frozen | New draft rows; published `V1` untouched | Hard clash blocks draft save (`AC-034`) | Editing locked slot rejected | Published `V1` stays live until `V2` published |

---

## Related Documentation

- [High-Level Design (HLD)](../03-hld.md)
- [Requirements Specification](../01-requirements.md)
- [High-Level Architecture Diagram](../diagrams/high-level-architecture.md)
- [Timetable Generation Flow](../diagrams/timetable-generation-flow.md)
- [Timetable Publication Flow](../diagrams/timetable-publication-flow.md)
