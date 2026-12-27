# LLD Diagram: Scheduling Engine Class Design

**Document Status:** `PROPOSED` (Phase 4 — Native OR-Tools Wrapped Behind Java Adapter)

## 1. Purpose
Shows how the framework-independent `SchedulingEngine` and `ScheduleValidator` interfaces decouple business orchestration from the **native OR-Tools CP-SAT runtime**, and how the independent validator shares **zero** solver code.

## 2. Mermaid Diagram

```mermaid
classDiagram
    class SchedulingEngine {
        <<interface>>
        +solve(SchedulingProblem, SolverOptions, CancellationToken) SolveOutcome
    }
    class ScheduleValidator {
        <<interface>>
        +validate(SchedulingProblem, SchedulingCandidate) ValidationResult
    }
    class CancellationToken {
        <<interface — read-only>>
        +isCancelled() boolean
    }
    class CancellationSource {
        <<orchestrator-only>>
        +requestCancel() void
        +isCancellationRequested() boolean
        +token() CancellationToken
    }
    class CpSatCancellationBridge {
        -CancellationToken token
        +onSolutionCallback() void
    }
    class SolveOutcome {
        <<sealed interface>>
    }
    class CpSatSchedulingEngine {
        -NativeLibraryInitializer nativeInit
        -CpSatModelBuilder modelBuilder
        -SolutionExtractor extractor
        -CandidateDiversityPolicy diversityPolicy
        -SolverResultMapper resultMapper
        +solve(SchedulingProblem, SolverOptions, CancellationToken) SolveOutcome
    }
    class CpSatModelBuilder {
        -CandidateSlotGenerator slotGenerator
        -LessonOccurrenceFactory occurrenceFactory
        -DecisionVariableRegistry varRegistry
        -ObjectiveBuilder objectiveBuilder
        +build(SchedulingProblem) CpModel
    }
    class OrToolsNativeRuntime {
        <<native JNI>>
        +CpModel
        +CpSolver
        +SatParameters
    }
    class DefaultScheduleValidator {
        -OccupancyValidator occupancyValidator
        -WorkloadValidator workloadValidator
        -WeeklyDemandValidator demandValidator
        -LessonBlockValidator blockValidator
        -AvailabilityValidator availabilityValidator
        -LockedLessonValidator lockedValidator
        +validate(SchedulingProblem, SchedulingCandidate) ValidationResult
    }

    SchedulingEngine <|.. CpSatSchedulingEngine : implements
    SchedulingEngine ..> SolveOutcome : returns
    SchedulingEngine ..> CancellationToken : observesOnly
    CancellationSource ..> CancellationToken : exposes
    CpSatSchedulingEngine *-- CpSatCancellationBridge : bridges
    CpSatCancellationBridge ..> CancellationToken : polls
    CpSatSchedulingEngine *-- CpSatModelBuilder : uses
    CpSatModelBuilder ..> OrToolsNativeRuntime : buildsModel
    CpSatSchedulingEngine ..> OrToolsNativeRuntime : invokesSolve
    ScheduleValidator <|.. DefaultScheduleValidator : implements
```

## 3. Walkthrough
1. `GenerationWorker` calls `SchedulingEngine.solve(...)` — never importing `com.google.ortools.*`.
2. `CpSatSchedulingEngine` initializes native libs once, delegates model construction to `CpSatModelBuilder`, runs native `CpSolver`, extracts immutable `SchedulingCandidate`s, and maps `(rawStatus, stopReason)` via `SolverResultMapper`.
3. `DefaultScheduleValidator` runs independently with **zero** imports from `cpsat` or `OrToolsNativeRuntime`.

## 4. Design Decisions
- **Adapter pattern** isolates native JNI risk and enables `FakeSchedulingEngine` in fast orchestration unit tests.
- **Sealed `SolveOutcome`** forces compile-time exhaustive handling of `Optimal`, `Feasible`, `TimedOutWithIncumbent`, `TimedOutNoSolution`, `Infeasible`, `SolverError`, and `Cancelled`.

## 5. Failure Scenarios
- Native load error (`UnsatisfiedLinkError`) caught inside `NativeLibraryInitializer` → returned cleanly as `SolveOutcome.SolverError`.
- Solver encoding bug caught independently by `DefaultScheduleValidator` → candidate discarded.

## 6. Interview Explanation
*"`SchedulingEngine` and `ScheduleValidator` are pure Java contracts. Only `CpSatSchedulingEngine` touches OR-Tools' native JNI libraries, while `DefaultScheduleValidator` independently checks every hard constraint with zero shared solver code."*
