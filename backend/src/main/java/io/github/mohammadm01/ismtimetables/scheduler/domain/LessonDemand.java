package io.github.mohammadm01.ismtimetables.scheduler.domain;

import java.util.Objects;
import java.util.UUID;

/**
 * Aggregated block-count lesson demand for a single {@code (assignmentIndex, durationPeriods)}.
 * <p>
 * Using aggregated block counts instead of labeled individual occurrences eliminates
 * symmetric permutation bloat (e.g., 3 identical singles share one constraint
 * {@code sum(x) == 3} rather than 3 interchangeable variables × slots).
 */
public record LessonDemand(
        int demandIndex,
        int assignmentIndex,
        UUID assignmentId,
        int classIndex,
        int subjectIndex,
        int teacherIndex,
        int durationPeriods,
        int requiredCount,
        int lockedCount,
        int remainingCount
) {
    public LessonDemand {
        Objects.requireNonNull(assignmentId, "assignmentId must not be null");
        if (durationPeriods != 1 && durationPeriods != 2) {
            throw new IllegalArgumentException("V1.0 LessonDemand durationPeriods must be 1 or 2.");
        }
        if (requiredCount < 0 || lockedCount < 0 || remainingCount < 0) {
            throw new IllegalArgumentException("LessonDemand counts must be non-negative.");
        }
        if (requiredCount != lockedCount + remainingCount) {
            throw new IllegalArgumentException(
                    "Demand conservation violated for assignment " + assignmentId
                            + " dur=" + durationPeriods + ": required=" + requiredCount
                            + " != locked(" + lockedCount + ") + remaining(" + remainingCount + ").");
        }
    }

    public int requiredPeriods() {
        return requiredCount * durationPeriods;
    }

    public int lockedPeriods() {
        return lockedCount * durationPeriods;
    }

    public int remainingPeriods() {
        return remainingCount * durationPeriods;
    }
}
