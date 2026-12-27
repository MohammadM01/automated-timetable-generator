package io.github.mohammadm01.ismtimetables.identity.application;

import io.github.mohammadm01.ismtimetables.audit.application.AuditCommand;
import io.github.mohammadm01.ismtimetables.audit.application.AuditService;
import io.github.mohammadm01.ismtimetables.audit.domain.AuditOutcome;
import io.github.mohammadm01.ismtimetables.identity.api.AuthDtos.SessionSummaryResponse;
import io.github.mohammadm01.ismtimetables.identity.domain.TenantContext;
import io.github.mohammadm01.ismtimetables.shared.error.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Lists and revokes the authenticated user's own active Spring Session JDBC sessions.
 * Projects opaque {@code primary_id} UUIDs as {@code sessionRef}; NEVER selects or
 * returns raw {@code session_id} cookie tokens.
 */
@Service
public class SessionManagementService {

    private final JdbcTemplate jdbcTemplate;
    private final AuditService auditService;
    private final Clock clock;
    private final String sessionTable;

    public SessionManagementService(
            JdbcTemplate jdbcTemplate,
            AuditService auditService,
            Clock clock,
            @Value("${ism.app.database-schema:ism_app}") String schema
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.auditService = auditService;
        this.clock = clock;
        if (!schema.matches("^[a-z_][a-z0-9_]{0,62}$")) {
            throw new IllegalArgumentException("Invalid database schema identifier");
        }
        this.sessionTable = schema + ".spring_session";
    }

    @Transactional(readOnly = true)
    public List<SessionSummaryResponse> listActiveSessions(TenantContext ctx, HttpServletRequest request) {
        HttpSession currentHttpSession = request.getSession(false);
        String currentSessionToken = currentHttpSession != null ? currentHttpSession.getId() : null;
        long nowMs = Instant.now(clock).toEpochMilli();

        String sql = "SELECT primary_id, session_id = ? AS is_current, creation_time, last_access_time, expiry_time "
                + "FROM " + sessionTable + " "
                + "WHERE principal_name = ? AND expiry_time > ? "
                + "ORDER BY last_access_time DESC";

        // session_id is compared strictly inside SQL to compute boolean `is_current` and never returned.
        return jdbcTemplate.query(
                sql,
                (rs, rowNum) -> new SessionSummaryResponse(
                        UUID.fromString(rs.getString("primary_id").trim()),
                        rs.getBoolean("is_current"),
                        Instant.ofEpochMilli(rs.getLong("creation_time")),
                        Instant.ofEpochMilli(rs.getLong("last_access_time")),
                        Instant.ofEpochMilli(rs.getLong("expiry_time"))
                ),
                currentSessionToken,
                ctx.userId().toString(),
                nowMs
        );
    }

    @Transactional
    public void revokeSession(TenantContext ctx, UUID sessionRef) {
        String deleteSql = "DELETE FROM " + sessionTable
                + " WHERE primary_id = ? AND principal_name = ?";
        int deleted = jdbcTemplate.update(deleteSql, sessionRef.toString(), ctx.userId().toString());
        if (deleted == 0) {
            // Return 404 for both unknown and foreign-user sessionRefs (zero existence leak!).
            auditService.recordIndependent(new AuditCommand(
                    ctx.schoolId(),
                    ctx.userId(),
                    "AUTH_SESSION_REVOKE_DENIED",
                    "session",
                    null,
                    AuditOutcome.DENIED,
                    Map.of("reason", "not_found_or_not_owner")
            ));
            throw new ApiException(
                    HttpStatus.NOT_FOUND,
                    "RESOURCE_NOT_FOUND",
                    "The requested resource was not found."
            );
        }

        auditService.record(new AuditCommand(
                ctx.schoolId(),
                ctx.userId(),
                "AUTH_SESSION_REVOKED",
                "session",
                sessionRef,
                AuditOutcome.SUCCESS,
                Map.of("revokedAt", Timestamp.from(Instant.now(clock)).toInstant().toString())
        ));
    }
}
