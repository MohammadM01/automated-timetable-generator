package io.github.mohammadm01.ismtimetables.scheduler.domain;

/**
 * Diversity measurement of a single timetable alternative relative to the other returned
 * alternatives (excluding immutable locked placements).
 */
public record AlternativeDiversityMetrics(
        int mutableLessonCount,
        int minChangedPlacements,
        double minDiversityPercent,
        double avgDiversityPercent
) {
    public static AlternativeDiversityMetrics single(int mutableLessonCount) {
        return new AlternativeDiversityMetrics(mutableLessonCount, 0, 0.0, 0.0);
    }
}
