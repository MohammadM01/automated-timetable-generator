package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface SchoolRepository extends JpaRepository<SchoolEntity, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM SchoolEntity s WHERE s.id = :schoolId")
    Optional<SchoolEntity> findByIdForUpdate(@Param("schoolId") UUID schoolId);
}
