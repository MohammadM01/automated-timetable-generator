package io.github.mohammadm01.ismtimetables.schoolconfig.application;

import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.VersionedResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.BulkRestoreWorkloadDefaultsApplyResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.BulkRestoreWorkloadDefaultsPreviewResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.BulkRestoreWorkloadDefaultsRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.CreateTeacherRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.PrincipalProfileResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.ReplaceTeacherAvailabilityRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.TeacherAvailabilityResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.TeacherPageResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.TeacherResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.TeacherWorkloadSummaryResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.UpdateTeacherRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.UpsertPrincipalProfileRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.UpsertWorkloadPolicyRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.WorkloadPolicyResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.EmploymentType;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import java.util.UUID;

/**
 * Public application boundaries for Teacher CRUD, Workload Policies,
 * Availability, Capacity Summaries, and Principal Teaching Profile.
 */
public final class TeacherOperations {

    private TeacherOperations() {
    }

    public interface Directory {
        TeacherPageResponse listTeachers(
                AuthorizedSchool school,
                String search,
                Boolean active,
                EmploymentType employmentType,
                Boolean principalProfile,
                int page,
                int size,
                String sort
        );

        VersionedResult<TeacherResponse> createTeacher(AuthorizedSchool school, CreateTeacherRequest request);

        VersionedResult<TeacherResponse> getTeacher(AuthorizedSchool school, UUID teacherId);

        VersionedResult<TeacherResponse> updateTeacher(
                AuthorizedSchool school,
                UUID teacherId,
                String ifMatch,
                UpdateTeacherRequest request
        );
    }

    public interface Workload {
        VersionedResult<WorkloadPolicyResponse> getWorkloadPolicy(
                AuthorizedSchool school,
                UUID yearId,
                UUID teacherId
        );

        VersionedResult<WorkloadPolicyResponse> upsertWorkloadPolicy(
                AuthorizedSchool school,
                UUID yearId,
                UUID teacherId,
                String ifMatch,
                UpsertWorkloadPolicyRequest request
        );

        TeacherWorkloadSummaryResponse getWorkloadSummary(
                AuthorizedSchool school,
                UUID yearId,
                UUID teacherId
        );

        BulkRestoreWorkloadDefaultsPreviewResponse previewBulkRestoreWorkloadDefaults(
                AuthorizedSchool school,
                UUID yearId,
                BulkRestoreWorkloadDefaultsRequest request
        );

        BulkRestoreWorkloadDefaultsApplyResponse applyBulkRestoreWorkloadDefaults(
                AuthorizedSchool school,
                UUID yearId,
                BulkRestoreWorkloadDefaultsRequest request
        );
    }

    public interface Availability {
        VersionedResult<TeacherAvailabilityResponse> getAvailability(
                AuthorizedSchool school,
                UUID yearId,
                UUID teacherId
        );

        VersionedResult<TeacherAvailabilityResponse> replaceAvailability(
                AuthorizedSchool school,
                UUID yearId,
                UUID teacherId,
                String ifMatch,
                ReplaceTeacherAvailabilityRequest request
        );
    }

    public interface PrincipalProfile {
        PrincipalProfileResponse getPrincipalProfile(AuthorizedSchool school, UUID yearId);

        PrincipalProfileResponse upsertPrincipalProfile(
                AuthorizedSchool school,
                UUID yearId,
                UpsertPrincipalProfileRequest request
        );
    }
}
