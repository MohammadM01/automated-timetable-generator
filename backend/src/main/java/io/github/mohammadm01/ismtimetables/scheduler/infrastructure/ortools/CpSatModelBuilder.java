package io.github.mohammadm01.ismtimetables.scheduler.infrastructure.ortools;

import com.google.ortools.sat.CpModel;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CancellationToken;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CandidateDomain;
import io.github.mohammadm01.ismtimetables.scheduler.domain.IndexedSchedulingProblem;
import io.github.mohammadm01.ismtimetables.scheduler.domain.LessonDemand;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduledLesson;
import java.util.List;

/**
 * Orchestrates sparse CP-SAT variable registration, hard-constraint application,
 * and optional Phase 15.2 weighted soft objective + Stage 1 warm-start hint injection.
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
        CpModel model = new CpModel();
        DecisionVariableRegistry registry = new DecisionVariableRegistry(model, domain);
        if (cancel.isCancelled()) {
            return new BuildOutcome(null, registry, registry.statistics(), null, true);
        }
        boolean completed = HardConstraintBuilder.applyAll(model, indexed, demands, registry, cancel);
        if (!completed) {
            return new BuildOutcome(null, registry, registry.statistics(), null, true);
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
        CpModel model = new CpModel();
        DecisionVariableRegistry registry = new DecisionVariableRegistry(model, domain);
        if (cancel.isCancelled()) {
            return new BuildOutcome(null, registry, registry.statistics(), null, true);
        }
        boolean completed = HardConstraintBuilder.applyAll(model, indexed, demands, registry, cancel);
        if (!completed) {
            return new BuildOutcome(null, registry, registry.statistics(), null, true);
        }
        SoftObjectiveBuilder.ObjectiveBuildResult obj = SoftObjectiveBuilder.applyObjectiveAndHints(
                model, indexed, registry, stage1Incumbent, safeUpperBound, cancel);
        if (obj.cancelled()) {
            return new BuildOutcome(null, registry, registry.statistics(), obj, true);
        }
        return new BuildOutcome(model, registry, registry.statistics(), obj, false);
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
