package io.github.mohammadm01.ismtimetables.timetable.infrastructure;

import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduledLesson;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SoftPenaltyItem;
import io.github.mohammadm01.ismtimetables.timetable.api.TimetableDtos.TimetableVersionStatus;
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
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Tenant-scoped PostgreSQL JDBC store for Phase F6 Timetable Versions,
 * Compact Delta Revisions, Undo/Redo Branch Management, and Atomic Publication.
 */
@Repository
public class TimetableStore {

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final String schema;

    public TimetableStore(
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

    public record VersionRecord(
            UUID id,
            UUID schoolId,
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
            boolean hasDisplayMetadata,
            String canonicalHash,
            Long qualityScore,
            List<SoftPenaltyItem> qualityBreakdown,
            boolean valid,
            int hardViolationCount,
            int totalLessons,
            int totalPeriods,
            int currentRevisionNo,
            int maxRevisionNo,
            int manualEditCount,
            UUID createdByUserId,
            String createdByName,
            UUID publishedByUserId,
            String publishedByName,
            Instant publishedAt,
            Instant supersededAt,
            String publicationNote,
            Instant createdAt,
            Instant updatedAt,
            long versionLock
    ) {
    }

    public record VersionFullRecord(
            VersionRecord header,
            String inputSnapshotJson,
            String displayMetadataJson,
            List<ScheduledLesson> lessons
    ) {
    }

    public record RevisionRecord(
            UUID id,
            UUID schoolId,
            UUID versionId,
            int revisionNo,
            String actionType,
            String idempotencyKey,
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

    public int nextVersionNumberForYear(UUID schoolId, UUID academicYearId) {
        // Lock academic_years row briefly so concurrent draft/publication creates allocate unique version_number
        jdbc.queryForObject(
                "SELECT id FROM " + tbl("academic_years") + " WHERE school_id = ? AND id = ? FOR UPDATE",
                UUID.class, schoolId, academicYearId
        );
        Integer max = jdbc.queryForObject(
                "SELECT COALESCE(MAX(version_number), 0) FROM " + tbl("timetable_versions")
                        + " WHERE school_id = ? AND academic_year_id = ?",
                Integer.class, schoolId, academicYearId
        );
        return (max == null ? 0 : max) + 1;
    }

    public void insertVersion(
            UUID id,
            UUID schoolId,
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
            String inputSnapshotJson,
            String displayMetadataJson,
            String placementsJson,
            String canonicalHash,
            Long qualityScore,
            String qualityBreakdownJson,
            int totalLessons,
            int totalPeriods,
            int manualEditCount,
            UUID createdByUserId,
            String createdByName,
            UUID publishedByUserId,
            String publishedByName,
            Instant publishedAt,
            String publicationNote,
            Instant now
    ) {
        String sql = "INSERT INTO " + tbl("timetable_versions") + " ("
                + "id, school_id, academic_year_id, version_number, name, status, "
                + "source_job_id, source_alternative_id, source_alternative_code, source_version_id, "
                + "snapshot_config_revision, snapshot_calendar_revision, "
                + "input_snapshot_json, display_metadata_json, current_placements_json, "
                + "canonical_hash, quality_score, quality_breakdown_json, validation_valid, hard_violation_count, "
                + "total_lessons, total_periods, current_revision_no, max_revision_no, manual_edit_count, "
                + "created_by_user_id, created_by_name, published_by_user_id, published_by_name, "
                + "published_at, publication_note, created_at, updated_at, version_lock"
                + ") VALUES (?,?,?,?,?,?,?,?,?,?,?,?,CAST(? AS jsonb),CAST(? AS jsonb),CAST(? AS jsonb),"
                + "?,?,CAST(? AS jsonb),true,0,?,?,0,0,?,?,?,?,?,?,?,?,?,0)";
        jdbc.update(sql,
                id, schoolId, academicYearId, versionNumber, name, status.name(),
                sourceJobId, sourceAlternativeId, sourceAlternativeCode, sourceVersionId,
                snapshotConfigRevision, snapshotCalendarRevision,
                inputSnapshotJson, displayMetadataJson, placementsJson,
                canonicalHash, qualityScore, qualityBreakdownJson,
                totalLessons, totalPeriods, manualEditCount,
                createdByUserId, createdByName, publishedByUserId, publishedByName,
                ts(publishedAt), publicationNote, ts(now), ts(now)
        );
    }

    public void insertRevision(
            UUID id,
            UUID schoolId,
            UUID versionId,
            int revisionNo,
            String actionType,
            String idempotencyKey,
            String summaryMessage,
            String beforeJson,
            String afterJson,
            String canonicalHash,
            Long qualityScore,
            Long qualityDelta,
            UUID actorUserId,
            String actorName,
            Instant now
    ) {
        String sql = "INSERT INTO " + tbl("timetable_revisions") + " ("
                + "id, school_id, timetable_version_id, revision_no, action_type, idempotency_key, "
                + "is_active_branch, summary_message, before_lessons_json, after_lessons_json, "
                + "canonical_hash, quality_score, quality_delta, actor_user_id, actor_name, created_at"
                + ") VALUES (?,?,?,?,?,?,true,?,CAST(? AS jsonb),CAST(? AS jsonb),?,?,?,?,?,?)";
        jdbc.update(sql,
                id, schoolId, versionId, revisionNo, actionType, idempotencyKey,
                summaryMessage, beforeJson, afterJson, canonicalHash, qualityScore, qualityDelta,
                actorUserId, actorName, ts(now)
        );
    }

    public Optional<VersionRecord> findHeaderForSchool(UUID schoolId, UUID versionId) {
        String sql = headerSelectSql() + " WHERE school_id = ? AND id = ?";
        List<VersionRecord> rows = jdbc.query(sql, this::mapHeader, schoolId, versionId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    public Optional<VersionFullRecord> findFullForSchool(UUID schoolId, UUID versionId, boolean forUpdate) {
        String sql = "SELECT *, (display_metadata_json IS NOT NULL) AS has_meta "
                + "FROM " + tbl("timetable_versions") + " WHERE school_id = ? AND id = ?"
                + (forUpdate ? " FOR UPDATE" : "");
        List<VersionFullRecord> rows = jdbc.query(sql, this::mapFull, schoolId, versionId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    public Optional<VersionFullRecord> findCurrentPublishedForSchoolYear(UUID schoolId, UUID academicYearId) {
        String sql = "SELECT *, (display_metadata_json IS NOT NULL) AS has_meta "
                + "FROM " + tbl("timetable_versions")
                + " WHERE school_id = ? AND academic_year_id = ? AND status = 'PUBLISHED' LIMIT 1";
        List<VersionFullRecord> rows = jdbc.query(sql, this::mapFull, schoolId, academicYearId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    public List<VersionRecord> listForSchool(UUID schoolId, UUID academicYearId, TimetableVersionStatus status) {
        StringBuilder sb = new StringBuilder(headerSelectSql()).append(" WHERE school_id = ?");
        java.util.ArrayList<Object> params = new java.util.ArrayList<>();
        params.add(schoolId);
        if (academicYearId != null) {
            sb.append(" AND academic_year_id = ?");
            params.add(academicYearId);
        }
        if (status != null) {
            sb.append(" AND status = ?");
            params.add(status.name());
        }
        sb.append(" ORDER BY CASE status WHEN 'PUBLISHED' THEN 0 WHEN 'DRAFT' THEN 1 ELSE 2 END, updated_at DESC, id DESC");
        return jdbc.query(sb.toString(), this::mapHeader, params.toArray());
    }

    public Optional<String> findDisplayMetadataJsonForSchool(UUID schoolId, UUID versionId) {
        List<String> rows = jdbc.query(
                "SELECT display_metadata_json::text AS meta FROM " + tbl("timetable_versions")
                        + " WHERE school_id = ? AND id = ?",
                (rs, i) -> rs.getString("meta"),
                schoolId, versionId
        );
        return rows.isEmpty() || rows.get(0) == null ? Optional.empty() : Optional.of(rows.get(0));
    }

    public Optional<RevisionRecord> findRevisionByIdempotency(UUID schoolId, UUID versionId, String key) {
        String sql = "SELECT * FROM " + tbl("timetable_revisions")
                + " WHERE school_id = ? AND timetable_version_id = ? AND idempotency_key = ?";
        List<RevisionRecord> rows = jdbc.query(sql, this::mapRevision, schoolId, versionId, key);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    public Optional<RevisionRecord> findActiveRevision(UUID schoolId, UUID versionId, int revisionNo) {
        String sql = "SELECT * FROM " + tbl("timetable_revisions")
                + " WHERE school_id = ? AND timetable_version_id = ? AND revision_no = ? AND is_active_branch = true";
        List<RevisionRecord> rows = jdbc.query(sql, this::mapRevision, schoolId, versionId, revisionNo);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    public List<RevisionRecord> listRevisionsForSchool(UUID schoolId, UUID versionId) {
        String sql = "SELECT * FROM " + tbl("timetable_revisions")
                + " WHERE school_id = ? AND timetable_version_id = ? ORDER BY revision_no DESC";
        return jdbc.query(sql, this::mapRevision, schoolId, versionId);
    }

    public void invalidateRedoBranch(UUID schoolId, UUID versionId, int afterRevisionNo) {
        jdbc.update(
                "UPDATE " + tbl("timetable_revisions")
                        + " SET is_active_branch = false"
                        + " WHERE school_id = ? AND timetable_version_id = ? AND revision_no > ? AND is_active_branch = true",
                schoolId, versionId, afterRevisionNo
        );
    }

    public int countNextActiveRedo(UUID schoolId, UUID versionId, int currentRevisionNo) {
        Integer max = jdbc.queryForObject(
                "SELECT COALESCE(MAX(revision_no), 0) FROM " + tbl("timetable_revisions")
                        + " WHERE school_id = ? AND timetable_version_id = ? AND is_active_branch = true",
                Integer.class, schoolId, versionId
        );
        return max == null ? currentRevisionNo : max;
    }

    public boolean updateDraftState(
            UUID schoolId,
            UUID versionId,
            long expectedLock,
            String placementsJson,
            String canonicalHash,
            Long qualityScore,
            String qualityBreakdownJson,
            int totalLessons,
            int totalPeriods,
            int currentRevisionNo,
            int maxRevisionNo,
            int manualEditCount,
            Instant now
    ) {
        int rows = jdbc.update(
                "UPDATE " + tbl("timetable_versions")
                        + " SET current_placements_json = CAST(? AS jsonb), canonical_hash = ?,"
                        + " quality_score = ?, quality_breakdown_json = CAST(? AS jsonb),"
                        + " total_lessons = ?, total_periods = ?,"
                        + " current_revision_no = ?, max_revision_no = ?, manual_edit_count = ?,"
                        + " updated_at = ?, version_lock = version_lock + 1"
                        + " WHERE school_id = ? AND id = ? AND status = 'DRAFT' AND version_lock = ?",
                placementsJson, canonicalHash, qualityScore, qualityBreakdownJson,
                totalLessons, totalPeriods, currentRevisionNo, maxRevisionNo, manualEditCount,
                ts(now), schoolId, versionId, expectedLock
        );
        return rows == 1;
    }

    public boolean renameDraft(UUID schoolId, UUID versionId, long expectedLock, String newName, Instant now) {
        int rows = jdbc.update(
                "UPDATE " + tbl("timetable_versions")
                        + " SET name = ?, updated_at = ?, version_lock = version_lock + 1"
                        + " WHERE school_id = ? AND id = ? AND status = 'DRAFT' AND version_lock = ?",
                newName, ts(now), schoolId, versionId, expectedLock
        );
        return rows == 1;
    }

    public void supersedeCurrentPublished(UUID schoolId, UUID academicYearId, Instant now) {
        jdbc.update(
                "UPDATE " + tbl("timetable_versions")
                        + " SET status = 'SUPERSEDED', superseded_at = ?, updated_at = ?, version_lock = version_lock + 1"
                        + " WHERE school_id = ? AND academic_year_id = ? AND status = 'PUBLISHED'",
                ts(now), ts(now), schoolId, academicYearId
        );
    }

    private String headerSelectSql() {
        return "SELECT id, school_id, academic_year_id, version_number, name, status, "
                + "source_job_id, source_alternative_id, source_alternative_code, source_version_id, "
                + "snapshot_config_revision, snapshot_calendar_revision, "
                + "(display_metadata_json IS NOT NULL) AS has_meta, "
                + "canonical_hash, quality_score, quality_breakdown_json, validation_valid, hard_violation_count, "
                + "total_lessons, total_periods, current_revision_no, max_revision_no, manual_edit_count, "
                + "created_by_user_id, created_by_name, published_by_user_id, published_by_name, "
                + "published_at, superseded_at, publication_note, created_at, updated_at, version_lock "
                + "FROM " + tbl("timetable_versions");
    }

    private VersionRecord mapHeader(ResultSet rs, int rowNum) throws SQLException {
        List<SoftPenaltyItem> breakdown = mapper.readValue(
                rs.getString("quality_breakdown_json"), new TypeReference<List<SoftPenaltyItem>>() {});
        return new VersionRecord(
                rs.getObject("id", UUID.class),
                rs.getObject("school_id", UUID.class),
                rs.getObject("academic_year_id", UUID.class),
                rs.getInt("version_number"),
                rs.getString("name"),
                TimetableVersionStatus.valueOf(rs.getString("status")),
                rs.getObject("source_job_id", UUID.class),
                rs.getObject("source_alternative_id", UUID.class),
                rs.getString("source_alternative_code"),
                rs.getObject("source_version_id", UUID.class),
                rs.getLong("snapshot_config_revision"),
                rs.getLong("snapshot_calendar_revision"),
                rs.getBoolean("has_meta"),
                rs.getString("canonical_hash"),
                (Long) rs.getObject("quality_score"),
                breakdown,
                rs.getBoolean("validation_valid"),
                rs.getInt("hard_violation_count"),
                rs.getInt("total_lessons"),
                rs.getInt("total_periods"),
                rs.getInt("current_revision_no"),
                rs.getInt("max_revision_no"),
                rs.getInt("manual_edit_count"),
                rs.getObject("created_by_user_id", UUID.class),
                rs.getString("created_by_name"),
                rs.getObject("published_by_user_id", UUID.class),
                rs.getString("published_by_name"),
                toInstant(rs.getTimestamp("published_at")),
                toInstant(rs.getTimestamp("superseded_at")),
                rs.getString("publication_note"),
                toInstant(rs.getTimestamp("created_at")),
                toInstant(rs.getTimestamp("updated_at")),
                rs.getLong("version_lock")
        );
    }

    private VersionFullRecord mapFull(ResultSet rs, int rowNum) throws SQLException {
        VersionRecord header = mapHeader(rs, rowNum);
        List<ScheduledLesson> lessons = mapper.readValue(
                rs.getString("current_placements_json"), new TypeReference<List<ScheduledLesson>>() {});
        return new VersionFullRecord(
                header,
                rs.getString("input_snapshot_json"),
                rs.getString("display_metadata_json"),
                lessons
        );
    }

    private RevisionRecord mapRevision(ResultSet rs, int rowNum) throws SQLException {
        List<ScheduledLesson> before = mapper.readValue(
                rs.getString("before_lessons_json"), new TypeReference<List<ScheduledLesson>>() {});
        List<ScheduledLesson> after = mapper.readValue(
                rs.getString("after_lessons_json"), new TypeReference<List<ScheduledLesson>>() {});
        return new RevisionRecord(
                rs.getObject("id", UUID.class),
                rs.getObject("school_id", UUID.class),
                rs.getObject("timetable_version_id", UUID.class),
                rs.getInt("revision_no"),
                rs.getString("action_type"),
                rs.getString("idempotency_key"),
                rs.getBoolean("is_active_branch"),
                rs.getString("summary_message"),
                before,
                after,
                rs.getString("canonical_hash"),
                (Long) rs.getObject("quality_score"),
                (Long) rs.getObject("quality_delta"),
                rs.getString("actor_name"),
                toInstant(rs.getTimestamp("created_at"))
        );
    }

    private static Timestamp ts(Instant i) {
        return i == null ? null : Timestamp.from(i);
    }

    private static Instant toInstant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }
}
