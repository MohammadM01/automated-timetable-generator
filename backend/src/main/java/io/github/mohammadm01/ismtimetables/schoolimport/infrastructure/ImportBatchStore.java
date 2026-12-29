package io.github.mohammadm01.ismtimetables.schoolimport.infrastructure;

import io.github.mohammadm01.ismtimetables.config.AppProperties;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.BatchStatus;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.ConflictMode;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.ImportBatchRecord;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.ImportCommitResult;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.ImportIssue;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.ImportPreviewSummary;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.ImportScope;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.ParsedImportPayload;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Tenant-scoped JDBC persistence store for {@code import_batches}.
 * Enforces {@code school_id} scoping on every read/write and supports {@code FOR UPDATE}
 * row locking during atomic commit.
 */
@Repository
public class ImportBatchStore {

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final String table;

    public ImportBatchStore(JdbcTemplate jdbc, ObjectMapper mapper, AppProperties appProperties) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.table = appProperties.databaseSchema() + ".import_batches";
    }

    public void insert(ImportBatchRecord r) {
        jdbc.update(
                "INSERT INTO " + table + " ("
                        + "id, school_id, academic_year_id, created_by_user_id, idempotency_key, "
                        + "file_name, content_sha256, scope, conflict_mode, base_config_revision, "
                        + "status, mapping_json, summary_json, errors_json, parsed_payload_json, "
                        + "result_json, version_lock, committed_at, expires_at, created_at, updated_at"
                        + ") VALUES (?,?,?,?,?,?,?,?,?,?,?,?::jsonb,?::jsonb,?::jsonb,?::jsonb,?::jsonb,?,?,?,?,?)",
                r.id(),
                r.schoolId(),
                r.academicYearId(),
                r.createdByUserId(),
                r.idempotencyKey(),
                truncate(r.fileName(), 200),
                r.contentSha256(),
                r.scope().name(),
                r.conflictMode().name(),
                r.baseConfigRevision(),
                r.status().name(),
                toJson(r.mapping()),
                toJson(r.summary()),
                toJson(r.errors()),
                toJson(r.payload()),
                r.result() == null ? null : toJson(r.result()),
                r.versionLock(),
                r.committedAt() == null ? null : Timestamp.from(r.committedAt()),
                Timestamp.from(r.expiresAt()),
                Timestamp.from(r.createdAt()),
                Timestamp.from(r.updatedAt())
        );
    }

    public Optional<ImportBatchRecord> findById(UUID schoolId, UUID batchId) {
        List<ImportBatchRecord> list = jdbc.query(
                "SELECT * FROM " + table + " WHERE school_id = ? AND id = ?",
                this::mapRow,
                schoolId,
                batchId
        );
        return list.stream().findFirst();
    }

    public Optional<ImportBatchRecord> findByIdForUpdate(UUID schoolId, UUID batchId) {
        List<ImportBatchRecord> list = jdbc.query(
                "SELECT * FROM " + table + " WHERE school_id = ? AND id = ? FOR UPDATE",
                this::mapRow,
                schoolId,
                batchId
        );
        return list.stream().findFirst();
    }

    public Optional<ImportBatchRecord> findByIdempotencyKey(UUID schoolId, String key) {
        List<ImportBatchRecord> list = jdbc.query(
                "SELECT * FROM " + table + " WHERE school_id = ? AND idempotency_key = ?",
                this::mapRow,
                schoolId,
                key
        );
        return list.stream().findFirst();
    }

    public List<ImportBatchRecord> listRecent(UUID schoolId, UUID academicYearId, int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 50));
        if (academicYearId != null) {
            return jdbc.query(
                    "SELECT * FROM " + table + " WHERE school_id = ? AND academic_year_id = ? "
                            + "ORDER BY created_at DESC LIMIT ?",
                    this::mapRow,
                    schoolId,
                    academicYearId,
                    safeLimit
            );
        }
        return jdbc.query(
                "SELECT * FROM " + table + " WHERE school_id = ? ORDER BY created_at DESC LIMIT ?",
                this::mapRow,
                schoolId,
                safeLimit
        );
    }

    public void updateRevalidated(
            UUID schoolId,
            UUID batchId,
            BatchStatus status,
            ConflictMode conflictMode,
            long baseConfigRevision,
            Map<String, Map<String, String>> mapping,
            ImportPreviewSummary summary,
            List<ImportIssue> errors,
            ParsedImportPayload payload,
            Instant updatedAt
    ) {
        jdbc.update(
                "UPDATE " + table + " SET status = ?, conflict_mode = ?, base_config_revision = ?, "
                        + "mapping_json = ?::jsonb, summary_json = ?::jsonb, errors_json = ?::jsonb, "
                        + "parsed_payload_json = ?::jsonb, version_lock = version_lock + 1, updated_at = ? "
                        + "WHERE school_id = ? AND id = ?",
                status.name(),
                conflictMode.name(),
                baseConfigRevision,
                toJson(mapping),
                toJson(summary),
                toJson(errors),
                toJson(payload),
                Timestamp.from(updatedAt),
                schoolId,
                batchId
        );
    }

    public void markCommitted(
            UUID schoolId,
            UUID batchId,
            String idempotencyKey,
            ImportCommitResult result,
            Instant committedAt
    ) {
        jdbc.update(
                "UPDATE " + table + " SET status = ?, idempotency_key = ?, result_json = ?::jsonb, "
                        + "parsed_payload_json = parsed_payload_json - 'rawSheets', "
                        + "committed_at = ?, version_lock = version_lock + 1, updated_at = ? "
                        + "WHERE school_id = ? AND id = ?",
                BatchStatus.COMMITTED.name(),
                idempotencyKey,
                toJson(result),
                Timestamp.from(committedAt),
                Timestamp.from(committedAt),
                schoolId,
                batchId
        );
    }

    private ImportBatchRecord mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new ImportBatchRecord(
                rs.getObject("id", UUID.class),
                rs.getObject("school_id", UUID.class),
                rs.getObject("academic_year_id", UUID.class),
                rs.getObject("created_by_user_id", UUID.class),
                rs.getString("idempotency_key"),
                rs.getString("file_name"),
                rs.getString("content_sha256"),
                ImportScope.valueOf(rs.getString("scope")),
                ConflictMode.valueOf(rs.getString("conflict_mode")),
                rs.getLong("base_config_revision"),
                BatchStatus.valueOf(rs.getString("status")),
                fromJson(rs.getString("mapping_json"), new TypeReference<>() {}),
                fromJson(rs.getString("summary_json"), ImportPreviewSummary.class),
                fromJson(rs.getString("errors_json"), new TypeReference<>() {}),
                fromJson(rs.getString("parsed_payload_json"), ParsedImportPayload.class),
                rs.getString("result_json") == null ? null : fromJson(rs.getString("result_json"), ImportCommitResult.class),
                rs.getLong("version_lock"),
                rs.getTimestamp("committed_at") == null ? null : rs.getTimestamp("committed_at").toInstant(),
                rs.getTimestamp("expires_at").toInstant(),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant()
        );
    }

    private String toJson(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize import batch payload", ex);
        }
    }

    private <T> T fromJson(String json, Class<T> type) {
        try {
            return mapper.readValue(json, type);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to deserialize import batch payload", ex);
        }
    }

    private <T> T fromJson(String json, TypeReference<T> type) {
        try {
            return mapper.readValue(json, type);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to deserialize import batch payload", ex);
        }
    }

    private static String truncate(String s, int max) {
        if (s == null) return "import.xlsx";
        return s.length() <= max ? s : s.substring(0, max);
    }
}
