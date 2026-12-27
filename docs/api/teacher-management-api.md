# Teacher & Principal Management API — iSM Timetables

**Document Status:** `PROPOSED` (Phase 5 Design) | **Base Path:** `/api/v1` | **OpenAPI:** [openapi.yaml](openapi.yaml)

---

## 1. Endpoint Summary (`10` Operations)

All endpoints require authenticated active `PRINCIPAL` membership; mutations require `X-XSRF-TOKEN`.

| Method | Path | `operationId` | Bumps `schedulingConfigRevision`? | Key Rules | FR / AC |
| --- | --- | --- | :---: | --- | --- |
| `GET` | `/teachers` | `listTeachers` | — | Paginated (`page`, `size`, allowlisted `sort`), filter `active`/`employmentType`/`search` | `FR-030`, `FR-031` |
| `POST` | `/teachers` | `createTeacher` | No (until assigned/policy set) | No login account required; duplicate `displayName` allowed (`BR-004`) | `FR-030`, `AC-010` |
| `GET` | `/teachers/{teacherId}` | `getTeacher` | — | Returns `ETag` (`versionLock`) | `FR-030` |
| `PATCH` | `/teachers/{teacherId}` | `updateTeacher` | **Yes** if `isActive` changes; **No** on name/label edit *(frozen in history!)* | `If-Match` checked; soft deactivation (`BR-014`) | `FR-030`, `AC-019`, `AC-030` |
| `PUT` | `/teachers/{teacherId}/eligibilities` | `replaceTeacherEligibilities` | **Yes** | `standardId` & `academicYearId` XOR enforced (`DB-IT-006`) | `FR-031`, `AC-038` |
| `PUT` | `/academic-years/{yearId}/teachers/{teacherId}/workload-policy` | `upsertTeacherWorkloadPolicy` | **Yes** | Separates `maxDaily`, `maxWeekly`, `exactWeeklyTarget`, `preferredWeeklyTarget`, `minFreePerDay/Week`, `maxConsecutive` (`OQ-001`) | `FR-032`, `AC-005` |
| `PUT` | `/academic-years/{yearId}/teachers/{teacherId}/availability` | `replaceTeacherAvailability` | **Yes** | `UNAVAILABLE`, `PREFERRED`, `ADMIN_FREE_REQUIRED` (unique per slot!) | `FR-033`, `AC-038` |
| `GET` | `/academic-years/{yearId}/teachers/{teacherId}/workload-summary` | `getTeacherWorkloadSummary` | — | Reconciles assigned weekly periods vs caps/targets | `FR-032`, `FR-038` |
| `GET` | `/academic-years/{yearId}/principal-profile` | `getPrincipalTeachingProfile` | — | Returns linked unified `Teacher` profile | `FR-012`–`FR-015` |
| `PUT` | `/academic-years/{yearId}/principal-profile` | `upsertPrincipalTeachingProfile` | **Yes** | Supports `teachingEnabled: false` (`0` periods, `BR-003`) | `FR-012`–`FR-015`, `AC-003`, `AC-004` |

---

## 2. Privacy & Workload Modeling Rules
- **Minimal PII:** V1.0 teacher APIs do **not** require or expose teacher personal phone numbers, home addresses, payroll numbers, or email login credentials (optional opaque `teacherCode` only).
- **Principal Zero-Teaching Example:**
  ```json
  {
    "teachingEnabled": false,
    "workloadPolicy": { "teachingEnabled": false, "maxDailyPeriods": 0, "maxWeeklyPeriods": 0 },
    "eligibilities": [],
    "availability": []
  }
  ```
- **Impossible Cap Guard:** Setting `exactWeeklyTarget > maxWeeklyPeriods` returns **`422 WORKLOAD_LIMIT_EXCEEDED`**.
- **Unresolved Minor Contract Gap (Flagged in Phase 6 Audit):** Current OpenAPI defines `PUT` (write) without matching `GET` (read) endpoints for `/teachers/{teacherId}/eligibilities`, `/academic-years/{yearId}/teachers/{teacherId}/workload-policy`, and `/academic-years/{yearId}/teachers/{teacherId}/availability` — and `GET /teachers/{teacherId}` currently summarizes *"details and eligibilities"* while `TeacherResponse` omits those nested fields (similarly `class-sections/{id}/unavailability` and `locked-lessons` are `PUT`-only). Close these read endpoints prior to building the teacher/calendar edit forms.
- **Planned Tests:** `API-IT-016`–`019`.
