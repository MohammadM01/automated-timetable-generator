# School Configuration & Calendar API — iSM Timetables

**Document Status:** `PARTIALLY IMPLEMENTED` (Phase 14 — **`12` of `13`** operations implemented & locally verified; **`PUT /school/logo`** deferred!) | **Base Path:** `/api/v1` | **OpenAPI:** [openapi.yaml](openapi.yaml)

---

## 1. Endpoint Summary (`13` Operations)

All endpoints require authenticated active `PRINCIPAL` membership; mutations require `X-XSRF-TOKEN`.

| Method | Path | `operationId` | Bumps `schedulingConfigRevision`? | Owning Service | DB Records | FR / AC |
| --- | --- | --- | :---: | --- | --- | --- |
| `GET` | `/school` | `getSchoolProfile` | — | `SchoolService` | `schools`, `school_assets` | `FR-004` |
| `PATCH` | `/school` | `updateSchoolProfile` | **No** *(cosmetic!)* | `SchoolService` | `schools` | `FR-004`, `AC-030` |
| `PUT` | `/school/logo` | `uploadSchoolLogo` | **No** *(cosmetic!)* | `SchoolAssetService` | `school_assets` | `FR-004`, `AC-024` |
| `GET` | `/school/settings` | `getSchoolSettings` | — | `SchoolService` | `school_settings` | `FR-004`, `OQ-002` |
| `PUT` | `/school/settings` | `updateSchoolSettings` | **Yes** | `SchoolService` | `school_settings`, `schools` | `FR-016`, `BR-018` |
| `GET` | `/school/config-status` | `getConfigCompleteness` | — | `PreGenerationValidator` (checklist) | read-only config | `FR-040`, `FR-041` |
| `GET` | `/academic-years` | `listAcademicYears` | — | `CalendarService` | `academic_years`, `academic_terms` | `FR-006` |
| `GET` | `/academic-years/{yearId}` | `getAcademicYear` | — | `CalendarService` | `academic_years`, `academic_terms` (`ETag: "year-v{n}"`) | `FR-006` |
| `POST` | `/academic-years` | `createAcademicYear` | **No** *(new draft)* | `CalendarService` | `academic_years` | `FR-006`, `AC-036` |
| `PATCH` | `/academic-years/{yearId}` | `updateAcademicYear` | Yes if active flipped | `CalendarService` | `academic_years` | `FR-006`, `AC-036` |
| `POST` | `/academic-years/{yearId}/terms` | `createAcademicTerm` | No | `CalendarService` | `academic_terms` | `FR-006` |
| `GET` | `/academic-years/{yearId}/calendar` | `getCalendarLayout` | — | `CalendarService` | `working_day_layouts`, `time_slots` | `FR-008`, `FR-009` |
| `PUT` | `/academic-years/{yearId}/calendar` | `replaceCalendarLayout` | **Yes** | `CalendarService` | `working_day_layouts`, `time_slots` | `FR-008`, `FR-009`, `AC-036` |

---

## 2. Variable Daily Calendar Example (`PUT /academic-years/{yearId}/calendar`)
Supports Monday–Thursday `9` periods, Friday `5` periods, Saturday configurable, with explicit `RECESS`/`LUNCH`/`ASSEMBLY` rows.

**Key Transactional Validation Rules:**
1. **Overlap detection:** Adjacent slots must have `startTime < endTime` and zero overlap (also backed by GiST exclusion in PostgreSQL).
2. **Break groups:** Every non-`TEACHING` slot (`RECESS`, `LUNCH`, `ASSEMBLY`, `BLOCKED`) increments `breakGroupNo` server-side — consecutive lesson blocks can never span a break (`BR-008`, `CON-H15`).
3. **Referenced slot protection:** Removing/re-typing a `timeSlotId` already referenced by `teacher_slot_preferences`, `class_unavailability`, `locked_lessons`, or `scheduled_lesson_slots` is **rejected with `409 DEPENDENT_RESOURCE_CONFLICT`** — never silently discarded!
4. **Concurrency:** Requires `If-Match` ETag; stale edits return `412 PRECONDITION_FAILED`.
5. **History safety:** Published timetables retain their frozen metadata (`BR-012`, `BR-021`); existing candidates become marked `STALE` automatically when `schedulingConfigRevision` advances (`BR-018`).

**Synthetic Payload Snippet:**
```json
{
  "days": [
    {
      "dayOfWeek": 1,
      "isWorkingDay": true,
      "slots": [
        { "sequenceNo": 1, "slotType": "ASSEMBLY", "label": "Assembly", "startTime": "08:00", "endTime": "08:15" },
        { "sequenceNo": 2, "slotType": "TEACHING", "label": "P1", "startTime": "08:15", "endTime": "09:00" },
        { "sequenceNo": 3, "slotType": "TEACHING", "label": "P2", "startTime": "09:00", "endTime": "09:45" },
        { "sequenceNo": 4, "slotType": "RECESS",   "label": "Short Break", "startTime": "09:45", "endTime": "10:00" }
      ]
    },
    {
      "dayOfWeek": 5,
      "isWorkingDay": true,
      "slots": [
        { "sequenceNo": 1, "slotType": "TEACHING", "label": "P1", "startTime": "08:15", "endTime": "09:00" }
      ]
    }
  ]
}
```
- **Planned Tests:** `API-IT-008`–`011`, `SEC-IT-019` (logo upload spoofing/size).
