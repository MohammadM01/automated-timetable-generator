package io.github.mohammadm01.ismtimetables.audit.application;

import io.github.mohammadm01.ismtimetables.audit.persistence.AuditEventEntity;
import io.github.mohammadm01.ismtimetables.audit.persistence.AuditEventRepository;
import io.github.mohammadm01.ismtimetables.config.CorrelationIdFilter;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Append-only audit recording service.
 * <ul>
 *   <li>{@link #record(AuditCommand)} participates in the caller's transaction so
 *       transactional business events (e.g., school registration) roll back atomically on failure.</li>
 *   <li>{@link #recordIndependent(AuditCommand)} runs in {@code REQUIRES_NEW} so failed logins,
 *       authorization denials, and cross-tenant probes persist even when the request fails.</li>
 * </ul>
 */
@Service
public class AuditService {

    private final AuditEventRepository auditEventRepository;
    private final Clock clock;

    public AuditService(AuditEventRepository auditEventRepository, Clock clock) {
        this.auditEventRepository = auditEventRepository;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(AuditCommand command) {
        persist(command);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordIndependent(AuditCommand command) {
        persist(command);
    }

    private void persist(AuditCommand command) {
        String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
        if (correlationId == null || correlationId.isBlank()) {
            correlationId = UUID.randomUUID().toString();
        }
        AuditEventEntity entity = new AuditEventEntity(
                command.schoolId(),
                command.actorUserId(),
                command.action(),
                command.entityType(),
                command.entityId(),
                correlationId,
                command.outcome(),
                command.safeMetadata(),
                Instant.now(clock)
        );
        auditEventRepository.save(entity);
    }
}
