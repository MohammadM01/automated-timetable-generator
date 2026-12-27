package io.github.mohammadm01.ismtimetables.audit.application;

import io.github.mohammadm01.ismtimetables.audit.domain.AuditOutcome;
import java.util.Map;
import java.util.UUID;

/**
 * Safe, minimal audit event payload.
 * Must NEVER contain passwords, hashes, raw session IDs, CSRF tokens, or request bodies.
 */
public record AuditCommand(
        UUID schoolId,
        UUID actorUserId,
        String action,
        String entityType,
        UUID entityId,
        AuditOutcome outcome,
        Map<String, Object> safeMetadata
) {
    public AuditCommand {
        safeMetadata = safeMetadata == null ? Map.of() : Map.copyOf(safeMetadata);
    }
}
