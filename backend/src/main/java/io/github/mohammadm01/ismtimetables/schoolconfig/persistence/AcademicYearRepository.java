package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface AcademicYearRepository extends JpaRepository<AcademicYearEntity, UUID> {

    List<AcademicYearEntity> findBySchoolIdOrderByStartDateDescLabelAsc(UUID schoolId);

    Optional<AcademicYearEntity> findBySchoolIdAndId(UUID schoolId, UUID id);

    Optional<AcademicYearEntity> findBySchoolIdAndActiveTrue(UUID schoolId);

    boolean existsBySchoolIdAndLabel(UUID schoolId, String label);

    boolean existsBySchoolIdAndLabelAndIdNot(UUID schoolId, String label, UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT y FROM AcademicYearEntity y WHERE y.schoolId = :schoolId AND y.id = :yearId")
    Optional<AcademicYearEntity> findBySchoolIdAndIdForUpdate(
            @Param("schoolId") UUID schoolId,
            @Param("yearId") UUID yearId
    );
}
