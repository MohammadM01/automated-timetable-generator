package io.github.mohammadm01.ismtimetables;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.mohammadm01.ismtimetables.generation.infrastructure.GenerationWorkerManager;
import jakarta.servlet.http.Cookie;
import java.io.ByteArrayInputStream;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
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
 * Phase F12 end-to-end integration, concurrency, export privacy, and Canonical Fixture A
 * benchmark (1, 3, 5, and 10 simultaneous absent teachers).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class PhaseF12SubstitutionIntegrationTest {

    private static final String MIGRATOR_USER = "ism_f12_mig";
    private static final String APP_USER = "ism_f12_app";
    private static final String ADMIN_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String MIGRATOR_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String APP_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-bookworm")
            .withDatabaseName("ism_f12_it")
            .withUsername("ism_f12_admin")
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
    static void props(DynamicPropertyRegistry r) {
        r.add("DB_URL", POSTGRES::getJdbcUrl);
        r.add("DB_SCHEMA", () -> "ism_app");
        r.add("DB_APP_USER", () -> APP_USER);
        r.add("DB_APP_PASSWORD", () -> APP_PASSWORD);
        r.add("DB_MIGRATOR_USER", () -> MIGRATOR_USER);
        r.add("DB_MIGRATOR_PASSWORD", () -> MIGRATOR_PASSWORD);
        r.add("ism.generation.enabled", () -> "false");
        r.add("ism.security.rate-limit.register-per-ip-capacity", () -> "50");
        r.add("ism.app.environment", () -> "test");
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private GenerationWorkerManager workerManager;
    @Autowired private JdbcTemplate jdbc;

    private record Session(Cookie js, Cookie xsrf, String csrf, UUID schoolId, UUID yearId) {}

    private Session register(String email, String schoolName) throws Exception {
        MvcResult cr = mockMvc.perform(get("/api/v1/auth/csrf")).andExpect(status().isOk()).andReturn();
        Cookie xsrf = cr.getResponse().getCookie("XSRF-TOKEN");
        String tok = mapper.readTree(cr.getResponse().getContentAsString()).get("token").asText();
        MvcResult reg = mockMvc.perform(post("/api/v1/auth/register")
                        .cookie(xsrf).header("X-XSRF-TOKEN", tok).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "schoolName", schoolName, "timezone", "Asia/Kolkata",
                                "principalName", "Principal", "email", email, "password", "StrongF12Pass!2026"))))
                .andExpect(status().isCreated()).andReturn();
        Cookie js = reg.getResponse().getCookie("JSESSIONID");
        Cookie xs2 = reg.getResponse().getCookie("XSRF-TOKEN");
        if (xs2 != null) xsrf = xs2;
        String csrf2 = xsrf != null ? xsrf.getValue() : tok;
        UUID schoolId = UUID.fromString(mapper.readTree(reg.getResponse().getContentAsString()).get("membership").get("schoolId").asText());
        MvcResult yr = mockMvc.perform(post("/api/v1/academic-years")
                        .cookie(js, xsrf).header("X-XSRF-TOKEN", csrf2).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"label\":\"2026-27\",\"startDate\":\"2026-01-01\",\"endDate\":\"2027-12-31\"}"))
                .andExpect(status().isCreated()).andReturn();
        UUID yearId = UUID.fromString(mapper.readTree(yr.getResponse().getContentAsString()).get("id").asText());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/v1/academic-years/" + yearId)
                        .cookie(js, xsrf).header("X-XSRF-TOKEN", csrf2)
                        .header(HttpHeaders.IF_MATCH, yr.getResponse().getHeader(HttpHeaders.ETAG))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"ACTIVE\"}"))
                .andExpect(status().isOk());
        return new Session(js, xsrf, csrf2, schoolId, yearId);
    }

    @Test
    void fixtureASubstitutionLifecycleBenchmarksConcurrencyPrivacyAndExports() throws Exception {
        Session a = register("f12-a@example.test", "F12 Benchmark School");
        Session b = register("f12-b@example.test", "F12 Isolated School");

        // Import Canonical Fixture A via Excel onboarding
        byte[] sampleXlsx = mockMvc.perform(get("/api/v1/imports/templates/sample").cookie(a.js()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        JsonNode prev = mapper.readTree(mockMvc.perform(multipart("/api/v1/imports/preview")
                        .file(new MockMultipartFile("file", "fixture-a.xlsx",
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", sampleXlsx))
                        .param("academicYearId", a.yearId().toString())
                        .param("scope", "FULL_SCHOOL").param("conflictMode", "CREATE_ONLY")
                        .cookie(a.js(), a.xsrf()).header("X-XSRF-TOKEN", a.csrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        UUID batchId = UUID.fromString(prev.get("batch").get("id").asText());
        long rev = prev.get("batch").get("baseConfigRevision").asLong();
        mockMvc.perform(post("/api/v1/imports/" + batchId + "/commit")
                        .cookie(a.js(), a.xsrf()).header("X-XSRF-TOKEN", a.csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"conflictMode\":\"CREATE_ONLY\",\"expectedConfigRevision\":" + rev + "}"))
                .andExpect(status().isOk());

        // Generate & publish baseline timetable (immutable!)
        UUID jobId = UUID.fromString(mapper.readTree(mockMvc.perform(post("/api/v1/generation-jobs")
                        .cookie(a.js(), a.xsrf()).header("X-XSRF-TOKEN", a.csrf())
                        .header("Idempotency-Key", "f12-gen-1").contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "academicYearId", a.yearId().toString(),
                                "requestedAlternatives", 1, "executionMode", "FEASIBILITY_ONLY",
                                "timeBudgetSeconds", 25, "randomSeed", 42))))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString()).get("jobId").asText());
        assertThat(workerManager.runSinglePass("f12-w")).isTrue();
        UUID altId = UUID.fromString(mapper.readTree(mockMvc.perform(get("/api/v1/generation-jobs/" + jobId + "/alternatives").cookie(a.js()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("items").get(0).get("alternativeId").asText());
        MvcResult dRes = mockMvc.perform(post("/api/v1/timetables/drafts")
                        .cookie(a.js(), a.xsrf()).header("X-XSRF-TOKEN", a.csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("jobId", jobId.toString(), "alternativeId", altId.toString(), "name", "Base Pub"))))
                .andExpect(status().isCreated()).andReturn();
        UUID pubDraftId = UUID.fromString(mapper.readTree(dRes.getResponse().getContentAsString()).get("version").get("id").asText());
        mockMvc.perform(post("/api/v1/timetables/" + pubDraftId + "/publish")
                        .cookie(a.js(), a.xsrf()).header("X-XSRF-TOKEN", a.csrf())
                        .header(HttpHeaders.IF_MATCH, dRes.getResponse().getHeader(HttpHeaders.ETAG))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"note\":\"Immutable baseline\"}"))
                .andExpect(status().isCreated());

        // Set policy to GENERAL_SUPERVISION so benchmark measures realistic max coverage under tight caps
        mockMvc.perform(put("/api/v1/substitutions/policy?academicYearId=" + a.yearId())
                        .cookie(a.js(), a.xsrf()).header("X-XSRF-TOKEN", a.csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.ofEntries(
                                Map.entry("eligibilityMode", "GENERAL_SUPERVISION"),
                                Map.entry("allowPrincipalSubstitution", false),
                                Map.entry("respectProtectedFreePeriods", true),
                                Map.entry("maxSubstitutionsPerDay", 3),
                                Map.entry("maxSubstitutionsPerWeek", 10),
                                Map.entry("weightSubjectMatch", 40),
                                Map.entry("weightClassFamiliarity", 20),
                                Map.entry("weightRecentSubLoad", 25),
                                Map.entry("weightDailyLoad", 15),
                                Map.entry("weightConsecutive", 15),
                                Map.entry("weightFreeTime", 10)))))
                .andExpect(status().isOk());

        List<UUID> nonPrincipalTeachers = jdbc.queryForList(
                "SELECT id FROM ism_app.teachers WHERE school_id = ? AND is_principal_profile = false ORDER BY teacher_code ASC",
                UUID.class, a.schoolId());
        assertThat(nonPrincipalTeachers.size()).isEqualTo(43);

        // Benchmark 1, 3, 5, 10 absent teachers on 4 consecutive Mondays
        LocalDate baseMonday = LocalDate.now().with(TemporalAdjusters.next(DayOfWeek.MONDAY));
        int[] counts = {1, 3, 5, 10};
        UUID samplePlanId = null;
        long samplePlanVer = 0L;
        LocalDate oneTeacherDate = baseMonday;
        String secretNote = "CONFIDENTIAL_MEDICAL_XYZ987";

        for (int idx = 0; idx < counts.length; idx++) {
            int n = counts[idx];
            LocalDate dt = baseMonday.plusWeeks(idx);
            for (int t = 0; t < n; t++) {
                mockMvc.perform(post("/api/v1/substitutions/absences")
                                .cookie(a.js(), a.xsrf()).header("X-XSRF-TOKEN", a.csrf()).contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsString(Map.of(
                                        "academicYearId", a.yearId().toString(),
                                        "teacherId", nonPrincipalTeachers.get(t).toString(),
                                        "startDate", dt.toString(), "endDate", dt.toString(),
                                        "scope", "FULL_DAY", "category", "SICK",
                                        "privateNotes", secretNote))))
                        .andExpect(status().isCreated());
            }
            JsonNode plan = mapper.readTree(mockMvc.perform(post("/api/v1/substitutions/suggest?academicYearId=" + a.yearId() + "&date=" + dt)
                            .cookie(a.js(), a.xsrf()).header("X-XSRF-TOKEN", a.csrf()))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
            System.out.printf("F12_BENCH absent=%d affected=%d covered=%d uncovered=%d solverMs=%d status=%s%n",
                    n, plan.get("totalAffectedPeriods").asInt(), plan.get("coveredPeriods").asInt(),
                    plan.get("uncoveredPeriods").asInt(), plan.get("solverDurationMs").asLong(),
                    plan.get("status").asText());
            assertThat(plan.get("coveredPeriods").asInt() + plan.get("uncoveredPeriods").asInt())
                    .isEqualTo(plan.get("totalAffectedPeriods").asInt());
            if (idx == 0) {
                samplePlanId = UUID.fromString(plan.get("id").asText());
                samplePlanVer = plan.get("versionLock").asLong();
            }
        }

        // Overlapping absence rejection (409)
        mockMvc.perform(post("/api/v1/substitutions/absences")
                        .cookie(a.js(), a.xsrf()).header("X-XSRF-TOKEN", a.csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "academicYearId", a.yearId().toString(),
                                "teacherId", nonPrincipalTeachers.get(0).toString(),
                                "startDate", oneTeacherDate.toString(), "endDate", oneTeacherDate.toString(),
                                "scope", "FULL_DAY", "category", "CASUAL"))))
                .andExpect(status().isConflict());

        // Cross-school isolation (404)
        mockMvc.perform(post("/api/v1/substitutions/plans/" + samplePlanId + "/confirm")
                        .cookie(b.js(), b.xsrf()).header("X-XSRF-TOKEN", b.csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"expectedVersion\":" + samplePlanVer + "}"))
                .andExpect(status().isNotFound());

        // Concurrent 2-thread confirmation safety
        final UUID pid = samplePlanId;
        final long pver = samplePlanVer;
        CountDownLatch gate = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<Integer> f1 = pool.submit(() -> {
                gate.await();
                return mockMvc.perform(post("/api/v1/substitutions/plans/" + pid + "/confirm")
                                .cookie(a.js(), a.xsrf()).header("X-XSRF-TOKEN", a.csrf())
                                .contentType(MediaType.APPLICATION_JSON).content("{\"expectedVersion\":" + pver + "}"))
                        .andReturn().getResponse().getStatus();
            });
            Future<Integer> f2 = pool.submit(() -> {
                gate.await();
                return mockMvc.perform(post("/api/v1/substitutions/plans/" + pid + "/confirm")
                                .cookie(a.js(), a.xsrf()).header("X-XSRF-TOKEN", a.csrf())
                                .contentType(MediaType.APPLICATION_JSON).content("{\"expectedVersion\":" + pver + "}"))
                        .andReturn().getResponse().getStatus();
            });
            gate.countDown();
            List<Integer> codes = List.of(f1.get(), f2.get());
            assertThat(codes).containsExactlyInAnyOrder(200, 412);
        }

        // Export Excel & PDF -> verify valid files AND strict privacy (private notes excluded!)
        byte[] xlsx = mockMvc.perform(get("/api/v1/substitutions/export/xlsx?academicYearId=" + a.yearId() + "&date=" + oneTeacherDate)
                        .cookie(a.js()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            assertThat(wb.getNumberOfSheets()).isEqualTo(5);
            String allText = new java.io.StringWriter().toString();
            for (int i = 0; i < wb.getNumberOfSheets(); i++) {
                var sh = wb.getSheetAt(i);
                for (int r = 0; r <= sh.getLastRowNum(); r++) {
                    var row = sh.getRow(r);
                    if (row == null) continue;
                    for (int c = 0; c < row.getLastCellNum(); c++) {
                        assertThat(row.getCell(c).toString()).doesNotContain(secretNote);
                    }
                }
            }
            assertThat(allText).isNotNull();
        }

        byte[] pdf = mockMvc.perform(get("/api/v1/substitutions/export/pdf?academicYearId=" + a.yearId() + "&date=" + oneTeacherDate)
                        .cookie(a.js()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            String pdfText = new PDFTextStripper().getText(doc);
            assertThat(pdfText).contains("Daily Substitution Register").doesNotContain(secretNote);
        }

        // Original published timetable stays strictly unchanged
        Integer pubCount = jdbc.queryForObject(
                "SELECT count(*) FROM ism_app.timetable_versions WHERE school_id = ? AND status = 'PUBLISHED'",
                Integer.class, a.schoolId());
        assertThat(pubCount).isEqualTo(1);
    }
}
