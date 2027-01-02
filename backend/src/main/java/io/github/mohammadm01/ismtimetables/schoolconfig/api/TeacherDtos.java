package io.github.mohammadm01.ismtimetables.schoolconfig.api;

import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AvailabilityState;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.EmploymentType;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.PreferenceType;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SlotType;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeacherCapacityCalculator.CapacityDiagnostic;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeacherCapacityCalculator.DailyBreakdown;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

/**
 * Immutable DTO records for Phase 11 Teacher Management, Principal Teaching Profile,
 * Workload Policies, Sparse Availability, and Effective Capacity Summaries.
 */
public final class TeacherDtos {

    private TeacherDtos() {
    }

    public record TeacherResponse(
            UUID id,
            String teacherCode,
            String displayName,
            EmploymentType employmentType,
            boolean isPrincipalProfile,
            boolean active,
            long availabilityRevision,
            long versionLock
    ) {
    }

    public record TeacherPageResponse(
            List<TeacherResponse> items,
            int page,
            int size,
            long totalElements,
            int totalPages
    ) {
    }

    public record CreateTeacherRequest(
            @Size(max = 32, message = "teacherCode must be at most 32 characters.")
            String teacherCode,

            @NotBlank(message = "displayName is required.")
            @Size(min = 1, max = 120, message = "displayName must be between 1 and 120 characters.")
            String displayName,

            @NotNull(message = "employmentType is required.")
            EmploymentType employmentType
    ) {
    }

    public record UpdateTeacherRequest(
            @Size(max = 32, message = "teacherCode must be at most 32 characters.")
            String teacherCode,

            @Size(min = 1, max = 120, message = "displayName must be between 1 and 120 characters.")
            String displayName,

            EmploymentType employmentType,
            Boolean active
    ) {
    }

    public record UpsertWorkloadPolicyRequest(
            @NotNull(message = "teachingEnabled is required.")
            Boolean teachingEnabled,

            @NotNull(message = "maxDailyPeriods is required.")
            @Min(value = 0, message = "maxDailyPeriods must be non-negative.")
            @Max(value = 24, message = "maxDailyPeriods must be at most 24.")
            Integer maxDailyPeriods,

            @NotNull(message = "maxWeeklyPeriods is required.")
            @Min(value = 0, message = "maxWeeklyPeriods must be non-negative.")
            @Max(value = 168, message = "maxWeeklyPeriods must be at most 168.")
            Integer maxWeeklyPeriods,

            @Min(value = 0, message = "exactWeeklyTarget must be non-negative.")
            @Max(value = 168, message = "exactWeeklyTarget must be at most 168.")
            Integer exactWeeklyTarget,

            @Min(value = 0, message = "preferredWeeklyTarget must be non-negative.")
            @Max(value = 168, message = "preferredWeeklyTarget must be at most 168.")
            Integer preferredWeeklyTarget,

            @Min(value = 0, message = "minFreePeriodsPerDay must be non-negative.")
            @Max(value = 24, message = "minFreePeriodsPerDay must be at most 24.")
            Integer minFreePeriodsPerDay,

            @Min(value = 0, message = "minFreePeriodsPerWeek must be non-negative.")
            @Max(value = 168, message = "minFreePeriodsPerWeek must be at most 168.")
            Integer minFreePeriodsPerWeek,

            @Min(value = 1, message = "maxConsecutivePeriods must be at least 1.")
            @Max(value = 24, message = "maxConsecutivePeriods must be at most 24.")
            Integer maxConsecutivePeriods
    ) {
    }

    public record WorkloadPolicyResponse(
            UUID teacherId,
            UUID academicYearId,
            boolean configured,
            boolean teachingEnabled,
            int maxDailyPeriods,
            int maxWeeklyPeriods,
            Integer exactWeeklyTarget,
            Integer preferredWeeklyTarget,
            Integer minFreePeriodsPerDay,
            Integer minFreePeriodsPerWeek,
            Integer maxConsecutivePeriods,
            int effectiveWeeklyUpperBound,
            List<CapacityDiagnostic> diagnostics,
            long schedulingConfigRevision,
            long versionLock
    ) {
    }

    /**
     * Sparse slot-level preference item matching OpenAPI {@code TeacherSlotPreferenceDto}.
     */
    public record TeacherSlotPreferenceDto(
            @NotNull(message = "timeSlotId is required.")
            UUID timeSlotId,

            @NotNull(message = "preferenceType is required.")
            PreferenceType preferenceType,

            @Size(max = 120, message = "reason must be at most 120 characters.")
            String reason
    ) {
    }

    /**
     * Durable whole-day hard unavailability or administrative block.
     * Survives future teaching slot additions on that day.
     */
    public record DayUnavailabilityDto(
            @NotNull(message = "dayOfWeek is required.")
            @Min(value = 1, message = "dayOfWeek must be between 1 and 7.")
            @Max(value = 7, message = "dayOfWeek must be between 1 and 7.")
            Integer dayOfWeek,

            @NotNull(message = "preferenceType is required.")
            PreferenceType preferenceType,

            @Size(max = 120, message = "reason must be at most 120 characters.")
            String reason
    ) {
    }

    public record ReplaceTeacherAvailabilityRequest(
            List<@Valid DayUnavailabilityDto> unavailableDays,

            @NotNull(message = "preferences must not be null.")
            List<@Valid TeacherSlotPreferenceDto> preferences
    ) {
    }

    public record AvailabilityGridSlotDto(
            UUID timeSlotId,
            int sequenceNo,
            Integer teachingSequenceNo,
            SlotType slotType,
            String label,
            String startTime,
            String endTime,
            AvailabilityState effectiveState,
            String reason
    ) {
    }

    public record AvailabilityGridDayDto(
            int dayOfWeek,
            boolean workingDay,
            PreferenceType wholeDayPreference,
            List<AvailabilityGridSlotDto> slots
    ) {
    }

    public record TeacherAvailabilityResponse(
            UUID teacherId,
            UUID academicYearId,
            long calendarRevision,
            long availabilityRevision,
            long schedulingConfigRevision,
            List<DayUnavailabilityDto> unavailableDays,
            List<TeacherSlotPreferenceDto> preferences,
            List<AvailabilityGridDayDto> grid
    ) {
    }

    public record TeacherWorkloadSummaryResponse(
            UUID teacherId,
            String displayName,
            String teacherCode,
            EmploymentType employmentType,
            boolean isPrincipalProfile,
            boolean active,
            UUID academicYearId,
            boolean policyConfigured,
            boolean teachingEnabled,
            int maxWeeklyPeriods,
            int maxDailyPeriods,
            Integer exactWeeklyTarget,
            Integer preferredWeeklyTarget,
            Integer minFreePeriodsPerDay,
            Integer minFreePeriodsPerWeek,
            Integer maxConsecutivePeriods,
            int totalCalendarTeachingPeriods,
            int eligibleTeachingPeriods,
            int adminBlockedPeriods,
            int effectiveWeeklyUpperBound,
            Integer assignedWeeklyPeriods,
            String assignmentsStatus,
            boolean overloaded,
            List<DailyBreakdown> dailyBreakdowns,
            List<CapacityDiagnostic> diagnostics
    ) {
    }

    public record PrincipalProfileResponse(
            boolean configured,
            UUID teacherId,
            UUID academicYearId,
            boolean teachingEnabled,
            WorkloadPolicyResponse workloadPolicy,
            List<DayUnavailabilityDto> unavailableDays,
            List<TeacherSlotPreferenceDto> availability,
            int effectiveWeeklyUpperBound,
            List<CapacityDiagnostic> diagnostics
    ) {
    }

    public record UpsertPrincipalProfileRequest(
            @NotNull(message = "teachingEnabled is required.")
            Boolean teachingEnabled,

            @NotNull(message = "workloadPolicy is required.")
            @Valid
            UpsertWorkloadPolicyRequest workloadPolicy,

            List<@Valid DayUnavailabilityDto> unavailableDays,

            List<@Valid TeacherSlotPreferenceDto> availability
    ) {
    }

    public record BulkRestoreWorkloadDefaultsRequest(
            @jakarta.validation.constraints.NotEmpty(message = "Select at least one teacher.")
            @Size(max = 250, message = "At most 250 teachers can be restored per request.")
            List<@NotNull UUID> teacherIds,

            Boolean restoreMaxConsecutive,
            Boolean clearTargets,
            Boolean clearMinFree,
            Boolean includePrincipal,
            Long expectedConfigRevision
    ) {
        public boolean effectiveRestoreMaxConsecutive() {
            return restoreMaxConsecutive == null || restoreMaxConsecutive;
        }

        public boolean effectiveClearTargets() {
            return Boolean.TRUE.equals(clearTargets);
        }

        public boolean effectiveClearMinFree() {
            return Boolean.TRUE.equals(clearMinFree);
        }

        public boolean effectiveIncludePrincipal() {
            return Boolean.TRUE.equals(includePrincipal);
        }
    }

    public record BulkRestoreTeacherImpactRow(
            UUID teacherId,
            String teacherCode,
            String displayName,
            boolean isPrincipalProfile,
            boolean policyConfigured,
            boolean teachingEnabled,
            Integer currentMaxConsecutive,
            Integer newMaxConsecutive,
            Integer currentExactTarget,
            Integer currentPreferredTarget,
            Integer currentMinFreePerDay,
            Integer currentMinFreePerWeek,
            int currentUpperBound,
            int newUpperBound,
            int assignedWeeklyPeriods,
            String status,
            String reason
    ) {
    }

    public record BulkRestoreWorkloadDefaultsPreviewResponse(
            UUID academicYearId,
            int schoolDefaultMaxConsecutive,
            long schedulingConfigRevision,
            int willUpdateCount,
            int alreadyDefaultCount,
            int blockedCount,
            int skippedCount,
            boolean canApply,
            List<BulkRestoreTeacherImpactRow> items
    ) {
    }

    public record BulkRestoreWorkloadDefaultsApplyResponse(
            UUID academicYearId,
            int updatedCount,
            int unchangedCount,
            int skippedCount,
            long newSchedulingConfigRevision,
            List<BulkRestoreTeacherImpactRow> items
    ) {
    }
}
