package io.github.mohammadm01.ismtimetables.scheduler.domain;

import java.util.List;
import java.util.Objects;

/**
 * Sanitized diagnostic summary returned alongside every {@link SchedulingResult}.
 */
public record SchedulingDiagnostics(
        String summary,
        SolverNativeStatus nativeStatus,
        boolean deadlineExhausted,
        boolean cancelled,
        List<CandidateDomainDiagnostic> issues
) {
    public SchedulingDiagnostics {
        Objects.requireNonNull(summary, "summary must not be null");
        issues = issues == null ? List.of() : List.copyOf(issues);
    }
}
