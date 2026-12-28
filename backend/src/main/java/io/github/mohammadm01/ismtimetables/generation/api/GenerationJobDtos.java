package io.github.mohammadm01.ismtimetables.generation.api;

import io.github.mohammadm01.ismtimetables.generation.domain.GenerationJobStatus;
import io.github.mohammadm01.ismtimetables.generation.domain.GenerationStage;
import io.github.mohammadm01.ismtimetables.generation.domain.GenerationTerminationReason;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ExecutionMode;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduledLesson;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SoftPenaltyItem;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Public REST DTO contracts for Phase 15.5 asynchronous timetable generation jobs.
 * Never exposes internal snapshots, database internals, or fabricated percentage progress.
 */
public final class GenerationJobDtos {

    private GenerationJobDtos() {
    }

    public record SubmitGenerationJobRequest(
            @NotNull(message = "academicYearId is required.")
            UUID academicYearId,

            Long expectedConfigRevision,

            @Min(value = 1, message = "requestedAlternatives must be between 1 and 5.")
            @Max(value = 5, message = "requestedAlternatives must be between 1 and 5.")
            Integer requestedAlternatives,

            ExecutionMode executionMode,

            @Min(value = 1, message = "timeBudgetSeconds must be between 1 and 120.")
            @Max(value = 120, message = "timeBudgetSeconds must be between 1 and 120.")
            Integer timeBudgetSeconds,

            Long randomSeed
    ) {
    }

    public record GenerationJobResponse(
            UUID jobId,
            UUID academicYearId,
            GenerationJobStatus status,
            GenerationTerminationReason terminationReason,
            GenerationStage stage,
            ExecutionMode executionMode,
            int requestedAlternatives,
            int returnedAlternatives,
            int timeBudgetSeconds,
            long randomSeed,
            long snapshotConfigRevision,
            long snapshotCalendarRevision,
            long currentConfigRevision,
            boolean stale,
            int attemptCount,
            int maxAttempts,
            int duplicatesRejected,
            int invalidCandidatesRejected,
            Long timeToFirstFeasibleMs,
            Long totalDurationMs,
            Double avgPairwiseDiversityPct,
            Double minPairwiseDiversityPct,
            String failureCode,
            String safeMessage,
            Instant cancelRequestedAt,
            Instant startedAt,
            Instant completedAt,
            Instant createdAt,
            Instant updatedAt
    ) {
    }

    public record GenerationJobPageResponse(
            List<GenerationJobResponse> items,
            int page,
            int size,
            long totalElements,
            int totalPages
    ) {
    }

    public record GenerationAlternativeSummaryResponse(
            UUID alternativeId,
            String alternativeCode,
            int rank,
            long seed,
            String canonicalHash,
            String solverStatus,
            boolean optimalProven,
            boolean valid,
            int hardViolationCount,
            Long qualityScore,
            Long initialQualityScore,
            long generationDurationMs,
            int mutableLessonCount,
            int minChangedPlacements,
            double minDiversityPct,
            double avgDiversityPct,
            boolean stale,
            List<SoftPenaltyItem> qualityBreakdown
    ) {
    }

    public record GenerationAlternativeListResponse(
            UUID jobId,
            GenerationJobStatus jobStatus,
            boolean stale,
            long snapshotConfigRevision,
            long currentConfigRevision,
            List<GenerationAlternativeSummaryResponse> items
    ) {
    }

    public record AlternativePlacementsResponse(
            UUID jobId,
            UUID alternativeId,
            String alternativeCode,
            int rank,
            String canonicalHash,
            boolean stale,
            boolean valid,
            int hardViolationCount,
            Long qualityScore,
            int lessonCount,
            int periodCount,
            List<ScheduledLesson> lessons
    ) {
    }
}
