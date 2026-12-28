package io.github.mohammadm01.ismtimetables.scheduler.infrastructure.ortools;

import com.google.ortools.sat.BoolVar;
import com.google.ortools.sat.CpModel;
import com.google.ortools.sat.CpSolver;
import com.google.ortools.sat.LinearExpr;
import com.google.ortools.sat.LinearExprBuilder;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CancellationToken;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CandidateDomain;
import io.github.mohammadm01.ismtimetables.scheduler.domain.IndexedSchedulingProblem;
import io.github.mohammadm01.ismtimetables.scheduler.domain.LessonDemand;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduledLesson;
import java.util.List;

/**
 * Orchestrates sparse CP-SAT variable registration, hard-constraint application,
 * optional Phase 15.2 weighted soft objective + Stage 1 warm-start hint injection,
 * and Phase 15.3 solution-exclusion / minimum-distance diversity cuts.
 */
final class CpSatModelBuilder {

    private CpSatModelBuilder() {
    }

    static BuildOutcome buildFeasibilityModel(
            IndexedSchedulingProblem indexed,
            List<LessonDemand> demands,
            CandidateDomain domain,
            CancellationToken cancel
    ) {
        return buildFeasibilityModel(indexed, demands, domain, List.of(), 0, cancel);
    }

    static BuildOutcome buildFeasibilityModel(
            IndexedSchedulingProblem indexed,
            List<LessonDemand> demands,
            CandidateDomain domain,
            List<int[]> priorSelectedCandidateIndices,
            int minChangedPlacements,
            CancellationToken cancel
    ) {
        CpModel model = new CpModel();
        DecisionVariableRegistry registry = new DecisionVariableRegistry(model, domain);
        if (cancel.isCancelled()) {
            return new BuildOutcome(null, registry, registry.statistics(), null, true);
        }
        boolean completed = HardConstraintBuilder.applyAll(model, indexed, demands, registry, cancel);
        if (!completed) {
            return new BuildOutcome(null, registry, registry.statistics(), null, true);
        }
        if (!priorSelectedCandidateIndices.isEmpty()) {
            applyExclusionCuts(model, registry, priorSelectedCandidateIndices, minChangedPlacements);
        }
        return new BuildOutcome(model, registry, registry.statistics(), null, false);
    }

    static BuildOutcome buildOptimizationModel(
            IndexedSchedulingProblem indexed,
            List<LessonDemand> demands,
            CandidateDomain domain,
            List<ScheduledLesson> stage1Incumbent,
            Long safeUpperBound,
            CancellationToken cancel
    ) {
        return buildOptimizationModel(indexed, demands, domain, stage1Incumbent, safeUpperBound,
                List.of(), 0, cancel);
    }

    static BuildOutcome buildOptimizationModel(
            IndexedSchedulingProblem indexed,
            List<LessonDemand> demands,
            CandidateDomain domain,
            List<ScheduledLesson> stage1Incumbent,
            Long safeUpperBound,
            List<int[]> priorSelectedCandidateIndices,
            int minChangedPlacements,
            CancellationToken cancel
    ) {
        CpModel model = new CpModel();
        DecisionVariableRegistry registry = new DecisionVariableRegistry(model, domain);
        if (cancel.isCancelled()) {
            return new BuildOutcome(null, registry, registry.statistics(), null, true);
        }
        boolean completed = HardConstraintBuilder.applyAll(model, indexed, demands, registry, cancel);
        if (!completed) {
            return new BuildOutcome(null, registry, registry.statistics(), null, true);
        }
        if (!priorSelectedCandidateIndices.isEmpty()) {
            applyExclusionCuts(model, registry, priorSelectedCandidateIndices, minChangedPlacements);
        }
        SoftObjectiveBuilder.ObjectiveBuildResult obj = SoftObjectiveBuilder.applyObjectiveAndHints(
                model, indexed, registry, stage1Incumbent, safeUpperBound, cancel);
        if (obj.cancelled()) {
            return new BuildOutcome(null, registry, registry.statistics(), obj, true);
        }
        return new BuildOutcome(model, registry, registry.statistics(), obj, false);
    }

    /**
     * Adds solution-exclusion / minimum-distance cuts relative to every previously selected timetable:
     * <pre>
     *   sum(x[ci] for ci in S_p) &lt;= |S_p| - effectiveDelta
     * </pre>
     * where {@code effectiveDelta = max(1, min(minChangedPlacements, |S_p|))}.
     */
    static void applyExclusionCuts(
            CpModel model,
            DecisionVariableRegistry registry,
            List<int[]> priorSelections,
            int minChangedPlacements
    ) {
        for (int[] sel : priorSelections) {
            if (sel.length == 0) continue;
            int delta = Math.max(1, Math.min(minChangedPlacements, sel.length));
            LinearExprBuilder expr = LinearExpr.newBuilder();
            for (int ci : sel) {
                BoolVar v = registry.var(ci);
                expr.add(v);
            }
            model.addLessOrEqual(expr.build(), sel.length - delta);
            registry.recordConstraint();
        }
    }

    /**
     * Extracts sorted active candidate indices ({@code x[ci] == 1}) from a solved CP-SAT instance.
     */
    static int[] extractSelectedCandidateIndices(CpSolver solver, DecisionVariableRegistry registry) {
        int total = registry.domain().allCandidates().size();
        int count = 0;
        for (int i = 0; i < total; i++) {
            if (solver.booleanValue(registry.var(i))) count++;
        }
        int[] selected = new int[count];
        int pos = 0;
        for (int i = 0; i < total; i++) {
            if (solver.booleanValue(registry.var(i))) {
                selected[pos++] = i;
            }
        }
        return selected;
    }

    record BuildOutcome(
            CpModel model,
            DecisionVariableRegistry registry,
            SolverModelStatistics statistics,
            SoftObjectiveBuilder.ObjectiveBuildResult objectiveInfo,
            boolean cancelled
    ) {
    }
}
