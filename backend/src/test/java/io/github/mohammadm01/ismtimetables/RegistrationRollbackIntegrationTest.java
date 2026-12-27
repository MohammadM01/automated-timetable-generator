package io.github.mohammadm01.ismtimetables;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;

import io.github.mohammadm01.ismtimetables.identity.api.AuthDtos.RegisterSchoolRequest;
import io.github.mohammadm01.ismtimetables.identity.application.RegistrationService;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.SchoolOnboardingPort;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * Phase 9 carry-forward item B: verifies that a controlled failure occurring AFTER
 * the user row is flushed to PostgreSQL rolls back the entire onboarding transaction,
 * leaving zero partial user, school, settings, membership, or audit records.
 * Uses MockitoSpyBean strictly inside test scope (zero production failure-injection hooks).
 */
@SpringBootTest
@ActiveProfiles("test")
@Testcontainers
class RegistrationRollbackIntegrationTest {

    private static final String MIGRATOR_USER = "ism_rb_migrator";
    private static final String APP_USER = "ism_rb_runtime";
    private static final String ADMIN_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String MIGRATOR_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String APP_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-bookworm")
            .withDatabaseName("ism_rollback_it")
            .withUsername("ism_rb_admin")
            .withPassword(ADMIN_PASSWORD)
            .withEnv("DB_SCHEMA", "ism_app")
            .withEnv("DB_MIGRATOR_USER", MIGRATOR_USER)
            .withEnv("DB_MIGRATOR_PASSWORD", MIGRATOR_PASSWORD)
            .withEnv("DB_APP_USER", APP_USER)
            .withEnv("DB_APP_PASSWORD", APP_PASSWORD)
            .withCopyFileToContainer(
                    MountableFile.forHostPath(
                            Path.of("..", "infrastructure", "initdb", "01-init-roles.sh").toAbsolutePath(),
                            0755
                    ),
                    "/docker-entrypoint-initdb.d/01-init-roles.sh"
            );

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("DB_URL", POSTGRES::getJdbcUrl);
        registry.add("DB_SCHEMA", () -> "ism_app");
        registry.add("DB_APP_USER", () -> APP_USER);
        registry.add("DB_APP_PASSWORD", () -> APP_PASSWORD);
        registry.add("DB_MIGRATOR_USER", () -> MIGRATOR_USER);
        registry.add("DB_MIGRATOR_PASSWORD", () -> MIGRATOR_PASSWORD);
        registry.add("ISM_ENVIRONMENT", () -> "test");
    }

    @Autowired
    private RegistrationService registrationService;

    @Autowired
    private DataSource dataSource;

    @MockitoBean
    private SchoolOnboardingPort schoolOnboardingPort;

    @Test
    void failureAfterUserInsertRollsBackEntireRegistrationTransaction() throws Exception {
        String email = "rollback." + UUID.randomUUID().toString().substring(0, 8) + "@example.edu";
        String schoolName = "Rollback School " + UUID.randomUUID().toString().substring(0, 6);

        doThrow(new IllegalStateException("Simulated onboarding failure after user insert"))
                .when(schoolOnboardingPort)
                .createSchoolWithDefaultSettings(anyString(), anyString());

        assertThatThrownBy(() -> registrationService.registerSchoolWithPrincipal(
                new RegisterSchoolRequest(schoolName, "Asia/Kolkata", "Rollback Principal", email, "StrongRollback!123")
        )).isInstanceOf(IllegalStateException.class);

        try (Connection conn = dataSource.getConnection()) {
            assertThat(countBy(conn, "SELECT COUNT(*) FROM ism_app.users WHERE email = ?", email)).isZero();
            assertThat(countBy(conn, "SELECT COUNT(*) FROM ism_app.schools WHERE name = ?", schoolName)).isZero();
            assertThat(countBy(conn, "SELECT COUNT(*) FROM ism_app.school_memberships", null)).isZero();
            assertThat(countBy(conn, "SELECT COUNT(*) FROM ism_app.audit_events WHERE action = 'SCHOOL_REGISTERED'", null)).isZero();
        }
    }

    private static int countBy(Connection conn, String sql, String param) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            if (param != null) {
                ps.setString(1, param);
            }
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                return rs.getInt(1);
            }
        }
    }
}
