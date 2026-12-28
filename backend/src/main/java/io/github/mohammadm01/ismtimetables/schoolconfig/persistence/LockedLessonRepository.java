package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface LockedLessonRepository extends JpaRepository<LockedLessonEntity, UUID> {

    List<LockedLessonEntity> findBySchoolIdAndAcademicYearId(UUID schoolId, UUID academicYearId);

    List<LockedLessonEntity> findBySchoolIdAndAcademicYearIdAndTeachingAssignmentId(
            UUID schoolId,
            UUID academicYearId,
            UUID teachingAssignmentId
    );

    Optional<LockedLessonEntity> findBySchoolIdAndAcademicYearIdAndId(
            UUID schoolId,
            UUID academicYearId,
            UUID id
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT l FROM LockedLessonEntity l "
            + "WHERE l.schoolId = :schoolId AND l.academicYearId = :yearId AND l.id = :id")
    Optional<LockedLessonEntity> findBySchoolIdAndAcademicYearIdAndIdForUpdate(
            @Param("schoolId") UUID schoolId,
            @Param("yearId") UUID yearId,
            @Param("id") UUID id
    );

    boolean existsBySchoolIdAndAcademicYearIdAndTeachingAssignmentId(
            UUID schoolId,
            UUID academicYearId,
            UUID teachingAssignmentId
    );
}
