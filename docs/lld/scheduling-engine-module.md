# Scheduling Engine & CP-SAT Adapter LLD — iSM Timetables

**Document Status:** `PROPOSED` (Phase 4 Design — Verified OR-Tools API Concepts; PoC Still Required)  
**Module:** `scheduler` — **ZERO Spring, JPA, Servlet, HTTP, or PostgreSQL imports!**

> **Terminology Accuracy:** The **scheduling domain model, interfaces, and independent validator** are framework-independent pure Java. The **OR-Tools CP-SAT solver adapter** calls Google OR-Tools' **native C++ JNI runtime**.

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
- **Model Construction:** Polynomial in pruned input size — `O(A × S_valid)` boolean vars (`~10,560` on medium `22C/44T/54S` school, plus `~5k–25k` auxiliaries). Fast and predictable.
- **Solver Search:** **NP-hard worst case** (exponential in tightest conflict cliques). **No polynomial-time guarantee** exists; bounded wall-time budgets + honest `TIMED_OUT_NO_SOLUTION` handling (`BR-009`) are mandatory.

---

## Related Documentation
- [Scheduling Class Diagram](../diagrams/lld-scheduling-class-diagram.md)
- [Constraint Implementation Matrix](constraint-design.md)
- [Scheduling Engine Architecture](../architecture/scheduling-engine.md)
