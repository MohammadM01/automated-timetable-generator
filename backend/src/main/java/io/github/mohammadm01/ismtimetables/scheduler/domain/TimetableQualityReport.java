package io.github.mohammadm01.ismtimetables.scheduler.domain;

import java.util.List;
import java.util.Objects;

/**
 * Immutable quality report comparing Stage 1 (feasibility incumbent) against final accepted
 * Stage 2 (optimized) output using independent decoded-lesson penalty evaluation.
 * <p>
 * Lower penalty indicates strictly better quality only within the same problem and identical
 * soft rule weight profile. {@code percentageImprovement} is {@code null} when initial penalty
 * is zero (avoiding division by zero or misleading universal percentage scores).
 */
public record TimetableQualityReport(
        long initialWeightedPenalty,
        long finalWeightedPenalty,
        long absoluteImprovement,
        Double percentageImprovement,
        long variableWeightedPenalty,
        long constantWeightedPenalty,
        Long bestObjectiveBound,
        Double optimalityGap,
        boolean optimalProven,
        boolean improvedOverStage1,
        boolean stage2Attempted,
        boolean stage2Accepted,
        boolean objectiveParityMatched,
        String tieOrFallbackNote,
        List<SoftPenaltyItem> initialBreakdown,
        List<SoftPenaltyItem> finalBreakdown,
        long stage1ModelBuildNanos,
        long stage1SolveNanos,
        long stage2ModelBuildNanos,
        long stage2SolveNanos,
        int stage1DecisionVariables,
        int stage2AuxiliaryVariables,
        int stage2Constraints,
        long stage2Branches,
        long stage2Conflicts
) {
    public TimetableQualityReport {
        Objects.requireNonNull(tieOrFallbackNote, "tieOrFallbackNote must not be null");
        initialBreakdown = initialBreakdown == null ? List.of() : List.copyOf(initialBreakdown);
        finalBreakdown = finalBreakdown == null ? List.of() : List.copyOf(finalBreakdown);
    }

    public long rawPenaltyOf(SoftConstraintId id, boolean useFinal) {
        List<SoftPenaltyItem> src = useFinal ? finalBreakdown : initialBreakdown;
        for (SoftPenaltyItem item : src) {
            if (item.constraintId() == id) {
                return item.rawPenalty();
            }
        }
        return 0L;
    }

    public long weightedPenaltyOf(SoftConstraintId id, boolean useFinal) {
        List<SoftPenaltyItem> src = useFinal ? finalBreakdown : initialBreakdown;
        for (SoftPenaltyItem item : src) {
            if (item.constraintId() == id) {
                return item.weightedPenalty();
            }
        }
        return 0L;
    }
}
