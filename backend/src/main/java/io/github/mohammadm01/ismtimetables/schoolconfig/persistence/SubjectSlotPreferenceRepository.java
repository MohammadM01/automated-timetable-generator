package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import io.github.mohammadm01.ismtimetables.schoolconfig.domain.RequirementScope;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface SubjectSlotPreferenceRepository extends JpaRepository<SubjectSlotPreferenceEntity, UUID> {

    List<SubjectSlotPreferenceEntity> findBySchoolIdAndAcademicYearId(UUID schoolId, UUID academicYearId);

    List<SubjectSlotPreferenceEntity> findBySchoolIdAndAcademicYearIdAndScopeTypeAndStandardIdAndSubjectId(
            UUID schoolId,
            UUID academicYearId,
            RequirementScope scopeType,
            UUID standardId,
            UUID subjectId
    );

    List<SubjectSlotPreferenceEntity> findBySchoolIdAndAcademicYearIdAndScopeTypeAndClassSectionIdAndSubjectId(
            UUID schoolId,
            UUID academicYearId,
            RequirementScope scopeType,
            UUID classSectionId,
            UUID subjectId
    );

    boolean existsBySchoolIdAndAcademicYearIdAndTimeSlotIdIn(
            UUID schoolId,
            UUID academicYearId,
            Collection<UUID> timeSlotIds
    );
}
