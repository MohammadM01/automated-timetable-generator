# Scheduling Constraint Implementation Matrix & Independent Validator — iSM Timetables

**Document Status:** `PROPOSED` (Phase 4 Design — All `20` Hard + `10` Soft Constraints Accounted For)

---

## 1. Hard Constraint Implementation Matrix (`CON-H01`–`CON-H20`)

| ID | Meaning | Required Inputs | CP-SAT Representation (Adapter) | Independent Validator Check (Pure Java) | Pre-Val? | Release Scope |
| --- | --- | --- | --- | --- | --- | --- |
| `CON-H01` | Teacher collision prevention | Assignments, `occupiedSlots` | `∀(T,t): Σ occ[a,t] <= 1` (`addAtMostOne`) | `OccupancyValidator`: `Map<(T,t), Lesson>` collision check | Lock check | Initial |
| `CON-H02` | Class collision prevention | Assignments, `occupiedSlots` | `∀(C,t): Σ occ[a,t] <= 1` (`addAtMostOne`) | `OccupancyValidator`: `Map<(C,t), Lesson>` collision check | Lock check | Initial |
| `CON-H03` | Room collision prevention | Rooms, room assignments | *Deferred* | *Deferred* | *Deferred* | **Deferred (V1.2)** |
| `CON-H04` | Exact weekly allocation | Assignments, `weeklyPeriods` | `∀a: Σ duration × x[a,k,s] == weeklyPeriods[a]` | `WeeklyDemandValidator`: sum occupied slots per `a` | Yes (`BR-006`) | Initial |
| `CON-H05` | Teacher daily capacity | `maxDailyPeriods`, calendar | `∀(T,d): Σ teaches[T,d,t] <= maxDaily` | `WorkloadValidator`: count taught slots per `(T,d)` | Yes (`EC-013`) | Initial |
| `CON-H06` | Teacher weekly cap & exact target | `maxWeekly`, opt `exactTarget` | `Σ teaches <= maxWeekly` (and `== exactTarget` if set) | `WorkloadValidator`: weekly sum check | Yes (`OQ-001`) | Initial |
| `CON-H07` | Principal teaching limits | Linked `Teacher(isPrincipalProfile)` | Unified teacher rules (`CON-H05`, `06`, `11`, `12`) | Same `WorkloadValidator` (unified!) | Yes (`BR-003`) | Initial |
| `CON-H08` | Blocked/break/assembly slots | `time_slots.slot_type` | Excluded from valid domains | `AvailabilityValidator`: every slot has `slot_type == TEACHING` | Yes | Initial |
| `CON-H09` | Teacher unavailability | `teacher.unavailableSlots` | Pruned from valid start domains | `AvailabilityValidator`: zero overlap w/ unavailable | Yes (open ≥ demand) | Initial |
| `CON-H10` | Class unavailability | `class.blockedSlots` | Pruned from valid start domains | `AvailabilityValidator`: zero overlap w/ blocked | Yes (open ≥ req) | Initial |
| `CON-H11` | Mandatory free teaching periods | `minFreeDay/Week`, `adminFreeRequiredSlots` | `assigned <= teachingSlots - minFree`; admin-free pruned | `WorkloadValidator`: excludes breaks (`OQ-003`) | Yes | Initial |
| `CON-H12` | Max consecutive teaching periods | `maxConsecutive`, `breakResetsConsecutive` | Sliding window sum `<= maxConsec` (reset per `breakGroupNo` if true) | `WorkloadValidator`: linear run-length scan per day | Low bound | Initial |
| `CON-H13` | Mandatory lesson blocks | `LessonBlock(duration, count)` | `∀(a,k): Σ_s x[a,k,s] == count[a,k]` | `LessonBlockValidator`: histogram of `(a, duration)` counts | Yes (`BR-005`) | Initial |
| `CON-H14` | Block continuity | `time_slots.teachingSequenceNo` | Atomic multi-slot variable `x[a,k,s]` | `OccupancyValidator`: exact count `== dur`, offsets `0..dur-1`, contiguous `teachingSeq` | Yes | Initial |
| `CON-H15` | Break boundaries | `time_slots.breakGroupNo` | Prune start slots whose `k` slots differ in `breakGroupNo` | `OccupancyValidator`: all occupied slots share identical `breakGroupNo` | Yes | Initial |
| `CON-H16` | Day boundaries | `time_slots.dayOfWeek` | Prune per day | `OccupancyValidator`: all occupied slots share identical `dayOfWeek` | Yes | Initial |
| `CON-H17` | Locked lessons | `locked_lessons` | Fix corresponding `x[a,k,s] == 1` | `LockedLessonValidator`: exact `(a, startSlot, dur)` present | Yes (clash check) | Initial |
| `CON-H18` | Assignment eligibility | `teaching_assignments`, eligibilities | Model built strictly from valid assignments | `WeeklyDemandValidator`: assignment IDs match problem | Yes | Initial |
| `CON-H19` | Valid school calendar | `working_day_layouts`, `time_slots` | Only configured slots enter domains | `AvailabilityValidator`: every slot ID in calendar | Yes | Initial |
| `CON-H20` | Room eligibility & capacity | Rooms, capacities | *Deferred* | *Deferred* | *Deferred* | **Deferred (V1.2)** |

*(Failure messages are typed `ConstraintViolation(constraintId, severity, entityRefs, safeMessage)` records — never raw stack traces or display-name-only references.)*

---

## 2. Soft Constraint Implementation Matrix (`CON-S01`–`CON-S10`)

| ID | Meaning | Required Inputs | CP-SAT Objective Term | Scoring / Validator Check | Release Scope |
| --- | --- | --- | --- | --- | --- |
| `CON-S01` | Balanced daily workload | Daily loads, weight | Penalize `max(0, load - target) + max(0, target - load)` (L1 spread) | Recomputed independently in `SolutionScore` | Initial |
| `CON-S02` | Minimize teacher idle gaps | Daily taught slot vector, weight | Auxiliary `gap[T,d,t] == 1` iff taught before & after `t` while free at `t` | Linear scan counting internal empty slots | Initial |
| `CON-S03` | Subject spread across days | `minDistinctDays`, weight | `subjectDay[C,S,d]` boolean; penalize shortfalls & duplicate same-day singles | Distinct-day count per `(C, S)` | Initial |
| `CON-S04` | Preferred morning subjects | `preferredSlots` (rank), weight | Linear penalty for slots outside preferred morning rank | Count misplaced occurrences | Initial |
| `CON-S05` | Avoid difficult subjects late | `restrictedSlots`, weight | Linear penalty `w × occ` on late periods | Count restricted-slot hits | Initial |
| `CON-S06` | Preferred teacher periods / weekly target | `teacher.preferredSlots`, `preferredWeeklyTarget` | Penalty on missed preferred slots + `\|weeklyLoad - preferredTarget\|` | Count deviations | Initial |
| `CON-S07` | Balanced free-period spread | Daily free teaching counts | L1 deviation from average daily free periods | Variance/L1 metric | Initial |
| `CON-S08` | Minimal change on regen | Base version lessons | Hamming penalty for unlocked moves vs base version | *Deferred* | **Deferred (V1.1)** |
| `CON-S09` | Avoid back-to-back unrequested repeats | Same subject singles | Penalize adjacent single blocks of same `(C, S)` | Pairwise adjacent single scan | Initial |
| `CON-S10` | Balanced room utilization | Room bookings | *Deferred* | *Deferred* | **Deferred (V1.2)** |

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
