package io.github.mohammadm01.ismtimetables.scheduler.domain;

/**
 * Authoritative active V1.0 soft scheduling constraints.
 * <p>
 * Deferred outside V1.0 (intentionally omitted from this active enum):
 * {@code CON-S08} (minimal change on regeneration / FR-050) and
 * {@code CON-S10} (balanced room utilization / V1.2 rooms).
 */
public enum SoftConstraintId {
    CON_S01("CON-S01", "Balanced daily workload"),
    CON_S02("CON-S02", "Minimize teacher internal idle gaps"),
    CON_S03("CON-S03", "Subject distribution across days"),
    CON_S04("CON-S04", "Preferred morning / subject slot placement"),
    CON_S05("CON-S05", "Avoid restricted / late subject slots"),
    CON_S06("CON-S06", "Preferred teacher periods & weekly target"),
    CON_S07("CON-S07", "Balanced free-period spread"),
    CON_S09("CON-S09", "Avoid back-to-back unrequested single repeats");

    private final String code;
    private final String label;

    SoftConstraintId(String code, String label) {
        this.code = code;
        this.label = label;
    }

    public String code() {
        return code;
    }

    public String label() {
        return label;
    }

    public int weightFrom(SchedulingProblem.SoftRuleWeights weights) {
        return switch (this) {
            case CON_S01 -> weights.balancedDailyLoad();
            case CON_S02 -> weights.minimizeTeacherGaps();
            case CON_S03 -> weights.subjectDistribution();
            case CON_S04 -> weights.preferredMorningSubjects();
            case CON_S05 -> weights.avoidLateSubjects();
            case CON_S06 -> weights.preferredTeacherPeriods();
            case CON_S07 -> weights.balancedFreeSpread();
            case CON_S09 -> weights.avoidAdjacentSingles();
        };
    }
}
