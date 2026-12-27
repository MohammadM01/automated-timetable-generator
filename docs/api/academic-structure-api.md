# Academic Structure & Subject Requirements API — iSM Timetables

**Document Status:** `PROPOSED` (Phase 5 Design) | **Base Path:** `/api/v1` | **OpenAPI:** [openapi.yaml](openapi.yaml)

---

## 1. Endpoint Summary (`14` Operations)

All endpoints require authenticated active `PRINCIPAL` membership; mutations require `X-XSRF-TOKEN`.

| Method | Path | `operationId` | Key Behavior | FR / BR / AC |
| --- | --- | --- | --- | --- |
| `GET` | `/academic-years/{yearId}/standards` | `listStandards` | Ordered dynamic standards (no hardcoded grades) | `FR-017`, `AC-037` |
| `POST` | `/academic-years/{yearId}/standards` | `createStandard` | Creates standard (`code` unique per year) | `FR-017` |
| `PATCH` | `/academic-years/{yearId}/standards/{standardId}` | `updateStandard` | Rename, reorder, or soft-deactivate (`isActive: false`) | `FR-017`, `FR-023` |
| `GET` | `/academic-years/{yearId}/class-sections` | `listClassSections` | Filterable by `standardId`, `active` | `FR-018`, `FR-019` |
| `POST` | `/academic-years/{yearId}/class-sections` | `createClassSection` | Division (`G1`) + auto/custom `displayName` (`V-G1`) | `FR-018`, `FR-019`, `FR-034` |
| `PATCH` | `/academic-years/{yearId}/class-sections/{classSectionId}` | `updateClassSection` | Edit name, capacity, homeroom, `classTeacherId`, deactivate | `FR-019`, `FR-023`, `FR-034` |
| `PUT` | `/academic-years/{yearId}/class-sections/{classSectionId}/unavailability` | `replaceClassUnavailability` | Blocked slots (`CON-H10`); bumps revision | `FR-022`, `AC-037` |
| `GET` | `/subjects` | `listSubjects` | School-scoped subject catalog | `FR-024`, `AC-038` |
| `POST` | `/subjects` | `createSubject` | Unique-per-school `code`, hex color, category | `FR-024` |
| `PATCH` | `/subjects/{subjectId}` | `updateSubject` | Update metadata or soft deactivate (`BR-014`) | `FR-023`, `FR-024` |
| `GET` | `/academic-years/{yearId}/subject-requirements` | `listEffectiveSubjectRequirements` | Returns `source` (`STANDARD` / `CLASS_OVERRIDE`), `inherited`, blocks | `FR-020`, `FR-021`, `BR-023` |
| `PUT` | `/academic-years/{yearId}/standards/{standardId}/subject-requirements/{subjectId}` | `upsertStandardSubjectRequirement` | Saves Standard default (`BR-005` block sum checked); leaves existing overrides untouched! | `FR-020`, `FR-025`, `FR-026`, `FR-028` |
| `PUT` | `/academic-years/{yearId}/class-sections/{classSectionId}/subject-requirements/{subjectId}` | `upsertDivisionSubjectOverride` | Creates/replaces **complete** `CLASS_OVERRIDE` row (`weeklyPeriods=0` allowed opt-out!) | `FR-021`, `BR-023`, `EC-007` |
| `DELETE` | `/academic-years/{yearId}/class-sections/{classSectionId}/subject-requirements/{subjectId}` | `deleteDivisionSubjectOverride` | Deletes override & **explicitly restores** Standard inheritance (`204`) | `FR-021`, `AC-033`, `BR-023` |

---

## 2. Standard Inheritance vs. Complete Division Override Example
Standard `V` sets **Mathematics = `7` periods** (`2×2 + 3×1`). Division `V-G1` inherits `7`; `V-G2` creates a complete override for **`6` periods** (`2×2 + 2×1`).

```json
[
  {
    "id": "0193a8e1-0001-7000-8000-000000000001",
    "source": "STANDARD",
    "inherited": true,
    "standardId": "0193a8e0-0100-7000-8000-000000000001",
    "classSectionId": "0193a8e0-0201-7000-8000-000000000001",
    "subjectId": "0193a8e0-0301-7000-8000-000000000001",
    "weeklyPeriods": 7,
    "blocks": [{ "durationPeriods": 2, "count": 2 }, { "durationPeriods": 1, "count": 3 }],
    "schedulingConfigRevision": 8
  },
  {
    "id": "0193a8e1-0002-7000-8000-000000000002",
    "source": "CLASS_OVERRIDE",
    "inherited": false,
    "standardId": "0193a8e0-0100-7000-8000-000000000001",
    "classSectionId": "0193a8e0-0202-7000-8000-000000000002",
    "subjectId": "0193a8e0-0301-7000-8000-000000000001",
    "weeklyPeriods": 6,
    "blocks": [{ "durationPeriods": 2, "count": 2 }, { "durationPeriods": 1, "count": 2 }],
    "schedulingConfigRevision": 8
  }
]
```
- **Lesson block rule (`BR-005`):** Sending `weeklyPeriods: 7` with `blocks: [{2,2}, {1,2}]` (`6 != 7`) returns **`422 INVALID_LESSON_BLOCK`** — never silently rounded!
- **Note on Triple Blocks (`FR-027`):** `LessonBlockDto.durationPeriods` is strictly `1..2` in V1.0 OpenAPI (`3` deferred to V1.1).
- **Planned Tests:** `API-IT-012`–`015`.
