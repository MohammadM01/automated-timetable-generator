# Teacher & Principal Management API — iSM Timetables

**Document Status:** `IMPLEMENTED` (Phase 14 — **`14` of `14`** operations implemented; `workload-summary` now returns live `assignedWeeklyPeriods`, and `workload-detail` returns class-subject breakdown) | **Base Path:** `/api/v1` | **OpenAPI:** [openapi.yaml](openapi.yaml)

---

## 1. Endpoint Summary (`14` Operations)

All endpoints require authenticated active `PRINCIPAL` membership; mutations require `X-XSRF-TOKEN`.

| Method | Path | `operationId` | Status | Bumps `schedulingConfigRevision`? | Key Rules | FR / AC |
| --- | --- | --- | :---: | :---: | --- | --- |
| `GET` | `/teachers` | `listTeachers` | `IMPLEMENTED` | — | Paginated (`page`, `size` ≤ 100, allowlisted `sort`), filter `active`/`employmentType`/`principalProfile`/`search` | `FR-030`, `FR-031` |
| `POST` | `/teachers` | `createTeacher` | `IMPLEMENTED` | Yes | No login account required; duplicate `displayName` allowed (`BR-004`); normalized per-school `teacherCode` | `FR-030`, `AC-010` |
| `GET` | `/teachers/{teacherId}` | `getTeacher` | `IMPLEMENTED` | — | Returns `ETag` (`"teacher-v{versionLock}"`) | `FR-030` |
| `PATCH` | `/teachers/{teacherId}` | `updateTeacher` | `IMPLEMENTED` | **Yes** if `active` changes; **No** on name/code edit | `If-Match` checked (`428`/`412`); soft deactivation (`BR-014`); note availability edits advance teacher `versionLock` | `FR-030`, `AC-019`, `AC-030` |
| `GET` | `/teachers/{teacherId}/eligibilities` | `getTeacherEligibilities` | `IMPLEMENTED` | — | Closes Phase 6 `PUT`-only gap; returns `ETag: "elig-r{eligibilityRevision}"` | `FR-031`, `AC-038` |
| `PUT` | `/teachers/{teacherId}/eligibilities` | `replaceTeacherEligibilities` | `IMPLEMENTED` | Yes (if changed) | **`If-Match: "elig-r{eligibilityRevision}"` required (`428`/`412`)**; scoped (`subjectId` + nullable `(yearId, standardId)` pair); `NULLS NOT DISTINCT`; qualifications survive temp deactivation | `FR-031`, `AC-038` |
| `GET` | `/academic-years/{yearId}/teachers/{teacherId}/workload-policy` | `getTeacherWorkloadPolicy` | `IMPLEMENTED` | — | Closes Phase 6 `PUT`-only gap; returns `ETag` (`"workload-v{n}"` or `"workload-none"`) + `effectiveWeeklyUpperBound` + `diagnostics` | `FR-032`, `AC-005` |
| `PUT` | `/academic-years/{yearId}/teachers/{teacherId}/workload-policy` | `upsertTeacherWorkloadPolicy` | `IMPLEMENTED` | Yes (if changed) | Separates `maxDaily`, `maxWeekly`, `exactWeeklyTarget`, `preferredWeeklyTarget`, `minFreePerDay/Week`, `maxConsecutive` (`OQ-001`) | `FR-032`, `AC-005` |
| `GET` | `/academic-years/{yearId}/teachers/{teacherId}/availability` | `getTeacherAvailability` | `IMPLEMENTED` | — | Closes Phase 6 `PUT`-only gap; returns sparse prefs, durable `unavailableDays`, resolved grid, composite `ETag` `"avail-r{availRev}-c{calRev}"` | `FR-033`, `AC-038` |
| `PUT` | `/academic-years/{yearId}/teachers/{teacherId}/availability` | `replaceTeacherAvailability` | `IMPLEMENTED` | Yes (if changed) | Whole-day `UNAVAILABLE`/`ADMIN_FREE_REQUIRED` XOR slot-level prefs; bumps `availabilityRevision` & `teachers.versionLock` | `FR-033`, `AC-038` |
| `GET` | `/academic-years/{yearId}/teachers/{teacherId}/workload-summary` | `getTeacherWorkloadSummary` | `IMPLEMENTED` | — | Pure DP daily/weekly capacity bounds + live `assignedWeeklyPeriods` (`assignmentsStatus: "ACTIVE"`) | `FR-032`, `FR-038` |
| `GET` | `/academic-years/{yearId}/teachers/{teacherId}/workload-detail` | `getTeacherWorkloadDetail` | `IMPLEMENTED` | — | Full reconciliation + assignment breakdown by class & subject | `FR-032`, `FR-038` |
| `GET` | `/academic-years/{yearId}/principal-profile` | `getPrincipalTeachingProfile` | `IMPLEMENTED` | — | Returns unified principal `Teacher` profile (`configured: false` until set) | `FR-012`–`FR-015` |
| `PUT` | `/academic-years/{yearId}/principal-profile` | `upsertPrincipalTeachingProfile` | `IMPLEMENTED` | Yes (if changed) | Supports `teachingEnabled: false` (`0` periods, `BR-003`); concurrency-safe partial unique principal index | `FR-012`–`FR-015`, `AC-003`, `AC-004` |

---

## 2. Privacy, Availability & Capacity Rules
- **Minimal PII:** V1.0 teacher APIs do **not** require or expose teacher personal phone numbers, home addresses, payroll numbers, or email login credentials (optional opaque `teacherCode` only, normalized uppercase per school).
- **Principal Zero-Teaching Example:**
  ```json
  {
    "teachingEnabled": false,
    "workloadPolicy": { "teachingEnabled": false, "maxDailyPeriods": 0, "maxWeeklyPeriods": 0 },
    "unavailableDays": [],
    "availability": []
  }
  ```
- **Impossible Cap Guard:** Setting `exactWeeklyTarget > maxWeeklyPeriods` or `exactWeeklyTarget > effectiveWeeklyUpperBound` returns **`422 WORKLOAD_LIMIT_EXCEEDED`**.
- **Individual vs School-Wide Feasibility:** `effectiveWeeklyUpperBound` is computed by a bounded pure-Java dynamic program (`TeacherCapacityCalculator`, `O(S × K)`) respecting `maxDailyPeriods`, `maxWeeklyPeriods`, `minFreePeriodsPerDay`, `minFreePeriodsPerWeek`, `maxConsecutivePeriods`, `breakResetsConsecutive`, whole-day blocks, and slot blocks. **It never guarantees school-wide timetable feasibility.**
- **Optimistic Locking Interaction:** Updating availability bumps `teachers.availability_revision` and therefore advances `teachers.version_lock` (`ETag`). Clients editing teacher profile metadata after saving availability should re-fetch `GET /teachers/{teacherId}` to obtain the fresh `ETag` (stale pre-availability ETags return `412 PRECONDITION_FAILED`).
- **Calendar Dependency Guard:** Removing/re-typing a `TEACHING` slot or removing/disabling a working day referenced by `teacher_slot_preferences` returns **`409 DEPENDENT_RESOURCE_CONFLICT`**.
- **Eligibility Precondition & Revision Interaction:** `PUT /teachers/{teacherId}/eligibilities` **requires** `If-Match: "elig-r{eligibilityRevision}"` (`428` if missing, `412` if stale). Saving eligibilities bumps `teachers.eligibility_revision` and advances `teachers.version_lock`. Archived academic years cannot be targeted by new eligibility scopes (`409`).
