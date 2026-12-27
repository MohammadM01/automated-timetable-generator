package io.github.mohammadm01.ismtimetables.identity.persistence;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * JPA repository for global user accounts.
 */
public interface UserRepository extends JpaRepository<UserEntity, UUID> {

    Optional<UserEntity> findByEmail(String normalizedEmail);

    boolean existsByEmail(String normalizedEmail);
}
