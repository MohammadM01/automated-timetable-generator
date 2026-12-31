package io.github.mohammadm01.ismtimetables.datamanagement.api;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class RecordManagementDtos {

    private RecordManagementDtos() {
    }

    public enum BulkActionType {
        ACTIVATE,
        DEACTIVATE,
        DELETE
    }

    public record AssignmentSummary(
            UUID assignmentId,
            UUID academicYearId,
            UUID standardId,
            UUID classSectionId,
            String classLabel,
            UUID subjectId,
            String subjectCode,
            String subjectName,
            int weeklyPeriods,
            long lockedLessonsCount
    ) {
    }

    public record ReplacementTeacherOption(
            UUID teacherId,
            String teacherCode,
            String displayName,
            boolean active,
            int currentWeeklyPeriods,
            Integer maxWeeklyPeriods,
            List<UUID> eligibleSubjectIds
    ) {
    }

    public record DeletionPreviewResponse(
            String entityType,
            UUID entityId,
            String displayLabel,
            boolean isOwnerIdentityLinked,
            boolean canDeleteDirectly,
            boolean canDeleteWithCascade,
            List<String> blockers,
            List<String> warnings,
            Map<String, Long> dependencies,
            List<AssignmentSummary> assignments,
            List<ReplacementTeacherOption> eligibleReplacements
    ) {
    }

    public record DeleteResultResponse(
            String entityType,
            UUID entityId,
            boolean deleted,
            Map<String, Long> removedDependencies,
            String message
    ) {
    }

    public record AssignmentReassignmentItem(
            @NotNull UUID assignmentId,
            @NotNull UUID targetTeacherId
    ) {
    }

    public record TeacherReassignRequest(
            @NotEmpty @Size(max = 200) List<AssignmentReassignmentItem> reassignments,
            UUID newClassTeacherId,
            boolean deleteAfterReassign
    ) {
    }

    public record TeacherReassignResponse(
            UUID sourceTeacherId,
            int reassignedAssignments,
            int movedLockedLessons,
            int updatedClassTeacherLinks,
            boolean sourceTeacherDeleted,
            String message
    ) {
    }

    public record BulkActionRequest(
            @NotNull BulkActionType action,
            @NotEmpty @Size(max = 200) List<UUID> ids,
            boolean cascadeDependencies
    ) {
    }

    public record BulkItemResult(
            UUID id,
            boolean success,
            String code,
            String message
    ) {
    }

    public record BulkActionResponse(
            BulkActionType action,
            int requestedCount,
            int succeededCount,
            int failedCount,
            List<BulkItemResult> results
    ) {
    }

    public record BulkDeleteIdsRequest(
            @NotEmpty @Size(max = 200) List<UUID> ids
    ) {
    }
}
