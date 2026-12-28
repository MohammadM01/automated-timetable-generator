package io.github.mohammadm01.ismtimetables.schoolconfig.application;

import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchedulingConfigDtos.CreateLockedLessonRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchedulingConfigDtos.CreateRuleProfileRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchedulingConfigDtos.LockedLessonListResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchedulingConfigDtos.LockedLessonResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchedulingConfigDtos.MoveLockedLessonRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchedulingConfigDtos.ReplaceSubjectSlotPrefsRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchedulingConfigDtos.RuleProfileListResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchedulingConfigDtos.RuleProfileResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchedulingConfigDtos.SubjectSlotPrefsResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchedulingConfigDtos.UpdateRuleProfileRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.VersionedResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingDisplayMetadata;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingInputSnapshot;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import java.util.UUID;

/**
 * Public application facades for Phase 14.1 Scheduling Rule Profiles,
 * Subject Slot Preferences (FR-028), Pre-Placed Locked Lessons (CON-H17),
 * and Solver-Independent Scheduling Input Snapshots.
 */
public interface SchedulingConfigOperations {

    interface RuleProfiles {
        RuleProfileListResponse listProfiles(AuthorizedSchool auth, UUID yearId);

        VersionedResult<RuleProfileResponse> getEffectiveProfile(AuthorizedSchool auth, UUID yearId);

        VersionedResult<RuleProfileResponse> createProfile(
                AuthorizedSchool auth,
                UUID yearId,
                CreateRuleProfileRequest request
        );

        VersionedResult<RuleProfileResponse> updateProfile(
                AuthorizedSchool auth,
                UUID yearId,
                UUID profileId,
                String ifMatch,
                UpdateRuleProfileRequest request
        );

        VersionedResult<RuleProfileResponse> resetDefaults(
                AuthorizedSchool auth,
                UUID yearId,
                UUID profileId,
                String ifMatch
        );

        VersionedResult<RuleProfileResponse> activateProfile(
                AuthorizedSchool auth,
                UUID yearId,
                UUID profileId,
                String ifMatch
        );
    }

    interface SubjectPreferences {
        VersionedResult<SubjectSlotPrefsResponse> getStandardPrefs(
                AuthorizedSchool auth,
                UUID yearId,
                UUID standardId,
                UUID subjectId
        );

        VersionedResult<SubjectSlotPrefsResponse> replaceStandardPrefs(
                AuthorizedSchool auth,
                UUID yearId,
                UUID standardId,
                UUID subjectId,
                String ifMatch,
                ReplaceSubjectSlotPrefsRequest request
        );

        void clearStandardPrefs(
                AuthorizedSchool auth,
                UUID yearId,
                UUID standardId,
                UUID subjectId,
                String ifMatch
        );

        VersionedResult<SubjectSlotPrefsResponse> getClassPrefs(
                AuthorizedSchool auth,
                UUID yearId,
                UUID classSectionId,
                UUID subjectId
        );

        VersionedResult<SubjectSlotPrefsResponse> replaceClassPrefs(
                AuthorizedSchool auth,
                UUID yearId,
                UUID classSectionId,
                UUID subjectId,
                String ifMatch,
                ReplaceSubjectSlotPrefsRequest request
        );

        void clearClassPrefs(
                AuthorizedSchool auth,
                UUID yearId,
                UUID classSectionId,
                UUID subjectId,
                String ifMatch
        );
    }

    interface LockedLessons {
        LockedLessonListResponse listLocks(
                AuthorizedSchool auth,
                UUID yearId,
                UUID classSectionId,
                UUID teacherId,
                UUID subjectId,
                Integer dayOfWeek
        );

        VersionedResult<LockedLessonResponse> getLock(
                AuthorizedSchool auth,
                UUID yearId,
                UUID lockId
        );

        VersionedResult<LockedLessonResponse> createLock(
                AuthorizedSchool auth,
                UUID yearId,
                CreateLockedLessonRequest request
        );

        VersionedResult<LockedLessonResponse> moveLock(
                AuthorizedSchool auth,
                UUID yearId,
                UUID lockId,
                String ifMatch,
                MoveLockedLessonRequest request
        );

        void deleteLock(
                AuthorizedSchool auth,
                UUID yearId,
                UUID lockId,
                String ifMatch
        );
    }

    interface SchedulingInputs {
        SchedulingInputSnapshot buildPreviewSnapshot(AuthorizedSchool auth, UUID yearId);

        default SchedulingDisplayMetadata.SnapshotBundle buildSnapshotBundle(AuthorizedSchool auth, UUID yearId) {
            return new SchedulingDisplayMetadata.SnapshotBundle(buildPreviewSnapshot(auth, yearId), null);
        }
    }
}
