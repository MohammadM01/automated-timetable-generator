# Teaching Assignments, Coverage Reconciliation & Candidate Evaluation — iSM Timetables

**Document Status:** `IMPLEMENTED` (Phase 14 — **`8` of `8`** Phase 14 teaching-assignment & workload-detail operations implemented; **`3` rule-profile & locked-lesson operations** remain deferred to Phase 14.1) | **Base Path:** `/api/v1` | **OpenAPI:** [openapi.yaml](openapi.yaml)

---

## 1. Endpoint Summary (`8` Implemented + `3` Phase 14.1 Deferred)

All endpoints require authenticated active `PRINCIPAL` membership; mutations require `X-XSRF-TOKEN`.

| Method | Path | `operationId` | Status | Concurrency / Locking | Key Rules | FR / BR / AC |
| --- | --- | --- | :---: | --- | --- | --- |
| `GET` | `/academic-years/{yearId}/teaching-assignments` | `listTeachingAssignments` | `IMPLEMENTED` | Read-only | Paginated (`size ≤ 100`), allowlisted `sort`, filter by `classSectionId`, `standardId`, `teacherId`, `subjectId` | `FR-036`, `FR-037` |
| `GET` | `/academic-years/{yearId}/teaching-assignments/{assignmentId}` | `getTeachingAssignment` | `IMPLEMENTED` | Read-only | Returns incarnation-scoped `ETag: "ta-{id}-v{versionLock}"` | `FR-036` |
| `POST` | `/academic-years/{yearId}/teaching-assignments` | `createTeachingAssignment` | `IMPLEMENTED` | Global lock order + sorted `teachers FOR UPDATE` | Single active teacher per class-subject; weekly demand **derived** from `EffectiveCurriculumResolver` (zero duplicate column!) | `FR-036`, `FR-037`, `CON-H18` |
| `PATCH` | `/academic-years/{yearId}/teaching-assignments/{assignmentId}` | `updateTeachingAssignment` | `IMPLEMENTED` | Global lock order + ascending-UUID `{old,new}` `teachers FOR UPDATE` + `If-Match` | Atomic teacher reassignment (no-op if same teacher); `428`/`412` | `FR-036`, `AC-005` |
| `DELETE` | `/academic-years/{yearId}/teaching-assignments/{assignmentId}` | `deleteTeachingAssignment` | `IMPLEMENTED` | Global lock order + `If-Match` | Removes assignment (`204`), reopens coverage; incarnation-scoped ETag prevents stale reuse after recreate | `FR-036`, `BR-014` |
| `GET` | `/academic-years/{yearId}/teaching-assignments/coverage` | `getAssignmentCoverage` | `IMPLEMENTED` | Read-only (batch-loaded) | Whole-school summary, class assignment matrix, unassigned reqs, teacher workload reconciliation, invalid assignments | `FR-038`, `AC-009` |
| `GET` | `/academic-years/{yearId}/teaching-assignments/candidates` | `listEligibleTeacherCandidates` | `IMPLEMENTED` | Read-only (advisory) | Eligible candidates w/ projected workload & common-slot diagnostics; **revalidated transactionally on save** | `FR-031`, `FR-038` |
| `GET` | `/academic-years/{yearId}/teachers/{teacherId}/workload-detail` | `getTeacherWorkloadDetail` | `IMPLEMENTED` | Read-only (batch-loaded) | Full teacher workload reconciliation + assignment breakdown by class & subject | `FR-032`, `FR-038` |
| `GET` | `/academic-years/{yearId}/rule-profiles` | `listRuleProfiles` | `DEFERRED` (Phase 14.1) | Read-only | Lists school soft-constraint weight profiles | `FR-046`, `OQ-012` |
| `PUT` | `/academic-years/{yearId}/rule-profiles/{profileId}` | `updateRuleProfile` | `DEFERRED` (Phase 14.1) | `If-Match` | Integer weights (`CON-S01`–`S09`) | `FR-046`, `OQ-012` |
| `PUT` | `/academic-years/{yearId}/locked-lessons` | `replaceLockedLessons` | `DEFERRED` (Phase 14.1) | Global lock order | Pre-placed hard locks (`CON-H17`) | `FR-056`, `AC-012` |

---

## 2. V1.0 Assignment Cardinality & Derived Demand
- **Single-Teacher Cardinality:** One active teacher per `(school_id, academic_year_id, class_section_id, subject_id)` enforced by partial unique index `uq_ta_active_class_subject` (`WHERE is_active = true`). Shared/split/co-teaching (`FR-039`) remains deferred.
- **Anchored to Stable Identity:** Assignments reference `(class_section_id, subject_id)`, **never** a replaceable `subject_requirements.id` — so standard updates, division overrides, override removals, renames, and requirement restorations never disconnect teaching responsibility.
- **Derived Weekly Demand:** `teaching_assignments` intentionally omits a duplicate `allocated_weekly_periods` column. Weekly periods and double-block counts are derived dynamically from `EffectiveCurriculumResolver`.

---

## 3. Global Lock Hierarchy & Write-Skew Prevention
Under PostgreSQL's default **`READ COMMITTED`** isolation level, participating scheduling-configuration writes acquire locks in one deterministic order:
`schools` → `academic_years` → `standards` → `class_sections` → `subjects` → **`teachers` (ascending UUID order)** → `teaching_assignments` → `scheduling_rule_profiles` / `locked_lessons`.

> **Honest Concurrency Scope (Phase 14.1 Carry-Forward Correction):**
> - This protocol prevents aggregate teacher write skew and lost updates **among participating application writers**, not universally across arbitrary out-of-band SQL sessions.
> - PostgreSQL's `READ COMMITTED` is **not** strict serializability; passing concurrent tests demonstrate expected serialization under tested races rather than mathematically proving universal deadlock freedom.
> - Coarse-grained `schools FOR UPDATE` locking simplifies correctness for single-principal schools today, at the cost of serializing concurrent writes within the same school (trade-off documented for future narrowing if high multi-admin contention is measured).

```mermaid
sequenceDiagram
  autonumber
  participant C1 as Client 1 (+4 periods)
  participant C2 as Client 2 (+4 periods)
  participant Svc as TeachingAssignmentService
  participant PG as PostgreSQL (READ COMMITTED)
  C1->>Svc: POST /teaching-assignments (cls B, subj A4, T1)
  C2->>Svc: POST /teaching-assignments (cls C, subj B4, T1)
  Svc->>PG: TX1: SELECT schools, ..., teachers(T1) FOR UPDATE
  Svc->>PG: TX2: blocks on schools FOR UPDATE
  PG-->>Svc: TX1 locked; loads T1 workload = 28/33
  Svc->>PG: TX1: INSERT (28 + 4 = 32 <= 33), bump rev, COMMIT
  Svc-->>C1: 201 Created (T1 load = 32)
  PG-->>Svc: TX2 wakes; loads authoritative T1 workload = 32/33
  Svc-->>C2: 422 ASSIGNMENT_CAPACITY_EXCEEDED (32 + 4 = 36 > 33)
```

### Atomic Teacher Reassignment
```mermaid
sequenceDiagram
  autonumber
  participant C as Principal Client
  participant Svc as TeachingAssignmentService
  participant PG as PostgreSQL
  C->>Svc: PATCH /teaching-assignments/{id} (If-Match: "ta-{id}-v0", teacherId: B)
  Svc->>PG: Lock schools -> year -> std -> class -> subj -> teachers(min(A,B), max(A,B)) -> ta FOR UPDATE
  Svc->>Svc: Validate If-Match, eligibility, intersection & B's aggregate cap
  alt Valid
    Svc->>PG: UPDATE teacher_id=B, bump school rev, INSERT audit, COMMIT
    Svc-->>C: 200 OK (ETag: "ta-{id}-v1"; A released, B charged)
  else Validation / Precondition Failure
    Svc->>PG: ROLLBACK (A unchanged, rev & audit unchanged)
    Svc-->>C: 412 / 422 ProblemDetail
  end
```

### Creating a Teaching Assignment & Curriculum Change Reconciliation
```mermaid
sequenceDiagram
  autonumber
  participant P as Principal
  participant API as Spring Boot (schoolconfig)
  participant BL as TeachingAssignmentBatchLoader
  participant DB as PostgreSQL
  P->>API: PUT /standards/{V}/subject-requirements/{ENG} (6 -> 8)
  API->>DB: Lock schools -> year -> std -> subj; UPDATE weekly_periods=8; COMMIT
  P->>API: GET /teaching-assignments/coverage
  API->>BL: Fixed-count batch SELECTs (calendar, classes, reqs, teachers, eligs, assignments)
  BL->>BL: EffectiveCurriculumResolver + AssignmentFeasibilityCalculator + TeachingCoverageResolver
  BL-->>API: Reconciled coverage (derived demand = 8, overload/unassigned diagnostics)
  API-->>P: 200 OK (AssignmentCoverageResponse; feasibilityNotice included)
```

---

## 4. Feasibility Scope & Honest Readiness Notice
- `AssignmentFeasibilityCalculator` computes **necessary** per-assignment conditions only (common usable slots, break-respecting disjoint double-block opportunities, teacher daily/free/consecutive caps).
- `coverageComplete: true` (`1,096 / 1,096` valid periods covered) **never** proves a conflict-free weekly timetable. Global period placement belongs to the Phase 15 CP-SAT scheduling engine, and `config-status` keeps `readyForGeneration: false` while `SCHEDULING_RULES` remains `NOT_IMPLEMENTED`.
