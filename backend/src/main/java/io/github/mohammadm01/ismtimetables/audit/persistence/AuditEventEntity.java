package io.github.mohammadm01.ismtimetables.audit.persistence;

import io.github.mohammadm01.ismtimetables.audit.domain.AuditOutcome;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UuidGenerator;
import org.hibernate.type.SqlTypes;

/**
 * Append-only audit event entity.
 * Database grants restrict the runtime role to SELECT and INSERT only (no UPDATE/DELETE).
 */
@Entity
@Table(name = "audit_events")
public class AuditEventEntity {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "school_id", updatable = false)
    private UUID schoolId;

    @Column(name = "actor_user_id", updatable = false)
    private UUID actorUserId;

    @Column(name = "action", nullable = false, length = 64, updatable = false)
    private String action;

    @Column(name = "entity_type", nullable = false, length = 48, updatable = false)
    private String entityType;

    @Column(name = "entity_id", updatable = false)
    private UUID entityId;

    @Column(name = "correlation_id", nullable = false, length = 64, updatable = false)
    private String correlationId;

    @Enumerated(EnumType.STRING)
    @Column(name = "outcome", nullable = false, length = 20, updatable = false)
    private AuditOutcome outcome;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "safe_metadata_jsonb", nullable = false, columnDefinition = "jsonb", updatable = false)
    private Map<String, Object> safeMetadata;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    protected AuditEventEntity() {
        // JPA
    }

    public AuditEventEntity(
            UUID schoolId,
            UUID actorUserId,
            String action,
            String entityType,
            UUID entityId,
            String correlationId,
            AuditOutcome outcome,
            Map<String, Object> safeMetadata,
            Instant occurredAt
    ) {
        this.schoolId = schoolId;
        this.actorUserId = actorUserId;
        this.action = action;
        this.entityType = entityType;
        this.entityId = entityId;
        this.correlationId = correlationId;
        this.outcome = outcome;
        this.safeMetadata = safeMetadata == null ? Map.of() : Map.copyOf(safeMetadata);
        this.occurredAt = occurredAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getSchoolId() {
        return schoolId;
    }

    public String getAction() {
        return action;
    }

    public AuditOutcome getOutcome() {
        return outcome;
    }
}
