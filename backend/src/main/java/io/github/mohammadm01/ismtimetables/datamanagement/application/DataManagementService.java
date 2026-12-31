package io.github.mohammadm01.ismtimetables.datamanagement.application;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import io.github.mohammadm01.ismtimetables.audit.application.AuditCommand;
import io.github.mohammadm01.ismtimetables.audit.application.AuditService;
import io.github.mohammadm01.ismtimetables.audit.domain.AuditOutcome;
import io.github.mohammadm01.ismtimetables.datamanagement.api.DataManagementDtos.*;
import io.github.mohammadm01.ismtimetables.datamanagement.domain.DataResetAction;
import io.github.mohammadm01.ismtimetables.shared.error.ApiException;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import io.github.mohammadm01.ismtimetables.shared.security.PrincipalReauthPort;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Centralized, school-scoped data management service handling summary counts,
 * two-stage server-bound confirmation tokens, controlled resets (Options A–C),
 * single-owner account deletion (Option D), and minimal append-only auditing.
 */
@Service
public class DataManagementService {

    private static final Logger log = LoggerFactory.getLogger(DataManagementService.class);
    private static final Duration CONFIRMATION_TTL = Duration.ofMinutes(10);
    private static final TypeReference<Map<String, Long>> LONG_MAP_TYPE = new TypeReference<>() {};
    private static final TypeReference<Map<String, Object>> OBJ_MAP_TYPE = new TypeReference<>() {};

    private final JdbcTemplate jdbcTemplate;
    private final PrincipalReauthPort reauthPort;
    private final AuditService auditService;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final String schema;

    public DataManagementService(
            JdbcTemplate jdbcTemplate,
            PrincipalReauthPort reauthPort,
            AuditService auditService,
            ObjectMapper objectMapper,
            Clock clock,
            @Value("${ism.app.database-schema:ism_app}") String schema
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.reauthPort = reauthPort;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
        this.clock = clock;
        if (!schema.matches("^[a-z_][a-z0-9_]{0,62}$")) {
            throw new IllegalArgumentException("Invalid database schema identifier");
        }
        this.schema = schema;
    }

    private String t(String name) {
        return schema + "." + name;
    }

    @Transactional(readOnly = true)
    public SchoolDataSummaryResponse getSummary(AuthorizedSchool school) {
        UUID sid = school.schoolId();
        String ownerEmail = reauthPort.requireActiveUserEmail(school.userId());

        Map<String, Object> schoolRow = jdbcTemplate.queryForMap(
                "SELECT name, scheduling_config_revision, data_reset_epoch FROM " + t("schools") + " WHERE id = ?",
                sid
        );

        List<AcademicYearOption> years = jdbcTemplate.query(
                "SELECT id, label, status, is_active FROM " + t("academic_years")
                        + " WHERE school_id = ? ORDER BY start_date DESC, label DESC",
                (rs, rowNum) -> new AcademicYearOption(
                        rs.getObject("id", UUID.class),
                        rs.getString("label"),
                        rs.getString("status"),
                        rs.getBoolean("is_active")
                ),
                sid
        );

        AcademicYearOption activeYear = years.stream()
                .filter(AcademicYearOption::active)
                .findFirst()
                .orElse(years.isEmpty() ? null : years.getFirst());

        long activeJobs = count(
                "SELECT count(*) FROM " + t("generation_jobs") + " WHERE school_id = ? AND status IN ('QUEUED','RUNNING')",
                sid
        );

        return new SchoolDataSummaryResponse(
                sid,
                (String) schoolRow.get("name"),
                ownerEmail,
                activeYear != null ? activeYear.label() : null,
                activeYear != null ? activeYear.id() : null,
                ((Number) schoolRow.get("scheduling_config_revision")).longValue(),
                ((Number) schoolRow.get("data_reset_epoch")).longValue(),
                years.size(),
                count("SELECT count(*) FROM " + t("teachers") + " WHERE school_id = ?", sid),
                count("SELECT count(*) FROM " + t("class_sections") + " WHERE school_id = ?", sid),
                count("SELECT count(*) FROM " + t("standards") + " WHERE school_id = ?", sid),
                count("SELECT count(*) FROM " + t("subjects") + " WHERE school_id = ?", sid),
                count("SELECT count(*) FROM " + t("rooms") + " WHERE school_id = ?", sid),
                count("SELECT count(*) FROM " + t("teaching_assignments") + " WHERE school_id = ?", sid),
                count("SELECT count(*) FROM " + t("locked_lessons") + " WHERE school_id = ?", sid),
                count("SELECT count(*) FROM " + t("generation_jobs") + " WHERE school_id = ?", sid),
                count("SELECT count(*) FROM " + t("timetable_versions") + " WHERE school_id = ? AND status = 'DRAFT'", sid),
                count("SELECT count(*) FROM " + t("timetable_versions") + " WHERE school_id = ? AND status IN ('PUBLISHED','SUPERSEDED')", sid),
                count("SELECT count(*) FROM " + t("teacher_absences") + " WHERE school_id = ?", sid),
                count("SELECT count(*) FROM " + t("substitution_plans") + " WHERE school_id = ?", sid),
                count("SELECT count(*) FROM " + t("import_batches") + " WHERE school_id = ?", sid),
                activeJobs > 0,
                years
        );
    }

    @Transactional
    public ResetPreviewResponse previewReset(AuthorizedSchool school, ResetPreviewRequest request) {
        if (request.action() == DataResetAction.ACCOUNT_DELETION) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ACTION", "Use the account deletion preview endpoint.");
        }
        UUID sid = school.schoolId();
        String ownerEmail = reauthPort.requireActiveUserEmail(school.userId());

        Map<String, Object> schoolRow = jdbcTemplate.queryForMap(
                "SELECT name, scheduling_config_revision, data_reset_epoch FROM " + t("schools") + " WHERE id = ?",
                sid
        );
        String schoolName = (String) schoolRow.get("name");
        long configRev = ((Number) schoolRow.get("scheduling_config_revision")).longValue();
        long resetEpoch = ((Number) schoolRow.get("data_reset_epoch")).longValue();

        String yearLabel = null;
        if (request.action() == DataResetAction.ACADEMIC_YEAR_RESET) {
            if (request.academicYearId() == null) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Please select an academic year to reset.");
            }
            yearLabel = requireAcademicYearLabel(sid, request.academicYearId());
        } else if (request.academicYearId() != null) {
            yearLabel = requireAcademicYearLabel(sid, request.academicYearId());
        }

        List<String> blockers = new ArrayList<>();
        long activeJobs = countActiveJobs(sid, request.action() == DataResetAction.FULL_SCHOOL_RESET ? null : request.academicYearId());
        if (activeJobs > 0) {
            blockers.add("A timetable generation job is currently queued or running. Cancel it or wait for it to finish before resetting.");
        }

        Map<String, Long> counts = computeCounts(sid, request.action(), request.academicYearId(), request.isIncludePublished(), request.isRemoveAcademicYear());
        List<String> preserved = switch (request.action()) {
            case TIMETABLES_RESET -> request.isIncludePublished()
                    ? List.of("Teachers and workload", "Classes and divisions", "Subjects and curriculum", "Teaching assignments", "Academic calendar", "Rooms and policies", "Rules and fixed periods", "School account and login")
                    : List.of("Published timetable versions", "Substitution plans", "Teachers and workload", "Classes and divisions", "Subjects and curriculum", "Teaching assignments", "Academic calendar", "Rooms and policies", "Rules and fixed periods", "School account and login");
            case ACADEMIC_YEAR_RESET -> List.of("Other academic years", "Shared school teachers", "Shared school subjects", "Shared school rooms", "School profile and settings", "School account and login");
            case FULL_SCHOOL_RESET -> List.of("Your login email and password", "School identity and name", "Authorized owner membership", "Minimal audit log", "Other schools");
            case ACCOUNT_DELETION -> List.of();
        };

        Instant now = Instant.now(clock);
        Instant expiresAt = now.plus(CONFIRMATION_TTL);
        UUID token = UUID.randomUUID();

        jdbcTemplate.update(
                "INSERT INTO " + t("data_management_confirmations")
                        + " (id, school_id, actor_user_id, action_type, target_academic_year_id, include_published, remove_academic_year,"
                        + " expected_config_revision, expected_reset_epoch, preview_counts_json, created_at, expires_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?)",
                token, sid, school.userId(), request.action().name(), request.academicYearId(),
                request.isIncludePublished(), request.isRemoveAcademicYear(),
                configRev, resetEpoch, toJson(counts), Timestamp.from(now), Timestamp.from(expiresAt)
        );

        return new ResetPreviewResponse(
                token,
                request.action(),
                sid,
                schoolName,
                ownerEmail,
                request.academicYearId(),
                yearLabel,
                request.isIncludePublished(),
                request.isRemoveAcademicYear(),
                configRev,
                resetEpoch,
                expiresAt,
                "RESET",
                schoolName,
                !blockers.isEmpty(),
                blockers,
                counts,
                preserved
        );
    }

    @Transactional
    public ResetConfirmResponse confirmReset(
            AuthorizedSchool school,
            ResetConfirmRequest request,
            String idempotencyKey
    ) {
        UUID sid = school.schoolId();
        String trimmedKey = normalizeIdempotencyKey(idempotencyKey);

        // Lock school row with FOR NO KEY UPDATE so concurrent resets serialize cleanly
        // without deadlocking REQUIRES_NEW audit_events foreign-key checks (FOR KEY SHARE).
        Map<String, Object> schoolRow = jdbcTemplate.queryForMap(
                "SELECT name, scheduling_config_revision, data_reset_epoch FROM " + t("schools") + " WHERE id = ? FOR NO KEY UPDATE",
                sid
        );
        String schoolName = (String) schoolRow.get("name");
        long currentConfigRev = ((Number) schoolRow.get("scheduling_config_revision")).longValue();
        long currentResetEpoch = ((Number) schoolRow.get("data_reset_epoch")).longValue();

        // Check idempotent replay first
        if (trimmedKey != null) {
            List<Map<String, Object>> replays = jdbcTemplate.queryForList(
                    "SELECT action_type, consumed_at, result_summary_json FROM " + t("data_management_confirmations")
                            + " WHERE school_id = ? AND idempotency_key = ? AND consumed_at IS NOT NULL",
                    sid, trimmedKey
            );
            if (!replays.isEmpty()) {
                Map<String, Object> replay = replays.getFirst();
                return new ResetConfirmResponse(
                        DataResetAction.valueOf((String) replay.get("action_type")),
                        sid,
                        "COMPLETED",
                        ((Timestamp) replay.get("consumed_at")).toInstant(),
                        currentConfigRev,
                        currentResetEpoch,
                        parseLongMap(replay.get("result_summary_json")),
                        "This reset request was already completed.",
                        true
                );
            }
        }

        // Load and validate preview token
        Map<String, Object> conf = loadAndValidateConfirmation(
                sid, school.userId(), request.confirmationToken(), currentConfigRev, currentResetEpoch, false
        );
        DataResetAction action = DataResetAction.valueOf((String) conf.get("action_type"));
        if (action == DataResetAction.ACCOUNT_DELETION) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ACTION", "Use the account deletion confirm endpoint.");
        }

        // Check typed phrase ("RESET" or exact school name)
        String typed = request.typedConfirmation().trim();
        if (!typed.equals("RESET") && !typed.equalsIgnoreCase(schoolName.trim())) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "INVALID_CONFIRMATION_PHRASE",
                    "Please type RESET or the exact school name to confirm."
            );
        }

        // Strong reauthentication with current password (never logged)
        if (!reauthPort.verifyCurrentPassword(school.userId(), request.currentPassword())) {
            auditService.recordIndependent(new AuditCommand(
                    sid, school.userId(), "SCHOOL_RESET_DENIED", "school", sid, AuditOutcome.DENIED,
                    Map.of("action", action.name(), "reason", "invalid_password")
            ));
            throw new ApiException(
                    HttpStatus.FORBIDDEN,
                    "INVALID_PASSWORD",
                    "The current password you entered is incorrect."
            );
        }

        UUID targetYearId = (UUID) conf.get("target_academic_year_id");
        boolean includePublished = Boolean.TRUE.equals(conf.get("include_published"));
        boolean removeAcademicYear = Boolean.TRUE.equals(conf.get("remove_academic_year"));

        Map<String, Long> deletedCounts = executePurgeFunction(action, sid, targetYearId, includePublished, removeAcademicYear);

        Instant completedAt = Instant.now(clock);
        jdbcTemplate.update(
                "UPDATE " + t("data_management_confirmations")
                        + " SET consumed_at = ?, result_summary_json = ?::jsonb, idempotency_key = ?"
                        + " WHERE id = ? AND school_id = ?",
                Timestamp.from(completedAt), toJson(deletedCounts), trimmedKey, request.confirmationToken(), sid
        );

        // Invalidate any other stale unconsumed preview tokens for this school
        jdbcTemplate.update(
                "DELETE FROM " + t("data_management_confirmations")
                        + " WHERE school_id = ? AND consumed_at IS NULL AND id <> ?",
                sid, request.confirmationToken()
        );

        Map<String, Object> updatedSchool = jdbcTemplate.queryForMap(
                "SELECT scheduling_config_revision, data_reset_epoch FROM " + t("schools") + " WHERE id = ?",
                sid
        );
        long newConfigRev = ((Number) updatedSchool.get("scheduling_config_revision")).longValue();
        long newResetEpoch = ((Number) updatedSchool.get("data_reset_epoch")).longValue();

        String auditAction = switch (action) {
            case TIMETABLES_RESET -> "SCHOOL_TIMETABLES_CLEARED";
            case ACADEMIC_YEAR_RESET -> "ACADEMIC_YEAR_RESET";
            case FULL_SCHOOL_RESET -> "SCHOOL_DATA_RESET";
            case ACCOUNT_DELETION -> "ACCOUNT_DELETED";
        };

        Map<String, Object> auditMeta = new LinkedHashMap<>();
        auditMeta.put("action", action.name());
        auditMeta.put("includePublished", includePublished);
        auditMeta.put("removeAcademicYear", removeAcademicYear);
        auditMeta.put("deletedCounts", deletedCounts);
        if (targetYearId != null) {
            auditMeta.put("academicYearId", targetYearId.toString());
        }
        auditService.record(new AuditCommand(sid, school.userId(), auditAction, "school", sid, AuditOutcome.SUCCESS, auditMeta));

        log.info("School data operation completed: action={} schoolId={} deletedRows={}",
                action, sid, deletedCounts.values().stream().mapToLong(Long::longValue).sum());

        String message = switch (action) {
            case TIMETABLES_RESET -> includePublished
                    ? "All generated, draft, and published timetables have been cleared. Your school setup is preserved."
                    : "Generated jobs, alternatives, and draft timetables have been cleared. Published timetables and setup are preserved.";
            case ACADEMIC_YEAR_RESET -> removeAcademicYear
                    ? "The selected academic year and all of its records have been permanently removed."
                    : "All data inside the selected academic year has been reset. Shared teachers, subjects, and rooms are preserved.";
            case FULL_SCHOOL_RESET -> "Your school data has been reset successfully. You can now set up your school again.";
            case ACCOUNT_DELETION -> "Account deleted.";
        };

        return new ResetConfirmResponse(
                action, sid, "COMPLETED", completedAt, newConfigRev, newResetEpoch, deletedCounts, message, false
        );
    }

    @Transactional
    public AccountDeletionPreviewResponse previewAccountDeletion(AuthorizedSchool school) {
        UUID sid = school.schoolId();
        UUID uid = school.userId();
        String ownerEmail = reauthPort.requireActiveUserEmail(uid);

        Map<String, Object> schoolRow = jdbcTemplate.queryForMap(
                "SELECT name, scheduling_config_revision, data_reset_epoch FROM " + t("schools") + " WHERE id = ?",
                sid
        );
        String schoolName = (String) schoolRow.get("name");
        long configRev = ((Number) schoolRow.get("scheduling_config_revision")).longValue();
        long resetEpoch = ((Number) schoolRow.get("data_reset_epoch")).longValue();

        List<String> blockers = new ArrayList<>();
        long otherSchools = count(
                "SELECT count(*) FROM " + t("school_memberships") + " WHERE user_id = ? AND school_id <> ? AND is_active = true",
                uid, sid
        );
        if (otherSchools > 0) {
            blockers.add("Your account belongs to multiple schools. Transfer or remove other school memberships before deleting your account.");
        }
        long otherMembers = count(
                "SELECT count(*) FROM " + t("school_memberships") + " WHERE school_id = ? AND user_id <> ? AND is_active = true",
                sid, uid
        );
        if (otherMembers > 0) {
            blockers.add("This school has other active members. Transfer ownership or remove other members before deleting this account.");
        }
        long activeJobs = countActiveJobs(sid, null);
        if (activeJobs > 0) {
            blockers.add("A timetable generation job is currently queued or running. Cancel it or wait for it to finish before deleting your account.");
        }

        Map<String, Long> counts = computeCounts(sid, DataResetAction.FULL_SCHOOL_RESET, null, true, true);
        counts.put("active_sessions", count("SELECT count(*) FROM " + t("spring_session") + " WHERE principal_name = ?", uid.toString()));

        Instant now = Instant.now(clock);
        Instant expiresAt = now.plus(CONFIRMATION_TTL);
        UUID token = UUID.randomUUID();

        jdbcTemplate.update(
                "INSERT INTO " + t("data_management_confirmations")
                        + " (id, school_id, actor_user_id, action_type, expected_config_revision, expected_reset_epoch, preview_counts_json, created_at, expires_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?)",
                token, sid, uid, DataResetAction.ACCOUNT_DELETION.name(),
                configRev, resetEpoch, toJson(counts), Timestamp.from(now), Timestamp.from(expiresAt)
        );

        return new AccountDeletionPreviewResponse(
                token,
                sid,
                schoolName,
                ownerEmail,
                expiresAt,
                "DELETE",
                ownerEmail,
                !blockers.isEmpty(),
                blockers,
                counts,
                List.of(
                        "All operational school records, timetables, rooms, teachers, subjects, and active sessions are permanently removed.",
                        "Your email address, display name, and password hash are erased so you can re-register with the same email later if you choose.",
                        "A minimal anonymized closure record is retained strictly for append-only audit integrity.",
                        "Point-in-time infrastructure backups managed by the database host expire according to the host's retention policy."
                )
        );
    }

    @Transactional
    public AccountDeletionConfirmResponse confirmAccountDeletion(
            AuthorizedSchool school,
            AccountDeletionConfirmRequest request
    ) {
        UUID sid = school.schoolId();
        UUID uid = school.userId();
        String ownerEmail = reauthPort.requireActiveUserEmail(uid);

        Map<String, Object> schoolRow = jdbcTemplate.queryForMap(
                "SELECT scheduling_config_revision, data_reset_epoch FROM " + t("schools") + " WHERE id = ? FOR NO KEY UPDATE",
                sid
        );
        long currentConfigRev = ((Number) schoolRow.get("scheduling_config_revision")).longValue();
        long currentResetEpoch = ((Number) schoolRow.get("data_reset_epoch")).longValue();

        loadAndValidateConfirmation(sid, uid, request.confirmationToken(), currentConfigRev, currentResetEpoch, true);

        String typed = request.typedConfirmation().trim();
        if (!typed.equals("DELETE") && !typed.equalsIgnoreCase(ownerEmail.trim())) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "INVALID_CONFIRMATION_PHRASE",
                    "Please type DELETE or your exact email address to confirm."
            );
        }

        if (!reauthPort.verifyCurrentPassword(uid, request.currentPassword())) {
            auditService.recordIndependent(new AuditCommand(
                    sid, uid, "ACCOUNT_DELETION_DENIED", "user", uid, AuditOutcome.DENIED,
                    Map.of("reason", "invalid_password")
            ));
            throw new ApiException(
                    HttpStatus.FORBIDDEN,
                    "INVALID_PASSWORD",
                    "The current password you entered is incorrect."
            );
        }

        Map<String, Long> deletedCounts;
        try {
            String json = jdbcTemplate.queryForObject(
                    "SELECT " + t("fn_delete_owner_account_and_school") + "(?, ?)::text",
                    String.class,
                    sid, uid
            );
            deletedCounts = parseLongMap(json);
        } catch (DataAccessException ex) {
            throw translatePurgeError(ex);
        }

        auditService.record(new AuditCommand(
                sid, uid, "ACCOUNT_DELETED", "user", uid, AuditOutcome.SUCCESS,
                Map.of("deletedCounts", deletedCounts)
        ));

        log.info("Owner account permanently deleted and anonymized: schoolId={} actorUserId={}", sid, uid);
        return new AccountDeletionConfirmResponse(
                "DELETED",
                Instant.now(clock),
                "Your account and all school operational data have been permanently deleted."
        );
    }

    @Transactional(readOnly = true)
    public List<DataAuditEventResponse> listAuditHistory(AuthorizedSchool school) {
        return jdbcTemplate.query(
                "SELECT id, actor_user_id, action, outcome, occurred_at, correlation_id, safe_metadata_jsonb::text AS meta "
                        + "FROM " + t("audit_events")
                        + " WHERE school_id = ? AND action IN ("
                        + "'SCHOOL_TIMETABLES_CLEARED','ACADEMIC_YEAR_RESET','SCHOOL_DATA_RESET',"
                        + "'SCHOOL_RESET_DENIED','ACCOUNT_DELETED','ACCOUNT_DELETION_DENIED',"
                        + "'TEACHER_DELETED','TEACHERS_BULK_DELETED','CLASS_DELETED','SUBJECT_DELETED','ROOM_DELETED'"
                        + ") ORDER BY occurred_at DESC LIMIT 50",
                (rs, rowNum) -> new DataAuditEventResponse(
                        rs.getObject("id", UUID.class),
                        rs.getObject("actor_user_id", UUID.class),
                        rs.getString("action"),
                        rs.getString("outcome"),
                        rs.getTimestamp("occurred_at").toInstant(),
                        rs.getString("correlation_id"),
                        parseObjMap(rs.getString("meta"))
                ),
                school.schoolId()
        );
    }

    private Map<String, Long> executePurgeFunction(
            DataResetAction action,
            UUID schoolId,
            UUID targetYearId,
            boolean includePublished,
            boolean removeAcademicYear
    ) {
        try {
            String json = switch (action) {
                case TIMETABLES_RESET -> jdbcTemplate.queryForObject(
                        "SELECT " + t("fn_purge_school_timetables") + "(?, ?, ?)::text",
                        String.class, schoolId, targetYearId, includePublished
                );
                case ACADEMIC_YEAR_RESET -> jdbcTemplate.queryForObject(
                        "SELECT " + t("fn_purge_academic_year_data") + "(?, ?, ?)::text",
                        String.class, schoolId, targetYearId, removeAcademicYear
                );
                case FULL_SCHOOL_RESET -> jdbcTemplate.queryForObject(
                        "SELECT " + t("fn_purge_school_operational_data") + "(?)::text",
                        String.class, schoolId
                );
                case ACCOUNT_DELETION -> throw new IllegalStateException("Use confirmAccountDeletion");
            };
            return parseLongMap(json);
        } catch (DataAccessException ex) {
            throw translatePurgeError(ex);
        }
    }

    private ApiException translatePurgeError(DataAccessException ex) {
        Throwable root = ex.getMostSpecificCause();
        String msg = root != null && root.getMessage() != null ? root.getMessage() : "";
        String sqlState = (root instanceof SQLException sqle) ? sqle.getSQLState() : "";
        if ("55P03".equals(sqlState) || msg.contains("ACTIVE_GENERATION_JOB")) {
            return new ApiException(
                    HttpStatus.CONFLICT,
                    "ACTIVE_GENERATION_JOB",
                    "A timetable generation job is currently queued or running. Cancel it or wait for it to finish before resetting."
            );
        }
        if (msg.contains("ACCOUNT_HAS_MULTIPLE_SCHOOLS")) {
            return new ApiException(
                    HttpStatus.CONFLICT,
                    "ACCOUNT_HAS_MULTIPLE_SCHOOLS",
                    "Your account belongs to multiple schools. Resolve other memberships before deleting this account."
            );
        }
        if (msg.contains("SCHOOL_HAS_OTHER_MEMBERS")) {
            return new ApiException(
                    HttpStatus.CONFLICT,
                    "SCHOOL_HAS_OTHER_MEMBERS",
                    "This school has other active members. Transfer ownership or remove them before deleting this account."
            );
        }
        if ("P0002".equals(sqlState)) {
            return new ApiException(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "The requested school or academic year was not found.");
        }
        throw ex;
    }

    private Map<String, Object> loadAndValidateConfirmation(
            UUID schoolId,
            UUID actorUserId,
            UUID token,
            long currentConfigRev,
            long currentResetEpoch,
            boolean expectAccountDeletion
    ) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT id, action_type, target_academic_year_id, include_published, remove_academic_year,"
                        + " expected_config_revision, expected_reset_epoch, expires_at, consumed_at"
                        + " FROM " + t("data_management_confirmations")
                        + " WHERE id = ? AND school_id = ? AND actor_user_id = ? FOR UPDATE",
                token, schoolId, actorUserId
        );
        if (rows.isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "CONFIRMATION_NOT_FOUND", "The confirmation token is invalid or no longer exists. Please preview the reset again.");
        }
        Map<String, Object> conf = rows.getFirst();
        if (conf.get("consumed_at") != null) {
            throw new ApiException(HttpStatus.CONFLICT, "CONFIRMATION_ALREADY_USED", "This confirmation token has already been used.");
        }
        Instant expiresAt = ((Timestamp) conf.get("expires_at")).toInstant();
        if (expiresAt.isBefore(Instant.now(clock))) {
            throw new ApiException(HttpStatus.GONE, "CONFIRMATION_EXPIRED", "This confirmation preview has expired. Please review and try again.");
        }
        String actionType = (String) conf.get("action_type");
        if (expectAccountDeletion && !DataResetAction.ACCOUNT_DELETION.name().equals(actionType)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ACTION", "Confirmation token does not match account deletion.");
        }
        long expectedRev = ((Number) conf.get("expected_config_revision")).longValue();
        long expectedEpoch = ((Number) conf.get("expected_reset_epoch")).longValue();
        if (expectedRev != currentConfigRev || expectedEpoch != currentResetEpoch) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "STALE_RESET_PREVIEW",
                    "School data changed after you opened the reset preview. Please close this dialog and review the updated summary."
            );
        }
        return conf;
    }

    private Map<String, Long> computeCounts(
            UUID sid,
            DataResetAction action,
            UUID yearId,
            boolean includePublished,
            boolean removeAcademicYear
    ) {
        Map<String, Long> map = new LinkedHashMap<>();
        if (action == DataResetAction.TIMETABLES_RESET) {
            if (yearId != null) {
                map.put("generation_jobs", count("SELECT count(*) FROM " + t("generation_jobs") + " WHERE school_id = ? AND academic_year_id = ?", sid, yearId));
                map.put("generation_job_alternatives", count("SELECT count(*) FROM " + t("generation_job_alternatives") + " WHERE school_id = ? AND academic_year_id = ?", sid, yearId));
                if (includePublished) {
                    map.put("timetable_versions", count("SELECT count(*) FROM " + t("timetable_versions") + " WHERE school_id = ? AND academic_year_id = ?", sid, yearId));
                    map.put("substitution_plans", count("SELECT count(*) FROM " + t("substitution_plans") + " WHERE school_id = ? AND academic_year_id = ?", sid, yearId));
                } else {
                    map.put("draft_timetables", count("SELECT count(*) FROM " + t("timetable_versions") + " WHERE school_id = ? AND academic_year_id = ? AND status = 'DRAFT'", sid, yearId));
                }
            } else {
                map.put("generation_jobs", count("SELECT count(*) FROM " + t("generation_jobs") + " WHERE school_id = ?", sid));
                map.put("generation_job_alternatives", count("SELECT count(*) FROM " + t("generation_job_alternatives") + " WHERE school_id = ?", sid));
                if (includePublished) {
                    map.put("timetable_versions", count("SELECT count(*) FROM " + t("timetable_versions") + " WHERE school_id = ?", sid));
                    map.put("substitution_plans", count("SELECT count(*) FROM " + t("substitution_plans") + " WHERE school_id = ?", sid));
                } else {
                    map.put("draft_timetables", count("SELECT count(*) FROM " + t("timetable_versions") + " WHERE school_id = ? AND status = 'DRAFT'", sid));
                }
            }
            return map;
        }
        if (action == DataResetAction.ACADEMIC_YEAR_RESET && yearId != null) {
            map.put("standards", count("SELECT count(*) FROM " + t("standards") + " WHERE school_id = ? AND academic_year_id = ?", sid, yearId));
            map.put("class_sections", count("SELECT count(*) FROM " + t("class_sections") + " WHERE school_id = ? AND academic_year_id = ?", sid, yearId));
            map.put("working_day_layouts", count("SELECT count(*) FROM " + t("working_day_layouts") + " WHERE school_id = ? AND academic_year_id = ?", sid, yearId));
            map.put("time_slots", count("SELECT count(*) FROM " + t("time_slots") + " WHERE school_id = ? AND academic_year_id = ?", sid, yearId));
            map.put("subject_requirements", count("SELECT count(*) FROM " + t("subject_requirements") + " WHERE school_id = ? AND academic_year_id = ?", sid, yearId));
            map.put("teaching_assignments", count("SELECT count(*) FROM " + t("teaching_assignments") + " WHERE school_id = ? AND academic_year_id = ?", sid, yearId));
            map.put("locked_lessons", count("SELECT count(*) FROM " + t("locked_lessons") + " WHERE school_id = ? AND academic_year_id = ?", sid, yearId));
            map.put("generation_jobs", count("SELECT count(*) FROM " + t("generation_jobs") + " WHERE school_id = ? AND academic_year_id = ?", sid, yearId));
            map.put("timetable_versions", count("SELECT count(*) FROM " + t("timetable_versions") + " WHERE school_id = ? AND academic_year_id = ?", sid, yearId));
            map.put("teacher_absences", count("SELECT count(*) FROM " + t("teacher_absences") + " WHERE school_id = ? AND academic_year_id = ?", sid, yearId));
            map.put("substitution_plans", count("SELECT count(*) FROM " + t("substitution_plans") + " WHERE school_id = ? AND academic_year_id = ?", sid, yearId));
            map.put("import_batches", count("SELECT count(*) FROM " + t("import_batches") + " WHERE school_id = ? AND academic_year_id = ?", sid, yearId));
            if (removeAcademicYear) {
                map.put("academic_years", 1L);
            }
            return map;
        }
        // FULL_SCHOOL_RESET
        map.put("teachers", count("SELECT count(*) FROM " + t("teachers") + " WHERE school_id = ?", sid));
        map.put("academic_years", count("SELECT count(*) FROM " + t("academic_years") + " WHERE school_id = ?", sid));
        map.put("standards", count("SELECT count(*) FROM " + t("standards") + " WHERE school_id = ?", sid));
        map.put("class_sections", count("SELECT count(*) FROM " + t("class_sections") + " WHERE school_id = ?", sid));
        map.put("subjects", count("SELECT count(*) FROM " + t("subjects") + " WHERE school_id = ?", sid));
        map.put("rooms", count("SELECT count(*) FROM " + t("rooms") + " WHERE school_id = ?", sid));
        map.put("teaching_assignments", count("SELECT count(*) FROM " + t("teaching_assignments") + " WHERE school_id = ?", sid));
        map.put("locked_lessons", count("SELECT count(*) FROM " + t("locked_lessons") + " WHERE school_id = ?", sid));
        map.put("generation_jobs", count("SELECT count(*) FROM " + t("generation_jobs") + " WHERE school_id = ?", sid));
        map.put("timetable_versions", count("SELECT count(*) FROM " + t("timetable_versions") + " WHERE school_id = ?", sid));
        map.put("teacher_absences", count("SELECT count(*) FROM " + t("teacher_absences") + " WHERE school_id = ?", sid));
        map.put("substitution_plans", count("SELECT count(*) FROM " + t("substitution_plans") + " WHERE school_id = ?", sid));
        map.put("import_batches", count("SELECT count(*) FROM " + t("import_batches") + " WHERE school_id = ?", sid));
        return map;
    }

    private String requireAcademicYearLabel(UUID schoolId, UUID yearId) {
        List<String> labels = jdbcTemplate.query(
                "SELECT label FROM " + t("academic_years") + " WHERE school_id = ? AND id = ?",
                (rs, rowNum) -> rs.getString("label"),
                schoolId, yearId
        );
        if (labels.isEmpty()) {
            throw new ApiException(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "The selected academic year was not found.");
        }
        return labels.getFirst();
    }

    private long countActiveJobs(UUID schoolId, UUID yearId) {
        if (yearId == null) {
            return count("SELECT count(*) FROM " + t("generation_jobs") + " WHERE school_id = ? AND status IN ('QUEUED','RUNNING')", schoolId);
        }
        return count("SELECT count(*) FROM " + t("generation_jobs") + " WHERE school_id = ? AND academic_year_id = ? AND status IN ('QUEUED','RUNNING')", schoolId, yearId);
    }

    private long count(String sql, Object... args) {
        Long val = jdbcTemplate.queryForObject(sql, Long.class, args);
        return val != null ? val : 0L;
    }

    private String normalizeIdempotencyKey(String key) {
        if (key == null || key.isBlank()) {
            return null;
        }
        String trimmed = key.trim();
        return trimmed.length() > 128 ? trimmed.substring(0, 128) : trimmed;
    }

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize JSON", ex);
        }
    }

    private Map<String, Long> parseLongMap(Object jsonObj) {
        if (jsonObj == null) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(jsonObj.toString(), LONG_MAP_TYPE);
        } catch (Exception ex) {
            return Map.of();
        }
    }

    private Map<String, Object> parseObjMap(Object jsonObj) {
        if (jsonObj == null) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(jsonObj.toString(), OBJ_MAP_TYPE);
        } catch (Exception ex) {
            return Map.of();
        }
    }
}
