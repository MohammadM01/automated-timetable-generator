package io.github.mohammadm01.ismtimetables.schoolconfig.api;

import io.github.mohammadm01.ismtimetables.schoolconfig.domain.ClassCapacityCalculator.DailyBreakdown;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SlotType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

/**
 * Immutable DTO records for Phase 12 Academic Structure: Standards, Class Sections,
 * Atomic Bulk Division Creation, Sparse & Whole-Day Class Unavailability, and Capacity Analysis.
 */
public final class AcademicStructureDtos {

    private AcademicStructureDtos() {
    }

    public record StandardResponse(
            UUID id,
            UUID academicYearId,
            String code,
            String name,
            int sortOrder,
            boolean active,
            long totalClassCount,
            long activeClassCount,
            long inactiveClassCount,
            long versionLock
    ) {
    }

    public record StandardListResponse(
            List<StandardResponse> items
    ) {
    }

    public record CreateStandardRequest(
            @NotBlank(message = "code is required.")
            @Size(min = 1, max = 20, message = "code must be between 1 and 20 characters.")
            String code,

            @NotBlank(message = "name is required.")
            @Size(min = 1, max = 60, message = "name must be between 1 and 60 characters.")
            String name,

            @NotNull(message = "sortOrder is required.")
            @Min(value = 1, message = "sortOrder must be at least 1.")
            @Max(value = 10000, message = "sortOrder must be at most 10000.")
            Integer sortOrder
    ) {
    }

    public record UpdateStandardRequest(
            @Size(min = 1, max = 60, message = "name must be between 1 and 60 characters.")
            String name,

            @Min(value = 1, message = "sortOrder must be at least 1.")
            @Max(value = 10000, message = "sortOrder must be at most 10000.")
            Integer sortOrder,

            Boolean active
    ) {
    }

    public record ClassSectionResponse(
            UUID id,
            UUID academicYearId,
            UUID standardId,
            String standardCode,
            String standardName,
            String divisionLabel,
            String displayName,
            int sortOrder,
            Integer studentCapacity,
            String homeroomLabel,
            UUID classTeacherId,
            boolean active,
            long availabilityRevision,
            long versionLock
    ) {
    }

    public record ClassSectionListResponse(
            List<ClassSectionResponse> items
    ) {
    }

    public record CreateClassSectionRequest(
            @NotNull(message = "standardId is required.")
            UUID standardId,

            @NotBlank(message = "divisionLabel is required.")
            @Size(min = 1, max = 20, message = "divisionLabel must be between 1 and 20 characters.")
            String divisionLabel,

            @Min(value = 1, message = "sortOrder must be at least 1.")
            @Max(value = 10000, message = "sortOrder must be at most 10000.")
            Integer sortOrder,

            @Min(value = 1, message = "studentCapacity must be positive.")
            @Max(value = 1000, message = "studentCapacity must be at most 1000.")
            Integer studentCapacity,

            @Size(max = 40, message = "homeroomLabel must be at most 40 characters.")
            String homeroomLabel,

            UUID classTeacherId
    ) {
    }

    public record UpdateClassSectionRequest(
            @Size(min = 1, max = 20, message = "divisionLabel must be between 1 and 20 characters.")
            String divisionLabel,

            @Min(value = 1, message = "sortOrder must be at least 1.")
            @Max(value = 10000, message = "sortOrder must be at most 10000.")
            Integer sortOrder,

            @Min(value = 1, message = "studentCapacity must be positive.")
            @Max(value = 1000, message = "studentCapacity must be at most 1000.")
            Integer studentCapacity,

            Boolean clearStudentCapacity,

            @Size(max = 40, message = "homeroomLabel must be at most 40 characters.")
            String homeroomLabel,

            Boolean clearHomeroomLabel,

            UUID classTeacherId,

            Boolean clearClassTeacher,

            Boolean active
    ) {
    }

    /**
     * Supports EITHER numbered generation ({@code prefix}, {@code startNumber}, {@code count})
     * OR explicit custom labels ({@code labels}) — never arbitrary executable expressions.
     */
    public record BulkCreateDivisionsRequest(
            String prefix,
            Integer startNumber,
            Integer count,
            List<String> labels
    ) {
    }

    public record BulkPreviewItem(
            String divisionLabel,
            String displayName,
            boolean alreadyExists
    ) {
    }

    public record BulkDivisionsPreviewResponse(
            UUID standardId,
            String standardName,
            int requestedCount,
            boolean hasConflicts,
            List<BulkPreviewItem> items
    ) {
    }

    public record BulkCreateDivisionsResponse(
            UUID standardId,
            String standardName,
            int createdCount,
            long schedulingConfigRevision,
            List<ClassSectionResponse> items
    ) {
    }

    public record ClassUnavailableDayDto(
            @NotNull(message = "dayOfWeek is required.")
            @Min(value = 1, message = "dayOfWeek must be between 1 and 7.")
            @Max(value = 7, message = "dayOfWeek must be between 1 and 7.")
            Integer dayOfWeek,

            @Size(max = 120, message = "reason must be at most 120 characters.")
            String reason
    ) {
    }

    public record ClassUnavailableSlotDto(
            @NotNull(message = "timeSlotId is required.")
            UUID timeSlotId,

            @Size(max = 120, message = "reason must be at most 120 characters.")
            String reason
    ) {
    }

    public record ReplaceClassUnavailabilityRequest(
            List<@Valid ClassUnavailableDayDto> unavailableDays,

            @NotNull(message = "unavailableSlots must not be null.")
            List<@Valid ClassUnavailableSlotDto> unavailableSlots
    ) {
    }

    public record ClassAvailabilityGridSlotDto(
            UUID timeSlotId,
            int sequenceNo,
            Integer teachingSequenceNo,
            int breakGroupNo,
            SlotType slotType,
            String label,
            String startTime,
            String endTime,
            boolean unavailable,
            String reason
    ) {
    }

    public record ClassAvailabilityGridDayDto(
            int dayOfWeek,
            boolean workingDay,
            boolean wholeDayUnavailable,
            String wholeDayReason,
            List<ClassAvailabilityGridSlotDto> slots
    ) {
    }

    public record ClassUnavailabilityResponse(
            UUID classSectionId,
            UUID academicYearId,
            long calendarRevision,
            long availabilityRevision,
            long schedulingConfigRevision,
            List<ClassUnavailableDayDto> unavailableDays,
            List<ClassUnavailableSlotDto> unavailableSlots,
            List<ClassAvailabilityGridDayDto> grid
    ) {
    }

    public record ClassCapacityResponse(
            UUID classSectionId,
            String displayName,
            UUID academicYearId,
            long calendarRevision,
            long availabilityRevision,
            int totalTeachingPeriods,
            int totalUnavailablePeriods,
            int effectiveAvailablePeriods,
            int maxConsecutiveBlockLength,
            int totalAdjacentTeachingPairs,
            int totalMaxDisjointDoubleBlocks,
            String subjectDemandStatus,
            List<DailyBreakdown> dailyBreakdowns
    ) {
    }
}
