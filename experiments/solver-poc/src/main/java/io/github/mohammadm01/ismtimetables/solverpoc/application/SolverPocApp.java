package io.github.mohammadm01.ismtimetables.solverpoc.application;

import io.github.mohammadm01.ismtimetables.solverpoc.fixture.SyntheticFixtures;
import io.github.mohammadm01.ismtimetables.solverpoc.model.DomainModels.*;
import io.github.mohammadm01.ismtimetables.solverpoc.solver.CpSatSchedulingEngine;
import io.github.mohammadm01.ismtimetables.solverpoc.solver.CpSatSmokeTest;
import io.github.mohammadm01.ismtimetables.solverpoc.solver.TwoStageSchedulingService;
import io.github.mohammadm01.ismtimetables.solverpoc.solver.TwoStageSchedulingService.TwoStagePolicy;
import io.github.mohammadm01.ismtimetables.solverpoc.solver.TwoStageSchedulingService.TwoStageResult;

import java.time.Duration;
import java.util.*;

/**
 * CLI entry point for Windows and Linux Docker verification of the isolated OR-Tools CP-SAT PoC.
 * Modes: smoke | tiny | small | medium | reference | alternatives | infeasible | cancel | benchmark | all
 */
public final class SolverPocApp {

    public static void main(String[] args) {
        String mode = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "all";
        System.out.println("=== iSM Timetables OR-Tools CP-SAT PoC ===");
        System.out.printf("Java: %s (%s) | OS: %s %s | CPUs: %d | MaxHeapMiB: %d%n",
            System.getProperty("java.version"),
            System.getProperty("java.vendor"),
            System.getProperty("os.name"),
            System.getProperty("os.arch"),
            Runtime.getRuntime().availableProcessors(),
            Runtime.getRuntime().maxMemory() / (1024 * 1024));

        CpSatSchedulingEngine engine = new CpSatSchedulingEngine();

        switch (mode) {
            case "smoke" -> runSmoke();
            case "tiny" -> runFixture(engine, SyntheticFixtures.tinySchool(SoftWeights.balancedDefaults()), 5, 1, true);
            case "small" -> runFixture(engine, SyntheticFixtures.smallSchool(SoftWeights.balancedDefaults()), 10, 1, false);
            case "medium" -> runFixture(engine, SyntheticFixtures.mediumSchool(SoftWeights.balancedDefaults()), 20, 1, false);
            case "reference" -> runReference(engine, 60, args.length > 1 ? Integer.parseInt(args[1]) : 1);
            case "reference-realistic" -> runReferenceRealistic(engine, 60, args.length > 1 ? Integer.parseInt(args[1]) : 2);
            case "twostage-small" -> runTwoStage(engine, SyntheticFixtures.smallSchool(SoftWeights.balancedDefaults()), 15, 2);
            case "twostage-medium" -> runTwoStage(engine, SyntheticFixtures.mediumSchool(SoftWeights.balancedDefaults()), 25, 2);
            case "twostage-ref" -> runTwoStage(engine, SyntheticFixtures.referenceSchoolRealistic(SoftWeights.balancedDefaults()).problem(), 40, 2);
            case "twostage-ref-avail" -> runTwoStage(engine, SyntheticFixtures.referenceSchoolWithAvailability(SoftWeights.balancedDefaults()).problem(), 40, 2);
            case "alt-small" -> runDiversity(engine, SyntheticFixtures.smallSchool(SoftWeights.feasibilityOnly()), 15, 2);
            case "alt-medium" -> runDiversity(engine, SyntheticFixtures.mediumSchool(SoftWeights.feasibilityOnly()), 25, 2);
            case "alt-ref" -> runDiversity(engine, SyntheticFixtures.referenceSchoolRealistic(SoftWeights.feasibilityOnly()).problem(), 40, 2);
            case "twostage-suite" -> {
                runTwoStage(engine, SyntheticFixtures.smallSchool(SoftWeights.balancedDefaults()), 15, 2);
                runTwoStage(engine, SyntheticFixtures.mediumSchool(SoftWeights.balancedDefaults()), 25, 2);
                runTwoStage(engine, SyntheticFixtures.referenceSchoolRealistic(SoftWeights.balancedDefaults()).problem(), 40, 2);
                runTwoStage(engine, SyntheticFixtures.referenceSchoolWithAvailability(SoftWeights.balancedDefaults()).problem(), 40, 2);
            }
            case "alternatives" -> runAlternatives(engine);
            case "infeasible" -> runInfeasible(engine);
            case "cancel" -> runCancellationExperiment(engine);
            case "cancel-pre" -> runCancellationBeforeFirstSolution(engine);
            case "benchmark" -> runBenchmarks(engine);
            case "all" -> {
                runSmoke();
                runFixture(engine, SyntheticFixtures.tinySchool(SoftWeights.balancedDefaults()), 5, 1, true);
                runFixture(engine, SyntheticFixtures.smallSchool(SoftWeights.balancedDefaults()), 10, 1, false);
                runFixture(engine, SyntheticFixtures.mediumSchool(SoftWeights.balancedDefaults()), 20, 1, false);
                runInfeasible(engine);
                runAlternatives(engine);
                runReference(engine, 60, 1);
            }
            default -> {
                System.err.println("Unknown mode: " + mode);
                System.exit(2);
            }
        }
    }

    private static void runSmoke() {
        CpSatSmokeTest.SmokeResult r = CpSatSmokeTest.run();
        System.out.printf("[SMOKE] nativeLoaded=%s initMs=%.2f feas=%s (x=%d, y=%d, %.2fms) infeas=%s (%.2fms)%n",
            r.nativeLoaded(), r.nativeInitMs(), r.feasibleStatus(), r.xValue(), r.yValue(),
            r.feasibleSolveMs(), r.infeasibleStatus(), r.infeasibleSolveMs());
        if (!r.nativeLoaded() || !"OPTIMAL".equals(r.feasibleStatus()) || r.xValue() != 8 || r.yValue() != 2
            || !"INFEASIBLE".equals(r.infeasibleStatus())) {
            throw new IllegalStateException("Smoke test failed: " + r);
        }
    }

    private static SolveOutcome runFixture(
        CpSatSchedulingEngine engine, SchedulingProblem p, int budgetSec, int workers, boolean printGrid
    ) {
        SolveOutcome out = engine.solve(p, SolverOptions.defaults(Duration.ofSeconds(budgetSec), workers), CancellationToken.none());
        SolveMetrics m = out.metrics();
        System.out.printf("[%s] status=%s raw=%s stop=%s workers=%d vars=%d aux=%d cons=%d build=%.2fms solve=%.2fms val=%.2fms total=%.2fms branches=%d conflicts=%d heapUsedMiB=%.1f msg=%s%n",
            p.name(), out.status(), out.rawSolverStatus(), out.stopReason(), workers,
            m.decisionVariables(), m.auxiliaryVariables(), m.constraints(),
            m.modelBuildMs(), m.solveMs(), m.validationMs(), m.totalMs(),
            m.branches(), m.conflicts(), m.jvmHeapUsedBytes() / (1024.0 * 1024.0), out.message());
        if (!out.candidates().isEmpty()) {
            SchedulingCandidate c = out.candidates().getFirst();
            System.out.printf("  -> Candidate#1 obj=%d bound=%.1f penalty=%d breakdown=%s%n",
                c.objectiveValue(), c.bestBound(), c.score().totalPenalty(), c.score().penaltyBreakdown());
            if (printGrid) {
                printTinyTimetable(p, c);
            }
        }
        return out;
    }

    private static void runReference(CpSatSchedulingEngine engine, int budgetSec, int workers) {
        SyntheticFixtures.ReferenceFixtureMeta meta = SyntheticFixtures.referenceSchool(SoftWeights.feasibilityOnly());
        System.out.printf("[REF-META] standards=%d stdSubjEntries=%d teachers=%d classes=%d assignments=%d requiredPeriods=%d classSlots=%d unused=%d nominalTeacherCap=%d mandatoryDoubles=%d%n",
            meta.standardCount(), meta.standardSubjectEntryCount(),
            meta.problem().teachers().size(), meta.problem().classSections().size(),
            meta.problem().assignments().size(), meta.totalRequiredPeriods(),
            meta.totalClassSlots(), meta.unusedClassSlots(),
            meta.nominalTeacherWeeklyCap(), meta.mandatoryDoubleBlocks());
        runFixture(engine, meta.problem(), budgetSec, workers, false);
    }

    private static void runAlternatives(CpSatSchedulingEngine engine) {
        SchedulingProblem tiny = SyntheticFixtures.tinySchool(SoftWeights.feasibilityOnly());
        SolveOutcome out = engine.solve(tiny,
            new SolverOptions(Duration.ofSeconds(10), 1, 3, 2, 100L), CancellationToken.none());
        System.out.printf("[ALTERNATIVES-TINY] status=%s found=%d msg=%s%n",
            out.status(), out.candidates().size(), out.message());
        for (int i = 0; i < out.candidates().size(); i++) {
            for (int j = i + 1; j < out.candidates().size(); j++) {
                int diff = CpSatSchedulingEngine.measurePlacementDifference(
                    out.candidates().get(i), out.candidates().get(j));
                System.out.printf("  -> Canonical placement symmetric difference C%d vs C%d = %d%n", i + 1, j + 1, diff);
            }
        }
        SchedulingProblem single = SyntheticFixtures.singleSolutionSchool();
        SolveOutcome sOut = engine.solve(single,
            new SolverOptions(Duration.ofSeconds(5), 1, 3, 2, 100L), CancellationToken.none());
        System.out.printf("[ALTERNATIVES-SINGLE] status=%s found=%d msg=%s%n",
            sOut.status(), sOut.candidates().size(), sOut.message());
    }

    private static void runInfeasible(CpSatSchedulingEngine engine) {
        SchedulingProblem p = SyntheticFixtures.solverProvenInfeasible();
        SolveOutcome out = engine.solve(p, SolverOptions.defaults(Duration.ofSeconds(5), 1), CancellationToken.none());
        System.out.printf("[INFEASIBLE-SOLVER] status=%s raw=%s stop=%s msg=%s%n",
            out.status(), out.rawSolverStatus(), out.stopReason(), out.message());
    }

    private static void runTwoStage(CpSatSchedulingEngine engine, SchedulingProblem p, int budgetSec, int workers) {
        TwoStageSchedulingService svc = new TwoStageSchedulingService(engine, TwoStagePolicy.defaults());
        TwoStageResult r = svc.solveTwoStage(p, SolverOptions.defaults(Duration.ofSeconds(budgetSec), workers), CancellationToken.none());
        String s1St = r.stage1Outcome() != null ? r.stage1Outcome().status().name() : "NONE";
        double s1Ms = r.stage1Outcome() != null ? r.stage1Outcome().metrics().totalMs() : 0.0;
        String s2St = r.stage2Outcome() != null ? r.stage2Outcome().status().name() : "SKIPPED";
        double s2Ms = r.stage2Outcome() != null ? r.stage2Outcome().metrics().totalMs() : 0.0;
        String imp = r.improvementPercent() != null ? String.format("%.2f%%", r.improvementPercent()) : "N/A";
        System.out.printf("[TWO-STAGE:%s] final=%s src=%s stop=%s w=%d budget=%ds | S1=%s (%.1fms, pen=%s) | S2=%s (%.1fms, pen=%s) | finalPen=%s imp=%s total=%.1fms msg=%s%n",
            p.name(), r.finalStatus(), r.selectedSource(), r.stopReason(), workers, budgetSec,
            s1St, s1Ms, r.stage1Penalty(), s2St, s2Ms, r.stage2Penalty(),
            r.finalPenalty(), imp, r.totalElapsedMs(), r.summaryMessage());
        if (r.selectedCandidate() != null) {
            System.out.printf("  -> Selected breakdown=%s%n", r.selectedCandidate().score().penaltyBreakdown());
        }
    }

    private static void runDiversity(CpSatSchedulingEngine engine, SchedulingProblem p, int budgetSec, int workers) {
        SolveOutcome out = engine.solve(p,
            new SolverOptions(Duration.ofSeconds(budgetSec), workers, 3, 2, 100L), CancellationToken.none());
        System.out.printf("[DIVERSITY:%s] status=%s stop=%s requested=3 found=%d total=%.1fms msg=%s%n",
            p.name(), out.status(), out.stopReason(), out.candidates().size(), out.metrics().totalMs(), out.message());
        for (int i = 0; i < out.candidates().size(); i++) {
            System.out.printf("  -> C%d penalty=%d%n", i + 1, out.candidates().get(i).score().totalPenalty());
            for (int j = i + 1; j < out.candidates().size(); j++) {
                int diff = CpSatSchedulingEngine.measurePlacementDifference(
                    out.candidates().get(i), out.candidates().get(j));
                System.out.printf("  -> Canonical symmetric difference C%d vs C%d = %d%n", i + 1, j + 1, diff);
            }
        }
    }

    private static void runReferenceRealistic(CpSatSchedulingEngine engine, int budgetSec, int workers) {
        SyntheticFixtures.ReferenceFixtureMeta meta = SyntheticFixtures.referenceSchoolRealistic(SoftWeights.feasibilityOnly());
        System.out.printf("[REF-REAL-META] standards=%d stdSubjEntries=%d teachers=%d classes=%d assignments=%d requiredPeriods=%d classSlots=%d unused=%d nominalTeacherCap=%d mandatoryDoubles=%d%n",
            meta.standardCount(), meta.standardSubjectEntryCount(),
            meta.problem().teachers().size(), meta.problem().classSections().size(),
            meta.problem().assignments().size(), meta.totalRequiredPeriods(),
            meta.totalClassSlots(), meta.unusedClassSlots(),
            meta.nominalTeacherWeeklyCap(), meta.mandatoryDoubleBlocks());
        runFixture(engine, meta.problem(), budgetSec, workers, false);
    }

    private static void runCancellationBeforeFirstSolution(CpSatSchedulingEngine engine) {
        // Test pre-first-solution cancellation on Reference school w/ full soft optimization (takes >15s for 1st sol!)
        SchedulingProblem ref = SyntheticFixtures.referenceSchoolRealistic(SoftWeights.balancedDefaults()).problem();
        CancellationSource src = new CancellationSource();
        long startNs = System.nanoTime();
        Thread canceller = new Thread(() -> {
            try {
                Thread.sleep(1000);
            } catch (InterruptedException ignored) {
                return;
            }
            System.out.printf("[CANCEL-PRE-REQ] Requesting stopSearch() at +%.1fms%n",
                (System.nanoTime() - startNs) / 1_000_000.0);
            src.requestCancel();
        }, "cancel-pre-trigger");
        canceller.setDaemon(true);
        canceller.start();
        SolveOutcome out = engine.solve(ref,
            new SolverOptions(Duration.ofSeconds(30), 2, 1, 0, 7L), src.token());
        double endMs = (System.nanoTime() - startNs) / 1_000_000.0;
        canceller.interrupt();
        try { canceller.join(500); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
        System.out.printf("[CANCEL-PRE-OBS] status=%s raw=%s stop=%s observedTerminateAt=+%.1fms candidates=%d%n",
            out.status(), out.rawSolverStatus(), out.stopReason(), endMs, out.candidates().size());
    }

    private static void runCancellationExperiment(CpSatSchedulingEngine engine) {
        SchedulingProblem ref = SyntheticFixtures.referenceSchool(SoftWeights.balancedDefaults()).problem();
        CancellationSource src = new CancellationSource();
        long startNs = System.nanoTime();
        Thread canceller = new Thread(() -> {
            try {
                Thread.sleep(1000);
            } catch (InterruptedException ignored) {
                return;
            }
            System.out.printf("[CANCEL-REQ] Requesting stopSearch() at +%.1fms%n",
                (System.nanoTime() - startNs) / 1_000_000.0);
            src.requestCancel();
        }, "cancel-trigger");
        canceller.setDaemon(true);
        canceller.start();
        SolveOutcome out = engine.solve(ref,
            new SolverOptions(Duration.ofSeconds(20), 1, 1, 0, 7L), src.token());
        double endMs = (System.nanoTime() - startNs) / 1_000_000.0;
        canceller.interrupt();
        try { canceller.join(500); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
        System.out.printf("[CANCEL-OBS] status=%s raw=%s stop=%s observedTerminateAt=+%.1fms candidates=%d%n",
            out.status(), out.rawSolverStatus(), out.stopReason(), endMs, out.candidates().size());
    }

    private static void runBenchmarks(CpSatSchedulingEngine engine) {
        System.out.println("--- BENCHMARK SUITE (warmup + measured runs) ---");
        // Warmup
        runSmoke();
        runFixture(engine, SyntheticFixtures.tinySchool(SoftWeights.feasibilityOnly()), 5, 1, false);

        // Feasibility vs Optimization comparison on Small
        System.out.println("-- Small Feasibility-Only vs Optimization (3 measured runs each, w=1) --");
        measureMedian("Small-Feas-w1", () ->
            runFixture(engine, SyntheticFixtures.smallSchool(SoftWeights.feasibilityOnly()), 10, 1, false), 3);
        measureMedian("Small-Opt-w1", () ->
            runFixture(engine, SyntheticFixtures.smallSchool(SoftWeights.balancedDefaults()), 10, 1, false), 3);

        // Medium worker sweep (w=1, 2)
        System.out.println("-- Medium Feasibility-Only (3 measured runs each, w=1 & w=2) --");
        measureMedian("Medium-Feas-w1", () ->
            runFixture(engine, SyntheticFixtures.mediumSchool(SoftWeights.feasibilityOnly()), 20, 1, false), 3);
        measureMedian("Medium-Feas-w2", () ->
            runFixture(engine, SyntheticFixtures.mediumSchool(SoftWeights.feasibilityOnly()), 20, 2, false), 3);
        System.out.println("-- Medium Optimization-Enabled (w=1, budget 20s) --");
        runFixture(engine, SyntheticFixtures.mediumSchool(SoftWeights.balancedDefaults()), 20, 1, false);

        // Reference 44T/22C/1,096P (w=1 and w=2, feasibility-only & w=1 optimization)
        System.out.println("-- Reference 44T/22C/1096P (Feasibility w=1, w=2 & Opt w=1, budget 60s) --");
        SyntheticFixtures.ReferenceFixtureMeta meta = SyntheticFixtures.referenceSchool(SoftWeights.feasibilityOnly());
        runFixture(engine, meta.problem(), 60, 1, false);
        runFixture(engine, meta.problem(), 60, 2, false);
        SyntheticFixtures.ReferenceFixtureMeta metaOpt = SyntheticFixtures.referenceSchool(SoftWeights.balancedDefaults());
        runFixture(engine, metaOpt.problem(), 60, 1, false);
    }

    private static void measureMedian(String label, java.util.function.Supplier<SolveOutcome> run, int count) {
        double[] solves = new double[count];
        for (int i = 0; i < count; i++) {
            solves[i] = run.get().metrics().solveMs();
        }
        Arrays.sort(solves);
        System.out.printf("  => [%s] medianSolve=%.2fms min=%.2fms max=%.2fms%n",
            label, solves[count / 2], solves[0], solves[count - 1]);
    }

    private static void printTinyTimetable(SchedulingProblem p, SchedulingCandidate c) {
        Map<String, String> subjCode = new HashMap<>();
        p.subjects().forEach(s -> subjCode.put(s.id(), s.code()));
        Map<String, String> cell = new HashMap<>();
        for (ScheduledLesson l : c.lessons()) {
            for (int i = 0; i < l.occupiedSlotIds().size(); i++) {
                String tag = subjCode.get(l.subjectId()) + "(" + l.teacherId() + ")"
                    + (l.durationPeriods() > 1 ? "[DBL " + (i + 1) + "/2]" : "");
                cell.put(l.classSectionId() + "|" + l.occupiedSlotIds().get(i), tag);
            }
        }
        System.out.println("  | Slot | Class-V-G1 | Class-V-G2 |");
        System.out.println("  | --- | --- | --- |");
        for (TimeSlot ts : p.timeSlots()) {
            if (!ts.isTeaching()) {
                System.out.printf("  | *%s (%s)* | *Break* | *Break* |%n", ts.id(), ts.label());
            } else {
                System.out.printf("  | %s | %s | %s |%n",
                    ts.id(),
                    cell.getOrDefault("C-V-G1|" + ts.id(), "—"),
                    cell.getOrDefault("C-V-G2|" + ts.id(), "—"));
            }
        }
    }
}
