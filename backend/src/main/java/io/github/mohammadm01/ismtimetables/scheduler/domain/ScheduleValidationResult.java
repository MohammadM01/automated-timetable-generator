package io.github.mohammadm01.ismtimetables.scheduler.domain;

import io.github.mohammadm01.ismtimetables.scheduler.domain.IndependentPenaltyEvaluator.PenaltyEvaluation;
import java.util.List;
import java.util.Objects;

/**
 * Deterministic result of independently validating a timetable against an immutable
 * {@link SchedulingProblem} snapshot.
 */
public record ScheduleValidationResult(
        boolean valid,
        int hardViolationCount,
        int warningCount,
        List<ScheduleViolation> violations,
        Long qualityScore,
        PenaltyEvaluation penaltyEvaluation,
        int totalLessonsChecked,
        int totalPeriodsChecked
) {
    public ScheduleValidationResult {
        Objects.requireNonNull(violations, "violations must not be null");
        violations = List.copyOf(violations);
    }

    public boolean hasCode(String code) {
        for (ScheduleViolation v : violations) {
            if (v.code().equals(code)) return true;
        }
        return false;
    }
}
