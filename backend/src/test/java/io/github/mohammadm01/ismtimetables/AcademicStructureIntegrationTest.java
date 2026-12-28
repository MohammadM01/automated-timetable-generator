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
 * Comprehensive Phase 12 integration and real concurrency tests against PostgreSQL 17.12 Testcontainers.
 * Covers standards, class sections, derived display labels, atomic bulk creation, preview,
 * reference 6-standard / 22-section / 1,100-period school, sparse & whole-day class unavailability,
 * calendar dependency protection, readiness diagnostics, tenant/year isolation, DB constraints,
 * runtime role privileges, and all 7 concurrent transaction race scenarios.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class AcademicStructureIntegrationTest {

    private static final String MIGRATOR_USER = "ism_as_migrator";
    private static final String APP_USER = "ism_as_runtime";
    private static final String ADMIN_PASSWORD = randomSecret();
    private static final String MIGRATOR_PASSWORD = randomSecret();
    private static final String APP_PASSWORD = randomSecret();

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-bookworm")
            .withDatabaseName("ism_academic_it")
            .withUsername("ism_as_admin")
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
        MvcResult csrfRes = mockMvc.perform(get("/api/v1/auth/csrf")).andExpect(status().isOk()).andReturn();
        Cookie preXsrf = csrfRes.getResponse().getCookie("XSRF-TOKEN");
        String preToken = objectMapper.readTree(csrfRes.getResponse().getContentAsString()).get("token").asText();
        String email = "as." + UUID.randomUUID().toString().substring(0, 8) + "@example.edu";
        MvcResult res = mockMvc.perform(post("/api/v1/auth/register")
                        .cookie(preXsrf).header("X-XSRF-TOKEN", preToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "schoolName", schoolName,
                                "timezone", "Asia/Kolkata",
                                "principalName", "Sample Principal",
                                "email", email,
                                "password", "AcademicStrongPass!1234"
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        Cookie postXsrf = res.getResponse().getCookie("XSRF-TOKEN");
        UUID schoolId = UUID.fromString(objectMapper.readTree(res.getResponse().getContentAsString())
                .get("membership").get("schoolId").asText());
        return new AuthSession(res.getResponse().getCookie("JSESSIONID"), postXsrf, postXsrf.getValue(), schoolId);
    }

    private String createAndActivateYear(AuthSession s, String label, String start, String end) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/academic-years")
                        .cookie(s.jsession(), s.xsrf()).header("X-XSRF-TOKEN", s.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "label", label, "startDate", start, "endDate", end))))
                .andExpect(status().isCreated()).andReturn();
        String yearId = objectMapper.readTree(res.getResponse().getContentAsString()).get("id").asText();
        mockMvc.perform(patch("/api/v1/academic-years/" + yearId)
                        .cookie(s.jsession(), s.xsrf()).header("X-XSRF-TOKEN", s.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"year-v0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ACTIVE\"}"))
                .andExpect(status().isOk());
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
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.weeklyTeachingCapacity").value(50))
                .andReturn();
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

    private JsonNode createStandard(AuthSession s, String yearId, String code, String name, int order) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/academic-years/" + yearId + "/standards")
                        .cookie(s.jsession(), s.xsrf()).header("X-XSRF-TOKEN", s.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "code", code, "name", name, "sortOrder", order))))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString());
    }

    @Test
    void standardsClassSectionsBulkPreviewAtomicRollbackAndDerivedLabels() throws Exception {
        AuthSession a = register("Structure School A");
        AuthSession b = register("Structure School B");
        String yearA = createAndActivateYear(a, "2027-2028", "2027-06-01", "2028-04-30");
        String yearB = createAndActivateYear(b, "2027-2028", "2027-06-01", "2028-04-30");

        // Flexible names (non-hardcoded Indian/international/preschool)
        JsonNode stdV = createStandard(a, yearA, " v ", " V ", 1);
        String stdVId = stdV.get("id").asText();
        assertThat(stdV.get("code").asText()).isEqualTo("V");
        assertThat(stdV.get("name").asText()).isEqualTo("V");
        createStandard(a, yearA, "NURS", "Nursery", 2);
        createStandard(a, yearA, "JKG", "Junior KG", 3);

        // Normalized duplicate code & name rejected (409)
        mockMvc.perform(post("/api/v1/academic-years/" + yearA + "/standards")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"v\",\"name\":\"Different\",\"sortOrder\":4}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("DUPLICATE_RESOURCE"));
        mockMvc.perform(post("/api/v1/academic-years/" + yearA + "/standards")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"UNIQUE\",\"name\":\"  nursery  \",\"sortOrder\":4}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("DUPLICATE_RESOURCE"));

        // Same standard allowed in School B
        createStandard(b, yearB, "V", "V", 1);

        // Bulk preview does NOT write to database
        mockMvc.perform(post("/api/v1/academic-years/" + yearA + "/standards/" + stdVId + "/class-sections/bulk-preview")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prefix\":\"G\",\"startNumber\":1,\"count\":3}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasConflicts").value(false))
                .andExpect(jsonPath("$.items[0].displayName").value("V G1"));
        mockMvc.perform(get("/api/v1/academic-years/" + yearA + "/class-sections?standardId=" + stdVId)
                        .cookie(a.jsession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());

        // Atomic bulk creation bumps schedulingConfigRevision EXACTLY ONCE
        long revBeforeBulk = getSchoolRevision(a.schoolId());
        MvcResult bulkRes = mockMvc.perform(post("/api/v1/academic-years/" + yearA + "/standards/" + stdVId + "/class-sections/bulk")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prefix\":\"G\",\"startNumber\":1,\"count\":3}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.createdCount").value(3))
                .andExpect(jsonPath("$.schedulingConfigRevision").value(revBeforeBulk + 1))
                .andReturn();
        String g1Id = objectMapper.readTree(bulkRes.getResponse().getContentAsString()).get("items").get(0).get("id").asText();

        // Bulk rollback: explicit labels containing 1 duplicate ("g2") inserts ZERO new rows!
        mockMvc.perform(post("/api/v1/academic-years/" + yearA + "/standards/" + stdVId + "/class-sections/bulk")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"labels\":[\"Blue\",\"g2\",\"Green\"]}"))
                .andExpect(status().isConflict());
        mockMvc.perform(get("/api/v1/academic-years/" + yearA + "/class-sections?standardId=" + stdVId)
                        .cookie(a.jsession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(3));

        // Renaming Standard V -> Grade 5 automatically updates derived class displayName ("Grade 5 G1")!
        String stdEtag = mockMvc.perform(get("/api/v1/academic-years/" + yearA + "/standards/" + stdVId)
                        .cookie(a.jsession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeClassCount").value(3))
                .andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        // Missing If-Match -> 428
        mockMvc.perform(patch("/api/v1/academic-years/" + yearA + "/standards/" + stdVId)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Grade 5\"}"))
                .andExpect(status().isPreconditionRequired());
        // Valid rename (cosmetic -> does NOT bump schedulingConfigRevision!)
        mockMvc.perform(patch("/api/v1/academic-years/" + yearA + "/standards/" + stdVId)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, stdEtag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Grade 5\"}"))
                .andExpect(status().isOk());
        assertThat(getSchoolRevision(a.schoolId())).isEqualTo(revBeforeBulk + 1);
        mockMvc.perform(get("/api/v1/academic-years/" + yearA + "/class-sections/" + g1Id).cookie(a.jsession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.displayName").value("Grade 5 G1"));

        // Deactivating standard with active classes blocked (409 DEPENDENT_RESOURCE_CONFLICT)
        String stdEtag2 = mockMvc.perform(get("/api/v1/academic-years/" + yearA + "/standards/" + stdVId)
                        .cookie(a.jsession())).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        mockMvc.perform(patch("/api/v1/academic-years/" + yearA + "/standards/" + stdVId)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, stdEtag2)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"active\":false}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("DEPENDENT_RESOURCE_CONFLICT"));

        // Deactivate Nursery (0 classes) -> then block creating a class under inactive Nursery!
        JsonNode nurs = mockMvc.perform(get("/api/v1/academic-years/" + yearA + "/standards").cookie(a.jsession()))
                .andReturn().getResponse().getContentAsString().contains("Nursery")
                ? objectMapper.readTree(mockMvc.perform(get("/api/v1/academic-years/" + yearA + "/standards").cookie(a.jsession()))
                        .andReturn().getResponse().getContentAsString()).get("items").get(1)
                : null;
        assertThat(nurs).isNotNull();
        String nursId = nurs.get("id").asText();
        mockMvc.perform(patch("/api/v1/academic-years/" + yearA + "/standards/" + nursId)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"std-v0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"active\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false));
        mockMvc.perform(post("/api/v1/academic-years/" + yearA + "/class-sections")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"standardId\":\"" + nursId + "\",\"divisionLabel\":\"A\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("DEPENDENT_RESOURCE_CONFLICT"));

        // Cross-school isolation (404)
        mockMvc.perform(get("/api/v1/academic-years/" + yearA + "/standards/" + stdVId).cookie(b.jsession()))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/academic-years/" + yearA + "/class-sections/" + g1Id).cookie(b.jsession()))
                .andExpect(status().isNotFound());
    }

    @Test
    void referenceSchool22Classes1100SlotsAvailabilityCalendarGuardAndDbConstraints() throws Exception {
        AuthSession a = register("Reference Model School");
        AuthSession b = register("Other Isolated School");
        String yearA = createAndActivateYear(a, "2027-2028", "2027-06-01", "2028-04-30");
        String yearB = createAndActivateYear(b, "2027-2028", "2027-06-01", "2028-04-30");
        JsonNode calA = save50PeriodCalendar(a, yearA);

        // Create 6 standards and 22 sections (V=3, VI=4, VII=4, VIII=4, IX=4, X=3)
        String[] codes = {"V", "VI", "VII", "VIII", "IX", "X"};
        int[] counts = {3, 4, 4, 4, 4, 3};
        List<String> allClassIds = new ArrayList<>();
        String firstClassId = null;
        String secondClassId = null;
        String firstStdId = null;
        for (int i = 0; i < codes.length; i++) {
            JsonNode std = createStandard(a, yearA, codes[i], codes[i], i + 1);
            if (i == 0) {
                firstStdId = std.get("id").asText();
            }
            MvcResult br = mockMvc.perform(post("/api/v1/academic-years/" + yearA + "/standards/" + std.get("id").asText() + "/class-sections/bulk")
                            .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("prefix", "G", "startNumber", 1, "count", counts[i]))))
                    .andExpect(status().isCreated())
                    .andReturn();
            for (JsonNode item : objectMapper.readTree(br.getResponse().getContentAsString()).get("items")) {
                String cid = item.get("id").asText();
                allClassIds.add(cid);
                if (firstClassId == null) {
                    firstClassId = cid;
                } else if (secondClassId == null) {
                    secondClassId = cid;
                }
            }
        }
        assertThat(allClassIds).hasSize(22);

        // Total school-wide class capacity = 22 * 50 = 1,100!
        int totalCap = 0;
        for (String cid : allClassIds) {
            MvcResult capRes = mockMvc.perform(get("/api/v1/academic-years/" + yearA + "/class-sections/" + cid + "/capacity")
                            .cookie(a.jsession()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.subjectDemandStatus").value("MODULE_NOT_IMPLEMENTED"))
                    .andReturn();
            totalCap += objectMapper.readTree(capRes.getResponse().getContentAsString()).get("effectiveAvailablePeriods").asInt();
        }
        assertThat(totalCap).isEqualTo(1100);

        // Restricting first class (V G1): Saturday whole day + Monday P1 => 50 - 9 - 1 = 40!
        String monP1 = calA.get("days").get(0).get("slots").get(1).get("id").asText();
        String monRecess = calA.get("days").get(0).get("slots").get(4).get("id").asText();
        String satP1 = calA.get("days").get(5).get("slots").get(1).get("id").asText();

        // Reject redundant slot on wholly blocked Saturday (422)
        mockMvc.perform(put("/api/v1/academic-years/" + yearA + "/class-sections/" + firstClassId + "/unavailability")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"class-avail-r0-c1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "unavailableDays", List.of(Map.of("dayOfWeek", 6, "reason", "Sat off")),
                                "unavailableSlots", List.of(Map.of("timeSlotId", satP1, "reason", "Redundant"))))))
                .andExpect(status().isUnprocessableEntity());
        // Reject RECESS slot (422) and closed Sunday (422)
        mockMvc.perform(put("/api/v1/academic-years/" + yearA + "/class-sections/" + firstClassId + "/unavailability")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"class-avail-r0-c1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "unavailableDays", List.of(),
                                "unavailableSlots", List.of(Map.of("timeSlotId", monRecess))))))
                .andExpect(status().isUnprocessableEntity());
        mockMvc.perform(put("/api/v1/academic-years/" + yearA + "/class-sections/" + firstClassId + "/unavailability")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"class-avail-r0-c1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "unavailableDays", List.of(Map.of("dayOfWeek", 7, "reason", "Sunday")),
                                "unavailableSlots", List.of()))))
                .andExpect(status().isUnprocessableEntity());

        // Apply valid restrictions to V G1 only
        mockMvc.perform(put("/api/v1/academic-years/" + yearA + "/class-sections/" + firstClassId + "/unavailability")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"class-avail-r0-c1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "unavailableDays", List.of(Map.of("dayOfWeek", 6, "reason", "Saturday activity")),
                                "unavailableSlots", List.of(Map.of("timeSlotId", monP1, "reason", "Assembly hall"))))))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"class-avail-r1-c1\""));

        // V G1 drops to 40 while V G2 stays at 50!
        mockMvc.perform(get("/api/v1/academic-years/" + yearA + "/class-sections/" + firstClassId + "/capacity")
                        .cookie(a.jsession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.effectiveAvailablePeriods").value(40));
        mockMvc.perform(get("/api/v1/academic-years/" + yearA + "/class-sections/" + secondClassId + "/capacity")
                        .cookie(a.jsession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.effectiveAvailablePeriods").value(50));

        // Calendar dependency guard: removing/retyping Mon P1 returns 409 DEPENDENT_RESOURCE_CONFLICT!
        List<Map<String, Object>> badDays = copyDaysFromJson(calA);
        for (Map<String, Object> d : badDays) {
            if (((Integer) d.get("dayOfWeek")) == 1) {
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> sl = (List<Map<String, Object>>) d.get("slots");
                sl.get(1).put("slotType", "RECESS");
            }
        }
        mockMvc.perform(put("/api/v1/academic-years/" + yearA + "/calendar")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"cal-r1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("days", badDays))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("DEPENDENT_RESOURCE_CONFLICT"));

        // Config status reports STANDARDS_AND_DIVISIONS COMPLETE, SUBJECTS MISSING (real Phase 13 check!), TEACHING_ASSIGNMENTS MISSING (real Phase 14 check!), ready=false!
        mockMvc.perform(get("/api/v1/school/config-status").cookie(a.jsession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.readyForGeneration").value(false))
                .andExpect(jsonPath("$.items[?(@.category=='STANDARDS_AND_DIVISIONS')].status").value("COMPLETE"))
                .andExpect(jsonPath("$.items[?(@.category=='SUBJECTS')].status").value("MISSING"))
                .andExpect(jsonPath("$.items[?(@.category=='TEACHING_ASSIGNMENTS')].status").value("MISSING"))
                .andExpect(jsonPath("$.items[?(@.category=='SCHEDULING_RULES')].status").value("COMPLETE"))
                .andExpect(jsonPath("$.items[?(@.category=='SCHEDULING_ENGINE')].status").value("NOT_IMPLEMENTED"));

        // Direct DB checks: runtime cannot DELETE standards/class_sections (42501), cross-school FK (23503), XOR (23514)
        final String fClass = firstClassId;
        final String fStd = firstStdId;
        try (Connection conn = dataSource.getConnection(); Statement stmt = conn.createStatement()) {
            assertThatThrownBy(() -> stmt.execute("DELETE FROM ism_app.standards"))
                    .isInstanceOf(SQLException.class)
                    .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("42501"));
            assertThatThrownBy(() -> stmt.execute("DELETE FROM ism_app.class_sections"))
                    .isInstanceOf(SQLException.class)
                    .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("42501"));
            // Cross-school standard FK on class_sections
            assertThatThrownBy(() -> stmt.execute(
                    "INSERT INTO ism_app.class_sections (id, school_id, academic_year_id, standard_id, division_label, sort_order) "
                            + "VALUES (gen_random_uuid(), '" + b.schoolId() + "', '" + yearB + "', '" + fStd + "', 'Z1', 1)"))
                    .isInstanceOf(SQLException.class)
                    .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("23503"));
            // XOR check on class_slot_unavailabilities
            assertThatThrownBy(() -> stmt.execute(
                    "INSERT INTO ism_app.class_slot_unavailabilities (id, school_id, academic_year_id, class_section_id, time_slot_id, working_day_layout_id) "
                            + "VALUES (gen_random_uuid(), '" + a.schoolId() + "', '" + yearA + "', '" + fClass + "', NULL, NULL)"))
                    .isInstanceOf(SQLException.class)
                    .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("23514"));
        }

        // Archived year protection: fetch fresh versionLock ETag (calendar edit bumped academic_years.version_lock!)
        JsonNode yearsList = objectMapper.readTree(
                mockMvc.perform(get("/api/v1/academic-years").cookie(a.jsession()))
                        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("items");
        long yearVer = 0;
        for (JsonNode yn : yearsList) {
            if (yn.get("id").asText().equals(yearA)) {
                yearVer = yn.get("versionLock").asLong();
            }
        }
        mockMvc.perform(patch("/api/v1/academic-years/" + yearA)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"year-v" + yearVer + "\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ARCHIVED\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/academic-years/" + yearA + "/standards")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"XI\",\"name\":\"XI\",\"sortOrder\":7}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("ARCHIVED_ACADEMIC_YEAR"));
    }

    @Test
    void allSevenConcurrentAcademicStructureRaceScenariosRemainConsistent() throws Exception {
        AuthSession a = register("Concurrency School A");
        String yearId = createAndActivateYear(a, "2027-2028", "2027-06-01", "2028-04-30");
        JsonNode cal = save50PeriodCalendar(a, yearId);
        String monP1 = cal.get("days").get(0).get("slots").get(1).get("id").asText();

        JsonNode std1 = createStandard(a, yearId, "V", "V", 1);
        String std1Id = std1.get("id").asText();
        JsonNode stdEmpty = createStandard(a, yearId, "VI", "VI", 2);
        String stdEmptyId = stdEmpty.get("id").asText();

        // 1. Two sessions update the same standard -> strictly [200, 412]
        List<Integer> r1 = runTwoConcurrent(
                () -> mockMvc.perform(patch("/api/v1/academic-years/" + yearId + "/standards/" + std1Id)
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, "\"std-v0\"")
                                .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Std Five A\"}"))
                        .andReturn().getResponse().getStatus(),
                () -> mockMvc.perform(patch("/api/v1/academic-years/" + yearId + "/standards/" + std1Id)
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, "\"std-v0\"")
                                .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Std Five B\"}"))
                        .andReturn().getResponse().getStatus()
        );
        assertThat(r1).containsExactlyInAnyOrder(200, 412);

        // 2. Two concurrent requests create the same normalized division -> strictly [201, 409]
        List<Integer> r2 = runTwoConcurrent(
                () -> mockMvc.perform(post("/api/v1/academic-years/" + yearId + "/class-sections")
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"standardId\":\"" + std1Id + "\",\"divisionLabel\":\"G1\"}"))
                        .andReturn().getResponse().getStatus(),
                () -> mockMvc.perform(post("/api/v1/academic-years/" + yearId + "/class-sections")
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"standardId\":\"" + std1Id + "\",\"divisionLabel\":\"  g1  \"}"))
                        .andReturn().getResponse().getStatus()
        );
        assertThat(r2).containsExactlyInAnyOrder(201, 409);

        // 3. Two overlapping bulk requests -> strictly [201, 409], zero partial duplicates!
        List<Integer> r3 = runTwoConcurrent(
                () -> mockMvc.perform(post("/api/v1/academic-years/" + yearId + "/standards/" + std1Id + "/class-sections/bulk")
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"labels\":[\"A\",\"B\"]}"))
                        .andReturn().getResponse().getStatus(),
                () -> mockMvc.perform(post("/api/v1/academic-years/" + yearId + "/standards/" + std1Id + "/class-sections/bulk")
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"labels\":[\"b\",\"C\"]}"))
                        .andReturn().getResponse().getStatus()
        );
        assertThat(r3).containsExactlyInAnyOrder(201, 409);

        JsonNode std1Classes = objectMapper.readTree(
                mockMvc.perform(get("/api/v1/academic-years/" + yearId + "/class-sections?standardId=" + std1Id)
                                .cookie(a.jsession())).andReturn().getResponse().getContentAsString()).get("items");
        assertThat(std1Classes).hasSize(3); // G1 + strictly one pair (A,B or B,C)
        String classId = std1Classes.get(0).get("id").asText();

        // 4. Two requests replace same class availability -> strictly [200, 412]
        List<Integer> r4 = runTwoConcurrent(
                () -> mockMvc.perform(put("/api/v1/academic-years/" + yearId + "/class-sections/" + classId + "/unavailability")
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, "\"class-avail-r0-c1\"")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"unavailableDays\":[{\"dayOfWeek\":6,\"reason\":\"A\"}],\"unavailableSlots\":[]}"))
                        .andReturn().getResponse().getStatus(),
                () -> mockMvc.perform(put("/api/v1/academic-years/" + yearId + "/class-sections/" + classId + "/unavailability")
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, "\"class-avail-r0-c1\"")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"unavailableDays\":[{\"dayOfWeek\":5,\"reason\":\"B\"}],\"unavailableSlots\":[]}"))
                        .andReturn().getResponse().getStatus()
        );
        assertThat(r4).containsExactlyInAnyOrder(200, 412);

        // 5. Standard deactivation races against class creation (serialized — invariant holds!)
        List<Integer> r5 = runTwoConcurrent(
                () -> mockMvc.perform(patch("/api/v1/academic-years/" + yearId + "/standards/" + stdEmptyId)
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, "\"std-v0\"")
                                .contentType(MediaType.APPLICATION_JSON).content("{\"active\":false}"))
                        .andReturn().getResponse().getStatus(),
                () -> mockMvc.perform(post("/api/v1/academic-years/" + yearId + "/class-sections")
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"standardId\":\"" + stdEmptyId + "\",\"divisionLabel\":\"X1\"}"))
                        .andReturn().getResponse().getStatus()
        );
        assertThat(r5).allMatch(st -> st == 200 || st == 201 || st == 409);
        assertThat(r5).containsExactlyInAnyOrder(
                r5.contains(200) && r5.contains(409) ? 200 : 201,
                409
        );

        // Verify DB invariant: NEVER an active class under an inactive standard!
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT COUNT(*) FROM ism_app.class_sections c "
                             + "JOIN ism_app.standards s ON s.school_id=c.school_id AND s.academic_year_id=c.academic_year_id AND s.id=c.standard_id "
                             + "WHERE c.school_id=? AND c.is_active=true AND s.is_active=false")) {
            ps.setObject(1, a.schoolId());
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getInt(1)).isZero();
            }
        }

        // 6. Calendar change races against class availability replacement (never 500!)
        String freshAvailEtag = mockMvc.perform(get("/api/v1/academic-years/" + yearId + "/class-sections/" + classId + "/unavailability")
                        .cookie(a.jsession())).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        List<Map<String, Object>> calAddSun = copyDaysFromJson(cal);
        for (int i = 0; i < calAddSun.size(); i++) {
            if (((Integer) calAddSun.get(i).get("dayOfWeek")) == 7) {
                calAddSun.set(i, Map.of("dayOfWeek", 7, "isWorkingDay", true, "slots",
                        List.of(slot(1, "TEACHING", "S1", "09:00", "09:40"))));
            }
        }
        List<Integer> r6 = runTwoConcurrent(
                () -> mockMvc.perform(put("/api/v1/academic-years/" + yearId + "/calendar")
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, "\"cal-r1\"")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(Map.of("days", calAddSun))))
                        .andReturn().getResponse().getStatus(),
                () -> mockMvc.perform(put("/api/v1/academic-years/" + yearId + "/class-sections/" + classId + "/unavailability")
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, freshAvailEtag)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"unavailableDays\":[],\"unavailableSlots\":[{\"timeSlotId\":\"" + monP1 + "\",\"reason\":\"Lab\"}]}"))
                        .andReturn().getResponse().getStatus()
        );
        assertThat(r6).contains(200);
        assertThat(r6).allMatch(st -> st == 200 || st == 412);

        // 7. Class deactivation races against class availability update (serialized cleanly — no lost update!)
        String curClassEtag = mockMvc.perform(get("/api/v1/academic-years/" + yearId + "/class-sections/" + classId)
                        .cookie(a.jsession())).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        String curAvailEtag2 = mockMvc.perform(get("/api/v1/academic-years/" + yearId + "/class-sections/" + classId + "/unavailability")
                        .cookie(a.jsession())).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        List<Integer> r7 = runTwoConcurrent(
                () -> mockMvc.perform(patch("/api/v1/academic-years/" + yearId + "/class-sections/" + classId)
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, curClassEtag)
                                .contentType(MediaType.APPLICATION_JSON).content("{\"active\":false}"))
                        .andReturn().getResponse().getStatus(),
                () -> mockMvc.perform(put("/api/v1/academic-years/" + yearId + "/class-sections/" + classId + "/unavailability")
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, curAvailEtag2)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"unavailableDays\":[{\"dayOfWeek\":6,\"reason\":\"Off\"}],\"unavailableSlots\":[]}"))
                        .andReturn().getResponse().getStatus()
        );
        // Because availability bumps class_sections.version_lock, if availability commits first,
        // the concurrent deactivation's stale ETag is rejected with 412! If deactivation wins first,
        // availability's composite ETag still matches & commits (200, 200). Never 500!
        assertThat(r7).contains(200);
        assertThat(r7).allMatch(st -> st == 200 || st == 412);
    }

    @FunctionalInterface
    private interface ThrowingIntSupplier {
        int get() throws Exception;
    }

    private List<Integer> runTwoConcurrent(ThrowingIntSupplier t1, ThrowingIntSupplier t2) throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<Integer> f1 = pool.submit(() -> {
                ready.countDown();
                go.await(5, TimeUnit.SECONDS);
                return t1.get();
            });
            Future<Integer> f2 = pool.submit(() -> {
                ready.countDown();
                go.await(5, TimeUnit.SECONDS);
                return t2.get();
            });
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            return List.of(f1.get(20, TimeUnit.SECONDS), f2.get(20, TimeUnit.SECONDS));
        }
    }

    private static List<Map<String, Object>> copyDaysFromJson(JsonNode cal) {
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

    private long getSchoolRevision(UUID schoolId) throws SQLException {
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT scheduling_config_revision FROM ism_app.schools WHERE id = ?")) {
            ps.setObject(1, schoolId);
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                return rs.getLong(1);
            }
        }
    }
}
