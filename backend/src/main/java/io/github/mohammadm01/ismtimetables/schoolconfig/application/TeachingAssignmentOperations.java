package io.github.mohammadm01.ismtimetables.schoolconfig.application;

import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.VersionedResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeachingAssignmentDtos.ApplyAutoAssignRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeachingAssignmentDtos.ApplyAutoAssignResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeachingAssignmentDtos.AssignmentCoverageResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeachingAssignmentDtos.AutoAssignPreviewResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeachingAssignmentDtos.CreateTeachingAssignmentRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeachingAssignmentDtos.EligibleTeacherCandidateListResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeachingAssignmentDtos.TeacherWorkloadDetailResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeachingAssignmentDtos.TeachingAssignmentPageResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeachingAssignmentDtos.TeachingAssignmentResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeachingAssignmentDtos.UpdateTeachingAssignmentRequest;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import java.util.UUID;

/**
 * Public application facade for Phase 14 Teaching Assignments, Workload Reconciliation,
 * Curriculum Coverage, and Advisory Teacher Candidate Lookup.
 */
public interface TeachingAssignmentOperations {

    TeachingAssignmentPageResponse listAssignments(
            AuthorizedSchool auth,
            UUID yearId,
            UUID classSectionId,
            UUID standardId,
            UUID teacherId,
            UUID subjectId,
            int page,
            int size,
            String sort
    );

    VersionedResult<TeachingAssignmentResponse> getAssignment(
            AuthorizedSchool auth,
            UUID yearId,
            UUID assignmentId
    );

    VersionedResult<TeachingAssignmentResponse> createAssignment(
            AuthorizedSchool auth,
            UUID yearId,
            CreateTeachingAssignmentRequest request
    );

    VersionedResult<TeachingAssignmentResponse> reassignAssignment(
            AuthorizedSchool auth,
            UUID yearId,
            UUID assignmentId,
            String ifMatch,
            UpdateTeachingAssignmentRequest request
    );

    void deleteAssignment(
            AuthorizedSchool auth,
            UUID yearId,
            UUID assignmentId,
            String ifMatch
    );

    AssignmentCoverageResponse getCoverage(AuthorizedSchool auth, UUID yearId);

    EligibleTeacherCandidateListResponse getCandidates(
            AuthorizedSchool auth,
            UUID yearId,
            UUID classSectionId,
            UUID subjectId
    );

    TeacherWorkloadDetailResponse getTeacherWorkloadDetail(
            AuthorizedSchool auth,
            UUID yearId,
            UUID teacherId
    );

    AutoAssignPreviewResponse previewAutoAssign(AuthorizedSchool auth, UUID yearId);

    ApplyAutoAssignResponse applyAutoAssign(
            AuthorizedSchool auth,
            UUID yearId,
            ApplyAutoAssignRequest request
    );
}
