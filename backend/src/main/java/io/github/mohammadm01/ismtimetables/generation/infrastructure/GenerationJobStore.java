package io.github.mohammadm01.ismtimetables.generation.infrastructure;

import io.github.mohammadm01.ismtimetables.generation.domain.GenerationJobStatus;
import io.github.mohammadm01.ismtimetables.generation.domain.GenerationStage;
import io.github.mohammadm01.ismtimetables.generation.domain.GenerationTerminationReason;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ExecutionMode;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduledLesson;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SoftPenaltyItem;
import io.github.mohammadm01.ismtimetables.scheduler.domain.TimetableAlternative;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Explicit PostgreSQL JDBC store for durable generation jobs, {@code FOR UPDATE SKIP LOCKED}
 * claiming, lease fencing tokens, crash recovery, and atomic alternative persistence.
 */
@Repository
public class GenerationJobStore {

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final String schema;

    public GenerationJobStore(
            JdbcTemplate jdbc,
            ObjectMapper mapper,
            @Value("${ism.app.database-schema:ism_app}") String schema
    ) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.schema = schema;
    }

    private String tbl(String name) {
        return "\"" + schema + "\"." + name;
    }

    public record JobRecord(
            UUID id,
            UUID schoolId,
            UUID academicYearId,
            UUID requestedByUserId,
            String idempotencyKey,
            String requestFingerprint,
            ExecutionMode executionMode,
            int requestedAlternatives,
            int timeBudgetSeconds,
            long randomSeed,
            long snapshotConfigRevision,
            long snapshotCalendarRevision,
            GenerationJobStatus status,
            GenerationTerminationReason terminationReason,
            GenerationStage stage,
            int attemptCount,
            int maxAttempts,
            String workerId,
            UUID leaseToken,
            Instant heartbeatAt,
            Instant leaseExpiresAt,
            Instant cancelRequestedAt,
            Instant startedAt,
            Instant completedAt,
            Instant createdAt,
            Instant updatedAt,
            int returnedAlternatives,
            int duplicatesRejected,
            int invalidCandidatesRejected,
            Long timeToFirstFeasibleMs,
            Long totalDurationMs,
            Double avgPairwiseDiversityPct,
            Double minPairwiseDiversityPct,
            String failureCode,
            String safeMessage
    ) {
    }

    public record ClaimedJob(JobRecord job, String inputSnapshotJson) {
    }

    public record AlternativeRecord(
            UUID id,
            UUID jobId,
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
            List<SoftPenaltyItem> qualityBreakdown
    ) {
    }

    public record AlternativePlacementsRecord(
            AlternativeRecord summary,
            List<ScheduledLesson> lessons
    ) {
    }

    public enum HeartbeatResult {
        CONTINUE,
        CANCEL_REQUESTED,
        LOST_LEASE
    }

    public enum CancelOutcome {
        NOT_FOUND,
        ALREADY_TERMINAL,
        CANCELLED_IMMEDIATELY,
        CANCEL_REQUESTED
    }

    public Optional<JobRecord> findByIdempotencyKey(UUID schoolId, String key) {
        String sql = "SELECT * FROM " + tbl("generation_jobs") + " WHERE school_id = ? AND idempotency_key = ?";
        List<JobRecord> rows = jdbc.query(sql, this::mapJob, schoolId, key);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    public int countActiveGlobal() {
        Integer count = jdbc.queryForObject(
                "SELECT count(*) FROM " + tbl("generation_jobs") + " WHERE status IN ('QUEUED','RUNNING','CANCEL_REQUESTED')",
                Integer.class
        );
        return count == null ? 0 : count;
    }

    public long currentConfigRevision(UUID schoolId) {
        Long rev = jdbc.queryForObject(
                "SELECT scheduling_config_revision FROM " + tbl("schools") + " WHERE id = ?",
                Long.class,
                schoolId
        );
        return rev == null ? 0L : rev;
    }

    @Transactional
    public void insertQueuedJob(
            UUID jobId,
            UUID schoolId,
            UUID academicYearId,
            UUID requestedByUserId,
            String idempotencyKey,
            String requestFingerprint,
            ExecutionMode executionMode,
            int requestedAlternatives,
            int timeBudgetSeconds,
            long randomSeed,
            long snapshotConfigRevision,
            long snapshotCalendarRevision,
            String inputSnapshotJson,
            String displayMetadataJson,
            int maxAttempts,
            Instant now
    ) {
        String sql = "INSERT INTO " + tbl("generation_jobs") + " ("
                + "id, school_id, academic_year_id, requested_by_user_id, idempotency_key, request_fingerprint, "
                + "execution_mode, requested_alternatives, time_budget_seconds, random_seed, "
                + "snapshot_config_revision, snapshot_calendar_revision, snapshot_schema_version, "
                + "input_snapshot_json, display_metadata_json, "
                + "status, stage, attempt_count, max_attempts, created_at, updated_at"
                + ") VALUES (?,?,?,?,?,?,?,?,?,?,?,?,1,CAST(? AS jsonb),CAST(? AS jsonb),'QUEUED','QUEUED',0,?,?,?)";
        jdbc.update(sql,
                jobId, schoolId, academicYearId, requestedByUserId, idempotencyKey, requestFingerprint,
                executionMode.name(), requestedAlternatives, timeBudgetSeconds, randomSeed,
                snapshotConfigRevision, snapshotCalendarRevision, inputSnapshotJson, displayMetadataJson,
                maxAttempts, ts(now), ts(now)
        );
    }

    public Optional<String> findDisplayMetadataJsonForSchool(UUID schoolId, UUID jobId) {
        String sql = "SELECT display_metadata_json::text AS meta FROM " + tbl("generation_jobs")
                + " WHERE school_id = ? AND id = ?";
        List<String> rows = jdbc.query(sql, (rs, i) -> rs.getString("meta"), schoolId, jobId);
        if (rows.isEmpty() || rows.get(0) == null) {
            return Optional.empty();
        }
        return Optional.of(rows.get(0));
    }

    public Optional<JobRecord> findJobByIdForSchool(UUID schoolId, UUID jobId) {
        String sql = "SELECT * FROM " + tbl("generation_jobs") + " WHERE school_id = ? AND id = ?";
        List<JobRecord> rows = jdbc.query(sql, this::mapJob, schoolId, jobId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    public long countJobsForSchool(UUID schoolId, UUID academicYearId, GenerationJobStatus status) {
        StringBuilder sb = new StringBuilder("SELECT count(*) FROM ").append(tbl("generation_jobs")).append(" WHERE school_id = ?");
        Object[] args = buildFilterArgs(sb, schoolId, academicYearId, status, false, 0, 0);
        Long count = jdbc.queryForObject(sb.toString(), Long.class, args);
        return count == null ? 0L : count;
    }

    public List<JobRecord> listJobsForSchool(UUID schoolId, UUID academicYearId, GenerationJobStatus status, int page, int size) {
        StringBuilder sb = new StringBuilder("SELECT * FROM ").append(tbl("generation_jobs")).append(" WHERE school_id = ?");
        Object[] args = buildFilterArgs(sb, schoolId, academicYearId, status, true, size, page * size);
        return jdbc.query(sb.toString(), this::mapJob, args);
    }

    private Object[] buildFilterArgs(
            StringBuilder sb,
            UUID schoolId,
            UUID yearId,
            GenerationJobStatus status,
            boolean withPaging,
            int limit,
            int offset
    ) {
        java.util.ArrayList<Object> params = new java.util.ArrayList<>();
        params.add(schoolId);
        if (yearId != null) {
            sb.append(" AND academic_year_id = ?");
            params.add(yearId);
        }
        if (status != null) {
            sb.append(" AND status = ?");
            params.add(status.name());
        }
        if (withPaging) {
            sb.append(" ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?");
            params.add(limit);
            params.add(offset);
        }
        return params.toArray();
    }

    /**
     * Atomically claims a specific tenant-owned job (either {@code QUEUED} or an expired-lease
     * {@code RUNNING} job below {@code max_attempts}) for immediate request-bound execution.
     */
    @Transactional
    public Optional<ClaimedJob> claimSpecificJob(
            UUID schoolId,
            UUID jobId,
            String workerId,
            UUID leaseToken,
            Instant now,
            Instant leaseExpiresAt
    ) {
        String sql = "UPDATE " + tbl("generation_jobs") + " j "
                + "SET status = 'RUNNING', "
                + "    stage = 'SOLVING', "
                + "    attempt_count = j.attempt_count + 1, "
                + "    worker_id = ?, "
                + "    lease_token = ?, "
                + "    heartbeat_at = ?, "
                + "    lease_expires_at = ?, "
                + "    started_at = COALESCE(j.started_at, ?), "
                + "    updated_at = ? "
                + "WHERE j.school_id = ? AND j.id = ? "
                + "  AND (j.status = 'QUEUED' "
                + "       OR (j.status = 'RUNNING' AND j.lease_expires_at < ? AND j.attempt_count < j.max_attempts)) "
                + "RETURNING j.*";
        List<ClaimedJob> rows = jdbc.query(sql, (rs, rowNum) ->
                        new ClaimedJob(mapJob(rs, rowNum), rs.getString("input_snapshot_json")),
                workerId, leaseToken, ts(now), ts(leaseExpiresAt), ts(now), ts(now),
                schoolId, jobId, ts(now)
        );
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    /**
     * Lightweight tenant-scoped expired-lease recovery triggered on demand by incoming API reads/executes
     * so serverless deployments without always-on schedulers never leave jobs stuck permanently.
     */
    @Transactional
    public int recoverExpiredLeasesForSchool(UUID schoolId, Instant now) {
        int cancelled = jdbc.update(
                "UPDATE " + tbl("generation_jobs")
                        + " SET status = 'CANCELLED', termination_reason = 'CANCELLED_BY_USER', stage = 'DONE',"
                        + " worker_id = NULL, lease_token = NULL, heartbeat_at = NULL, lease_expires_at = NULL,"
                        + " completed_at = ?, updated_at = ?, safe_message = 'Cancelled after worker lease expired.',"
                        + " version_lock = version_lock + 1"
                        + " WHERE school_id = ? AND status = 'CANCEL_REQUESTED' AND lease_expires_at < ?",
                ts(now), ts(now), schoolId, ts(now)
        );
        int requeued = jdbc.update(
                "UPDATE " + tbl("generation_jobs")
                        + " SET status = 'QUEUED', stage = 'QUEUED',"
                        + " worker_id = NULL, lease_token = NULL, heartbeat_at = NULL, lease_expires_at = NULL,"
                        + " updated_at = ?, version_lock = version_lock + 1"
                        + " WHERE school_id = ? AND status = 'RUNNING' AND lease_expires_at < ? AND attempt_count < max_attempts",
                ts(now), schoolId, ts(now)
        );
        int failed = jdbc.update(
                "UPDATE " + tbl("generation_jobs")
                        + " SET status = 'FAILED', termination_reason = 'WORKER_CRASH_EXHAUSTED', stage = 'DONE',"
                        + " failure_code = 'WORKER_CRASH_EXHAUSTED',"
                        + " safe_message = 'Generation failed after exceeding maximum recovery attempts.',"
                        + " worker_id = NULL, lease_token = NULL, heartbeat_at = NULL, lease_expires_at = NULL,"
                        + " completed_at = ?, updated_at = ?, version_lock = version_lock + 1"
                        + " WHERE school_id = ? AND status = 'RUNNING' AND lease_expires_at < ? AND attempt_count >= max_attempts",
                ts(now), ts(now), schoolId, ts(now)
        );
        return cancelled + requeued + failed;
    }

    @Transactional
    public Optional<ClaimedJob> claimNextJob(String workerId, UUID leaseToken, Instant now, Instant leaseExpiresAt) {
        String sql = "WITH next_job AS ("
                + "  SELECT id FROM " + tbl("generation_jobs")
                + "  WHERE status = 'QUEUED'"
                + "  ORDER BY created_at ASC, id ASC"
                + "  FOR UPDATE SKIP LOCKED"
                + "  LIMIT 1"
                + ") "
                + "UPDATE " + tbl("generation_jobs") + " j "
                + "SET status = 'RUNNING', "
                + "    stage = 'SOLVING', "
                + "    attempt_count = j.attempt_count + 1, "
                + "    worker_id = ?, "
                + "    lease_token = ?, "
                + "    heartbeat_at = ?, "
                + "    lease_expires_at = ?, "
                + "    started_at = COALESCE(j.started_at, ?), "
                + "    updated_at = ? "
                + "FROM next_job "
                + "WHERE j.id = next_job.id "
                + "RETURNING j.*";
        List<ClaimedJob> rows = jdbc.query(sql, (rs, rowNum) ->
                        new ClaimedJob(mapJob(rs, rowNum), rs.getString("input_snapshot_json")),
                workerId, leaseToken, ts(now), ts(leaseExpiresAt), ts(now), ts(now)
        );
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    @Transactional
    public HeartbeatResult heartbeatAndCheckCancel(UUID jobId, UUID leaseToken, Instant now, Instant newLeaseExpiresAt) {
        String sql = "UPDATE " + tbl("generation_jobs")
                + " SET heartbeat_at = ?, lease_expires_at = ?, updated_at = ?"
                + " WHERE id = ? AND lease_token = ? AND status IN ('RUNNING','CANCEL_REQUESTED')"
                + " RETURNING status";
        List<String> statuses = jdbc.query(sql, (rs, i) -> rs.getString("status"),
                ts(now), ts(newLeaseExpiresAt), ts(now), jobId, leaseToken);
        if (statuses.isEmpty()) {
            return HeartbeatResult.LOST_LEASE;
        }
        return "CANCEL_REQUESTED".equals(statuses.get(0))
                ? HeartbeatResult.CANCEL_REQUESTED
                : HeartbeatResult.CONTINUE;
    }

    public boolean isCancelOrLeaseLost(UUID jobId, UUID leaseToken) {
        String sql = "SELECT status, lease_token FROM " + tbl("generation_jobs") + " WHERE id = ?";
        List<String> rows = jdbc.query(sql, (rs, i) -> {
            UUID dbToken = rs.getObject("lease_token", UUID.class);
            String st = rs.getString("status");
            if (dbToken == null || !dbToken.equals(leaseToken)) return "LOST";
            if ("CANCEL_REQUESTED".equals(st) || "CANCELLED".equals(st)) return "CANCEL";
            if (!"RUNNING".equals(st)) return "LOST";
            return "OK";
        }, jobId);
        return rows.isEmpty() || !"OK".equals(rows.get(0));
    }

    @Transactional
    public CancelOutcome requestCancellation(UUID schoolId, UUID jobId, Instant now) {
        String selectSql = "SELECT status FROM " + tbl("generation_jobs")
                + " WHERE school_id = ? AND id = ? FOR UPDATE";
        List<String> rows = jdbc.query(selectSql, (rs, i) -> rs.getString("status"), schoolId, jobId);
        if (rows.isEmpty()) {
            return CancelOutcome.NOT_FOUND;
        }
        String status = rows.get(0);
        if ("QUEUED".equals(status)) {
            jdbc.update("UPDATE " + tbl("generation_jobs")
                            + " SET status = 'CANCELLED', termination_reason = 'CANCELLED_BY_USER', stage = 'DONE',"
                            + " cancel_requested_at = ?, completed_at = ?, updated_at = ?, version_lock = version_lock + 1"
                            + " WHERE school_id = ? AND id = ?",
                    ts(now), ts(now), ts(now), schoolId, jobId);
            return CancelOutcome.CANCELLED_IMMEDIATELY;
        }
        if ("RUNNING".equals(status)) {
            jdbc.update("UPDATE " + tbl("generation_jobs")
                            + " SET status = 'CANCEL_REQUESTED', cancel_requested_at = COALESCE(cancel_requested_at, ?),"
                            + " updated_at = ?, version_lock = version_lock + 1"
                            + " WHERE school_id = ? AND id = ?",
                    ts(now), ts(now), schoolId, jobId);
            return CancelOutcome.CANCEL_REQUESTED;
        }
        if ("CANCEL_REQUESTED".equals(status)) {
            return CancelOutcome.CANCEL_REQUESTED;
        }
        return CancelOutcome.ALREADY_TERMINAL;
    }

    /**
     * Atomically fences the worker lease, updates job terminal status, and persists
     * all independently validated timetable alternatives inside ONE short transaction.
     * If a stale worker calls this after lease takeover or cancellation, returns {@code false}
     * and inserts zero alternative rows.
     */
    @Transactional
    public boolean completeAtomically(
            JobRecord job,
            UUID leaseToken,
            GenerationJobStatus terminalStatus,
            GenerationTerminationReason reason,
            List<TimetableAlternative> alternatives,
            int duplicatesRejected,
            int invalidCandidatesRejected,
            long ttffMs,
            long totalDurationMs,
            Double avgDivPct,
            Double minDivPct,
            String failureCode,
            String safeMessage,
            Instant now
    ) {
        // Strict safety guard: never persist any alternative failing independent validation!
        for (TimetableAlternative alt : alternatives) {
            if (!alt.validation().valid() || alt.validation().hardViolationCount() != 0) {
                throw new IllegalStateException("Refusing to persist unvalidated or hard-violating timetable alternative.");
            }
        }

        String updateSql = "UPDATE " + tbl("generation_jobs") + " SET "
                + "status = ?, termination_reason = ?, stage = 'DONE', "
                + "completed_at = ?, updated_at = ?, lease_expires_at = NULL, "
                + "returned_alternatives = ?, duplicates_rejected = ?, invalid_candidates_rejected = ?, "
                + "time_to_first_feasible_ms = ?, total_duration_ms = ?, "
                + "avg_pairwise_diversity_pct = ?, min_pairwise_diversity_pct = ?, "
                + "failure_code = ?, safe_message = ?, version_lock = version_lock + 1 "
                + "WHERE id = ? AND lease_token = ? AND status IN ('RUNNING','CANCEL_REQUESTED')";

        int updated = jdbc.update(updateSql,
                terminalStatus.name(),
                reason != null ? reason.name() : null,
                ts(now),
                ts(now),
                alternatives.size(),
                duplicatesRejected,
                invalidCandidatesRejected,
                ttffMs > 0 ? ttffMs : null,
                totalDurationMs,
                avgDivPct != null ? round2(avgDivPct) : null,
                minDivPct != null ? round2(minDivPct) : null,
                failureCode,
                truncate(safeMessage, 400),
                job.id(),
                leaseToken
        );
        if (updated != 1) {
            return false; // Fenced! Stale worker must discard results.
        }

        if (!alternatives.isEmpty()) {
            String insSql = "INSERT INTO " + tbl("generation_job_alternatives") + " ("
                    + "id, school_id, academic_year_id, job_id, alternative_code, rank, seed, canonical_hash, "
                    + "solver_status, optimal_proven, validation_valid, hard_violation_count, "
                    + "quality_score, initial_quality_score, generation_duration_ms, "
                    + "mutable_lesson_count, min_changed_placements, min_diversity_pct, avg_diversity_pct, "
                    + "quality_breakdown_json, placements_json, created_at"
                    + ") VALUES (?,?,?,?,?,?,?,?,?,?,true,0,?,?,?,?,?,?,?,CAST(? AS jsonb),CAST(? AS jsonb),?)";

            for (TimetableAlternative alt : alternatives) {
                List<SoftPenaltyItem> breakdown = alt.validation().penaltyEvaluation() != null
                        ? alt.validation().penaltyEvaluation().breakdown()
                        : List.of();
                Long initialScore = alt.qualityReport() != null
                        ? alt.qualityReport().initialWeightedPenalty()
                        : alt.qualityScore();
                jdbc.update(insSql,
                        UUID.randomUUID(),
                        job.schoolId(),
                        job.academicYearId(),
                        job.id(),
                        alt.alternativeId(),
                        alt.rank(),
                        alt.seed(),
                        alt.canonicalHash(),
                        alt.solverStatus().name(),
                        alt.optimalProven(),
                        alt.qualityScore(),
                        initialScore,
                        Math.max(0L, alt.generationDurationNanos() / 1_000_000L),
                        alt.diversity().mutableLessonCount(),
                        alt.diversity().minChangedPlacements(),
                        round2(alt.diversity().minDiversityPercent()),
                        round2(alt.diversity().avgDiversityPercent()),
                        toJson(breakdown),
                        toJson(alt.lessons()),
                        ts(now)
                );
            }
        }
        return true;
    }

    /**
     * Recovers jobs whose worker leases expired (crash/restart recovery) with bounded attempts.
     */
    @Transactional
    public int recoverExpiredLeases(Instant now) {
        int cancelled = jdbc.update(
                "UPDATE " + tbl("generation_jobs")
                        + " SET status = 'CANCELLED', termination_reason = 'CANCELLED_BY_USER', stage = 'DONE',"
                        + " worker_id = NULL, lease_token = NULL, heartbeat_at = NULL, lease_expires_at = NULL,"
                        + " completed_at = ?, updated_at = ?, safe_message = 'Cancelled after worker lease expired.',"
                        + " version_lock = version_lock + 1"
                        + " WHERE status = 'CANCEL_REQUESTED' AND lease_expires_at < ?",
                ts(now), ts(now), ts(now)
        );
        int requeued = jdbc.update(
                "UPDATE " + tbl("generation_jobs")
                        + " SET status = 'QUEUED', stage = 'QUEUED',"
                        + " worker_id = NULL, lease_token = NULL, heartbeat_at = NULL, lease_expires_at = NULL,"
                        + " updated_at = ?, version_lock = version_lock + 1"
                        + " WHERE status = 'RUNNING' AND lease_expires_at < ? AND attempt_count < max_attempts",
                ts(now), ts(now)
        );
        int failed = jdbc.update(
                "UPDATE " + tbl("generation_jobs")
                        + " SET status = 'FAILED', termination_reason = 'WORKER_CRASH_EXHAUSTED', stage = 'DONE',"
                        + " failure_code = 'WORKER_CRASH_EXHAUSTED',"
                        + " safe_message = 'Generation failed after exceeding maximum worker recovery attempts.',"
                        + " worker_id = NULL, lease_token = NULL, heartbeat_at = NULL, lease_expires_at = NULL,"
                        + " completed_at = ?, updated_at = ?, version_lock = version_lock + 1"
                        + " WHERE status = 'RUNNING' AND lease_expires_at < ? AND attempt_count >= max_attempts",
                ts(now), ts(now), ts(now)
        );
        return cancelled + requeued + failed;
    }

    public List<AlternativeRecord> listAlternativesForSchool(UUID schoolId, UUID jobId) {
        String sql = "SELECT id, job_id, alternative_code, rank, seed, canonical_hash, solver_status, "
                + "optimal_proven, validation_valid, hard_violation_count, quality_score, initial_quality_score, "
                + "generation_duration_ms, mutable_lesson_count, min_changed_placements, min_diversity_pct, "
                + "avg_diversity_pct, quality_breakdown_json "
                + "FROM " + tbl("generation_job_alternatives")
                + " WHERE school_id = ? AND job_id = ? ORDER BY rank ASC";
        return jdbc.query(sql, this::mapAlternative, schoolId, jobId);
    }

    public Optional<AlternativePlacementsRecord> findAlternativePlacementsForSchool(
            UUID schoolId,
            UUID jobId,
            UUID alternativeId
    ) {
        String sql = "SELECT id, job_id, alternative_code, rank, seed, canonical_hash, solver_status, "
                + "optimal_proven, validation_valid, hard_violation_count, quality_score, initial_quality_score, "
                + "generation_duration_ms, mutable_lesson_count, min_changed_placements, min_diversity_pct, "
                + "avg_diversity_pct, quality_breakdown_json, placements_json "
                + "FROM " + tbl("generation_job_alternatives")
                + " WHERE school_id = ? AND job_id = ? AND id = ?";
        List<AlternativePlacementsRecord> rows = jdbc.query(sql, (rs, i) -> {
            AlternativeRecord summary = mapAlternative(rs, i);
            List<ScheduledLesson> lessons = fromJson(
                    rs.getString("placements_json"), new TypeReference<List<ScheduledLesson>>() {});
            return new AlternativePlacementsRecord(summary, lessons);
        }, schoolId, jobId, alternativeId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    private JobRecord mapJob(ResultSet rs, int rowNum) throws SQLException {
        String term = rs.getString("termination_reason");
        BigDecimal avgDiv = rs.getBigDecimal("avg_pairwise_diversity_pct");
        BigDecimal minDiv = rs.getBigDecimal("min_pairwise_diversity_pct");
        return new JobRecord(
                rs.getObject("id", UUID.class),
                rs.getObject("school_id", UUID.class),
                rs.getObject("academic_year_id", UUID.class),
                rs.getObject("requested_by_user_id", UUID.class),
                rs.getString("idempotency_key"),
                rs.getString("request_fingerprint"),
                ExecutionMode.valueOf(rs.getString("execution_mode")),
                rs.getInt("requested_alternatives"),
                rs.getInt("time_budget_seconds"),
                rs.getLong("random_seed"),
                rs.getLong("snapshot_config_revision"),
                rs.getLong("snapshot_calendar_revision"),
                GenerationJobStatus.valueOf(rs.getString("status")),
                term != null ? GenerationTerminationReason.valueOf(term) : null,
                GenerationStage.valueOf(rs.getString("stage")),
                rs.getInt("attempt_count"),
                rs.getInt("max_attempts"),
                rs.getString("worker_id"),
                rs.getObject("lease_token", UUID.class),
                toInstant(rs.getTimestamp("heartbeat_at")),
                toInstant(rs.getTimestamp("lease_expires_at")),
                toInstant(rs.getTimestamp("cancel_requested_at")),
                toInstant(rs.getTimestamp("started_at")),
                toInstant(rs.getTimestamp("completed_at")),
                toInstant(rs.getTimestamp("created_at")),
                toInstant(rs.getTimestamp("updated_at")),
                rs.getInt("returned_alternatives"),
                rs.getInt("duplicates_rejected"),
                rs.getInt("invalid_candidates_rejected"),
                (Long) rs.getObject("time_to_first_feasible_ms"),
                (Long) rs.getObject("total_duration_ms"),
                avgDiv != null ? avgDiv.doubleValue() : null,
                minDiv != null ? minDiv.doubleValue() : null,
                rs.getString("failure_code"),
                rs.getString("safe_message")
        );
    }

    private AlternativeRecord mapAlternative(ResultSet rs, int rowNum) throws SQLException {
        List<SoftPenaltyItem> breakdown = fromJson(
                rs.getString("quality_breakdown_json"), new TypeReference<List<SoftPenaltyItem>>() {});
        return new AlternativeRecord(
                rs.getObject("id", UUID.class),
                rs.getObject("job_id", UUID.class),
                rs.getString("alternative_code"),
                rs.getInt("rank"),
                rs.getLong("seed"),
                rs.getString("canonical_hash"),
                rs.getString("solver_status"),
                rs.getBoolean("optimal_proven"),
                rs.getBoolean("validation_valid"),
                rs.getInt("hard_violation_count"),
                (Long) rs.getObject("quality_score"),
                (Long) rs.getObject("initial_quality_score"),
                rs.getLong("generation_duration_ms"),
                rs.getInt("mutable_lesson_count"),
                rs.getInt("min_changed_placements"),
                rs.getBigDecimal("min_diversity_pct").doubleValue(),
                rs.getBigDecimal("avg_diversity_pct").doubleValue(),
                breakdown
        );
    }

    private String toJson(Object value) {
        return mapper.writeValueAsString(value);
    }

    private <T> T fromJson(String json, TypeReference<T> ref) {
        return mapper.readValue(json, ref);
    }

    private static Timestamp ts(Instant i) {
        return i == null ? null : Timestamp.from(i);
    }

    private static Instant toInstant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }

    private static BigDecimal round2(double v) {
        return BigDecimal.valueOf(Math.round(v * 100.0) / 100.0);
    }

    private static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }
}
