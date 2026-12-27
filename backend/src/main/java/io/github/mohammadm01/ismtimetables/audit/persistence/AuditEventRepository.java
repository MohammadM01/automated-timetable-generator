package io.github.mohammadm01.ismtimetables.audit.persistence;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Spring Data repository for append-only audit events.
 * Keep access strictly inside the audit module.
 */
public interface AuditEventRepository extends JpaRepository<AuditEventEntity, UUID> {
}
