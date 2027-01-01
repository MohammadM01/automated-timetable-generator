package io.github.mohammadm01.ismtimetables.generation.application;

import io.github.mohammadm01.ismtimetables.audit.application.AuditCommand;
import io.github.mohammadm01.ismtimetables.audit.application.AuditService;
import io.github.mohammadm01.ismtimetables.audit.domain.AuditOutcome;
import io.github.mohammadm01.ismtimetables.generation.api.GenerationJobDtos.AlternativePlacementsResponse;
import io.github.mohammadm01.ismtimetables.generation.api.GenerationJobDtos.GenerationAlternativeListResponse;
import io.github.mohammadm01.ismtimetables.generation.api.GenerationJobDtos.GenerationAlternativeSummaryResponse;
import io.github.mohammadm01.ismtimetables.generation.api.GenerationJobDtos.GenerationJobPageResponse;
import io.github.mohammadm01.ismtimetables.generation.api.GenerationJobDtos.GenerationJobResponse;
import io.github.mohammadm01.ismtimetables.generation.api.GenerationJobDtos.SubmitGenerationJobRequest;
import io.github.mohammadm01.ismtimetables.generation.domain.GenerationJobStatus;
import io.github.mohammadm01.ismtimetables.generation.domain.JobExecutionMode;
import io.github.mohammadm01.ismtimetables.generation.infrastructure.GenerationJobStore;
import io.github.mohammadm01.ismtimetables.generation.infrastructure.GenerationJobStore.AlternativePlacementsRecord;
import io.github.mohammadm01.ismtimetables.generation.infrastructure.GenerationJobStore.AlternativeRecord;
import io.github.mohammadm01.ismtimetables.generation.infrastructure.GenerationJobStore.CancelOutcome;
import io.github.mohammadm01.ismtimetables.generation.infrastructure.GenerationJobStore.JobRecord;
import io.github.mohammadm01.ismtimetables.generation.infrastructure.GenerationProperties;
import io.github.mohammadm01.ismtimetables.generation.infrastructure.GenerationWorkerManager;
import io.github.mohammadm01.ismtimetables.rooms.application.RoomOperations;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.RoomReadinessIssue;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ExecutionMode;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.SchedulingConfigOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingDisplayMetadata;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingInputSnapshot;
import io.github.mohammadm01.ismtimetables.shared.error.ApiException;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Application service managing tenant-isolated generation job submission, idempotency,
 * snapshot capture, polling, cancellation, and validated alternative retrieval.
 */
@Service
public class GenerationJobService {

    private static final SecureRandom RNG = new SecureRandom();

    private final GenerationJobStore store;
    private final SchedulingConfigOperations.SchedulingInputs schedulingInputs;
    private final RoomOperations roomOperations;
    private final GenerationProperties props;
    private final GenerationWorkerManager workerManager;
    private final AuditService auditService;
    private final ObjectMapper mapper;
    private final Clock clock;

    public GenerationJobService(
            GenerationJobStore store,
            SchedulingConfigOperations.SchedulingInputs schedulingInputs,
            RoomOperations roomOperations,
            GenerationProperties props,
            GenerationWorkerManager workerManager,
            AuditService auditService,
            ObjectMapper mapper,
            Clock clock
    ) {
        this.store = store;
        this.schedulingInputs = schedulingInputs;
        this.roomOperations = roomOperations;
        this.props = props;
        this.workerManager = workerManager;
        this.auditService = auditService;
        this.mapper = mapper;
        this.clock = clock;
    }

    @Transactional
    public GenerationJobResponse submitJob(
            AuthorizedSchool auth,
            String rawIdempotencyKey,
            SubmitGenerationJobRequest req
    ) {
        ExecutionMode mode = req.executionMode() != null
                ? req.executionMode()
                : ExecutionMode.TWO_STAGE_FEASIBILITY_THEN_OPTIMIZE;
        int requestedAlts = req.requestedAlternatives() != null ? req.requestedAlternatives() : 1;
        int budgetSeconds = req.timeBudgetSeconds() != null ? req.timeBudgetSeconds() : props.defaultTimeBudgetSeconds();
        if (budgetSeconds > props.maxTimeBudgetSeconds()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "BUDGET_EXCEEDS_LIMIT",
                    "Requested time budget exceeds maximum allowed (" + props.maxTimeBudgetSeconds() + "s).");
        }
        String idemKey = normalizeKey(rawIdempotencyKey);
        String fingerprint = computeFingerprint(req.academicYearId(), req.expectedConfigRevision(),
                requestedAlts, mode, budgetSeconds, req.randomSeed());

        // 1. Check idempotency key FIRST (scoped to authenticated school!)
        if (idemKey != null) {
            Optional<JobRecord> existing = store.findByIdempotencyKey(auth.schoolId(), idemKey);
            if (existing.isPresent()) {
                JobRecord ex = existing.get();
                if (!ex.requestFingerprint().equals(fingerprint)) {
                    throw new ApiException(HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_CONFLICT",
                            "This Idempotency-Key was already used with a different generation request.");
                }
                return toResponse(ex, store.currentConfigRevision(auth.schoolId()));
            }
        }

        // 1b. Never silently accept queued jobs when generation is intentionally disabled!
        ensureGenerationEnabled();

        // 2. Global queue overload protection (bounded queue)
        if (store.countActiveGlobal() >= props.maxQueuedGlobal()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "QUEUE_FULL",
                    "Generation queue is temporarily full. Please retry shortly.", 5L);
        }

        // 3. Validate readiness & capture immutable snapshot + safe display metadata atomically (422 => zero job row created!)
        SchedulingDisplayMetadata.SnapshotBundle bundle =
                schedulingInputs.buildSnapshotBundle(auth, req.academicYearId());
        SchedulingInputSnapshot snapshot = bundle.snapshot();
        if (!snapshot.inputsValid()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_SCHEDULING_INPUT",
                    "Scheduling configuration is incomplete or invalid: "
                            + String.join("; ", snapshot.blockingIssues()));
        }
        if (req.expectedConfigRevision() != null
                && req.expectedConfigRevision() != snapshot.schedulingConfigRevision()) {
            throw new ApiException(HttpStatus.CONFLICT, "STALE_CONFIGURATION",
                    "School configuration changed since you loaded it (expected r" + req.expectedConfigRevision()
                            + ", current r" + snapshot.schedulingConfigRevision() + "). Refresh and retry.");
        }

        // Adapt into pure immutable SchedulingProblem JSONB payload (with optional Phase F13 room enrichment)
        List<RoomReadinessIssue> roomIssues = roomOperations.checkReadiness(auth.schoolId(), req.academicYearId());
        if (!roomIssues.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_ROOM_CONFIGURATION",
                    "Room configuration has blocking issue(s): " + roomIssues.get(0).message());
        }
        SchedulingProblem baseProblem = SchedulingInputAdapter.adapt(snapshot);
        SchedulingProblem problem = RoomProblemEnricher.enrich(
                baseProblem, roomOperations.loadSnapshotData(auth.schoolId(), req.academicYearId()));
        String snapshotJson = mapper.writeValueAsString(problem);
        String displayMetadataJson = bundle.displayMetadata() != null
                ? mapper.writeValueAsString(bundle.displayMetadata())
                : null;
        long seed = req.randomSeed() != null ? req.randomSeed() : Math.abs(RNG.nextLong());
        UUID jobId = UUID.randomUUID();
        Instant now = Instant.now(clock);

        try {
            store.insertQueuedJob(
                    jobId, auth.schoolId(), req.academicYearId(), auth.userId(),
                    idemKey, fingerprint, mode, requestedAlts, budgetSeconds, seed,
                    snapshot.schedulingConfigRevision(), snapshot.calendarRevision(),
                    snapshotJson, displayMetadataJson, props.maxAttempts(), now
            );
        } catch (DuplicateKeyException ex) {
            // Re-check idempotency race vs one-active-job-per-school race!
            if (idemKey != null) {
                Optional<JobRecord> race = store.findByIdempotencyKey(auth.schoolId(), idemKey);
                if (race.isPresent()) {
                    if (!race.get().requestFingerprint().equals(fingerprint)) {
                        throw new ApiException(HttpStatus.CONFLICT, "IDEMPOTENCY_KEY_CONFLICT",
                                "This Idempotency-Key was already used with a different generation request.");
                    }
                    return toResponse(race.get(), store.currentConfigRevision(auth.schoolId()));
                }
            }
            throw new ApiException(HttpStatus.CONFLICT, "ACTIVE_JOB_EXISTS",
                    "Another timetable generation job is already active for this school.");
        }

        auditService.record(new AuditCommand(
                auth.schoolId(), auth.userId(),
                "GENERATION_JOB_SUBMITTED", "GENERATION_JOB", jobId, AuditOutcome.SUCCESS,
                Map.of("academicYearId", req.academicYearId().toString(),
                        "mode", mode.name(),
                        "requestedAlternatives", requestedAlts,
                        "configRevision", snapshot.schedulingConfigRevision())
        ));

        JobRecord saved = store.findJobByIdForSchool(auth.schoolId(), jobId).orElseThrow();
        return toResponse(saved, store.currentConfigRevision(auth.schoolId()));
    }

    public GenerationJobResponse getJob(AuthorizedSchool auth, UUID jobId) {
        store.recoverExpiredLeasesForSchool(auth.schoolId(), Instant.now(clock));
        JobRecord job = store.findJobByIdForSchool(auth.schoolId(), jobId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "JOB_NOT_FOUND",
                        "Generation job was not found."));
        return toResponse(job, store.currentConfigRevision(auth.schoolId()));
    }

    /**
     * Executes a tenant-owned generation job strictly inside the active HTTP request when
     * {@code ism.generation.execution-mode=REQUEST_BOUND}. In {@code BACKGROUND_WORKER} mode,
     * returns the current job status immediately without blocking the request thread.
     * Intentionally NOT annotated with {@code @Transactional} so zero database connection
     * is held open during CP-SAT solving.
     */
    public GenerationJobResponse executeJob(AuthorizedSchool auth, UUID jobId) {
        // Confirm tenant ownership first (never leak cross-school existence!)
        JobRecord existing = store.findJobByIdForSchool(auth.schoolId(), jobId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "JOB_NOT_FOUND",
                        "Generation job was not found."));
        if (existing.status().isTerminal()) {
            return toResponse(existing, store.currentConfigRevision(auth.schoolId()));
        }
        ensureGenerationEnabled();
        boolean executed = false;
        if (props.executionMode() == JobExecutionMode.REQUEST_BOUND) {
            executed = workerManager.executeSpecificJob(auth.schoolId(), jobId);
        } else {
            store.recoverExpiredLeasesForSchool(auth.schoolId(), Instant.now(clock));
        }
        JobRecord updated = store.findJobByIdForSchool(auth.schoolId(), jobId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "JOB_NOT_FOUND",
                        "Generation job was not found."));
        GenerationJobResponse resp = toResponse(updated, store.currentConfigRevision(auth.schoolId()));
        if (props.executionMode() == JobExecutionMode.REQUEST_BOUND
                && !executed
                && updated.status() == GenerationJobStatus.QUEUED
                && (updated.safeMessage() == null || updated.safeMessage().isBlank())) {
            return new GenerationJobResponse(
                    resp.jobId(), resp.academicYearId(), resp.status(), resp.terminationReason(), resp.stage(),
                    resp.executionMode(), resp.requestedAlternatives(), resp.returnedAlternatives(),
                    resp.timeBudgetSeconds(), resp.randomSeed(),
                    resp.snapshotConfigRevision(), resp.snapshotCalendarRevision(), resp.currentConfigRevision(),
                    resp.stale(), resp.attemptCount(), resp.maxAttempts(),
                    resp.duplicatesRejected(), resp.invalidCandidatesRejected(),
                    resp.timeToFirstFeasibleMs(), resp.totalDurationMs(),
                    resp.avgPairwiseDiversityPct(), resp.minPairwiseDiversityPct(),
                    "WORKER_BUSY",
                    "Another timetable generation is currently running. Please wait a moment or click Resume generation.",
                    resp.cancelRequestedAt(), resp.startedAt(), resp.completedAt(), resp.createdAt(), resp.updatedAt()
            );
        }
        return resp;
    }

    private void ensureGenerationEnabled() {
        // In BACKGROUND_WORKER mode, web nodes may intentionally set enabled=false while separate workers drain PostgreSQL.
        // In REQUEST_BOUND mode, the web node IS the executor, so enabled=false means no executor exists at all.
        if (!props.enabled() && props.executionMode() == JobExecutionMode.REQUEST_BOUND) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "GENERATION_DISABLED",
                    "Timetable generation is currently disabled by your administrator. "
                            + "Set GENERATION_WORKER_ENABLED=true before running schedules.", 30L);
        }
    }

    public GenerationJobPageResponse listJobs(
            AuthorizedSchool auth,
            UUID academicYearId,
            GenerationJobStatus status,
            int page,
            int size
    ) {
        store.recoverExpiredLeasesForSchool(auth.schoolId(), Instant.now(clock));
        int safePage = Math.max(0, page);
        int safeSize = Math.max(1, Math.min(50, size));
        long total = store.countJobsForSchool(auth.schoolId(), academicYearId, status);
        long currentRev = store.currentConfigRevision(auth.schoolId());
        List<GenerationJobResponse> items = store.listJobsForSchool(auth.schoolId(), academicYearId, status, safePage, safeSize)
                .stream()
                .map(j -> toResponse(j, currentRev))
                .toList();
        int totalPages = total == 0 ? 0 : (int) Math.ceil((double) total / safeSize);
        return new GenerationJobPageResponse(items, safePage, safeSize, total, totalPages);
    }

    @Transactional
    public GenerationJobResponse cancelJob(AuthorizedSchool auth, UUID jobId) {
        CancelOutcome outcome = store.requestCancellation(auth.schoolId(), jobId, Instant.now(clock));
        if (outcome == CancelOutcome.NOT_FOUND) {
            throw new ApiException(HttpStatus.NOT_FOUND, "JOB_NOT_FOUND", "Generation job was not found.");
        }
        if (outcome == CancelOutcome.ALREADY_TERMINAL) {
            throw new ApiException(HttpStatus.CONFLICT, "JOB_ALREADY_TERMINAL",
                    "This generation job has already completed and cannot be cancelled.");
        }
        auditService.record(new AuditCommand(
                auth.schoolId(), auth.userId(),
                "GENERATION_JOB_CANCEL_REQUESTED", "GENERATION_JOB", jobId, AuditOutcome.SUCCESS,
                Map.of("outcome", outcome.name())
        ));
        return getJob(auth, jobId);
    }

    public GenerationAlternativeListResponse listAlternatives(AuthorizedSchool auth, UUID jobId) {
        JobRecord job = store.findJobByIdForSchool(auth.schoolId(), jobId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "JOB_NOT_FOUND",
                        "Generation job was not found."));
        long currentRev = store.currentConfigRevision(auth.schoolId());
        boolean stale = currentRev != job.snapshotConfigRevision();
        List<AlternativeRecord> rows = store.listAlternativesForSchool(auth.schoolId(), jobId);
        List<GenerationAlternativeSummaryResponse> items = rows.stream()
                .map(a -> new GenerationAlternativeSummaryResponse(
                        a.id(), a.alternativeCode(), a.rank(), a.seed(), a.canonicalHash(),
                        a.solverStatus(), a.optimalProven(), a.valid(), a.hardViolationCount(),
                        a.qualityScore(), a.initialQualityScore(), a.generationDurationMs(),
                        a.mutableLessonCount(), a.minChangedPlacements(),
                        a.minDiversityPct(), a.avgDiversityPct(), stale, a.qualityBreakdown()
                ))
                .toList();
        return new GenerationAlternativeListResponse(
                job.id(), job.status(), stale, job.snapshotConfigRevision(), currentRev, items
        );
    }

    public AlternativePlacementsResponse getAlternativePlacements(
            AuthorizedSchool auth,
            UUID jobId,
            UUID alternativeId
    ) {
        JobRecord job = store.findJobByIdForSchool(auth.schoolId(), jobId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "JOB_NOT_FOUND",
                        "Generation job was not found."));
        AlternativePlacementsRecord rec = store.findAlternativePlacementsForSchool(auth.schoolId(), jobId, alternativeId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ALTERNATIVE_NOT_FOUND",
                        "Timetable alternative was not found."));
        long currentRev = store.currentConfigRevision(auth.schoolId());
        boolean stale = currentRev != job.snapshotConfigRevision();
        AlternativeRecord s = rec.summary();
        int periodCount = rec.lessons().stream().mapToInt(l -> l.durationPeriods()).sum();
        return new AlternativePlacementsResponse(
                job.id(), s.id(), s.alternativeCode(), s.rank(), s.canonicalHash(),
                stale, s.valid(), s.hardViolationCount(), s.qualityScore(),
                rec.lessons().size(), periodCount, rec.lessons()
        );
    }

    public SchedulingDisplayMetadata getJobDisplayMetadata(AuthorizedSchool auth, UUID jobId) {
        if (store.findJobByIdForSchool(auth.schoolId(), jobId).isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "JOB_NOT_FOUND", "Generation job was not found.");
        }
        String metaJson = store.findDisplayMetadataJsonForSchool(auth.schoolId(), jobId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "DISPLAY_METADATA_UNAVAILABLE",
                        "Historical display metadata is not available for this legacy generation job."));
        return mapper.readValue(metaJson, SchedulingDisplayMetadata.class);
    }

    private GenerationJobResponse toResponse(JobRecord j, long currentRev) {
        return new GenerationJobResponse(
                j.id(), j.academicYearId(), j.status(), j.terminationReason(), j.stage(),
                j.executionMode(), j.requestedAlternatives(), j.returnedAlternatives(),
                j.timeBudgetSeconds(), j.randomSeed(),
                j.snapshotConfigRevision(), j.snapshotCalendarRevision(), currentRev,
                currentRev != j.snapshotConfigRevision(),
                j.attemptCount(), j.maxAttempts(),
                j.duplicatesRejected(), j.invalidCandidatesRejected(),
                j.timeToFirstFeasibleMs(), j.totalDurationMs(),
                j.avgPairwiseDiversityPct(), j.minPairwiseDiversityPct(),
                j.failureCode(), j.safeMessage(),
                j.cancelRequestedAt(), j.startedAt(), j.completedAt(), j.createdAt(), j.updatedAt()
        );
    }

    private static String normalizeKey(String raw) {
        if (raw == null) return null;
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return null;
        if (trimmed.length() > 128) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_IDEMPOTENCY_KEY",
                    "Idempotency-Key must be at most 128 characters.");
        }
        return trimmed;
    }

    private static String computeFingerprint(
            UUID yearId,
            Long expectedRev,
            int alts,
            ExecutionMode mode,
            int budgetSeconds,
            Long seed
    ) {
        String canonical = yearId + "|" + expectedRev + "|" + alts + "|" + mode.name()
                + "|" + budgetSeconds + "|" + seed;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(canonical.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(64);
            for (byte b : d) {
                hex.append(Character.forDigit((b >>> 4) & 0x0F, 16));
                hex.append(Character.forDigit(b & 0x0F, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable.", ex);
        }
    }
}
