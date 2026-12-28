# Academic Structure & Subject Requirements API — iSM Timetables

**Document Status:** `IMPLEMENTED` (Phase 14 — **`25` of `25`** operations implemented; incarnation-scoped ETags `"sr-{id}-v{versionLock}"` prevent stale ETag reuse after override delete/recreate) | **Base Path:** `/api/v1` | **OpenAPI:** [openapi.yaml](openapi.yaml)

---

## 1. Endpoint Summary (`25` Operations)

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
| `GET` | `/subjects` | `listSubjects` | `IMPLEMENTED` | Paginated (`size ≤ 100`), search, filter `active`, allowlisted sort | `FR-024`, `AC-038` |
| `GET` | `/subjects/{subjectId}` | `getSubject` | `IMPLEMENTED` | Returns subject details + `ETag: "subj-v{n}"` | `FR-024` |
| `POST` | `/subjects` | `createSubject` | `IMPLEMENTED` | Normalized unique-per-school `code` & `name`, Unicode, hex color | `FR-024` |
| `PATCH` | `/subjects/{subjectId}` | `updateSubject` | `IMPLEMENTED` | `If-Match` required (`428`/`412`); blocks deactivation w/ active reqs (`409`) | `FR-023`, `FR-024` |
| `GET` | `/academic-years/{yearId}/subject-requirements` | `listEffectiveSubjectRequirements` | `IMPLEMENTED` | Returns `source` (`STANDARD` / `CLASS_OVERRIDE`), `inherited`, `singlePeriods`/`doubleBlocks`, `blocks` | `FR-020`, `FR-021`, `BR-023` |
| `GET` | `/academic-years/{yearId}/class-sections/{classSectionId}/curriculum` | `getClassCurriculum` | `IMPLEMENTED` | Resolved class curriculum + capacity diagnostics + composite `ETag: "eff-curr-s...-c...-cal...-av..."` | `FR-020`, `FR-021`, `BR-005`, `BR-023` |
| `GET` | `/academic-years/{yearId}/standards/{standardId}/subject-requirements/{subjectId}` | `getStandardSubjectRequirement` | `IMPLEMENTED` | Returns active or inactive standard row + incarnation-scoped `ETag: "sr-{id}-v{versionLock}"` | `FR-020` |
| `PUT` | `/academic-years/{yearId}/standards/{standardId}/subject-requirements/{subjectId}` | `upsertStandardSubjectRequirement` | `IMPLEMENTED` | Create (`If-None-Match: *`) or update (`If-Match`); `428` missing both, `400` both/invalid, `412` conflict/stale; leaves overrides untouched | `FR-020`, `FR-025`, `FR-026` |
| `DELETE` | `/academic-years/{yearId}/standards/{standardId}/subject-requirements/{subjectId}` | `deactivateStandardSubjectRequirement` | `IMPLEMENTED` | `If-Match` required (`428`/`412`); soft-deactivates (`is_active=false`, idempotent `204` no-op); preserves standalone overrides, other standards & subject catalogue | `FR-020`, `BR-023` |
| `GET` | `/academic-years/{yearId}/class-sections/{classSectionId}/subject-requirements/{subjectId}` | `getDivisionSubjectOverride` | `IMPLEMENTED` | Returns division override row + incarnation-scoped `ETag: "sr-{id}-v{versionLock}"` | `FR-021` |
| `PUT` | `/academic-years/{yearId}/class-sections/{classSectionId}/subject-requirements/{subjectId}` | `upsertDivisionSubjectOverride` | `IMPLEMENTED` | Create (`If-None-Match: *`) or replace (`If-Match`) **complete** `CLASS_OVERRIDE` row (`weeklyPeriods=0` allowed opt-out!) | `FR-021`, `BR-023`, `EC-007` |
| `DELETE` | `/academic-years/{yearId}/class-sections/{classSectionId}/subject-requirements/{subjectId}` | `deleteDivisionSubjectOverride` | `IMPLEMENTED` | `If-Match` required (`428`/`412`); deletes override & **explicitly restores** Standard inheritance (`204`) | `FR-021`, `AC-033`, `BR-023` |

---

## 2. Phase 12 Design Notes
- **Derived Display Labels:** `class_sections` intentionally stores `division_label` separately without duplicating `display_name` in PostgreSQL; API computes `"<standardName> <divisionLabel>"` so renaming `V → Grade 5` updates every division immediately.
- **Redundant Slot Policy:** Marking an individual teaching slot unavailable inside an already wholly blocked day returns **`422 REDUNDANT_SLOT_UNAVAILABLE`** for unambiguous state.
- **Class Capacity Caveat:** `effectiveAvailablePeriods` is computed in linear scan (`O(S)` when pre-ordered, `O(S log S)` general) distinguishing overlapping adjacent pairs (`L-1`) from disjoint double blocks (`floor(L/2)`). **It never proves school-wide timetable feasibility.**
- **Optimistic Locking Interaction:** Updating class unavailability bumps `class_sections.availability_revision` and advances `class_sections.version_lock`; re-fetch `GET /class-sections/{id}` before issuing a profile `PATCH` right after saving unavailability.
- **Moving Across Standards:** Explicitly deferred to prevent silently altering curriculum inheritance or future scheduling references.

---

## 3. Phase 13.1 Conditional Request Contract (RFC 9110)

Subject requirement mutations (`STANDARD` and `CLASS_OVERRIDE`) enforce strict create-vs-update intent to prevent blind-upsert lost updates:
- **Create:** Must send `If-None-Match: *` (and omit `If-Match`). If the row already exists (even if inactive), the server returns `412 PRECONDITION_FAILED` instead of silently overwriting.
- **Update / Reactivate / Soft-Deactivate / Delete Override:** Must send `If-Match: "sr-v{versionLock}"` (and omit `If-None-Match`). If absent or stale, returns `404`/`412`.
- **Missing Both Headers:** Returns `428 PRECONDITION_REQUIRED`.
- **Both Headers or Unsupported `If-None-Match` Value:** Returns `400 MALFORMED_REQUEST`.
- **Standard Removal Semantics:** `DELETE .../standards/{standardId}/subject-requirements/{subjectId}` soft-deactivates the standard row (`is_active=false`) while leaving standalone `CLASS_OVERRIDE` rows, other standards, and the school-level subject catalogue intact. Repeating `DELETE` with the current `ETag` is an idempotent `204` no-op with zero revision bump or duplicate audit event.
