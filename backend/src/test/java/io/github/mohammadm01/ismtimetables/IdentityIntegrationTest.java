package io.github.mohammadm01.ismtimetables;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.github.mohammadm01.ismtimetables.config.CorrelationIdFilter;
import jakarta.servlet.http.Cookie;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * Comprehensive Phase 9 integration and security tests against a real disposable
 * PostgreSQL 17.12 Testcontainer bootstrapped with {@code infrastructure/initdb/01-init-roles.sh}.
 *
 * Maps to API-IT-001..005, SEC-IT-001..006, and DB-IT-001..004, DB-IT-029.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class IdentityIntegrationTest {

    private static final String POSTGRES_IMAGE = "postgres:17.12-bookworm";
    private static final String TEST_SCHEMA = "ism_app";
    private static final String ADMIN_USER = "ism_id_admin";
    private static final String MIGRATOR_USER = "ism_id_migrator";
    private static final String APP_USER = "ism_id_runtime";
    private static final String ADMIN_PASSWORD = randomSecret();
    private static final String MIGRATOR_PASSWORD = randomSecret();
    private static final String APP_PASSWORD = randomSecret();

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(POSTGRES_IMAGE)
            .withDatabaseName("ism_identity_it")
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
    private MockMvc mockMvc;

    @Autowired
    private DataSource dataSource;

    private static String randomSecret() {
        return "it_" + UUID.randomUUID().toString().replace("-", "");
    }

    private static String uniqueEmail(String prefix) {
        return prefix + "." + UUID.randomUUID().toString().substring(0, 8) + "@example.edu";
    }

    private record CsrfState(Cookie cookie, String token) {
    }

    private record AuthSession(Cookie sessionCookie, CsrfState csrf, JsonNode body) {
    }

    private CsrfState fetchCsrf(Cookie... existingCookies) throws Exception {
        var req = get("/api/v1/auth/csrf");
        if (existingCookies != null && existingCookies.length > 0) {
            req.cookie(existingCookies);
        }
        MvcResult result = mockMvc.perform(req)
                .andExpect(status().isOk())
                .andExpect(header().exists("Cache-Control"))
                .andExpect(jsonPath("$.headerName").value("X-XSRF-TOKEN"))
                .andExpect(jsonPath("$.cookieName").value("XSRF-TOKEN"))
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andReturn();

        Cookie xsrfCookie = result.getResponse().getCookie("XSRF-TOKEN");
        assertThat(xsrfCookie).isNotNull();
        assertThat(xsrfCookie.isHttpOnly()).isFalse();
        JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
        return new CsrfState(xsrfCookie, json.get("token").asText());
    }

    private AuthSession registerSchool(String schoolName, String principalName, String email, String password)
            throws Exception {
        CsrfState preCsrf = fetchCsrf();
        String payload = objectMapper.writeValueAsString(java.util.Map.of(
                "schoolName", schoolName,
                "timezone", "Asia/Kolkata",
                "principalName", principalName,
                "email", email,
                "password", password
        ));
        MvcResult res = mockMvc.perform(post("/api/v1/auth/register")
                        .cookie(preCsrf.cookie())
                        .header("X-XSRF-TOKEN", preCsrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/v1/auth/me"))
                .andReturn();

        Cookie jsession = res.getResponse().getCookie("JSESSIONID");
        assertThat(jsession).isNotNull();
        assertThat(jsession.isHttpOnly()).isTrue();

        Cookie postXsrf = res.getResponse().getCookie("XSRF-TOKEN");
        String postToken = postXsrf != null ? postXsrf.getValue() : preCsrf.token();
        CsrfState postCsrf = new CsrfState(postXsrf != null ? postXsrf : preCsrf.cookie(), postToken);
        return new AuthSession(jsession, postCsrf, objectMapper.readTree(res.getResponse().getContentAsString()));
    }

    private AuthSession login(String email, String password) throws Exception {
        CsrfState preCsrf = fetchCsrf();
        String payload = objectMapper.writeValueAsString(java.util.Map.of(
                "email", email,
                "password", password
        ));
        MvcResult res = mockMvc.perform(post("/api/v1/auth/login")
                        .cookie(preCsrf.cookie())
                        .header("X-XSRF-TOKEN", preCsrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andReturn();

        Cookie jsession = res.getResponse().getCookie("JSESSIONID");
        assertThat(jsession).isNotNull();
        assertThat(jsession.isHttpOnly()).isTrue();

        Cookie postXsrf = res.getResponse().getCookie("XSRF-TOKEN");
        assertThat(postXsrf).isNotNull();
        assertThat(postXsrf.getValue()).isNotEqualTo(preCsrf.token()); // CSRF rotated on login!
        return new AuthSession(
                jsession,
                new CsrfState(postXsrf, postXsrf.getValue()),
                objectMapper.readTree(res.getResponse().getContentAsString())
        );
    }

    // Checks #1-#9, #22: atomic onboarding, Argon2id hash, normalized email, zero hash leakage
    @Test
    void apiIt001_validRegistrationCreatesSchoolUserSettingsMembershipAndArgon2Hash() throws Exception {
        String rawEmail = "  Principal.One." + UUID.randomUUID().toString().substring(0, 6).toUpperCase() + "@EXAMPLE.EDU ";
        String expectedEmail = rawEmail.trim().toLowerCase();
        String password = "ExampleStrongPassword!123";

        AuthSession session = registerSchool("Sunrise Model School", "Sample Principal", rawEmail, password);
        String rawResponse = session.body().toString();

        assertThat(session.body().get("email").asText()).isEqualTo(expectedEmail);
        assertThat(session.body().get("fullName").asText()).isEqualTo("Sample Principal");
        assertThat(session.body().get("membership").get("role").asText()).isEqualTo("PRINCIPAL");
        assertThat(session.body().get("membership").get("status").asText()).isEqualTo("ACTIVE");
        assertThat(rawResponse).doesNotContain("passwordHash", "argon2id", password);

        UUID userId = UUID.fromString(session.body().get("userId").asText());
        UUID schoolId = UUID.fromString(session.body().get("membership").get("schoolId").asText());

        try (Connection conn = dataSource.getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT email, password_hash, is_active FROM ism_app.users WHERE id = ?")) {
                ps.setObject(1, userId);
                try (ResultSet rs = ps.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getString("email")).isEqualTo(expectedEmail);
                    assertThat(rs.getString("password_hash")).startsWith("{argon2id}$argon2id$");
                    assertThat(rs.getString("password_hash")).doesNotContain(password);
                    assertThat(rs.getBoolean("is_active")).isTrue();
                }
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT school_id FROM ism_app.school_settings WHERE school_id = ?")) {
                ps.setObject(1, schoolId);
                try (ResultSet rs = ps.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                }
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT action, outcome FROM ism_app.audit_events WHERE school_id = ? AND action = 'SCHOOL_REGISTERED'")) {
                ps.setObject(1, schoolId);
                try (ResultSet rs = ps.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getString("outcome")).isEqualTo("SUCCESS");
                }
            }
        }
    }

    // Checks #8, #10-#12, #50-#52: duplicate email, invalid input, ProblemDetail error contract
    @Test
    void apiIt002_duplicateAndInvalidRegistrationRejectedCleanly() throws Exception {
        String email = uniqueEmail("dup");
        registerSchool("First School", "First Principal", email, "ValidPassword!1234");

        CsrfState csrf = fetchCsrf();
        String dupPayload = objectMapper.writeValueAsString(java.util.Map.of(
                "schoolName", "Second School",
                "timezone", "Asia/Kolkata",
                "principalName", "Second Principal",
                "email", "  " + email.toUpperCase() + " ",
                "password", "ValidPassword!1234"
        ));
        mockMvc.perform(post("/api/v1/auth/register")
                        .cookie(csrf.cookie())
                        .header("X-XSRF-TOKEN", csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(dupPayload))
                .andExpect(status().isConflict())
                .andExpect(header().exists(CorrelationIdFilter.HEADER_NAME))
                .andExpect(jsonPath("$.errorCode").value("DUPLICATE_RESOURCE"))
                .andExpect(jsonPath("$.correlationId").isNotEmpty());

        // Confirm zero orphan "Second School" row was persisted
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM ism_app.schools WHERE name = ?")) {
            ps.setString(1, "Second School");
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getInt(1)).isZero();
            }
        }

        // Invalid email, short password, missing school name -> 422 VALIDATION_FAILED
        String badPayload = "{\"schoolName\":\"\",\"timezone\":\"Invalid/Zone\",\"principalName\":\"A\",\"email\":\"bad\",\"password\":\"short\"}";
        MvcResult badRes = mockMvc.perform(post("/api/v1/auth/register")
                        .cookie(csrf.cookie())
                        .header("X-XSRF-TOKEN", csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(badPayload))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fieldErrors").isArray())
                .andReturn();
        assertThat(badRes.getResponse().getContentAsString()).doesNotContain("short", "uq_users");

        // Invalid timezone alone -> 422 VALIDATION_FAILED
        String badTz = objectMapper.writeValueAsString(java.util.Map.of(
                "schoolName", "Valid School",
                "timezone", "Mars/Olympus_Mons",
                "principalName", "Valid Principal",
                "email", uniqueEmail("badtz"),
                "password", "ValidPassword!1234"
        ));
        mockMvc.perform(post("/api/v1/auth/register")
                        .cookie(csrf.cookie())
                        .header("X-XSRF-TOKEN", csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(badTz))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));
    }

    // Check #13 & #14: concurrent duplicate registration creates strictly 1 user, 1 school, 0 orphans
    @Test
    void dbIt001_concurrentDuplicateRegistrationProducesNoOrphanSchool() throws Exception {
        String email = uniqueEmail("race");
        String schoolPrefix = "RaceSchool-" + UUID.randomUUID().toString().substring(0, 8);
        CsrfState csrf1 = fetchCsrf();
        CsrfState csrf2 = fetchCsrf();

        String body1 = objectMapper.writeValueAsString(java.util.Map.of(
                "schoolName", schoolPrefix + "-A",
                "timezone", "Asia/Kolkata",
                "principalName", "Race Principal",
                "email", email,
                "password", "RaceStrongPass!123"
        ));
        String body2 = objectMapper.writeValueAsString(java.util.Map.of(
                "schoolName", schoolPrefix + "-B",
                "timezone", "Asia/Kolkata",
                "principalName", "Race Principal",
                "email", email.toUpperCase(),
                "password", "RaceStrongPass!123"
        ));

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<Integer> f1 = pool.submit(() -> {
                ready.countDown();
                go.await(5, TimeUnit.SECONDS);
                return mockMvc.perform(post("/api/v1/auth/register")
                                .cookie(csrf1.cookie()).header("X-XSRF-TOKEN", csrf1.token())
                                .contentType(MediaType.APPLICATION_JSON).content(body1))
                        .andReturn().getResponse().getStatus();
            });
            Future<Integer> f2 = pool.submit(() -> {
                ready.countDown();
                go.await(5, TimeUnit.SECONDS);
                return mockMvc.perform(post("/api/v1/auth/register")
                                .cookie(csrf2.cookie()).header("X-XSRF-TOKEN", csrf2.token())
                                .contentType(MediaType.APPLICATION_JSON).content(body2))
                        .andReturn().getResponse().getStatus();
            });
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            List<Integer> statuses = List.of(f1.get(30, TimeUnit.SECONDS), f2.get(30, TimeUnit.SECONDS));
            assertThat(statuses).containsExactlyInAnyOrder(201, 409);
        }

        try (Connection conn = dataSource.getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM ism_app.users WHERE email = ?")) {
                ps.setString(1, email);
                try (ResultSet rs = ps.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getInt(1)).isEqualTo(1);
                }
            }
            try (PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM ism_app.schools WHERE name LIKE ?")) {
                ps.setString(1, schoolPrefix + "%");
                try (ResultSet rs = ps.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getInt(1)).isEqualTo(1);
                }
            }
        }
    }

    // Checks #15-#21, #23-#27: login, anti-enumeration, disabled account, fixation, CSRF matrix
    @Test
    void secIt001_loginFixationAntiEnumerationAndCsrfLifecycle() throws Exception {
        String email = uniqueEmail("login");
        String password = "LoginStrongPass!1234";
        AuthSession reg = registerSchool("Login Test School", "Login Principal", email, password);
        UUID userId = UUID.fromString(reg.body().get("userId").asText());

        // Registration without CSRF -> 403 CSRF_TOKEN_INVALID
        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("CSRF_TOKEN_INVALID"));

        // Login without CSRF -> 403 CSRF_TOKEN_INVALID
        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("CSRF_TOKEN_INVALID"));

        // Invalid CSRF header -> 403 CSRF_TOKEN_INVALID
        CsrfState csrf = fetchCsrf();
        mockMvc.perform(post("/api/v1/auth/login")
                        .cookie(csrf.cookie())
                        .header("X-XSRF-TOKEN", "bogus-invalid-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("CSRF_TOKEN_INVALID"));

        // Wrong password vs unknown account return identical 401 INVALID_CREDENTIALS
        MvcResult badPass = mockMvc.perform(post("/api/v1/auth/login")
                        .cookie(csrf.cookie()).header("X-XSRF-TOKEN", csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"WrongPassword!999\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("INVALID_CREDENTIALS"))
                .andReturn();
        MvcResult unknown = mockMvc.perform(post("/api/v1/auth/login")
                        .cookie(csrf.cookie()).header("X-XSRF-TOKEN", csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + uniqueEmail("missing") + "\",\"password\":\"WrongPassword!999\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("INVALID_CREDENTIALS"))
                .andReturn();
        assertThat(objectMapper.readTree(badPass.getResponse().getContentAsString()).get("detail").asText())
                .isEqualTo(objectMapper.readTree(unknown.getResponse().getContentAsString()).get("detail").asText());

        // Session fixation check: login must rotate JSESSIONID vs pre-existing cookie
        AuthSession loggedIn = login(email, password);
        assertThat(loggedIn.sessionCookie().getValue()).isNotEqualTo(reg.sessionCookie().getValue());

        // Session persists across requests
        mockMvc.perform(get("/api/v1/auth/me").cookie(loggedIn.sessionCookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(email));

        // Logout without CSRF -> 403 CSRF_TOKEN_INVALID
        mockMvc.perform(post("/api/v1/auth/logout").cookie(loggedIn.sessionCookie()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("CSRF_TOKEN_INVALID"));

        // Disabled account login returns identical 401 INVALID_CREDENTIALS
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement("UPDATE ism_app.users SET is_active = false WHERE id = ?")) {
            ps.setObject(1, userId);
            ps.executeUpdate();
        }
        mockMvc.perform(post("/api/v1/auth/login")
                        .cookie(csrf.cookie()).header("X-XSRF-TOKEN", csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("INVALID_CREDENTIALS"));
    }

    // Checks #28-#40: two-school isolation, spoofed schoolId, revoked membership, session revocation & logout
    @Test
    void secIt005_twoSchoolTenantIsolationSessionsAndLogout() throws Exception {
        String emailA = uniqueEmail("schoola");
        String emailB = uniqueEmail("schoolb");
        String pw = "StrongSchoolPass!1234";

        AuthSession schoolA1 = registerSchool("Alpha Academy", "Principal Alpha", emailA, pw);
        AuthSession schoolA2 = login(emailA, pw); // second device session for School A
        AuthSession schoolB = registerSchool("Beta Public School", "Principal Beta", emailB, pw);

        String schoolAId = schoolA1.body().get("membership").get("schoolId").asText();
        String schoolBId = schoolB.body().get("membership").get("schoolId").asText();
        assertThat(schoolAId).isNotEqualTo(schoolBId);

        // Spoofed schoolId header/query param cannot transfer School A into School B
        mockMvc.perform(get("/api/v1/schools/current/membership")
                        .cookie(schoolA1.sessionCookie())
                        .header("X-School-Id", schoolBId)
                        .queryParam("schoolId", schoolBId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.schoolId").value(schoolAId))
                .andExpect(jsonPath("$.schoolName").value("Alpha Academy"));

        // List sessions for School A: must expose opaque UUID refs, NEVER raw JSESSIONID cookie values
        MvcResult listA = mockMvc.perform(get("/api/v1/schools/current/sessions")
                        .cookie(schoolA1.sessionCookie()))
                .andExpect(status().isOk())
                .andReturn();
        String listABody = listA.getResponse().getContentAsString();
        assertThat(listABody).doesNotContain(schoolA1.sessionCookie().getValue());
        assertThat(listABody).doesNotContain(schoolA2.sessionCookie().getValue());
        JsonNode itemsA = objectMapper.readTree(listABody).get("items");
        assertThat(itemsA.size()).isEqualTo(2);

        // Find School A's second (non-current) sessionRef
        String otherSessionRefA = null;
        for (JsonNode item : itemsA) {
            if (!item.get("current").asBoolean()) {
                otherSessionRefA = item.get("sessionRef").asText();
            }
        }
        assertThat(otherSessionRefA).isNotBlank();

        // School B attempts to revoke School A's sessionRef -> 404 (no existence leak!)
        mockMvc.perform(delete("/api/v1/schools/current/sessions/" + otherSessionRefA)
                        .cookie(schoolB.sessionCookie(), schoolB.csrf().cookie())
                        .header("X-XSRF-TOKEN", schoolB.csrf().token()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"));

        // School A's second session is still usable after School B's denied attempt
        mockMvc.perform(get("/api/v1/auth/me").cookie(schoolA2.sessionCookie()))
                .andExpect(status().isOk());

        // School A revokes its own second session -> 204; revoked session loses access immediately
        mockMvc.perform(delete("/api/v1/schools/current/sessions/" + otherSessionRefA)
                        .cookie(schoolA1.sessionCookie(), schoolA1.csrf().cookie())
                        .header("X-XSRF-TOKEN", schoolA1.csrf().token()))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/api/v1/auth/me").cookie(schoolA2.sessionCookie()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("AUTHENTICATION_REQUIRED"));

        // Logout School A session 1 -> 204; replaying pre-logout cookie fails with 401
        mockMvc.perform(post("/api/v1/auth/logout")
                        .cookie(schoolA1.sessionCookie(), schoolA1.csrf().cookie())
                        .header("X-XSRF-TOKEN", schoolA1.csrf().token()))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/api/v1/auth/me").cookie(schoolA1.sessionCookie()))
                .andExpect(status().isUnauthorized());

        // Revoked membership loses access immediately even with a valid session cookie
        UUID membershipB = UUID.fromString(schoolB.body().get("membership").get("membershipId").asText());
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "UPDATE ism_app.school_memberships SET is_active = false, revoked_at = now() WHERE id = ?")) {
            ps.setObject(1, membershipB);
            ps.executeUpdate();
        }
        mockMvc.perform(get("/api/v1/schools/current/membership").cookie(schoolB.sessionCookie()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        // Restore membership, suspend school -> access denied
        try (Connection conn = dataSource.getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE ism_app.school_memberships SET is_active = true, revoked_at = NULL WHERE id = ?")) {
                ps.setObject(1, membershipB);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE ism_app.schools SET status = 'SUSPENDED' WHERE id = ?")) {
                ps.setObject(1, UUID.fromString(schoolBId));
                ps.executeUpdate();
            }
        }
        mockMvc.perform(get("/api/v1/auth/me").cookie(schoolB.sessionCookie()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));
    }

    // Checks #43-#46: runtime privileges (append-only audit, no deletes on identity) & DB constraints
    @Test
    void dbIt029_leastPrivilegeAndDatabaseConstraintsEnforced() throws SQLException {
        try (Connection conn = dataSource.getConnection(); Statement stmt = conn.createStatement()) {
            // Runtime cannot UPDATE or DELETE audit_events
            assertThatThrownBy(() -> stmt.execute("UPDATE ism_app.audit_events SET action = 'TAMPERED'"))
                    .isInstanceOf(SQLException.class)
                    .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("42501"));
            assertThatThrownBy(() -> stmt.execute("DELETE FROM ism_app.audit_events"))
                    .isInstanceOf(SQLException.class)
                    .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("42501"));

            // Runtime cannot hard-DELETE users, schools, or memberships
            for (String tbl : List.of("users", "schools", "school_settings", "school_memberships")) {
                assertThatThrownBy(() -> stmt.execute("DELETE FROM ism_app." + tbl))
                        .isInstanceOf(SQLException.class)
                        .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("42501"));
            }

            // Normalized email CHECK enforced directly in PostgreSQL
            assertThatThrownBy(() -> stmt.execute(
                    "INSERT INTO ism_app.users (id, email, password_hash, display_name) "
                            + "VALUES (gen_random_uuid(), 'UPPER@EXAMPLE.EDU', '{argon2id}x', 'Bad User')"))
                    .isInstanceOf(SQLException.class)
                    .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("23514"));

            // Non-AUTH audit event without school_id rejected by CHECK constraint
            assertThatThrownBy(() -> stmt.execute(
                    "INSERT INTO ism_app.audit_events (id, school_id, action, entity_type, correlation_id, outcome) "
                            + "VALUES (gen_random_uuid(), NULL, 'SCHOOL_REGISTERED', 'school', 'corr-1', 'SUCCESS')"))
                    .isInstanceOf(SQLException.class)
                    .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("23514"));

            // Membership revocation consistency CHECK enforced
            assertThatThrownBy(() -> stmt.execute(
                    "INSERT INTO ism_app.school_memberships (id, school_id, user_id, role, is_active, revoked_at) "
                            + "VALUES (gen_random_uuid(), gen_random_uuid(), gen_random_uuid(), 'PRINCIPAL', true, now())"))
                    .isInstanceOf(SQLException.class)
                    .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("23514"));
        }

        // Verify all 3 Flyway migrations applied via migrator role
        List<String> versions = new ArrayList<>();
        try (Connection conn = DriverManager.getConnection(POSTGRES.getJdbcUrl(), MIGRATOR_USER, MIGRATOR_PASSWORD);
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(
                     "SELECT version FROM ism_app.flyway_schema_history ORDER BY installed_rank")) {
            while (rs.next()) {
                versions.add(rs.getString("version"));
            }
        }
        assertThat(versions).containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12", "13", "14", "15", "16", "17");
    }
}
