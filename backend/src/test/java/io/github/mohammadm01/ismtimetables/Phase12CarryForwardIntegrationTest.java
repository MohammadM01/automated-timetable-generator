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

import jakarta.persistence.EntityManagerFactory;
import jakarta.servlet.http.Cookie;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Phase 12 Mandatory Carry-Forward Verification:
 * A. Cross-year class availability isolation (identical labels across 2 academic years + DB FKs).
 * B. Calendar edits and live class capacity recalculation (+ whole-day block durability + stale ETag).
 * C. Measured Hibernate SQL query counts (small vs 22-class reference dataset; no N+1!).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@Testcontainers
class Phase12CarryForwardIntegrationTest {

    private static final String MIGRATOR_USER = "ism_cf12_migrator";
    private static final String APP_USER = "ism_cf12_runtime";
    private static final String ADMIN_PASSWORD = randomSecret();
    private static final String MIGRATOR_PASSWORD = randomSecret();
    private static final String APP_PASSWORD = randomSecret();

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-bookworm")
            .withDatabaseName("ism_cf12_it")
            .withUsername("ism_cf12_admin")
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

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    private static String randomSecret() {
        return "it_" + UUID.randomUUID().toString().replace("-", "");
    }

    private record AuthSession(Cookie jsession, Cookie xsrf, String csrfToken, UUID schoolId) {
    }

    private AuthSession register(String schoolName) throws Exception {
        MvcResult csrfRes = mockMvc.perform(get("/api/v1/auth/csrf")).andExpect(status().isOk()).andReturn();
        Cookie preXsrf = csrfRes.getResponse().getCookie("XSRF-TOKEN");
        String preToken = objectMapper.readTree(csrfRes.getResponse().getContentAsString()).get("token").asText();
        String email = "cf12." + UUID.randomUUID().toString().substring(0, 8) + "@example.edu";
        MvcResult res = mockMvc.perform(post("/api/v1/auth/register")
                        .cookie(preXsrf).header("X-XSRF-TOKEN", preToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "schoolName", schoolName,
                                "timezone", "Asia/Kolkata",
                                "principalName", "Sample Principal",
                                "email", email,
                                "password", "CarryFwdPass!1234"
                        ))))
                .andExpect(status().isCreated()).andReturn();
        Cookie postXsrf = res.getResponse().getCookie("XSRF-TOKEN");
        UUID schoolId = UUID.fromString(objectMapper.readTree(res.getResponse().getContentAsString())
                .get("membership").get("schoolId").asText());
        return new AuthSession(res.getResponse().getCookie("JSESSIONID"), postXsrf, postXsrf.getValue(), schoolId);
    }

    private String createYear(AuthSession s, String label, String start, String end, boolean activate) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/academic-years")
                        .cookie(s.jsession(), s.xsrf()).header("X-XSRF-TOKEN", s.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "label", label, "startDate", start, "endDate", end))))
                .andExpect(status().isCreated()).andReturn();
        String yearId = objectMapper.readTree(res.getResponse().getContentAsString()).get("id").asText();
        if (activate) {
            mockMvc.perform(patch("/api/v1/academic-years/" + yearId)
                            .cookie(s.jsession(), s.xsrf()).header("X-XSRF-TOKEN", s.csrfToken())
                            .header(HttpHeaders.IF_MATCH, "\"year-v0\"")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"status\":\"ACTIVE\"}"))
                    .andExpect(status().isOk());
        }
        return yearId;
    }

    private JsonNode save50PeriodCalendar(AuthSession s, String yearId) throws Exception {
        List<Map<String, Object>> days = new ArrayList<>();
        for (int dow : List.of(1, 2, 3, 4, 6)) {
            days.add(buildDay(dow, 9, true));
        }
        days.add(buildDay(5, 5, false));
        days.add(Map.of("dayOfWeek", 7, "isWorkingDay", false, "slots", List.of()));
        MvcResult res = mockMvc.perform(put("/api/v1/academic-years/" + yearId + "/calendar")
                        .cookie(s.jsession(), s.xsrf()).header("X-XSRF-TOKEN", s.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"cal-r0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("days", days))))
                .andExpect(status().isOk()).andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString());
    }

    private static Map<String, Object> buildDay(int dow, int periods, boolean assembly) {
        List<Map<String, Object>> slots = new ArrayList<>();
        int seq = 1;
        int min = 8 * 60;
        if (assembly) {
            slots.add(slot(seq++, "ASSEMBLY", "Assembly", fmt(min), fmt(min + 15)));
            min += 15;
        }
        for (int p = 1; p <= periods; p++) {
            slots.add(slot(seq++, "TEACHING", "P" + p, fmt(min), fmt(min + 40)));
            min += 40;
            if (p == 3) {
                slots.add(slot(seq++, "RECESS", "Short Recess", fmt(min), fmt(min + 15)));
                min += 15;
            }
        }
        return Map.of("dayOfWeek", dow, "isWorkingDay", true, "slots", slots);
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

    private static String fmt(int totalMin) {
        return String.format("%02d:%02d", totalMin / 60, totalMin % 60);
    }

    private String createStdAndClass(AuthSession s, String yearId, String code, String name, int order, String div) throws Exception {
        MvcResult sr = mockMvc.perform(post("/api/v1/academic-years/" + yearId + "/standards")
                        .cookie(s.jsession(), s.xsrf()).header("X-XSRF-TOKEN", s.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("code", code, "name", name, "sortOrder", order))))
                .andExpect(status().isCreated()).andReturn();
        String stdId = objectMapper.readTree(sr.getResponse().getContentAsString()).get("id").asText();
        MvcResult cr = mockMvc.perform(post("/api/v1/academic-years/" + yearId + "/class-sections")
                        .cookie(s.jsession(), s.xsrf()).header("X-XSRF-TOKEN", s.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("standardId", stdId, "divisionLabel", div))))
                .andExpect(status().isCreated()).andReturn();
        return objectMapper.readTree(cr.getResponse().getContentAsString()).get("id").asText();
    }

    @Test
    void crossYearClassAvailabilityIsolationAndCompositeForeignKeys() throws Exception {
        AuthSession a = register("CrossYear Class School");
        String y1 = createYear(a, "2027-2028", "2027-06-01", "2028-04-30", true);
        String y2 = createYear(a, "2028-2029", "2028-06-01", "2029-04-30", false);
        JsonNode cal1 = save50PeriodCalendar(a, y1);
        JsonNode cal2 = save50PeriodCalendar(a, y2);

        // Identical display names ("V G1") across two academic years with distinct UUIDs
        String c1 = createStdAndClass(a, y1, "V", "V", 1, "G1");
        String c2 = createStdAndClass(a, y2, "V", "V", 1, "G1");
        assertThat(c1).isNotEqualTo(c2);

        String y1MonP1 = cal1.get("days").get(0).get("slots").get(1).get("id").asText();
        String y2MonP2 = cal2.get("days").get(0).get("slots").get(2).get("id").asText();

        // Cross-year slot reference & cross-year class reference rejected (404)
        mockMvc.perform(put("/api/v1/academic-years/" + y1 + "/class-sections/" + c1 + "/unavailability")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"class-avail-r0-c1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "unavailableDays", List.of(),
                                "unavailableSlots", List.of(Map.of("timeSlotId", y2MonP2))))))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/academic-years/" + y1 + "/class-sections/" + c2 + "/unavailability")
                        .cookie(a.jsession()))
                .andExpect(status().isNotFound());

        // Set independent restrictions in Year 1 (Sat off + Mon P1 => 40) and Year 2 (Mon P2 => 49)
        mockMvc.perform(put("/api/v1/academic-years/" + y1 + "/class-sections/" + c1 + "/unavailability")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"class-avail-r0-c1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "unavailableDays", List.of(Map.of("dayOfWeek", 6, "reason", "Y1 Sat")),
                                "unavailableSlots", List.of(Map.of("timeSlotId", y1MonP1, "reason", "Y1 Mon P1"))))))
                .andExpect(status().isOk());
        mockMvc.perform(put("/api/v1/academic-years/" + y2 + "/class-sections/" + c2 + "/unavailability")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"class-avail-r0-c1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "unavailableDays", List.of(),
                                "unavailableSlots", List.of(Map.of("timeSlotId", y2MonP2, "reason", "Y2 Mon P2"))))))
                .andExpect(status().isOk());

        // Verify isolation
        mockMvc.perform(get("/api/v1/academic-years/" + y1 + "/class-sections/" + c1 + "/capacity").cookie(a.jsession()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.effectiveAvailablePeriods").value(40));
        mockMvc.perform(get("/api/v1/academic-years/" + y2 + "/class-sections/" + c2 + "/capacity").cookie(a.jsession()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.effectiveAvailablePeriods").value(49));

        // Direct DB composite FK check: cross-year slot in class_slot_unavailabilities rejected (23503)
        try (Connection conn = dataSource.getConnection(); Statement stmt = conn.createStatement()) {
            assertThatThrownBy(() -> stmt.execute(
                    "INSERT INTO ism_app.class_slot_unavailabilities (id, school_id, academic_year_id, class_section_id, time_slot_id, working_day_layout_id) "
                            + "VALUES (gen_random_uuid(), '" + a.schoolId() + "', '" + y1 + "', '" + c1 + "', '" + y2MonP2 + "', NULL)"))
                    .isInstanceOf(SQLException.class)
                    .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("23503"));
        }
    }

    @Test
    void calendarEditsRecalculateClassCapacityPreserveWholeDayBlocksAndInvalidateStaleEtags() throws Exception {
        AuthSession a = register("CalRecalc School");
        String y = createYear(a, "2027-2028", "2027-06-01", "2028-04-30", true);
        JsonNode cal = save50PeriodCalendar(a, y);
        String cls = createStdAndClass(a, y, "V", "V", 1, "G1");
        String monP1 = cal.get("days").get(0).get("slots").get(1).get("id").asText();

        // Restrict Saturday (whole day = 9) => 41 available
        mockMvc.perform(put("/api/v1/academic-years/" + y + "/class-sections/" + cls + "/unavailability")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"class-avail-r0-c1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"unavailableDays\":[{\"dayOfWeek\":6,\"reason\":\"Sports\"}],\"unavailableSlots\":[{\"timeSlotId\":\"" + monP1 + "\"}]}"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"class-avail-r1-c1\""));
        mockMvc.perform(get("/api/v1/academic-years/" + y + "/class-sections/" + cls + "/capacity").cookie(a.jsession()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.effectiveAvailablePeriods").value(40));

        // Add P10 to Saturday (blocked day -> remains blocked!) AND P10 to Tuesday (open -> +1!)
        List<Map<String, Object>> daysPlus = copyDays(cal);
        for (Map<String, Object> d : daysPlus) {
            int dow = (Integer) d.get("dayOfWeek");
            if (dow == 6 || dow == 2) {
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> sl = (List<Map<String, Object>>) d.get("slots");
                sl.add(slot(sl.size() + 1, "TEACHING", "P10", "14:30", "15:10"));
            }
        }
        MvcResult cal2Res = mockMvc.perform(put("/api/v1/academic-years/" + y + "/calendar")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"cal-r1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("days", daysPlus))))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"cal-r2\""))
                .andExpect(jsonPath("$.weeklyTeachingCapacity").value(52))
                .andReturn();
        JsonNode cal2 = objectMapper.readTree(cal2Res.getResponse().getContentAsString());

        // Tuesday +1 => 41 (NOT 42 because Saturday P10 inherited whole-day block!)
        mockMvc.perform(get("/api/v1/academic-years/" + y + "/class-sections/" + cls + "/capacity").cookie(a.jsession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalTeachingPeriods").value(52))
                .andExpect(jsonPath("$.totalUnavailablePeriods").value(11))
                .andExpect(jsonPath("$.effectiveAvailablePeriods").value(41));

        // Stale class availability ETag ("class-avail-r1-c1") rejected with 412 after calendar bump to c2!
        mockMvc.perform(put("/api/v1/academic-years/" + y + "/class-sections/" + cls + "/unavailability")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"class-avail-r1-c1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"unavailableDays\":[{\"dayOfWeek\":6}],\"unavailableSlots\":[]}"))
                .andExpect(status().isPreconditionFailed());

        // Removing unreferenced Tuesday P10 reduces capacity back to 40
        List<Map<String, Object>> daysMinusTue = copyDays(cal2);
        for (Map<String, Object> d : daysMinusTue) {
            if ((Integer) d.get("dayOfWeek") == 2) {
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> sl = (List<Map<String, Object>>) d.get("slots");
                sl.remove(sl.size() - 1);
            }
        }
        MvcResult cal3Res = mockMvc.perform(put("/api/v1/academic-years/" + y + "/calendar")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"cal-r2\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("days", daysMinusTue))))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode cal3 = objectMapper.readTree(cal3Res.getResponse().getContentAsString());
        mockMvc.perform(get("/api/v1/academic-years/" + y + "/class-sections/" + cls + "/capacity").cookie(a.jsession()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.effectiveAvailablePeriods").value(40));

        // Removing referenced Monday P1 is rejected with 409 DEPENDENT_RESOURCE_CONFLICT
        List<Map<String, Object>> daysDropRef = copyDays(cal3);
        for (Map<String, Object> d : daysDropRef) {
            if ((Integer) d.get("dayOfWeek") == 1) {
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> sl = (List<Map<String, Object>>) d.get("slots");
                sl.removeIf(s -> monP1.equals(s.get("id")));
            }
        }
        mockMvc.perform(put("/api/v1/academic-years/" + y + "/calendar")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"cal-r3\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("days", daysDropRef))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("DEPENDENT_RESOURCE_CONFLICT"));
    }

    @Test
    void measuredHibernateSqlQueryCountsStayConstantWithoutNPlusOne() throws Exception {
        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        AuthSession small = register("QueryCount Small");
        String ySmall = createYear(small, "2027-2028", "2027-06-01", "2028-04-30", true);
        save50PeriodCalendar(small, ySmall);
        createStdAndClass(small, ySmall, "V", "V", 1, "G1");
        createStdAndClass(small, ySmall, "VI", "VI", 2, "G1");

        long smallListStd = measureQueries(stats, () -> mockMvc.perform(
                get("/api/v1/academic-years/" + ySmall + "/standards").cookie(small.jsession())).andExpect(status().isOk()));
        long smallListCls = measureQueries(stats, () -> mockMvc.perform(
                get("/api/v1/academic-years/" + ySmall + "/class-sections").cookie(small.jsession())).andExpect(status().isOk()));
        long smallConfigStatus = measureQueries(stats, () -> mockMvc.perform(
                get("/api/v1/school/config-status").cookie(small.jsession())).andExpect(status().isOk()));

        // Now reference dataset: 6 standards, 22 classes
        AuthSession ref = register("QueryCount Reference");
        String yRef = createYear(ref, "2027-2028", "2027-06-01", "2028-04-30", true);
        save50PeriodCalendar(ref, yRef);
        String[] codes = {"V", "VI", "VII", "VIII", "IX", "X"};
        int[] counts = {3, 4, 4, 4, 4, 3};
        String lastStdId = null;
        String anyClassId = null;
        for (int i = 0; i < codes.length; i++) {
            MvcResult sr = mockMvc.perform(post("/api/v1/academic-years/" + yRef + "/standards")
                            .cookie(ref.jsession(), ref.xsrf()).header("X-XSRF-TOKEN", ref.csrfToken())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("code", codes[i], "name", codes[i], "sortOrder", i + 1))))
                    .andExpect(status().isCreated()).andReturn();
            lastStdId = objectMapper.readTree(sr.getResponse().getContentAsString()).get("id").asText();
            MvcResult br = mockMvc.perform(post("/api/v1/academic-years/" + yRef + "/standards/" + lastStdId + "/class-sections/bulk")
                            .cookie(ref.jsession(), ref.xsrf()).header("X-XSRF-TOKEN", ref.csrfToken())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("prefix", "G", "startNumber", 1, "count", counts[i]))))
                    .andExpect(status().isCreated()).andReturn();
            if (anyClassId == null) {
                anyClassId = objectMapper.readTree(br.getResponse().getContentAsString()).get("items").get(0).get("id").asText();
            }
        }

        final String fClass = anyClassId;
        final String fStd = lastStdId;
        long refListStd = measureQueries(stats, () -> mockMvc.perform(
                get("/api/v1/academic-years/" + yRef + "/standards").cookie(ref.jsession())).andExpect(status().isOk()));
        long refListCls = measureQueries(stats, () -> mockMvc.perform(
                get("/api/v1/academic-years/" + yRef + "/class-sections").cookie(ref.jsession())).andExpect(status().isOk()));
        long refConfigStatus = measureQueries(stats, () -> mockMvc.perform(
                get("/api/v1/school/config-status").cookie(ref.jsession())).andExpect(status().isOk()));
        long refAvail = measureQueries(stats, () -> mockMvc.perform(
                get("/api/v1/academic-years/" + yRef + "/class-sections/" + fClass + "/unavailability").cookie(ref.jsession())).andExpect(status().isOk()));
        long refCap = measureQueries(stats, () -> mockMvc.perform(
                get("/api/v1/academic-years/" + yRef + "/class-sections/" + fClass + "/capacity").cookie(ref.jsession())).andExpect(status().isOk()));
        long bulkPreviewQueries = measureQueries(stats, () -> mockMvc.perform(
                post("/api/v1/academic-years/" + yRef + "/standards/" + fStd + "/class-sections/bulk-preview")
                        .cookie(ref.jsession(), ref.xsrf()).header("X-XSRF-TOKEN", ref.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prefix\":\"EXTRA\",\"startNumber\":1,\"count\":5}"))
                .andExpect(status().isOk()));

        System.out.printf(
                "HIBERNATE_SQL_COUNTS: listStd(small=%d,ref=%d) listCls(small=%d,ref=%d) configStatus(small=%d,ref=%d) avail=%d cap=%d bulkPreview=%d%n",
                smallListStd, refListStd, smallListCls, refListCls, smallConfigStatus, refConfigStatus,
                refAvail, refCap, bulkPreviewQueries
        );

        // Strict O(1) N+1 checks: query counts on 22-class school MUST equal 2-class school!
        assertThat(refListStd).isEqualTo(smallListStd);
        assertThat(refListCls).isEqualTo(smallListCls);
        assertThat(refConfigStatus).isEqualTo(smallConfigStatus);
        assertThat(refAvail).isLessThanOrEqualTo(12);
        assertThat(refCap).isLessThanOrEqualTo(12);
        assertThat(bulkPreviewQueries).isLessThanOrEqualTo(10);
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    private long measureQueries(Statistics stats, ThrowingRunnable action) throws Exception {
        stats.clear();
        action.run();
        return stats.getPrepareStatementCount();
    }

    private static List<Map<String, Object>> copyDays(JsonNode cal) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (JsonNode d : cal.get("days")) {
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
            out.add(Map.of("dayOfWeek", d.get("dayOfWeek").asInt(),
                    "isWorkingDay", d.get("isWorkingDay").asBoolean(), "slots", sList));
        }
        return out;
    }
}
