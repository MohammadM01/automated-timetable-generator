package io.github.mohammadm01.ismtimetables;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
 * Comprehensive Phase 10 integration tests against real PostgreSQL 17.12 Testcontainers
 * covering profile, settings, revisions, academic years, terms, dynamic 50-period calendar,
 * continuity & unmodeled gaps, swap-safe replacement, stable UUIDs, ETag/If-Match concurrency,
 * direct DB GiST exclusions, cross-school composite FKs, least privilege, readiness, and audits.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class SchoolConfigurationIntegrationTest {

    private static final String MIGRATOR_USER = "ism_sc_migrator";
    private static final String APP_USER = "ism_sc_runtime";
    private static final String ADMIN_PASSWORD = randomSecret();
    private static final String MIGRATOR_PASSWORD = randomSecret();
    private static final String APP_PASSWORD = randomSecret();

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-bookworm")
            .withDatabaseName("ism_schoolconfig_it")
            .withUsername("ism_sc_admin")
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
    private MockMvc mockMvc;

    @Autowired
    private DataSource dataSource;

    private static String randomSecret() {
        return "it_" + UUID.randomUUID().toString().replace("-", "");
    }

    private record AuthSession(Cookie jsession, Cookie xsrf, String csrfToken, UUID schoolId) {
    }

    private AuthSession register(String schoolName) throws Exception {
        MvcResult csrfRes = mockMvc.perform(get("/api/v1/auth/csrf"))
                .andExpect(status().isOk())
                .andReturn();
        Cookie preXsrf = csrfRes.getResponse().getCookie("XSRF-TOKEN");
        String preToken = objectMapper.readTree(csrfRes.getResponse().getContentAsString()).get("token").asText();
        String email = "sc." + UUID.randomUUID().toString().substring(0, 8) + "@example.edu";
        String body = objectMapper.writeValueAsString(Map.of(
                "schoolName", schoolName,
                "timezone", "Asia/Kolkata",
                "principalName", "Sample Principal",
                "email", email,
                "password", "SchoolConfigPass!1234"
        ));
        MvcResult res = mockMvc.perform(post("/api/v1/auth/register")
                        .cookie(preXsrf)
                        .header("X-XSRF-TOKEN", preToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();
        Cookie jsession = res.getResponse().getCookie("JSESSIONID");
        Cookie postXsrf = res.getResponse().getCookie("XSRF-TOKEN");
        UUID schoolId = UUID.fromString(
                objectMapper.readTree(res.getResponse().getContentAsString())
                        .get("membership").get("schoolId").asText()
        );
        return new AuthSession(jsession, postXsrf, postXsrf.getValue(), schoolId);
    }

    private String createYear(AuthSession s, String label, String start, String end) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/academic-years")
                        .cookie(s.jsession(), s.xsrf())
                        .header("X-XSRF-TOKEN", s.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "label", label, "startDate", start, "endDate", end))))
                .andExpect(status().isCreated())
                .andExpect(header().exists(HttpHeaders.ETAG))
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("id").asText();
    }

    private List<Map<String, Object>> buildStandardDaySlots(int teachingPeriods, boolean includeAssembly) {
        List<Map<String, Object>> slots = new ArrayList<>();
        int seq = 1;
        int hour = 8;
        int min = 0;

        if (includeAssembly) {
            slots.add(slot(seq++, "ASSEMBLY", "Assembly", fmt(hour, min), fmt(hour, min + 15)));
            min += 15;
        }
        for (int p = 1; p <= teachingPeriods; p++) {
            int nextTotal = hour * 60 + min + 40;
            slots.add(slot(seq++, "TEACHING", "P" + p, fmt(hour, min), fmt(nextTotal / 60, nextTotal % 60)));
            hour = nextTotal / 60;
            min = nextTotal % 60;
            if (p == 3) {
                int rEnd = hour * 60 + min + 15;
                slots.add(slot(seq++, "RECESS", "Short Recess", fmt(hour, min), fmt(rEnd / 60, rEnd % 60)));
                hour = rEnd / 60;
                min = rEnd % 60;
            } else if (p == 6 && teachingPeriods > 6) {
                int lEnd = hour * 60 + min + 30;
                slots.add(slot(seq++, "LUNCH", "Lunch Break", fmt(hour, min), fmt(lEnd / 60, lEnd % 60)));
                hour = lEnd / 60;
                min = lEnd % 60;
            }
        }
        return slots;
    }

    private static Map<String, Object> slot(int seq, String type, String label, String start, String end) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("sequenceNo", seq);
        m.put("slotType", type);
        m.put("label", label);
        m.put("startTime", start);
        m.put("endTime", end);
        return m;
    }

    private static String fmt(int h, int m) {
        return String.format("%02d:%02d", h, m);
    }

    // Checks #1-#12: Profile cosmetic vs timezone rev bump, settings rev bump, ETag missing/stale, identical no-op
    @Test
    void profileAndSettingsRespectEtagAndSchedulingRevisionSemantics() throws Exception {
        AuthSession s = register("Profile School");

        // GET profile
        MvcResult profGet = mockMvc.perform(get("/api/v1/school").cookie(s.jsession()))
                .andExpect(status().isOk())
                .andExpect(header().exists(HttpHeaders.ETAG))
                .andExpect(jsonPath("$.schedulingConfigRevision").value(1))
                .andReturn();
        String profEtag = profGet.getResponse().getHeader(HttpHeaders.ETAG);

        // Missing If-Match -> 428 PRECONDITION_REQUIRED
        mockMvc.perform(patch("/api/v1/school")
                        .cookie(s.jsession(), s.xsrf()).header("X-XSRF-TOKEN", s.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Renamed School\"}"))
                .andExpect(status().isPreconditionRequired())
                .andExpect(jsonPath("$.errorCode").value("PRECONDITION_REQUIRED"));

        // Cosmetic update preserves schedulingConfigRevision (=1) and bumps versionLock/ETag
        MvcResult profPatched = mockMvc.perform(patch("/api/v1/school")
                        .cookie(s.jsession(), s.xsrf()).header("X-XSRF-TOKEN", s.csrfToken())
                        .header(HttpHeaders.IF_MATCH, profEtag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Renamed Academy\",\"address\":\"123 Main St\",\"contactEmail\":\"info@example.edu\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Renamed Academy"))
                .andExpect(jsonPath("$.schedulingConfigRevision").value(1))
                .andReturn();
        String newProfEtag = profPatched.getResponse().getHeader(HttpHeaders.ETAG);
        assertThat(newProfEtag).isNotEqualTo(profEtag);

        // Stale ETag -> 412 PRECONDITION_FAILED
        mockMvc.perform(patch("/api/v1/school")
                        .cookie(s.jsession(), s.xsrf()).header("X-XSRF-TOKEN", s.csrfToken())
                        .header(HttpHeaders.IF_MATCH, profEtag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Stale Update\"}"))
                .andExpect(status().isPreconditionFailed())
                .andExpect(jsonPath("$.errorCode").value("PRECONDITION_FAILED"));

        // Settings update bumps schedulingConfigRevision (1 -> 2)
        MvcResult setGet = mockMvc.perform(get("/api/v1/school/settings").cookie(s.jsession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unusedSlotPolicy").value("PREFER_END_OF_DAY"))
                .andReturn();
        String setEtag = setGet.getResponse().getHeader(HttpHeaders.ETAG);

        String settingsBody = "{\"unusedSlotPolicy\":\"ALLOW_FREE_PERIODS\",\"breakResetsConsecutive\":false,\"defaultMaxConsecutivePeriods\":4}";
        MvcResult setUpd = mockMvc.perform(put("/api/v1/school/settings")
                        .cookie(s.jsession(), s.xsrf()).header("X-XSRF-TOKEN", s.csrfToken())
                        .header(HttpHeaders.IF_MATCH, setEtag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(settingsBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.schedulingConfigRevision").value(2))
                .andExpect(jsonPath("$.unusedSlotPolicy").value("ALLOW_FREE_PERIODS"))
                .andReturn();
        String newSetEtag = setUpd.getResponse().getHeader(HttpHeaders.ETAG);

        // Identical repeat does NOT bump revision further (stays 2)
        mockMvc.perform(put("/api/v1/school/settings")
                        .cookie(s.jsession(), s.xsrf()).header("X-XSRF-TOKEN", s.csrfToken())
                        .header(HttpHeaders.IF_MATCH, newSetEtag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(settingsBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.schedulingConfigRevision").value(2));

        // Invalid defaultMaxConsecutivePeriods (>12) -> 422 VALIDATION_FAILED
        mockMvc.perform(put("/api/v1/school/settings")
                        .cookie(s.jsession(), s.xsrf()).header("X-XSRF-TOKEN", s.csrfToken())
                        .header(HttpHeaders.IF_MATCH, newSetEtag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"unusedSlotPolicy\":\"REQUIRE_FULL\",\"breakResetsConsecutive\":true,\"defaultMaxConsecutivePeriods\":99}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));
    }

    // Checks #13-#23: Academic years lifecycle, activation, archival, terms validation, foreign parent
    @Test
    void academicYearsAndTermsEnforceLifecycleAndBounds() throws Exception {
        AuthSession a = register("Year School A");
        AuthSession b = register("Year School B");

        // Invalid date range
        mockMvc.perform(post("/api/v1/academic-years")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"label\":\"2027-2028\",\"startDate\":\"2028-04-30\",\"endDate\":\"2027-06-01\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));

        String y1Id = createYear(a, "2027-2028", "2027-06-01", "2028-04-30");

        // Duplicate label -> 409
        mockMvc.perform(post("/api/v1/academic-years")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"label\":\"2027-2028\",\"startDate\":\"2027-06-01\",\"endDate\":\"2028-04-30\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("DUPLICATE_RESOURCE"));

        // Activate y1
        mockMvc.perform(patch("/api/v1/academic-years/" + y1Id)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"year-v0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ACTIVE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        // Term outside year -> 422
        mockMvc.perform(post("/api/v1/academic-years/" + y1Id + "/terms")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Bad Term\",\"startDate\":\"2027-01-01\",\"endDate\":\"2027-07-01\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));

        // Valid term
        mockMvc.perform(post("/api/v1/academic-years/" + y1Id + "/terms")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Term 1\",\"startDate\":\"2027-06-01\",\"endDate\":\"2027-10-31\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Term 1"));

        // Foreign school B cannot add term to school A's year -> 404
        mockMvc.perform(post("/api/v1/academic-years/" + y1Id + "/terms")
                        .cookie(b.jsession(), b.xsrf()).header("X-XSRF-TOKEN", b.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Evil Term\",\"startDate\":\"2027-06-01\",\"endDate\":\"2027-10-31\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("RESOURCE_NOT_FOUND"));

        // Activate y2 automatically archives y1 cleanly; editing archived y1 rejected (409)
        String y2Id = createYear(a, "2028-2029", "2028-06-01", "2029-04-30");
        mockMvc.perform(patch("/api/v1/academic-years/" + y2Id)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"year-v0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ACTIVE\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        // Fresh ETag for archived y1 is "year-v2" (bumped when y2 activation archived y1)
        mockMvc.perform(patch("/api/v1/academic-years/" + y1Id)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"year-v1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"label\":\"2027-Stale\"}"))
                .andExpect(status().isPreconditionFailed())
                .andExpect(jsonPath("$.errorCode").value("PRECONDITION_FAILED"));

        mockMvc.perform(patch("/api/v1/academic-years/" + y1Id)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"year-v2\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"label\":\"2027-Edited\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("ARCHIVED_ACADEMIC_YEAR"));
    }

    // Checks #24-#49, #63-#66: 50-period calendar, gaps, overlaps, swaps, stable UUIDs, rollback, readiness, audit
    @Test
    void dynamic50PeriodCalendarContinuitySwapsConcurrencyAndReadiness() throws Exception {
        AuthSession a = register("Calendar School A");
        AuthSession b = register("Calendar School B");
        String yearId = createYear(a, "2027-2028", "2027-06-01", "2028-04-30");
        mockMvc.perform(patch("/api/v1/academic-years/" + yearId)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"year-v0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ACTIVE\"}"))
                .andExpect(status().isOk());

        // Build Mon-Thu (9), Fri (5), Sat (9), Sun (non-working) = 50 weekly teaching periods!
        List<Map<String, Object>> days = new ArrayList<>();
        for (int dow : List.of(1, 2, 3, 4, 6)) {
            days.add(Map.of("dayOfWeek", dow, "isWorkingDay", true, "slots", buildStandardDaySlots(9, true)));
        }
        days.add(Map.of("dayOfWeek", 5, "isWorkingDay", true, "slots", buildStandardDaySlots(5, false)));
        days.add(Map.of("dayOfWeek", 7, "isWorkingDay", false, "slots", List.of()));

        MvcResult saved = mockMvc.perform(put("/api/v1/academic-years/" + yearId + "/calendar")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"cal-r0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("days", days))))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"cal-r1\""))
                .andExpect(jsonPath("$.weeklyTeachingCapacity").value(50))
                .andReturn();

        JsonNode calJson = objectMapper.readTree(saved.getResponse().getContentAsString());
        long revAfterSave = calJson.get("schedulingConfigRevision").asLong();

        // Confirm Friday (day 5) has 5 teaching periods and Monday breaks split breakGroupNo
        JsonNode fri = calJson.get("days").get(4);
        assertThat(fri.get("dayOfWeek").asInt()).isEqualTo(5);
        assertThat(fri.get("teachingPeriodCount").asInt()).isEqualTo(5);

        JsonNode monSlots = calJson.get("days").get(0).get("slots");
        // Verify P1/P2/P3 share breakGroupNo=1 and P4 (after Short Recess) has breakGroupNo=2
        assertThat(monSlots.get(1).get("breakGroupNo").asInt()).isEqualTo(1); // P1
        assertThat(monSlots.get(2).get("breakGroupNo").asInt()).isEqualTo(1); // P2
        assertThat(monSlots.get(3).get("breakGroupNo").asInt()).isEqualTo(1); // P3
        assertThat(monSlots.get(4).get("slotType").asText()).isEqualTo("RECESS");
        assertThat(monSlots.get(5).get("breakGroupNo").asInt()).isEqualTo(2); // P4
        assertThat(monSlots.get(5).get("teachingSequenceNo").asInt()).isEqualTo(4);

        // Preserve stable slot UUIDs while swapping P1 and P2 timings & labels cleanly via deferred constraints
        String p1Id = monSlots.get(1).get("id").asText();
        String p2Id = monSlots.get(2).get("id").asText();
        List<Map<String, Object>> swapDays = new ArrayList<>();
        for (JsonNode d : calJson.get("days")) {
            List<Map<String, Object>> sList = new ArrayList<>();
            for (JsonNode s : d.get("slots")) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", s.get("id").asText());
                m.put("sequenceNo", s.get("sequenceNo").asInt());
                m.put("slotType", s.get("slotType").asText());
                m.put("label", s.get("label").asText());
                m.put("startTime", s.get("startTime").asText());
                m.put("endTime", s.get("endTime").asText());
                sList.add(m);
            }
            if (d.get("dayOfWeek").asInt() == 1) {
                // Swap P1 and P2 UUIDs across seq 2 <-> 3 and 08:15-08:55 <-> 08:55-09:35!
                sList.get(1).put("id", p2Id);
                sList.get(1).put("label", "P2-Moved");
                sList.get(2).put("id", p1Id);
                sList.get(2).put("label", "P1-Moved");
            }
            swapDays.add(Map.of("dayOfWeek", d.get("dayOfWeek").asInt(),
                    "isWorkingDay", d.get("isWorkingDay").asBoolean(), "slots", sList));
        }
        MvcResult swapped = mockMvc.perform(put("/api/v1/academic-years/" + yearId + "/calendar")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"cal-r1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("days", swapDays))))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"cal-r2\""))
                .andExpect(jsonPath("$.schedulingConfigRevision").value(revAfterSave + 1))
                .andReturn();
        JsonNode swappedMon = objectMapper.readTree(swapped.getResponse().getContentAsString()).get("days").get(0).get("slots");
        assertThat(swappedMon.get(1).get("id").asText()).isEqualTo(p2Id);
        assertThat(swappedMon.get(2).get("id").asText()).isEqualTo(p1Id);

        // Unmodeled clock-time gap increments breakGroupNo (08:00-08:40 then 09:00-09:40 -> break groups 1 vs 2)
        String gapPayload = objectMapper.writeValueAsString(Map.of("days", List.of(
                Map.of("dayOfWeek", 1, "isWorkingDay", true, "slots", List.of(
                        slot(1, "TEACHING", "P1", "08:00", "08:40"),
                        slot(2, "TEACHING", "P2", "09:00", "09:40")
                ))
        )));
        MvcResult gapRes = mockMvc.perform(put("/api/v1/academic-years/" + yearId + "/calendar")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"cal-r2\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(gapPayload))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode gapSlots = objectMapper.readTree(gapRes.getResponse().getContentAsString()).get("days").get(0).get("slots");
        assertThat(gapSlots.get(0).get("breakGroupNo").asInt()).isEqualTo(1);
        assertThat(gapSlots.get(1).get("breakGroupNo").asInt()).isEqualTo(2);

        // Overlapping payload rejected (422) AND leaves previous calendar/revision intact!
        String overlapPayload = objectMapper.writeValueAsString(Map.of("days", List.of(
                Map.of("dayOfWeek", 1, "isWorkingDay", true, "slots", List.of(
                        slot(1, "TEACHING", "P1", "08:00", "08:40"),
                        slot(2, "TEACHING", "P2", "08:35", "09:15")
                ))
        )));
        mockMvc.perform(put("/api/v1/academic-years/" + yearId + "/calendar")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"cal-r3\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(overlapPayload))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));

        mockMvc.perform(get("/api/v1/academic-years/" + yearId + "/calendar").cookie(a.jsession()))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"cal-r3\""))
                .andExpect(jsonPath("$.weeklyTeachingCapacity").value(2));

        // Cross-school calendar read/write denied (404)
        mockMvc.perform(get("/api/v1/academic-years/" + yearId + "/calendar").cookie(b.jsession()))
                .andExpect(status().isNotFound());
        mockMvc.perform(put("/api/v1/academic-years/" + yearId + "/calendar")
                        .cookie(b.jsession(), b.xsrf()).header("X-XSRF-TOKEN", b.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"cal-r3\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(gapPayload))
                .andExpect(status().isNotFound());

        // Onboarding readiness reports honestly readyForGeneration=false
        mockMvc.perform(get("/api/v1/school/config-status").cookie(a.jsession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.readyForGeneration").value(false))
                .andExpect(jsonPath("$.weeklyTeachingCapacity").value(2))
                .andExpect(jsonPath("$.activeAcademicYearId").value(yearId));

        // Audit check: CALENDAR_CONFIGURED + 2 CALENDAR_REPLACED recorded; failed overlap did NOT record
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT COUNT(*) FROM ism_app.audit_events WHERE school_id = ? AND action IN ('CALENDAR_CONFIGURED','CALENDAR_REPLACED')")) {
            ps.setObject(1, a.schoolId());
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getInt(1)).isEqualTo(3);
            }
        }
    }

    // Checks #17 & #47: concurrent activation and concurrent calendar writes
    @Test
    void concurrentCalendarWritesRejectStaleCompetitorCleanly() throws Exception {
        AuthSession a = register("Concurrency School");
        String yearId = createYear(a, "2027-2028", "2027-06-01", "2028-04-30");
        String p1 = objectMapper.writeValueAsString(Map.of("days", List.of(
                Map.of("dayOfWeek", 1, "isWorkingDay", true, "slots", List.of(slot(1, "TEACHING", "P1", "08:00", "08:40")))
        )));
        String p2 = objectMapper.writeValueAsString(Map.of("days", List.of(
                Map.of("dayOfWeek", 1, "isWorkingDay", true, "slots", List.of(slot(1, "TEACHING", "P1", "09:00", "09:40")))
        )));

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<Integer> f1 = pool.submit(() -> {
                ready.countDown();
                go.await(5, TimeUnit.SECONDS);
                return mockMvc.perform(put("/api/v1/academic-years/" + yearId + "/calendar")
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, "\"cal-r0\"")
                                .contentType(MediaType.APPLICATION_JSON).content(p1))
                        .andReturn().getResponse().getStatus();
            });
            Future<Integer> f2 = pool.submit(() -> {
                ready.countDown();
                go.await(5, TimeUnit.SECONDS);
                return mockMvc.perform(put("/api/v1/academic-years/" + yearId + "/calendar")
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, "\"cal-r0\"")
                                .contentType(MediaType.APPLICATION_JSON).content(p2))
                        .andReturn().getResponse().getStatus();
            });
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            List<Integer> statuses = List.of(f1.get(20, TimeUnit.SECONDS), f2.get(20, TimeUnit.SECONDS));
            assertThat(statuses).containsExactlyInAnyOrder(200, 412);
        }
    }

    // Checks #60-#62: Direct PostgreSQL GiST overlap exclusion (23P01), cross-school FK (23503), no DELETE on academic_years (42501)
    @Test
    void databaseEnforcesGistOverlapCrossSchoolFkAndPrivilegesDirectly() throws Exception {
        AuthSession a = register("DB Constraint School A");
        AuthSession b = register("DB Constraint School B");
        UUID yearA = UUID.fromString(createYear(a, "2027-2028", "2027-06-01", "2028-04-30"));

        UUID dayA = UUID.randomUUID();
        try (Connection conn = dataSource.getConnection(); Statement stmt = conn.createStatement()) {
            // Runtime cannot hard-DELETE academic_years
            assertThatThrownBy(() -> stmt.execute("DELETE FROM ism_app.academic_years"))
                    .isInstanceOf(SQLException.class)
                    .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("42501"));

            // Cross-school FK rejected directly by PostgreSQL (School B referencing School A's year!)
            assertThatThrownBy(() -> stmt.execute(
                    "INSERT INTO ism_app.working_day_layouts (id, school_id, academic_year_id, day_of_week, is_working_day, teaching_period_count) "
                            + "VALUES (gen_random_uuid(), '" + b.schoolId() + "', '" + yearA + "', 1, true, 0)"))
                    .isInstanceOf(SQLException.class)
                    .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("23503"));

            // Insert valid working day and two overlapping time slots -> PostgreSQL GiST rejects 23P01!
            stmt.execute("INSERT INTO ism_app.working_day_layouts (id, school_id, academic_year_id, day_of_week, is_working_day, teaching_period_count) "
                    + "VALUES ('" + dayA + "', '" + a.schoolId() + "', '" + yearA + "', 1, true, 2)");
            stmt.execute("INSERT INTO ism_app.time_slots (id, school_id, academic_year_id, working_day_layout_id, sequence_no, teaching_sequence_no, break_group_no, slot_type, label, start_time, end_time) "
                    + "VALUES (gen_random_uuid(), '" + a.schoolId() + "', '" + yearA + "', '" + dayA + "', 1, 1, 1, 'TEACHING', 'P1', '08:00:00', '08:40:00')");

            // Adjacent slot [08:40:00, 09:20:00) MUST succeed (half-open interval!)
            stmt.execute("INSERT INTO ism_app.time_slots (id, school_id, academic_year_id, working_day_layout_id, sequence_no, teaching_sequence_no, break_group_no, slot_type, label, start_time, end_time) "
                    + "VALUES (gen_random_uuid(), '" + a.schoolId() + "', '" + yearA + "', '" + dayA + "', 2, 2, 1, 'TEACHING', 'P2', '08:40:00', '09:20:00')");

            // Overlapping by 1 second [08:39:59, 09:00:00) MUST fail with PostgreSQL 23P01!
            assertThatThrownBy(() -> stmt.execute(
                    "INSERT INTO ism_app.time_slots (id, school_id, academic_year_id, working_day_layout_id, sequence_no, teaching_sequence_no, break_group_no, slot_type, label, start_time, end_time) "
                            + "VALUES (gen_random_uuid(), '" + a.schoolId() + "', '" + yearA + "', '" + dayA + "', 3, 3, 1, 'TEACHING', 'Overlap', '08:39:59', '09:00:00')"))
                    .isInstanceOf(SQLException.class)
                    .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("23P01"));
        }
    }
}
