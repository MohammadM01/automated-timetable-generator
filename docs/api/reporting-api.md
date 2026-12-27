# Views, Reporting, Exports & Audit API — iSM Timetables

**Document Status:** `PROPOSED` (Phase 5 Design) | **Base Path:** `/api/v1` | **OpenAPI:** [openapi.yaml](openapi.yaml)

---

## 1. Endpoint Summary (`10` Operations: `9` Views/Reports/Exports + `1` Audit)

| Method | Path | `operationId` | Content-Type | Security / Behavior | FR / AC |
| --- | --- | --- | --- | --- | --- |
| `GET` | `/timetables/{versionId}/views/master` | `getMasterTimetableView` | `application/json` | Filter by `standardId`, `classSectionId`, `teacherId`, `subjectId`, `dayOfWeek` | `FR-051`, `FR-053`, `AC-040` |
| `GET` | `/timetables/{versionId}/views/classes` | `getClassTimetableViews` | `application/json` | Single or combined (`?classSectionIds=`) | `FR-051`, `AC-040` |
| `GET` | `/timetables/{versionId}/views/teachers` | `getTeacherTimetableViews` | `application/json` | Single or combined (`?teacherIds=`) | `FR-051`, `AC-040` |
| `GET` | `/timetables/{versionId}/views/free-teachers` | `getFreeTeachersView` | `application/json` | `?timeSlotId=` or `?dayOfWeek=` | `FR-051` |
| `GET` | `/timetables/{versionId}/reports/workload` | `getWorkloadReport` | `application/json` | Per-teacher assigned vs max/free summary | `FR-051`, `FR-032` |
| `GET` | `/timetables/{versionId}/reports/free-periods` | `getFreePeriodsReport` | `application/json` | Per-teacher daily/weekly free teaching slots | `FR-051` |
| `GET` | `/timetables/{versionId}/exports/excel` | `exportTimetableExcel` | `.xlsx` binary | Streamed Apache POI `SXSSF`; formula-injection escaped (`BR-017`); `no-store`; `nosniff` | `FR-060`, `FR-061`, `AC-018`, `AC-040` |
| `GET` | `/timetables/{versionId}/exports/pdf` | `exportTimetablePdf` | `application/pdf` | **Conditional pending `OQ-019`** (`503 EXPORT_PDF_UNAVAILABLE` if disabled!) | `FR-064`, `AC-026` |
| `GET` | `/timetables/{versionId}/print-view` | `getPrintTimetablePayload` | `application/json` | Print-optimized A3/A4 landscape data w/ frozen historical labels | `FR-063`, `AC-025` |
| `GET` | `/audit-events` | `listAuditEvents` | `application/json` | **Read-only** paginated tenant audit log (zero PUT/PATCH/DELETE!) | `NFR-011` |

---

## 2. Binary Export Security & Headers
- **Response headers:**
  - `Content-Type: application/vnd.openxmlformats-officedocument.spreadsheetml.sheet` (Excel) or `application/pdf` (PDF)
  - `Content-Disposition: attachment; filename="ism-timetable-<sanitized-scope>.xlsx"` (strict allowlisted filename sanitizer — zero path traversal / CRLF injection!)
  - `Cache-Control: no-store`
  - `X-Content-Type-Options: nosniff`
- **Historical label fidelity:** For `PUBLISHED`/`SUPERSEDED`/`ARCHIVED` versions, exports read frozen `historical_teacher_name`, `historical_subject_name`, `historical_class_name` (`BR-021`, `AC-030`).
- **No permanent public URLs:** Every download requires an active authenticated session + verified tenant ownership (`404` for foreign `versionId`).
- **No DB TX during streaming:** Data is read in one fast snapshot query (`versionId` pinned, preventing torn reads during publish!), connection released, then streamed via `SXSSFWorkbook`.
- **Planned Tests:** `API-IT-038`–`042`, `SEC-IT-020`–`022`.
