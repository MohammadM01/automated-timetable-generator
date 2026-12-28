package io.github.mohammadm01.ismtimetables;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.persistence.EntityManagerFactory;
import jakarta.servlet.http.Cookie;
import java.nio.file.Path;
import java.sql.Connection;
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
 * Phase 14.2 verification closure integration tests against real PostgreSQL 17.12 Testcontainers:
 * remaining concurrency races (#4, #8–#15), calendar break-split & malformed occupancy guards,
 * accounting invariants, snapshot REPEATABLE_READ consistency, and create/move/delete lock SQL counts.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class Phase142VerificationClosureIntegrationTest {

    private static final String MIGRATOR_USER = "ism_p142_migrator";
    private static final String APP_USER = "ism_p142_runtime";
    private static final String ADMIN_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String MIGRATOR_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String APP_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-bookworm")
            .withDatabaseName("ism_p142_it")
            .withUsername("ism_p142_admin")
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
    void remainingConcurrencyScenarios4And8Through15SerializeSafely() throws Exception {
        AuthSession a = register("P142Races");
        String y = createYear(a, "2027-2028", "2027-06-01", "2028-04-30", true);
        JsonNode cal = saveBreakCalendar(a, y);
        String stdV = createStd(a, y, "V", "V", 1);
        List<String> cls = bulkClasses(a, y, stdV, 2);
        String g1 = cls.get(0);
        String g2 = cls.get(1);
        String sci = createSubject(a, "SCI", "Science");
        String eng = createSubject(a, "ENG", "English");
        putReq(a, y, stdV, sci, 6, 2); // 2 singles + 2 doubles
        putReq(a, y, stdV, eng, 4, 0);

        String t1 = createTeacher(a, "RT1", "RT1");
        String t2 = createTeacher(a, "RT2", "RT2");
        String pTid = upsertPrincipal(a, y, true, 2, 7);
        setWorkload(a, y, t1, true, 6, 30, 0, 4);
        setWorkload(a, y, t2, true, 6, 30, 0, 4);
        setElig(a, t1, List.of(sci, eng));
        setElig(a, t2, List.of(sci, eng));
        setElig(a, pTid, List.of(eng));

        String taSci1 = json(postAssign(a, y, g1, sci, t1)).get("id").asText();
        String taEng1 = json(postAssign(a, y, g1, eng, t2)).get("id").asText();
        String taEng2 = json(postAssign(a, y, g2, eng, pTid)).get("id").asText();

        String d1p1 = slotId(cal, 1, 1);
        String d1p2 = slotId(cal, 1, 2);
        String d1p3 = slotId(cal, 1, 4);
        String d2p1 = slotId(cal, 2, 1);
        String d2p2 = slotId(cal, 2, 2);
        String d3p1 = slotId(cal, 3, 1);
        String d4p1 = slotId(cal, 4, 1);
        String d5p1 = slotId(cal, 5, 1);

        // #4: Single lesson overlaps slot #2 (d1p2) of a double block (d1p1, d1p2) -> [201, 409]
        List<Integer> r4 = runTwoConcurrent(
                () -> postLock(a, y, taSci1, d1p1, 2, "Double").getResponse().getStatus(),
                () -> postLock(a, y, taEng1, d1p2, 1, "SingleOnSlot2").getResponse().getStatus());
        assertThat(r4).containsExactlyInAnyOrder(201, 409);

        // Create a dedicated lock to race move vs delete (#8)
        MvcResult mvSeed = postLock(a, y, taEng1, d2p1, 1, "MoveVsDel");
        assertThat(mvSeed.getResponse().getStatus()).isEqualTo(201);
        String mvId = json(mvSeed).get("id").asText();
        String mvEtag = mvSeed.getResponse().getHeader(HttpHeaders.ETAG);
        List<Integer> r8 = runTwoConcurrent(
                () -> mockMvc.perform(patch("/api/v1/academic-years/" + y + "/locked-lessons/" + mvId)
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, mvEtag)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(Map.of("startTimeSlotId", d2p2, "durationPeriods", 1))))
                        .andReturn().getResponse().getStatus(),
                () -> mockMvc.perform(delete("/api/v1/academic-years/" + y + "/locked-lessons/" + mvId)
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, mvEtag))
                        .andReturn().getResponse().getStatus());
        assertThat(r8.stream().sorted().toList())
                .isIn(List.of(200, 412), List.of(204, 404), List.of(204, 412));

        // #9: Teacher availability (mark d3p1 UNAVAILABLE) vs locking t1 at d3p1
        String t1AvEtag = mockMvc.perform(get("/api/v1/academic-years/" + y + "/teachers/" + t1 + "/availability")
                .cookie(a.jsession())).andExpect(status().isOk()).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        List<Integer> r9 = runTwoConcurrent(
                () -> mockMvc.perform(put("/api/v1/academic-years/" + y + "/teachers/" + t1 + "/availability")
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, t1AvEtag)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(Map.of(
                                        "unavailableDays", List.of(),
                                        "preferences", List.of(Map.of("timeSlotId", d3p1, "preferenceType", "UNAVAILABLE"))))))
                        .andReturn().getResponse().getStatus(),
                () -> postLock(a, y, taSci1, d3p1, 1, "VsTAvail").getResponse().getStatus());
        assertThat(r9).allMatch(s -> s == 200 || s == 201 || s == 409 || s == 422);

        // #10: Class unavailability (mark g1 d4p1 UNAVAILABLE) vs locking g1 at d4p1
        String g1AvEtag = mockMvc.perform(get("/api/v1/academic-years/" + y + "/class-sections/" + g1 + "/unavailability")
                .cookie(a.jsession())).andExpect(status().isOk()).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        List<Integer> r10 = runTwoConcurrent(
                () -> mockMvc.perform(put("/api/v1/academic-years/" + y + "/class-sections/" + g1 + "/unavailability")
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, g1AvEtag)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(Map.of(
                                        "unavailableDays", List.of(),
                                        "unavailableSlots", List.of(Map.of("timeSlotId", d4p1, "reason", "Assembly"))))))
                        .andReturn().getResponse().getStatus(),
                () -> postLock(a, y, taSci1, d4p1, 1, "VsCAvail").getResponse().getStatus());
        assertThat(r10).allMatch(s -> s == 200 || s == 201 || s == 409 || s == 422);

        // #11: Assignment reassignment vs locking taEng1 at d5p1
        String taEng1Etag = mockMvc.perform(get("/api/v1/academic-years/" + y + "/teaching-assignments/" + taEng1)
                .cookie(a.jsession())).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        List<Integer> r11 = runTwoConcurrent(
                () -> mockMvc.perform(patch("/api/v1/academic-years/" + y + "/teaching-assignments/" + taEng1)
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, taEng1Etag)
                                .contentType(MediaType.APPLICATION_JSON).content("{\"teacherId\":\"" + t1 + "\"}"))
                        .andReturn().getResponse().getStatus(),
                () -> postLock(a, y, taEng1, d5p1, 1, "VsReassign").getResponse().getStatus());
        assertThat(r11.stream().sorted().toList())
                .isIn(List.of(200, 201), List.of(201, 409));

        // #12: Curriculum reduction (ENG 4 -> 0 doubles, 1 single) vs locking ENG at d1p3
        String engReqEtag = mockMvc.perform(get("/api/v1/academic-years/" + y + "/standards/" + stdV + "/subject-requirements/" + eng)
                .cookie(a.jsession())).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        List<Integer> r12 = runTwoConcurrent(
                () -> mockMvc.perform(put("/api/v1/academic-years/" + y + "/standards/" + stdV + "/subject-requirements/" + eng)
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, engReqEtag)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(Map.of(
                                        "weeklyPeriods", 1, "blocks", List.of(Map.of("durationPeriods", 1, "count", 1))))))
                        .andReturn().getResponse().getStatus(),
                () -> postLock(a, y, taEng1, d1p3, 1, "VsCurrReduce").getResponse().getStatus());
        assertThat(r12).allMatch(s -> s == 200 || s == 201 || s == 409 || s == 422);

        // #13: Calendar edit (remove day 5 slot d5p1) vs locking d5p1 (or verify locked slot stays protected)
        String calEtag = mockMvc.perform(get("/api/v1/academic-years/" + y + "/calendar")
                .cookie(a.jsession())).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        List<Map<String, Object>> modDays = buildDaysWithoutSlot(cal, 5, 1);
        List<Integer> r13 = runTwoConcurrent(
                () -> mockMvc.perform(put("/api/v1/academic-years/" + y + "/calendar")
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, calEtag)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(Map.of("days", modDays))))
                        .andReturn().getResponse().getStatus(),
                () -> postLock(a, y, taSci1, d5p1, 1, "VsCalEdit").getResponse().getStatus());
        assertThat(r13).allMatch(s -> s == 200 || s == 201 || s == 409 || s == 422 || s == 404);

        // #14: Principal teaching disablement vs locking principal assignment
        String prEtag = mockMvc.perform(get("/api/v1/academic-years/" + y + "/principal-profile")
                .cookie(a.jsession())).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        List<Integer> r14 = runTwoConcurrent(
                () -> mockMvc.perform(put("/api/v1/academic-years/" + y + "/principal-profile")
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, prEtag)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(Map.of(
                                        "teachingEnabled", false,
                                        "workloadPolicy", Map.of("teachingEnabled", false, "maxDailyPeriods", 0, "maxWeeklyPeriods", 0)))))
                        .andReturn().getResponse().getStatus(),
                () -> postLock(a, y, taEng2, d2p2, 1, "VsPrincDisable").getResponse().getStatus());
        assertThat(r14).allMatch(s -> s == 200 || s == 201 || s == 409 || s == 422);

        // #15: Snapshot preparation (REPEATABLE_READ) vs concurrent config mutation (rule profile create)
        List<Integer> r15 = runTwoConcurrent(
                () -> {
                    MvcResult sr = mockMvc.perform(get("/api/v1/academic-years/" + y + "/scheduling-inputs/preview")
                            .cookie(a.jsession())).andReturn();
                    JsonNode sn = json(sr);
                    assertThat(sn.get("totalValidAssignedPeriods").asInt() + sn.get("totalUnassignedPeriods").asInt())
                            .isEqualTo(sn.get("totalRequiredPeriods").asInt());
                    return sr.getResponse().getStatus();
                },
                () -> mockMvc.perform(post("/api/v1/academic-years/" + y + "/rule-profiles")
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(weightsJson("SnapRace", 12, 22, 10, 5, 5, 8, 5, 12, true)))
                        .andReturn().getResponse().getStatus());
        assertThat(r15).containsExactlyInAnyOrder(200, 201);

        // Final consistency audit: NO unexpected 500s; preview snapshot valid accounting
        JsonNode finalSnap = json(mockMvc.perform(get("/api/v1/academic-years/" + y + "/scheduling-inputs/preview")
                .cookie(a.jsession())).andExpect(status().isOk()).andReturn());
        assertThat(finalSnap.get("totalValidAssignedPeriods").asInt() + finalSnap.get("totalUnassignedPeriods").asInt())
                .isEqualTo(finalSnap.get("totalRequiredPeriods").asInt());
        System.out.printf("PHASE14_2_RACES: r4=%s r8=%s r9=%s r10=%s r11=%s r12=%s r13=%s r14=%s r15=%s%n",
                r4, r8, r9, r10, r11, r12, r13, r14, r15);
    }

    @Test
    void calendarBreakSplitGuardMalformedOccupancyAndFailedMoveRollback() throws Exception {
        AuthSession a = register("P142Integrity");
        String y = createYear(a, "2027-2028", "2027-06-01", "2028-04-30", true);
        JsonNode cal = saveBreakCalendar(a, y);
        String stdV = createStd(a, y, "V", "V", 1);
        String g1 = bulkClasses(a, y, stdV, 1).get(0);
        String sci = createSubject(a, "SCI", "Science");
        putReq(a, y, stdV, sci, 7, 2); // 3 singles + 2 doubles
        String t1 = createTeacher(a, "IT1", "IT1");
        setWorkload(a, y, t1, true, 6, 30, 0, 4);
        setElig(a, t1, List.of(sci));
        String ta = json(postAssign(a, y, g1, sci, t1)).get("id").asText();

        String d1p1 = slotId(cal, 1, 1);
        String d1p2 = slotId(cal, 1, 2);
        String d1rec = slotId(cal, 1, 3);
        String d1p3 = slotId(cal, 1, 4);

        // Lock double (P1, P2) and single (P3) -> Science 7 = 3 locked, 4 remaining
        MvcResult ld = postLock(a, y, ta, d1p1, 2, "LabD");
        assertThat(ld.getResponse().getStatus()).isEqualTo(201);
        String ldId = json(ld).get("id").asText();
        MvcResult ls = postLock(a, y, ta, d1p3, 1, "Single1");
        assertThat(ls.getResponse().getStatus()).isEqualTo(201);
        String lsId = json(ls).get("id").asText();
        String lsEtag = ls.getResponse().getHeader(HttpHeaders.ETAG);

        // Verify exact accounting: 7 required = 3 locked + 4 remaining
        JsonNode list = json(mockMvc.perform(get("/api/v1/academic-years/" + y + "/locked-lessons")
                .cookie(a.jsession())).andExpect(status().isOk()).andReturn());
        assertThat(list.get("lockedSingleCount").asInt()).isEqualTo(1);
        assertThat(list.get("lockedDoubleBlockCount").asInt()).isEqualTo(1);
        assertThat(list.get("totalLockedPeriods").asInt()).isEqualTo(3);
        assertThat(list.get("totalRemainingPeriods").asInt()).isEqualTo(4);

        // Calendar edit inserting a RECESS between locked double (P1, P2) -> MUST return 409!
        String calEtag = mockMvc.perform(get("/api/v1/academic-years/" + y + "/calendar")
                .cookie(a.jsession())).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        List<Map<String, Object>> splitBreakDays = buildDaysWithInsertedBreak(cal, d1p1, d1p2);
        mockMvc.perform(put("/api/v1/academic-years/" + y + "/calendar")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, calEtag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("days", splitBreakDays))))
                .andExpect(status().isConflict());

        // Calendar edit inserting a 20-min clock gap between locked double (P1, P2) -> MUST return 409!
        List<Map<String, Object>> splitGapDays = buildDaysWithGap(cal, d1p1, d1p2);
        mockMvc.perform(put("/api/v1/academic-years/" + y + "/calendar")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, calEtag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("days", splitGapDays))))
                .andExpect(status().isConflict());

        // Failed move onto occupied slot / recess preserves original occupancy at P3!
        mockMvc.perform(patch("/api/v1/academic-years/" + y + "/locked-lessons/" + lsId)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, lsEtag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("startTimeSlotId", d1p2, "durationPeriods", 1))))
                .andExpect(status().isConflict());
        mockMvc.perform(patch("/api/v1/academic-years/" + y + "/locked-lessons/" + lsId)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, lsEtag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("startTimeSlotId", d1rec, "durationPeriods", 1))))
                .andExpect(status().isUnprocessableEntity());
        assertThat(json(mockMvc.perform(get("/api/v1/academic-years/" + y + "/locked-lessons/" + lsId)
                .cookie(a.jsession())).andReturn()).get("occupiedSlotIds").get(0).asText()).isEqualTo(d1p3);

        // Malformed incomplete occupancy (delete slot_offset=1 via admin JDBC) -> validator flags INCOMPLETE_BLOCK_OCCUPANCY!
        try (Connection conn = dataSource.getConnection(); Statement stmt = conn.createStatement()) {
            stmt.execute("DELETE FROM ism_app.locked_lesson_slots WHERE locked_lesson_id = '" + ldId + "' AND slot_offset = 1");
        }
        JsonNode malformed = json(mockMvc.perform(get("/api/v1/academic-years/" + y + "/locked-lessons/" + ldId)
                .cookie(a.jsession())).andExpect(status().isOk()).andReturn());
        assertThat(malformed.get("valid").asBoolean()).isFalse();
        assertThat(malformed.get("issues").toString()).contains("INCOMPLETE_BLOCK_OCCUPANCY");
    }

    @Test
    void writeSqlMeasurementsSmallVsReferenceAndBreakResetHttpVerification() throws Exception {
        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();

        // Small school write SQL baseline
        AuthSession sm = register("P142SqlSmall");
        String ySm = createYear(sm, "2027-2028", "2027-06-01", "2028-04-30", true);
        JsonNode calSm = saveBreakCalendar(sm, ySm);
        String smS = createStd(sm, ySm, "V", "V", 1);
        String smC = bulkClasses(sm, ySm, smS, 1).get(0);
        String smSub = createSubject(sm, "ENG", "English");
        putReq(sm, ySm, smS, smSub, 6, 1);
        String smT = createTeacher(sm, "ST", "ST");
        setWorkload(sm, ySm, smT, true, 6, 30, 0, 3);
        setElig(sm, smT, List.of(smSub));
        String smTa = json(postAssign(sm, ySm, smC, smSub, smT)).get("id").asText();

        // HTTP verification of break-crossing double rejected under BOTH breakResetsConsecutive=true and false
        String p1 = slotId(calSm, 1, 1);
        String p2 = slotId(calSm, 1, 2);
        String p3 = slotId(calSm, 1, 4);
        assertThat(postLock(sm, ySm, smTa, p2, 2, "CrossTrue").getResponse().getStatus()).isEqualTo(422);
        String sEtag = mockMvc.perform(get("/api/v1/school/settings").cookie(sm.jsession()))
                .andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        mockMvc.perform(put("/api/v1/school/settings")
                        .cookie(sm.jsession(), sm.xsrf()).header("X-XSRF-TOKEN", sm.csrfToken())
                        .header(HttpHeaders.IF_MATCH, sEtag).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"unusedSlotPolicy\":\"ALLOW_FREE_PERIODS\",\"breakResetsConsecutive\":false,\"defaultMaxConsecutivePeriods\":3}"))
                .andExpect(status().isOk());
        assertThat(postLock(sm, ySm, smTa, p2, 2, "CrossFalse").getResponse().getStatus()).isEqualTo(422);

        // Measure create / move / delete lock SQL on small school
        stats.clear();
        MvcResult smCreate = postLock(sm, ySm, smTa, p1, 1, "SmC");
        long smCreateSql = stats.getPrepareStatementCount();
        String smLockId = json(smCreate).get("id").asText();
        String smEtag = smCreate.getResponse().getHeader(HttpHeaders.ETAG);

        stats.clear();
        MvcResult smMove = mockMvc.perform(patch("/api/v1/academic-years/" + ySm + "/locked-lessons/" + smLockId)
                        .cookie(sm.jsession(), sm.xsrf()).header("X-XSRF-TOKEN", sm.csrfToken())
                        .header(HttpHeaders.IF_MATCH, smEtag).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("startTimeSlotId", p3, "durationPeriods", 1))))
                .andExpect(status().isOk()).andReturn();
        long smMoveSql = stats.getPrepareStatementCount();

        stats.clear();
        mockMvc.perform(delete("/api/v1/academic-years/" + ySm + "/locked-lessons/" + smLockId)
                        .cookie(sm.jsession(), sm.xsrf()).header("X-XSRF-TOKEN", sm.csrfToken())
                        .header(HttpHeaders.IF_MATCH, smMove.getResponse().getHeader(HttpHeaders.ETAG)))
                .andExpect(status().isNoContent());
        long smDeleteSql = stats.getPrepareStatementCount();

        // Full reference school (6 std, 22 classes, 44 teachers, 264 assignments, 1,096 req)
        AuthSession rf = register("P142SqlRef");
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
        String pTid = upsertPrincipal(rf, y, true, 2, 7);
        List<String> tIds = new ArrayList<>();
        int[] remCap = new int[44];
        tIds.add(pTid);
        remCap[0] = 7;
        setElig(rf, pTid, sIds);
        for (int t = 1; t < 44; t++) {
            String tid = createTeacher(rf, "Ref T" + t, "RT" + t);
            setWorkload(rf, y, tid, true, 6, 30, 0, null);
            setElig(rf, tid, sIds);
            tIds.add(tid);
            remCap[t] = 30;
        }
        String sampleTa = null;
        for (int i = 0; i < 6; i++) {
            for (String cid : classesByStd.get(i)) {
                for (int j = 0; j < sCodes.length; j++) {
                    int demand = reqs[i][j];
                    if (demand == 0) continue;
                    int pick = -1;
                    if (demand == 2 && remCap[0] >= 2) pick = 0;
                    else {
                        for (int t = 1; t < 44; t++) {
                            if (remCap[t] >= demand && (pick == -1 || remCap[t] > remCap[pick])) pick = t;
                        }
                    }
                    remCap[pick] -= demand;
                    String aid = json(postAssign(rf, y, cid, sIds.get(j), tIds.get(pick))).get("id").asText();
                    if (sampleTa == null) sampleTa = aid;
                }
            }
        }

        String rP1 = slotId(cal, 1, 1);
        String rP2 = slotId(cal, 1, 2);
        stats.clear();
        MvcResult rfCreate = postLock(rf, y, sampleTa, rP1, 1, "RefC");
        long rfCreateSql = stats.getPrepareStatementCount();
        String rfLockId = json(rfCreate).get("id").asText();
        String rfEtag = rfCreate.getResponse().getHeader(HttpHeaders.ETAG);

        stats.clear();
        MvcResult rfMove = mockMvc.perform(patch("/api/v1/academic-years/" + y + "/locked-lessons/" + rfLockId)
                        .cookie(rf.jsession(), rf.xsrf()).header("X-XSRF-TOKEN", rf.csrfToken())
                        .header(HttpHeaders.IF_MATCH, rfEtag).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("startTimeSlotId", rP2, "durationPeriods", 1))))
                .andExpect(status().isOk()).andReturn();
        long rfMoveSql = stats.getPrepareStatementCount();

        stats.clear();
        mockMvc.perform(delete("/api/v1/academic-years/" + y + "/locked-lessons/" + rfLockId)
                        .cookie(rf.jsession(), rf.xsrf()).header("X-XSRF-TOKEN", rf.csrfToken())
                        .header(HttpHeaders.IF_MATCH, rfMove.getResponse().getHeader(HttpHeaders.ETAG)))
                .andExpect(status().isNoContent());
        long rfDeleteSql = stats.getPrepareStatementCount();

        System.out.printf("PHASE14_2_WRITE_SQL: create=(%d,%d) move=(%d,%d) delete=(%d,%d)%n",
                smCreateSql, rfCreateSql, smMoveSql, rfMoveSql, smDeleteSql, rfDeleteSql);
    }

    // ---------------- Helpers ----------------

    private List<Map<String, Object>> buildDaysWithoutSlot(JsonNode cal, int dropDow, int dropSeq) {
        List<Map<String, Object>> days = new ArrayList<>();
        for (JsonNode d : cal.get("days")) {
            int dow = d.get("dayOfWeek").asInt();
            List<Map<String, Object>> slots = new ArrayList<>();
            for (JsonNode s : d.get("slots")) {
                if (dow == dropDow && s.get("sequenceNo").asInt() == dropSeq) continue;
                slots.add(copySlot(s, s.get("sequenceNo").asInt(), s.get("startTime").asText(), s.get("endTime").asText()));
            }
            days.add(Map.of("dayOfWeek", dow, "isWorkingDay", d.get("isWorkingDay").asBoolean(), "slots", slots));
        }
        return days;
    }

    private List<Map<String, Object>> buildDaysWithInsertedBreak(JsonNode cal, String id1, String id2) {
        List<Map<String, Object>> days = new ArrayList<>();
        for (JsonNode d : cal.get("days")) {
            List<Map<String, Object>> slots = new ArrayList<>();
            for (JsonNode s : d.get("slots")) {
                String id = s.get("id").asText();
                if (id.equals(id1)) {
                    slots.add(copySlot(s, 1, "08:00", "08:30"));
                    slots.add(Map.of("sequenceNo", 2, "slotType", "RECESS", "label", "SplitBreak", "startTime", "08:30", "endTime", "08:40"));
                } else if (id.equals(id2)) {
                    slots.add(copySlot(s, 3, "08:40", "09:20"));
                } else {
                    int seq = d.get("dayOfWeek").asInt() == 1 ? s.get("sequenceNo").asInt() + 1 : s.get("sequenceNo").asInt();
                    slots.add(copySlot(s, seq, s.get("startTime").asText(), s.get("endTime").asText()));
                }
            }
            days.add(Map.of("dayOfWeek", d.get("dayOfWeek").asInt(), "isWorkingDay", d.get("isWorkingDay").asBoolean(), "slots", slots));
        }
        return days;
    }

    private List<Map<String, Object>> buildDaysWithGap(JsonNode cal, String id1, String id2) {
        List<Map<String, Object>> days = new ArrayList<>();
        for (JsonNode d : cal.get("days")) {
            List<Map<String, Object>> slots = new ArrayList<>();
            for (JsonNode s : d.get("slots")) {
                String id = s.get("id").asText();
                if (id.equals(id1)) {
                    slots.add(copySlot(s, 1, "08:00", "08:25"));
                } else if (id.equals(id2)) {
                    slots.add(copySlot(s, 2, "08:45", "09:20"));
                } else {
                    slots.add(copySlot(s, s.get("sequenceNo").asInt(), s.get("startTime").asText(), s.get("endTime").asText()));
                }
            }
            days.add(Map.of("dayOfWeek", d.get("dayOfWeek").asInt(), "isWorkingDay", d.get("isWorkingDay").asBoolean(), "slots", slots));
        }
        return days;
    }

    private Map<String, Object> copySlot(JsonNode s, int seq, String start, String end) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", s.get("id").asText());
        m.put("sequenceNo", seq);
        m.put("slotType", s.get("slotType").asText());
        m.put("label", s.get("label").asText());
        m.put("startTime", start);
        m.put("endTime", end);
        return m;
    }

    private AuthSession register(String name) throws Exception {
        MvcResult cr = mockMvc.perform(get("/api/v1/auth/csrf")).andExpect(status().isOk()).andReturn();
        Cookie xsrf = cr.getResponse().getCookie("XSRF-TOKEN");
        String tok = json(cr).get("token").asText();
        MvcResult reg = mockMvc.perform(post("/api/v1/auth/register")
                        .cookie(xsrf).header("X-XSRF-TOKEN", tok).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "schoolName", name, "timezone", "Asia/Kolkata", "principalName", "Principal",
                                "email", "p142." + UUID.randomUUID().toString().substring(0, 8) + "@example.edu",
                                "password", "SynthP142Pass!1234"))))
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
            days.add(Map.of("dayOfWeek", dow, "isWorkingDay", true, "slots", List.of(
                    slot(1, "TEACHING", "P1", "08:00", "08:40"),
                    slot(2, "TEACHING", "P2", "08:40", "09:20"),
                    slot(3, "RECESS", "Recess", "09:20", "09:35"),
                    slot(4, "TEACHING", "P3", "09:35", "10:15"),
                    slot(5, "TEACHING", "P4", "10:15", "10:55"),
                    slot(6, "TEACHING", "P5", "10:55", "11:35"))));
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

    private JsonNode json(MvcResult res) throws Exception {
        return objectMapper.readTree(res.getResponse().getContentAsString());
    }
}
