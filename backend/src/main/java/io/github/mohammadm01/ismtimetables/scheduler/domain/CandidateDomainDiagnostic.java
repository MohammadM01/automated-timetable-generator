package io.github.mohammadm01.ismtimetables.scheduler.domain;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Structured, sanitized diagnostic record for pre-model validation and solver outcomes.
 * Never carries stack traces, SQL, or filesystem paths.
 */
public record CandidateDomainDiagnostic(
        String code,
        String constraintId,
        UUID assignmentId,
        UUID classSectionId,
        UUID subjectId,
        UUID teacherId,
        List<UUID> slotIds,
        boolean blocking,
        String message
) {
    public CandidateDomainDiagnostic {
        Objects.requireNonNull(code, "code must not be null");
        Objects.requireNonNull(message, "message must not be null");
        slotIds = slotIds == null ? List.of() : List.copyOf(slotIds);
    }
}
