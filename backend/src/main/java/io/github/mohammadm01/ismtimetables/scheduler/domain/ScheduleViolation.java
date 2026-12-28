package io.github.mohammadm01.ismtimetables.scheduler.domain;

import java.util.Objects;
import java.util.UUID;

/**
 * Structured, immutable finding produced by {@link IndependentScheduleValidator}.
 * Carries stable machine-readable codes, severity, entity/slot references, and safe
 * human-readable explanations (zero database internals or sensitive data).
 */
public record ScheduleViolation(
        String code,
        ValidationSeverity severity,
        String constraintId,
        UUID assignmentId,
        UUID teacherId,
        UUID classSectionId,
        UUID subjectId,
        UUID dayId,
        Integer dayOfWeek,
        UUID slotId,
        Integer sequenceNo,
        String message
) {
    public ScheduleViolation {
        Objects.requireNonNull(code, "code must not be null");
        Objects.requireNonNull(severity, "severity must not be null");
        Objects.requireNonNull(constraintId, "constraintId must not be null");
        Objects.requireNonNull(message, "message must not be null");
    }

    public boolean isHardError() {
        return severity == ValidationSeverity.ERROR;
    }
}
