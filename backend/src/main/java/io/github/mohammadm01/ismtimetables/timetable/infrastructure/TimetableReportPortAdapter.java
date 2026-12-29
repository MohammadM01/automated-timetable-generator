package io.github.mohammadm01.ismtimetables.timetable.infrastructure;

import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduledLesson;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SoftPenaltyItem;
import io.github.mohammadm01.ismtimetables.timetable.application.TimetableReportReadPort;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Tenant-scoped JDBC implementation of {@link TimetableReportReadPort}.
 * Reads immutable snapshot and display metadata directly from the selected historical
 * timetable version or generated alternative — never from mutable current configuration tables.
 */
@Component
public class TimetableReportPortAdapter implements TimetableReportReadPort {

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final String schema;

    public TimetableReportPortAdapter(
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

    @Override
    public Optional<ReportSourceData> loadVersionForSchool(UUID schoolId, UUID versionId) {
        String sql = "SELECT tv.id AS version_id, tv.source_job_id, tv.source_alternative_id, "
                + "tv.school_id, s.name AS school_name, s.address AS school_address, "
                + "s.scheduling_config_revision AS current_cfg_rev, "
                + "tv.academic_year_id, ay.label AS year_label, tv.version_number, tv.name, tv.status, "
                + "tv.snapshot_config_revision, tv.snapshot_calendar_revision, tv.canonical_hash, "
                + "tv.quality_score, tv.quality_breakdown_json::text AS breakdown_json, "
                + "tv.input_snapshot_json::text AS input_json, "
                + "tv.display_metadata_json::text AS meta_json, "
                + "tv.current_placements_json::text AS placements_json, "
                + "tv.created_by_name, tv.published_by_name, tv.published_at, tv.updated_at "
                + "FROM " + tbl("timetable_versions") + " tv "
                + "JOIN " + tbl("schools") + " s ON s.id = tv.school_id "
                + "JOIN " + tbl("academic_years") + " ay ON ay.school_id = tv.school_id AND ay.id = tv.academic_year_id "
                + "WHERE tv.school_id = ? AND tv.id = ?";
        List<ReportSourceData> rows = jdbc.query(sql, (rs, i) -> mapVersion(rs), schoolId, versionId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    @Override
    public Optional<ReportSourceData> loadAlternativeForSchool(UUID schoolId, UUID jobId, UUID alternativeId) {
        String sql = "SELECT j.id AS job_id, a.id AS alt_id, a.alternative_code, "
                + "j.school_id, s.name AS school_name, s.address AS school_address, "
                + "s.scheduling_config_revision AS current_cfg_rev, "
                + "j.academic_year_id, ay.label AS year_label, "
                + "j.snapshot_config_revision, j.snapshot_calendar_revision, "
                + "a.canonical_hash, a.quality_score, a.quality_breakdown_json::text AS breakdown_json, "
                + "j.input_snapshot_json::text AS input_json, j.display_metadata_json::text AS meta_json, "
                + "a.placements_json::text AS placements_json, "
                + "COALESCE(u.display_name, 'Principal') AS created_by_name, "
                + "COALESCE(a.created_at, j.completed_at, j.created_at) AS ts "
                + "FROM " + tbl("generation_jobs") + " j "
                + "JOIN " + tbl("generation_job_alternatives") + " a "
                + "  ON a.school_id = j.school_id AND a.job_id = j.id "
                + "JOIN " + tbl("schools") + " s ON s.id = j.school_id "
                + "JOIN " + tbl("academic_years") + " ay ON ay.school_id = j.school_id AND ay.id = j.academic_year_id "
                + "LEFT JOIN " + tbl("users") + " u ON u.id = j.requested_by_user_id "
                + "WHERE j.school_id = ? AND j.id = ? AND a.id = ?";
        List<ReportSourceData> rows = jdbc.query(sql, (rs, i) -> {
            long snapCfg = rs.getLong("snapshot_config_revision");
            long curCfg = rs.getLong("current_cfg_rev");
            return new ReportSourceData(
                    "ALTERNATIVE",
                    null,
                    rs.getObject("job_id", UUID.class),
                    rs.getObject("alt_id", UUID.class),
                    rs.getObject("school_id", UUID.class),
                    rs.getString("school_name"),
                    rs.getString("school_address"),
                    rs.getObject("academic_year_id", UUID.class),
                    rs.getString("year_label"),
                    null,
                    "Generated " + rs.getString("alternative_code"),
                    "ALTERNATIVE",
                    snapCfg,
                    rs.getLong("snapshot_calendar_revision"),
                    curCfg,
                    snapCfg != curCfg,
                    rs.getString("canonical_hash"),
                    (Long) rs.getObject("quality_score"),
                    readBreakdown(rs.getString("breakdown_json")),
                    rs.getString("input_json"),
                    rs.getString("meta_json"),
                    readLessons(rs.getString("placements_json")),
                    rs.getString("created_by_name"),
                    null,
                    null,
                    instant(rs.getTimestamp("ts"))
            );
        }, schoolId, jobId, alternativeId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    @Override
    public List<ReportSourceSummary> listSourcesForSchoolYear(UUID schoolId, UUID academicYearId) {
        List<ReportSourceSummary> out = new ArrayList<>();
        String verSql = "SELECT tv.id, tv.source_job_id, tv.source_alternative_id, tv.academic_year_id, "
                + "ay.label AS year_label, tv.version_number, tv.name, tv.status, "
                + "tv.snapshot_config_revision, s.scheduling_config_revision AS current_cfg_rev, "
                + "(tv.display_metadata_json IS NOT NULL) AS has_meta, tv.quality_score, tv.total_periods, "
                + "COALESCE(tv.published_at, tv.updated_at) AS ts "
                + "FROM " + tbl("timetable_versions") + " tv "
                + "JOIN " + tbl("schools") + " s ON s.id = tv.school_id "
                + "JOIN " + tbl("academic_years") + " ay ON ay.school_id = tv.school_id AND ay.id = tv.academic_year_id "
                + "WHERE tv.school_id = ? AND tv.academic_year_id = ? "
                + "ORDER BY CASE tv.status WHEN 'PUBLISHED' THEN 0 WHEN 'DRAFT' THEN 1 ELSE 2 END, "
                + "tv.updated_at DESC, tv.id DESC";
        out.addAll(jdbc.query(verSql, (rs, i) -> {
            long snap = rs.getLong("snapshot_config_revision");
            long cur = rs.getLong("current_cfg_rev");
            return new ReportSourceSummary(
                    "VERSION",
                    rs.getObject("id", UUID.class),
                    rs.getObject("source_job_id", UUID.class),
                    rs.getObject("source_alternative_id", UUID.class),
                    rs.getObject("academic_year_id", UUID.class),
                    rs.getString("year_label"),
                    rs.getInt("version_number"),
                    rs.getString("name"),
                    rs.getString("status"),
                    snap, cur, snap != cur,
                    rs.getBoolean("has_meta"),
                    (Long) rs.getObject("quality_score"),
                    rs.getInt("total_periods"),
                    instant(rs.getTimestamp("ts"))
            );
        }, schoolId, academicYearId));

        String altSql = "SELECT j.id AS job_id, a.id AS alt_id, a.alternative_code, j.academic_year_id, "
                + "ay.label AS year_label, j.snapshot_config_revision, s.scheduling_config_revision AS current_cfg_rev, "
                + "(j.display_metadata_json IS NOT NULL) AS has_meta, a.quality_score, "
                + "(SELECT COALESCE(SUM((p->>'durationPeriods')::int), 0) "
                + " FROM jsonb_array_elements(a.placements_json) p) AS total_periods, "
                + "COALESCE(a.created_at, j.completed_at, j.created_at) AS ts "
                + "FROM " + tbl("generation_jobs") + " j "
                + "JOIN " + tbl("generation_job_alternatives") + " a "
                + "  ON a.school_id = j.school_id AND a.job_id = j.id "
                + "JOIN " + tbl("schools") + " s ON s.id = j.school_id "
                + "JOIN " + tbl("academic_years") + " ay ON ay.school_id = j.school_id AND ay.id = j.academic_year_id "
                + "WHERE j.school_id = ? AND j.academic_year_id = ? AND j.display_metadata_json IS NOT NULL "
                + "ORDER BY COALESCE(j.completed_at, j.created_at) DESC, a.rank ASC "
                + "LIMIT 30";
        out.addAll(jdbc.query(altSql, (rs, i) -> {
            long snap = rs.getLong("snapshot_config_revision");
            long cur = rs.getLong("current_cfg_rev");
            return new ReportSourceSummary(
                    "ALTERNATIVE",
                    null,
                    rs.getObject("job_id", UUID.class),
                    rs.getObject("alt_id", UUID.class),
                    rs.getObject("academic_year_id", UUID.class),
                    rs.getString("year_label"),
                    null,
                    "Generated " + rs.getString("alternative_code"),
                    "ALTERNATIVE",
                    snap, cur, snap != cur,
                    rs.getBoolean("has_meta"),
                    (Long) rs.getObject("quality_score"),
                    rs.getInt("total_periods"),
                    instant(rs.getTimestamp("ts"))
            );
        }, schoolId, academicYearId));
        return out;
    }

    private ReportSourceData mapVersion(ResultSet rs) throws SQLException {
        long snapCfg = rs.getLong("snapshot_config_revision");
        long curCfg = rs.getLong("current_cfg_rev");
        return new ReportSourceData(
                "VERSION",
                rs.getObject("version_id", UUID.class),
                rs.getObject("source_job_id", UUID.class),
                rs.getObject("source_alternative_id", UUID.class),
                rs.getObject("school_id", UUID.class),
                rs.getString("school_name"),
                rs.getString("school_address"),
                rs.getObject("academic_year_id", UUID.class),
                rs.getString("year_label"),
                rs.getInt("version_number"),
                rs.getString("name"),
                rs.getString("status"),
                snapCfg,
                rs.getLong("snapshot_calendar_revision"),
                curCfg,
                snapCfg != curCfg,
                rs.getString("canonical_hash"),
                (Long) rs.getObject("quality_score"),
                readBreakdown(rs.getString("breakdown_json")),
                rs.getString("input_json"),
                rs.getString("meta_json"),
                readLessons(rs.getString("placements_json")),
                rs.getString("created_by_name"),
                rs.getString("published_by_name"),
                instant(rs.getTimestamp("published_at")),
                instant(rs.getTimestamp("updated_at"))
        );
    }

    private List<ScheduledLesson> readLessons(String json) {
        if (json == null || json.isBlank()) return List.of();
        return mapper.readValue(json, new TypeReference<List<ScheduledLesson>>() {});
    }

    private List<SoftPenaltyItem> readBreakdown(String json) {
        if (json == null || json.isBlank()) return List.of();
        return mapper.readValue(json, new TypeReference<List<SoftPenaltyItem>>() {});
    }

    private static Instant instant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }
}
