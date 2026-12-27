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
 * Comprehensive Phase 11 integration tests against real PostgreSQL 17.12 Testcontainers.
 * Covers teacher CRUD, Unicode names, code normalization, principal teaching profile,
 * concurrent enable safety, workload policies, sparse & whole-day availability,
 * calendar dependency protection, ETag concurrency, tenant isolation, DB FKs & privileges,
 * readiness diagnostics, and audit events.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class TeacherManagementIntegrationTest {

    private static final String MIGRATOR_USER = "ism_tm_migrator";
    private static final String APP_USER = "ism_tm_runtime";
    private static final String ADMIN_PASSWORD = randomSecret();
    private static final String MIGRATOR_PASSWORD = randomSecret();
    private static final String APP_PASSWORD = randomSecret();

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-bookworm")
            .withDatabaseName("ism_teacher_it")
            .withUsername("ism_tm_admin")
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
        String email = "tm." + UUID.randomUUID().toString().substring(0, 8) + "@example.edu";
        MvcResult res = mockMvc.perform(post("/api/v1/auth/register")
                        .cookie(preXsrf).header("X-XSRF-TOKEN", preToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "schoolName", schoolName,
                                "timezone", "Asia/Kolkata",
                                "principalName", "Sample Principal",
                                "email", email,
                                "password", "TeacherStrongPass!1234"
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

    private String createTeacher(AuthSession s, String name, String code, String empType) throws Exception {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("displayName", name);
        payload.put("employmentType", empType);
        if (code != null) {
            payload.put("teacherCode", code);
        }
        MvcResult res = mockMvc.perform(post("/api/v1/teachers")
                        .cookie(s.jsession(), s.xsrf()).header("X-XSRF-TOKEN", s.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.isPrincipalProfile").value(false))
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("id").asText();
    }

    @Test
    void teacherCrudUnicodeDuplicateNamesNormalizedCodesAndLifecycle() throws Exception {
        AuthSession a = register("Teacher School A");
        AuthSession b = register("Teacher School B");

        // Duplicate display names allowed + Unicode Indian language name supported!
        String t1Id = createTeacher(a, "आरती शर्मा", " t-01 ", "FULL_TIME");
        createTeacher(a, "आरती शर्मा", "T-02", "PART_TIME");

        // Duplicate normalized code inside same school rejected (409)
        mockMvc.perform(post("/api/v1/teachers")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\":\"Another Teacher\",\"teacherCode\":\"t-01\",\"employmentType\":\"VISITING\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("DUPLICATE_RESOURCE"));

        // Same code allowed in School B!
        createTeacher(b, "School B Teacher", "T-01", "FULL_TIME");

        // Paginated search + invalid sort field rejected (422)
        mockMvc.perform(get("/api/v1/teachers?search=t-01&page=0&size=10&sort=displayName,asc").cookie(a.jsession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].teacherCode").value("T-01"));
        mockMvc.perform(get("/api/v1/teachers?sort=passwordHash,desc").cookie(a.jsession()))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));

        // Cross-school GET & PATCH denied (404)
        mockMvc.perform(get("/api/v1/teachers/" + t1Id).cookie(b.jsession()))
                .andExpect(status().isNotFound());
        mockMvc.perform(patch("/api/v1/teachers/" + t1Id)
                        .cookie(b.jsession(), b.xsrf()).header("X-XSRF-TOKEN", b.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"teacher-v0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\":\"Hijacked\"}"))
                .andExpect(status().isNotFound());

        // Deactivate then reactivate preserving same UUID
        MvcResult deact = mockMvc.perform(patch("/api/v1/teachers/" + t1Id)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"teacher-v0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"active\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false))
                .andReturn();
        String etag1 = deact.getResponse().getHeader(HttpHeaders.ETAG);

        // Stale update rejected (412)
        mockMvc.perform(patch("/api/v1/teachers/" + t1Id)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"teacher-v0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\":\"Stale\"}"))
                .andExpect(status().isPreconditionFailed());

        mockMvc.perform(patch("/api/v1/teachers/" + t1Id)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, etag1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"active\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(t1Id))
                .andExpect(jsonPath("$.active").value(true));
    }

    @Test
    void principalProfileConcurrentEnableDisableAndYearIsolation() throws Exception {
        AuthSession a = register("Principal School A");
        String yearId = createAndActivateYear(a, "2027-2028", "2027-06-01", "2028-04-30");
        save50PeriodCalendar(a, yearId);

        // Initially unconfigured
        mockMvc.perform(get("/api/v1/academic-years/" + yearId + "/principal-profile").cookie(a.jsession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.configured").value(false));

        String enableBody = """
                {
                  "teachingEnabled": true,
                  "workloadPolicy": {
                    "teachingEnabled": true,
                    "maxDailyPeriods": 2,
                    "maxWeeklyPeriods": 7,
                    "maxConsecutivePeriods": 1
                  }
                }
                """;

        // Concurrent 2-thread enable -> strictly 1 principal teacher record created!
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<Integer> f1 = pool.submit(() -> {
                ready.countDown();
                go.await(5, TimeUnit.SECONDS);
                return mockMvc.perform(put("/api/v1/academic-years/" + yearId + "/principal-profile")
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .contentType(MediaType.APPLICATION_JSON).content(enableBody))
                        .andReturn().getResponse().getStatus();
            });
            Future<Integer> f2 = pool.submit(() -> {
                ready.countDown();
                go.await(5, TimeUnit.SECONDS);
                return mockMvc.perform(put("/api/v1/academic-years/" + yearId + "/principal-profile")
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .contentType(MediaType.APPLICATION_JSON).content(enableBody))
                        .andReturn().getResponse().getStatus();
            });
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            assertThat(f1.get(20, TimeUnit.SECONDS)).isEqualTo(200);
            assertThat(f2.get(20, TimeUnit.SECONDS)).isEqualTo(200);
        }

        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT COUNT(*) FROM ism_app.teachers WHERE school_id = ? AND is_principal_profile = true")) {
            ps.setObject(1, a.schoolId());
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getInt(1)).isEqualTo(1);
            }
        }

        // Disable teaching (0 periods) -> administrative access STILL works!
        String disableBody = """
                {
                  "teachingEnabled": false,
                  "workloadPolicy": {
                    "teachingEnabled": false,
                    "maxDailyPeriods": 0,
                    "maxWeeklyPeriods": 0
                  }
                }
                """;
        mockMvc.perform(put("/api/v1/academic-years/" + yearId + "/principal-profile")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON).content(disableBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.teachingEnabled").value(false))
                .andExpect(jsonPath("$.effectiveWeeklyUpperBound").value(0));

        mockMvc.perform(get("/api/v1/school").cookie(a.jsession())).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/school/config-status").cookie(a.jsession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.readyForGeneration").value(false))
                .andExpect(jsonPath("$.items[?(@.category=='PRINCIPAL_WORKLOAD')].status").value("COMPLETE"));
    }

    @Test
    void workloadAvailabilityWholeDayInheritanceCalendarConflictAndRaceSafety() throws Exception {
        AuthSession a = register("Workload School A");
        AuthSession b = register("Workload School B");
        String yearA = createAndActivateYear(a, "2027-2028", "2027-06-01", "2028-04-30");
        String yearB = createAndActivateYear(b, "2027-2028", "2027-06-01", "2028-04-30");
        JsonNode calA = save50PeriodCalendar(a, yearA);
        JsonNode calB = save50PeriodCalendar(b, yearB);

        String monP1 = calA.get("days").get(0).get("slots").get(1).get("id").asText();
        String monRecess = calA.get("days").get(0).get("slots").get(4).get("id").asText();
        String schoolBP1 = calB.get("days").get(0).get("slots").get(1).get("id").asText();
        String teacherA = createTeacher(a, "Vikram Mehta", "VM01", "FULL_TIME");

        // Reject RECESS preference (422) and foreign school slot UUID (404)
        mockMvc.perform(put("/api/v1/academic-years/" + yearA + "/teachers/" + teacherA + "/availability")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"avail-r0-c1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"unavailableDays\":[],\"preferences\":[{\"timeSlotId\":\"" + monRecess + "\",\"preferenceType\":\"UNAVAILABLE\"}]}"))
                .andExpect(status().isUnprocessableEntity());
        mockMvc.perform(put("/api/v1/academic-years/" + yearA + "/teachers/" + teacherA + "/availability")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"avail-r0-c1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"unavailableDays\":[],\"preferences\":[{\"timeSlotId\":\"" + schoolBP1 + "\",\"preferenceType\":\"UNAVAILABLE\"}]}"))
                .andExpect(status().isNotFound());

        // Set Saturday (day 6) whole-day UNAVAILABLE + Monday P1 PREFERRED
        String availBody = objectMapper.writeValueAsString(Map.of(
                "unavailableDays", List.of(Map.of("dayOfWeek", 6, "preferenceType", "UNAVAILABLE", "reason", "Part-time off")),
                "preferences", List.of(Map.of("timeSlotId", monP1, "preferenceType", "PREFERRED"))
        ));
        MvcResult avRes = mockMvc.perform(put("/api/v1/academic-years/" + yearA + "/teachers/" + teacherA + "/availability")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"avail-r0-c1\"")
                        .contentType(MediaType.APPLICATION_JSON).content(availBody))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"avail-r1-c1\""))
                .andReturn();
        assertThat(avRes.getResponse().getContentAsString()).contains("Part-time off");

        // Workload max=33, daily=6, minFree=1 -> Mon-Thu cap=6, Fri cap=4 (5-1), Sat cap=0 -> effective = 28!
        String policyBody = """
                {
                  "teachingEnabled": true,
                  "maxDailyPeriods": 6,
                  "maxWeeklyPeriods": 33,
                  "preferredWeeklyTarget": 30,
                  "minFreePeriodsPerDay": 1
                }
                """;
        mockMvc.perform(put("/api/v1/academic-years/" + yearA + "/teachers/" + teacherA + "/workload-policy")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON).content(policyBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.effectiveWeeklyUpperBound").value(28))
                .andExpect(jsonPath("$.diagnostics[?(@.code=='PREFERRED_TARGET_EXCEEDS_CAPACITY')]").isNotEmpty());

        // Impossible exactWeeklyTarget=29 -> 422 WORKLOAD_LIMIT_EXCEEDED!
        mockMvc.perform(put("/api/v1/academic-years/" + yearA + "/teachers/" + teacherA + "/workload-policy")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"workload-v0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"teachingEnabled\":true,\"maxDailyPeriods\":6,\"maxWeeklyPeriods\":33,\"exactWeeklyTarget\":29,\"minFreePeriodsPerDay\":1}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.errorCode").value("WORKLOAD_LIMIT_EXCEEDED"));

        // Summary returns explicit MODULE_NOT_IMPLEMENTED for assignedWeeklyPeriods
        mockMvc.perform(get("/api/v1/academic-years/" + yearA + "/teachers/" + teacherA + "/workload-summary")
                        .cookie(a.jsession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.effectiveWeeklyUpperBound").value(28))
                .andExpect(jsonPath("$.assignmentsStatus").value("MODULE_NOT_IMPLEMENTED"))
                .andExpect(jsonPath("$.assignedWeeklyPeriods").doesNotExist());

        // Calendar dependency protection: changing Monday P1 (referenced!) to RECESS rejected with 409!
        List<Map<String, Object>> badDays = new ArrayList<>();
        for (JsonNode d : calA.get("days")) {
            List<Map<String, Object>> sList = new ArrayList<>();
            for (JsonNode s : d.get("slots")) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", s.get("id").asText());
                m.put("sequenceNo", s.get("sequenceNo").asInt());
                m.put("slotType", s.get("id").asText().equals(monP1) ? "RECESS" : s.get("slotType").asText());
                m.put("label", s.get("label").asText());
                m.put("startTime", s.get("startTime").asText());
                m.put("endTime", s.get("endTime").asText());
                sList.add(m);
            }
            badDays.add(Map.of("dayOfWeek", d.get("dayOfWeek").asInt(),
                    "isWorkingDay", d.get("isWorkingDay").asBoolean(), "slots", sList));
        }
        mockMvc.perform(put("/api/v1/academic-years/" + yearA + "/calendar")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"cal-r1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("days", badDays))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("DEPENDENT_RESOURCE_CONFLICT"));

        // Non-destructive calendar edit: add P10 to Saturday -> Saturday stays wholly UNAVAILABLE!
        List<Map<String, Object>> addedSatDays = new ArrayList<>();
        for (JsonNode d : calA.get("days")) {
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
            if (d.get("dayOfWeek").asInt() == 6) {
                sList.add(slot(sList.size() + 1, "TEACHING", "P10", "14:30", "15:10"));
            }
            addedSatDays.add(Map.of("dayOfWeek", d.get("dayOfWeek").asInt(),
                    "isWorkingDay", d.get("isWorkingDay").asBoolean(), "slots", sList));
        }
        mockMvc.perform(put("/api/v1/academic-years/" + yearA + "/calendar")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"cal-r1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("days", addedSatDays))))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"cal-r2\""))
                .andExpect(jsonPath("$.weeklyTeachingCapacity").value(51));

        // Verify newly added Saturday P10 automatically inherits UNAVAILABLE!
        MvcResult afterAdd = mockMvc.perform(get("/api/v1/academic-years/" + yearA + "/teachers/" + teacherA + "/availability")
                        .cookie(a.jsession()))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"avail-r1-c2\""))
                .andReturn();
        JsonNode satGrid = objectMapper.readTree(afterAdd.getResponse().getContentAsString()).get("grid").get(5).get("slots");
        assertThat(satGrid.get(satGrid.size() - 1).get("label").asText()).isEqualTo("P10");
        assertThat(satGrid.get(satGrid.size() - 1).get("effectiveState").asText()).isEqualTo("UNAVAILABLE");

        // Old availability ETag ("avail-r1-c1" before calendar bump!) rejected with 412!
        mockMvc.perform(put("/api/v1/academic-years/" + yearA + "/teachers/" + teacherA + "/availability")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"avail-r1-c1\"")
                        .contentType(MediaType.APPLICATION_JSON).content(availBody))
                .andExpect(status().isPreconditionFailed());

        // Direct DB constraint check: runtime cannot hard-DELETE teachers or workload policies (42501)
        try (Connection conn = dataSource.getConnection(); Statement stmt = conn.createStatement()) {
            assertThatThrownBy(() -> stmt.execute("DELETE FROM ism_app.teachers"))
                    .isInstanceOf(SQLException.class)
                    .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("42501"));
            assertThatThrownBy(() -> stmt.execute("DELETE FROM ism_app.teacher_workload_policies"))
                    .isInstanceOf(SQLException.class)
                    .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("42501"));
            // Cross-school FK rejected (23503)
            assertThatThrownBy(() -> stmt.execute(
                    "INSERT INTO ism_app.teacher_workload_policies (id, school_id, academic_year_id, teacher_id, teaching_enabled, max_daily_periods, max_weekly_periods) "
                            + "VALUES (gen_random_uuid(), '" + b.schoolId() + "', '" + yearB + "', '" + teacherA + "', true, 6, 30)"))
                    .isInstanceOf(SQLException.class)
                    .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("23503"));
            // XOR check rejected (23514)
            assertThatThrownBy(() -> stmt.execute(
                    "INSERT INTO ism_app.teacher_slot_preferences (id, school_id, academic_year_id, teacher_id, time_slot_id, working_day_layout_id, preference_type) "
                            + "VALUES (gen_random_uuid(), '" + a.schoolId() + "', '" + yearA + "', '" + teacherA + "', NULL, NULL, 'UNAVAILABLE')"))
                    .isInstanceOf(SQLException.class)
                    .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("23514"));
        }
    }

    @Test
    void phase11CarryForwardConcurrencyNoOpRollbackYearIsolationAndFeasibility() throws Exception {
        AuthSession a = register("CarryForward School A");
        String year1 = createAndActivateYear(a, "2027-2028", "2027-06-01", "2028-04-30");
        MvcResult y2Res = mockMvc.perform(post("/api/v1/academic-years")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "label", "2028-2029", "startDate", "2028-06-01", "endDate", "2029-04-30"))))
                .andExpect(status().isCreated()).andReturn();
        String year2 = objectMapper.readTree(y2Res.getResponse().getContentAsString()).get("id").asText();

        JsonNode cal1 = save50PeriodCalendar(a, year1);
        List<Map<String, Object>> days2 = new ArrayList<>();
        for (int dow : List.of(1, 2, 3, 4, 6)) {
            days2.add(buildDay(dow, 9, true));
        }
        days2.add(buildDay(5, 5, false));
        days2.add(Map.of("dayOfWeek", 7, "isWorkingDay", false, "slots", List.of()));
        MvcResult cal2Res = mockMvc.perform(put("/api/v1/academic-years/" + year2 + "/calendar")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"cal-r0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("days", days2))))
                .andExpect(status().isOk()).andReturn();
        JsonNode cal2 = objectMapper.readTree(cal2Res.getResponse().getContentAsString());

        String tId = createTeacher(a, "Carry Forward Teacher", "CF-01", "FULL_TIME");
        String y1MonP1 = cal1.get("days").get(0).get("slots").get(1).get("id").asText();
        String y2MonP1 = cal2.get("days").get(0).get("slots").get(1).get("id").asText();

        // 6. Principal disable -> re-enable preserves same teacherId & restores capacity
        String pEnable = "{\"teachingEnabled\":true,\"workloadPolicy\":{\"teachingEnabled\":true,\"maxDailyPeriods\":2,\"maxWeeklyPeriods\":7,\"maxConsecutivePeriods\":1}}";
        String pDisable = "{\"teachingEnabled\":false,\"workloadPolicy\":{\"teachingEnabled\":false,\"maxDailyPeriods\":0,\"maxWeeklyPeriods\":0}}";
        MvcResult pe1 = mockMvc.perform(put("/api/v1/academic-years/" + year1 + "/principal-profile")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON).content(pEnable))
                .andExpect(status().isOk()).andReturn();
        String principalTeacherId = objectMapper.readTree(pe1.getResponse().getContentAsString()).get("teacherId").asText();
        mockMvc.perform(put("/api/v1/academic-years/" + year1 + "/principal-profile")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON).content(pDisable))
                .andExpect(status().isOk()).andExpect(jsonPath("$.effectiveWeeklyUpperBound").value(0));
        mockMvc.perform(put("/api/v1/academic-years/" + year1 + "/principal-profile")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON).content(pEnable))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.teacherId").value(principalTeacherId))
                .andExpect(jsonPath("$.effectiveWeeklyUpperBound").value(7));

        // 7. Availability isolation between year1 and year2
        mockMvc.perform(put("/api/v1/academic-years/" + year1 + "/teachers/" + tId + "/availability")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"avail-r0-c1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"unavailableDays\":[],\"preferences\":[{\"timeSlotId\":\"" + y1MonP1 + "\",\"preferenceType\":\"UNAVAILABLE\"}]}"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"avail-r1-c1\""));
        mockMvc.perform(get("/api/v1/academic-years/" + year2 + "/teachers/" + tId + "/availability")
                        .cookie(a.jsession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.preferences").isEmpty());
        mockMvc.perform(put("/api/v1/academic-years/" + year2 + "/teachers/" + tId + "/availability")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"avail-r1-c1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"unavailableDays\":[{\"dayOfWeek\":6,\"preferenceType\":\"UNAVAILABLE\"}],\"preferences\":[{\"timeSlotId\":\"" + y2MonP1 + "\",\"preferenceType\":\"PREFERRED\"}]}"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"avail-r2-c1\""));
        // Year 1 still has its exact slot UNAVAILABLE and zero unavailableDays!
        mockMvc.perform(get("/api/v1/academic-years/" + year1 + "/teachers/" + tId + "/availability")
                        .cookie(a.jsession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unavailableDays").isEmpty())
                .andExpect(jsonPath("$.preferences[0].timeSlotId").value(y1MonP1));

        // 10. Initial workload policy + no-op updates preserve revisions & audit count
        String wpBody = "{\"teachingEnabled\":true,\"maxDailyPeriods\":6,\"maxWeeklyPeriods\":33,\"exactWeeklyTarget\":33}";
        MvcResult wpInit = mockMvc.perform(put("/api/v1/academic-years/" + year1 + "/teachers/" + tId + "/workload-policy")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON).content(wpBody))
                .andExpect(status().isOk()).andReturn();
        String wpEtag = wpInit.getResponse().getHeader(HttpHeaders.ETAG);
        long revBeforeNoOp = objectMapper.readTree(wpInit.getResponse().getContentAsString()).get("schedulingConfigRevision").asLong();
        long auditsBeforeNoOp = countAuditEvents(a.schoolId());

        mockMvc.perform(put("/api/v1/academic-years/" + year1 + "/teachers/" + tId + "/workload-policy")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, wpEtag)
                        .contentType(MediaType.APPLICATION_JSON).content(wpBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.schedulingConfigRevision").value(revBeforeNoOp));
        mockMvc.perform(put("/api/v1/academic-years/" + year1 + "/teachers/" + tId + "/availability")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"avail-r2-c1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"unavailableDays\":[],\"preferences\":[{\"timeSlotId\":\"" + y1MonP1 + "\",\"preferenceType\":\"UNAVAILABLE\"}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availabilityRevision").value(2))
                .andExpect(jsonPath("$.schedulingConfigRevision").value(revBeforeNoOp));
        String tEtag = mockMvc.perform(get("/api/v1/teachers/" + tId).cookie(a.jsession()))
                .andExpect(status().isOk()).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        mockMvc.perform(patch("/api/v1/teachers/" + tId)
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, tEtag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\":\"Carry Forward Teacher\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, tEtag));
        assertThat(countAuditEvents(a.schoolId())).isEqualTo(auditsBeforeNoOp);

        // 5. Failed mutations leave revisions & audit count untouched
        mockMvc.perform(put("/api/v1/academic-years/" + year1 + "/teachers/" + tId + "/workload-policy")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, wpEtag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"teachingEnabled\":true,\"maxDailyPeriods\":6,\"maxWeeklyPeriods\":33,\"exactWeeklyTarget\":40}"))
                .andExpect(status().isUnprocessableEntity());
        mockMvc.perform(put("/api/v1/academic-years/" + year1 + "/teachers/" + tId + "/workload-policy")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, "\"workload-v999\"")
                        .contentType(MediaType.APPLICATION_JSON).content(wpBody))
                .andExpect(status().isPreconditionFailed());
        assertThat(getSchoolRevision(a.schoolId())).isEqualTo(revBeforeNoOp);
        assertThat(countAuditEvents(a.schoolId())).isEqualTo(auditsBeforeNoOp);

        // 2. Concurrent workload updates using the same ETag -> strictly [200, 412]
        List<Integer> wpStatuses = runTwoConcurrent(
                () -> mockMvc.perform(put("/api/v1/academic-years/" + year1 + "/teachers/" + tId + "/workload-policy")
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, wpEtag)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"teachingEnabled\":true,\"maxDailyPeriods\":6,\"maxWeeklyPeriods\":34,\"exactWeeklyTarget\":33}"))
                        .andReturn().getResponse().getStatus(),
                () -> mockMvc.perform(put("/api/v1/academic-years/" + year1 + "/teachers/" + tId + "/workload-policy")
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, wpEtag)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"teachingEnabled\":true,\"maxDailyPeriods\":6,\"maxWeeklyPeriods\":35,\"exactWeeklyTarget\":33}"))
                        .andReturn().getResponse().getStatus()
        );
        assertThat(wpStatuses).containsExactlyInAnyOrder(200, 412);

        // 3. Concurrent availability replacement using the same ETag -> strictly [200, 412]
        List<Integer> avStatuses = runTwoConcurrent(
                () -> mockMvc.perform(put("/api/v1/academic-years/" + year1 + "/teachers/" + tId + "/availability")
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, "\"avail-r2-c1\"")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"unavailableDays\":[{\"dayOfWeek\":6,\"preferenceType\":\"UNAVAILABLE\"}],\"preferences\":[]}"))
                        .andReturn().getResponse().getStatus(),
                () -> mockMvc.perform(put("/api/v1/academic-years/" + year1 + "/teachers/" + tId + "/availability")
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, "\"avail-r2-c1\"")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"unavailableDays\":[{\"dayOfWeek\":5,\"preferenceType\":\"UNAVAILABLE\"}],\"preferences\":[]}"))
                        .andReturn().getResponse().getStatus()
        );
        assertThat(avStatuses).containsExactlyInAnyOrder(200, 412);

        // 9. Exact target becoming impossible after availability change -> flagged honestly in summary & config-status!
        // Force Saturday whole-day block -> max 5 days left (Mon-Thu 6*4=24, Fri 5 -> 29 < exact 33!)
        String curAvEtag = mockMvc.perform(get("/api/v1/academic-years/" + year1 + "/teachers/" + tId + "/availability")
                        .cookie(a.jsession()))
                .andExpect(status().isOk()).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        mockMvc.perform(put("/api/v1/academic-years/" + year1 + "/teachers/" + tId + "/availability")
                        .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                        .header(HttpHeaders.IF_MATCH, curAvEtag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"unavailableDays\":[{\"dayOfWeek\":6,\"preferenceType\":\"UNAVAILABLE\"}],\"preferences\":[]}"))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/academic-years/" + year1 + "/teachers/" + tId + "/workload-summary")
                        .cookie(a.jsession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.effectiveWeeklyUpperBound").value(29))
                .andExpect(jsonPath("$.overloaded").value(true))
                .andExpect(jsonPath("$.diagnostics[?(@.code=='EXACT_TARGET_EXCEEDS_CAPACITY')].blocking").value(true));
        mockMvc.perform(get("/api/v1/school/config-status").cookie(a.jsession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.category=='WORKLOAD_FEASIBILITY')].status").value("INVALID"));

        // 4. Calendar modification racing against teacher availability update (serialized by schools->academic_years locks)
        String freshAvEtag = mockMvc.perform(get("/api/v1/academic-years/" + year1 + "/teachers/" + tId + "/availability")
                        .cookie(a.jsession()))
                .andExpect(status().isOk()).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        List<Map<String, Object>> calAddSun = copyDaysFromJson(cal1);
        for (int i = 0; i < calAddSun.size(); i++) {
            Map<String, Object> d = calAddSun.get(i);
            if (((Integer) d.get("dayOfWeek")) == 7) {
                calAddSun.set(i, Map.of("dayOfWeek", 7, "isWorkingDay", true, "slots",
                        List.of(slot(1, "TEACHING", "S1", "09:00", "09:40"))));
            }
        }
        List<Integer> raceStatuses = runTwoConcurrent(
                () -> mockMvc.perform(put("/api/v1/academic-years/" + year1 + "/calendar")
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, "\"cal-r1\"")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(Map.of("days", calAddSun))))
                        .andReturn().getResponse().getStatus(),
                () -> mockMvc.perform(put("/api/v1/academic-years/" + year1 + "/teachers/" + tId + "/availability")
                                .cookie(a.jsession(), a.xsrf()).header("X-XSRF-TOKEN", a.csrfToken())
                                .header(HttpHeaders.IF_MATCH, freshAvEtag)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"unavailableDays\":[{\"dayOfWeek\":6,\"preferenceType\":\"UNAVAILABLE\"},{\"dayOfWeek\":4,\"preferenceType\":\"UNAVAILABLE\"}],\"preferences\":[]}"))
                        .andReturn().getResponse().getStatus()
        );
        // Either both commit (avail won first -> cal doesn't delete referenced slots -> 200,200)
        // or cal won first -> calRev bumped -> avail rejected as stale (200,412). Never 500!
        assertThat(raceStatuses).contains(200);
        assertThat(raceStatuses).allMatch(st -> st == 200 || st == 412);

        // 8. Calendar change directly alters previously configured teacher capacity (Sunday added -> +1 -> 30!)
        mockMvc.perform(get("/api/v1/academic-years/" + year1 + "/teachers/" + tId + "/workload-summary")
                        .cookie(a.jsession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.effectiveWeeklyUpperBound").value(
                        raceStatuses.equals(List.of(200, 200)) ? 24 : 30));
    }

    @FunctionalInterface
    private interface ThrowingIntSupplier {
        int get() throws Exception;
    }

    private List<Integer> runTwoConcurrent(ThrowingIntSupplier task1, ThrowingIntSupplier task2) throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<Integer> f1 = pool.submit(() -> {
                ready.countDown();
                go.await(5, TimeUnit.SECONDS);
                return task1.get();
            });
            Future<Integer> f2 = pool.submit(() -> {
                ready.countDown();
                go.await(5, TimeUnit.SECONDS);
                return task2.get();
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

    private long countAuditEvents(UUID schoolId) throws SQLException {
        try (Connection conn = dataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT COUNT(*) FROM ism_app.audit_events WHERE school_id = ?")) {
            ps.setObject(1, schoolId);
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                return rs.getLong(1);
            }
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
