package io.github.mohammadm01.ismtimetables.schoolconfig.api;

import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AcademicYearStatus;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SlotType;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.UnusedSlotPolicy;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Immutable DTO records for Phase 10 School Profile, Settings, Academic Years, Terms,
 * Dynamic Academic Calendar, and Onboarding Completeness APIs.
 */
public final class SchoolConfigDtos {

    private SchoolConfigDtos() {
    }

    public record SchoolProfileResponse(
            UUID schoolId,
            String name,
            String address,
            String contactEmail,
            String contactPhone,
            String timezone,
            String logoUrl,
            long schedulingConfigRevision,
            long versionLock
    ) {
    }

    public record UpdateSchoolProfileRequest(
            @Size(min = 2, max = 160, message = "School name must be between 2 and 160 characters.")
            String name,

            @Size(max = 400, message = "Address must be at most 400 characters.")
            String address,

            @Email(message = "Provide a valid contact email address.")
            @Size(max = 254, message = "Contact email must be at most 254 characters.")
            String contactEmail,

            @Size(max = 32, message = "Contact phone must be at most 32 characters.")
            String contactPhone,

            @Size(min = 1, max = 64, message = "Timezone must be between 1 and 64 characters.")
            String timezone
    ) {
    }

    public record SchoolSettingsResponse(
            UnusedSlotPolicy unusedSlotPolicy,
            boolean breakResetsConsecutive,
            int defaultMaxConsecutivePeriods,
            long schedulingConfigRevision,
            long versionLock
    ) {
    }

    public record UpdateSchoolSettingsRequest(
            @NotNull(message = "unusedSlotPolicy is required.")
            UnusedSlotPolicy unusedSlotPolicy,

            @NotNull(message = "breakResetsConsecutive is required.")
            Boolean breakResetsConsecutive,

            @NotNull(message = "defaultMaxConsecutivePeriods is required.")
            @Min(value = 1, message = "defaultMaxConsecutivePeriods must be at least 1.")
            @Max(value = 12, message = "defaultMaxConsecutivePeriods must be at most 12.")
            Integer defaultMaxConsecutivePeriods
    ) {
    }

    public record DiagnosticItem(
            String category,
            String status,
            String message,
            boolean blocking
    ) {
    }

    public record ConfigCompletenessResponse(
            long schedulingConfigRevision,
            boolean readyForGeneration,
            UUID activeAcademicYearId,
            int weeklyTeachingCapacity,
            List<String> missingSteps,
            List<String> blockingIssues,
            String nextRecommendedAction,
            List<DiagnosticItem> items
    ) {
    }

    public record AcademicTermResponse(
            UUID id,
            String name,
            LocalDate startDate,
            LocalDate endDate,
            int sortOrder
    ) {
    }

    public record CreateAcademicTermRequest(
            @NotBlank(message = "Term name is required.")
            @Size(min = 2, max = 60, message = "Term name must be between 2 and 60 characters.")
            String name,

            @NotNull(message = "startDate is required.")
            LocalDate startDate,

            @NotNull(message = "endDate is required.")
            LocalDate endDate
    ) {
    }

    public record UpdateAcademicTermRequest(
            @NotBlank(message = "Term name is required.")
            @Size(min = 2, max = 60, message = "Term name must be between 2 and 60 characters.")
            String name,

            @NotNull(message = "startDate is required.")
            LocalDate startDate,

            @NotNull(message = "endDate is required.")
            LocalDate endDate
    ) {
    }

    public record AcademicYearResponse(
            UUID id,
            String label,
            LocalDate startDate,
            LocalDate endDate,
            AcademicYearStatus status,
            List<AcademicTermResponse> terms,
            long calendarRevision,
            long versionLock
    ) {
    }

    public record AcademicYearListResponse(
            List<AcademicYearResponse> items
    ) {
    }

    public record CreateAcademicYearRequest(
            @NotBlank(message = "label is required.")
            @Size(min = 4, max = 40, message = "label must be between 4 and 40 characters.")
            String label,

            @NotNull(message = "startDate is required.")
            LocalDate startDate,

            @NotNull(message = "endDate is required.")
            LocalDate endDate
    ) {
    }

    public record UpdateAcademicYearRequest(
            @Size(min = 4, max = 40, message = "label must be between 4 and 40 characters.")
            String label,

            AcademicYearStatus status
    ) {
    }

    public record CalendarTimeSlotDto(
            UUID id,

            @NotNull(message = "sequenceNo is required.")
            @Min(value = 1, message = "sequenceNo must be at least 1.")
            Integer sequenceNo,

            Integer teachingSequenceNo,
            Integer breakGroupNo,

            @NotNull(message = "slotType is required.")
            SlotType slotType,

            @NotBlank(message = "label is required.")
            @Size(max = 40, message = "label must be at most 40 characters.")
            String label,

            @NotBlank(message = "startTime is required.")
            String startTime,

            @NotBlank(message = "endTime is required.")
            String endTime
    ) {
    }

    public record WorkingDayLayoutDto(
            @NotNull(message = "dayOfWeek is required.")
            @Min(value = 1, message = "dayOfWeek must be between 1 (Monday) and 7 (Sunday).")
            @Max(value = 7, message = "dayOfWeek must be between 1 (Monday) and 7 (Sunday).")
            Integer dayOfWeek,

            @NotNull(message = "isWorkingDay is required.")
            Boolean isWorkingDay,

            Integer teachingPeriodCount,

            @NotNull(message = "slots must not be null.")
            List<@Valid CalendarTimeSlotDto> slots
    ) {
    }

    public record ReplaceCalendarRequest(
            @NotNull(message = "days must not be null.")
            List<@Valid WorkingDayLayoutDto> days
    ) {
    }

    public record CalendarResponse(
            UUID academicYearId,
            long calendarRevision,
            long schedulingConfigRevision,
            int weeklyTeachingCapacity,
            List<WorkingDayLayoutDto> days
    ) {
    }

    public record VersionedResult<T>(
            T body,
            String etag
    ) {
    }
}
