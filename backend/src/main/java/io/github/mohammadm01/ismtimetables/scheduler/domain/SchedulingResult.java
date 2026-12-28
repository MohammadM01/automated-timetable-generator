package io.github.mohammadm01.ismtimetables.scheduler.domain;

import java.util.List;
import java.util.Objects;

/**
 * Immutable outcome of a scheduling engine invocation.
 */
public record SchedulingResult(
        SchedulingStatus status,
        List<ScheduledLesson> lessons,
        Long objectiveValue,
        SchedulingDiagnostics diagnostics,
        SchedulingMetrics metrics,
        TimetableQualityReport qualityReport
) {
    public SchedulingResult {
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(diagnostics, "diagnostics must not be null");
        Objects.requireNonNull(metrics, "metrics must not be null");
        lessons = lessons == null ? List.of() : List.copyOf(lessons);
    }

    public SchedulingResult(
            SchedulingStatus status,
            List<ScheduledLesson> lessons,
            Long objectiveValue,
            SchedulingDiagnostics diagnostics,
            SchedulingMetrics metrics
    ) {
        this(status, lessons, objectiveValue, diagnostics, metrics, null);
    }
}
