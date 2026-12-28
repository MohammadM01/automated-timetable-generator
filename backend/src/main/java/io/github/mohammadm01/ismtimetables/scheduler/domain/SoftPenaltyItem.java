package io.github.mohammadm01.ismtimetables.scheduler.domain;

import java.util.Objects;

/**
 * Immutable per-constraint penalty breakdown entry computed independently from decoded lessons.
 * <p>
 * {@code rawPenalty} is the total raw penalty ({@code variableRawPenalty + constantRawPenalty}).
 * {@code constantRawPenalty} captures unavoidable terms fixed by teaching assignments (for
 * example {@code CON-S06} deviation from {@code preferredWeeklyTarget}).
 */
public record SoftPenaltyItem(
        SoftConstraintId constraintId,
        long variableRawPenalty,
        long constantRawPenalty,
        long rawPenalty,
        int weight,
        long weightedPenalty,
        int applicableEntityCount
) {
    public SoftPenaltyItem {
        Objects.requireNonNull(constraintId, "constraintId must not be null");
        if (variableRawPenalty < 0 || constantRawPenalty < 0 || rawPenalty < 0 || weight < 0 || weightedPenalty < 0) {
            throw new IllegalArgumentException("Penalty and weight values must be non-negative.");
        }
        if (rawPenalty != Math.addExact(variableRawPenalty, constantRawPenalty)) {
            throw new IllegalArgumentException("rawPenalty must equal variableRawPenalty + constantRawPenalty.");
        }
        if (weightedPenalty != Math.multiplyExact(rawPenalty, (long) weight)) {
            throw new IllegalArgumentException("weightedPenalty must equal rawPenalty * weight.");
        }
    }
}
