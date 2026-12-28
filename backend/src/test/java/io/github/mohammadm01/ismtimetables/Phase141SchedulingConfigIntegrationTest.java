package io.github.mohammadm01.ismtimetables;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
 * Comprehensive Phase 14.1 &amp; Phase 14 carry-forward integration test suite executed
 * against real PostgreSQL 17.12 Testcontainers (least-privilege runtime role).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class Phase141SchedulingConfigIntegrationTest {

    private static final String MIGRATOR_USER = "ism_p141_migrator";
    private static final String APP_USER = "ism_p141_runtime";
    private static final String ADMIN_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String MIGRATOR_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String APP_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-bookworm")
            .withDatabaseName("ism_p141_it")
            .withUsername("ism_p141_admin")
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
    void carryForwardFeasibleOppositeDirectionReassignmentAndWriteSqlCounts() throws Exception {
        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        AuthSession a = register("CarryForwardSwap");
        String y = createYear(a, "2027-2028", "2027-06-01", "2028-04-30", true);
        saveBreakCalendar(a, y);
        String stdV = createStd(a, y, "V", "V", 1);
        List<String> cls = bulkClasses(a, y, stdV, 2);
        String eng = createSubject(a, "ENG", "English");
        String math = createSubject(a, "MATH", "Math");
        putReq(a, y, stdV, eng, 6, 0);
        putReq(a, y, stdV, math, 6, 0);

        String t1 = createTeacher(a, "Swap One", "SW1");
        String t2 = createTeacher(a, "Swap Two", "SW2");
        setWorkload(a, y, t1, true, 6, 20, null, null);
        setWorkload(a, y, t2, true, 6, 20, null, null);
        setElig(a, t1, List.of(eng, math));
        setElig(a, t2, List.of(eng, math));

        stats.clear();
        MvcResult rA = postAssign(a, y, cls.get(0), eng, t1);
        long createAssignSql = stats.getPrepareStatementCount();
        assertThat(rA.getResponse().getStatus()).isEqualTo(201);
        MvcResult rB = postAssign(a, y, cls.get(1), math, t2);
        assertThat(rB.getResponse().getStatus()).isEqualTo(201);

        String idA = json(rA).get("id").asText();
        String etagA = rA.getResponse().getHeader(HttpHeaders.ETAG);
        String idB = json(rB).get("id").asText();
        String etagB = rB.getResponse().getHeader(HttpHeaders.ETAG);

        // Both teachers have spare capacity (6/20 -> 12/20 intermediate max); opposite swaps MUST both succeed!
        List<Integer> swapRes = runTwoConcurrent(
                () -> mockMvc.perform(patch("/api/v1/academic-years/" + y + "/teaching-assignments/" + idA)
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, etagA)
                                .contentType(MediaType.APPLICATION_JSON).content("{\"teacherId\":\"" + t2 + "\"}"))
                        .andReturn().getResponse().getStatus(),
                () -> mockMvc.perform(patch("/api/v1/academic-years/" + y + "/teaching-assignments/" + idB)
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, etagB)
                                .contentType(MediaType.APPLICATION_JSON).content("{\"teacherId\":\"" + t1 + "\"}"))
                        .andReturn().getResponse().getStatus()
        );
        assertThat(swapRes).containsExactly(200, 200);
        assertThat(json(mockMvc.perform(get("/api/v1/academic-years/" + y + "/teaching-assignments/" + idA)
                .cookie(a.jsession())).andReturn()).get("teacherId").asText()).isEqualTo(t2);
        assertThat(json(mockMvc.perform(get("/api/v1/academic-years/" + y + "/teaching-assignments/" + idB)
                .cookie(a.jsession())).andReturn()).get("teacherId").asText()).isEqualTo(t1);
        assertThat(json(mockMvc.perform(get("/api/v1/academic-years/" + y + "/teachers/" + t1 + "/workload-summary")
                .cookie(a.jsession())).andReturn()).get("assignedWeeklyPeriods").asInt()).isEqualTo(6);
        assertThat(json(mockMvc.perform(get("/api/v1/academic-years/" + y + "/teachers/" + t2 + "/workload-summary")
                .cookie(a.jsession())).andReturn()).get("assignedWeeklyPeriods").asInt()).isEqualTo(6);

        // Measure reassign SQL count on a clean third reassignment
        String freshEtagA = mockMvc.perform(get("/api/v1/academic-years/" + y + "/teaching-assignments/" + idA)
                .cookie(a.jsession())).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        String t3 = createTeacher(a, "Swap Three", "SW3");
        setWorkload(a, y, t3, true, 6, 20, null, null);
        setElig(a, t3, List.of(eng));
        stats.clear();
        mockMvc.perform(patch("/api/v1/academic-years/" + y + "/teaching-assignments/" + idA)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, freshEtagA)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"teacherId\":\"" + t3 + "\"}"))
                .andExpect(status().isOk());
        long reassignSql = stats.getPrepareStatementCount();
        System.out.printf("PHASE14_CF_SWAP_SQL: swapRes=%s createAssignSql=%d reassignSql=%d%n",
                swapRes, createAssignSql, reassignSql);
    }

    @Test
    void ruleProfilesAndSubjectSlotPreferencesLifecycleAndGuards() throws Exception {
        AuthSession a = register("RulesPrefsSchool A");
        AuthSession b = register("RulesPrefsSchool B");
        String y = createYear(a, "2027-2028", "2027-06-01", "2028-04-30", true);
        JsonNode cal = saveBreakCalendar(a, y);
        String stdV = createStd(a, y, "V", "V", 1);
        String g1 = bulkClasses(a, y, stdV, 1).get(0);
        String eng = createSubject(a, "ENG", "English");

        String p1Id = slotId(cal, 1, 1);
        String p2Id = slotId(cal, 1, 2);
        String recessId = slotId(cal, 1, 3);

        // Virtual default profile returned before creating any row
        mockMvc.perform(get("/api/v1/academic-years/" + y + "/rule-profiles/effective").cookie(a.jsession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.persisted").value(false))
                .andExpect(jsonPath("$.name").value("Balanced Default"));

        // Create profile 1 (becomes default) + duplicate name 409 + weight bound 422
        String wBody = weightsJson("Default A", 10, 20, 10, 5, 5, 8, 5, 12, true);
        MvcResult cr1 = mockMvc.perform(post("/api/v1/academic-years/" + y + "/rule-profiles")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON).content(wBody))
                .andExpect(status().isCreated()).andReturn();
        String prof1 = json(cr1).get("id").asText();
        String prof1Etag = cr1.getResponse().getHeader(HttpHeaders.ETAG);
        mockMvc.perform(post("/api/v1/academic-years/" + y + "/rule-profiles")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON).content(wBody))
                .andExpect(status().isConflict());
        mockMvc.perform(post("/api/v1/academic-years/" + y + "/rule-profiles")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(weightsJson("Bad W", 1001, 0, 0, 0, 0, 0, 0, 0, false)))
                .andExpect(status().isUnprocessableEntity());

        // Missing If-Match -> 428; cross-school -> 404; reset defaults -> 200
        mockMvc.perform(put("/api/v1/academic-years/" + y + "/rule-profiles/" + prof1)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(weightsJson("Renamed", 5, 5, 5, 5, 5, 5, 5, 5, false)))
                .andExpect(status().isPreconditionRequired());
        mockMvc.perform(get("/api/v1/academic-years/" + y + "/rule-profiles/effective").cookie(b.jsession()))
                .andExpect(status().isNotFound());
        MvcResult resetRes = mockMvc.perform(post("/api/v1/academic-years/" + y + "/rule-profiles/" + prof1 + "/reset-defaults")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, prof1Etag))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.weights.minimizeTeacherGaps").value(15))
                .andReturn();

        // Create second profile & activate -> exactly ONE default per year!
        MvcResult cr2 = mockMvc.perform(post("/api/v1/academic-years/" + y + "/rule-profiles")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(weightsJson("Gap Heavy", 10, 50, 10, 5, 5, 8, 5, 12, false)))
                .andExpect(status().isCreated()).andReturn();
        String prof2 = json(cr2).get("id").asText();
        String prof2Etag = cr2.getResponse().getHeader(HttpHeaders.ETAG);
        mockMvc.perform(post("/api/v1/academic-years/" + y + "/rule-profiles/" + prof2 + "/activate")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, prof2Etag))
                .andExpect(status().isOk()).andExpect(jsonPath("$.isDefault").value(true));
        mockMvc.perform(get("/api/v1/academic-years/" + y + "/rule-profiles/effective").cookie(a.jsession()))
                .andExpect(jsonPath("$.id").value(prof2));

        // Subject Slot Preferences (FR-028): standard PREFERRED on P1, AVOIDED on P2; non-teaching RECESS rejected 422!
        String stdPrefUrl = "/api/v1/academic-years/" + y + "/standards/" + stdV + "/subjects/" + eng + "/slot-preferences";
        String clsPrefUrl = "/api/v1/academic-years/" + y + "/class-sections/" + g1 + "/subjects/" + eng + "/slot-preferences";
        String stdPrefEtag = mockMvc.perform(get(stdPrefUrl).cookie(a.jsession()))
                .andExpect(status().isOk()).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        mockMvc.perform(put(stdPrefUrl).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, stdPrefEtag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("preferences", List.of(
                                Map.of("timeSlotId", recessId, "preferenceType", "PREFERRED"))))))
                .andExpect(status().isUnprocessableEntity());
        mockMvc.perform(put(stdPrefUrl).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, stdPrefEtag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("preferences", List.of(
                                Map.of("timeSlotId", p1Id, "preferenceType", "PREFERRED", "reason", "Morning"),
                                Map.of("timeSlotId", p2Id, "preferenceType", "AVOIDED"))))))
                .andExpect(status().isOk());

        // Class override wins over standard on P2 (PREFERRED overrides AVOIDED!)
        String clsPrefEtag = mockMvc.perform(get(clsPrefUrl).cookie(a.jsession()))
                .andExpect(status().isOk()).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        mockMvc.perform(put(clsPrefUrl).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, clsPrefEtag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("preferences", List.of(
                                Map.of("timeSlotId", p2Id, "preferenceType", "PROHIBITED", "reason", "Lab blocked"))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.effectivePreferences[?(@.timeSlotId=='" + p1Id + "')].preferenceType").value("PREFERRED"))
                .andExpect(jsonPath("$.effectivePreferences[?(@.timeSlotId=='" + p2Id + "')].preferenceType").value("PROHIBITED"));
        assertThat(resetRes.getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void lockedLessonsLifecycleDemandCollisionsMoveIncarnationAndDbConstraints() throws Exception {
        AuthSession a = register("LocksSchool A");
        AuthSession b = register("LocksSchool B");
        String y = createYear(a, "2027-2028", "2027-06-01", "2028-04-30", true);
        JsonNode cal = saveBreakCalendar(a, y);
        String stdV = createStd(a, y, "V", "V", 1);
        List<String> cls = bulkClasses(a, y, stdV, 2);
        String g1 = cls.get(0);
        String g2 = cls.get(1);
        String sci = createSubject(a, "SCI", "Science");
        String eng = createSubject(a, "ENG", "English");
        // Science: 7 = 3 singles + 2 doubles; English: 2 = 2 singles
        putReq(a, y, stdV, sci, 7, 2);
        putReq(a, y, stdV, eng, 2, 0);

        String t1 = createTeacher(a, "Lock T1", "LT1");
        String t2 = createTeacher(a, "Lock T2", "LT2");
        setWorkload(a, y, t1, true, 6, 30, 0, 3);
        setWorkload(a, y, t2, true, 6, 30, 0, null);
        setElig(a, t1, List.of(sci, eng));
        setElig(a, t2, List.of(sci, eng));

        String taSci1 = json(postAssign(a, y, g1, sci, t1)).get("id").asText();
        String taEng1 = json(postAssign(a, y, g1, eng, t2)).get("id").asText();
        String taEng2 = json(postAssign(a, y, g2, eng, t1)).get("id").asText();

        String p1 = slotId(cal, 1, 1);
        String p2 = slotId(cal, 1, 2);
        String rec = slotId(cal, 1, 3);
        String p3 = slotId(cal, 1, 4);
        String p4 = slotId(cal, 1, 5);
        String p5 = slotId(cal, 1, 6);

        // Lock double Science on G1 at (P1, P2)
        MvcResult lDouble = postLock(a, y, taSci1, p1, 2, "Lab double");
        assertThat(lDouble.getResponse().getStatus()).isEqualTo(201);
        String lockDId = json(lDouble).get("id").asText();
        String lockDEtag = lDouble.getResponse().getHeader(HttpHeaders.ETAG);

        // Break crossing (P2 -> RECESS) rejected 422; overlapping slot #2 (P2) for class or teacher rejected 409!
        assertThat(postLock(a, y, taSci1, p2, 2, "Break cross").getResponse().getStatus()).isEqualTo(422);
        assertThat(postLock(a, y, taEng1, p2, 1, "Class overlap P2").getResponse().getStatus()).isEqualTo(409);
        assertThat(postLock(a, y, taEng2, p2, 1, "Teacher overlap P2").getResponse().getStatus()).isEqualTo(409);
        assertThat(postLock(a, y, taSci1, rec, 1, "Recess").getResponse().getStatus()).isEqualTo(422);

        // Set breakResetsConsecutive=false so P1,P2,[RECESS],P3,P4 forms a run of 4 > maxConsec 3!
        String settingsEtag = mockMvc.perform(get("/api/v1/school/settings").cookie(a.jsession()))
                .andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        mockMvc.perform(put("/api/v1/school/settings")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, settingsEtag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"unusedSlotPolicy\":\"ALLOW_FREE_PERIODS\",\"breakResetsConsecutive\":false,\"defaultMaxConsecutivePeriods\":3}"))
                .andExpect(status().isOk());

        // Lock single Science at P3 -> total locked for t1 = P1,P2,P3 (run 3 == maxConsec 3!)
        MvcResult lSingle = postLock(a, y, taSci1, p3, 1, "Single");
        assertThat(lSingle.getResponse().getStatus()).isEqualTo(201);
        String lockSId = json(lSingle).get("id").asText();
        String lockSEtag = lSingle.getResponse().getHeader(HttpHeaders.ETAG);
        // Locking Eng2 for t1 at P4 creates run P1..P4 = 4 > maxConsec 3 => 422!
        assertThat(postLock(a, y, taEng2, p4, 1, "Exceed consec").getResponse().getStatus()).isEqualTo(422);
        // P4 free breaks streak; P5 succeeds with 201!
        assertThat(postLock(a, y, taEng2, p5, 1, "After gap").getResponse().getStatus()).isEqualTo(201);

        // Assignment reassign/delete blocked while locked (409)!
        String taSciEtag = mockMvc.perform(get("/api/v1/academic-years/" + y + "/teaching-assignments/" + taSci1)
                .cookie(a.jsession())).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        mockMvc.perform(patch("/api/v1/academic-years/" + y + "/teaching-assignments/" + taSci1)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, taSciEtag)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"teacherId\":\"" + t2 + "\"}"))
                .andExpect(status().isConflict());
        mockMvc.perform(delete("/api/v1/academic-years/" + y + "/teaching-assignments/" + taSci1)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, taSciEtag))
                .andExpect(status().isConflict());

        // Cross-school GET returns 404
        mockMvc.perform(get("/api/v1/academic-years/" + y + "/locked-lessons/" + lockDId).cookie(b.jsession()))
                .andExpect(status().isNotFound());

        // Atomic move of single lock P3 -> Day 2 P1
        String d2p1 = slotId(cal, 2, 1);
        MvcResult moved = mockMvc.perform(patch("/api/v1/academic-years/" + y + "/locked-lessons/" + lockSId)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, lockSEtag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("startTimeSlotId", d2p1, "durationPeriods", 1))))
                .andExpect(status().isOk()).andReturn();
        String movedEtag = moved.getResponse().getHeader(HttpHeaders.ETAG);

        // Unlock & recreate -> stale old incarnation ETag rejected (412)!
        mockMvc.perform(delete("/api/v1/academic-years/" + y + "/locked-lessons/" + lockSId)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, movedEtag))
                .andExpect(status().isNoContent());
        MvcResult recreated = postLock(a, y, taSci1, d2p1, 1, "Recreated");
        assertThat(recreated.getResponse().getStatus()).isEqualTo(201);
        String newLockId = json(recreated).get("id").asText();
        mockMvc.perform(patch("/api/v1/academic-years/" + y + "/locked-lessons/" + newLockId)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, lockSEtag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("startTimeSlotId", p3, "durationPeriods", 1))))
                .andExpect(status().isPreconditionFailed());

        // Direct DB constraint checks: slot #2 collision (23505), mismatched parent FK (23503), bad duration (23514)
        try (Connection conn = dataSource.getConnection(); Statement stmt = conn.createStatement()) {
            assertThatThrownBy(() -> stmt.execute(
                    "INSERT INTO ism_app.locked_lesson_slots (id, school_id, academic_year_id, locked_lesson_id, slot_offset, time_slot_id, class_section_id, teacher_id) "
                            + "VALUES (gen_random_uuid(), '" + a.schoolId() + "', '" + y + "', '" + newLockId + "', 1, '" + p2 + "', '" + g1 + "', '" + t1 + "')"))
                    .isInstanceOf(SQLException.class)
                    .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("23505"));
            assertThatThrownBy(() -> stmt.execute(
                    "INSERT INTO ism_app.locked_lessons (id, school_id, academic_year_id, teaching_assignment_id, class_section_id, teacher_id, start_time_slot_id, duration_periods) "
                            + "VALUES (gen_random_uuid(), '" + a.schoolId() + "', '" + y + "', '" + taSci1 + "', '" + g2 + "', '" + t1 + "', '" + p4 + "', 1)"))
                    .isInstanceOf(SQLException.class)
                    .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("23503"));
            assertThatThrownBy(() -> stmt.execute(
                    "INSERT INTO ism_app.locked_lessons (id, school_id, academic_year_id, teaching_assignment_id, class_section_id, teacher_id, start_time_slot_id, duration_periods) "
                            + "VALUES (gen_random_uuid(), '" + a.schoolId() + "', '" + y + "', '" + taSci1 + "', '" + g1 + "', '" + t1 + "', '" + p4 + "', 3)"))
                    .isInstanceOf(SQLException.class)
                    .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("23514"));
        }
        assertThat(lockDId).isNotBlank();
        assertThat(lockDEtag).isNotBlank();
    }

    @Test
    void concurrentLockCollisionsAndConfigRacesSerializeSafely() throws Exception {
        AuthSession a = register("ConcurrentLocks");
        String y = createYear(a, "2027-2028", "2027-06-01", "2028-04-30", true);
        JsonNode cal = saveBreakCalendar(a, y);
        String stdV = createStd(a, y, "V", "V", 1);
        List<String> cls = bulkClasses(a, y, stdV, 2);
        String eng = createSubject(a, "ENG", "English");
        String sci = createSubject(a, "SCI", "Science");
        String comp = createSubject(a, "COMP", "Computer");
        String hist = createSubject(a, "HIST", "History");
        putReq(a, y, stdV, eng, 1, 0); // only 1 single!
        putReq(a, y, stdV, sci, 4, 2); // 2 doubles!
        putReq(a, y, stdV, comp, 4, 2); // 2 doubles! (dedicated to duplicate-slot double race)
        putReq(a, y, stdV, hist, 1, 0); // 1 single! (dedicated to final-demand race)

        String t1 = createTeacher(a, "CT1", "CT1");
        String t2 = createTeacher(a, "CT2", "CT2");
        setWorkload(a, y, t1, true, 6, 30, 0, null);
        setWorkload(a, y, t2, true, 6, 30, 0, null);
        setElig(a, t1, List.of(eng, sci));
        setElig(a, t2, List.of(eng, sci, comp, hist));
        String ta1 = json(postAssign(a, y, cls.get(0), eng, t1)).get("id").asText();
        String ta2 = json(postAssign(a, y, cls.get(1), eng, t1)).get("id").asText();
        String ta3 = json(postAssign(a, y, cls.get(0), sci, t2)).get("id").asText();
        String ta4 = json(postAssign(a, y, cls.get(1), sci, t1)).get("id").asText();
        String taComp = json(postAssign(a, y, cls.get(0), comp, t2)).get("id").asText();
        String taHist = json(postAssign(a, y, cls.get(1), hist, t2)).get("id").asText();

        String d1p1 = slotId(cal, 1, 1);
        String d1p2 = slotId(cal, 1, 2);
        String d2p1 = slotId(cal, 2, 1);
        String d2p2 = slotId(cal, 2, 2);
        String d3p1 = slotId(cal, 3, 1);
        String d4p1 = slotId(cal, 4, 1);
        String d4p2 = slotId(cal, 4, 2);

        // 1. Same class & slot -> [201, 409]
        List<Integer> clsComp = runTwoConcurrent(
                () -> postLock(a, y, ta1, d1p1, 1, "A").getResponse().getStatus(),
                () -> postLock(a, y, ta3, d1p1, 2, "B").getResponse().getStatus()
        );
        assertThat(clsComp).containsExactlyInAnyOrder(201, 409);

        // 2. Same teacher & slot -> [201, 409]
        List<Integer> tchComp = runTwoConcurrent(
                () -> postLock(a, y, ta2, d2p1, 1, "A").getResponse().getStatus(),
                () -> postLock(a, y, ta4, d2p1, 2, "B").getResponse().getStatus()
        );
        assertThat(tchComp).containsExactlyInAnyOrder(201, 409);

        // 3. Dedicated duplicate-double slot collision race (requiredDoubles = 2 so demand allows 2nd, slot collides) -> [201, 409]
        List<Integer> dupDouble = runTwoConcurrent(
                () -> postLock(a, y, taComp, d3p1, 2, "D1").getResponse().getStatus(),
                () -> postLock(a, y, taComp, d3p1, 2, "D2").getResponse().getStatus()
        );
        assertThat(dupDouble).containsExactlyInAnyOrder(201, 409);

        // 3b. Dedicated final-demand race on distinct slots (requiredSingles = 1) -> [201, 422]
        List<Integer> demandRace = runTwoConcurrent(
                () -> postLock(a, y, taHist, d4p1, 1, "H1").getResponse().getStatus(),
                () -> postLock(a, y, taHist, d4p2, 1, "H2").getResponse().getStatus()
        );
        assertThat(demandRace).containsExactlyInAnyOrder(201, 422);

        // 4. Concurrent rule profile updates with same ETag -> [200, 412]
        MvcResult pr = mockMvc.perform(post("/api/v1/academic-years/" + y + "/rule-profiles")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(weightsJson("RaceProf", 10, 10, 10, 5, 5, 8, 5, 12, true)))
                .andExpect(status().isCreated()).andReturn();
        String pId = json(pr).get("id").asText();
        String pEtag = pr.getResponse().getHeader(HttpHeaders.ETAG);
        List<Integer> profRace = runTwoConcurrent(
                () -> mockMvc.perform(put("/api/v1/academic-years/" + y + "/rule-profiles/" + pId)
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, pEtag)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(weightsJson("RaceProf A", 10, 25, 10, 5, 5, 8, 5, 12, true)))
                        .andReturn().getResponse().getStatus(),
                () -> mockMvc.perform(put("/api/v1/academic-years/" + y + "/rule-profiles/" + pId)
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, pEtag)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(weightsJson("RaceProf B", 10, 35, 10, 5, 5, 8, 5, 12, true)))
                        .andReturn().getResponse().getStatus()
        );
        assertThat(profRace).containsExactlyInAnyOrder(200, 412);

        // 5. Concurrent subject preference replacements with same ETag -> [200, 412]
        String spUrl = "/api/v1/academic-years/" + y + "/standards/" + stdV + "/subjects/" + eng + "/slot-preferences";
        String spEtag = mockMvc.perform(get(spUrl).cookie(a.jsession())).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        List<Integer> spRace = runTwoConcurrent(
                () -> mockMvc.perform(put(spUrl).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, spEtag).contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(Map.of("preferences", List.of(Map.of("timeSlotId", d1p2, "preferenceType", "PREFERRED"))))))
                        .andReturn().getResponse().getStatus(),
                () -> mockMvc.perform(put(spUrl).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, spEtag).contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(Map.of("preferences", List.of(Map.of("timeSlotId", d2p2, "preferenceType", "AVOIDED"))))))
                        .andReturn().getResponse().getStatus()
        );
        assertThat(spRace).containsExactlyInAnyOrder(200, 412);

        // 6. Snapshot preview remains internally consistent during config inspection
        // (6 assignments cover 15 of 20 required periods; 5 remain unassigned so valid=false!)
        JsonNode snap = json(mockMvc.perform(get("/api/v1/academic-years/" + y + "/scheduling-inputs/preview")
                .cookie(a.jsession())).andExpect(status().isOk()).andReturn());
        assertThat(snap.get("totalRequiredPeriods").asInt()).isEqualTo(20);
        assertThat(snap.get("totalLockedPeriods").asInt() + snap.get("totalRemainingPeriods").asInt()).isEqualTo(15);
        assertThat(snap.get("inputsValid").asBoolean()).isFalse();
        assertThat(snap.get("blockingIssues").toString()).contains("5 unassigned required period(s)");
        System.out.printf("PHASE14_1_RACES: cls=%s tch=%s dupDouble=%s demandRace=%s prof=%s pref=%s%n",
                clsComp, tchComp, dupDouble, demandRace, profRace, spRace);
    }

    @Test
    void referenceSchoolScenariosAToESnapshotAndSqlMatrix() throws Exception {
        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();

        // SMALL school SQL baseline
        AuthSession sm = register("SQL Small 14.1");
        String ySm = createYear(sm, "2027-2028", "2027-06-01", "2028-04-30", true);
        JsonNode calSm = saveBreakCalendar(sm, ySm);
        String smS = createStd(sm, ySm, "V", "V", 1);
        String smC = bulkClasses(sm, ySm, smS, 1).get(0);
        String smSub = createSubject(sm, "ENG", "English");
        putReq(sm, ySm, smS, smSub, 6, 0);
        String smT = createTeacher(sm, "Sm T", "ST");
        setWorkload(sm, ySm, smT, true, 6, 30, 0, null);
        setElig(sm, smT, List.of(smSub));
        String smTa = json(postAssign(sm, ySm, smC, smSub, smT)).get("id").asText();
        postLock(sm, ySm, smTa, slotId(calSm, 1, 1), 1, "Sm lock");

        long smProf = measure(stats, () -> mockMvc.perform(get("/api/v1/academic-years/" + ySm + "/rule-profiles/effective").cookie(sm.jsession())).andExpect(status().isOk()));
        long smPref = measure(stats, () -> mockMvc.perform(get("/api/v1/academic-years/" + ySm + "/standards/" + smS + "/subjects/" + smSub + "/slot-preferences").cookie(sm.jsession())).andExpect(status().isOk()));
        long smLockList = measure(stats, () -> mockMvc.perform(get("/api/v1/academic-years/" + ySm + "/locked-lessons").cookie(sm.jsession())).andExpect(status().isOk()));
        long smReady = measure(stats, () -> mockMvc.perform(get("/api/v1/school/config-status").cookie(sm.jsession())).andExpect(status().isOk()));
        long smSnap = measure(stats, () -> mockMvc.perform(get("/api/v1/academic-years/" + ySm + "/scheduling-inputs/preview").cookie(sm.jsession())).andExpect(status().isOk()));

        // REFERENCE SCHOOL: 6 std, 22 classes, 1,100 avail, 1,096 req, 4 unallocated in VIII, 44 teachers, 264 assignments
        AuthSession rf = register("Synthetic Ref 14.1");
        String y = createYear(rf, "2027-2028", "2027-06-01", "2028-04-30", true);
        JsonNode cal = save50PeriodCalendarNoBreak(rf, y);
        String[] stdCodes = {"V", "VI", "VII", "VIII", "IX", "X"};
        int[] divCounts = {3, 4, 4, 4, 4, 3};
        List<String> stdIds = new ArrayList<>();
        List<List<String>> classesByStd = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            String sid = createStd(rf, y, stdCodes[i], stdCodes[i], i + 1);
            stdIds.add(sid);
            classesByStd.add(bulkClasses(rf, y, sid, divCounts[i]));
        }
        String[] sCodes = {"ENG", "HIN", "MAR", "MATH", "SCI", "HIST", "GEOG", "COMP", "PE", "ART", "MUS", "LIB", "LAB"};
        List<String> sIds = new ArrayList<>();
        for (String sc : sCodes) sIds.add(createSubject(rf, sc, "Subj " + sc));
        int[][] reqs = {
                {7, 6, 5, 8, 7, 4, 4, 3, 2, 2, 1, 1, 0},
                {7, 6, 5, 8, 7, 4, 4, 3, 2, 2, 1, 1, 0},
                {7, 6, 5, 8, 7, 4, 4, 3, 2, 2, 1, 1, 0},
                {7, 6, 5, 8, 7, 4, 4, 2, 2, 2, 1, 1, 0},
                {7, 5, 5, 8, 7, 4, 4, 3, 2, 1, 0, 1, 3},
                {7, 5, 5, 8, 7, 4, 4, 3, 2, 1, 0, 1, 3}
        };
        for (int i = 0; i < 6; i++) {
            for (int j = 0; j < sCodes.length; j++) {
                if (reqs[i][j] > 0) putReq(rf, y, stdIds.get(i), sIds.get(j), reqs[i][j], j == 12 ? 1 : 0);
            }
        }
        String pId = upsertPrincipal(rf, y, true, 2, 7);
        setElig(rf, pId, sIds);
        List<String> tIds = new ArrayList<>();
        int[] remCap = new int[44];
        tIds.add(pId);
        remCap[0] = 7;
        for (int i = 1; i <= 43; i++) {
            String tid = createTeacher(rf, "Teacher " + String.format("%02d", i), "T" + i);
            setWorkload(rf, y, tid, true, 6, 33, null, null);
            setElig(rf, tid, sIds);
            tIds.add(tid);
            remCap[i] = 30;
        }
        Map<String, String> taByClsSubj = new LinkedHashMap<>();
        List<String> labTaIds = new ArrayList<>();
        List<String> singleTaIds = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            for (String cid : classesByStd.get(i)) {
                for (int j = 0; j < sCodes.length; j++) {
                    int w = reqs[i][j];
                    if (w == 0) continue;
                    int chosen = -1, bestRem = -1;
                    for (int k = 0; k < 44; k++) {
                        if (remCap[k] >= w && remCap[k] > bestRem) { bestRem = remCap[k]; chosen = k; }
                    }
                    String taId = json(postAssign(rf, y, cid, sIds.get(j), tIds.get(chosen))).get("id").asText();
                    taByClsSubj.put(cid + ":" + j, taId);
                    if (j == 12) labTaIds.add(taId);
                    if (j == 0) singleTaIds.add(taId);
                    remCap[chosen] -= w;
                }
            }
        }

        // Scenario A: Default profile, 0 prefs, 0 locks => 1,096 remaining, ready inputs!
        JsonNode snapA = json(mockMvc.perform(get("/api/v1/academic-years/" + y + "/scheduling-inputs/preview")
                .cookie(rf.jsession())).andExpect(status().isOk()).andReturn());
        assertThat(snapA.get("inputsValid").asBoolean()).isTrue();
        assertThat(snapA.get("totalLockedPeriods").asInt()).isZero();
        assertThat(snapA.get("totalRemainingPeriods").asInt()).isEqualTo(1096);

        // Scenario B: Custom weights + morning preference on V Math
        mockMvc.perform(post("/api/v1/academic-years/" + y + "/rule-profiles")
                        .cookie(rf.jsession(), rf.xsrf()).header("X-XSRF-TOKEN", rf.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(weightsJson("RefBalanced", 12, 20, 10, 8, 6, 8, 5, 14, true)))
                .andExpect(status().isCreated());
        String vMathPrefUrl = "/api/v1/academic-years/" + y + "/standards/" + stdIds.get(0) + "/subjects/" + sIds.get(3) + "/slot-preferences";
        String vMathEtag = mockMvc.perform(get(vMathPrefUrl).cookie(rf.jsession())).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        mockMvc.perform(put(vMathPrefUrl).cookie(rf.jsession(), rf.xsrf()).header("X-XSRF-TOKEN", rf.csrfToken())
                        .header(HttpHeaders.IF_MATCH, vMathEtag).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("preferences", List.of(
                                Map.of("timeSlotId", slotId(cal, 1, 1), "preferenceType", "PREFERRED"))))))
                .andExpect(status().isOk());

        // Scenario C/D/E: Lock 4 valid singles + 2 valid mandatory double blocks (staggered slots across distinct days/teachers!)
        int lockedSingles = 0, lockedDoubles = 0;
        for (int k = 0; k < 4; k++) {
            String sid = slotId(cal, (k % 5) + 1, k + 1);
            if (postLock(rf, y, singleTaIds.get(k), sid, 1, "Single " + k).getResponse().getStatus() == 201) {
                lockedSingles++;
            }
        }
        for (int k = 0; k < 2; k++) {
            String sid = slotId(cal, (k % 5) + 1, 7); // P7+P8 double block!
            if (postLock(rf, y, labTaIds.get(k), sid, 2, "Lab Double " + k).getResponse().getStatus() == 201) {
                lockedDoubles++;
            }
        }

        JsonNode snapE = json(mockMvc.perform(get("/api/v1/academic-years/" + y + "/scheduling-inputs/preview")
                .cookie(rf.jsession())).andExpect(status().isOk()).andReturn());
        int lockedP = snapE.get("totalLockedPeriods").asInt();
        int remP = snapE.get("totalRemainingPeriods").asInt();
        assertThat(lockedP + remP).isEqualTo(1096);
        assertThat(snapE.get("inputsValid").asBoolean()).isTrue();

        long rfProf = measure(stats, () -> mockMvc.perform(get("/api/v1/academic-years/" + y + "/rule-profiles/effective").cookie(rf.jsession())).andExpect(status().isOk()));
        long rfPref = measure(stats, () -> mockMvc.perform(get(vMathPrefUrl).cookie(rf.jsession())).andExpect(status().isOk()));
        long rfLockList = measure(stats, () -> mockMvc.perform(get("/api/v1/academic-years/" + y + "/locked-lessons").cookie(rf.jsession())).andExpect(status().isOk()));
        long rfReady = measure(stats, () -> mockMvc.perform(get("/api/v1/school/config-status").cookie(rf.jsession())).andExpect(status().isOk()));
        long rfSnap = measure(stats, () -> mockMvc.perform(get("/api/v1/academic-years/" + y + "/scheduling-inputs/preview").cookie(rf.jsession())).andExpect(status().isOk()));

        System.out.printf("PHASE14_1_REF: singles=%d doubles=%d lockedPeriods=%d remainingPeriods=%d valid=%s%n",
                lockedSingles, lockedDoubles, lockedP, remP, snapE.get("inputsValid").asBoolean());
        System.out.printf("PHASE14_1_SQL_MATRIX: prof=(%d,%d) pref=(%d,%d) lockList=(%d,%d) ready=(%d,%d) snap=(%d,%d)%n",
                smProf, rfProf, smPref, rfPref, smLockList, rfLockList, smReady, rfReady, smSnap, rfSnap);
        assertThat(smLockList).isEqualTo(rfLockList);
        assertThat(smSnap).isEqualTo(rfSnap);
    }

    // ---- helpers ----

    private AuthSession register(String name) throws Exception {
        MvcResult cr = mockMvc.perform(get("/api/v1/auth/csrf")).andReturn();
        Cookie xsrf = cr.getResponse().getCookie("XSRF-TOKEN");
        String tok = json(cr).get("token").asText();
        MvcResult reg = mockMvc.perform(post("/api/v1/auth/register")
                        .cookie(xsrf).header("X-XSRF-TOKEN", tok).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "schoolName", name, "timezone", "Asia/Kolkata", "principalName", "Principal",
                                "email", "p141." + UUID.randomUUID().toString().substring(0, 8) + "@example.edu",
                                "password", "SynthP141Pass!1234"))))
                .andExpect(status().isCreated()).andReturn();
        Cookie postXsrf = reg.getResponse().getCookie("XSRF-TOKEN");
        UUID sid = UUID.fromString(json(reg).get("membership").get("schoolId").asText());
        return new AuthSession(sid, reg.getResponse().getCookie("JSESSIONID"),
                postXsrf != null ? postXsrf : xsrf, postXsrf != null ? postXsrf.getValue() : tok);
    }

    private String createYear(AuthSession a, String label, String s, String e, boolean act) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/academic-years")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("label", label, "startDate", s, "endDate", e))))
                .andExpect(status().isCreated()).andReturn();
        String id = json(res).get("id").asText();
        if (act) {
            mockMvc.perform(patch("/api/v1/academic-years/" + id)
                            .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                            .header(HttpHeaders.IF_MATCH, res.getResponse().getHeader(HttpHeaders.ETAG))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"ACTIVE\"}"))
                    .andExpect(status().isOk());
        }
        return id;
    }

    private JsonNode saveBreakCalendar(AuthSession a, String y) throws Exception {
        List<Map<String, Object>> days = new ArrayList<>();
        for (int dow = 1; dow <= 5; dow++) {
            List<Map<String, Object>> slots = List.of(
                    slot(1, "TEACHING", "P1", "08:00", "08:40"),
                    slot(2, "TEACHING", "P2", "08:40", "09:20"),
                    slot(3, "RECESS", "Recess", "09:20", "09:35"),
                    slot(4, "TEACHING", "P3", "09:35", "10:15"),
                    slot(5, "TEACHING", "P4", "10:15", "10:55"),
                    slot(6, "TEACHING", "P5", "10:55", "11:35")
            );
            days.add(Map.of("dayOfWeek", dow, "isWorkingDay", true, "slots", slots));
        }
        days.add(Map.of("dayOfWeek", 6, "isWorkingDay", false, "slots", List.of()));
        days.add(Map.of("dayOfWeek", 7, "isWorkingDay", false, "slots", List.of()));
        return json(mockMvc.perform(put("/api/v1/academic-years/" + y + "/calendar")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"cal-r0\"").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("days", days))))
                .andExpect(status().isOk()).andReturn());
    }

    private JsonNode save50PeriodCalendarNoBreak(AuthSession a, String y) throws Exception {
        List<Map<String, Object>> days = new ArrayList<>();
        for (int dow = 1; dow <= 5; dow++) {
            List<Map<String, Object>> slots = new ArrayList<>();
            int m = 8 * 60;
            for (int p = 1; p <= 10; p++) {
                slots.add(slot(p, "TEACHING", "P" + p,
                        String.format("%02d:%02d", m / 60, m % 60), String.format("%02d:%02d", (m + 40) / 60, (m + 40) % 60)));
                m += 40;
            }
            days.add(Map.of("dayOfWeek", dow, "isWorkingDay", true, "slots", slots));
        }
        days.add(Map.of("dayOfWeek", 6, "isWorkingDay", false, "slots", List.of()));
        days.add(Map.of("dayOfWeek", 7, "isWorkingDay", false, "slots", List.of()));
        return json(mockMvc.perform(put("/api/v1/academic-years/" + y + "/calendar")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"cal-r0\"").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("days", days))))
                .andExpect(status().isOk()).andReturn());
    }

    private static Map<String, Object> slot(int seq, String type, String label, String start, String end) {
        return Map.of("sequenceNo", seq, "slotType", type, "label", label, "startTime", start, "endTime", end);
    }

    private static String slotId(JsonNode cal, int dow, int seq) {
        for (JsonNode d : cal.get("days")) {
            if (d.get("dayOfWeek").asInt() == dow) {
                for (JsonNode s : d.get("slots")) {
                    if (s.get("sequenceNo").asInt() == seq) return s.get("id").asText();
                }
            }
        }
        throw new IllegalArgumentException("Slot not found dow=" + dow + " seq=" + seq);
    }

    private String createStd(AuthSession a, String y, String code, String name, int order) throws Exception {
        return json(mockMvc.perform(post("/api/v1/academic-years/" + y + "/standards")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("code", code, "name", name, "sortOrder", order))))
                .andExpect(status().isCreated()).andReturn()).get("id").asText();
    }

    private List<String> bulkClasses(AuthSession a, String y, String stdId, int count) throws Exception {
        JsonNode items = json(mockMvc.perform(post("/api/v1/academic-years/" + y + "/standards/" + stdId + "/class-sections/bulk")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("prefix", "G", "startNumber", 1, "count", count))))
                .andExpect(status().isCreated()).andReturn()).get("items");
        List<String> out = new ArrayList<>();
        for (JsonNode n : items) out.add(n.get("id").asText());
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

    private void putReq(AuthSession a, String y, String stdId, String subjId, int weekly, int doubles) throws Exception {
        List<Map<String, Integer>> blocks = new ArrayList<>();
        int s = weekly - (2 * doubles);
        if (s > 0) blocks.add(Map.of("durationPeriods", 1, "count", s));
        if (doubles > 0) blocks.add(Map.of("durationPeriods", 2, "count", doubles));
        mockMvc.perform(put("/api/v1/academic-years/" + y + "/standards/" + stdId + "/subject-requirements/" + subjId)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_NONE_MATCH, "*")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("weeklyPeriods", weekly, "blocks", blocks))))
                .andExpect(status().isOk());
    }

    private String createTeacher(AuthSession a, String name, String code) throws Exception {
        return json(mockMvc.perform(post("/api/v1/teachers")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "teacherCode", code, "displayName", name, "employmentType", "FULL_TIME"))))
                .andExpect(status().isCreated()).andReturn()).get("id").asText();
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

    private void setWorkload(AuthSession a, String y, String tid, boolean en, int maxD, int maxW,
                             Integer minFreeD, Integer maxConsec) throws Exception {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("teachingEnabled", en);
        m.put("maxDailyPeriods", maxD);
        m.put("maxWeeklyPeriods", maxW);
        if (minFreeD != null) m.put("minFreePeriodsPerDay", minFreeD);
        if (maxConsec != null) m.put("maxConsecutivePeriods", maxConsec);
        mockMvc.perform(put("/api/v1/academic-years/" + y + "/teachers/" + tid + "/workload-policy")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(m)))
                .andExpect(status().isOk());
    }

    private void setElig(AuthSession a, String tid, List<String> subjIds) throws Exception {
        String etag = mockMvc.perform(get("/api/v1/teachers/" + tid + "/eligibilities").cookie(a.jsession()))
                .andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        List<Map<String, String>> eligs = subjIds.stream().map(id -> Map.of("subjectId", id)).toList();
        mockMvc.perform(put("/api/v1/teachers/" + tid + "/eligibilities")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, etag).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("eligibilities", eligs))))
                .andExpect(status().isOk());
    }

    private MvcResult postAssign(AuthSession a, String y, String cid, String sid, String tid) throws Exception {
        return mockMvc.perform(post("/api/v1/academic-years/" + y + "/teaching-assignments")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "classSectionId", cid, "subjectId", sid, "teacherId", tid))))
                .andReturn();
    }

    private MvcResult postLock(AuthSession a, String y, String taId, String slotId, int dur, String reason) throws Exception {
        return mockMvc.perform(post("/api/v1/academic-years/" + y + "/locked-lessons")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "teachingAssignmentId", taId, "startTimeSlotId", slotId,
                                "durationPeriods", dur, "lockReason", reason))))
                .andReturn();
    }

    private String weightsJson(String name, int s01, int s02, int s03, int s04, int s05, int s06, int s07, int s09,
                               boolean act) throws Exception {
        return objectMapper.writeValueAsString(Map.of(
                "name", name, "activateAsDefault", act,
                "weights", Map.of(
                        "balancedDailyLoad", s01, "minimizeTeacherGaps", s02,
                        "subjectDistribution", s03, "preferredMorningSubjects", s04,
                        "avoidLateSubjects", s05, "preferredTeacherPeriods", s06,
                        "balancedFreeSpread", s07, "avoidAdjacentSingles", s09)));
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

    private JsonNode json(MvcResult res) throws Exception {
        return objectMapper.readTree(res.getResponse().getContentAsString());
    }

    @FunctionalInterface
    interface ThrowingRunnable {
        void run() throws Exception;
    }
}
