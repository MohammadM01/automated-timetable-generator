package io.github.mohammadm01.ismtimetables.schoolconfig.api;

import io.github.mohammadm01.ismtimetables.schoolconfig.domain.EffectiveCurriculumResolver.CurriculumDiagnostic;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.RequirementScope;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SubjectCategory;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

/**
 * Immutable DTO records for Phase 13 Subject Catalogue, Standard Curriculum Requirements,
 * Complete Division Overrides (BR-023), Lesson Block Decomposition (BR-005),
 * Effective Curriculum Resolution, and Teacher Subject Eligibilities.
 */
public final class CurriculumDtos {

    private CurriculumDtos() {
    }

    public record SubjectResponse(
            UUID id,
            String code,
            String name,
            String colorHex,
            SubjectCategory category,
            boolean active,
            long versionLock
    ) {
    }

    public record SubjectPageResponse(
            List<SubjectResponse> items,
            int page,
            int size,
            long totalElements,
            int totalPages
    ) {
    }

    public record CreateSubjectRequest(
            @NotBlank(message = "code is required.")
            @Size(min = 1, max = 24, message = "code must be between 1 and 24 characters.")
            String code,

            @NotBlank(message = "name is required.")
            @Size(min = 1, max = 100, message = "name must be between 1 and 100 characters.")
            String name,

            @NotBlank(message = "colorHex is required.")
            String colorHex,

            @NotNull(message = "category is required.")
            SubjectCategory category
    ) {
    }

    public record UpdateSubjectRequest(
            @Size(min = 1, max = 100, message = "name must be between 1 and 100 characters.")
            String name,

            String colorHex,
            SubjectCategory category,
            Boolean active
    ) {
    }

    public record LessonBlockDto(
            @NotNull(message = "durationPeriods is required.")
            Integer durationPeriods,

            @NotNull(message = "count is required.")
            Integer count
    ) {
    }

    public record UpsertSubjectRequirementRequest(
            @NotNull(message = "weeklyPeriods is required.")
            @Min(value = 0, message = "weeklyPeriods must be non-negative.")
            @Max(value = 168, message = "weeklyPeriods must be at most 168.")
            Integer weeklyPeriods,

            @Min(value = 1, message = "dailyMaxPeriods must be at least 1.")
            @Max(value = 24, message = "dailyMaxPeriods must be at most 24.")
            Integer dailyMaxPeriods,

            @Min(value = 1, message = "minDistinctDays must be at least 1.")
            @Max(value = 7, message = "minDistinctDays must be at most 7.")
            Integer minDistinctDays,

            @NotNull(message = "blocks must not be null.")
            List<@Valid LessonBlockDto> blocks,

            Boolean active
    ) {
    }

    public record EffectiveSubjectRequirementResponse(
            UUID id,
            RequirementScope source,
            boolean inherited,
            UUID baseRequirementId,
            UUID standardId,
            UUID classSectionId,
            UUID subjectId,
            String subjectCode,
            String subjectName,
            String subjectColorHex,
            SubjectCategory subjectCategory,
            int weeklyPeriods,
            int singlePeriods,
            int doubleBlocks,
            Integer dailyMaxPeriods,
            Integer minDistinctDays,
            List<LessonBlockDto> blocks,
            boolean active,
            long schedulingConfigRevision,
            long versionLock
    ) {
    }

    public record EffectiveSubjectRequirementListResponse(
            List<EffectiveSubjectRequirementResponse> items
    ) {
    }

    public record ClassCurriculumResponse(
            UUID classSectionId,
            String displayName,
            UUID standardId,
            String standardName,
            UUID academicYearId,
            long schedulingConfigRevision,
            int totalRequiredPeriods,
            int totalSinglePeriods,
            int totalDoubleBlocks,
            int effectiveAvailablePeriods,
            int remainingUnallocatedPeriods,
            int excessDemandPeriods,
            int adjacentTeachingPairsCapacity,
            int maxDisjointDoubleBlockCapacity,
            List<EffectiveSubjectRequirementResponse> requirements,
            List<CurriculumDiagnostic> diagnostics
    ) {
    }

    public record TeacherEligibilityItemDto(
            @NotNull(message = "subjectId is required.")
            UUID subjectId,

            UUID academicYearId,
            UUID standardId
    ) {
    }

    public record ReplaceTeacherEligibilitiesRequest(
            @NotNull(message = "eligibilities must not be null.")
            @Size(max = 200, message = "At most 200 eligibility entries may be supplied.")
            List<@Valid TeacherEligibilityItemDto> eligibilities
    ) {
    }

    public record TeacherEligibilitiesResponse(
            UUID teacherId,
            long eligibilityRevision,
            long schedulingConfigRevision,
            List<TeacherEligibilityItemDto> eligibilities
    ) {
    }
}
