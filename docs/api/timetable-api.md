# Timetable Management, Editing & Publication API — iSM Timetables

**Document Status:** `PROPOSED` (Phase 5 Design) | **Base Path:** `/api/v1` | **OpenAPI:** [openapi.yaml](openapi.yaml)

---

## 1. Endpoint Summary (`11` Operations)

All endpoints require authenticated active `PRINCIPAL` membership; mutations require `X-XSRF-TOKEN`.

| Method | Path | `operationId` | Concurrency / Key Guard | FR / BR / AC |
| --- | --- | --- | --- | --- |
| `GET` | `/academic-years/{yearId}/timetables` | `listTimetableVersions` | Filter `versionKind` | `FR-048`, `FR-049` |
| `GET` | `/timetables/{versionId}` | `getTimetableVersion` | Returns `ETag` + `isStale` + `publishEligible` | `FR-048`, `AC-027` |
| `POST` | `/timetables/compare` | `compareTimetables` | 2–5 tenant-owned versions; warns if weights differ (`OQ-012`) | `FR-046`, `FR-048` |
| `POST` | `/timetables/{versionId}/drafts` | `cloneTimetableToDraft` | Creates editable `DRAFT` copy (`201`) | `FR-054`, `FR-057` |
| `POST` | `/timetables/{versionId}/swaps` | `swapDraftLessons` | Draft-only (`409 IMMUTABLE_VERSION` otherwise), `If-Match` + `expectedContentRevision`, backend hard/soft validation (`422` clash) | `FR-054`, `FR-057`, `AC-034` |
| `PATCH` | `/timetables/{versionId}/lessons/{lessonId}/lock` | `setTimetableLessonLock` | Draft-only + `If-Match` | `FR-056`, `AC-012` |
| `POST` | `/timetables/{versionId}/revalidations` | `revalidateTimetable` | Runs `DefaultScheduleValidator` vs live `schedulingConfigRevision` (`AC-028`) | `FR-047`, `BR-019` |
| `POST` | `/timetables/{versionId}/publications` | `publishTimetable` | `Idempotency-Key` + `expectedConfigRevision` + `expectedContentRevision`; locks `schools FOR SHARE` → `academic_years FOR UPDATE` → `timetable_versions FOR UPDATE` + GiST | `FR-048`, `FR-049`, `AC-017`, `AC-027`–`029` |
| `GET` | `/academic-years/{yearId}/publications` | `listPublications` | Optional `?effectiveDate=YYYY-MM-DD` lookup | `FR-049`, `AC-035` |
| `POST` | `/publications/{publicationId}/cancellation` | `cancelScheduledPublication` | `If-Match` + `leaveGap` boolean (multi-future safe!) | `FR-049`, `AC-035` |
| `POST` | `/timetables/{versionId}/rollback` | `rollbackToTimetableVersion` | `Idempotency-Key`; creates new audit-logged publication (`BR-015`) | `FR-049`, `AC-035` |

---

## 2. Multi-Future Publication Cancellation (`POST /publications/{publicationId}/cancellation`)
With `A [2026-01-01, 2026-04-01)`, `B [2026-04-01, 2026-07-01)`, `C [2026-07-01, )`:
- Cancelling **`B`** with `leaveGap: false` transitions `B → CANCELLED` and extends **`A` strictly to `[2026-01-01, 2026-07-01)`**, preserving **`C`** untouched!
- Cancelling **`C`** (final) with `leaveGap: false` restores predecessor to `[start, )`.
- Passing `leaveGap: true` explicitly leaves the cancelled window unscheduled (`gapLeftExplicit: true`).
- All concurrent publish/cancel calls serialize via `academic_years FOR UPDATE` + `@Version` + GiST `ex_pub_no_overlap`.

---

## 3. Revision & Concurrency Distinction
1. `schedulingConfigRevision` — live school rules revision (`BR-018`).
2. `contentRevision` — draft lesson edits counter (invalidates old validation on edit!).
3. `versionLock` (`ETag`) — JPA optimistic lock protecting concurrent edits.
4. `publication_status` (`ACTIVE`, `SCHEDULED`, `SUPERSEDED`, `CANCELLED`) — authoritative timeline state in `timetable_publications` (**no** `publication_pointers` table!).

- **Planned Tests:** `API-IT-030`–`037`, `DB-IT-026`–`029`.
