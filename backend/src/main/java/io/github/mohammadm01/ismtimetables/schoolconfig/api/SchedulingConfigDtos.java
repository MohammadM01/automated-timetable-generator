package io.github.mohammadm01.ismtimetables.schoolconfig.api;

import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingRulesPolicy;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SubjectSlotPreferenceType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

/**
 * Immutable DTO records for Phase 14.1 Scheduling Rule Profiles, Subject Slot Preferences (FR-028),
 * and Pre-Placed Locked Lessons (CON-H17).
 * Hard constraints cannot be disabled or weakened via these DTOs.
 */
public final class SchedulingConfigDtos {

    private SchedulingConfigDtos() {
    }

    public record SoftWeightsDto(
            @NotNull @Min(0) @Max(1000) Integer balancedDailyLoad,
            @NotNull @Min(0) @Max(1000) Integer minimizeTeacherGaps,
            @NotNull @Min(0) @Max(1000) Integer subjectDistribution,
            @NotNull @Min(0) @Max(1000) Integer preferredMorningSubjects,
            @NotNull @Min(0) @Max(1000) Integer avoidLateSubjects,
            @NotNull @Min(0) @Max(1000) Integer preferredTeacherPeriods,
            @NotNull @Min(0) @Max(1000) Integer balancedFreeSpread,
            @NotNull @Min(0) @Max(1000) Integer avoidAdjacentSingles
    ) {
        public SchedulingRulesPolicy.SoftWeights toDomain() {
            return new SchedulingRulesPolicy.SoftWeights(
                    balancedDailyLoad, minimizeTeacherGaps, subjectDistribution,
                    preferredMorningSubjects, avoidLateSubjects, preferredTeacherPeriods,
                    balancedFreeSpread, avoidAdjacentSingles
            );
        }

        public static SoftWeightsDto fromDomain(SchedulingRulesPolicy.SoftWeights w) {
            return new SoftWeightsDto(
                    w.balancedDailyLoad(), w.minimizeTeacherGaps(), w.subjectDistribution(),
                    w.preferredMorningSubjects(), w.avoidLateSubjects(), w.preferredTeacherPeriods(),
                    w.balancedFreeSpread(), w.avoidAdjacentSingles()
            );
        }
    }

    public record CreateRuleProfileRequest(
            @NotBlank @Size(min = 2, max = 80) String name,
            @NotNull @Valid SoftWeightsDto weights,
            Boolean activateAsDefault
    ) {
    }

    public record UpdateRuleProfileRequest(
            @NotBlank @Size(min = 2, max = 80) String name,
            @NotNull @Valid SoftWeightsDto weights
    ) {
    }

    public record RuleProfileResponse(
            UUID id,
            UUID academicYearId,
            String name,
            boolean isDefault,
            boolean persisted,
            SoftWeightsDto weights,
            List<String> immutableHardConstraints,
            List<String> deferredSoftConstraints,
            int profileVersion,
            long schedulingConfigRevision,
            long versionLock
    ) {
    }

    public record RuleProfileListResponse(
            List<RuleProfileResponse> items
    ) {
    }

    public record SubjectSlotPrefItemDto(
            @NotNull UUID timeSlotId,
            @NotNull SubjectSlotPreferenceType preferenceType,
            @Size(max = 120) String reason
    ) {
    }

    public record ReplaceSubjectSlotPrefsRequest(
            @NotNull @Size(max = 200) List<@Valid SubjectSlotPrefItemDto> preferences
    ) {
    }

    public record EffectiveSubjectSlotPrefDto(
            UUID timeSlotId,
            int dayOfWeek,
            int sequenceNo,
            String label,
            SubjectSlotPreferenceType preferenceType,
            String source,
            boolean inherited,
            String reason
    ) {
    }

    public record SubjectSlotPrefsResponse(
            UUID academicYearId,
            String scope,
            UUID standardId,
            UUID classSectionId,
            UUID subjectId,
            long preferenceRevision,
            long calendarRevision,
            long schedulingConfigRevision,
            List<SubjectSlotPrefItemDto> directPreferences,
            List<EffectiveSubjectSlotPrefDto> effectivePreferences
    ) {
    }

    public record CreateLockedLessonRequest(
            @NotNull UUID teachingAssignmentId,
            @NotNull UUID startTimeSlotId,
            @NotNull @Min(1) @Max(2) Integer durationPeriods,
            @Size(max = 120) String lockReason
    ) {
    }

    public record MoveLockedLessonRequest(
            @NotNull UUID startTimeSlotId,
            @NotNull @Min(1) @Max(2) Integer durationPeriods,
            @Size(max = 120) String lockReason
    ) {
    }

    public record LockedLessonResponse(
            UUID id,
            UUID academicYearId,
            UUID teachingAssignmentId,
            UUID classSectionId,
            String classDisplayName,
            UUID subjectId,
            String subjectCode,
            String subjectName,
            UUID teacherId,
            String teacherDisplayName,
            UUID startTimeSlotId,
            int dayOfWeek,
            int startSequenceNo,
            int durationPeriods,
            List<UUID> occupiedSlotIds,
            String lockReason,
            boolean valid,
            List<String> issues,
            int assignmentRemainingSingles,
            int assignmentRemainingDoubles,
            int assignmentRemainingPeriods,
            long schedulingConfigRevision,
            long versionLock
    ) {
    }

    public record LockedLessonListResponse(
            UUID academicYearId,
            long schedulingConfigRevision,
            int lockedLessonCount,
            int lockedSingleCount,
            int lockedDoubleBlockCount,
            int totalLockedPeriods,
            int totalRemainingPeriods,
            int invalidLockCount,
            int classCollisionCount,
            int teacherCollisionCount,
            List<LockedLessonResponse> items
    ) {
    }
}
