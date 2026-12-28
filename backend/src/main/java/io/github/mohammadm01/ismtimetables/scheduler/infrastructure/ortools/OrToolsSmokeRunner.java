package io.github.mohammadm01.ismtimetables.scheduler.infrastructure.ortools;

import com.google.ortools.sat.BoolVar;
import com.google.ortools.sat.CpModel;
import com.google.ortools.sat.CpSolver;
import com.google.ortools.sat.CpSolverStatus;
import com.google.ortools.sat.IntVar;
import com.google.ortools.sat.LinearExpr;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CancellationToken;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ExecutionDeadline;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ExecutionMode;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingOptions;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingStatus;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SolverNativeStatus;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SolverStatusMapper;
import java.util.Objects;

/**
 * Minimal isolated native CP-SAT infrastructure smoke test verifier.
 * <p>
 * Verifies native JNI loading, {@link CpModel} construction, integer/Boolean variables,
 * constraints, feasible and deliberately infeasible solves, per-call solver isolation,
 * monotonic deadlines, cancellation bridging, and status mapping.
 * <p>
 * Intentionally does NOT implement school timetable scheduling constraints (Phase 15.1).
 */
public final class OrToolsSmokeRunner {

    private final OrToolsRuntimeInitializer runtime;

    public OrToolsSmokeRunner() {
        this(OrToolsRuntimeInitializer.shared());
    }

    public OrToolsSmokeRunner(OrToolsRuntimeInitializer runtime) {
        this.runtime = Objects.requireNonNull(runtime, "runtime must not be null");
    }

    /**
     * Solves {@code x + y == 10, x - y == 6, active == 1} (unique feasible solution {@code x=8, y=2}).
     */
    public SmokeResult runFeasibleSmoke(SchedulingOptions options, CancellationToken token) {
        return runSmoke(false, options, token);
    }

    /**
     * Solves deliberately contradictory {@code x + y <= 3, x >= 2, y >= 2} (proven INFEASIBLE).
     */
    public SmokeResult runInfeasibleSmoke(SchedulingOptions options, CancellationToken token) {
        return runSmoke(true, options, token);
    }

    private SmokeResult runSmoke(boolean forceInfeasible, SchedulingOptions options, CancellationToken token) {
        Objects.requireNonNull(options, "options must not be null");
        CancellationToken cancel = token == null ? CancellationToken.none() : token;
        ExecutionDeadline deadline = ExecutionDeadline.startingNow(options.totalBudget());

        OrToolsRuntimeInitializer.InitSnapshot init = runtime.initializeOnce();
        if (!init.initialized()) {
            return new SmokeResult(SchedulingStatus.RUNTIME_UNAVAILABLE, SolverNativeStatus.UNKNOWN,
                    null, null, 0L, 0L, init.message());
        }
        if (cancel.isCancelled()) {
            return new SmokeResult(SchedulingStatus.CANCELLED, SolverNativeStatus.UNKNOWN,
                    null, null, 0L, 0L, "Cancelled before native smoke solve.");
        }
        if (deadline.isExpired()) {
            return new SmokeResult(SchedulingStatus.TIMED_OUT_NO_SOLUTION, SolverNativeStatus.UNKNOWN,
                    null, null, 0L, 0L, "Deadline expired before native smoke solve.");
        }

        // Each invocation owns its own isolated CpModel and CpSolver (never shared across threads!)
        CpModel model = new CpModel();
        IntVar x = model.newIntVar(0, 10, "x");
        IntVar y = model.newIntVar(0, 10, "y");
        BoolVar active = model.newBoolVar("active");
        model.addEquality(active, 1);

        if (forceInfeasible) {
            model.addLessOrEqual(LinearExpr.sum(new IntVar[]{x, y}), 3);
            model.addGreaterOrEqual(x, 2);
            model.addGreaterOrEqual(y, 2);
        } else {
            model.addEquality(LinearExpr.sum(new IntVar[]{x, y}), 10);
            model.addEquality(LinearExpr.newBuilder().addTerm(x, 1).addTerm(y, -1).build(), 6);
            model.maximize(x);
        }

        CpSolver solver = new CpSolver();
        solver.getParameters().setMaxTimeInSeconds(Math.max(0.05, deadline.remainingSeconds()));
        solver.getParameters().setNumSearchWorkers(options.numSearchWorkers());
        solver.getParameters().setRandomSeed((int) (options.randomSeed() & Integer.MAX_VALUE));

        long startNanos = System.nanoTime();
        CpSolverStatus rawStatus;
        try (CpSatCancellationWatcher ignored = CpSatCancellationWatcher.attach(solver, cancel)) {
            rawStatus = solver.solve(model);
        }
        long elapsedNanos = Math.max(0L, System.nanoTime() - startNanos);

        SolverNativeStatus nativeStatus = mapNativeStatus(rawStatus);
        boolean hasCandidate = nativeStatus == SolverNativeStatus.OPTIMAL || nativeStatus == SolverNativeStatus.FEASIBLE;
        SchedulingStatus mapped = SolverStatusMapper.map(
                nativeStatus,
                options.executionMode(),
                hasCandidate,
                deadline.isExpired(),
                cancel.isCancelled(),
                false,
                false
        );
        Long xVal = hasCandidate ? solver.value(x) : null;
        Long yVal = hasCandidate ? solver.value(y) : null;
        return new SmokeResult(
                mapped,
                nativeStatus,
                xVal,
                yVal,
                elapsedNanos,
                solver.numConflicts(),
                "Smoke solve completed with native status " + nativeStatus + "."
        );
    }

    public static SolverNativeStatus mapNativeStatus(CpSolverStatus raw) {
        return switch (raw) {
            case OPTIMAL -> SolverNativeStatus.OPTIMAL;
            case FEASIBLE -> SolverNativeStatus.FEASIBLE;
            case INFEASIBLE -> SolverNativeStatus.INFEASIBLE;
            case MODEL_INVALID -> SolverNativeStatus.MODEL_INVALID;
            default -> SolverNativeStatus.UNKNOWN;
        };
    }

    public record SmokeResult(
            SchedulingStatus status,
            SolverNativeStatus nativeStatus,
            Long xValue,
            Long yValue,
            long solveWallNanos,
            long numConflicts,
            String summary
    ) {
        public boolean succeededAsExpectedFeasible() {
            return (status == SchedulingStatus.OPTIMAL_FEASIBILITY_ONLY
                    || status == SchedulingStatus.OPTIMAL_PROVEN
                    || status == SchedulingStatus.FEASIBLE)
                    && Long.valueOf(8L).equals(xValue)
                    && Long.valueOf(2L).equals(yValue);
        }

        public boolean succeededAsExpectedInfeasible(ExecutionMode mode) {
            return mode != null && status == SchedulingStatus.INFEASIBLE_PROVEN;
        }
    }
}
