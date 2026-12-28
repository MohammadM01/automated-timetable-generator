package io.github.mohammadm01.ismtimetables.scheduler.domain;

import java.util.List;
import java.util.Objects;

/**
 * Immutable outcome of generating 1–5 distinct, independently validated timetable alternatives
 * under ONE shared monotonic execution deadline and cancellation token.
 */
public record MultiAlternativeResult(
        SchedulingStatus overallStatus,
        int requestedAlternatives,
        int returnedAlternatives,
        List<TimetableAlternative> alternatives,
        int duplicatesRejected,
        int invalidCandidatesRejected,
        long timeToFirstFeasibleNanos,
        long totalDurationNanos,
        double avgPairwiseDiversityPercent,
        double minPairwiseDiversityPercent,
        String incompleteReason,
        boolean cancelled,
        boolean timedOut
) {
    public MultiAlternativeResult {
        Objects.requireNonNull(overallStatus, "overallStatus must not be null");
        alternatives = List.copyOf(alternatives);
    }
}
