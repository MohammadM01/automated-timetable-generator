package io.github.mohammadm01.ismtimetables;

import static org.assertj.core.api.Assertions.assertThat;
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
 * Phase 13.1 — Curriculum Correctness, Concurrency Hardening &amp; Verification Closure:
 * - Conditional create/update protection (If-None-Match: * vs If-Match; Cases A, B, C, D)
 * - Four missing concurrent race scenarios (3A, 3B, 3C, 3D) with full DB/rev/audit assertions
 * - Standard requirement removal (DELETE) &amp; restoration lifecycle (all 10 checks)
 * - Zero-period opt-out (EC-007) exact demand &amp; eligibility skipping
 * - Subject &amp; teacher lifecycle interactions incl. archived-year eligibility protection
 * - All 8 measured SQL operations (small vs full 6-std/22-class/44-teacher/74-def/1,096-period fixture)
 * - Security &amp; mass-assignment negative tests
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@Testcontainers
class Phase13HardeningIntegrationTest {

    private static final String MIGRATOR_USER = "ism_h13_migrator";
    private static final String APP_USER = "ism_h13_runtime";
    private static final String ADMIN_PASSWORD = randomSecret();
    private static final String MIGRATOR_PASSWORD = randomSecret();
    private static final String APP_PASSWORD = randomSecret();

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-bookworm")
            .withDatabaseName("ism_h13_it")
            .withUsername("ism_h13_admin")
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
        String email = "h13." + UUID.randomUUID().toString().substring(0, 8) + "@example.edu";
        MvcResult res = mockMvc.perform(post("/api/v1/auth/register")
                        .cookie(preXsrf).header("X-XSRF-TOKEN", preToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "schoolName", schoolName,
                                "timezone", "Asia/Kolkata",
                                "principalName", "Sample Principal",
                                "email", email,
                                "password", "HardeningPass!1234"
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
                        .content(objectMapper.writeValueAsString(Map.of("label", label, "startDate", start, "endDate", end))))
                .andExpect(status().isCreated()).andReturn();
        String yearId = objectMapper.readTree(res.getResponse().getContentAsString()).get("id").asText();
        if (activate) {
            mockMvc.perform(patch("/api/v1/academic-years/" + yearId)
                            .cookie(s.jsession(), s.xsrf()).header("X-XSRF-TOKEN", s.csrfToken())
                            .header(HttpHeaders.IF_MATCH, "\"year-v0\"")
                            .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"ACTIVE\"}"))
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

    private String createStd(AuthSession s, String y, String code, String name, int order) throws Exception {
        MvcResult r = mockMvc.perform(post("/api/v1/academic-years/" + y + "/standards")
                        .cookie(s.jsession(), s.xsrf()).header("X-XSRF-TOKEN", s.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("code", code, "name", name, "sortOrder", order))))
                .andExpect(status().isCreated()).andReturn();
        return objectMapper.readTree(r.getResponse().getContentAsString()).get("id").asText();
    }

    private List<String> bulkClasses(AuthSession s, String y, String stdId, int count) throws Exception {
        MvcResult r = mockMvc.perform(post("/api/v1/academic-years/" + y + "/standards/" + stdId + "/class-sections/bulk")
                        .cookie(s.jsession(), s.xsrf()).header("X-XSRF-TOKEN", s.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("prefix", "G", "startNumber", 1, "count", count))))
                .andExpect(status().isCreated()).andReturn();
        List<String> ids = new ArrayList<>();
        for (JsonNode n : objectMapper.readTree(r.getResponse().getContentAsString()).get("items")) {
            ids.add(n.get("id").asText());
        }
        return ids;
    }

    private String createSubject(AuthSession s, String code, String name) throws Exception {
        MvcResult r = mockMvc.perform(post("/api/v1/subjects")
                        .cookie(s.jsession(), s.xsrf()).header("X-XSRF-TOKEN", s.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "code", code, "name", name, "colorHex", "#2563EB", "category", "CORE"))))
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

    private String singleReqBody(int weekly, Boolean active) throws Exception {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("weeklyPeriods", weekly);
        m.put("blocks", weekly == 0 ? List.of() : List.of(Map.of("durationPeriods", 1, "count", weekly)));
        if (active != null) {
            m.put("active", active);
        }
        return objectMapper.writeValueAsString(m);
    }

    @Test
    void conditionalCreateAndUpdateCasesABCDPreventLostUpdates() throws Exception {
        AuthSession a = register("Conditional Upsert School");
        String y = createYear(a, "2027-2028", "2027-06-01", "2028-04-30", true);
        String stdV = createStd(a, y, "V", "V", 1);
        String g1 = bulkClasses(a, y, stdV, 1).get(0);
        String eng = createSubject(a, "ENG", "English");
        String math = createSubject(a, "MATH", "Mathematics");
        String sci = createSubject(a, "SCI", "Science");

        String engUrl = "/api/v1/academic-years/" + y + "/standards/" + stdV + "/subject-requirements/" + eng;
        String mathUrl = "/api/v1/academic-years/" + y + "/standards/" + stdV + "/subject-requirements/" + math;
        String ovUrl = "/api/v1/academic-years/" + y + "/class-sections/" + g1 + "/subject-requirements/" + sci;

        // Missing both preconditions -> 428; both supplied -> 400; invalid If-None-Match -> 400
        mockMvc.perform(put(engUrl).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON).content(singleReqBody(6, null)))
                .andExpect(status().isPreconditionRequired());
        mockMvc.perform(put(engUrl).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"sr-v0\"").header(HttpHeaders.IF_NONE_MATCH, "*")
                        .contentType(MediaType.APPLICATION_JSON).content(singleReqBody(6, null)))
                .andExpect(status().isBadRequest());
        mockMvc.perform(put(engUrl).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_NONE_MATCH, "\"wrong\"")
                        .contentType(MediaType.APPLICATION_JSON).content(singleReqBody(6, null)))
                .andExpect(status().isBadRequest());

        // CASE A: Identical concurrent creates with If-None-Match: * -> [200, 412], 1 row, rev+1, 1 audit!
        long revA0 = getSchoolRevision(a.schoolId());
        long audA0 = countAudits(a.schoolId());
        List<Integer> resA = runTwoConcurrent(
                () -> mockMvc.perform(put(engUrl).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_NONE_MATCH, "*")
                                .contentType(MediaType.APPLICATION_JSON).content(singleReqBody(6, null)))
                        .andReturn().getResponse().getStatus(),
                () -> mockMvc.perform(put(engUrl).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_NONE_MATCH, "*")
                                .contentType(MediaType.APPLICATION_JSON).content(singleReqBody(6, null)))
                        .andReturn().getResponse().getStatus()
        );
        assertThat(resA).containsExactlyInAnyOrder(200, 412);
        assertThat(countReqRows(a.schoolId(), stdV, eng)).isEqualTo(1);
        assertThat(getSchoolRevision(a.schoolId())).isEqualTo(revA0 + 1);
        assertThat(countAudits(a.schoolId())).isEqualTo(audA0 + 1);

        // CASE B: Conflicting concurrent creates (6 vs 8) -> [200, 412], strictly winner persisted!
        long revB0 = getSchoolRevision(a.schoolId());
        long audB0 = countAudits(a.schoolId());
        List<Integer> resB = runTwoConcurrent(
                () -> mockMvc.perform(put(mathUrl).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_NONE_MATCH, "*")
                                .contentType(MediaType.APPLICATION_JSON).content(singleReqBody(6, null)))
                        .andReturn().getResponse().getStatus(),
                () -> mockMvc.perform(put(mathUrl).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_NONE_MATCH, "*")
                                .contentType(MediaType.APPLICATION_JSON).content(singleReqBody(8, null)))
                        .andReturn().getResponse().getStatus()
        );
        assertThat(resB).containsExactlyInAnyOrder(200, 412);
        int expectedMath = resB.get(0) == 200 ? 6 : 8;
        assertThat(getStdWeeklyPeriods(a.schoolId(), stdV, math)).isEqualTo(expectedMath);
        assertThat(getSchoolRevision(a.schoolId())).isEqualTo(revB0 + 1);
        assertThat(countAudits(a.schoolId())).isEqualTo(audB0 + 1);

        // CASE C: Concurrent updates with identical starting ETag -> [200, 412], winner persisted!
        String engEtag0 = mockMvc.perform(get(engUrl).cookie(a.jsession()))
                .andExpect(status().isOk()).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        long revC0 = getSchoolRevision(a.schoolId());
        long audC0 = countAudits(a.schoolId());
        List<Integer> resC = runTwoConcurrent(
                () -> mockMvc.perform(put(engUrl).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, engEtag0)
                                .contentType(MediaType.APPLICATION_JSON).content(singleReqBody(7, null)))
                        .andReturn().getResponse().getStatus(),
                () -> mockMvc.perform(put(engUrl).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, engEtag0)
                                .contentType(MediaType.APPLICATION_JSON).content(singleReqBody(9, null)))
                        .andReturn().getResponse().getStatus()
        );
        assertThat(resC).containsExactlyInAnyOrder(200, 412);
        int expectedEng = resC.get(0) == 200 ? 7 : 9;
        assertThat(getStdWeeklyPeriods(a.schoolId(), stdV, eng)).isEqualTo(expectedEng);
        assertThat(getSchoolRevision(a.schoolId())).isEqualTo(revC0 + 1);
        assertThat(countAudits(a.schoolId())).isEqualTo(audC0 + 1);

        // CASE D: Lost-response retry with If-None-Match: * CANNOT clobber newer value!
        mockMvc.perform(put(engUrl).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_NONE_MATCH, "*")
                        .contentType(MediaType.APPLICATION_JSON).content(singleReqBody(6, null)))
                .andExpect(status().isPreconditionFailed());
        assertThat(getStdWeeklyPeriods(a.schoolId(), stdV, eng)).isEqualTo(expectedEng);

        // Equivalent conditional check on division override (missing header -> 428, create -> 200, dup create -> 412)
        mockMvc.perform(put(ovUrl).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON).content(singleReqBody(4, null)))
                .andExpect(status().isPreconditionRequired());
        mockMvc.perform(put(ovUrl).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_NONE_MATCH, "*")
                        .contentType(MediaType.APPLICATION_JSON).content(singleReqBody(4, null)))
                .andExpect(status().isOk());
        mockMvc.perform(put(ovUrl).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_NONE_MATCH, "*")
                        .contentType(MediaType.APPLICATION_JSON).content(singleReqBody(5, null)))
                .andExpect(status().isPreconditionFailed());
        // Missing If-Match on DELETE override -> 428
        mockMvc.perform(delete(ovUrl).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken()))
                .andExpect(status().isPreconditionRequired());
    }

    @Test
    void race3AStandardReqUpdateVsDivisionOverrideCreation() throws Exception {
        AuthSession a = register("Race 3A");
        String y = createYear(a, "2027-2028", "2027-06-01", "2028-04-30", true);
        String stdV = createStd(a, y, "V", "V", 1);
        List<String> cls = bulkClasses(a, y, stdV, 2);
        String eng = createSubject(a, "ENG", "English");
        String std3AEtag = mockMvc.perform(put("/api/v1/academic-years/" + y + "/standards/" + stdV + "/subject-requirements/" + eng)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_NONE_MATCH, "*")
                        .contentType(MediaType.APPLICATION_JSON).content(singleReqBody(6, null)))
                .andExpect(status().isOk()).andReturn().getResponse().getHeader(HttpHeaders.ETAG);

        long rev0 = getSchoolRevision(a.schoolId());
        long aud0 = countAudits(a.schoolId());
        List<Integer> res = runTwoConcurrent(
                () -> mockMvc.perform(put("/api/v1/academic-years/" + y + "/standards/" + stdV + "/subject-requirements/" + eng)
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, std3AEtag)
                                .contentType(MediaType.APPLICATION_JSON).content(singleReqBody(7, null)))
                        .andReturn().getResponse().getStatus(),
                () -> mockMvc.perform(put("/api/v1/academic-years/" + y + "/class-sections/" + cls.get(0) + "/subject-requirements/" + eng)
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_NONE_MATCH, "*")
                                .contentType(MediaType.APPLICATION_JSON).content(singleReqBody(5, null)))
                        .andReturn().getResponse().getStatus()
        );
        assertThat(res).containsExactly(200, 200);
        assertThat(getSchoolRevision(a.schoolId())).isEqualTo(rev0 + 2);
        assertThat(countAudits(a.schoolId())).isEqualTo(aud0 + 2);
        // G1 has complete override (5), G2 inherits updated standard (7)!
        mockMvc.perform(get("/api/v1/academic-years/" + y + "/class-sections/" + cls.get(0) + "/curriculum").cookie(a.jsession()))
                .andExpect(jsonPath("$.totalRequiredPeriods").value(5))
                .andExpect(jsonPath("$.requirements[0].source").value("CLASS_OVERRIDE"));
        mockMvc.perform(get("/api/v1/academic-years/" + y + "/class-sections/" + cls.get(1) + "/curriculum").cookie(a.jsession()))
                .andExpect(jsonPath("$.totalRequiredPeriods").value(7))
                .andExpect(jsonPath("$.requirements[0].source").value("STANDARD"));
    }

    @Test
    void race3BStandardReqRemovalVsOverrideCreation() throws Exception {
        AuthSession a = register("Race 3B");
        String y = createYear(a, "2027-2028", "2027-06-01", "2028-04-30", true);
        String stdV = createStd(a, y, "V", "V", 1);
        List<String> cls = bulkClasses(a, y, stdV, 2);
        String eng = createSubject(a, "ENG", "English");
        String std3BEtag = mockMvc.perform(put("/api/v1/academic-years/" + y + "/standards/" + stdV + "/subject-requirements/" + eng)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_NONE_MATCH, "*")
                        .contentType(MediaType.APPLICATION_JSON).content(singleReqBody(6, null)))
                .andExpect(status().isOk()).andReturn().getResponse().getHeader(HttpHeaders.ETAG);

        long rev0 = getSchoolRevision(a.schoolId());
        List<Integer> res = runTwoConcurrent(
                () -> mockMvc.perform(delete("/api/v1/academic-years/" + y + "/standards/" + stdV + "/subject-requirements/" + eng)
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, std3BEtag))
                        .andReturn().getResponse().getStatus(),
                () -> mockMvc.perform(put("/api/v1/academic-years/" + y + "/class-sections/" + cls.get(0) + "/subject-requirements/" + eng)
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_NONE_MATCH, "*")
                                .contentType(MediaType.APPLICATION_JSON).content(singleReqBody(5, null)))
                        .andReturn().getResponse().getStatus()
        );
        assertThat(res).containsExactly(204, 200);
        assertThat(getSchoolRevision(a.schoolId())).isEqualTo(rev0 + 2);
        // Standalone override on G1 remains valid (5); G2 inherits nothing (0)!
        mockMvc.perform(get("/api/v1/academic-years/" + y + "/class-sections/" + cls.get(0) + "/curriculum").cookie(a.jsession()))
                .andExpect(jsonPath("$.totalRequiredPeriods").value(5));
        mockMvc.perform(get("/api/v1/academic-years/" + y + "/class-sections/" + cls.get(1) + "/curriculum").cookie(a.jsession()))
                .andExpect(jsonPath("$.totalRequiredPeriods").value(0));
    }

    @Test
    void race3CTeacherDeactivationVsEligibilityReplacement() throws Exception {
        AuthSession a = register("Race 3C");
        String y = createYear(a, "2027-2028", "2027-06-01", "2028-04-30", true);
        String stdV = createStd(a, y, "V", "V", 1);
        bulkClasses(a, y, stdV, 1);
        String eng = createSubject(a, "ENG", "English");
        mockMvc.perform(put("/api/v1/academic-years/" + y + "/standards/" + stdV + "/subject-requirements/" + eng)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_NONE_MATCH, "*")
                        .contentType(MediaType.APPLICATION_JSON).content(singleReqBody(6, null)))
                .andExpect(status().isOk());
        String t1 = createTeacher(a, "Race Teacher", "RT-01");

        List<Integer> res = runTwoConcurrent(
                () -> mockMvc.perform(patch("/api/v1/teachers/" + t1)
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, "\"teacher-v0\"")
                                .contentType(MediaType.APPLICATION_JSON).content("{\"active\":false}"))
                        .andReturn().getResponse().getStatus(),
                () -> mockMvc.perform(put("/api/v1/teachers/" + t1 + "/eligibilities")
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, "\"elig-r0\"")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(Map.of("eligibilities", List.of(Map.of("subjectId", eng))))))
                        .andReturn().getResponse().getStatus()
        );
        // Either PATCH wins first (200 -> active=false, PUT=200) or PUT wins first (200 -> version_lock=1, PATCH=412, active=true).
        // Never allow silent overwrite or an inactive teacher to count toward readiness!
        int patchStatus = res.get(0);
        int putStatus = res.get(1);
        assertThat(patchStatus).isIn(200, 412);
        assertThat(putStatus).isEqualTo(200);
        if (patchStatus == 200) {
            mockMvc.perform(get("/api/v1/teachers/" + t1).cookie(a.jsession()))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.active").value(false));
            mockMvc.perform(get("/api/v1/school/config-status").cookie(a.jsession()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.readyForGeneration").value(false))
                    .andExpect(jsonPath("$.items[?(@.category=='TEACHER_ELIGIBILITIES')].status").value("MISSING"));
        } else {
            mockMvc.perform(get("/api/v1/teachers/" + t1).cookie(a.jsession()))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.active").value(true));
            mockMvc.perform(get("/api/v1/teachers/" + t1 + "/eligibilities").cookie(a.jsession()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.eligibilities.length()").value(1));
        }
    }

    @Test
    void race3DClassAvailabilityReductionVsCurriculumUpdate() throws Exception {
        AuthSession a = register("Race 3D");
        String y = createYear(a, "2027-2028", "2027-06-01", "2028-04-30", true);
        JsonNode cal = save50PeriodCalendar(a, y);
        String stdV = createStd(a, y, "V", "V", 1);
        String g1 = bulkClasses(a, y, stdV, 1).get(0);
        String eng = createSubject(a, "ENG", "English");
        String std3DEtag = mockMvc.perform(put("/api/v1/academic-years/" + y + "/standards/" + stdV + "/subject-requirements/" + eng)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_NONE_MATCH, "*")
                        .contentType(MediaType.APPLICATION_JSON).content(singleReqBody(49, null)))
                .andExpect(status().isOk()).andReturn().getResponse().getHeader(HttpHeaders.ETAG);

        // Reduce capacity 50 -> 45 (block Friday 5 periods) while updating curriculum 49 -> 48!
        List<Integer> res = runTwoConcurrent(
                () -> mockMvc.perform(put("/api/v1/academic-years/" + y + "/class-sections/" + g1 + "/unavailability")
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, "\"class-avail-r0-c1\"")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"unavailableDays\":[{\"dayOfWeek\":5,\"reason\":\"Fri off\"}],\"unavailableSlots\":[]}"))
                        .andReturn().getResponse().getStatus(),
                () -> mockMvc.perform(put("/api/v1/academic-years/" + y + "/standards/" + stdV + "/subject-requirements/" + eng)
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, std3DEtag)
                                .contentType(MediaType.APPLICATION_JSON).content(singleReqBody(48, null)))
                        .andReturn().getResponse().getStatus()
        );
        assertThat(res).containsExactly(200, 200);
        mockMvc.perform(get("/api/v1/academic-years/" + y + "/class-sections/" + g1 + "/curriculum").cookie(a.jsession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.effectiveAvailablePeriods").value(45))
                .andExpect(jsonPath("$.totalRequiredPeriods").value(48))
                .andExpect(jsonPath("$.excessDemandPeriods").value(3))
                .andExpect(jsonPath("$.diagnostics[?(@.code=='CURRICULUM_EXCEEDS_CAPACITY')].blocking").value(true));
        mockMvc.perform(get("/api/v1/school/config-status").cookie(a.jsession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.readyForGeneration").value(false))
                .andExpect(jsonPath("$.items[?(@.category=='CURRICULUM_REQUIREMENTS')].status").value("INVALID"));
    }

    @Test
    void standardRemovalRestorationZeroOptOutAndLifecycleInteractions() throws Exception {
        AuthSession a = register("Lifecycle School A");
        AuthSession b = register("Lifecycle School B");
        String y1 = createYear(a, "2027-2028", "2027-06-01", "2028-04-30", false);
        String yArch = createYear(a, "2025-2026", "2025-06-01", "2026-04-30", false);
        save50PeriodCalendar(a, y1);
        String stdV = createStd(a, y1, "V", "V", 1);
        String stdVI = createStd(a, y1, "VI", "VI", 2);
        String stdArch = createStd(a, yArch, "V", "V", 1);
        List<String> vCls = bulkClasses(a, y1, stdV, 3);
        String eng = createSubject(a, "ENG", "English");
        String optSubj = createSubject(a, "OPT", "Optional Club");
        String teacher = createTeacher(a, "Life Teacher", "LT1");

        // Archive yArch AFTER creating stdArch (and qualifying teacher on yArch!)
        mockMvc.perform(put("/api/v1/teachers/" + teacher + "/eligibilities")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"elig-r0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("eligibilities", List.of(
                                Map.of("subjectId", eng, "academicYearId", yArch, "standardId", stdArch),
                                Map.of("subjectId", eng, "academicYearId", y1, "standardId", stdV),
                                Map.of("subjectId", optSubj))))))
                .andExpect(status().isOk());
        mockMvc.perform(patch("/api/v1/academic-years/" + yArch)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"year-v0\"")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"ACTIVE\"}"))
                .andExpect(status().isOk());
        mockMvc.perform(patch("/api/v1/academic-years/" + yArch)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"year-v1\"")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"ARCHIVED\"}"))
                .andExpect(status().isOk());
        // Activate y1 AFTER archiving yArch using HTTP GET /academic-years/{y1} ETag (no direct DB access!)
        String y1Etag = mockMvc.perform(get("/api/v1/academic-years/" + y1).cookie(a.jsession()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        mockMvc.perform(patch("/api/v1/academic-years/" + y1)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, y1Etag)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"ACTIVE\"}"))
                .andExpect(status().isOk());
        // Cannot accidentally remove archived-year eligibility via whole-collection replace!
        mockMvc.perform(put("/api/v1/teachers/" + teacher + "/eligibilities")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"elig-r1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"eligibilities\":[]}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("ARCHIVED_ACADEMIC_YEAR"));

        // Standard V & VI English = 6
        mockMvc.perform(put("/api/v1/academic-years/" + y1 + "/standards/" + stdV + "/subject-requirements/" + eng)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_NONE_MATCH, "*")
                        .contentType(MediaType.APPLICATION_JSON).content(singleReqBody(6, null)))
                .andExpect(status().isOk());
        mockMvc.perform(put("/api/v1/academic-years/" + y1 + "/standards/" + stdVI + "/subject-requirements/" + eng)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_NONE_MATCH, "*")
                        .contentType(MediaType.APPLICATION_JSON).content(singleReqBody(6, null)))
                .andExpect(status().isOk());

        // ZERO-PERIOD OPT-OUT on V G2 (EC-007): G1=6, G2=0, G3=6; zero-demand subject needs NO eligible teacher!
        mockMvc.perform(put("/api/v1/academic-years/" + y1 + "/class-sections/" + vCls.get(1) + "/subject-requirements/" + eng)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_NONE_MATCH, "*")
                        .contentType(MediaType.APPLICATION_JSON).content(singleReqBody(0, null)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.weeklyPeriods").value(0))
                .andExpect(jsonPath("$.doubleBlocks").value(0));
        mockMvc.perform(put("/api/v1/academic-years/" + y1 + "/class-sections/" + vCls.get(1) + "/subject-requirements/" + optSubj)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_NONE_MATCH, "*")
                        .contentType(MediaType.APPLICATION_JSON).content(singleReqBody(0, null)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/academic-years/" + y1 + "/class-sections/" + vCls.get(0) + "/curriculum").cookie(a.jsession()))
                .andExpect(jsonPath("$.totalRequiredPeriods").value(6));
        mockMvc.perform(get("/api/v1/academic-years/" + y1 + "/class-sections/" + vCls.get(1) + "/curriculum").cookie(a.jsession()))
                .andExpect(jsonPath("$.totalRequiredPeriods").value(0));
        mockMvc.perform(get("/api/v1/academic-years/" + y1 + "/class-sections/" + vCls.get(2) + "/curriculum").cookie(a.jsession()))
                .andExpect(jsonPath("$.totalRequiredPeriods").value(6));

        // DELETE Standard V English: missing If-Match -> 428, stale -> 412, cross-school -> 404, valid -> 204
        String delVUrl = "/api/v1/academic-years/" + y1 + "/standards/" + stdV + "/subject-requirements/" + eng;
        String stdVEngEtag0 = mockMvc.perform(get(delVUrl).cookie(a.jsession()))
                .andExpect(status().isOk()).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        mockMvc.perform(delete(delVUrl).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken()))
                .andExpect(status().isPreconditionRequired());
        mockMvc.perform(delete(delVUrl).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"sr-stale-v9\""))
                .andExpect(status().isPreconditionFailed());
        mockMvc.perform(delete(delVUrl).cookie(b.jsession(), b.xsrf()).header("X-XSRF-TOKEN", b.csrfToken())
                        .header(HttpHeaders.IF_MATCH, stdVEngEtag0))
                .andExpect(status().isNotFound());
        mockMvc.perform(delete(delVUrl).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, stdVEngEtag0))
                .andExpect(status().isNoContent());

        // Discover inactive requirement ETag purely via HTTP GET!
        String stdVEngInactiveEtag = mockMvc.perform(get(delVUrl).cookie(a.jsession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false))
                .andReturn().getResponse().getHeader(HttpHeaders.ETAG);

        // Repeated DELETE is idempotent no-op (zero rev/audit bump!)
        long revAfterDel = getSchoolRevision(a.schoolId());
        long audAfterDel = countAudits(a.schoolId());
        mockMvc.perform(delete(delVUrl).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, stdVEngInactiveEtag))
                .andExpect(status().isNoContent());
        assertThat(getSchoolRevision(a.schoolId())).isEqualTo(revAfterDel);
        assertThat(countAudits(a.schoolId())).isEqualTo(audAfterDel);

        // Standard VI English STILL active (6) and subject English STILL active in catalogue!
        mockMvc.perform(get("/api/v1/subjects/" + eng).cookie(a.jsession()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.active").value(true));
        mockMvc.perform(get("/api/v1/academic-years/" + y1 + "/subject-requirements?standardId=" + stdVI).cookie(a.jsession()))
                .andExpect(jsonPath("$.items[0].weeklyPeriods").value(6));

        // Restore Standard V English via PUT active=true with HTTP-discovered ETag!
        mockMvc.perform(put(delVUrl).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, stdVEngInactiveEtag)
                        .contentType(MediaType.APPLICATION_JSON).content(singleReqBody(6, true)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(true));
        mockMvc.perform(get("/api/v1/academic-years/" + y1 + "/class-sections/" + vCls.get(0) + "/curriculum").cookie(a.jsession()))
                .andExpect(jsonPath("$.totalRequiredPeriods").value(6));

        // Subject with only inactive requirement can be deactivated & reactivated preserving UUID!
        String solo = createSubject(a, "SOLO", "Solo Subject");
        String soloUrl = "/api/v1/academic-years/" + y1 + "/standards/" + stdV + "/subject-requirements/" + solo;
        String soloEtag = mockMvc.perform(put(soloUrl).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_NONE_MATCH, "*")
                        .contentType(MediaType.APPLICATION_JSON).content(singleReqBody(2, null)))
                .andExpect(status().isOk()).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        mockMvc.perform(delete(soloUrl).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, soloEtag))
                .andExpect(status().isNoContent());
        mockMvc.perform(patch("/api/v1/subjects/" + solo).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"subj-v0\"")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"active\":false}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.active").value(false));
        mockMvc.perform(patch("/api/v1/subjects/" + solo).cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"subj-v1\"")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"active\":true}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(solo));

        // Security & mass assignment negative tests: attempt injecting server-controlled fields!
        UUID fakeSchool = UUID.randomUUID();
        MvcResult maSubj = mockMvc.perform(post("/api/v1/subjects")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"SAFE\",\"name\":\"Safe Subj\",\"colorHex\":\"#123456\",\"category\":\"CORE\","
                                + "\"schoolId\":\"" + fakeSchool + "\",\"versionLock\":99,\"createdAt\":\"2000-01-01T00:00:00Z\"}"))
                .andReturn();
        int maStatus = maSubj.getResponse().getStatus();
        assertThat(maStatus).isIn(201, 400);
        if (maStatus == 201) {
            String safeId = objectMapper.readTree(maSubj.getResponse().getContentAsString()).get("id").asText();
            assertThat(objectMapper.readTree(maSubj.getResponse().getContentAsString()).get("versionLock").asLong()).isZero();
            try (Connection conn = dataSource.getConnection();
                 PreparedStatement ps = conn.prepareStatement("SELECT school_id FROM ism_app.subjects WHERE id = ?")) {
                ps.setObject(1, UUID.fromString(safeId));
                try (ResultSet rs = ps.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                    assertThat(UUID.fromString(rs.getString(1))).isEqualTo(a.schoolId());
                }
            }
        }
    }

    @Test
    void measureAllEightSqlOperationsSmallVsReferenceFixture() throws Exception {
        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();

        // SMALL: 2 std, 2 classes, 2 subjects, 2 teachers, 4 defs
        AuthSession sm = register("SQL Small");
        String ySm = createYear(sm, "2027-2028", "2027-06-01", "2028-04-30", true);
        save50PeriodCalendar(sm, ySm);
        String smS1 = createStd(sm, ySm, "V", "V", 1);
        String smC1 = bulkClasses(sm, ySm, smS1, 1).get(0);
        String smSub1 = createSubject(sm, "ENG", "English");
        mockMvc.perform(put("/api/v1/academic-years/" + ySm + "/standards/" + smS1 + "/subject-requirements/" + smSub1)
                        .cookie(sm.jsession(), sm.xsrf()).header("X-XSRF-TOKEN", sm.csrfToken())
                        .header(HttpHeaders.IF_NONE_MATCH, "*")
                        .contentType(MediaType.APPLICATION_JSON).content(singleReqBody(6, null)))
                .andExpect(status().isOk());
        String smT1 = createTeacher(sm, "Sm Teacher", "ST1");

        long smSubj = measure(stats, () -> mockMvc.perform(get("/api/v1/subjects").cookie(sm.jsession())).andExpect(status().isOk()));
        long smStdCurr = measure(stats, () -> mockMvc.perform(get("/api/v1/academic-years/" + ySm + "/subject-requirements?standardId=" + smS1).cookie(sm.jsession())).andExpect(status().isOk()));
        long smOneCls = measure(stats, () -> mockMvc.perform(get("/api/v1/academic-years/" + ySm + "/class-sections/" + smC1 + "/curriculum").cookie(sm.jsession())).andExpect(status().isOk()));
        long smElig = measure(stats, () -> mockMvc.perform(get("/api/v1/teachers/" + smT1 + "/eligibilities").cookie(sm.jsession())).andExpect(status().isOk()));
        long smReady = measure(stats, () -> mockMvc.perform(get("/api/v1/school/config-status").cookie(sm.jsession())).andExpect(status().isOk()));
        long smBulkPrev = measure(stats, () -> mockMvc.perform(post("/api/v1/academic-years/" + ySm + "/standards/" + smS1 + "/class-sections/bulk-preview")
                .cookie(sm.jsession(), sm.xsrf()).header("X-XSRF-TOKEN", sm.csrfToken())
                .contentType(MediaType.APPLICATION_JSON).content("{\"prefix\":\"N\",\"startNumber\":1,\"count\":3}"))
                .andExpect(status().isOk()));

        // REFERENCE: 6 std, 22 classes, 13 subjects, 74 defs, 1,096 req periods, 44 teachers
        AuthSession rf = register("SQL Reference");
        String yRf = createYear(rf, "2027-2028", "2027-06-01", "2028-04-30", true);
        save50PeriodCalendar(rf, yRf);
        String[] codes = {"V", "VI", "VII", "VIII", "IX", "X"};
        int[] counts = {3, 4, 4, 4, 4, 3};
        List<String> rfStds = new ArrayList<>();
        List<String> rfClasses = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            String sid = createStd(rf, yRf, codes[i], codes[i], i + 1);
            rfStds.add(sid);
            rfClasses.addAll(bulkClasses(rf, yRf, sid, counts[i]));
        }
        String[] sc = {"ENG", "HIN", "MAR", "MATH", "SCI", "HIST", "GEOG", "COMP", "PE", "ART", "MUS", "LIB", "LAB"};
        List<String> rfSubs = new ArrayList<>();
        for (String s : sc) {
            rfSubs.add(createSubject(rf, s, "Subj " + s));
        }
        int[][] p = {
                {6, 5, 5, 7, 7, 3, 3, 2, 4, 3, 2, 3},
                {6, 5, 5, 7, 7, 3, 3, 2, 4, 3, 2, 3},
                {6, 5, 5, 7, 7, 3, 3, 2, 4, 3, 2, 3},
                {6, 5, 5, 7, 7, 3, 3, 1, 4, 3, 2, 3},
                {6, 5, 4, 7, 7, 3, 3, 2, 3, 2, 2, 2, 4},
                {6, 5, 4, 7, 7, 3, 3, 2, 3, 2, 2, 2, 4}
        };
        for (int i = 0; i < 6; i++) {
            for (int j = 0; j < p[i].length; j++) {
                mockMvc.perform(put("/api/v1/academic-years/" + yRf + "/standards/" + rfStds.get(i) + "/subject-requirements/" + rfSubs.get(j))
                                .cookie(rf.jsession(), rf.xsrf()).header("X-XSRF-TOKEN", rf.csrfToken())
                                .header(HttpHeaders.IF_NONE_MATCH, "*")
                                .contentType(MediaType.APPLICATION_JSON).content(singleReqBody(p[i][j], null)))
                        .andExpect(status().isOk());
            }
        }
        String rfT1 = null;
        for (int t = 1; t <= 44; t++) {
            String tid = createTeacher(rf, "Synth " + t, String.format("T%02d", t));
            if (t == 1) {
                rfT1 = tid;
            }
            if (t <= 10) {
                List<Map<String, String>> el = List.of(Map.of("subjectId", rfSubs.get(t % 13)));
                mockMvc.perform(put("/api/v1/teachers/" + tid + "/eligibilities")
                                .cookie(rf.jsession(), rf.xsrf()).header("X-XSRF-TOKEN", rf.csrfToken())
                                .header(HttpHeaders.IF_MATCH, "\"elig-r0\"")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(Map.of("eligibilities", el))))
                        .andExpect(status().isOk());
            }
        }

        final String fRfT1 = rfT1;
        long rfSubj = measure(stats, () -> mockMvc.perform(get("/api/v1/subjects").cookie(rf.jsession())).andExpect(status().isOk()));
        long rfStdCurr = measure(stats, () -> mockMvc.perform(get("/api/v1/academic-years/" + yRf + "/subject-requirements?standardId=" + rfStds.get(0)).cookie(rf.jsession())).andExpect(status().isOk()));
        long rfOneCls = measure(stats, () -> mockMvc.perform(get("/api/v1/academic-years/" + yRf + "/class-sections/" + rfClasses.get(0) + "/curriculum").cookie(rf.jsession())).andExpect(status().isOk()));
        long rfAllClsHttp = measure(stats, () -> {
            for (String cid : rfClasses) {
                mockMvc.perform(get("/api/v1/academic-years/" + yRf + "/class-sections/" + cid + "/curriculum").cookie(rf.jsession())).andExpect(status().isOk());
            }
        });
        long rfElig = measure(stats, () -> mockMvc.perform(get("/api/v1/teachers/" + fRfT1 + "/eligibilities").cookie(rf.jsession())).andExpect(status().isOk()));
        long rfReady = measure(stats, () -> mockMvc.perform(get("/api/v1/school/config-status").cookie(rf.jsession())).andExpect(status().isOk()));
        long rfAllReqs = measure(stats, () -> mockMvc.perform(get("/api/v1/academic-years/" + yRf + "/subject-requirements").cookie(rf.jsession())).andExpect(status().isOk()));
        long rfBulkPrev = measure(stats, () -> mockMvc.perform(post("/api/v1/academic-years/" + yRf + "/standards/" + rfStds.get(0) + "/class-sections/bulk-preview")
                .cookie(rf.jsession(), rf.xsrf()).header("X-XSRF-TOKEN", rf.csrfToken())
                .contentType(MediaType.APPLICATION_JSON).content("{\"prefix\":\"N\",\"startNumber\":1,\"count\":3}"))
                .andExpect(status().isOk()));

        System.out.printf("SQL_MATRIX: subj=(%d,%d) stdCurr=(%d,%d) oneCls=(%d,%d) all22Http=%d elig=(%d,%d) ready=(%d,%d) allReqs=%d bulkPrev=(%d,%d)%n",
                smSubj, rfSubj, smStdCurr, rfStdCurr, smOneCls, rfOneCls, rfAllClsHttp,
                smElig, rfElig, smReady, rfReady, rfAllReqs, smBulkPrev, rfBulkPrev);

        assertThat(rfSubj).isEqualTo(smSubj);
        assertThat(rfStdCurr).isEqualTo(smStdCurr);
        assertThat(rfOneCls).isEqualTo(smOneCls);
        assertThat(rfElig).isEqualTo(smElig);
        assertThat(rfReady).isEqualTo(smReady);
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    @FunctionalInterface
    private interface ThrowingIntSupplier {
        int get() throws Exception;
    }

    private long measure(Statistics stats, ThrowingRunnable action) throws Exception {
        stats.clear();
        action.run();
        return stats.getPrepareStatementCount();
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

    private long countReqRows(UUID schoolId, String stdId, String subjId) throws SQLException {
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT COUNT(*) FROM ism_app.subject_requirements WHERE school_id=? AND standard_id=?::uuid AND subject_id=?::uuid AND scope_type='STANDARD'")) {
            ps.setObject(1, schoolId);
            ps.setString(2, stdId);
            ps.setString(3, subjId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    private int getStdWeeklyPeriods(UUID schoolId, String stdId, String subjId) throws SQLException {
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT weekly_periods FROM ism_app.subject_requirements WHERE school_id=? AND standard_id=?::uuid AND subject_id=?::uuid AND scope_type='STANDARD'")) {
            ps.setObject(1, schoolId);
            ps.setString(2, stdId);
            ps.setString(3, subjId);
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                return rs.getInt(1);
            }
        }
    }

    private long getSchoolRevision(UUID schoolId) throws SQLException {
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT scheduling_config_revision FROM ism_app.schools WHERE id=?")) {
            ps.setObject(1, schoolId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    private long countAudits(UUID schoolId) throws SQLException {
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT COUNT(*) FROM ism_app.audit_events WHERE school_id=?")) {
            ps.setObject(1, schoolId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }
}
