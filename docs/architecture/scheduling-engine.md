# Scheduling Engine Architecture — iSM Timetables

**Document Status:** `PROPOSED` (Conceptual & Algorithmic Architecture — Not Yet Implemented)  
**Solver Technology:** Google OR-Tools CP-SAT (Java Integration)

---

## 1. Why School Timetabling Is a Combinatorial Optimization Problem

Assigning lessons across classes, teachers, rooms, and time slots is an **NP-hard constrained combinatorial optimization problem** (closely related to graph coloring and resource-constrained scheduling):

- Every teacher, class, and room cannot appear twice in the same time slot.
- Multi-period blocks (double/triple lessons) couple adjacent slots and must stay inside break/day boundaries.
- Global counts (weekly subject totals, teacher caps, minimum free periods) interact across every class simultaneously.
- Assigning one "easy" lesson greedily frequently blocks a harder teacher/lab combination later, causing dead ends.

### Why a Random Greedy Generator Fails
A naive greedy loop picks an available slot for each lesson one by one. Even on modest schools (`22` classes, `44` teachers), local choices create unavoidable clashes late in the list, forcing ad-hoc backtracking that either loops endlessly, drops lessons, or violates consecutive-block rules. **CP-SAT** instead propagates constraints globally, backtracks systematically with clause learning (CDCL/SAT techniques), and optimizes soft preferences simultaneously.

---

## 2. Core Terminology: Feasibility vs. Optimization vs. Quality

| Concept | Meaning in iSM Timetables |
| --- | --- |
| **Feasibility** | Every **hard constraint** (`CON-H01`–`CON-H20`) is satisfied simultaneously. |
| **Optimization** | Improving the weighted objective of **soft constraints** (`CON-S01`–`CON-S10`) among feasible timetables. |
| **Optimality** | Mathematical proof that no feasible timetable achieves a strictly better objective value under the current formulation. |
| **Randomness** | Controlled solver seed/search perturbation affecting exploration order (NOT guaranteed bit-identical across different OS/CPU counts). |
| **Diversity** | Ensuring returned alternative candidates differ meaningfully (e.g., minimum slot Hamming distance threshold, `OQ-013`). |
| **Schedule Quality** | Normalized human-readable summary of soft-constraint penalties (gaps, daily spread, preferred slots) used to compare candidates. |

---

## 3. Worked Synthetic Example (Internally Verified)

To make the model concrete before diving into full equations, consider a tiny synthetic school:

- **Teachers:** `T1` (Math), `T2` (Science)
- **Classes:** `C1`, `C2`
- **Calendar:** 3 days (`D1`, `D2`, `D3`), 3 periods/day (`P1`, `P2`, `P3`) = `9` slots/class. **Break between `P2` and `P3`** (multi-period blocks cannot span `P2 → P3`).
- **Unavailability:** `T1` unavailable `D3 P3`; `T2` unavailable `D1 P1`.
- **Teaching Assignments & Blocks:**
  - `C1 Math (T1)`: `3` periods = `1 double + 1 single`
  - `C1 Sci (T2)`: `3` periods = `3 singles`
  - `C2 Math (T1)`: `3` periods = `3 singles`
  - `C2 Sci (T2)`: `3` periods = `1 double + 1 single`

### Modeling Approach
1. **Valid double-block start slots** (after break & day filtering): only `(D1, P1)`, `(D2, P1)`, `(D3, P1)` — never `P2` (break) or `P3` (day end).
2. **Domain pruning:**
   - `C1 Math (T1)` double cannot start at `D3 P1` (valid: `D1 P1`, `D2 P1`, `D3 P1`; wait — `T1` is off `D3 P3` only, so all 3 `(d, P1)` are valid!).
   - `C2 Sci (T2)` double cannot start at `D1 P1` because `T2` is unavailable `D1 P1` (valid: `D2 P1`, `D3 P1`).
3. **Boolean variables** `b[a, blockType, startSlot] = 1` iff block places assignment `a` starting at `startSlot`.

### Valid Sample Candidate (Independently Checked)

| Slot | Class `C1` | Class `C2` | Teacher Check |
| --- | --- | --- | --- |
| `D1 P1` | `Math (T1)` *(double 1/2)* | `—` | `T1→C1`, `T2` off ✓ |
| `D1 P2` | `Math (T1)` *(double 2/2)* | `Sci (T2)` *(single)* | `T1→C1`, `T2→C2` ✓ |
| *Break* | *Non-instructional* | *Non-instructional* | *No block crosses* ✓ |
| `D1 P3` | `Sci (T2)` *(single)* | `Math (T1)` *(single)* | `T2→C1`, `T1→C2` ✓ |
| `D2 P1` | `Math (T1)` *(single)* | `Sci (T2)` *(double 1/2)* | `T1→C1`, `T2→C2` ✓ |
| `D2 P2` | `—` | `Sci (T2)` *(double 2/2)* | `T2→C2` ✓ |
| *Break* | *Non-instructional* | *Non-instructional* | *No block crosses* ✓ |
| `D2 P3` | `Sci (T2)` *(single)* | `Math (T1)` *(single)* | `T2→C1`, `T1→C2` ✓ |
| `D3 P1` | `Sci (T2)` *(single)* | `Math (T1)` *(single)* | `T2→C1`, `T1→C2` ✓ |
| `D3 P2` | `—` | `—` | — ✓ |
| `D3 P3` | `—` | `—` | `T1` off ✓ |

- **Allocation Check:** `C1 Math` = 3 (1 dbl + 1 sgl) ✓, `C1 Sci` = 3 ✓, `C2 Math` = 3 ✓, `C2 Sci` = 3 (1 dbl + 1 sgl) ✓.
- **Invalid Candidate Example:** Placing `C2 Sci` double at `(D1 P2, D1 P3)` violates **`CON-H15`** (crosses Break); placing `C2 Math (T1)` at `D1 P1` violates **`CON-H01`** (`T1` double-booked with `C1`). Both are rejected by domain pruning AND by the independent validator.

---

## 4. Technical Formulation Overview

### 4.1 Inputs (Immutable Generation Snapshot)
- Calendar slot table `(day, periodIndex, isSchedulable, breakGroupId)` where contiguous blocks require identical `day` and `breakGroupId`.
- Active class sections, teachers (including principal's linked teacher record when teaching), availability bitsets, workload bounds.
- Teaching assignments with explicit block breakdown list (e.g., `[2, 2, 1, 1, 1]` summing to `7`).
- Locked lessons (pre-assigned `(assignmentId, startSlot, duration)` tuples).
- Soft-constraint weights and time/worker execution budget.

### 4.2 Input Preprocessing & Candidate Pruning
Before invoking CP-SAT, a deterministic preprocessor performs:
1. **Hard completeness checks:** missing assignments, block sums (`BR-005`), class open slots ≥ demand, teacher assigned periods ≤ `maxWeeklyPeriods`, lock collisions.
2. **Domain pruning:** remove breaks, out-of-range weekday slots, teacher/class unavailable slots, and break/day-crossing block starts.
3. **Zero-domain fail fast:** if any required lesson block has `0` valid start slots, fail immediately with a human-readable `INVALID_INPUT` / pre-infeasibility diagnostic before constructing CP-SAT.
4. **Symmetry consideration:** treat identical unlabelled single-lesson occurrences of the same `(assignment, duration)` through unified assignment-level counts/variables rather than creating redundant symmetric permutations.

### 4.3 Decision Variables (Sparse Modeling)
- **Block Placement Variable:** `x[a, k, s] ∈ {0, 1}` for assignment `a`, block duration `k ∈ {1, 2, 3}`, and **valid** start slot `s`.
- **Coverage Helper (derived or linear expression):** `occ[a, t] = Σ x[a, k, s]` over all `(k, s)` covering slot `t`.
- **Teacher/Class Daily Indicators:** `teaches[teacher, day, t]`, `dailyLoad[teacher, day] ∈ [0..maxDaily]`, `gap[teacher, day, t]`, `subjectDay[class, subject, day] ∈ {0, 1}`.

### 4.4 Hard Constraints Mapping
- **Exact block counts (`CON-H04`, `CON-H13`):** `Σ_s x[a, k, s] == requiredBlockCount[a, k]`.
- **Class collision (`CON-H02`):** `∀(c, t): Σ_{a ∈ c} occ[a, t] <= 1`.
- **Teacher collision (`CON-H01`):** `∀(T, t): Σ_{a ∈ T} occ[a, t] <= 1`.
- **Room collision (`CON-H03`, Advanced):** `∀(r, t): Σ x_room[a, k, s, r] <= 1`.
- **Daily / Weekly / Consecutive / Min-Free (`CON-H05`–`H07`, `H11`, `H12`):** linear sums and sliding windows over `teaches[T, d, t]` within contiguous periods.
- **Locked lessons (`CON-H17`):** fix corresponding `x[a, k, s] == 1` (or exclude incompatible placements).

### 4.5 Weighted Objective (Soft Constraints) & Quality Scoring (`OQ-012`)
Minimize integer weighted sum:

`Minimize  Σ_i (w_i × penalty_i)`

Covering:
- Teacher daily workload imbalance (`CON-S01`)
- Teacher internal idle gaps (`CON-S02`)
- Poor subject spread across days (`CON-S03`)
- Suboptimal slot placement (`CON-S04`, `CON-S05`, `CON-S06`, incl. optional preferred weekly workload targets)
- Uneven free periods (`CON-S07`)
- Moves relative to base version on regeneration (`CON-S08`)
- Unrequested back-to-back single repeats (`CON-S09`)
- Peak room contention (`CON-S10`, Advanced)

**Quality Score Interpretation Rules:**
- **Hard feasibility gate:** Soft penalties are never computed for invalid candidates (`BR-010`).
- **Comparable scope:** Penalty totals are strictly comparable **only** between candidates evaluated against the same `schedulingConfigRevision` and identical rule weights.
- **Avoid misleading percentages:** Do not display an arbitrary `"92% optimal"` score unless tied to a mathematically valid solver dual bound; display total penalty + per-category breakdown (e.g., total teacher gaps, max daily variance, morning core placement count).

---

## 5. Solver Statuses, Time Budgets & Cancellation

| CP-SAT Raw Status | Condition / Reason | Mapped `(status, outcome)` | Meaning |
| --- | --- | --- | --- |
| `OPTIMAL` | Solved & passed `IndVal` | `SUCCEEDED` / `OPTIMAL` | Feasible solution proven optimal. |
| `FEASIBLE` | Stopped early (e.g., target/callback) before wall-time limit, passed `IndVal` | `SUCCEEDED` / `FEASIBLE` | Valid solution found; optimality not proven. |
| `FEASIBLE` | Wall-time budget elapsed **detected by job timer / solver limit flag**, passed `IndVal` | `SUCCEEDED` / `TIMED_OUT_WITH_INCUMBENT` | Valid incumbent available when time budget expired. |
| `UNKNOWN` | Wall-time budget elapsed with **zero** solutions | `FAILED` / `TIMED_OUT_NO_SOLUTION` | No solution found before timeout — **NOT proof of infeasibility (`BR-009`)**. |
| `INFEASIBLE` | Solver proved unsatisfiable | `FAILED` / `INFEASIBLE` | Zero solutions satisfy all hard constraints. |
| `MODEL_INVALID` | Solver rejected malformed model | `FAILED` / `SOLVER_ERROR` | Bug in model construction — alert engineering (distinct from pre-val `422`). |
| Cancelled by user | Cooperative stop confirmed | `CANCELLED` / `USER_CANCELLED` | Stopped via stop signal; zero publishable candidates. |

**How Timeout Reason Is Determined:** Because CP-SAT's raw status alone (`FEASIBLE` or `UNKNOWN`) does not distinguish a wall-time hit from another stop trigger (like a cancel callback), the worker tracks **explicit termination metadata**: `stopReason ∈ {NATURAL_COMPLETION, TIME_LIMIT_REACHED, CANCEL_SIGNALLED, ERROR}` comparing elapsed monotonic time (`System.nanoTime()`) against `budgetNanos` and checking the cancel flag before mapping `(rawStatus, stopReason)` to the final `(status, outcome)`.

**Two Separate Parallelism Controls (`OQ-010`):** Application-level worker pool size (jobs executing concurrently) and CP-SAT `num_search_workers` (internal threads inside one solve) are tuned independently so total active threads stay bounded.

---

## 6. Independent Post-Solver Validation *(Implemented — Phase 15.4)*

To prevent subtle modeling bugs from ever publishing a broken timetable:
- **`IndependentScheduleValidator`** (`scheduler.domain`) is a **pure deterministic Java checker** with zero imports from `com.google.ortools`, Spring, or JPA.
- It receives `(SchedulingProblem, List<ScheduledLesson>)` and verifies from scratch: all active V1.0 hard constraints (`CON-H01`, `H02`, `H04`–`H19`), explicit principal policy codes (`PRINCIPAL_TEACHING_DISABLED_VIOLATION`, `PRINCIPAL_DAILY_MAX_EXCEEDED`, `PRINCIPAL_WEEKLY_MAX_EXCEEDED`), structural integrity (`NULL_OR_MALFORMED_LESSON`, `DUPLICATE_LESSON_PLACEMENT`, `UNKNOWN_ASSIGNMENT`, `UNKNOWN_SLOT`, `INVALID_WORKING_DAY`, `DAY_ID_MISMATCH`, `UNEXPECTED_LOCKED_FLAG`), and exact independent scoring via `IndependentPenaltyEvaluator`.
- Wired as a **mandatory gate** inside `CpSatSchedulingEngine`: if **any** `ValidationSeverity.ERROR` violation occurs, the candidate is rejected (`INTERNAL_ERROR`) and never returned as valid (`BR-010`).

---

## 7. Alternative Candidates & Diversity *(Implemented — Phase 15.3)*

When the principal requests `N ∈ [1, 5]` alternatives via `SchedulingEngine.solveAlternatives(...)`:
1. **`PreparedSchedulingInput`** is built once and shared safely across sequential attempts under **one shared monotonic `ExecutionDeadline`** and `CancellationToken`.
2. **`MultiAlternativeOrchestrator`** applies CP-SAT **minimum-distance diversity cuts** (`sum(x[ci] ∈ S_p) ≤ |S_p| − ceil(0.08 × |S_0|)`) with deterministic derived seeds (`baseSeed + attempt × 7919`). When the distance bound proves infeasible or times out with budget remaining, it relaxes cleanly to an **exact no-good cut** (`delta = 1`) to preserve exhaustion accuracy on tightly constrained fixtures.
3. Exclusion cuts propagate into Stage 2 optimization so optimizing alternative `k` cannot collapse back onto any earlier alternative.
4. **`CanonicalTimetableFingerprint`** produces a permutation-invariant SHA-256 hash over sorted `(assignmentId, duration, lockedFlag, sorted occupiedSlotIds)` records and measures diversity strictly over unlocked (`locked == false`) placements.
5. Every candidate must pass `IndependentScheduleValidator`; accepted alternatives are ranked deterministically by `qualityScore ASC → canonicalHash ASC → seed ASC`.
6. **Honesty guarantee:** Tight fixtures return `1..N` with explicit `incompleteReason` (never claiming `INFEASIBLE_PROVEN` when valid solutions exist or time expired).

**Canonical Fixture A Benchmark (`44T, 22C, 264A, 1,096P, 7 doubles, 8 locked`, `w=2`, `seed=42`):**
- Single feasible: `465 ms`, `0` hard violations, quality `15,326`.
- Single optimized (`15s` cap): `15,132 ms`, `15,326 → 12,120`, `0` hard violations.
- 3 distinct alternatives (`20s` cap): `3/3` in `1,316 ms` (`TTFF 413 ms`, `minDiv 89.66%`, `avgDiv 90.27%`, `0` dups, `0` invalid, scores `[14892, 15278, 15326]`).
- 5 distinct alternatives (`25s` cap): `5/5` in `2,779 ms` (`TTFF 416 ms`, `minDiv 89.20%`, `avgDiv 91.06%`, `0` dups, `0` invalid, scores `[14892, 14960, 15278, 15326, 15421]`).
- Mid-solve cancellation: `CANCELLED` in `28 ms`, heap delta `44 MB`.

---

## 8. Failure Diagnostics & Infeasibility Analysis

Complete pre-validation **cannot** prove global feasibility (it only catches local necessary-condition failures). When CP-SAT returns `INFEASIBLE`:
1. Report pre-validation warnings/tightness metrics (e.g., teachers near 100% available-slot utilization).
2. Future enhancement: run **assumption-based UNSAT core extraction** (`AddAssumptions` on relaxed soft-tagged constraint groups inside an isolated diagnostic pass) to pinpoint conflicting rule families (e.g., *"Teacher `T-07` availability conflicts with `X-G1` double Math block"*). Never silently relax hard constraints in the main run (`BR-011`).

---

## 9. Reproducibility & Packaging Considerations

- Every generation job persists: immutable snapshot, solver version string, configured seed, time budget, worker thread count, and objective weights.
- **Caveat:** Multi-threaded CP-SAT search (`num_search_workers > 1`) is inherently non-deterministic across different core counts, OS ABIs, and library releases; exact bit-for-bit reproduction is only expected when running single-threaded with pinned versions/hardware.
- **Native library packaging:** Verify Windows VC++ Redistributable, `glibc` Linux base image (not Alpine/`musl`), and Spring Boot layered/exploded JAR loading in the upcoming OR-Tools PoC before backend scaffolding.

---

## Related Documentation

- [Capacity Estimation](../02-capacity-estimation.md)
- [Requirements — Constraint Catalog](../01-requirements.md#4-formal-scheduling-constraint-catalog)
- [ADR-0003: Google OR-Tools CP-SAT](../adr/0003-cp-sat-scheduling.md)
- [ADR-0006: Immutable Generation Snapshots](../adr/0006-immutable-generation-snapshots.md)
- [Timetable Generation Flow](../diagrams/timetable-generation-flow.md)
