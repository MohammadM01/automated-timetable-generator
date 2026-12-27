# Academic Structure & Subject Requirements API — iSM Timetables

**Document Status:** `PARTIALLY IMPLEMENTED` (Phase 12 — **`13` of `20`** operations implemented & locally verified; all `7` subject/requirement operations remain `DEFERRED` to Phase 13) | **Base Path:** `/api/v1` | **OpenAPI:** [openapi.yaml](openapi.yaml)

---

## 1. Endpoint Summary (`20` Operations)

All endpoints require authenticated active `PRINCIPAL` membership; mutations require `X-XSRF-TOKEN`.

| Method | Path | `operationId` | Status | Key Behavior | FR / BR / AC |
| --- | --- | --- | :---: | --- | --- |
| `GET` | `/academic-years/{yearId}/standards` | `listStandards` | `IMPLEMENTED` | Ordered dynamic standards w/ aggregated active/inactive class counts | `FR-017`, `AC-037` |
| `GET` | `/academic-years/{yearId}/standards/{standardId}` | `getStandard` | `IMPLEMENTED` | Returns standard details + `ETag: "std-v{n}"` | `FR-017` |
| `POST` | `/academic-years/{yearId}/standards` | `createStandard` | `IMPLEMENTED` | Creates standard (normalized unique `code` & `name` per year) | `FR-017` |
| `PATCH` | `/academic-years/{yearId}/standards/{standardId}` | `updateStandard` | `IMPLEMENTED` | `If-Match` required (`428`/`412`); blocks deactivation w/ active classes (`409`); rename updates derived class labels automatically | `FR-017`, `FR-023` |
| `GET` | `/academic-years/{yearId}/class-sections` | `listClassSections` | `IMPLEMENTED` | Filterable by `standardId`, `active`; deterministic ordering | `FR-018`, `FR-019` |
| `GET` | `/academic-years/{yearId}/class-sections/{classSectionId}` | `getClassSection` | `IMPLEMENTED` | Returns derived `displayName` (`"<standardName> <divisionLabel>"`) + `ETag: "class-v{n}"` | `FR-018`, `FR-019` |
| `POST` | `/academic-years/{yearId}/class-sections` | `createClassSection` | `IMPLEMENTED` | Blocks inactive standard (`409`); validates optional `classTeacherId` | `FR-018`, `FR-019`, `FR-034` |
| `PATCH` | `/academic-years/{yearId}/class-sections/{classSectionId}` | `updateClassSection` | `IMPLEMENTED` | `If-Match` required; moving across standards **deferred** | `FR-019`, `FR-023`, `FR-034` |
| `POST` | `/academic-years/{yearId}/standards/{standardId}/class-sections/bulk-preview` | `previewBulkClassSections` | `IMPLEMENTED` | Pure non-mutating preview w/ conflict detection | `FR-018` |
| `POST` | `/academic-years/{yearId}/standards/{standardId}/class-sections/bulk` | `bulkCreateClassSections` | `IMPLEMENTED` | Atomic bulk creation (`prefix`/`startNumber`/`count` OR `labels`, max `50`); single revision bump | `FR-018` |
| `GET` | `/academic-years/{yearId}/class-sections/{classSectionId}/unavailability` | `getClassUnavailability` | `IMPLEMENTED` | Closes Phase 6 `PUT`-only gap; composite `ETag: "class-avail-r{availRev}-c{calRev}"` | `FR-022`, `AC-037` |
| `PUT` | `/academic-years/{yearId}/class-sections/{classSectionId}/unavailability` | `replaceClassUnavailability` | `IMPLEMENTED` | Sparse slot + durable whole-day XOR; rejects redundant slot in blocked day (`422`) | `FR-022`, `AC-037` |
| `GET` | `/academic-years/{yearId}/class-sections/{classSectionId}/capacity` | `getClassCapacity` | `IMPLEMENTED` | Pure linear scan capacity breakdown (adjacent pairs vs disjoint double blocks) | `FR-022` |
| `GET` | `/subjects` | `listSubjects` | `DEFERRED` | School-scoped subject catalog | `FR-024`, `AC-038` |
| `POST` | `/subjects` | `createSubject` | `DEFERRED` | Unique-per-school `code`, hex color, category | `FR-024` |
| `PATCH` | `/subjects/{subjectId}` | `updateSubject` | `DEFERRED` | Update metadata or soft deactivate (`BR-014`) | `FR-023`, `FR-024` |
| `GET` | `/academic-years/{yearId}/subject-requirements` | `listEffectiveSubjectRequirements` | `DEFERRED` | Returns `source` (`STANDARD` / `CLASS_OVERRIDE`), `inherited`, blocks | `FR-020`, `FR-021`, `BR-023` |
| `PUT` | `/academic-years/{yearId}/standards/{standardId}/subject-requirements/{subjectId}` | `upsertStandardSubjectRequirement` | `DEFERRED` | Saves Standard default (`BR-005` block sum checked); leaves existing overrides untouched! | `FR-020`, `FR-025`, `FR-026`, `FR-028` |
| `PUT` | `/academic-years/{yearId}/class-sections/{classSectionId}/subject-requirements/{subjectId}` | `upsertDivisionSubjectOverride` | `DEFERRED` | Creates/replaces **complete** `CLASS_OVERRIDE` row (`weeklyPeriods=0` allowed opt-out!) | `FR-021`, `BR-023`, `EC-007` |
| `DELETE` | `/academic-years/{yearId}/class-sections/{classSectionId}/subject-requirements/{subjectId}` | `deleteDivisionSubjectOverride` | `DEFERRED` | Deletes override & **explicitly restores** Standard inheritance (`204`) | `FR-021`, `AC-033`, `BR-023` |

---

## 2. Phase 12 Design Notes
- **Derived Display Labels:** `class_sections` intentionally stores `division_label` separately without duplicating `display_name` in PostgreSQL; API computes `"<standardName> <divisionLabel>"` so renaming `V → Grade 5` updates every division immediately.
- **Redundant Slot Policy:** Marking an individual teaching slot unavailable inside an already wholly blocked day returns **`422 REDUNDANT_SLOT_UNAVAILABLE`** for unambiguous state.
- **Class Capacity Caveat:** `effectiveAvailablePeriods` is computed in linear scan (`O(S)` when pre-ordered, `O(S log S)` general) distinguishing overlapping adjacent pairs (`L-1`) from disjoint double blocks (`floor(L/2)`). **It never proves school-wide timetable feasibility.**
- **Optimistic Locking Interaction:** Updating class unavailability bumps `class_sections.availability_revision` and advances `class_sections.version_lock`; re-fetch `GET /class-sections/{id}` before issuing a profile `PATCH` right after saving unavailability.
- **Moving Across Standards:** Explicitly deferred to prevent silently altering curriculum inheritance or future scheduling references.
