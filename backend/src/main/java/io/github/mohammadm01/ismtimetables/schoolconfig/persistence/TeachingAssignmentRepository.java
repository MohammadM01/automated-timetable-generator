package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface TeachingAssignmentRepository extends JpaRepository<TeachingAssignmentEntity, UUID> {

    List<TeachingAssignmentEntity> findBySchoolIdAndAcademicYearIdAndActiveTrue(UUID schoolId, UUID academicYearId);

    List<TeachingAssignmentEntity> findBySchoolIdAndAcademicYearIdAndTeacherIdAndActiveTrue(
            UUID schoolId,
            UUID academicYearId,
            UUID teacherId
    );

    Optional<TeachingAssignmentEntity> findBySchoolIdAndAcademicYearIdAndId(
            UUID schoolId,
            UUID academicYearId,
            UUID id
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT ta FROM TeachingAssignmentEntity ta "
            + "WHERE ta.schoolId = :schoolId AND ta.academicYearId = :yearId AND ta.id = :id")
    Optional<TeachingAssignmentEntity> findBySchoolIdAndAcademicYearIdAndIdForUpdate(
            @Param("schoolId") UUID schoolId,
            @Param("yearId") UUID yearId,
            @Param("id") UUID id
    );

    Optional<TeachingAssignmentEntity> findBySchoolIdAndAcademicYearIdAndClassSectionIdAndSubjectIdAndActiveTrue(
            UUID schoolId,
            UUID academicYearId,
            UUID classSectionId,
            UUID subjectId
    );

    boolean existsBySchoolIdAndTeacherIdAndActiveTrue(UUID schoolId, UUID teacherId);

    boolean existsBySchoolIdAndAcademicYearIdAndClassSectionIdAndActiveTrue(
            UUID schoolId,
            UUID academicYearId,
            UUID classSectionId
    );

    boolean existsBySchoolIdAndSubjectIdAndActiveTrue(UUID schoolId, UUID subjectId);
}
