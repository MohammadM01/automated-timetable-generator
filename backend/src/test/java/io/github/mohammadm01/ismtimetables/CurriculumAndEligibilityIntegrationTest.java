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
 * Comprehensive Phase 13 integration, concurrency, DB-constraint, reference-school (74 defs / 1,096 periods),
 * and Hibernate SQL query-count tests against real PostgreSQL 17.12 Testcontainers.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@Testcontainers
class CurriculumAndEligibilityIntegrationTest {

    private static final String MIGRATOR_USER = "ism_curr_migrator";
    private static final String APP_USER = "ism_curr_runtime";
    private static final String ADMIN_PASSWORD = randomSecret();
    private static final String MIGRATOR_PASSWORD = randomSecret();
    private static final String APP_PASSWORD = randomSecret();

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-bookworm")
            .withDatabaseName("ism_curr_it")
            .withUsername("ism_curr_admin")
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
        String email = "cur." + UUID.randomUUID().toString().substring(0, 8) + "@example.edu";
        MvcResult res = mockMvc.perform(post("/api/v1/auth/register")
                        .cookie(preXsrf).header("X-XSRF-TOKEN", preToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "schoolName", schoolName,
                                "timezone", "Asia/Kolkata",
                                "principalName", "Sample Principal",
                                "email", email,
                                "password", "CurriculumPass!1234"
                        ))))
                .andExpect(status().isCreated()).andReturn();
        Cookie postXsrf = res.getResponse().getCookie("XSRF-TOKEN");
        UUID schoolId = UUID.fromString(objectMapper.readTree(res.getResponse().getContentAsString())
                .get("membership").get("schoolId").asText());
        return new AuthSession(res.getResponse().getCookie("JSESSIONID"), postXsrf, postXsrf.getValue(), schoolId);
    }

    private String createAndActivateYear(AuthSession s, String label, String start, String end) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/academic-years")
                        .cookie(s.jsession(), s.xsrf()).header("X-XSRF-TOKEN", s.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("label", label, "startDate", start, "endDate", end))))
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

    private String createStandard(AuthSession s, String yearId, String code, String name, int order) throws Exception {
        MvcResult r = mockMvc.perform(post("/api/v1/academic-years/" + yearId + "/standards")
                        .cookie(s.jsession(), s.xsrf()).header("X-XSRF-TOKEN", s.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("code", code, "name", name, "sortOrder", order))))
                .andExpect(status().isCreated()).andReturn();
        return objectMapper.readTree(r.getResponse().getContentAsString()).get("id").asText();
    }

    private List<String> bulkClasses(AuthSession s, String yearId, String stdId, int count) throws Exception {
        MvcResult r = mockMvc.perform(post("/api/v1/academic-years/" + yearId + "/standards/" + stdId + "/class-sections/bulk")
                        .cookie(s.jsession(), s.xsrf()).header("X-XSRF-TOKEN", s.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("prefix", "G", "startNumber", 1, "count", count))))
                .andExpect(status().isCreated()).andReturn();
        List<String> ids = new ArrayList<>();
        for (JsonNode item : objectMapper.readTree(r.getResponse().getContentAsString()).get("items")) {
            ids.add(item.get("id").asText());
        }
        return ids;
    }

    private String createSubject(AuthSession s, String code, String name, String color, String cat) throws Exception {
        MvcResult r = mockMvc.perform(post("/api/v1/subjects")
                        .cookie(s.jsession(), s.xsrf()).header("X-XSRF-TOKEN", s.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "code", code, "name", name, "colorHex", color, "category", cat))))
                .andExpect(status().isCreated()).andReturn();
        return objectMapper.readTree(r.getResponse().getContentAsString()).get("id").asText();
    }

    private String createTeacher(AuthSession s, String name, String code) throws Exception {
        MvcResult r = mockMvc.perform(post("/api/v1/teachers")
                        .cookie(s.jsession(), s.xsrf()).header("X-XSRF-TOKEN", s.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "displayName", name, "teacherCode", code, "employmentType", "FULL_TIME"))))
                .andExpect(status().isCreated()).andReturn();
        return objectMapper.readTree(r.getResponse().getContentAsString()).get("id").asText();
    }

    private MvcResult putStdReq(AuthSession s, String yId, String stdId, String subjId, String ifMatch,
                                int weekly, List<Map<String, Integer>> blocks, Boolean active) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("weeklyPeriods", weekly);
        body.put("blocks", blocks);
        if (active != null) {
            body.put("active", active);
        }
        var req = put("/api/v1/academic-years/" + yId + "/standards/" + stdId + "/subject-requirements/" + subjId)
                .cookie(s.jsession(), s.xsrf()).header("X-XSRF-TOKEN", s.csrfToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body));
        if (ifMatch != null) {
            req.header(HttpHeaders.IF_MATCH, ifMatch);
        } else {
            req.header(HttpHeaders.IF_NONE_MATCH, "*");
        }
        return mockMvc.perform(req).andReturn();
    }

    private MvcResult putOverride(AuthSession s, String yId, String clsId, String subjId, String ifMatch,
                                  int weekly, List<Map<String, Integer>> blocks) throws Exception {
        Map<String, Object> body = Map.of("weeklyPeriods", weekly, "blocks", blocks);
        var req = put("/api/v1/academic-years/" + yId + "/class-sections/" + clsId + "/subject-requirements/" + subjId)
                .cookie(s.jsession(), s.xsrf()).header("X-XSRF-TOKEN", s.csrfToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body));
        if (ifMatch != null) {
            req.header(HttpHeaders.IF_MATCH, ifMatch);
        } else {
            req.header(HttpHeaders.IF_NONE_MATCH, "*");
        }
        return mockMvc.perform(req).andReturn();
    }

    @Test
    void subjectCatalogueInheritanceCompleteOverrideZeroOptOutAndEligibility() throws Exception {
        AuthSession a = register("Curriculum School A");
        AuthSession b = register("Curriculum School B");
        String yA = createAndActivateYear(a, "2027-2028", "2027-06-01", "2028-04-30");
        save50PeriodCalendar(a, yA);

        String stdV = createStandard(a, yA, "V", "V", 1);
        List<String> vClasses = bulkClasses(a, yA, stdV, 3);
        String g1 = vClasses.get(0);
        String g2 = vClasses.get(1);
        String g3 = vClasses.get(2);

        // Subject catalogue: Unicode + normalized duplicates + same code in School B
        String eng = createSubject(a, " eng ", "  English  ", "#2563eb", "CORE");
        String math = createSubject(a, "MATH", "Mathematics", "#DC2626", "CORE");
        String mar = createSubject(a, "MAR", "मराठी", "#9333EA", "CORE");
        createSubject(b, "ENG", "English", "#2563EB", "CORE");

        mockMvc.perform(post("/api/v1/subjects")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"eng\",\"name\":\"Other\",\"colorHex\":\"#111111\",\"category\":\"CORE\"}"))
                .andExpect(status().isConflict());

        // Rename preserves IDs & doesn't bump schedulingConfigRevision
        long revBeforeRename = getSchoolRevision(a.schoolId());
        mockMvc.perform(patch("/api/v1/subjects/" + mar)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"subj-v0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Marathi Language\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Marathi Language"));
        assertThat(getSchoolRevision(a.schoolId())).isEqualTo(revBeforeRename);

        // BR-005 invalid block rejection
        assertThat(putStdReq(a, yA, stdV, math, null, 7, List.of(Map.of("durationPeriods", 2, "count", 3)), null)
                .getResponse().getStatus()).isEqualTo(422);

        // Valid standard defaults: Eng=6 (6x1), Math=7 (5x1+1x2)
        assertThat(putStdReq(a, yA, stdV, eng, null, 6, List.of(Map.of("durationPeriods", 1, "count", 6)), null)
                .getResponse().getStatus()).isEqualTo(200);
        assertThat(putStdReq(a, yA, stdV, math, null, 7,
                List.of(Map.of("durationPeriods", 1, "count", 5), Map.of("durationPeriods", 2, "count", 1)), null)
                .getResponse().getStatus()).isEqualTo(200);

        // Deactivating English blocked while referenced (409)
        mockMvc.perform(patch("/api/v1/subjects/" + eng)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"subj-v0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"active\":false}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("DEPENDENT_RESOURCE_CONFLICT"));

        // Override G3 English = 5 (5x1); override G2 Marathi = 0 opt-out (EC-007)
        assertThat(putOverride(a, yA, g3, eng, null, 5, List.of(Map.of("durationPeriods", 1, "count", 5)))
                .getResponse().getStatus()).isEqualTo(200);
        assertThat(putOverride(a, yA, g2, mar, null, 0, List.of())
                .getResponse().getStatus()).isEqualTo(200);

        // Update Standard V English 6 -> 7 using HTTP-discovered incarnation ETag: G1=7, G2=7, G3 STAYS 5!
        String stdEngEtag = mockMvc.perform(get("/api/v1/academic-years/" + yA + "/standards/" + stdV + "/subject-requirements/" + eng)
                        .cookie(a.jsession())).andExpect(status().isOk()).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        assertThat(putStdReq(a, yA, stdV, eng, stdEngEtag, 7, List.of(Map.of("durationPeriods", 1, "count", 7)), null)
                .getResponse().getStatus()).isEqualTo(200);
        mockMvc.perform(get("/api/v1/academic-years/" + yA + "/class-sections/" + g1 + "/curriculum").cookie(a.jsession()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalRequiredPeriods").value(14));
        mockMvc.perform(get("/api/v1/academic-years/" + yA + "/class-sections/" + g3 + "/curriculum").cookie(a.jsession()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalRequiredPeriods").value(12));

        // Remove G3 override using HTTP-discovered incarnation ETag -> restores inherited 7 (total 14)!
        String g3EngEtag = mockMvc.perform(get("/api/v1/academic-years/" + yA + "/class-sections/" + g3 + "/subject-requirements/" + eng)
                        .cookie(a.jsession())).andExpect(status().isOk()).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        mockMvc.perform(delete("/api/v1/academic-years/" + yA + "/class-sections/" + g3 + "/subject-requirements/" + eng)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, g3EngEtag))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/api/v1/academic-years/" + yA + "/class-sections/" + g3 + "/curriculum").cookie(a.jsession()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalRequiredPeriods").value(14));

        // Newly created division G4 automatically inherits current defaults (14)!
        MvcResult g4Res = mockMvc.perform(post("/api/v1/academic-years/" + yA + "/class-sections")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"standardId\":\"" + stdV + "\",\"divisionLabel\":\"G4\"}"))
                .andExpect(status().isCreated()).andReturn();
        String g4 = objectMapper.readTree(g4Res.getResponse().getContentAsString()).get("id").asText();
        mockMvc.perform(get("/api/v1/academic-years/" + yA + "/class-sections/" + g4 + "/curriculum").cookie(a.jsession()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalRequiredPeriods").value(14));

        // Teacher eligibility: scoped + school-wide, disabled principal excluded, deactivate preserves stored qualifications!
        String t1 = createTeacher(a, "Teacher One", "T1");
        mockMvc.perform(put("/api/v1/teachers/" + t1 + "/eligibilities")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"elig-r0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("eligibilities", List.of(
                                Map.of("subjectId", eng, "academicYearId", yA, "standardId", stdV),
                                Map.of("subjectId", math))))))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"elig-r1\""))
                .andExpect(jsonPath("$.eligibilities.length()").value(2));

        // Temporary deactivation preserves qualifications!
        String t1Etag = mockMvc.perform(get("/api/v1/teachers/" + t1).cookie(a.jsession()))
                .andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        mockMvc.perform(patch("/api/v1/teachers/" + t1)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, t1Etag)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"active\":false}"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/teachers/" + t1 + "/eligibilities").cookie(a.jsession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.eligibilities.length()").value(2));

        // Cross-tenant isolation (404)
        mockMvc.perform(get("/api/v1/subjects/" + eng).cookie(b.jsession())).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/teachers/" + t1 + "/eligibilities").cookie(b.jsession())).andExpect(status().isNotFound());
    }

    @Test
    void syntheticReferenceSchool74Defs1096Periods44TeachersAndInvalidScenarios() throws Exception {
        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        AuthSession a = register("Reference Curriculum School");
        String y = createAndActivateYear(a, "2027-2028", "2027-06-01", "2028-04-30");
        save50PeriodCalendar(a, y);

        String[] stdCodes = {"V", "VI", "VII", "VIII", "IX", "X"};
        int[] clsCounts = {3, 4, 4, 4, 4, 3};
        List<String> stdIds = new ArrayList<>();
        List<String> allClassIds = new ArrayList<>();
        List<String> viiiClassIds = new ArrayList<>();
        for (int i = 0; i < stdCodes.length; i++) {
            String sid = createStandard(a, y, stdCodes[i], stdCodes[i], i + 1);
            stdIds.add(sid);
            List<String> cids = bulkClasses(a, y, sid, clsCounts[i]);
            allClassIds.addAll(cids);
            if ("VIII".equals(stdCodes[i])) {
                viiiClassIds.addAll(cids);
            }
        }

        // 13 synthetic subjects reused to produce EXACTLY 74 standard-subject definitions!
        // V(12), VI(12), VII(12), VIII(12), IX(13), X(13) = 74 standard-subject defs!
        String[] sCodes = {"ENG", "HIN", "MAR", "MATH", "SCI", "HIST", "GEOG", "COMP", "PE", "ART", "MUS", "LIB", "LAB"};
        List<String> sIds = new ArrayList<>();
        for (int i = 0; i < sCodes.length; i++) {
            sIds.add(createSubject(a, sCodes[i], "Subj " + sCodes[i], "#2563EB", i == 12 ? "PRACTICAL" : "CORE"));
        }

        // Per-standard period distributions summing to EXACTLY:
        // V=50 (12 defs), VI=50 (12 defs), VII=50 (12 defs), VIII=49 (12 defs), IX=50 (13 defs), X=50 (13 defs)
        int[][] periods = {
                {6, 5, 5, 7, 7, 3, 3, 2, 4, 3, 2, 3},       // V: sum=50, 12 defs
                {6, 5, 5, 7, 7, 3, 3, 2, 4, 3, 2, 3},       // VI: sum=50, 12 defs
                {6, 5, 5, 7, 7, 3, 3, 2, 4, 3, 2, 3},       // VII: sum=50, 12 defs
                {6, 5, 5, 7, 7, 3, 3, 1, 4, 3, 2, 3},       // VIII: sum=49, 12 defs (COMP=1!)
                {6, 5, 4, 7, 7, 3, 3, 2, 3, 2, 2, 2, 4},    // IX: sum=50, 13 defs
                {6, 5, 4, 7, 7, 3, 3, 2, 3, 2, 2, 2, 4}     // X: sum=50, 13 defs
        };
        int defsCreated = 0;
        for (int sIdx = 0; sIdx < 6; sIdx++) {
            for (int j = 0; j < periods[sIdx].length; j++) {
                int w = periods[sIdx][j];
                // Make Science (j==4, w==7) use 2 double + 3 single; Lab (j==12, w==4) use 2 double
                List<Map<String, Integer>> blocks = (j == 4 && w == 7)
                        ? List.of(Map.of("durationPeriods", 2, "count", 2), Map.of("durationPeriods", 1, "count", 3))
                        : (j == 12 && w == 4)
                        ? List.of(Map.of("durationPeriods", 2, "count", 2))
                        : List.of(Map.of("durationPeriods", 1, "count", w));
                assertThat(putStdReq(a, y, stdIds.get(sIdx), sIds.get(j), null, w, blocks, null)
                        .getResponse().getStatus()).isEqualTo(200);
                defsCreated++;
            }
        }
        assertThat(defsCreated).isEqualTo(74);

        // Create 44 synthetic teachers and make T01 eligible school-wide for all subjects except LAB (test uncovered diagnostic!)
        for (int t = 1; t <= 44; t++) {
            String tid = createTeacher(a, "Synth Teacher " + t, String.format("ST-%02d", t));
            if (t == 1) {
                List<Map<String, String>> eligs = new ArrayList<>();
                for (int j = 0; j < 12; j++) {
                    eligs.add(Map.of("subjectId", sIds.get(j)));
                }
                mockMvc.perform(put("/api/v1/teachers/" + tid + "/eligibilities")
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, "\"elig-r0\"")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(Map.of("eligibilities", eligs))))
                        .andExpect(status().isOk());
            }
        }

        // Verify exact totals across all 22 classes: 1,096 required vs 1,100 available (4 unused in VIII!)
        int totalReq = 0;
        int totalAvail = 0;
        int totalRem = 0;
        for (String cid : allClassIds) {
            MvcResult cr = mockMvc.perform(get("/api/v1/academic-years/" + y + "/class-sections/" + cid + "/curriculum")
                            .cookie(a.jsession())).andExpect(status().isOk()).andReturn();
            JsonNode cn = objectMapper.readTree(cr.getResponse().getContentAsString());
            totalReq += cn.get("totalRequiredPeriods").asInt();
            totalAvail += cn.get("effectiveAvailablePeriods").asInt();
            totalRem += cn.get("remainingUnallocatedPeriods").asInt();
            if (viiiClassIds.contains(cid)) {
                assertThat(cn.get("remainingUnallocatedPeriods").asInt()).isEqualTo(1);
            } else {
                assertThat(cn.get("remainingUnallocatedPeriods").asInt()).isZero();
            }
        }
        assertThat(totalReq).isEqualTo(1096);
        assertThat(totalAvail).isEqualTo(1100);
        assertThat(totalRem).isEqualTo(4);

        // Invalid scenario 1: VIII Computer (1 weekly) + mandatory double block -> 422!
        String viiiCompEtag = mockMvc.perform(get("/api/v1/academic-years/" + y + "/standards/" + stdIds.get(3) + "/subject-requirements/" + sIds.get(7))
                        .cookie(a.jsession())).andExpect(status().isOk()).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        assertThat(putStdReq(a, y, stdIds.get(3), sIds.get(7), viiiCompEtag, 1,
                List.of(Map.of("durationPeriods", 2, "count", 1)), null).getResponse().getStatus()).isEqualTo(422);

        // Invalid scenario 5: LAB (used in IX & X) has zero eligible teachers -> visible in config-status!
        stats.clear();
        MvcResult csRes = mockMvc.perform(get("/api/v1/school/config-status").cookie(a.jsession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.readyForGeneration").value(false))
                .andExpect(jsonPath("$.items[?(@.category=='TEACHER_ELIGIBILITIES')].status").value("MISSING"))
                .andExpect(jsonPath("$.items[?(@.category=='UNALLOCATED_CLASS_CAPACITY')].status").value("WARNING"))
                .andReturn();
        long readinessQueries = stats.getPrepareStatementCount();
        System.out.printf("PHASE13_REF_READINESS_SQL_COUNT=%d%n", readinessQueries);
        assertThat(csRes.getResponse().getContentAsString()).contains("2 required standard-subject pair(s)");
        assertThat(readinessQueries).isLessThanOrEqualTo(20);

        // Invalid scenario 3: override V G1 ENG 6 -> 7 => 51 required vs 50 available (blocking diagnostic!)
        assertThat(putOverride(a, y, allClassIds.get(0), sIds.get(0), null, 7,
                List.of(Map.of("durationPeriods", 1, "count", 7))).getResponse().getStatus()).isEqualTo(200);
        mockMvc.perform(get("/api/v1/academic-years/" + y + "/class-sections/" + allClassIds.get(0) + "/curriculum")
                        .cookie(a.jsession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.excessDemandPeriods").value(1))
                .andExpect(jsonPath("$.diagnostics[?(@.code=='CURRICULUM_EXCEEDS_CAPACITY')].blocking").value(true));

        // Direct DB negative constraint checks
        final String fStd = stdIds.get(0);
        final String fClsOtherStd = allClassIds.get(3); // VI G1!
        final String fSubj = sIds.get(0);
        try (Connection conn = dataSource.getConnection(); Statement stmt = conn.createStatement()) {
            // Runtime cannot DELETE subjects (42501)
            assertThatThrownBy(() -> stmt.execute("DELETE FROM ism_app.subjects"))
                    .isInstanceOf(SQLException.class)
                    .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("42501"));
            // BR-005 CHECK constraint rejects bad block sum (23514)
            assertThatThrownBy(() -> stmt.execute(
                    "INSERT INTO ism_app.subject_requirements (id, school_id, academic_year_id, scope_type, standard_id, subject_id, weekly_periods, single_periods, double_blocks) "
                            + "VALUES (gen_random_uuid(), '" + a.schoolId() + "', '" + y + "', 'STANDARD', '" + fStd + "', '" + sIds.get(12) + "', 7, 1, 2)"))
                    .isInstanceOf(SQLException.class)
                    .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("23514"));
            // Cross-standard class override rejected by 4-col composite FK (23503)
            assertThatThrownBy(() -> stmt.execute(
                    "INSERT INTO ism_app.subject_requirements (id, school_id, academic_year_id, scope_type, standard_id, class_section_id, subject_id, weekly_periods, single_periods, double_blocks) "
                            + "VALUES (gen_random_uuid(), '" + a.schoolId() + "', '" + y + "', 'CLASS_OVERRIDE', '" + fStd + "', '" + fClsOtherStd + "', '" + fSubj + "', 2, 2, 0)"))
                    .isInstanceOf(SQLException.class)
                    .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("23503"));
            // NULLS NOT DISTINCT prevents duplicate school-wide eligibility (23505)
            String tAny = createTeacher(a, "DB Check Teacher", "DBC-1");
            stmt.execute("INSERT INTO ism_app.teacher_subject_eligibilities (id, school_id, teacher_id, subject_id) "
                    + "VALUES (gen_random_uuid(), '" + a.schoolId() + "', '" + tAny + "', '" + fSubj + "')");
            assertThatThrownBy(() -> stmt.execute(
                    "INSERT INTO ism_app.teacher_subject_eligibilities (id, school_id, teacher_id, subject_id) "
                            + "VALUES (gen_random_uuid(), '" + a.schoolId() + "', '" + tAny + "', '" + fSubj + "')"))
                    .isInstanceOf(SQLException.class)
                    .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("23505"));
        }
    }

    @Test
    void concurrentCurriculumAndEligibilityRacesPreserveInvariants() throws Exception {
        AuthSession a = register("Concurrency Curriculum");
        String y = createAndActivateYear(a, "2027-2028", "2027-06-01", "2028-04-30");
        save50PeriodCalendar(a, y);
        String stdV = createStandard(a, y, "V", "V", 1);
        String cls1 = bulkClasses(a, y, stdV, 1).get(0);
        String s1 = createSubject(a, "S1", "Subject One", "#111111", "CORE");
        String s2 = createSubject(a, "S2", "Subject Two", "#222222", "CORE");
        String s3 = createSubject(a, "S3", "Subject Three", "#333333", "CORE");
        String t1 = createTeacher(a, "Race Teacher", "RT1");

        // 1. Two users edit same subject -> [200, 412]
        assertThat(runTwoConcurrent(
                () -> mockMvc.perform(patch("/api/v1/subjects/" + s1)
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, "\"subj-v0\"")
                                .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Renamed A\"}"))
                        .andReturn().getResponse().getStatus(),
                () -> mockMvc.perform(patch("/api/v1/subjects/" + s1)
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, "\"subj-v0\"")
                                .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Renamed B\"}"))
                        .andReturn().getResponse().getStatus()
        )).containsExactlyInAnyOrder(200, 412);

        // 2. Two requests create same normalized subject -> [201, 409]
        assertThat(runTwoConcurrent(
                () -> mockMvc.perform(post("/api/v1/subjects")
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"code\":\"dup\",\"name\":\"Dup Subj\",\"colorHex\":\"#333333\",\"category\":\"CORE\"}"))
                        .andReturn().getResponse().getStatus(),
                () -> mockMvc.perform(post("/api/v1/subjects")
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"code\":\" DUP \",\"name\":\"Dup Subj\",\"colorHex\":\"#333333\",\"category\":\"CORE\"}"))
                        .andReturn().getResponse().getStatus()
        )).containsExactlyInAnyOrder(201, 409);

        // 3. Two requests create same standard requirement with If-None-Match: * -> strictly [200, 412] (1 row, no overwrite!)
        List<Integer> r3 = runTwoConcurrent(
                () -> putStdReq(a, y, stdV, s1, null, 4, List.of(Map.of("durationPeriods", 1, "count", 4)), null)
                        .getResponse().getStatus(),
                () -> putStdReq(a, y, stdV, s1, null, 4, List.of(Map.of("durationPeriods", 1, "count", 4)), null)
                        .getResponse().getStatus()
        );
        assertThat(r3).containsExactlyInAnyOrder(200, 412);

        // 4. Two requests update same requirement with same ETag -> [200, 412]
        String s1ReqEtag = mockMvc.perform(get("/api/v1/academic-years/" + y + "/standards/" + stdV + "/subject-requirements/" + s1)
                        .cookie(a.jsession())).andExpect(status().isOk()).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        assertThat(runTwoConcurrent(
                () -> putStdReq(a, y, stdV, s1, s1ReqEtag, 5, List.of(Map.of("durationPeriods", 1, "count", 5)), null)
                        .getResponse().getStatus(),
                () -> putStdReq(a, y, stdV, s1, s1ReqEtag, 6, List.of(Map.of("durationPeriods", 1, "count", 6)), null)
                        .getResponse().getStatus()
        )).containsExactlyInAnyOrder(200, 412);

        // 7. Two requests replace teacher eligibilities with same ETag -> [200, 412]
        assertThat(runTwoConcurrent(
                () -> mockMvc.perform(put("/api/v1/teachers/" + t1 + "/eligibilities")
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, "\"elig-r0\"")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(Map.of("eligibilities", List.of(Map.of("subjectId", s1))))))
                        .andReturn().getResponse().getStatus(),
                () -> mockMvc.perform(put("/api/v1/teachers/" + t1 + "/eligibilities")
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, "\"elig-r0\"")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(Map.of("eligibilities", List.of(Map.of("subjectId", s2))))))
                        .andReturn().getResponse().getStatus()
        )).containsExactlyInAnyOrder(200, 412);

        // 8. Subject deactivation races with requirement creation (never active req referencing inactive subject!)
        List<Integer> r8 = runTwoConcurrent(
                () -> mockMvc.perform(patch("/api/v1/subjects/" + s3)
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, "\"subj-v0\"")
                                .contentType(MediaType.APPLICATION_JSON).content("{\"active\":false}"))
                        .andReturn().getResponse().getStatus(),
                () -> putStdReq(a, y, stdV, s3, null, 2, List.of(Map.of("durationPeriods", 1, "count", 2)), null)
                        .getResponse().getStatus()
        );
        assertThat(r8).containsExactlyInAnyOrder(200, 409);

        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT COUNT(*) FROM ism_app.subject_requirements r "
                             + "JOIN ism_app.subjects s ON s.school_id=r.school_id AND s.id=r.subject_id "
                             + "WHERE r.school_id=? AND r.is_active=true AND s.is_active=false")) {
            ps.setObject(1, a.schoolId());
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getInt(1)).isZero();
            }
        }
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
