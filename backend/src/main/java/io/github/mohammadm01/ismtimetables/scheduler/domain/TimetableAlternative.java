package io.github.mohammadm01.ismtimetables.scheduler.domain;

import java.util.List;
import java.util.Objects;

/**
 * Immutable, independently validated timetable alternative returned by multi-alternative generation.
 */
public record TimetableAlternative(
        String alternativeId,
        int rank,
        long seed,
        String canonicalHash,
        ScheduleValidationResult validation,
        Long qualityScore,
        TimetableQualityReport qualityReport,
        AlternativeDiversityMetrics diversity,
        long generationDurationNanos,
        SchedulingStatus solverStatus,
        boolean optimalProven,
        List<ScheduledLesson> lessons
) {
    public TimetableAlternative {
        Objects.requireNonNull(alternativeId, "alternativeId must not be null");
        Objects.requireNonNull(canonicalHash, "canonicalHash must not be null");
        Objects.requireNonNull(validation, "validation must not be null");
        Objects.requireNonNull(diversity, "diversity must not be null");
        Objects.requireNonNull(solverStatus, "solverStatus must not be null");
        lessons = List.copyOf(lessons);
    }
}
