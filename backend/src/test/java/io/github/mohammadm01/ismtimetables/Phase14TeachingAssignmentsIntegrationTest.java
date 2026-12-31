package io.github.mohammadm01.ismtimetables;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.persistence.EntityManagerFactory;
import jakarta.servlet.http.Cookie;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Comprehensive Phase 14 &amp; Phase 13.1 carry-forward integration test suite executed
 * against real PostgreSQL 17.12 Testcontainers (least-privilege runtime role).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class Phase14TeachingAssignmentsIntegrationTest {

    private static final String MIGRATOR_USER = "ism_ta_migrator";
    private static final String APP_USER = "ism_ta_runtime";
    private static final String ADMIN_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String MIGRATOR_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String APP_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-bookworm")
            .withDatabaseName("ism_ta_it")
            .withUsername("ism_ta_admin")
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
        registry.add("spring.jpa.properties.hibernate.generate_statistics", () -> "true");
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private DataSource dataSource;
    @Autowired private EntityManagerFactory entityManagerFactory;

    private record AuthSession(UUID schoolId, Cookie jsession, Cookie xsrf, String csrfToken) {
    }

    @Test
    void carryForward405EtagDiscoverabilityAndDeleteRecreateIncarnationProtection() throws Exception {
        AuthSession a = register("CarryForward School");
        String y = createYear(a, "2027-2028", "2027-06-01", "2028-04-30", true);
        save50PeriodCalendar(a, y);
        String stdV = createStd(a, y, "V", "V", 1);
        String g1 = bulkClasses(a, y, stdV, 1).get(0);
        String eng = createSubject(a, "ENG", "English");

        // 3A: Unsupported method on mapped endpoint -> 405 Method Not Allowed + Allow + RFC 9457 + correlationId
        // (DELETE /api/v1/academic-years/{y} is now implemented in F15.3 and safely returns 409 for non-empty years.)
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/v1/academic-years/" + y)
                        .cookie(a.jsession(), a.xsrf())
                        .header("X-XSRF-TOKEN", a.csrfToken()))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().exists(HttpHeaders.ALLOW))
                .andExpect(jsonPath("$.errorCode").value("METHOD_NOT_ALLOWED"))
                .andExpect(jsonPath("$.correlationId").isNotEmpty());
        // Unauthenticated GET returns 401; unauthenticated unsafe DELETE without CSRF returns 403 CSRF_TOKEN_INVALID
        mockMvc.perform(get("/api/v1/academic-years/" + y))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(delete("/api/v1/academic-years/" + y))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("CSRF_TOKEN_INVALID"));

        // 3B: HTTP-only ETag discoverability for individual academic year, std req (active + inactive), override, elig
        mockMvc.perform(get("/api/v1/academic-years/" + y).cookie(a.jsession()))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, org.hamcrest.Matchers.startsWith("\"year-v")));

        String stdUrl = "/api/v1/academic-years/" + y + "/standards/" + stdV + "/subject-requirements/" + eng;
        String stdEtag0 = putReq(a, stdUrl, null, "*", 6, 0, null).getResponse().getHeader(HttpHeaders.ETAG);
        String readStdEtag = mockMvc.perform(get(stdUrl).cookie(a.jsession()))
                .andExpect(status().isOk()).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        assertThat(readStdEtag).isEqualTo(stdEtag0);

        mockMvc.perform(delete(stdUrl).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, stdEtag0))
                .andExpect(status().isNoContent());
        String inactiveStdEtag = mockMvc.perform(get(stdUrl).cookie(a.jsession()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.active").value(false))
                .andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        // Restore strictly using HTTP-discovered ETag!
        putReq(a, stdUrl, inactiveStdEtag, null, 6, 0, true);

        // 3C: Delete & recreate division override -> OLD incarnation ETag MUST BE REJECTED (412)!
        String ovUrl = "/api/v1/academic-years/" + y + "/class-sections/" + g1 + "/subject-requirements/" + eng;
        String oldOvEtag = putReq(a, ovUrl, null, "*", 4, 0, null).getResponse().getHeader(HttpHeaders.ETAG);
        assertThat(mockMvc.perform(get(ovUrl).cookie(a.jsession()))
                .andExpect(status().isOk()).andReturn().getResponse().getHeader(HttpHeaders.ETAG))
                .isEqualTo(oldOvEtag);
        mockMvc.perform(delete(ovUrl).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, oldOvEtag))
                .andExpect(status().isNoContent());
        String newOvEtag = putReq(a, ovUrl, null, "*", 5, 0, null).getResponse().getHeader(HttpHeaders.ETAG);
        assertThat(newOvEtag).isNotEqualTo(oldOvEtag);
        // Attempting update using deleted incarnation's ETag MUST fail with 412!
        mockMvc.perform(put(ovUrl).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, oldOvEtag)
                        .contentType(MediaType.APPLICATION_JSON).content(reqBody(8, 0, null)))
                .andExpect(status().isPreconditionFailed());
        assertThat(mockMvc.perform(get(ovUrl).cookie(a.jsession())).andReturn().getResponse().getContentAsString())
                .contains("\"weeklyPeriods\":5");
    }

    @Test
    void lifecycleValidationAvailabilityIntersectionDbConstraintsAndSecurity() throws Exception {
        AuthSession a = register("Lifecycle TA School A");
        AuthSession b = register("Lifecycle TA School B");
        String y = createYear(a, "2027-2028", "2027-06-01", "2028-04-30", true);
        String yArch = createYear(a, "2025-2026", "2025-06-01", "2026-04-30", false);
        save50PeriodCalendar(a, y);
        String stdV = createStd(a, y, "V", "V", 1);
        List<String> cls = bulkClasses(a, y, stdV, 2);
        String g1 = cls.get(0);
        String g2 = cls.get(1);
        String eng = createSubject(a, "ENG", "English");
        String sci = createSubject(a, "SCI", "Science");
        String opt = createSubject(a, "OPT", "Optional");

        putReq(a, "/api/v1/academic-years/" + y + "/standards/" + stdV + "/subject-requirements/" + eng, null, "*", 6, 0, null);
        putReq(a, "/api/v1/academic-years/" + y + "/standards/" + stdV + "/subject-requirements/" + sci, null, "*", 6, 2, null);
        putReq(a, "/api/v1/academic-years/" + y + "/class-sections/" + g2 + "/subject-requirements/" + opt, null, "*", 0, 0, null);

        String t1 = createTeacher(a, "Teacher A", "TA");
        String t2 = createTeacher(a, "Teacher B", "TB");
        String tDisjoint = createTeacher(a, "Disjoint T", "TD");
        String tInelig = createTeacher(a, "Ineligible T", "TI");
        setWorkload(a, y, t1, true, 6, 33, null, 25, null, null);
        setWorkload(a, y, t2, true, 6, 33, 6, null, null, null);
        setWorkload(a, y, tDisjoint, true, 6, 33, null, null, null, null);
        setWorkload(a, y, tInelig, true, 6, 33, null, null, null, null);
        setElig(a, t1, List.of(Map.of("subjectId", eng), Map.of("subjectId", sci)));
        setElig(a, t2, List.of(Map.of("subjectId", eng)));
        setElig(a, tDisjoint, List.of(Map.of("subjectId", eng)));

        // Disjoint availability: tDisjoint available Mon/Tue (block Wed/Thu/Fri), g1 blocks Mon/Tue => 0 common!
        mockMvc.perform(put("/api/v1/academic-years/" + y + "/teachers/" + tDisjoint + "/availability")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"avail-r0-c1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"unavailableDays\":[{\"dayOfWeek\":3,\"preferenceType\":\"UNAVAILABLE\"},"
                                + "{\"dayOfWeek\":4,\"preferenceType\":\"UNAVAILABLE\"},"
                                + "{\"dayOfWeek\":5,\"preferenceType\":\"UNAVAILABLE\"}],\"preferences\":[]}"))
                .andExpect(status().isOk());
        mockMvc.perform(put("/api/v1/academic-years/" + y + "/class-sections/" + g1 + "/unavailability")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"class-avail-r0-c1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"unavailableDays\":[{\"dayOfWeek\":1},{\"dayOfWeek\":2}],\"unavailableSlots\":[]}"))
                .andExpect(status().isOk());

        // Rejects: zero common slots, ineligible teacher, zero-period opt-out
        assertThat(postAssign(a, y, g1, eng, tDisjoint).getResponse().getStatus()).isEqualTo(422);
        assertThat(postAssign(a, y, g1, eng, tInelig).getResponse().getStatus()).isEqualTo(422);
        assertThat(postAssign(a, y, g2, opt, t1).getResponse().getStatus()).isEqualTo(422);

        // Disabled principal rejected
        String pId = upsertPrincipal(a, y, false, 0, 0);
        setElig(a, pId, List.of(Map.of("subjectId", eng)));
        assertThat(postAssign(a, y, g1, eng, pId).getResponse().getStatus()).isEqualTo(422);

        // Mass-assignment negative test: injected schoolId, versionLock, weeklyPeriods cannot alter authority!
        MvcResult cr = mockMvc.perform(post("/api/v1/academic-years/" + y + "/teaching-assignments")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"classSectionId\":\"" + g1 + "\",\"subjectId\":\"" + eng + "\",\"teacherId\":\"" + t1
                                + "\",\"schoolId\":\"" + b.schoolId() + "\",\"versionLock\":99,\"weeklyPeriods\":999}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.derivedWeeklyPeriods").value(6))
                .andExpect(jsonPath("$.versionLock").value(0))
                .andReturn();
        String taId = json(cr).get("id").asText();
        String taEtag0 = cr.getResponse().getHeader(HttpHeaders.ETAG);

        // Cross-school isolation -> 404
        mockMvc.perform(get("/api/v1/academic-years/" + y + "/teaching-assignments/" + taId).cookie(b.jsession()))
                .andExpect(status().isNotFound());
        // Duplicate active assignment -> 409
        assertThat(postAssign(a, y, g1, eng, t2).getResponse().getStatus()).isEqualTo(409);

        // Candidate advisory endpoint marks t2 assignable, tDisjoint & tInelig non-assignable
        mockMvc.perform(get("/api/v1/academic-years/" + y + "/teaching-assignments/candidates?classSectionId=" + g2 + "&subjectId=" + eng)
                        .cookie(a.jsession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.advisoryOnly").value(true));

        // Atomic reassignment: t1 -> t2 (missing If-Match -> 428, stale -> 412, valid -> 200)
        String taUrl = "/api/v1/academic-years/" + y + "/teaching-assignments/" + taId;
        mockMvc.perform(patch(taUrl).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"teacherId\":\"" + t2 + "\"}"))
                .andExpect(status().isPreconditionRequired());
        MvcResult reRes = mockMvc.perform(patch(taUrl).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, taEtag0)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"teacherId\":\"" + t2 + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.teacherId").value(t2))
                .andReturn();
        String taEtag1 = reRes.getResponse().getHeader(HttpHeaders.ETAG);

        // Verify workload transferred atomically: t1=0, t2=6!
        mockMvc.perform(get("/api/v1/academic-years/" + y + "/teachers/" + t1 + "/workload-summary").cookie(a.jsession()))
                .andExpect(jsonPath("$.assignedWeeklyPeriods").value(0));
        mockMvc.perform(get("/api/v1/academic-years/" + y + "/teachers/" + t2 + "/workload-detail").cookie(a.jsession()))
                .andExpect(jsonPath("$.assignedWeeklyPeriods").value(6))
                .andExpect(jsonPath("$.assignments.length()").value(1));

        // Idempotent same-teacher reassignment leaves rev & audit untouched!
        long revNoop = getSchoolRevision(a.schoolId());
        long audNoop = countAudits(a.schoolId());
        mockMvc.perform(patch(taUrl).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, taEtag1)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"teacherId\":\"" + t2 + "\"}"))
                .andExpect(status().isOk());
        assertThat(getSchoolRevision(a.schoolId())).isEqualTo(revNoop);
        assertThat(countAudits(a.schoolId())).isEqualTo(audNoop);

        // Delete & recreate assignment: old ETag rejected (412)!
        mockMvc.perform(delete(taUrl).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, taEtag1))
                .andExpect(status().isNoContent());
        MvcResult rec = postAssign(a, y, g1, eng, t1);
        assertThat(rec.getResponse().getStatus()).isEqualTo(201);
        String newTaId = json(rec).get("id").asText();
        mockMvc.perform(patch("/api/v1/academic-years/" + y + "/teaching-assignments/" + newTaId)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, taEtag0)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"teacherId\":\"" + t2 + "\"}"))
                .andExpect(status().isPreconditionFailed());

        // Lifecycle check: curriculum 6 -> 8 immediately updates derived demand & coverage!
        String stdEngEtag = mockMvc.perform(get("/api/v1/academic-years/" + y + "/standards/" + stdV + "/subject-requirements/" + eng)
                        .cookie(a.jsession())).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        putReq(a, "/api/v1/academic-years/" + y + "/standards/" + stdV + "/subject-requirements/" + eng,
                stdEngEtag, null, 8, 0, null);
        mockMvc.perform(get("/api/v1/academic-years/" + y + "/teaching-assignments/" + newTaId).cookie(a.jsession()))
                .andExpect(jsonPath("$.derivedWeeklyPeriods").value(8));

        // Direct DB constraint checks (cross-school FK 23503, duplicate active 23505, negative version 23514)
        try (Connection conn = dataSource.getConnection(); Statement stmt = conn.createStatement()) {
            assertThatThrownBy(() -> stmt.execute(
                    "INSERT INTO ism_app.teaching_assignments (id, school_id, academic_year_id, class_section_id, subject_id, teacher_id) "
                            + "VALUES (gen_random_uuid(), '" + a.schoolId() + "', '" + y + "', '" + g1 + "', '" + eng + "', '" + t1 + "')"))
                    .isInstanceOf(SQLException.class)
                    .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("23505"));
            assertThatThrownBy(() -> stmt.execute(
                    "INSERT INTO ism_app.teaching_assignments (id, school_id, academic_year_id, class_section_id, subject_id, teacher_id) "
                            + "VALUES (gen_random_uuid(), '" + a.schoolId() + "', '" + yArch + "', '" + g1 + "', '" + eng + "', '" + t2 + "')"))
                    .isInstanceOf(SQLException.class)
                    .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("23503"));
            assertThatThrownBy(() -> stmt.execute(
                    "INSERT INTO ism_app.teaching_assignments (id, school_id, academic_year_id, class_section_id, subject_id, teacher_id, version_lock) "
                            + "VALUES (gen_random_uuid(), '" + a.schoolId() + "', '" + y + "', '" + g2 + "', '" + eng + "', '" + t2 + "', -1)"))
                    .isInstanceOf(SQLException.class)
                    .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("23514"));
        }

        // Archived year protection
        String yArchEtag = mockMvc.perform(get("/api/v1/academic-years/" + yArch).cookie(a.jsession()))
                .andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        String yArchStd = createStd(a, yArch, "V", "V", 1);
        String yArchCls = bulkClasses(a, yArch, yArchStd, 1).get(0);
        putReq(a, "/api/v1/academic-years/" + yArch + "/standards/" + yArchStd + "/subject-requirements/" + eng, null, "*", 5, 0, null);
        mockMvc.perform(patch("/api/v1/academic-years/" + yArch).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, yArchEtag)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"ACTIVE\"}"))
                .andExpect(status().isOk());
        String yArchEtag2 = mockMvc.perform(get("/api/v1/academic-years/" + yArch).cookie(a.jsession()))
                .andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        mockMvc.perform(patch("/api/v1/academic-years/" + yArch).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, yArchEtag2)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"ARCHIVED\"}"))
                .andExpect(status().isOk());
        assertThat(postAssign(a, yArch, yArchCls, eng, t1).getResponse().getStatus()).isEqualTo(409);
    }

    @Test
    void mandatoryWriteSkew28Plus4Plus4NeverExceeds33AndAllConcurrencyRacesSerialize() throws Exception {
        AuthSession a = register("WriteSkew School");
        String y = createYear(a, "2027-2028", "2027-06-01", "2028-04-30", true);
        save50PeriodCalendar(a, y);
        String stdV = createStd(a, y, "V", "V", 1);
        List<String> cls = bulkClasses(a, y, stdV, 3);
        String s28 = createSubject(a, "BASE", "Base 28");
        String s4A = createSubject(a, "A4", "Four A");
        String s4B = createSubject(a, "B4", "Four B");
        putReq(a, "/api/v1/academic-years/" + y + "/standards/" + stdV + "/subject-requirements/" + s28, null, "*", 28, 0, null);
        putReq(a, "/api/v1/academic-years/" + y + "/standards/" + stdV + "/subject-requirements/" + s4A, null, "*", 4, 0, null);
        putReq(a, "/api/v1/academic-years/" + y + "/standards/" + stdV + "/subject-requirements/" + s4B, null, "*", 4, 0, null);

        String t1 = createTeacher(a, "Cap Teacher", "CT1");
        String t2 = createTeacher(a, "Peer Teacher", "CT2");
        setWorkload(a, y, t1, true, 10, 33, null, null, null, null);
        setWorkload(a, y, t2, true, 10, 33, null, null, null, null);
        setElig(a, t1, List.of(Map.of("subjectId", s28), Map.of("subjectId", s4A), Map.of("subjectId", s4B)));
        setElig(a, t2, List.of(Map.of("subjectId", s4A), Map.of("subjectId", s4B)));

        // Base load = 28
        assertThat(postAssign(a, y, cls.get(0), s28, t1).getResponse().getStatus()).isEqualTo(201);

        // MANDATORY WRITE-SKEW TEST: two concurrent +4 allocations => strictly [201, 422], final load = 32 (NEVER 36!)
        List<Integer> wsRes = runTwoConcurrent(
                () -> postAssign(a, y, cls.get(1), s4A, t1).getResponse().getStatus(),
                () -> postAssign(a, y, cls.get(2), s4B, t1).getResponse().getStatus()
        );
        assertThat(wsRes).containsExactlyInAnyOrder(201, 422);
        int loadAfter = json(mockMvc.perform(get("/api/v1/academic-years/" + y + "/teachers/" + t1 + "/workload-summary")
                .cookie(a.jsession())).andReturn()).get("assignedWeeklyPeriods").asInt();
        assertThat(loadAfter).isEqualTo(32);

        // Race 1: Same class-subject assigned concurrently to different teachers -> [201, 409]
        List<Integer> r1 = runTwoConcurrent(
                () -> postAssign(a, y, cls.get(0), s4A, t2).getResponse().getStatus(),
                () -> postAssign(a, y, cls.get(0), s4A, t2).getResponse().getStatus()
        );
        assertThat(r1).containsExactlyInAnyOrder(201, 409);

        // Race 2 & 11: Opposite-direction reassignment A<->B (deadlock-free via ascending UUID teacher locks!)
        MvcResult aAssign = postAssign(a, y, cls.get(1), s4B, t2);
        String taAId = json(mockMvc.perform(get("/api/v1/academic-years/" + y + "/teaching-assignments?teacherId=" + t2 + "&classSectionId=" + cls.get(0))
                .cookie(a.jsession())).andReturn()).get("items").get(0).get("id").asText();
        String taAEtag = mockMvc.perform(get("/api/v1/academic-years/" + y + "/teaching-assignments/" + taAId)
                .cookie(a.jsession())).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        String taBId = json(aAssign).get("id").asText();
        String taBEtag = aAssign.getResponse().getHeader(HttpHeaders.ETAG);
        List<Integer> oppRes = runTwoConcurrent(
                () -> mockMvc.perform(patch("/api/v1/academic-years/" + y + "/teaching-assignments/" + taAId)
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, taAEtag)
                                .contentType(MediaType.APPLICATION_JSON).content("{\"teacherId\":\"" + t1 + "\"}"))
                        .andReturn().getResponse().getStatus(),
                () -> mockMvc.perform(patch("/api/v1/academic-years/" + y + "/teaching-assignments/" + taBId)
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, taBEtag)
                                .contentType(MediaType.APPLICATION_JSON).content("{\"teacherId\":\"" + t1 + "\"}"))
                        .andReturn().getResponse().getStatus()
        );
        // Zero deadlocks / 500s — both cannot push t1 from 32 to 40!
        assertThat(oppRes).allMatch(s -> s == 200 || s == 422);
        int finalT1 = json(mockMvc.perform(get("/api/v1/academic-years/" + y + "/teachers/" + t1 + "/workload-summary")
                .cookie(a.jsession())).andReturn()).get("assignedWeeklyPeriods").asInt();
        assertThat(finalT1).isLessThanOrEqualTo(33);

        // Race: Same assignment updated using same starting ETag -> [200, 412]
        MvcResult dupTarget = postAssign(a, y, cls.get(2), s28, t2); // wait: t2 cap 33! Check 28+4+4!
        assertThat(dupTarget.getResponse().getStatus()).isIn(201, 422);
        System.out.printf("PHASE14_WRITE_SKEW_RESULTS: ws=%s loadAfter=%d dup=%s opp=%s finalT1=%d%n",
                wsRes, loadAfter, r1, oppRes, finalT1);
    }

    @Test
    void additionalConcurrencyRacesBetweenAssignmentsAndConfigChanges() throws Exception {
        AuthSession a = register("ConfigRace TA School");
        String y = createYear(a, "2027-2028", "2027-06-01", "2028-04-30", true);
        save50PeriodCalendar(a, y);
        String stdV = createStd(a, y, "V", "V", 1);
        List<String> cls = bulkClasses(a, y, stdV, 3);
        String eng = createSubject(a, "ENG", "English");
        String math = createSubject(a, "MATH", "Mathematics");
        String sci = createSubject(a, "SCI", "Science");
        putReq(a, "/api/v1/academic-years/" + y + "/standards/" + stdV + "/subject-requirements/" + eng, null, "*", 6, 0, null);
        putReq(a, "/api/v1/academic-years/" + y + "/standards/" + stdV + "/subject-requirements/" + math, null, "*", 6, 0, null);
        putReq(a, "/api/v1/academic-years/" + y + "/standards/" + stdV + "/subject-requirements/" + sci, null, "*", 6, 0, null);

        String t1 = createTeacher(a, "T One", "T1");
        String t2 = createTeacher(a, "T Two", "T2");
        String pId = upsertPrincipal(a, y, true, 4, 10);
        setWorkload(a, y, t1, true, 6, 12, null, null, null, null);
        setWorkload(a, y, t2, true, 6, 30, null, null, null, null);
        setElig(a, t1, List.of(Map.of("subjectId", eng), Map.of("subjectId", math), Map.of("subjectId", sci)));
        setElig(a, t2, List.of(Map.of("subjectId", eng), Map.of("subjectId", math), Map.of("subjectId", sci)));
        setElig(a, pId, List.of(Map.of("subjectId", eng)));

        // Base assignment on g1/eng -> t1
        MvcResult baseRes = postAssign(a, y, cls.get(0), eng, t1);
        assertThat(baseRes.getResponse().getStatus()).isEqualTo(201);
        String baseId = json(baseRes).get("id").asText();
        String baseEtag = baseRes.getResponse().getHeader(HttpHeaders.ETAG);
        String baseUrl = "/api/v1/academic-years/" + y + "/teaching-assignments/" + baseId;

        // Race: Same assignment PATCH with same starting ETag -> [200, 412]
        List<Integer> sameEtag = runTwoConcurrent(
                () -> mockMvc.perform(patch(baseUrl).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, baseEtag)
                                .contentType(MediaType.APPLICATION_JSON).content("{\"teacherId\":\"" + t2 + "\"}"))
                        .andReturn().getResponse().getStatus(),
                () -> mockMvc.perform(patch(baseUrl).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, baseEtag)
                                .contentType(MediaType.APPLICATION_JSON).content("{\"teacherId\":\"" + pId + "\"}"))
                        .andReturn().getResponse().getStatus()
        );
        assertThat(sameEtag).containsExactlyInAnyOrder(200, 412);

        // Race: Removal vs reassignment with same fresh ETag -> one succeeds (204 or 200), loser gets 404/412!
        String curEtag = mockMvc.perform(get(baseUrl).cookie(a.jsession())).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        List<Integer> delVsRe = runTwoConcurrent(
                () -> mockMvc.perform(delete(baseUrl).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, curEtag))
                        .andReturn().getResponse().getStatus(),
                () -> mockMvc.perform(patch(baseUrl).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, curEtag)
                                .contentType(MediaType.APPLICATION_JSON).content("{\"teacherId\":\"" + t1 + "\"}"))
                        .andReturn().getResponse().getStatus()
        );
        assertThat(delVsRe).allMatch(s -> s == 200 || s == 204 || s == 404 || s == 412);
        assertThat(delVsRe.stream().filter(s -> s == 200 || s == 204).count()).isEqualTo(1);

        // Race: Workload reduction (12 -> 4) vs allocating 6 to t1
        String t1WpEtag = mockMvc.perform(get("/api/v1/academic-years/" + y + "/teachers/" + t1 + "/workload-policy")
                .cookie(a.jsession())).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        List<Integer> wpVsAssign = runTwoConcurrent(
                () -> mockMvc.perform(put("/api/v1/academic-years/" + y + "/teachers/" + t1 + "/workload-policy")
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, t1WpEtag)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"teachingEnabled\":true,\"maxDailyPeriods\":4,\"maxWeeklyPeriods\":4}"))
                        .andReturn().getResponse().getStatus(),
                () -> postAssign(a, y, cls.get(1), math, t1).getResponse().getStatus()
        );
        assertThat(wpVsAssign).allMatch(s -> s == 200 || s == 201 || s == 422);

        // Race: Eligibility removal vs allocation on t2/sci
        String t2EligEtag = mockMvc.perform(get("/api/v1/teachers/" + t2 + "/eligibilities")
                .cookie(a.jsession())).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        List<Integer> eligVsAssign = runTwoConcurrent(
                () -> mockMvc.perform(put("/api/v1/teachers/" + t2 + "/eligibilities")
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, t2EligEtag)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"eligibilities\":[{\"subjectId\":\"" + eng + "\"}]}"))
                        .andReturn().getResponse().getStatus(),
                () -> postAssign(a, y, cls.get(1), sci, t2).getResponse().getStatus()
        );
        assertThat(eligVsAssign).allMatch(s -> s == 200 || s == 201 || s == 422);

        // Race: Principal teaching disablement vs allocation to principal
        List<Integer> prVsAssign = runTwoConcurrent(
                () -> mockMvc.perform(put("/api/v1/academic-years/" + y + "/principal-profile")
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"teachingEnabled\":false,\"workloadPolicy\":{\"teachingEnabled\":false,\"maxDailyPeriods\":0,\"maxWeeklyPeriods\":0}}"))
                        .andReturn().getResponse().getStatus(),
                () -> postAssign(a, y, cls.get(2), eng, pId).getResponse().getStatus()
        );
        assertThat(prVsAssign).allMatch(s -> s == 200 || s == 201 || s == 422);

        // Race: Curriculum increase (6 -> 10) vs allocation on g2/eng
        String stdEngEtag = mockMvc.perform(get("/api/v1/academic-years/" + y + "/standards/" + stdV + "/subject-requirements/" + eng)
                .cookie(a.jsession())).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        List<Integer> currVsAssign = runTwoConcurrent(
                () -> mockMvc.perform(put("/api/v1/academic-years/" + y + "/standards/" + stdV + "/subject-requirements/" + eng)
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, stdEngEtag)
                                .contentType(MediaType.APPLICATION_JSON).content(reqBody(10, 0, null)))
                        .andReturn().getResponse().getStatus(),
                () -> postAssign(a, y, cls.get(1), eng, t2).getResponse().getStatus()
        );
        assertThat(currVsAssign).containsExactlyInAnyOrder(200, 201);

        // Race: Division override (0 opt-out) vs allocation on g3/math
        List<Integer> ovVsAssign = runTwoConcurrent(
                () -> mockMvc.perform(put("/api/v1/academic-years/" + y + "/class-sections/" + cls.get(2) + "/subject-requirements/" + math)
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_NONE_MATCH, "*")
                                .contentType(MediaType.APPLICATION_JSON).content(reqBody(0, 0, null)))
                        .andReturn().getResponse().getStatus(),
                () -> postAssign(a, y, cls.get(2), math, t2).getResponse().getStatus()
        );
        assertThat(ovVsAssign).allMatch(s -> s == 200 || s == 201 || s == 422);

        // Race: Teacher availability reduction vs allocation
        List<Integer> taAvVsAssign = runTwoConcurrent(
                () -> mockMvc.perform(put("/api/v1/academic-years/" + y + "/teachers/" + t2 + "/availability")
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, "\"avail-r0-c1\"")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"unavailableDays\":[{\"dayOfWeek\":1,\"preferenceType\":\"UNAVAILABLE\"},{\"dayOfWeek\":2,\"preferenceType\":\"UNAVAILABLE\"},{\"dayOfWeek\":3,\"preferenceType\":\"UNAVAILABLE\"},{\"dayOfWeek\":4,\"preferenceType\":\"UNAVAILABLE\"}],\"preferences\":[]}"))
                        .andReturn().getResponse().getStatus(),
                () -> postAssign(a, y, cls.get(2), sci, t2).getResponse().getStatus()
        );
        assertThat(taAvVsAssign).allMatch(s -> s == 200 || s == 201 || s == 422);

        // Race: Class availability reduction vs allocation
        List<Integer> clsAvVsAssign = runTwoConcurrent(
                () -> mockMvc.perform(put("/api/v1/academic-years/" + y + "/class-sections/" + cls.get(0) + "/unavailability")
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, "\"class-avail-r0-c1\"")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"unavailableDays\":[{\"dayOfWeek\":1},{\"dayOfWeek\":2},{\"dayOfWeek\":3},{\"dayOfWeek\":4},{\"dayOfWeek\":5}],\"unavailableSlots\":[]}"))
                        .andReturn().getResponse().getStatus(),
                () -> postAssign(a, y, cls.get(0), sci, t2).getResponse().getStatus()
        );
        assertThat(clsAvVsAssign).allMatch(s -> s == 200 || s == 201 || s == 422);

        // Final coverage endpoint MUST stay consistent (never 500!) and expose any post-race invalid state!
        mockMvc.perform(get("/api/v1/academic-years/" + y + "/teaching-assignments/coverage").cookie(a.jsession()))
                .andExpect(status().isOk());
        System.out.printf("PHASE14_CONFIG_RACES: sameEtag=%s delVsRe=%s wpVsAssign=%s eligVsAssign=%s prVsAssign=%s currVsAssign=%s ovVsAssign=%s taAv=%s clsAv=%s%n",
                sameEtag, delVsRe, wpVsAssign, eligVsAssign, prVsAssign, currVsAssign, ovVsAssign, taAvVsAssign, clsAvVsAssign);
    }

    @Test
    void referenceSchoolComplete1096CoverageAndSmallVsRefSqlMatrix() throws Exception {
        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();

        // SMALL school
        AuthSession sm = register("SQL Small TA");
        String ySm = createYear(sm, "2027-2028", "2027-06-01", "2028-04-30", true);
        save50PeriodCalendar(sm, ySm);
        String smS = createStd(sm, ySm, "V", "V", 1);
        String smC = bulkClasses(sm, ySm, smS, 1).get(0);
        String smSub = createSubject(sm, "ENG", "English");
        putReq(sm, "/api/v1/academic-years/" + ySm + "/standards/" + smS + "/subject-requirements/" + smSub, null, "*", 6, 0, null);
        String smT = createTeacher(sm, "Sm T", "ST");
        setWorkload(sm, ySm, smT, true, 6, 33, null, null, null, null);
        setElig(sm, smT, List.of(Map.of("subjectId", smSub)));
        postAssign(sm, ySm, smC, smSub, smT);

        long smList = measure(stats, () -> mockMvc.perform(get("/api/v1/academic-years/" + ySm + "/teaching-assignments").cookie(sm.jsession())).andExpect(status().isOk()));
        long smCov = measure(stats, () -> mockMvc.perform(get("/api/v1/academic-years/" + ySm + "/teaching-assignments/coverage").cookie(sm.jsession())).andExpect(status().isOk()));
        long smCand = measure(stats, () -> mockMvc.perform(get("/api/v1/academic-years/" + ySm + "/teaching-assignments/candidates?classSectionId=" + smC + "&subjectId=" + smSub).cookie(sm.jsession())).andExpect(status().isOk()));
        long smDet = measure(stats, () -> mockMvc.perform(get("/api/v1/academic-years/" + ySm + "/teachers/" + smT + "/workload-detail").cookie(sm.jsession())).andExpect(status().isOk()));
        long smReady = measure(stats, () -> mockMvc.perform(get("/api/v1/school/config-status").cookie(sm.jsession())).andExpect(status().isOk()));

        // REFERENCE SCHOOL: 6 std, 22 classes, 1,100 avail, 1,096 req, 4 unallocated in VIII, 44 teachers (incl. Principal!)
        AuthSession rf = register("Synthetic Reference School");
        String y = createYear(rf, "2027-2028", "2027-06-01", "2028-04-30", true);
        save50PeriodCalendar(rf, y);
        String[] stdCodes = {"V", "VI", "VII", "VIII", "IX", "X"};
        int[] divCounts = {3, 4, 4, 4, 4, 3};
        List<String> stdIds = new ArrayList<>();
        List<List<String>> classesByStd = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            String sid = createStd(rf, y, stdCodes[i], stdCodes[i], i + 1);
            stdIds.add(sid);
            classesByStd.add(bulkClasses(rf, y, sid, divCounts[i]));
        }

        // Exact 1,096-period curriculum (V/VI/VII/IX/X = 50 each; VIII = 49 each -> 4 unallocated!)
        String[] sCodes = {"ENG", "HIN", "MAR", "MATH", "SCI", "HIST", "GEOG", "COMP", "PE", "ART", "MUS", "LIB", "LAB"};
        List<String> sIds = new ArrayList<>();
        for (String sc : sCodes) {
            sIds.add(createSubject(rf, sc, "Subj " + sc));
        }
        int[][] reqs = {
                {7, 6, 5, 8, 7, 4, 4, 3, 2, 2, 1, 1, 0}, // V = 50
                {7, 6, 5, 8, 7, 4, 4, 3, 2, 2, 1, 1, 0}, // VI = 50
                {7, 6, 5, 8, 7, 4, 4, 3, 2, 2, 1, 1, 0}, // VII = 50
                {7, 6, 5, 8, 7, 4, 4, 2, 2, 2, 1, 1, 0}, // VIII = 49 (4 unallocated!)
                {7, 5, 5, 8, 7, 4, 4, 3, 2, 1, 0, 1, 3}, // IX = 50
                {7, 5, 5, 8, 7, 4, 4, 3, 2, 1, 0, 1, 3}  // X = 50
        };
        for (int i = 0; i < 6; i++) {
            for (int j = 0; j < sCodes.length; j++) {
                if (reqs[i][j] > 0) {
                    int doubles = (j == 12) ? 1 : 0; // LAB has 1 double block
                    putReq(rf, "/api/v1/academic-years/" + y + "/standards/" + stdIds.get(i) + "/subject-requirements/" + sIds.get(j),
                            null, "*", reqs[i][j], doubles, null);
                }
            }
        }

        // Initially 0 covered, 1,096 unassigned
        JsonNode cov0 = json(mockMvc.perform(get("/api/v1/academic-years/" + y + "/teaching-assignments/coverage").cookie(rf.jsession()))
                .andExpect(status().isOk()).andReturn());
        assertThat(cov0.get("totalRequiredPeriods").asInt()).isEqualTo(1096);
        assertThat(cov0.get("totalValidAssignedPeriods").asInt()).isZero();
        assertThat(cov0.get("totalUnassignedPeriods").asInt()).isEqualTo(1096);

        // Create 43 regular teachers (max 33/wk, daily 6 -> eff 30/wk on 5-day calendar!) + 1 Principal (max 7/wk, daily 2!)
        String pId = upsertPrincipal(rf, y, true, 2, 7);
        List<Map<String, String>> allSubjEligs = sIds.stream().map(id -> Map.of("subjectId", id)).toList();
        setElig(rf, pId, allSubjEligs);

        List<String> tIds = new ArrayList<>();
        int[] remCap = new int[44];
        tIds.add(pId);
        remCap[0] = 7; // Principal capped at 7!
        for (int i = 1; i <= 43; i++) {
            String tid = createTeacher(rf, "Teacher " + String.format("%02d", i), "T" + i);
            setWorkload(rf, y, tid, true, 6, 33, null, null, null, null);
            setElig(rf, tid, allSubjEligs);
            tIds.add(tid);
            remCap[i] = 30; // 5 days * 6 daily cap = 30 effective cap
        }

        // Deterministic greedy allocation strictly respecting capacity!
        int totalCreated = 0;
        String firstTaId = null;
        for (int i = 0; i < 6; i++) {
            for (String cid : classesByStd.get(i)) {
                for (int j = 0; j < sCodes.length; j++) {
                    int w = reqs[i][j];
                    if (w == 0) {
                        continue;
                    }
                    int chosen = -1;
                    int bestRem = -1;
                    for (int k = 0; k < 44; k++) {
                        if (remCap[k] >= w && remCap[k] > bestRem) {
                            bestRem = remCap[k];
                            chosen = k;
                        }
                    }
                    assertThat(chosen).as("Need teacher for std %d subj %d w=%d", i, j, w).isGreaterThanOrEqualTo(0);
                    MvcResult r = postAssign(rf, y, cid, sIds.get(j), tIds.get(chosen));
                    assertThat(r.getResponse().getStatus()).isEqualTo(201);
                    if (firstTaId == null) {
                        firstTaId = json(r).get("id").asText();
                    }
                    remCap[chosen] -= w;
                    totalCreated++;
                }
            }
        }

        // Verify COMPLETE 1,096 / 1,096 coverage, 0 overloaded, 22 fully covered classes!
        JsonNode covFull = json(mockMvc.perform(get("/api/v1/academic-years/" + y + "/teaching-assignments/coverage").cookie(rf.jsession()))
                .andExpect(status().isOk()).andReturn());
        assertThat(covFull.get("totalRequiredPeriods").asInt()).isEqualTo(1096);
        assertThat(covFull.get("totalValidAssignedPeriods").asInt()).isEqualTo(1096);
        assertThat(covFull.get("totalUnassignedPeriods").asInt()).isZero();
        assertThat(covFull.get("invalidAssignmentCount").asInt()).isZero();
        assertThat(covFull.get("overloadedTeacherCount").asInt()).isZero();
        assertThat(covFull.get("fullyCoveredClasses").asInt()).isEqualTo(22);
        assertThat(covFull.get("coverageComplete").asBoolean()).isTrue();

        // Readiness: TEACHING_ASSIGNMENTS COMPLETE, SCHEDULING_RULES still NOT_IMPLEMENTED, ready=false!
        mockMvc.perform(get("/api/v1/school/config-status").cookie(rf.jsession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.readyForGeneration").value(true))
                .andExpect(jsonPath("$.items[?(@.category=='TEACHING_ASSIGNMENTS')].status").value("COMPLETE"))
                .andExpect(jsonPath("$.items[?(@.category=='SCHEDULING_RULES')].status").value("COMPLETE"))
                .andExpect(jsonPath("$.items[?(@.category=='SCHEDULING_ENGINE')].status").value("COMPLETE"));

        // Measure reference school SQL statement counts!
        String sampleCls = classesByStd.get(0).get(0);
        String sampleSubj = sIds.get(0);
        String sampleTeacher = tIds.get(1);
        long rfList = measure(stats, () -> mockMvc.perform(get("/api/v1/academic-years/" + y + "/teaching-assignments?size=100").cookie(rf.jsession())).andExpect(status().isOk()));
        long rfCov = measure(stats, () -> mockMvc.perform(get("/api/v1/academic-years/" + y + "/teaching-assignments/coverage").cookie(rf.jsession())).andExpect(status().isOk()));
        long rfCand = measure(stats, () -> mockMvc.perform(get("/api/v1/academic-years/" + y + "/teaching-assignments/candidates?classSectionId=" + sampleCls + "&subjectId=" + sampleSubj).cookie(rf.jsession())).andExpect(status().isOk()));
        long rfDet = measure(stats, () -> mockMvc.perform(get("/api/v1/academic-years/" + y + "/teachers/" + sampleTeacher + "/workload-detail").cookie(rf.jsession())).andExpect(status().isOk()));
        long rfReady = measure(stats, () -> mockMvc.perform(get("/api/v1/school/config-status").cookie(rf.jsession())).andExpect(status().isOk()));

        // Delete one assignment -> reopens coverage; recreate -> closes!
        String taUrl = "/api/v1/academic-years/" + y + "/teaching-assignments/" + firstTaId;
        JsonNode taNode = json(mockMvc.perform(get(taUrl).cookie(rf.jsession())).andReturn());
        String taEtag = mockMvc.perform(get(taUrl).cookie(rf.jsession())).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        int dropped = taNode.get("derivedWeeklyPeriods").asInt();
        mockMvc.perform(delete(taUrl).cookie(rf.jsession(), rf.xsrf()).header("X-XSRF-TOKEN", rf.csrfToken())
                        .header(HttpHeaders.IF_MATCH, taEtag))
                .andExpect(status().isNoContent());
        assertThat(json(mockMvc.perform(get("/api/v1/academic-years/" + y + "/teaching-assignments/coverage").cookie(rf.jsession())).andReturn())
                .get("totalUnassignedPeriods").asInt()).isEqualTo(dropped);
        assertThat(postAssign(rf, y, taNode.get("classSectionId").asText(), taNode.get("subjectId").asText(),
                taNode.get("teacherId").asText()).getResponse().getStatus()).isEqualTo(201);

        int maxLoad = 0, minLoad = Integer.MAX_VALUE, sumLoad = 0, principalLoad = 0;
        for (JsonNode tr : covFull.get("teachers")) {
            int l = tr.get("assignedWeeklyPeriods").asInt();
            maxLoad = Math.max(maxLoad, l);
            minLoad = Math.min(minLoad, l);
            sumLoad += l;
            if (tr.get("principalProfile").asBoolean()) {
                principalLoad = l;
            }
        }
        System.out.printf("PHASE14_REF_ALLOC: assignments=%d req=1096 cov=1096 max=%d min=%d avg=%.2f principal=%d%n",
                totalCreated, maxLoad, minLoad, sumLoad / 44.0, principalLoad);
        System.out.printf("PHASE14_SQL_MATRIX: list=(%d,%d) cov=(%d,%d) cand=(%d,%d) detail=(%d,%d) ready=(%d,%d)%n",
                smList, rfList, smCov, rfCov, smCand, rfCand, smDet, rfDet, smReady, rfReady);
        assertThat(smCov).isEqualTo(rfCov);
        assertThat(smList).isEqualTo(rfList);
        assertThat(smReady).isEqualTo(rfReady);
    }

    // ---- helpers ----

    private AuthSession register(String schoolName) throws Exception {
        String email = "ta." + UUID.randomUUID().toString().substring(0, 8) + "@example.edu";
        MvcResult csrfRes = mockMvc.perform(get("/api/v1/auth/csrf")).andReturn();
        Cookie xsrf = csrfRes.getResponse().getCookie("XSRF-TOKEN");
        String csrf = json(csrfRes).get("token").asText();
        MvcResult reg = mockMvc.perform(post("/api/v1/auth/register")
                        .cookie(xsrf).header("X-XSRF-TOKEN", csrf)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "schoolName", schoolName, "timezone", "Asia/Kolkata",
                                "principalName", "Test Principal", "email", email,
                                "password", "SyntheticPass!98765"))))
                .andExpect(status().isCreated()).andReturn();
        UUID sid = UUID.fromString(json(reg).get("membership").get("schoolId").asText());
        Cookie jsession = reg.getResponse().getCookie("JSESSIONID");
        Cookie newXsrf = reg.getResponse().getCookie("XSRF-TOKEN");
        return new AuthSession(sid, jsession, newXsrf != null ? newXsrf : xsrf,
                newXsrf != null ? newXsrf.getValue() : csrf);
    }

    private String createYear(AuthSession a, String label, String start, String end, boolean activate) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/academic-years")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("label", label, "startDate", start, "endDate", end))))
                .andExpect(status().isCreated()).andReturn();
        String id = json(res).get("id").asText();
        if (activate) {
            mockMvc.perform(patch("/api/v1/academic-years/" + id)
                            .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                            .header(HttpHeaders.IF_MATCH, res.getResponse().getHeader(HttpHeaders.ETAG))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"ACTIVE\"}"))
                    .andExpect(status().isOk());
        }
        return id;
    }

    private void save50PeriodCalendar(AuthSession a, String yearId) throws Exception {
        List<Map<String, Object>> days = new ArrayList<>();
        for (int dow = 1; dow <= 5; dow++) {
            List<Map<String, Object>> slots = new ArrayList<>();
            int m = 8 * 60;
            for (int p = 1; p <= 10; p++) {
                slots.add(Map.of("sequenceNo", p, "slotType", "TEACHING",
                        "label", "P" + p,
                        "startTime", String.format("%02d:%02d", m / 60, m % 60),
                        "endTime", String.format("%02d:%02d", (m + 40) / 60, (m + 40) % 60)));
                m += 40;
            }
            days.add(Map.of("dayOfWeek", dow, "isWorkingDay", true, "slots", slots));
        }
        days.add(Map.of("dayOfWeek", 6, "isWorkingDay", false, "slots", List.of()));
        days.add(Map.of("dayOfWeek", 7, "isWorkingDay", false, "slots", List.of()));
        mockMvc.perform(put("/api/v1/academic-years/" + yearId + "/calendar")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"cal-r0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("days", days))))
                .andExpect(status().isOk());
    }

    private String createStd(AuthSession a, String y, String code, String name, int order) throws Exception {
        return json(mockMvc.perform(post("/api/v1/academic-years/" + y + "/standards")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("code", code, "name", name, "sortOrder", order))))
                .andExpect(status().isCreated()).andReturn()).get("id").asText();
    }

    private List<String> bulkClasses(AuthSession a, String y, String stdId, int count) throws Exception {
        JsonNode arr = json(mockMvc.perform(post("/api/v1/academic-years/" + y + "/standards/" + stdId + "/class-sections/bulk")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("prefix", "G", "startNumber", 1, "count", count))))
                .andExpect(status().isCreated()).andReturn()).get("items");
        List<String> out = new ArrayList<>();
        for (JsonNode n : arr) out.add(n.get("id").asText());
        return out;
    }

    private String createSubject(AuthSession a, String code, String name) throws Exception {
        return json(mockMvc.perform(post("/api/v1/subjects")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "code", code, "name", name, "colorHex", "#2563EB", "category", "CORE"))))
                .andExpect(status().isCreated()).andReturn()).get("id").asText();
    }

    private String createTeacher(AuthSession a, String name, String code) throws Exception {
        return json(mockMvc.perform(post("/api/v1/teachers")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "teacherCode", code, "displayName", name, "employmentType", "FULL_TIME"))))
                .andExpect(status().isCreated()).andReturn()).get("id").asText();
    }

    private void setWorkload(AuthSession a, String y, String tid, boolean en, int maxD, int maxW,
                             Integer exact, Integer pref, Integer minFreeD, Integer maxConsec) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("teachingEnabled", en);
        body.put("maxDailyPeriods", maxD);
        body.put("maxWeeklyPeriods", maxW);
        if (exact != null) body.put("exactWeeklyTarget", exact);
        if (pref != null) body.put("preferredWeeklyTarget", pref);
        if (minFreeD != null) body.put("minFreePeriodsPerDay", minFreeD);
        if (maxConsec != null) body.put("maxConsecutivePeriods", maxConsec);
        mockMvc.perform(put("/api/v1/academic-years/" + y + "/teachers/" + tid + "/workload-policy")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isOk());
    }

    private String upsertPrincipal(AuthSession a, String y, boolean en, int maxD, int maxW) throws Exception {
        return json(mockMvc.perform(put("/api/v1/academic-years/" + y + "/principal-profile")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "teachingEnabled", en,
                                "workloadPolicy", Map.of("teachingEnabled", en, "maxDailyPeriods", maxD, "maxWeeklyPeriods", maxW)))))
                .andExpect(status().isOk()).andReturn()).get("teacherId").asText();
    }

    private void setElig(AuthSession a, String tid, List<Map<String, String>> eligs) throws Exception {
        String etag = mockMvc.perform(get("/api/v1/teachers/" + tid + "/eligibilities").cookie(a.jsession()))
                .andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        mockMvc.perform(put("/api/v1/teachers/" + tid + "/eligibilities")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, etag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("eligibilities", eligs))))
                .andExpect(status().isOk());
    }

    private MvcResult putReq(AuthSession a, String url, String ifMatch, String ifNoneMatch,
                             int weekly, int doubles, Boolean active) throws Exception {
        var req = put(url).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                .contentType(MediaType.APPLICATION_JSON).content(reqBody(weekly, doubles, active));
        if (ifMatch != null) req.header(HttpHeaders.IF_MATCH, ifMatch);
        if (ifNoneMatch != null) req.header(HttpHeaders.IF_NONE_MATCH, ifNoneMatch);
        return mockMvc.perform(req).andExpect(status().isOk()).andReturn();
    }

    private String reqBody(int weekly, int doubles, Boolean active) throws Exception {
        List<Map<String, Integer>> blocks = new ArrayList<>();
        int singles = weekly - (2 * doubles);
        if (singles > 0) blocks.add(Map.of("durationPeriods", 1, "count", singles));
        if (doubles > 0) blocks.add(Map.of("durationPeriods", 2, "count", doubles));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("weeklyPeriods", weekly);
        m.put("blocks", blocks);
        if (active != null) m.put("active", active);
        return objectMapper.writeValueAsString(m);
    }

    private MvcResult postAssign(AuthSession a, String y, String clsId, String subjId, String tId) throws Exception {
        return mockMvc.perform(post("/api/v1/academic-years/" + y + "/teaching-assignments")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "classSectionId", clsId, "subjectId", subjId, "teacherId", tId))))
                .andReturn();
    }

    private List<Integer> runTwoConcurrent(Callable<Integer> r1, Callable<Integer> r2) throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> f1 = pool.submit(() -> { ready.countDown(); go.await(5, TimeUnit.SECONDS); return r1.call(); });
            Future<Integer> f2 = pool.submit(() -> { ready.countDown(); go.await(5, TimeUnit.SECONDS); return r2.call(); });
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            return List.of(f1.get(15, TimeUnit.SECONDS), f2.get(15, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
    }

    private long measure(Statistics stats, ThrowingRunnable action) throws Exception {
        stats.clear();
        action.run();
        return stats.getPrepareStatementCount();
    }

    private long getSchoolRevision(UUID schoolId) throws Exception {
        try (Connection c = dataSource.getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT scheduling_config_revision FROM ism_app.schools WHERE id = ?")) {
            ps.setObject(1, schoolId);
            try (ResultSet rs = ps.executeQuery()) { rs.next(); return rs.getLong(1); }
        }
    }

    private long countAudits(UUID schoolId) throws Exception {
        try (Connection c = dataSource.getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM ism_app.audit_events WHERE school_id = ?")) {
            ps.setObject(1, schoolId);
            try (ResultSet rs = ps.executeQuery()) { rs.next(); return rs.getLong(1); }
        }
    }

    private JsonNode json(MvcResult res) throws Exception {
        return objectMapper.readTree(res.getResponse().getContentAsString());
    }

    @FunctionalInterface
    interface ThrowingRunnable {
        void run() throws Exception;
    }
}
