package io.github.mohammadm01.ismtimetables;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.mohammadm01.ismtimetables.config.CorrelationIdFilter;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * End-to-end foundation integration tests against a real disposable PostgreSQL 17.12
 * Testcontainer bootstrapped with the exact same role-separation script as Docker Compose.
 *
 * Covers required verification checks #1 through #15 without H2 or the local dev database.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
@Import(BackendFoundationIntegrationTest.TestProbeConfig.class)
class BackendFoundationIntegrationTest {

    private static final String POSTGRES_IMAGE = "postgres:17.12-bookworm";
    private static final String TEST_DB = "ism_timetables_it";
    private static final String TEST_SCHEMA = "ism_app";
    private static final String ADMIN_USER = "ism_it_admin";
    private static final String MIGRATOR_USER = "ism_it_migrator";
    private static final String APP_USER = "ism_it_app_runtime";
    private static final String ADMIN_PASSWORD = randomSecret();
    private static final String MIGRATOR_PASSWORD = randomSecret();
    private static final String APP_PASSWORD = randomSecret();

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(POSTGRES_IMAGE)
            .withDatabaseName(TEST_DB)
            .withUsername(ADMIN_USER)
            .withPassword(ADMIN_PASSWORD)
            .withEnv("DB_SCHEMA", TEST_SCHEMA)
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
        registry.add("DB_SCHEMA", () -> TEST_SCHEMA);
        registry.add("DB_APP_USER", () -> APP_USER);
        registry.add("DB_APP_PASSWORD", () -> APP_PASSWORD);
        registry.add("DB_MIGRATOR_USER", () -> MIGRATOR_USER);
        registry.add("DB_MIGRATOR_PASSWORD", () -> MIGRATOR_PASSWORD);
        registry.add("ISM_ENVIRONMENT", () -> "test");
    }

    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private Flyway flyway;

    @Autowired
    private MockMvc mockMvc;

    private static String randomSecret() {
        return "it_" + UUID.randomUUID().toString().replace("-", "");
    }

    // Check #1: Spring application context loads with PostgreSQL
    @Test
    void contextLoadsWithPostgreSql() throws SQLException {
        assertThat(applicationContext).isNotNull();
        try (Connection conn = dataSource.getConnection()) {
            String url = conn.getMetaData().getURL();
            assertThat(url).startsWith("jdbc:postgresql:");
            assertThat(url).doesNotContain("h2:");
        }
    }

    // Check #2: Testcontainer starts successfully with matching PG major version
    @Test
    void testcontainerRunsExpectedPostgresMajorVersion() throws SQLException {
        assertThat(POSTGRES.isRunning()).isTrue();
        try (Connection conn = dataSource.getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT version()")) {
            assertThat(rs.next()).isTrue();
            assertThat(rs.getString(1)).contains("PostgreSQL 17.");
        }
    }

    // Check #3 & #9: Runtime connectivity works as least-privilege non-superuser role
    @Test
    void runtimeRoleConnectsWithoutElevatedPrivileges() throws SQLException {
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement("""
                     SELECT current_user, r.rolsuper, r.rolcreatedb, r.rolcreaterole, r.rolbypassrls
                     FROM pg_roles r
                     WHERE r.rolname = current_user
                     """);
             ResultSet rs = ps.executeQuery()) {
            assertThat(rs.next()).isTrue();
            assertThat(rs.getString("current_user")).isEqualTo(APP_USER);
            assertThat(rs.getBoolean("rolsuper")).isFalse();
            assertThat(rs.getBoolean("rolcreatedb")).isFalse();
            assertThat(rs.getBoolean("rolcreaterole")).isFalse();
            assertThat(rs.getBoolean("rolbypassrls")).isFalse();
        }
    }

    // Check #4: Flyway executes V1 through V14 on a newly created database
    @Test
    void flywayExecutedFoundationMigrationOnFreshDatabase() {
        MigrationInfo current = flyway.info().current();
        assertThat(current).isNotNull();
        assertThat(current.getVersion().getVersion()).isEqualTo("16");
        assertThat(current.getDescription()).isEqualTo("data management and controlled deletion");
        assertThat(current.getState().isApplied()).isTrue();
        assertThat(current.getChecksum()).isNotNull();
    }

    // Check #5: Expected application schema and btree_gist extension exist
    @Test
    void expectedApplicationSchemaAndExtensionExist() throws SQLException {
        try (Connection conn = dataSource.getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement("""
                    SELECT n.nspname, pg_get_userbyid(n.nspowner) AS owner_name
                    FROM pg_namespace n
                    WHERE n.nspname = ?
                    """)) {
                ps.setString(1, TEST_SCHEMA);
                try (ResultSet rs = ps.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getString("owner_name")).isEqualTo(MIGRATOR_USER);
                }
            }
            try (Statement stmt = conn.createStatement();
                 ResultSet rs = stmt.executeQuery(
                         "SELECT extname FROM pg_extension WHERE extname = 'btree_gist'")) {
                assertThat(rs.next()).isTrue();
            }
        }
    }

    // Check #6: Flyway validation succeeds
    @Test
    void flywayValidationSucceeds() {
        flyway.validate();
    }

    // Check #7: Repeated migration is idempotent
    @Test
    void repeatedFlywayMigrationIsIdempotent() throws SQLException {
        int beforeCount = countSchemaHistoryRowsAsMigrator();
        MigrateResult result = flyway.migrate();
        assertThat(result.migrationsExecuted).isZero();
        assertThat(countSchemaHistoryRowsAsMigrator()).isEqualTo(beforeCount);
    }

    // Check #8: Hibernate does not automatically create unmigrated tables (exact Flyway V1-V3 table set)
    @Test
    void hibernateDoesNotAutoCreateApplicationTables() throws SQLException {
        java.util.List<String> tables = new java.util.ArrayList<>();
        try (Connection conn = openMigratorConnection();
             PreparedStatement ps = conn.prepareStatement("""
                     SELECT table_name
                     FROM information_schema.tables
                     WHERE table_schema = ? AND table_type = 'BASE TABLE'
                     ORDER BY table_name
                     """)) {
            ps.setString(1, TEST_SCHEMA);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    tables.add(rs.getString("table_name"));
                }
            }
        }
        assertThat(tables).containsExactlyInAnyOrder(
                "flyway_schema_history",
                "users",
                "schools",
                "school_settings",
                "school_memberships",
                "audit_events",
                "spring_session",
                "spring_session_attributes",
                "academic_years",
                "academic_terms",
                "working_day_layouts",
                "time_slots",
                "teachers",
                "teacher_workload_policies",
                "teacher_slot_preferences",
                "standards",
                "class_sections",
                "class_slot_unavailabilities",
                "subjects",
                "subject_requirements",
                "teacher_subject_eligibilities",
                "teaching_assignments",
                "scheduling_rule_profiles",
                "subject_slot_preferences",
                "locked_lessons",
                "locked_lesson_slots",
                "generation_jobs",
                "generation_job_alternatives",
                "timetable_versions",
                "timetable_revisions",
                "import_batches",
                "substitution_policies",
                "teacher_absences",
                "substitution_plans",
                "substitution_assignments",
                "room_settings",
                "rooms",
                "room_availability_overrides",
                "class_room_policies",
                "subject_room_requirements",
                "locked_lesson_rooms",
                "data_management_confirmations"
        );
    }

    // Check #9 & #10: Runtime role has USAGE but cannot perform unauthorized DDL
    @Test
    void runtimeRoleHasUsageAndCannotExecuteUnauthorizedDdl() throws SQLException {
        try (Connection conn = dataSource.getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement("""
                    SELECT has_schema_privilege(current_user, ?, 'USAGE') AS can_use,
                           has_schema_privilege(current_user, ?, 'CREATE') AS can_create
                    """)) {
                ps.setString(1, TEST_SCHEMA);
                ps.setString(2, TEST_SCHEMA);
                try (ResultSet rs = ps.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getBoolean("can_use")).isTrue();
                    assertThat(rs.getBoolean("can_create")).isFalse();
                }
            }

            try (Statement stmt = conn.createStatement()) {
                assertThatThrownBy(() ->
                        stmt.execute("CREATE TABLE " + TEST_SCHEMA + ".unauthorized_probe (id int)"))
                        .isInstanceOf(SQLException.class)
                        .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("42501"));

                assertThatThrownBy(() -> stmt.execute("CREATE SCHEMA unauthorized_schema_probe"))
                        .isInstanceOf(SQLException.class)
                        .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("42501"));

                assertThatThrownBy(() ->
                        stmt.execute("SELECT COUNT(*) FROM " + TEST_SCHEMA + ".flyway_schema_history"))
                        .isInstanceOf(SQLException.class)
                        .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("42501"));

                assertThatThrownBy(() ->
                        stmt.execute("DROP TABLE " + TEST_SCHEMA + ".flyway_schema_history"))
                        .isInstanceOf(SQLException.class)
                        .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("42501"));
            }
        }
    }

    // Check #11 & #12: Health returns 200 UP with zero leaked credentials or internals
    @Test
    void healthEndpointReturnsMinimalSanitizedStatus() throws Exception {
        MvcResult result = mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(header().exists(CorrelationIdFilter.HEADER_NAME))
                .andExpect(jsonPath("$.status").value("UP"))
                .andReturn();

        String body = result.getResponse().getContentAsString();
        assertThat(body).doesNotContainIgnoringCase("jdbc:");
        assertThat(body).doesNotContainIgnoringCase("password");
        assertThat(body).doesNotContainIgnoringCase(APP_USER);
        assertThat(body).doesNotContainIgnoringCase(MIGRATOR_USER);
        assertThat(body).doesNotContainIgnoringCase("components");
        assertThat(body).doesNotContainIgnoringCase("details");
        assertThat(body).doesNotContainIgnoringCase("diskSpace");
    }

    // Check #13: Unapproved Actuator endpoints remain inaccessible
    @Test
    void unapprovedActuatorEndpointsAreInaccessible() throws Exception {
        String[] sensitivePaths = {
                "/actuator/env",
                "/actuator/beans",
                "/actuator/heapdump",
                "/actuator/configprops",
                "/actuator/mappings",
                "/actuator/loggers"
        };
        for (String path : sensitivePaths) {
            mockMvc.perform(get(path))
                    .andExpect(status().isUnauthorized());
        }
    }

    // Check #14: Unauthenticated access to a test-only protected probe is denied
    @Test
    void unauthenticatedAccessToProtectedProbeIsDenied() throws Exception {
        mockMvc.perform(get("/test-only/protected"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().exists(CorrelationIdFilter.HEADER_NAME))
                .andExpect(result -> assertThat(result.getResponse().getContentType())
                        .startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE))
                .andExpect(jsonPath("$.errorCode").value("AUTHENTICATION_REQUIRED"))
                .andExpect(jsonPath("$.correlationId").isNotEmpty());
    }

    // Check #15: State-changing request cannot bypass CSRF protection
    @Test
    void stateChangingRequestRequiresCsrfToken() throws Exception {
        mockMvc.perform(post("/test-only/protected-action")
                        .with(user("test-principal")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("CSRF_TOKEN_INVALID"));

        mockMvc.perform(post("/test-only/protected-action")
                        .with(user("test-principal"))
                        .with(csrf()))
                .andExpect(status().isOk());
    }

    private Connection openMigratorConnection() throws SQLException {
        return DriverManager.getConnection(POSTGRES.getJdbcUrl(), MIGRATOR_USER, MIGRATOR_PASSWORD);
    }

    private int countSchemaHistoryRowsAsMigrator() throws SQLException {
        try (Connection conn = openMigratorConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(
                     "SELECT COUNT(*) FROM " + TEST_SCHEMA + ".flyway_schema_history")) {
            assertThat(rs.next()).isTrue();
            return rs.getInt(1);
        }
    }

    @TestConfiguration
    static class TestProbeConfig {

        @RestController
        static class ProtectedProbeController {

            @GetMapping("/test-only/protected")
            String protectedRead() {
                return "ok";
            }

            @PostMapping("/test-only/protected-action")
            String protectedWrite() {
                return "mutated";
            }
        }
    }
}
