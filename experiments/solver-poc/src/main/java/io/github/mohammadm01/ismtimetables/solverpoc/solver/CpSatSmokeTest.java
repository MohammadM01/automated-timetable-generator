package io.github.mohammadm01.ismtimetables.solverpoc.solver;

import com.google.ortools.Loader;
import com.google.ortools.sat.CpModel;
import com.google.ortools.sat.CpSolver;
import com.google.ortools.sat.CpSolverStatus;
import com.google.ortools.sat.IntVar;
import com.google.ortools.sat.LinearExpr;

/**
 * Minimal native OR-Tools CP-SAT loading & sanity smoke check.
 */
public final class CpSatSmokeTest {

    public record SmokeResult(
        boolean nativeLoaded,
        double nativeInitMs,
        String feasibleStatus,
        long xValue,
        long yValue,
        double feasibleSolveMs,
        String infeasibleStatus,
        double infeasibleSolveMs
    ) {}

    private static volatile boolean nativeLoaded = false;

    public static synchronized double ensureNativeLoaded() {
        long start = System.nanoTime();
        if (!nativeLoaded) {
            Loader.loadNativeLibraries();
            nativeLoaded = true;
        }
        return (System.nanoTime() - start) / 1_000_000.0;
    }

    public static SmokeResult run() {
        double initMs = ensureNativeLoaded();

        // 1. Feasible: x + y == 10, x >= 3, y >= 2, maximize x
        CpModel feas = new CpModel();
        IntVar x = feas.newIntVar(3, 10, "x");
        IntVar y = feas.newIntVar(2, 10, "y");
        feas.addEquality(LinearExpr.sum(new IntVar[]{x, y}), 10);
        feas.maximize(x);

        CpSolver s1 = new CpSolver();
        long t1 = System.nanoTime();
        CpSolverStatus st1 = s1.solve(feas);
        double solve1Ms = (System.nanoTime() - t1) / 1_000_000.0;

        // 2. Trivially infeasible: x + y == 10, x >= 7, y >= 7
        CpModel infeas = new CpModel();
        IntVar a = infeas.newIntVar(7, 10, "a");
        IntVar b = infeas.newIntVar(7, 10, "b");
        infeas.addEquality(LinearExpr.sum(new IntVar[]{a, b}), 10);

        CpSolver s2 = new CpSolver();
        long t2 = System.nanoTime();
        CpSolverStatus st2 = s2.solve(infeas);
        double solve2Ms = (System.nanoTime() - t2) / 1_000_000.0;

        return new SmokeResult(
            nativeLoaded, initMs,
            st1.name(), s1.value(x), s1.value(y), solve1Ms,
            st2.name(), solve2Ms
        );
    }
}
