# Scheduling Rule Profiles, Subject Slot Preferences & Locked Lessons API — iSM Timetables

**Document Status:** `IMPLEMENTED` (Phase 14.1 — **`17` of `17`** Phase 14.1 operations implemented; **`83 / 113`** cumulative V1.0 OpenAPI `3.1.1` ops) | **Base Path:** `/api/v1` | **OpenAPI:** [openapi.yaml](openapi.yaml)

---

## 1. Endpoints (`17` Operations Under `/api/v1/academic-years/{yearId}`)

### Rule Profiles (Typed Integer Weights — `CON-S01..S07`, `CON-S09`)
| Method | Path | `operationId` | Key Rules |
| --- | --- | --- | --- |
| `GET` | `/rule-profiles` | `listRuleProfiles` | Ordered default-first |
| `GET` | `/rule-profiles/effective` | `getEffectiveRuleProfile` | Returns active default or virtual `Balanced Default` (`"rp-default"`) |
| `POST` | `/rule-profiles` | `createRuleProfile` | Bounded `0..1000` integer weights; auto-activates if first profile |
| `PUT` | `/rule-profiles/{profileId}` | `updateRuleProfile` | `If-Match: "rp-{id}-v{n}"` required; bumps `profileVersion` & school rev if default |
| `POST` | `/rule-profiles/{profileId}/reset-defaults` | `resetRuleProfileDefaults` | Restores `Balanced Default` weights atomically |
| `POST` | `/rule-profiles/{profileId}/activate` | `activateRuleProfile` | Single default invariant (`uq_srp_one_default_per_year`) |

### Subject Slot Preferences (`FR-028`)
| Method | Path | `operationId` | Key Rules |
| --- | --- | --- | --- |
| `GET`/`PUT`/`DELETE` | `/standards/{standardId}/subjects/{subjectId}/slot-preferences` | `get`/`replace`/`clearStandardSubjectSlotPreferences` | Composite ETag `"subj-pref-std-r{prefRev}-c{calRev}"`; `PREFERRED` / `AVOIDED` / `PROHIBITED`; teaching slots only |
| `GET`/`PUT`/`DELETE` | `/class-sections/{classSectionId}/subjects/{subjectId}/slot-preferences` | `get`/`replace`/`clearClassSubjectSlotPreferences` | Composite ETag `"subj-pref-cls-r{prefRev}-c{calRev}"`; `CLASS_OVERRIDE` wins per slot |

### Locked Lessons (`CON-H17`) & Input Preview
| Method | Path | `operationId` | Key Rules |
| --- | --- | --- | --- |
| `GET` | `/locked-lessons` | `listLockedLessons` | Filters `classSectionId`, `teacherId`, `subjectId`, `dayOfWeek`; returns demand balance & collision counts |
| `GET` | `/locked-lessons/{lockId}` | `getLockedLesson` | Incarnation-scoped `ETag: "ll-{id}-v{n}"` |
| `POST` | `/locked-lessons` | `createLockedLesson` | Validates continuity, demand, hard blocks, consecutive runs, collisions (`201`) |
| `PATCH` | `/locked-lessons/{lockId}` | `moveLockedLesson` | `If-Match` required; atomic slot replace + revalidation |
| `DELETE` | `/locked-lessons/{lockId}` | `deleteLockedLesson` | `If-Match` required (`204`); restores remaining demand |
| `GET` | `/scheduling-inputs/preview` | `previewSchedulingInputs` | Immutable solver-independent `SchedulingInputSnapshot` for one consistent revision |

---

## 2. Hard vs. Soft Constraint Safety & Deferred Constraints
- **Immutable Hard Constraints (`18` V1.0 active):** `CON-H01`, `H02`, `H04`–`H19` cannot be disabled or weakened by any rule profile (`CON-H03` and `CON-H20` room constraints remain deferred).
- **Typed Soft Weights (`8` V1.0 active, `0..1000`):** `CON-S01` (`10`), `CON-S02` (`15`), `CON-S03` (`10`), `CON-S04` (`5`), `CON-S05` (`5`), `CON-S06` (`8`), `CON-S07` (`5`), `CON-S09` (`12`). `CON-S08` (minimal change / `FR-050`) and `CON-S10` (room utilization) remain deferred.
- **No arbitrary expressions, SQL, Java code, or unvalidated JSON rule blobs accepted.**

---

## 3. Architecture Sequence & Integrity Diagrams

### Locked Lesson Creation & Validation
```mermaid
sequenceDiagram
  autonumber
  participant P as Principal Client
  participant S as SchedulingConfigService
  participant V as LockedLessonValidator
  participant PG as PostgreSQL (READ COMMITTED)
  P->>S: POST /locked-lessons (assignmentId, startSlotId, duration=2)
  S->>PG: Lock schools -> year -> std -> class -> subj -> teacher -> ta FOR UPDATE
  S->>V: resolveOccupiedSlots + check demand, availability, PROHIBITED, daily/free/consecutive
  alt Valid
    S->>PG: INSERT locked_lessons + 2 locked_lesson_slots (offset 0, 1)
    PG-->>S: UNIQUE uq_lls_class_slot & uq_lls_teacher_slot enforced
    S->>PG: Bump schedulingConfigRevision, INSERT audit, COMMIT
    S-->>P: 201 Created (ETag: "ll-{id}-v0")
  else Invalid / Collision
    S->>PG: ROLLBACK
    S-->>P: 409 LOCK_SLOT_COLLISION / 422 ProblemDetail
  end
```

### Double-Block Multi-Slot Occupancy Protection
```mermaid
flowchart LR
  LL["locked_lessons (id, class_section_id, teacher_id, duration=2)"]
  S0["locked_lesson_slots (offset=0, slot=P3)"]
  S1["locked_lesson_slots (offset=1, slot=P4)"]
  UQ["UNIQUE (school, year, class, slot) & UNIQUE (school, year, teacher, slot)"]
  LL -->|"composite parent FK"| S0
  LL -->|"composite parent FK"| S1
  S0 --> UQ
  S1 --> UQ
```

### Scheduling Configuration Changes & Revision Tracking
```mermaid
flowchart TD
  M1["Rule Profile / Subject Pref / Lock Mutation"] --> G["Acquire lock order starting at schools FOR UPDATE"]
  G --> C{"Canonical content changed?"}
  C -->|"No (no-op)"| N["Preserve revisions & skip audit"]
  C -->|"Yes"| B["Bump schools.scheduling_config_revision (+ composite pref rev)"]
  B --> A["Write audit event & COMMIT"]
```

### Scheduling Input Snapshot Assembly
```mermaid
sequenceDiagram
  autonumber
  participant API as GET /scheduling-inputs/preview
  participant S as SchedulingConfigService
  participant BL as TeachingAssignmentBatchLoader
  participant V as LockedLessonValidator
  API->>S: buildPreviewSnapshot(auth, yearId)
  S->>BL: Batch load calendar, classes, reqs, teachers, eligs, assignments
  S->>V: Reconcile locked_lessons + locked_lesson_slots + subject_slot_preferences
  S-->>API: Immutable SchedulingInputSnapshot (single schedulingConfigRevision)
```

### Pre-Generation Configuration Readiness
```mermaid
flowchart LR
  Y["Active Year + Calendar"] --> T["Teachers + Principal + Policies"]
  T --> C["Standards + Classes + Subjects + Curriculum"]
  C --> A["Teaching Assignments (1096/1096 covered)"]
  A --> R["SCHEDULING_RULES = COMPLETE (default or custom)"]
  R --> L["LOCKED_LESSONS = COMPLETE (0+ valid locks)"]
  L --> E["SCHEDULING_ENGINE = NOT_IMPLEMENTED (readyForGeneration=false)"]
```

---

## 4. Phase 14.2 Correctness & Enforcement Semantics

### Lesson Adjacency vs. Teacher Consecutive Workload
- **Mandatory Double-Lesson Adjacency (`CON-H14`–`CON-H16`):** Always requires same working day, `TEACHING` slot type on both slots, and identical server-derived `breakGroupNo` (which increments on `RECESS`, `LUNCH`, `ASSEMBLY`, `BLOCKED`, **and** any unmodeled clock-time gap where `curr.startTime != prev.endTime`). This holds **strictly regardless of `breakResetsConsecutive`**.
- **Teacher Consecutive Workload (`CON-H12`):** `breakResetsConsecutive` governs only how *separate* teaching periods accumulate toward `maxConsecutivePeriods` (including unmodeled clock gaps in `TeacherCapacityCalculator.maxTotalWithFixedOccupancy`).

### Database-Enforced vs. Application-Enforced Guarantees
| Invariant | Enforcement Layer |
| --- | --- |
| Slot #1 and slot #2 class/teacher collision prevention | **PostgreSQL** (`uq_lls_class_slot`, `uq_lls_teacher_slot`) |
| Cross-school / cross-year / mismatched parent assignment or lock | **PostgreSQL** (composite FKs `fk_ll_assignment_consistency`, `fk_lls_parent`) |
| `duration_periods IN (1, 2)`, `slot_offset IN (0, 1)`, soft weights `0..1000` | **PostgreSQL** (`CHECK` constraints) |
| Exact `2` occupied rows for a `duration=2` lock | **Application transaction + `LockedLessonValidator.reconcile`** (`INCOMPLETE_BLOCK_OCCUPANCY`) |
| Calendar edit cannot split an existing locked double across a break/gap | **Application transaction** (`AcademicCalendarService.replaceCalendar` → `409`) |
| Teacher/class unavailability over an already-locked slot | **Soft revalidation policy** (`LockedLessonValidator.reconcile` marks lock invalid; `inputsValid = false`) |

### Deep Snapshot Immutability, MVCC Isolation & Stale-Generation Protection
- `SchedulingInputSnapshot` defensively copies every collection with `List.copyOf(...)` in compact constructors (zero mutable lists, JPA entities, or proxies leak out).
- `buildPreviewSnapshot` runs under `@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)` — PostgreSQL MVCC captures a consistent single-point-in-time snapshot at the first query, acquiring only lightweight relation-level `ACCESS SHARE` locks (no row-level write locks and no blocking of concurrent DML writers, though DDL like `ALTER TABLE` still coordinates).
- **Non-double-counted accounting:** `totalRequiredPeriods = totalValidAssignedPeriods + totalUnassignedPeriods` (and when `invalidAssignmentCount == 0 && invalidLockCount == 0`, `totalValidAssignedPeriods = totalLockedPeriods + totalRemainingPeriods`).
- **Future Phase 15 Stale Detection:** Persisted generation jobs record `schedulingConfigRevision`; any candidate result whose revision is older than `schools.scheduling_config_revision` is rejected as stale before publication.
