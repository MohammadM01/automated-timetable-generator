package io.github.mohammadm01.ismtimetables.schoolconfig.api;

import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeachingCoverageResolver.ClassCoverageSummary;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeachingCoverageResolver.TeacherWorkloadReconciliation;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeachingCoverageResolver.UnassignedRequirement;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;

/**
 * Immutable DTO records for Phase 14 Teaching Assignments, Workload Reconciliation,
 * Coverage Summaries, and Advisory Teacher Candidate Evaluation.
 * Weekly demand is derived from EffectiveCurriculumResolver (never client-supplied!).
 */
public final class TeachingAssignmentDtos {

    private TeachingAssignmentDtos() {
    }

    public record CreateTeachingAssignmentRequest(
            @NotNull(message = "classSectionId is required.")
            UUID classSectionId,

            @NotNull(message = "subjectId is required.")
            UUID subjectId,

            @NotNull(message = "teacherId is required.")
            UUID teacherId
    ) {
    }

    public record UpdateTeachingAssignmentRequest(
            @NotNull(message = "teacherId is required.")
            UUID teacherId
    ) {
    }

    public record TeachingAssignmentResponse(
            UUID id,
            UUID academicYearId,
            UUID classSectionId,
            String classDisplayName,
            UUID standardId,
            String standardName,
            UUID subjectId,
            String subjectCode,
            String subjectName,
            UUID teacherId,
            String teacherDisplayName,
            String teacherCode,
            int derivedWeeklyPeriods,
            int derivedDoubleBlocks,
            int commonAvailableSlots,
            int commonMaxDisjointDoubleBlocks,
            boolean valid,
            List<String> issues,
            boolean active,
            long schedulingConfigRevision,
            long versionLock
    ) {
    }

    public record TeachingAssignmentPageResponse(
            List<TeachingAssignmentResponse> items,
            int page,
            int size,
            long totalElements,
            int totalPages
    ) {
    }

    public record AssignmentCoverageResponse(
            UUID academicYearId,
            long schedulingConfigRevision,
            int totalRequiredPeriods,
            int totalValidAssignedPeriods,
            int totalUnassignedPeriods,
            int totalInvalidAssignmentPeriods,
            int invalidAssignmentCount,
            int fullyCoveredClasses,
            int partiallyCoveredClasses,
            int unassignedClasses,
            int overloadedTeacherCount,
            int teachersBelowExactTargetCount,
            boolean coverageComplete,
            String feasibilityNotice,
            List<ClassCoverageSummary> classes,
            List<UnassignedRequirement> unassignedRequirements,
            List<TeacherWorkloadReconciliation> teachers,
            List<TeachingAssignmentResponse> invalidAssignments
    ) {
    }

    public record EligibleTeacherCandidateDto(
            UUID teacherId,
            String displayName,
            String teacherCode,
            boolean principalProfile,
            boolean active,
            boolean policyConfigured,
            boolean teachingEnabled,
            boolean eligible,
            int effectiveWeeklyUpperBound,
            int currentAssignedWeeklyPeriods,
            int remainingCapacity,
            int projectedAssignedWeeklyPeriods,
            int projectedRemainingCapacity,
            Integer exactWeeklyTarget,
            Integer preferredWeeklyTarget,
            int commonAvailableSlots,
            int commonMaxDisjointDoubleBlocks,
            int maxAssignableInCommonSlots,
            boolean assignable,
            List<String> blockingReasons,
            List<String> warnings
    ) {
    }

    public record EligibleTeacherCandidateListResponse(
            UUID academicYearId,
            UUID classSectionId,
            String classDisplayName,
            UUID standardId,
            UUID subjectId,
            String subjectCode,
            String subjectName,
            int requiredWeeklyPeriods,
            int requiredDoubleBlocks,
            boolean advisoryOnly,
            List<EligibleTeacherCandidateDto> candidates
    ) {
    }

    public record TeacherAssignmentBreakdownItem(
            UUID assignmentId,
            UUID classSectionId,
            String classDisplayName,
            UUID standardId,
            UUID subjectId,
            String subjectCode,
            String subjectName,
            int weeklyPeriods,
            int doubleBlocks,
            boolean valid,
            List<String> issues
    ) {
    }

    public record TeacherWorkloadDetailResponse(
            UUID teacherId,
            String displayName,
            String teacherCode,
            boolean principalProfile,
            boolean active,
            UUID academicYearId,
            boolean policyConfigured,
            boolean teachingEnabled,
            int maxWeeklyPeriods,
            int maxDailyPeriods,
            Integer exactWeeklyTarget,
            Integer preferredWeeklyTarget,
            int effectiveWeeklyUpperBound,
            int assignedWeeklyPeriods,
            int remainingAssignableCapacity,
            int excessAssignedDemand,
            Integer remainingToExactTarget,
            int assignedClassCount,
            int assignedSubjectCount,
            int assignedDoubleBlocks,
            boolean overloaded,
            boolean exactTargetUnmet,
            List<String> diagnostics,
            List<TeacherAssignmentBreakdownItem> assignments
    ) {
    }

    public record AutoAssignPreviewResponse(
            UUID academicYearId,
            long expectedConfigRevision,
            int assignedCount,
            int assignedPeriods,
            int unresolvedCount,
            int unresolvedPeriods,
            List<io.github.mohammadm01.ismtimetables.schoolconfig.domain.AutoAssignmentPlanner.AssignmentProposal> proposals,
            List<io.github.mohammadm01.ismtimetables.schoolconfig.domain.AutoAssignmentPlanner.UnresolvedDemand> unresolved,
            List<io.github.mohammadm01.ismtimetables.schoolconfig.domain.AutoAssignmentPlanner.TeacherLoadProjection> teacherLoads
    ) {
    }

    public record AutoAssignItemRequest(
            @NotNull UUID classSectionId,
            @NotNull UUID subjectId,
            @NotNull UUID teacherId
    ) {
    }

    public record ApplyAutoAssignRequest(
            @NotNull Long expectedConfigRevision,
            @NotNull List<AutoAssignItemRequest> assignments
    ) {
    }

    public record ApplyAutoAssignResponse(
            UUID academicYearId,
            int appliedCount,
            int appliedPeriods,
            long newConfigRevision
    ) {
    }
}
