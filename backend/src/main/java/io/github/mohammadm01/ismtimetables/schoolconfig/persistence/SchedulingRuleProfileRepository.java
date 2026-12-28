package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface SchedulingRuleProfileRepository extends JpaRepository<SchedulingRuleProfileEntity, UUID> {

    List<SchedulingRuleProfileEntity> findBySchoolIdAndAcademicYearIdOrderByIsDefaultDescNameAscIdAsc(
            UUID schoolId,
            UUID academicYearId
    );

    Optional<SchedulingRuleProfileEntity> findBySchoolIdAndAcademicYearIdAndIsDefaultTrue(
            UUID schoolId,
            UUID academicYearId
    );

    Optional<SchedulingRuleProfileEntity> findBySchoolIdAndAcademicYearIdAndId(
            UUID schoolId,
            UUID academicYearId,
            UUID id
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM SchedulingRuleProfileEntity p "
            + "WHERE p.schoolId = :schoolId AND p.academicYearId = :yearId AND p.id = :id")
    Optional<SchedulingRuleProfileEntity> findBySchoolIdAndAcademicYearIdAndIdForUpdate(
            @Param("schoolId") UUID schoolId,
            @Param("yearId") UUID yearId,
            @Param("id") UUID id
    );
}
