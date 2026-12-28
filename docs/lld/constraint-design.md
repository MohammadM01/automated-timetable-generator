# Scheduling Constraint Implementation Matrix & Independent Validator — iSM Timetables

**Document Status:** `UPDATED` (Phase 14.2 — All `20` Hard + `10` Soft Constraints Explicitly Mapped to Current Pre-Solver Status)

---

## 0. Current Pre-Solver Status Legend (Phase 14.2)

- **`CONFIGURED`** — Schema, API, and snapshot inputs exist; not yet pre-validated globally.
- **`PREVALIDATED`** — Domain/service pre-validation & snapshot checks exist; **CP-SAT enforcement still pending Phase 15**.
- **`SOLVER_ENFORCEMENT_PENDING`** — Inputs & necessary pre-checks ready; full global enforcement requires Phase 15 OR-Tools CP-SAT + independent post-solver validator.
- **`DEFERRED`** — Intentionally outside V1.0 scope.
- **`MISSING`** — Required input/validation gap remaining.

> **Important:** Zero hard constraints are claimed as fully solver-enforced until Phase 15 ships the production CP-SAT engine and independent post-solver validator.

---

## 1. Hard Constraint Implementation Matrix (`CON-H01`–`CON-H20`)

| ID | Description | Config Source | DB Representation | Domain Validation / Snapshot Field | Status (Phase 14.2) | Future Phase 15 Enforcement |
| --- | --- | --- | --- | --- | --- | --- |
| `CON-H01` | Teacher collision prevention | Assignments, locks | `locked_lesson_slots.uq_lls_teacher_slot` | `LockedLessonValidator`, `lockedLessons` | `PREVALIDATED` / `SOLVER_ENFORCEMENT_PENDING` | CP-SAT `addAtMostOne` + validator |
| `CON-H02` | Class collision prevention | Assignments, locks | `locked_lesson_slots.uq_lls_class_slot` | `LockedLessonValidator`, `lockedLessons` | `PREVALIDATED` / `SOLVER_ENFORCEMENT_PENDING` | CP-SAT `addAtMostOne` + validator |
| `CON-H03` | Room collision prevention | *N/A* | *Deferred* | *Deferred* | `DEFERRED` (V1.2 rooms) | Room pool `addAtMostOne` |
| `CON-H04` | Exact weekly allocation | Curriculum reqs | `subject_requirements`, `teaching_assignments` | `TeachingCoverageResolver`, `assignments` | `PREVALIDATED` / `SOLVER_ENFORCEMENT_PENDING` | CP-SAT equality sum + validator |
| `CON-H05` | Teacher daily capacity | Workload policy | `teacher_workload_policies.max_daily_periods` | `TeacherCapacityCalculator` (residual), `teachers.maxDailyPeriods` | `PREVALIDATED` / `SOLVER_ENFORCEMENT_PENDING` | CP-SAT daily sum `<= cap` |
| `CON-H06` | Teacher weekly cap & exact target | Workload policy | `teacher_workload_policies.max_weekly_periods` / `exact_weekly_target` | `TeacherCapacityCalculator`, `teachers` | `PREVALIDATED` / `SOLVER_ENFORCEMENT_PENDING` | CP-SAT weekly sum `<= max` / `== exact` |
| `CON-H07` | Principal teaching limits | Principal profile | `teachers.is_principal_profile` + policy | Unified `TeacherCapacityCalculator`, `teachers.principalProfile` | `PREVALIDATED` / `SOLVER_ENFORCEMENT_PENDING` | Same unified teacher rules |
| `CON-H08` | Blocked/break/assembly slots | Dynamic calendar | `time_slots.slot_type` | `CalendarValidator`, `teachingSlots` (TEACHING only) | `PREVALIDATED` / `SOLVER_ENFORCEMENT_PENDING` | Excluded from valid domains |
| `CON-H09` | Teacher unavailability | Teacher prefs | `teacher_slot_preferences` | `TeacherCapacityCalculator`, `teachers.hardBlockedSlotIds` | `PREVALIDATED` / `SOLVER_ENFORCEMENT_PENDING` | Domain pruning + validator |
| `CON-H10` | Class unavailability | Class unavail | `class_slot_unavailabilities` | `ClassCapacityCalculator`, `classes.unavailableSlotIds` | `PREVALIDATED` / `SOLVER_ENFORCEMENT_PENDING` | Domain pruning + validator |
| `CON-H11` | Mandatory free teaching periods | Workload policy + admin-free | `min_free_periods_per_day/week`, `ADMIN_FREE_REQUIRED` | `TeacherCapacityCalculator` (residual), `teachers.adminFreeSlotIds` | `PREVALIDATED` / `SOLVER_ENFORCEMENT_PENDING` | `assigned <= open - minFree` + admin-free pruned |
| `CON-H12` | Max consecutive teaching periods | Policy + `breakResetsConsecutive` | `max_consecutive_periods`, `school_settings.break_resets_consecutive` | `TeacherCapacityCalculator.maxTotalWithFixedOccupancy` (incl. clock gaps!), `breakResetsConsecutive` | `PREVALIDATED` / `SOLVER_ENFORCEMENT_PENDING` | Sliding-window sum `<= maxConsec` |
| `CON-H13` | Mandatory lesson blocks (singles/doubles) | Curriculum reqs | `subject_requirements` | `LessonBlockRules`, `assignments.required/remaining` | `PREVALIDATED` / `SOLVER_ENFORCEMENT_PENDING` | Exact block-start sum `== count` |
| `CON-H14` | Block continuity | Dynamic calendar | `time_slots.teaching_sequence_no`, `locked_lesson_slots` | `LockedLessonValidator.resolveOccupiedSlots`, `teachingSlots.adjacentToNextTeachingSlot` | `PREVALIDATED` / `SOLVER_ENFORCEMENT_PENDING` | Atomic multi-slot vars + `OccupancyValidator` |
| `CON-H15` | Break boundaries (incl. clock gaps) | Dynamic calendar | `time_slots.break_group_no` | `CalendarValidator`, `AcademicCalendarService` break-split guard (independent of `breakResetsConsecutive`!) | `PREVALIDATED` / `SOLVER_ENFORCEMENT_PENDING` | Prune starts crossing `breakGroupNo` |
| `CON-H16` | Working-day boundaries | Dynamic calendar | `working_day_layouts` | `LockedLessonValidator.resolveOccupiedSlots`, `teachingSlots.dayId` | `PREVALIDATED` / `SOLVER_ENFORCEMENT_PENDING` | Prune per day |
| `CON-H17` | Locked lessons | Locked lessons | `locked_lessons`, `locked_lesson_slots` | `LockedLessonValidator`, `lockedLessons` | `PREVALIDATED` / `SOLVER_ENFORCEMENT_PENDING` | Fix `x[a,k,s] == 1` + validator |
| `CON-H18` | Assignment eligibility | Eligibilities & assignments | `teacher_subject_eligibilities`, `teaching_assignments` | `TeachingCoverageResolver`, `assignments` | `PREVALIDATED` / `SOLVER_ENFORCEMENT_PENDING` | Built strictly from valid assignments |
| `CON-H19` | Valid school calendar | Academic calendar | `working_day_layouts`, `time_slots` | `CalendarValidator`, `workingDaysOfWeek`, `teachingSlots` | `PREVALIDATED` / `SOLVER_ENFORCEMENT_PENDING` | Only configured working-day slots |
| `CON-H20` | Room eligibility & capacity | *N/A* | *Deferred* | *Deferred* | `DEFERRED` (V1.2 rooms) | Room eligibility & capacity |

*(Failure messages are typed `ConstraintViolation(constraintId, severity, entityRefs, safeMessage)` records — never raw stack traces or display-name-only references.)*

---

## 2. Soft Constraint Implementation Matrix (`CON-S01`–`CON-S10`)

| ID | Description | Config Source | DB Representation | Snapshot / Problem Field | Status (Phase 15.2) | CP-SAT & Independent Evaluator Formula |
| --- | --- | --- | --- | --- | --- | --- |
| `CON-S01` | Balanced daily workload | Rule profile (`0..1000`, def `10`) | `scheduling_rule_profiles.w_balanced_daily_load` | `softWeights.balancedDailyLoad` | `IMPLEMENTED / VERIFIED` | `max(L_{t,d}) - min(L_{t,d})` across eligible days (`|D_t| >= 2`) via exact `addMaxEquality`/`addMinEquality` |
| `CON-S02` | Minimize teacher idle gaps | Rule profile (`0..1000`, def `15`) | `w_minimize_teacher_gaps` | `softWeights.minimizeTeacherGaps` | `IMPLEMENTED / VERIFIED` | Linear prefix/suffix + bidirectional `g_i == (p_i && q_i && !b_i)` on non-blocked internal teaching slots |
| `CON-S03` | Subject spread across days | Rule profile (`0..1000`, def `10`) | `w_subject_distribution` | `softWeights.subjectDistribution` | `IMPLEMENTED / VERIFIED` | `max(0, K_{a,d} - 1)` per assignment-day (block count: double = `1` block) via `addMaxEquality` |
| `CON-S04` | Preferred morning / subject slots | Rule profile (`0..1000`, def `5`) + `FR-028` | `w_preferred_morning_subjects`, `subject_slot_preferences` | `softWeights.preferredMorningSubjects`, `subjectSlotPreferences` | `IMPLEMENTED / VERIFIED` | `+1` per occupied teaching period NOT in `PREFERRED` (only when `(c,s)` has `>=1` `PREFERRED` slot) |
| `CON-S05` | Avoid restricted / late subjects | Rule profile (`0..1000`, def `5`) + `FR-028` | `w_avoid_late_subjects`, `subject_slot_preferences` | `softWeights.avoidLateSubjects`, `subjectSlotPreferences` | `IMPLEMENTED / VERIFIED` | `+1` per occupied teaching period IN `AVOIDED` (`PROHIBITED` remains strictly HARD) |
| `CON-S06` | Preferred teacher periods / weekly target | Rule profile (`0..1000`, def `8`) + teacher prefs | `w_preferred_teacher_periods`, `teacher_slot_preferences` | `teachers.preferredSlotIds`, `preferredWeeklyTarget` | `IMPLEMENTED / VERIFIED` | `+1` per occupied period NOT in `preferredSlotIds` + constant `|weekly - preferredWeeklyTarget|` |
| `CON-S07` | Balanced free-period spread | Rule profile (`0..1000`, def `5`) | `w_balanced_free_spread` | `softWeights.balancedFreeSpread` | `IMPLEMENTED / VERIFIED` | `max(F_{t,d}) - min(F_{t,d})` where `F = eligible - L` across eligible days (`|D_t| >= 2`) |
| `CON-S08` | Minimal change on regen | *N/A* | *Deferred* | *Deferred* | `DEFERRED` (V1.1 / `FR-050`) | Hamming distance vs base |
| `CON-S09` | Avoid back-to-back unrequested repeats | Rule profile (`0..1000`, def `12`) | `w_avoid_adjacent_singles` | `softWeights.avoidAdjacentSingles` | `IMPLEMENTED / VERIFIED` | Exact bidirectional AND `rep == (s1 && s2)` for same-assignment adjacent singles in same break group |
| `CON-S10` | Balanced room utilization | *N/A* | *Deferred* | *Deferred* | `DEFERRED` (V1.2 rooms) | Room balance metric |

*(Exact overflow safety enforced via `Math.addExact`/`Math.multiplyExact` + IEEE-754 exact double-integer bound `<= 2^53 - 1`. Deferred `CON-S08`/`CON-S10` remain excluded from active optimization.)*

---

## 3. Sample Math Formulation (Synthetic `2T / 2C / 3×3`, Break After `P2`)
- **Decision vars:** `x[a, k, s] ∈ {0, 1}` (valid `k=2` starts: only `(d, P1)` — never `P2` break!).
- **Exact block requirement (`C1 Math = 1 dbl + 1 sgl = 3`):**
  `x[C1M, 2, D1P1] + x[C1M, 2, D2P1] + x[C1M, 2, D3P1] == 1`  
  `Σ_{s ∈ valid1} x[C1M, 1, s] == 1`
- **Teacher collision (`T1` at `D1P2`):** `x[C1M, 2, D1P1] + x[C1M, 1, D1P2] + x[C2M, 1, D1P2] <= 1`
- **Notice:** `x[C1M, 2, D1P1]` automatically covers **both** `D1P1` and `D1P2`!

---

## 4. Independent Result Validator (`scheduler.validator`)

**Core Rule:** **Zero** imports from `com.google.ortools.*`. Never reuses CP-SAT constraint builders, never trusts solver status, cached validations, frontend checks, or stored quality scores!

```java
public final class DefaultScheduleValidator implements ScheduleValidator {
    // Runs ALL focused validators independently; collects every violation (no fail-first hiding!)
    // Also exposes validateMaterializedDraft(...) verifying persisted occupancy rows before publish!
}
```

### Complete Occupancy Verification (Database Carry-Forward from Phase 3.1)
PostgreSQL's 7-column composite FK + `CHECK (slot_offset >= 0 AND slot_offset < duration_periods)` + `UNIQUE (lesson_id, slot_offset)` are **necessary** — **but cannot catch** missing occupancy rows (`duration=2` with only 1 row!), cross-day blocks, break-crossing blocks, non-contiguous `teaching_sequence_no`, or non-`TEACHING` slots.

Therefore, **`OccupancyValidator`** runs on **both** extracted solver candidates **and** materialized draft DB rows right before validation/publication, verifying:
1. Exact count: `occupiedSlots.size() == lesson.durationPeriods`.
2. Unique offsets covering exact set `{0, 1, ..., duration-1}`.
3. Matching `schoolId`, `academicYearId`, `timetableVersionId`, `classSectionId`, `teacherId`.
4. Every slot exists in calendar with `slot_type == TEACHING`.
5. Identical `workingDayLayoutId` and identical `breakGroupNo` across all offsets.
6. Contiguous `teachingSequenceNo` (`seq[i] == seq[0] + i`).

---

## 5. Testing Strategy
- Unit test **every** constraint validator independently with minimal passing and failing synthetic schedules (no Spring context, millisecond runtime!).
- Mutation tests: intentionally break one rule in a valid candidate (swap into break, drop 1 occupancy row of a double, exceed cap by 1) and assert validator returns the exact `CON-Hxx` violation code.
- Solver contract tests: verify `CpSatSchedulingEngine` + `DefaultScheduleValidator` agree on small feasible, infeasible, break-edge, and 5-day-vs-`33/wk` problems.

---

## Related Documentation
- [Scheduling Engine LLD](scheduling-engine-module.md)
- [Requirements — Constraint Catalog](../01-requirements.md#4-formal-scheduling-constraint-catalog)
- [DB Constraints & Occupancy](../database/constraints-and-integrity.md)
