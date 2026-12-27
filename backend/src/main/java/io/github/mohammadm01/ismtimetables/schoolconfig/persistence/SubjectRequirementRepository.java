package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import io.github.mohammadm01.ismtimetables.schoolconfig.domain.RequirementScope;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface SubjectRequirementRepository extends JpaRepository<SubjectRequirementEntity, UUID> {

    List<SubjectRequirementEntity> findBySchoolIdAndAcademicYearId(UUID schoolId, UUID academicYearId);

    List<SubjectRequirementEntity> findBySchoolIdAndAcademicYearIdAndStandardId(
            UUID schoolId,
            UUID academicYearId,
            UUID standardId
    );

    Optional<SubjectRequirementEntity> findBySchoolIdAndAcademicYearIdAndScopeTypeAndStandardIdAndSubjectId(
            UUID schoolId,
            UUID academicYearId,
            RequirementScope scopeType,
            UUID standardId,
            UUID subjectId
    );

    Optional<SubjectRequirementEntity> findBySchoolIdAndAcademicYearIdAndScopeTypeAndClassSectionIdAndSubjectId(
            UUID schoolId,
            UUID academicYearId,
            RequirementScope scopeType,
            UUID classSectionId,
            UUID subjectId
    );

    boolean existsBySchoolIdAndSubjectIdAndActiveTrue(UUID schoolId, UUID subjectId);
}
