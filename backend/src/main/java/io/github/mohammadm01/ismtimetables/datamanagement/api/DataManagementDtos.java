package io.github.mohammadm01.ismtimetables.datamanagement.api;

import io.github.mohammadm01.ismtimetables.datamanagement.domain.DataResetAction;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class DataManagementDtos {

    private DataManagementDtos() {
    }

    public record AcademicYearOption(UUID id, String label, String status, boolean active) {
    }

    public record SchoolDataSummaryResponse(
            UUID schoolId,
            String schoolName,
            String ownerEmail,
            String activeAcademicYearLabel,
            UUID activeAcademicYearId,
            long configRevision,
            long dataResetEpoch,
            long academicYearsCount,
            long teachersCount,
            long classesCount,
            long standardsCount,
            long subjectsCount,
            long roomsCount,
            long assignmentsCount,
            long lockedLessonsCount,
            long generationJobsCount,
            long draftTimetablesCount,
            long publishedVersionsCount,
            long teacherAbsencesCount,
            long substitutionPlansCount,
            long importBatchesCount,
            boolean activeGenerationJobRunning,
            List<AcademicYearOption> academicYears
    ) {
    }

    public record ResetPreviewRequest(
            @NotNull DataResetAction action,
            UUID academicYearId,
            Boolean includePublished,
            Boolean removeAcademicYear
    ) {
        public boolean isIncludePublished() {
            return Boolean.TRUE.equals(includePublished);
        }

        public boolean isRemoveAcademicYear() {
            return Boolean.TRUE.equals(removeAcademicYear);
        }
    }

    public record ResetPreviewResponse(
            UUID confirmationToken,
            DataResetAction action,
            UUID schoolId,
            String schoolName,
            String ownerEmail,
            UUID academicYearId,
            String academicYearLabel,
            boolean includePublished,
            boolean removeAcademicYear,
            long expectedConfigRevision,
            long expectedResetEpoch,
            Instant expiresAt,
            String requiredTypedPhrase,
            String alternateTypedPhrase,
            boolean blocked,
            List<String> blockers,
            Map<String, Long> affectedCounts,
            List<String> preservedItems
    ) {
    }

    public record ResetConfirmRequest(
            @NotNull UUID confirmationToken,
            @NotBlank @Size(max = 200) String currentPassword,
            @NotBlank @Size(max = 200) String typedConfirmation,
            @AssertTrue(message = "You must acknowledge permanent deletion.") boolean acknowledged
    ) {
    }

    public record ResetConfirmResponse(
            DataResetAction action,
            UUID schoolId,
            String status,
            Instant completedAt,
            long newConfigRevision,
            long newResetEpoch,
            Map<String, Long> deletedCounts,
            String message,
            boolean idempotentReplay
    ) {
    }

    public record AccountDeletionPreviewResponse(
            UUID confirmationToken,
            UUID schoolId,
            String schoolName,
            String ownerEmail,
            Instant expiresAt,
            String requiredTypedPhrase,
            String alternateTypedPhrase,
            boolean blocked,
            List<String> blockers,
            Map<String, Long> affectedCounts,
            List<String> retentionNotice
    ) {
    }

    public record AccountDeletionConfirmRequest(
            @NotNull UUID confirmationToken,
            @NotBlank @Size(max = 200) String currentPassword,
            @NotBlank @Size(max = 254) String typedConfirmation,
            @AssertTrue(message = "You must acknowledge permanent account deletion.") boolean acknowledged
    ) {
    }

    public record AccountDeletionConfirmResponse(
            String status,
            Instant completedAt,
            String message
    ) {
    }

    public record DataAuditEventResponse(
            UUID id,
            UUID actorUserId,
            String action,
            String outcome,
            Instant occurredAt,
            String correlationId,
            Map<String, Object> metadata
    ) {
    }
}
