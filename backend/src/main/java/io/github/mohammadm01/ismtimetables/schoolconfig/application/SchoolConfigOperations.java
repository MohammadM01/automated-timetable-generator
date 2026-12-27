package io.github.mohammadm01.ismtimetables.schoolconfig.application;

import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.ConfigCompletenessResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.SchoolProfileResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.SchoolSettingsResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.UpdateSchoolProfileRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.UpdateSchoolSettingsRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.VersionedResult;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import java.util.UUID;

/**
 * Public application boundary for school profile, scheduling settings, and onboarding readiness.
 */
public interface SchoolConfigOperations {

    VersionedResult<SchoolProfileResponse> getSchoolProfile(AuthorizedSchool school);

    VersionedResult<SchoolProfileResponse> updateSchoolProfile(
            AuthorizedSchool school,
            String ifMatch,
            UpdateSchoolProfileRequest request
    );

    VersionedResult<SchoolSettingsResponse> getSchoolSettings(AuthorizedSchool school);

    VersionedResult<SchoolSettingsResponse> updateSchoolSettings(
            AuthorizedSchool school,
            String ifMatch,
            UpdateSchoolSettingsRequest request
    );

    ConfigCompletenessResponse getConfigCompleteness(AuthorizedSchool school, UUID academicYearId);
}
