# Scheduling Engine & CP-SAT Adapter LLD — iSM Timetables

**Document Status:** `PARTIALLY IMPLEMENTED` (Phase 15.0 foundations + Phase 15.1 feasibility-only CP-SAT engine covering all `18` active V1.0 hard constraints `CON-H01`, `H02`, `H04`–`H19` + Phase 15.1.1 canonical Fixture A verification + **Phase 15.2 two-stage feasibility-first soft optimization** covering all `8` active V1.0 soft constraints `CON-S01`–`S07`, `CON-S09`, `IndependentPenaltyEvaluator`, `TimetableQualityReport`, and exact objective parity verification; **`132/132` backend tests passing**. On Canonical Fixture A `RunC-60s`, weighted penalty dropped **`15,326 → 9,794` (`-5,532`, `-36.10%`)** with `0` hard violations and exact parity. Multiple alternatives Phase 15.3, production independent hard validator Phase 15.4, persistent jobs, and publication remain `PLANNED`.)  
**Module:** `scheduler` — **ZERO Spring, JPA, Servlet, HTTP, PostgreSQL, or `schoolconfig` imports!**

> **Terminology Accuracy:** The **scheduling domain model, interfaces, and independent validator** are framework-independent pure Java. The **OR-Tools CP-SAT solver adapter** calls Google OR-Tools' **native C++ JNI runtime**.

---

## 0. Phase 15.0 Architecture Diagrams

### 1. Production Scheduler Module Architecture
```mermaid
flowchart LR
  SC["schoolconfig.domain (SchedulingInputSnapshot)"]
  AD["generation.application (SchedulingInputAdapter)"]
  DOM["scheduler.domain (Immutable Model, Indexing, Demands, Sparse Candidates)"]
  APP["scheduler.application (SchedulingEngine, Preparation, Readiness)"]
  ORT["scheduler.infrastructure.ortools (Native Init, Watcher, Smoke)"]
  FUT["Phase 15.1 Planned: Full CP-SAT Model + Independent Validator"]
  SC --> AD --> DOM
  APP --> DOM
  ORT --> APP
  ORT --> DOM
  ORT -. "planned" .-> FUT
```

### 2. Configuration Snapshot → Scheduling Problem Conversion
```mermaid
flowchart LR
  TX["REPEATABLE_READ TX: buildPreviewSnapshot"] --> SNAP["Deeply Immutable SchedulingInputSnapshot"]
  SNAP -->|"DB TX closed!"| ADAPT["SchedulingInputAdapter.adapt"]
  ADAPT --> PROB["SchedulingProblem (zero JPA/proxies/PII)"]
  PROB --> IDX["IndexedSchedulingProblem (dense 0..N-1)"]
  IDX --> DEM["LessonDemandNormalizer (required = locked + rem)"]
```

### 3. Sparse Candidate Placement Generation
```mermaid
flowchart TD
  D["Active LessonDemand (remaining > 0)"] --> S["Scan Teaching Slots (day, seq, slotId)"]
  S --> H{"Pass hard checks? (blocked, admin-free, class unavail, PROHIBITED, locks)"}
  H -->|"No"| X["Prune (never prune soft prefs!)"]
  H -->|"Yes"| DUR{"duration == 2?"}
  DUR -->|"No"| CAP["Check fixed maxDaily & maxConsec"]
  DUR -->|"Yes"| ADJ{"nextAdjacentTeachingSlot >= 0 & slot#2 legal?"}
  ADJ -->|"No"| X
  ADJ -->|"Yes"| CAP
  CAP -->|"Valid"| ADD["Emit CandidatePlacement + update reverse indexes (both slots for dbl!)"]
```

### 4. Future Solver Execution & Cancellation Flow *(PLANNED — Phase 15.1)*
```mermaid
sequenceDiagram
  autonumber
  participant W as GenerationWorker (planned)
  participant CS as CancellationSource
  participant ENG as CpSatSchedulingEngine (planned)
  participant CW as CpSatCancellationWatcher
  participant CP as CpSolver (native)
  W->>ENG: solve(problem, options, CS.token())
  ENG->>CW: attach(solver, token)
  ENG->>CP: solve(model)
  Note over W,CS: Cancel requested -> CS.requestCancel()
  CW->>CP: solver.stopSearch()
  CP-->>ENG: native status
  ENG-->>W: SchedulingResult (never maps UNKNOWN -> INFEASIBLE)
```

### 5. Future Feasibility-First & Optimization Stages *(PLANNED — Phase 15.1)*
```mermaid
flowchart LR
  P["PreparedSchedulingInput"] --> S1["Stage 1: Feasibility Solve (shared deadline slice)"]
  S1 -->|"INFEASIBLE_PROVEN"| INF["Stop & return diagnostics"]
  S1 -->|"UNKNOWN / timeout"| TO["TIMED_OUT_NO_SOLUTION"]
  S1 -->|"Valid Candidate"| S2["Stage 2: Hint + Optimize (remaining shared deadline)"]
  S2 --> V["Independent Java Validator (zero OR-Tools imports)"]
  V -->|"Valid"| RES["Eligible Candidate (FEASIBLE / OPTIMAL_PROVEN / TIMED_OUT_WITH_INCUMBENT)"]
```

---

## 1. Complete `SchedulingEngine` Contract & Core Records

```java
package io.github.mohammadm01.ismtimetables.scheduler.api;

public interface SchedulingEngine {
    SolveOutcome solve(
        SchedulingProblem problem,
        SolverOptions options,
        CancellationToken cancellationToken
    );
}

public interface ScheduleValidator {
    ValidationResult validate(
        SchedulingProblem problem,
        SchedulingCandidate candidate
    );
}

/**
 * Read-only cancellation view passed to SchedulingEngine and solver callbacks.
 * The solver can ONLY observe cancellation; it cannot trigger it.
 */
public interface CancellationToken {
    boolean isCancelled();
    static CancellationToken none() { return () -> false; }
}

/**
 * Authorized cancellation handle owned by the generation orchestration layer
 * (GenerationWorker / lifecycle hooks) — never passed into SchedulingEngine.
 */
public final class CancellationSource {
    private final java.util.concurrent.atomic.AtomicBoolean cancelled =
        new java.util.concurrent.atomic.AtomicBoolean(false);
    public void requestCancel() { cancelled.set(true); }
    public boolean isCancellationRequested() { return cancelled.get(); }
    public CancellationToken token() { return cancelled::get; }
}
```

### Immutable Solver-Independent Records (Defensive Copies Mandatory!)
All collection fields inside `SchedulingProblem`, `SchedulingCandidate`, and `SolverOptions` are copied via `List.copyOf(...)` / `Set.copyOf(...)` / `Map.copyOf(...)` in compact constructors — **zero mutation possible inside the solver or across threads**:

- **`SchedulingProblem`**: `SchoolId`, `AcademicYearId`, `SchedulingConfigRevision`, `List<SchedulingTimeSlot>`, `List<SchedulingTeacher>`, `List<SchedulingClass>`, `List<SchedulingAssignment>`, `List<LockedPlacement>`, `RuleWeights`, `SchoolSchedulingPolicy` (`unusedSlotPolicy`, `breakResetsConsecutive`).
- **`SchedulingTimeSlot`**: `TimeSlotId`, `int dayOfWeek`, `int sequenceNo`, `Integer teachingSequenceNo`, `SlotType`, `int breakGroupNo`.
- **`SchedulingTeacher`**: `TeacherId`, `boolean teachingEnabled`, `WorkloadLimit`, `Set<TimeSlotId> unavailableSlots`, `Set<TimeSlotId> preferredSlots`, `Set<TimeSlotId> adminFreeRequiredSlots`.
- **`SchedulingClass`**: `ClassSectionId`, `Set<TimeSlotId> blockedSlots`.
- **`SchedulingAssignment`**: `UUID assignmentId`, `ClassSectionId`, `SubjectId`, `TeacherId`, `int weeklyPeriods`, `List<LessonBlock>`, `Integer dailyMaxPeriods`, `Integer minDistinctDays`, `Set<TimeSlotId> preferredSlots`, `Set<TimeSlotId> restrictedSlots`, `Set<TimeSlotId> forbiddenSlots`.
- **`LessonBlock`**: `int durationPeriods` (`1..3`), `int count` (`> 0`).
- **`SolverOptions`**: `Duration maxWallTime`, `int numSearchWorkers`, `int requestedAlternatives` (`1..5`), `Long randomSeed`, `int minDiversityPlacements` (`Δ`, `OQ-013`).
- **`SchedulingCandidate`**: `int rank`, `List<CandidateLesson> lessons` *(each w/ `assignmentId`, `classSectionId`, `subjectId`, `teacherId`, `List<TimeSlotId> occupiedSlots` ordered by offset, `int duration`, `boolean locked`)*, `SolutionScore score`.
- **`SolutionScore`**: `long totalPenalty`, `Map<String, Long> penaltyBreakdown` *(no misleading arbitrary percentage, `OQ-012`!)*.
- **`ValidationResult`**: `boolean valid`, `List<ConstraintViolation> violations`.

---

## 2. CP-SAT Java Adapter Architecture (`scheduler.cpsat`)

*(Official Google OR-Tools Java APIs verified from `developers.google.com` docs: `Loader.loadNativeLibraries()`, `CpModel`, `CpSolver`, `solver.getParameters().setMaxTimeInSeconds(...)`, `setNumSearchWorkers(...)`, `CpSolverSolutionCallback.onSolutionCallback()`, `stopSearch()`, `solver.solve(model, cb)`.)*

| Component | Responsibility |
| --- | --- |
| `NativeLibraryInitializer` | Thread-safe idempotent `Loader.loadNativeLibraries()` wrapper executed once (catches `UnsatisfiedLinkError` cleanly → typed `SolverError`). |
| `CandidateSlotGenerator` | Deterministic domain pruning: removes non-`TEACHING` slots, teacher/class unavailable slots, forbidden subject slots, and break/day-crossing start slots (`breakGroupNo` check!). |
| `LessonOccurrenceFactory` | Expands `LessonBlock` specs (`2×2 + 3×1`) into solver block-placement definitions (no symmetric permutation bloat!). |
| `DecisionVariableRegistry` | Maps `(assignmentId, duration, startSlotId)` → OR-Tools `BoolVar`, plus daily/gap/spread auxiliary `IntVar`/`BoolVar`s. |
| `CpSatModelBuilder` | Orchestrates variable creation + hard constraints + soft penalties + integer objective onto `CpModel`. |
| `ObjectiveBuilder` | Builds weighted integer linear objective (`CON-S01`–`CON-S09`). |
| `CandidateDiversityPolicy` | Adds Hamming/no-good cut over **real `(class, subject, teacher, slot)` placements** (never internal occurrence IDs, `OQ-013`) between candidate iterations. |
| `SolutionExtractor` | Reads `solver.value(...)` (or callback `value(...)`) into immutable `SchedulingCandidate`s w/ ordered `occupiedSlots`. |
| `CpSatCancellationBridge` | Adapter-local bridge translating the read-only `CancellationToken` into native OR-Tools `CpSolverSolutionCallback.stopSearch()` (and bounded time-slice re-checks when cancelling *before* the first solution is found — PoC verification required). |
| `SolverResultMapper` | Combines `(CpSolverStatus, stopReason, validationStatus, infrastructureError)` using monotonic `System.nanoTime()` vs `budgetNanos` & cancel token to distinguish all **11** outcomes cleanly (`TIMED_OUT_NO_SOLUTION != INFEASIBLE`, `NATIVE_LIBRARY_ERROR`/`INFRA_ERROR != INFEASIBLE`, `BR-009`). |
| `CpSatSchedulingEngine` | Top-level adapter implementing `SchedulingEngine`; guarantees native object lifecycle cleanup & runs inside `try/catch` mapping fatal native faults (`UnsatisfiedLinkError`, native exception) cleanly to `SolveOutcome.SolverError` (never `Infeasible`). |

> **PoC Verification Update (Phase 7 & 7.1):** Isolated Java 21 + `ortools-java:9.15.6755` verification proved native loading on Windows 11 & Ubuntu/`glibc` (`eclipse-temurin:21-jre`), Spring Boot `4.2.1` executable fat-JAR loading (`LaunchedClassLoader`), direct `CpSolver.stopSearch()` cancellation (`60.1 ms` latency in Linux Docker), and **two-stage solving** (Stage 1 feasibility → Stage 2 warm-started optimization via `CpModel.addHint(...)` + exact upper bound, retaining valid Stage 1 candidate if Stage 2 times out). Production `CpSatSchedulingEngine` should adopt this two-stage strategy by default.

### Cooperative Cancellation Lifecycle (Capability Separation)
- **Read-only solver view:** `SchedulingEngine.solve(...)` accepts `CancellationToken` (only `isCancelled()`). The solver and `CpSatModelBuilder` hold **no** authority to mutate cancellation state.
- **Orchestrator authority:** `GenerationWorker` owns `CancellationSource` and calls `requestCancel()` only after detecting `CANCEL_REQUESTED` via authenticated DB heartbeat (`GenerationHeartbeatService`) or Spring graceful shutdown.
- **Cancel before first solution:** Checked between bounded solver time slices (exact mid-solve native interruption requires PoC verification).
- **Cancel after candidate discovery:** `CpSatCancellationBridge` stops callback search on the next solution event and exits the alternative loop; if the job transitions to `CANCELLED`/`USER_CANCELLED`, **zero** candidates are marked publishable.
- **Cancel racing with completion:** Resolved strictly by PostgreSQL conditional `UPDATE` inside `TX3` (`fencing_token` + `status` check) so exactly one terminal state wins (`EC-014`).

---

## 3. Proposed Algorithm Pseudocode

```text
function solve(problem, options, cancellationToken):
    1. ensureNativeLibrariesLoaded()
    2. effectiveReqs = validateAndNormalize(problem)      // fail fast on zero domains
    3. blocks        = LessonOccurrenceFactory.expand(effectiveReqs)
    4. validStarts   = CandidateSlotGenerator.prune(blocks, problem.calendar, unavail, breaks)
    5. for each (assignment, duration) in blocks:
           if validStarts[assignment, duration] is empty -> return Infeasible(diagnostics)
    6. candidates = []
    7. deadline   = nanoTime() + options.maxWallTime
    8. while candidates.size < options.requestedAlternatives AND nanoTime() < deadline:
           if cancellationToken.isCancelled(): break
           model = new CpModel()
           vars  = DecisionVariableRegistry.createSparseVars(model, validStarts, problem)
           addHardConstraints(model, vars, problem)       // CON-H01..H19
           penalties = addSoftPenalties(model, vars, problem) // CON-S01..S09
           ObjectiveBuilder.minimizeWeighted(model, penalties, problem.weights)
           CandidateDiversityPolicy.excludeNearDuplicates(model, vars, candidates, options.minDiversity)
           solver = configureCpSolver(remainingBudget(deadline), options.numSearchWorkers, options.randomSeed)
           rawStatus = solver.solve(model, cancelCallback)
           stopReason = classifyStopReason(rawStatus, deadline, cancellation)
           if rawStatus in {OPTIMAL, FEASIBLE}:
               cand = SolutionExtractor.extract(solver, vars, problem, rank = candidates.size + 1)
               candidates.add(cand)                       // independently validated by caller/adapter!
               if rawStatus == OPTIMAL and options.requestedAlternatives == 1: break
           else if rawStatus == INFEASIBLE:
               if candidates is empty -> return Infeasible(diagnostics)
               else break                                 // no more distinct solutions exist!
           else if rawStatus == MODEL_INVALID:
               return SolverError("MODEL_INVALID", ...)
           else: break                                    // timeout w/o solution
    9. return SolverResultMapper.map(candidates, lastRawStatus, lastStopReason, metrics)
```

---

## 4. Complexity Distinction (Model Building vs. Solver Search)
- **Model Construction:** Polynomial in pruned input size — `O(A × S_valid)` boolean vars (`13,252` on Canonical Fixture A, plus `17,118` Stage 2 auxiliaries and `41,862` constraints when all soft rules are enabled). Fast and predictable (`~90–220 ms` Stage 2 build).
- **Solver Search:** **NP-hard worst case** (exponential in tightest conflict cliques). **No polynomial-time guarantee** exists; bounded wall-time budgets + honest `TIMED_OUT_WITH_INCUMBENT` / `TIMED_OUT_NO_SOLUTION` handling (`BR-009`) are mandatory.

---

## 5. Phase 15.2 Two-Stage Optimization Diagrams

### 5.1 Two-Stage Solve Execution (Shared Monotonic Deadline)
```mermaid
flowchart LR
  IN["SchedulingProblem"] --> PREP["Prepare (index, demands, sparse candidates)"]
  PREP --> S1["Stage 1: Feasibility-Only CP-SAT"]
  S1 -->|"No solution"| FAIL["INFEASIBLE_PROVEN / TIMED_OUT_NO_SOLUTION"]
  S1 -->|"Valid incumbent"| EVAL1["IndependentPenaltyEvaluator (S1)"]
  EVAL1 --> SKIP{"Zero weights, var==0, or budget<100ms?"}
  SKIP -->|"Yes"| RET1["Return S1 + TimetableQualityReport"]
  SKIP -->|"No"| S2["Stage 2: Fresh Model + Soft Obj + S1 Hints + UB<=S1"]
  S2 --> CHK["Decode + Independent Eval + Parity Check"]
  CHK --> OUT["Accept Better / Preserve S1 on Tie, Timeout, or Mismatch"]
```

### 5.2 Soft Objective Construction (`CON-S01..S07`, `S09`)
```mermaid
flowchart TD
  W["Validate weights [0..1000] + Math.multiplyExact bound <= 2^53-1"] --> L["Shared Teacher Day Loads (L) & Frees (F)"]
  L --> S01["CON-S01: max(L)-min(L)"]
  L --> S07["CON-S07: max(F)-min(F)"]
  W --> S02["CON-S02: Linear prefix/suffix + bidirectional gap"]
  W --> S03["CON-S03: max(0, blocks_ad - 1)"]
  W --> S045["CON-S04/S05: Direct linear coeffs on occ slots"]
  W --> S06["CON-S06: Missed pref slots + constant target L1"]
  W --> S09["CON-S09: Bidirectional AND on adjacent singles"]
  S01 & S07 & S02 & S03 & S045 & S06 & S09 --> MIN["Minimize weighted integer sum (with S1 upper bound)"]
```

### 5.3 Independent Score & Parity Verification
```mermaid
sequenceDiagram
  autonumber
  participant ENG as CpSatSchedulingEngine
  participant CP as Stage 2 CpSolver
  participant DEC as TimetableSolutionDecoder
  participant EV as IndependentPenaltyEvaluator
  ENG->>CP: solve(optModel)
  CP-->>ENG: native status + objectiveValue()
  ENG->>DEC: decode(solver, indexed, registry)
  DEC-->>ENG: Immutable ScheduledLesson list
  ENG->>EV: evaluate(problem, s2Lessons)
  EV-->>ENG: totalWeightedPenalty + breakdown
  ENG->>ENG: Exact check: finite integer <= 2^53 && round(obj) == eval
```

### 5.4 Optimization Timeout Fallback
```mermaid
flowchart TD
  T["Stage 2 finishes"] --> C{"Cancelled?"}
  C -->|"Yes"| CAN["Return CANCELLED (never disguised as success)"]
  C -->|"No"| H{"Stage 2 has candidate?"}
  H -->|"No (UNKNOWN / timeout)"| FB["Return TIMED_OUT_WITH_INCUMBENT + Stage 1 lessons"]
  H -->|"No (INFEASIBLE / MODEL_INVALID)"| ERR["Surface INTERNAL_ERROR / MODEL_INVALID + Stage 1 preserved"]
  H -->|"Yes"| PAR{"Parity matched?"}
  PAR -->|"No"| REJ["Reject S2 (OBJECTIVE_PARITY_MISMATCH) + preserve S1"]
  PAR -->|"Yes"| ACC["Proceed to Candidate Acceptance"]
```

### 5.5 Candidate Acceptance Decision
```mermaid
flowchart LR
  P["Verified S2 total vs S1 total"] -->|"S2 < S1"| A["Accept S2 (improvedOverStage1=true)"]
  P -->|"S2 == S1"| TIE["Deterministic Tie: Preserve S1 (keep S2 optimalProven)"]
  P -->|"S2 > S1"| W["Reject S2: Preserve S1"]
```

---

## Related Documentation
- [Scheduling Class Diagram](../diagrams/lld-scheduling-class-diagram.md)
- [Constraint Implementation Matrix](constraint-design.md)
- [Scheduling Engine Architecture](../architecture/scheduling-engine.md)
