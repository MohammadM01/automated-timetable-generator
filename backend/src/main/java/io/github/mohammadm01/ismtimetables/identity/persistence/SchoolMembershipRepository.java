package io.github.mohammadm01.ismtimetables.identity.persistence;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * JPA repository for authoritative school membership records.
 */
public interface SchoolMembershipRepository extends JpaRepository<SchoolMembershipEntity, UUID> {

    List<SchoolMembershipEntity> findByUserIdAndActiveTrueOrderByCreatedAtAscIdAsc(UUID userId);

    List<SchoolMembershipEntity> findByUserIdOrderByCreatedAtDescIdDesc(UUID userId);
}
