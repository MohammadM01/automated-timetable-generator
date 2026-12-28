package io.github.mohammadm01.ismtimetables.scheduler.domain;

import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.AssignmentSpec;
import java.util.ArrayList;
import java.util.List;

/**
 * Pure deterministic converter normalizing active teaching assignments into aggregated
 * {@link LessonDemand} entries (separately for single-period and double-period blocks).
 * <p>
 * Preserves {@code required == locked + remaining} strictly, skips zero-period opt-outs,
 * never duplicates locked lessons as new demand, and never splits or merges doubles/singles.
 */
public final class LessonDemandNormalizer {

    private LessonDemandNormalizer() {
    }

    public static NormalizationResult normalize(IndexedSchedulingProblem indexed) {
        List<LessonDemand> demands = new ArrayList<>();
        int totalRequiredPeriods = 0;
        int totalLockedPeriods = 0;
        int totalRemainingPeriods = 0;
        int requiredSingles = 0;
        int requiredDoubles = 0;
        int lockedSingles = 0;
        int lockedDoubles = 0;
        int remainingSingles = 0;
        int remainingDoubles = 0;

        for (int a = 0; a < indexed.numAssignments(); a++) {
            AssignmentSpec as = indexed.assignment(a);
            if (as.requiredWeeklyPeriods() == 0) {
                if (as.lockedPeriods() > 0) {
                    throw new IllegalArgumentException(
                            "Zero-period opt-out assignment " + as.assignmentId() + " cannot hold locked lessons.");
                }
                continue;
            }
            if (as.requiredSingles() > 0 || as.lockedSingles() > 0 || as.remainingSingles() > 0) {
                LessonDemand d1 = new LessonDemand(
                        demands.size(), a, as.assignmentId(),
                        indexed.assignmentClassIndex(a),
                        indexed.assignmentSubjectIndex(a),
                        indexed.assignmentTeacherIndex(a),
                        1, as.requiredSingles(), as.lockedSingles(), as.remainingSingles()
                );
                demands.add(d1);
                requiredSingles += d1.requiredCount();
                lockedSingles += d1.lockedCount();
                remainingSingles += d1.remainingCount();
                totalRequiredPeriods += d1.requiredPeriods();
                totalLockedPeriods += d1.lockedPeriods();
                totalRemainingPeriods += d1.remainingPeriods();
            }
            if (as.requiredDoubles() > 0 || as.lockedDoubles() > 0 || as.remainingDoubles() > 0) {
                LessonDemand d2 = new LessonDemand(
                        demands.size(), a, as.assignmentId(),
                        indexed.assignmentClassIndex(a),
                        indexed.assignmentSubjectIndex(a),
                        indexed.assignmentTeacherIndex(a),
                        2, as.requiredDoubles(), as.lockedDoubles(), as.remainingDoubles()
                );
                demands.add(d2);
                requiredDoubles += d2.requiredCount();
                lockedDoubles += d2.lockedCount();
                remainingDoubles += d2.remainingCount();
                totalRequiredPeriods += d2.requiredPeriods();
                totalLockedPeriods += d2.lockedPeriods();
                totalRemainingPeriods += d2.remainingPeriods();
            }
        }

        return new NormalizationResult(
                List.copyOf(demands),
                requiredSingles, requiredDoubles,
                lockedSingles, lockedDoubles,
                remainingSingles, remainingDoubles,
                totalRequiredPeriods, totalLockedPeriods, totalRemainingPeriods
        );
    }

    public record NormalizationResult(
            List<LessonDemand> demands,
            int requiredSingles,
            int requiredDoubles,
            int lockedSingles,
            int lockedDoubles,
            int remainingSingles,
            int remainingDoubles,
            int totalRequiredPeriods,
            int totalLockedPeriods,
            int totalRemainingPeriods
    ) {
    }
}
