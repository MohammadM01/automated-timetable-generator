package io.github.mohammadm01.ismtimetables.timetable.api;

import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduledLesson;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SoftPenaltyItem;
import io.github.mohammadm01.ismtimetables.timetable.domain.TimetableEditEngine.ConflictDetail;
import io.github.mohammadm01.ismtimetables.timetable.domain.TimetableEditEngine.MoveSuggestion;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Immutable public REST DTO contracts for Phase F6 Timetable Drafts,
 * Manual Editing, Undo/Redo, Version History, Comparison, and Atomic Publication.
 * Never exposes raw internal {@code input_snapshot_json} or sensitive account fields.
 */
public final class TimetableDtos {

    private TimetableDtos() {
    }

    public enum TimetableVersionStatus {
        DRAFT, PUBLISHED, SUPERSEDED
    }

    public record CreateDraftRequest(
            @NotNull(message = "jobId is required.") UUID jobId,
            @NotNull(message = "alternativeId is required.") UUID alternativeId,
            @NotBlank(message = "name is required.") @Size(min = 2, max = 120) String name
    ) {
    }

    public record DuplicateVersionRequest(
            @NotBlank(message = "name is required.") @Size(min = 2, max = 120) String name
    ) {
    }

    public record RenameVersionRequest(
            @NotBlank(message = "name is required.") @Size(min = 2, max = 120) String name
    ) {
    }

    public record EditMoveRequest(
            @NotBlank(message = "lessonKey is required.") String lessonKey,
            @NotNull(message = "targetDayId is required.") UUID targetDayId,
            @NotNull(message = "targetStartSlotId is required.") UUID targetStartSlotId,
            @Size(max = 128) String idempotencyKey
    ) {
    }

    public record EditSwapRequest(
            @NotBlank(message = "lessonKeyA is required.") String lessonKeyA,
            @NotBlank(message = "lessonKeyB is required.") String lessonKeyB,
            @Size(max = 128) String idempotencyKey
    ) {
    }

    public record EditRoomRequest(
            @NotBlank(message = "lessonKey is required.") String lessonKey,
            UUID targetRoomId,
            @Size(max = 128) String idempotencyKey
    ) {
    }

    public record PublishRequest(
            @Size(max = 400) String note
    ) {
    }

    public record TimetableVersionSummaryResponse(
            UUID id,
            UUID academicYearId,
            int versionNumber,
            String name,
            TimetableVersionStatus status,
            UUID sourceJobId,
            UUID sourceAlternativeId,
            String sourceAlternativeCode,
            UUID sourceVersionId,
            long snapshotConfigRevision,
            long snapshotCalendarRevision,
            long currentConfigRevision,
            boolean stale,
            boolean hasDisplayMetadata,
            String canonicalHash,
            Long qualityScore,
            boolean valid,
            int hardViolationCount,
            int totalLessons,
            int totalPeriods,
            int currentRevisionNo,
            int maxRevisionNo,
            int manualEditCount,
            boolean canUndo,
            boolean canRedo,
            String createdByName,
            String publishedByName,
            Instant publishedAt,
            Instant supersededAt,
            String publicationNote,
            Instant createdAt,
            Instant updatedAt,
            long versionLock
    ) {
    }

    public record TimetableVersionListResponse(
            List<TimetableVersionSummaryResponse> items
    ) {
    }

    public record TimetableDetailResponse(
            TimetableVersionSummaryResponse version,
            List<SoftPenaltyItem> qualityBreakdown,
            List<ScheduledLesson> lessons
    ) {
    }

    public record TimetableRevisionResponse(
            UUID id,
            int revisionNo,
            String actionType,
            boolean activeBranch,
            String summaryMessage,
            List<ScheduledLesson> beforeLessons,
            List<ScheduledLesson> afterLessons,
            String canonicalHash,
            Long qualityScore,
            Long qualityDelta,
            String actorName,
            Instant createdAt
    ) {
    }

    public record TimetableRevisionListResponse(
            UUID versionId,
            int currentRevisionNo,
            int maxRevisionNo,
            List<TimetableRevisionResponse> items
    ) {
    }

    public record EditResponse(
            boolean applied,
            TimetableDetailResponse timetable,
            TimetableRevisionResponse revision,
            List<ConflictDetail> conflicts,
            String message
    ) {
    }

    public record SuggestionsResponse(
            String lessonKey,
            List<MoveSuggestion> suggestions
    ) {
    }

    public record VersionCompareResponse(
            TimetableVersionSummaryResponse leftVersion,
            TimetableVersionSummaryResponse rightVersion,
            int changedClassSlotCount,
            List<String> changedClassSlotKeys,
            Long qualityScoreDelta
    ) {
    }
}
