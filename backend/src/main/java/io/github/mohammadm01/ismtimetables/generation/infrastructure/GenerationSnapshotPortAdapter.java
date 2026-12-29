package io.github.mohammadm01.ismtimetables.generation.infrastructure;

import io.github.mohammadm01.ismtimetables.generation.application.GenerationSnapshotReadPort;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduledLesson;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Tenant-scoped JDBC implementation of {@link GenerationSnapshotReadPort}.
 */
@Component
public class GenerationSnapshotPortAdapter implements GenerationSnapshotReadPort {

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final String schema;

    public GenerationSnapshotPortAdapter(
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
    public Optional<AlternativeSnapshotSeed> loadAlternativeSeedForSchool(
            UUID schoolId,
            UUID jobId,
            UUID alternativeId
    ) {
        String sql = "SELECT j.id AS job_id, j.academic_year_id, j.snapshot_config_revision, "
                + "j.snapshot_calendar_revision, j.input_snapshot_json::text AS input_json, "
                + "j.display_metadata_json::text AS meta_json, "
                + "a.id AS alt_id, a.alternative_code, a.canonical_hash, a.quality_score, "
                + "a.quality_breakdown_json::text AS breakdown_json, "
                + "a.placements_json::text AS placements_json "
                + "FROM " + tbl("generation_jobs") + " j "
                + "JOIN " + tbl("generation_job_alternatives") + " a "
                + "  ON a.school_id = j.school_id AND a.job_id = j.id "
                + "WHERE j.school_id = ? AND j.id = ? AND a.id = ?";
        List<AlternativeSnapshotSeed> rows = jdbc.query(sql, (rs, i) -> {
            List<ScheduledLesson> lessons = mapper.readValue(
                    rs.getString("placements_json"), new TypeReference<List<ScheduledLesson>>() {});
            return new AlternativeSnapshotSeed(
                    rs.getObject("job_id", UUID.class),
                    rs.getObject("alt_id", UUID.class),
                    rs.getString("alternative_code"),
                    rs.getObject("academic_year_id", UUID.class),
                    rs.getLong("snapshot_config_revision"),
                    rs.getLong("snapshot_calendar_revision"),
                    rs.getString("input_json"),
                    rs.getString("meta_json"),
                    rs.getString("canonical_hash"),
                    (Long) rs.getObject("quality_score"),
                    rs.getString("breakdown_json"),
                    lessons
            );
        }, schoolId, jobId, alternativeId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    @Override
    public long currentConfigRevision(UUID schoolId) {
        Long rev = jdbc.queryForObject(
                "SELECT scheduling_config_revision FROM " + tbl("schools") + " WHERE id = ?",
                Long.class,
                schoolId
        );
        return rev == null ? 0L : rev;
    }

    @Override
    public boolean isAcademicYearActive(UUID schoolId, UUID academicYearId) {
        List<String> rows = jdbc.query(
                "SELECT status FROM " + tbl("academic_years") + " WHERE school_id = ? AND id = ?",
                (rs, i) -> rs.getString("status"),
                schoolId, academicYearId
        );
        return !rows.isEmpty() && "ACTIVE".equals(rows.get(0));
    }

    @Override
    public String findUserFullName(UUID userId) {
        List<String> rows = jdbc.query(
                "SELECT display_name FROM " + tbl("users") + " WHERE id = ?",
                (rs, i) -> rs.getString("display_name"),
                userId
        );
        return rows.isEmpty() || rows.get(0) == null ? "Principal" : rows.get(0);
    }
}
