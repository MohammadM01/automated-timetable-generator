package io.github.mohammadm01.ismtimetables.schoolconfig.domain;

import java.util.List;

/**
 * Pure domain definition of active V1.0 soft constraint weights (CON-S01..S07, CON-S09).
 * <p>
 * Hard constraints (CON-H01, H02, H04–H19) are immutable system invariants and can never
 * be weakened or disabled through a rule profile.
 * Deferred soft constraints: CON-S08 (minimal change / FR-050), CON-S10 (room utilization).
 */
public final class SchedulingRulesPolicy {

    public static final int MIN_WEIGHT = 0;
    public static final int MAX_WEIGHT = 1000;
    public static final String DEFAULT_PROFILE_NAME = "Balanced Default";

    public static final SoftWeights DEFAULT_WEIGHTS = new SoftWeights(
            10, // CON-S01: Balanced daily workload
            15, // CON-S02: Minimize teacher gaps
            10, // CON-S03: Subject distribution across days
            5,  // CON-S04: Preferred morning subjects
            5,  // CON-S05: Avoid difficult/restricted subjects late
            8,  // CON-S06: Preferred teacher periods
            5,  // CON-S07: Balanced free-period spread
            12  // CON-S09: Avoid repeated unrequested adjacent singles
    );

    public static final List<String> IMMUTABLE_HARD_CONSTRAINTS = List.of(
            "CON-H01", "CON-H02", "CON-H04", "CON-H05", "CON-H06", "CON-H07",
            "CON-H08", "CON-H09", "CON-H10", "CON-H11", "CON-H12", "CON-H13",
            "CON-H14", "CON-H15", "CON-H16", "CON-H17", "CON-H18", "CON-H19"
    );

    private SchedulingRulesPolicy() {
    }

    public static void validateWeights(SoftWeights w) {
        checkRange("balancedDailyLoad", w.balancedDailyLoad());
        checkRange("minimizeTeacherGaps", w.minimizeTeacherGaps());
        checkRange("subjectDistribution", w.subjectDistribution());
        checkRange("preferredMorningSubjects", w.preferredMorningSubjects());
        checkRange("avoidLateSubjects", w.avoidLateSubjects());
        checkRange("preferredTeacherPeriods", w.preferredTeacherPeriods());
        checkRange("balancedFreeSpread", w.balancedFreeSpread());
        checkRange("avoidAdjacentSingles", w.avoidAdjacentSingles());
        // Overflow safety check: sum * 1_000_000 worst-case term count stays well within signed 64-bit long
        long sum = (long) w.balancedDailyLoad() + w.minimizeTeacherGaps() + w.subjectDistribution()
                + w.preferredMorningSubjects() + w.avoidLateSubjects() + w.preferredTeacherPeriods()
                + w.balancedFreeSpread() + w.avoidAdjacentSingles();
        if (sum > 8L * MAX_WEIGHT) {
            throw new IllegalArgumentException("Combined soft constraint weights exceed safe bound.");
        }
    }

    private static void checkRange(String field, int value) {
        if (value < MIN_WEIGHT || value > MAX_WEIGHT) {
            throw new IllegalArgumentException(
                    field + " weight (" + value + ") must be between " + MIN_WEIGHT + " and " + MAX_WEIGHT + ".");
        }
    }

    public record SoftWeights(
            int balancedDailyLoad,
            int minimizeTeacherGaps,
            int subjectDistribution,
            int preferredMorningSubjects,
            int avoidLateSubjects,
            int preferredTeacherPeriods,
            int balancedFreeSpread,
            int avoidAdjacentSingles
    ) {
    }
}
