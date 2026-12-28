package io.github.mohammadm01.ismtimetables.schoolconfig.application;

import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.ClassCurriculumResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.CreateSubjectRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.EffectiveSubjectRequirementListResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.EffectiveSubjectRequirementResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.ReplaceTeacherEligibilitiesRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.SubjectPageResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.SubjectResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.TeacherEligibilitiesResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.UpdateSubjectRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.UpsertSubjectRequirementRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.VersionedResult;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import java.util.UUID;

/**
 * Public application facades for Phase 13 Curriculum, Overrides, and Teacher Eligibilities.
 */
public interface CurriculumOperations {

    interface Subjects {
        SubjectPageResponse listSubjects(
                AuthorizedSchool auth,
                Boolean active,
                String search,
                int page,
                int size,
                String sort
        );

        VersionedResult<SubjectResponse> getSubject(AuthorizedSchool auth, UUID subjectId);

        VersionedResult<SubjectResponse> createSubject(AuthorizedSchool auth, CreateSubjectRequest request);

        VersionedResult<SubjectResponse> updateSubject(
                AuthorizedSchool auth,
                UUID subjectId,
                String ifMatch,
                UpdateSubjectRequest request
        );
    }

    interface Requirements {
        EffectiveSubjectRequirementListResponse listEffectiveRequirements(
                AuthorizedSchool auth,
                UUID yearId,
                UUID standardId,
                UUID classSectionId,
                boolean includeInherited
        );

        VersionedResult<ClassCurriculumResponse> getClassCurriculum(
                AuthorizedSchool auth,
                UUID yearId,
                UUID classSectionId
        );

        VersionedResult<EffectiveSubjectRequirementResponse> getStandardRequirement(
                AuthorizedSchool auth,
                UUID yearId,
                UUID standardId,
                UUID subjectId
        );

        VersionedResult<EffectiveSubjectRequirementResponse> getDivisionOverride(
                AuthorizedSchool auth,
                UUID yearId,
                UUID classSectionId,
                UUID subjectId
        );

        VersionedResult<EffectiveSubjectRequirementResponse> upsertStandardRequirement(
                AuthorizedSchool auth,
                UUID yearId,
                UUID standardId,
                UUID subjectId,
                String ifMatch,
                String ifNoneMatch,
                UpsertSubjectRequirementRequest request
        );

        void deactivateStandardRequirement(
                AuthorizedSchool auth,
                UUID yearId,
                UUID standardId,
                UUID subjectId,
                String ifMatch
        );

        VersionedResult<EffectiveSubjectRequirementResponse> upsertDivisionOverride(
                AuthorizedSchool auth,
                UUID yearId,
                UUID classSectionId,
                UUID subjectId,
                String ifMatch,
                String ifNoneMatch,
                UpsertSubjectRequirementRequest request
        );

        void deleteDivisionOverride(
                AuthorizedSchool auth,
                UUID yearId,
                UUID classSectionId,
                UUID subjectId,
                String ifMatch
        );
    }

    interface TeacherEligibilities {
        VersionedResult<TeacherEligibilitiesResponse> getEligibilities(
                AuthorizedSchool auth,
                UUID teacherId
        );

        VersionedResult<TeacherEligibilitiesResponse> replaceEligibilities(
                AuthorizedSchool auth,
                UUID teacherId,
                String ifMatch,
                ReplaceTeacherEligibilitiesRequest request
        );
    }
}
