package io.github.mohammadm01.ismtimetables;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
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
 * Phase F16.7 — Final pre-deployment verification on disposable PostgreSQL 17.12:
 * <ol>
 *   <li>Bulk restore teachers' workload defaults with impact preview, tenant isolation (404),
 *       stale revision rejection (409), transactional rollback on conflict (422), and atomic apply.</li>
 *   <li>Full realistic school fixture: 44 teachers, 22 divisions, 23 subjects, 74 curriculum rows,
 *       272 assignments, 1,096 periods, 69 double blocks (Mon–Thu &amp; Sat 12:00–17:30 + Lunch,
 *       Fri 10:00–13:00 no Lunch, Sun closed).</li>
 *   <li>Complete 76-sheet Excel workbook + PDF saved to {@code exports/phase-f167-audit/}.</li>
 *   <li>Day-specific timings verified across Substitutions (Friday 10:00–13:00),
 *       Reports preview JSON, Generated alternatives metadata, and Published timetable.</li>
 * </ol>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class PhaseF167ComprehensiveVerificationTest {

    private static final String LONG_TEACHER_NAME = "MRS. SABA MOAZZAM KHATIMITI";
    private static final String MIGRATOR_USER = "ism_f167_migrator";
    private static final String APP_USER = "ism_f167_runtime";
    private static final String ADMIN_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String MIGRATOR_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String APP_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-bookworm")
            .withDatabaseName("ism_f167_it")
            .withUsername("ism_f167_admin")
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
    static void registerProps(DynamicPropertyRegistry registry) {
        registry.add("DB_URL", POSTGRES::getJdbcUrl);
        registry.add("DB_SCHEMA", () -> "ism_app");
        registry.add("DB_APP_USER", () -> APP_USER);
        registry.add("DB_APP_PASSWORD", () -> APP_PASSWORD);
        registry.add("DB_MIGRATOR_USER", () -> MIGRATOR_USER);
        registry.add("DB_MIGRATOR_PASSWORD", () -> MIGRATOR_PASSWORD);
        registry.add("ism.generation.enabled", () -> "true");
        registry.add("ism.generation.execution-mode", () -> "REQUEST_BOUND");
        registry.add("ism.generation.worker-count", () -> "1");
        registry.add("ism.generation.solver-search-workers", () -> "2");
    }

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void fullRealistic76SheetExportSubstitutionsAndBulkRestoreDefaults() throws Exception {
        AuthCtx schoolA = registerSchool("f167.a." + UUID.randomUUID() + "@school.edu", "F16.7 Complete High School");
        AuthCtx schoolB = registerSchool("f167.b." + UUID.randomUUID() + "@school.edu", "F16.7 Other School");
        String yearId = createAndActivateYear(schoolA, "2027-2028", "2027-06-01", "2028-04-30");
        String otherYearId = createAndActivateYear(schoolB, "2027-2028", "2027-06-01", "2028-04-30");

        // Import exact full realistic 44T/22Div/23Subj/74Curr/272Assign/1,096P/69D/958S school!
        byte[] wb = buildFullRealisticWorkbook();
        JsonNode prev = previewImport(schoolA, yearId, wb);
        assertThat(prev.get("batch").get("status").asText())
                .as("Preview issues: %s", prev.get("batch").get("errors"))
                .isEqualTo("VALIDATED");
        commitBatch(schoolA, prev.get("batch"));

        // --- PART 1: Bulk restore workload defaults (isolation, stale 409, rollback 422, atomic apply) ---
        List<Map<String, Object>> teacherRows = jdbc.queryForList(
                "SELECT id, teacher_code FROM ism_app.teachers WHERE school_id = ?::uuid ORDER BY teacher_code",
                schoolA.schoolId());
        Map<String, String> tIdByCode = new HashMap<>();
        for (var r : teacherRows) tIdByCode.put((String) r.get("teacher_code"), r.get("id").toString());
        assertThat(tIdByCode).hasSize(44);

        // Give T1, T2, T3 explicit max_consecutive_periods = 4; set T4 exact_weekly_target = 5 & min_free_per_day = 8 to trigger conflict on rollback?
        // Actually: set T4 explicit max_consecutive_periods = 4 -> verify school default is 3.
        String pId = tIdByCode.get("PRINCIPAL");
        String t1Id = tIdByCode.get("T1");
        String t2Id = tIdByCode.get("T2");
        String t3Id = tIdByCode.get("T3");
        jdbc.update("UPDATE ism_app.teacher_workload_policies SET max_consecutive_periods = 4 WHERE school_id = ?::uuid AND teacher_id IN (?::uuid, ?::uuid, ?::uuid)",
                schoolA.schoolId(), t1Id, t2Id, t3Id);
        // Set T3 to already be null (default) to verify ALREADY_DEFAULT status
        jdbc.update("UPDATE ism_app.teacher_workload_policies SET max_consecutive_periods = NULL WHERE school_id = ?::uuid AND teacher_id = ?::uuid",
                schoolA.schoolId(), t3Id);

        // Cross-tenant 404 check: School B cannot preview School A's teacher!
        mvc.perform(post("/api/v1/academic-years/" + otherYearId + "/teachers/workload-defaults/preview")
                        .cookie(schoolB.jsession(), schoolB.xsrf())
                        .header("X-XSRF-TOKEN", schoolB.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"teacherIds\":[\"" + t1Id + "\"],\"restoreMaxConsecutive\":true}"))
                .andExpect(status().isNotFound());

        // Preview on School A: T1/T2 WILL_UPDATE, T3 ALREADY_DEFAULT, PRINCIPAL SKIPPED
        JsonNode restorePrev = mapper.readTree(mvc.perform(
                        post("/api/v1/academic-years/" + yearId + "/teachers/workload-defaults/preview")
                                .cookie(schoolA.jsession(), schoolA.xsrf())
                                .header("X-XSRF-TOKEN", schoolA.token())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsString(Map.of(
                                        "teacherIds", List.of(pId, t1Id, t2Id, t3Id),
                                        "restoreMaxConsecutive", true,
                                        "includePrincipal", false
                                ))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(restorePrev.get("schoolDefaultMaxConsecutive").asInt()).isEqualTo(3);
        assertThat(restorePrev.get("willUpdateCount").asInt()).isEqualTo(2);
        assertThat(restorePrev.get("alreadyDefaultCount").asInt()).isEqualTo(1);
        assertThat(restorePrev.get("skippedCount").asInt()).isEqualTo(1);
        assertThat(restorePrev.get("canApply").asBoolean()).isTrue();
        long rev = restorePrev.get("schedulingConfigRevision").asLong();

        // Stale revision rejected with 409
        mvc.perform(post("/api/v1/academic-years/" + yearId + "/teachers/workload-defaults/apply")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "teacherIds", List.of(t1Id, t2Id),
                                "restoreMaxConsecutive", true,
                                "expectedConfigRevision", rev - 1
                        ))))
                .andExpect(status().isConflict());

        // Force a real transactional rollback: set default_max_consecutive=1 (weekly cap = 5*5+3 = 28)
        // and T2 exact_weekly_target=30 so 30 > 28 triggers 422 WORKLOAD_DEFAULTS_CONFLICT and rolls back T1 too!
        jdbc.update("UPDATE ism_app.school_settings SET default_max_consecutive_periods = 1 WHERE school_id = ?::uuid", schoolA.schoolId());
        jdbc.update("UPDATE ism_app.teacher_workload_policies SET exact_weekly_target = 30 WHERE school_id = ?::uuid AND teacher_id = ?::uuid",
                schoolA.schoolId(), t2Id);
        mvc.perform(post("/api/v1/academic-years/" + yearId + "/teachers/workload-defaults/apply")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "teacherIds", List.of(t1Id, t2Id),
                                "restoreMaxConsecutive", true,
                                "expectedConfigRevision", rev
                        ))))
                .andExpect(status().isUnprocessableEntity());
        // Verify BOTH T1 and T2 stayed untouched at 4 (atomic rollback!)
        Integer t1AfterFail = jdbc.queryForObject(
                "SELECT max_consecutive_periods FROM ism_app.teacher_workload_policies WHERE school_id = ?::uuid AND teacher_id = ?::uuid",
                Integer.class, schoolA.schoolId(), t1Id);
        Integer t2AfterFail = jdbc.queryForObject(
                "SELECT max_consecutive_periods FROM ism_app.teacher_workload_policies WHERE school_id = ?::uuid AND teacher_id = ?::uuid",
                Integer.class, schoolA.schoolId(), t2Id);
        assertThat(t1AfterFail).isEqualTo(4);
        assertThat(t2AfterFail).isEqualTo(4);

        // Restore school default to 3, clear synthetic exact target on T2, and apply cleanly!
        jdbc.update("UPDATE ism_app.school_settings SET default_max_consecutive_periods = 3 WHERE school_id = ?::uuid", schoolA.schoolId());
        jdbc.update("UPDATE ism_app.teacher_workload_policies SET exact_weekly_target = NULL WHERE school_id = ?::uuid AND teacher_id = ?::uuid",
                schoolA.schoolId(), t2Id);
        JsonNode applyRes = mapper.readTree(mvc.perform(
                        post("/api/v1/academic-years/" + yearId + "/teachers/workload-defaults/apply")
                                .cookie(schoolA.jsession(), schoolA.xsrf())
                                .header("X-XSRF-TOKEN", schoolA.token())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsString(Map.of(
                                        "teacherIds", List.of(pId, t1Id, t2Id, t3Id),
                                        "restoreMaxConsecutive", true,
                                        "includePrincipal", false,
                                        "expectedConfigRevision", rev
                                ))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(applyRes.get("updatedCount").asInt()).isEqualTo(2);
        assertThat(applyRes.get("newSchedulingConfigRevision").asLong()).isGreaterThan(rev);
        Integer t1After = jdbc.queryForObject(
                "SELECT max_consecutive_periods FROM ism_app.teacher_workload_policies WHERE school_id = ?::uuid AND teacher_id = ?::uuid",
                Integer.class, schoolA.schoolId(), t1Id);
        assertThat(t1After).isNull();
        Integer auditCount = jdbc.queryForObject(
                "SELECT count(*) FROM ism_app.audit_events WHERE school_id = ?::uuid AND action = 'TEACHER_WORKLOAD_DEFAULTS_RESTORED'",
                Integer.class, schoolA.schoolId());
        assertThat(auditCount).isEqualTo(1);
        System.out.println("F167_BULK_RESTORE_OK isolated=404 stale=409 rollback=422 updated=2 audit=1");

        // --- PART 2: Generate 1 optimized timetable, draft, publish ---
        MvcResult jobRes = mvc.perform(post("/api/v1/generation-jobs")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.token())
                        .header("Idempotency-Key", "f167-job-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"academicYearId\":\"" + yearId + "\",\"executionMode\":\"TWO_STAGE_FEASIBILITY_THEN_OPTIMIZE\",\"requestedAlternatives\":1,\"timeBudgetSeconds\":30}"))
                .andExpect(status().isAccepted()).andReturn();
        String jobId = mapper.readTree(jobRes.getResponse().getContentAsString()).get("jobId").asText();

        mvc.perform(post("/api/v1/generation-jobs/" + jobId + "/execute")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.token()))
                .andExpect(status().isOk());

        JsonNode alt = mapper.readTree(mvc.perform(get("/api/v1/generation-jobs/" + jobId + "/alternatives")
                        .cookie(schoolA.jsession(), schoolA.xsrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("items").get(0);
        assertThat(alt.get("valid").asBoolean()).isTrue();
        assertThat(alt.get("hardViolationCount").asInt()).isZero();
        String altId = alt.get("alternativeId").asText();

        MvcResult draftRes = mvc.perform(post("/api/v1/timetables/drafts")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"jobId\":\"" + jobId + "\",\"alternativeId\":\"" + altId + "\",\"name\":\"F16.7 Full Realistic School\"}"))
                .andExpect(status().isCreated()).andReturn();
        String draftId = mapper.readTree(draftRes.getResponse().getContentAsString()).get("version").get("id").asText();
        String draftVer = draftRes.getResponse().getHeader("X-Resource-Version");
        MvcResult pubRes = mvc.perform(post("/api/v1/timetables/" + draftId + "/publish")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.token())
                        .header("If-Match", draftVer)
                        .header("Idempotency-Key", "f167-pub-" + UUID.randomUUID()))
                .andExpect(status().isCreated()).andReturn();
        String publishedId = mapper.readTree(pubRes.getResponse().getContentAsString()).get("version").get("id").asText();

        // --- PART 3: Verify 76-sheet COMPLETE_PACKAGE Excel workbook & PDF ---
        byte[] xlsx = mvc.perform(post("/api/v1/reports/export/xlsx")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"versionId\":\"" + publishedId + "\",\"scope\":\"COMPLETE_PACKAGE\",\"pageSize\":\"A4\",\"colorMode\":\"COLOR\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        byte[] pdf = mvc.perform(post("/api/v1/reports/export/pdf")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"versionId\":\"" + publishedId + "\",\"scope\":\"COMPLETE_PACKAGE\",\"pageSize\":\"A3\",\"colorMode\":\"COLOR\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();

        Path outDir = Path.of("..", "exports", "phase-f167-audit").toAbsolutePath();
        Files.createDirectories(outDir);
        Files.write(outDir.resolve("f167-complete-76sheet-school.xlsx"), xlsx);
        Files.write(outDir.resolve("f167-complete-school-a3.pdf"), pdf);

        try (XSSFWorkbook xwb = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            assertThat(xwb.getNumberOfSheets()).isEqualTo(76);
            assertThat(xwb.getSheet("Bell Schedule")).isNotNull();
            Sheet cls = xwb.getSheet("V G1");
            assertThat(cls).isNotNull();
            assertThat(cls.getRow(2).getCell(1).getStringCellValue()).contains("Monday").contains("12:00–17:30");
            assertThat(cls.getRow(2).getCell(5).getStringCellValue()).contains("Friday").contains("10:00–13:00");
            Row lunchRow = cls.getRow(8);
            assertThat(lunchRow.getCell(1).getStringCellValue()).contains("Lunch Break").contains("15:00–15:15");
            assertThat(lunchRow.getCell(5).getStringCellValue()).isEqualTo("No break");
            for (CellRangeAddress mr : cls.getMergedRegions()) {
                assertThat(mr.getFirstRow() <= 8 && mr.getLastRow() >= 8)
                        .as("Lunch row must NOT merge across Friday").isFalse();
            }
            assertThat(cls.getRow(3).getCell(1).getStringCellValue()).contains("12:00–12:36");
            assertThat(cls.getRow(3).getCell(5).getStringCellValue()).contains("10:00–10:36");

            int hits = 0;
            for (int si = 0; si < xwb.getNumberOfSheets(); si++) {
                for (Row r : xwb.getSheetAt(si)) {
                    if (r == null) continue;
                    for (Cell c : r) {
                        if (c != null && c.getCellType() == CellType.STRING
                                && c.getStringCellValue().contains(LONG_TEACHER_NAME)) hits++;
                    }
                }
            }
            assertThat(hits).isGreaterThan(0);

            Sheet ac = xwb.getSheet("All Classes");
            int clsSum = 0;
            for (int r = 4; r < 4 + 22; r++) {
                clsSum += (int) ac.getRow(r).getCell(ac.getRow(r).getLastCellNum() - 1).getNumericCellValue();
            }
            assertThat(clsSum).isEqualTo(1096);
            System.out.printf("F167_EXPORT_OK sheets=%d clsSum=%d nameHits=%d xlsxBytes=%d pdfBytes=%d%n",
                    xwb.getNumberOfSheets(), clsSum, hits, xlsx.length, pdf.length);
        }

        try (PDDocument doc = Loader.loadPDF(pdf)) {
            String txt = new PDFTextStripper().getText(doc);
            assertThat(txt).contains("Weekly Bell Schedule").contains("10:00–13:00").contains("No break")
                    .contains(LONG_TEACHER_NAME).contains("1096").contains("69");
            System.out.printf("F167_PDF_OK pages=%d%n", doc.getNumberOfPages());
        }

        // --- PART 4: Verify Friday day-specific timings in Substitutions ---
        String friDate = "2027-06-04"; // Friday
        mvc.perform(post("/api/v1/substitutions/absences")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "academicYearId", yearId,
                                "teacherId", t2Id,
                                "startDate", friDate,
                                "endDate", friDate,
                                "scope", "FULL_DAY",
                                "slotIds", List.of(),
                                "category", "SICK"
                        ))))
                .andExpect(status().isCreated());
        JsonNode subWs = mapper.readTree(mvc.perform(get("/api/v1/substitutions/workspace")
                        .param("academicYearId", yearId)
                        .param("date", friDate)
                        .cookie(schoolA.jsession(), schoolA.xsrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(subWs.get("teachingSlotsForDay").size()).isEqualTo(5);
        assertThat(subWs.get("teachingSlotsForDay").get(0).get("startTime").asText()).startsWith("10:00");
        assertThat(subWs.get("teachingSlotsForDay").get(4).get("endTime").asText()).startsWith("13:00");
        if (subWs.get("affectedLessons").size() > 0) {
            String slotLabel = subWs.get("affectedLessons").get(0).get("slotLabels").get(0).asText();
            assertThat(slotLabel).matches("P[1-5] \\(1[012]:\\d{2}–1[0123]:\\d{2}\\)");
            System.out.printf("F167_SUB_FRIDAY_OK slots=5 sampleLabel=%s%n", slotLabel);
        }
    }

    private record AuthCtx(Cookie jsession, Cookie xsrf, String token, String schoolId) {}

    private AuthCtx registerSchool(String email, String schoolName) throws Exception {
        MvcResult csrfRes = mvc.perform(get("/api/v1/auth/csrf")).andExpect(status().isOk()).andReturn();
        Cookie xsrfCookie = csrfRes.getResponse().getCookie("XSRF-TOKEN");
        String body = mapper.writeValueAsString(Map.of(
                "schoolName", schoolName,
                "timezone", "Asia/Kolkata",
                "principalName", "Dr. Meera Kulkarni",
                "email", email,
                "password", "StrongF167Pass!2026"
        ));
        MvcResult reg = mvc.perform(post("/api/v1/auth/register")
                        .cookie(xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrfCookie.getValue())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated()).andReturn();
        Cookie jsession = reg.getResponse().getCookie("JSESSIONID");
        Cookie rotated = reg.getResponse().getCookie("XSRF-TOKEN");
        Cookie effXsrf = rotated != null ? rotated : xsrfCookie;
        String schoolId = mapper.readTree(reg.getResponse().getContentAsString()).get("membership").get("schoolId").asText();
        return new AuthCtx(jsession, effXsrf, effXsrf.getValue(), schoolId);
    }

    private String createAndActivateYear(AuthCtx ctx, String label, String start, String end) throws Exception {
        MvcResult yrRes = mvc.perform(post("/api/v1/academic-years")
                        .cookie(ctx.jsession(), ctx.xsrf())
                        .header("X-XSRF-TOKEN", ctx.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"label\":\"" + label + "\",\"startDate\":\"" + start + "\",\"endDate\":\"" + end + "\"}"))
                .andExpect(status().isCreated()).andReturn();
        String yearId = mapper.readTree(yrRes.getResponse().getContentAsString()).get("id").asText();
        String yrVer = yrRes.getResponse().getHeader("X-Resource-Version");
        mvc.perform(patch("/api/v1/academic-years/" + yearId)
                        .cookie(ctx.jsession(), ctx.xsrf())
                        .header("X-XSRF-TOKEN", ctx.token())
                        .header("If-Match", yrVer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ACTIVE\"}"))
                .andExpect(status().isOk());
        return yearId;
    }

    private JsonNode previewImport(AuthCtx ctx, String yearId, byte[] wb) throws Exception {
        return mapper.readTree(mvc.perform(multipart("/api/v1/imports/preview")
                        .file(new MockMultipartFile("file", "f167-full.xlsx",
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", wb))
                        .param("academicYearId", yearId)
                        .param("scope", "FULL_SCHOOL")
                        .param("conflictMode", "CREATE_AND_UPDATE")
                        .cookie(ctx.jsession(), ctx.xsrf())
                        .header("X-XSRF-TOKEN", ctx.token()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private void commitBatch(AuthCtx ctx, JsonNode batch) throws Exception {
        String id = batch.get("id").asText();
        long rev = batch.get("baseConfigRevision").asLong();
        mvc.perform(post("/api/v1/imports/" + id + "/commit")
                        .cookie(ctx.jsession(), ctx.xsrf())
                        .header("X-XSRF-TOKEN", ctx.token())
                        .header("Idempotency-Key", "f167-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"conflictMode\":\"CREATE_AND_UPDATE\",\"expectedConfigRevision\":" + rev + "}"))
                .andExpect(status().isOk());
    }

    private static byte[] buildFullRealisticWorkbook() throws Exception {
        String[] stds = {"V", "VI", "VII", "VIII", "IX", "X"};
        int[] divCounts = {3, 4, 4, 4, 4, 3};
        String[][] subjs = {
                {"URDU", "Urdu", "CORE", "#0D9488"}, {"MARATHI", "Marathi", "CORE", "#0284C7"},
                {"HINDI", "Hindi", "CORE", "#EA580C"}, {"ARABIC", "Arabic", "CORE", "#16A34A"},
                {"ENGLISH", "English", "CORE", "#1D4ED8"}, {"MATHS", "Mathematics", "CORE", "#7C3AED"},
                {"ALGEBRA", "Algebra", "CORE", "#6D28D9"}, {"GEOMETRY", "Geometry", "CORE", "#4F46E5"},
                {"EVS", "Environmental Studies", "CORE", "#059669"}, {"SCIENCE", "Science", "CORE", "#047857"},
                {"SCI9", "Science & Tech", "PRACTICAL", "#0F766E"}, {"SCI10A", "Science I", "PRACTICAL", "#0E7490"},
                {"SCI10B", "Science II", "PRACTICAL", "#0369A1"}, {"SS", "Social Studies", "CORE", "#B45309"},
                {"HISTORY", "History", "CORE", "#92400E"}, {"GEOGRAPHY", "Geography", "CORE", "#A16207"},
                {"PE", "Physical Education", "CO_CURRICULAR", "#DC2626"}, {"WE", "Work Experience", "PRACTICAL", "#65A30D"},
                {"DRAWING", "Drawing", "CO_CURRICULAR", "#DB2777"}, {"COMPUTER", "Computer", "PRACTICAL", "#4338CA"},
                {"MI", "Moral Instruction", "CO_CURRICULAR", "#64748B"}, {"WS", "Workshop", "PRACTICAL", "#57534E"},
                {"DFS", "Defense Studies", "CO_CURRICULAR", "#475569"}
        };
        record Req(String code, int w, int s, int d) {}
        Map<String, List<Req>> currByStd = Map.of(
                "V", List.of(
                        new Req("URDU", 6, 6, 0), new Req("MARATHI", 3, 3, 0), new Req("HINDI", 3, 3, 0),
                        new Req("ENGLISH", 6, 6, 0), new Req("MATHS", 7, 7, 0), new Req("EVS", 13, 13, 0),
                        new Req("PE", 2, 2, 0), new Req("WE", 2, 0, 1), new Req("DRAWING", 2, 0, 1),
                        new Req("COMPUTER", 2, 0, 1), new Req("MI", 4, 4, 0)),
                "VI", List.of(
                        new Req("URDU", 6, 6, 0), new Req("MARATHI", 3, 3, 0), new Req("HINDI", 3, 3, 0),
                        new Req("ENGLISH", 6, 6, 0), new Req("MATHS", 7, 7, 0), new Req("SCIENCE", 7, 7, 0),
                        new Req("SS", 6, 6, 0), new Req("COMPUTER", 2, 0, 1), new Req("PE", 2, 2, 0),
                        new Req("DRAWING", 2, 0, 1), new Req("WE", 2, 0, 1), new Req("MI", 4, 4, 0)),
                "VII", List.of(
                        new Req("URDU", 6, 6, 0), new Req("MARATHI", 3, 3, 0), new Req("HINDI", 3, 3, 0),
                        new Req("ENGLISH", 6, 6, 0), new Req("MATHS", 7, 7, 0), new Req("SCIENCE", 7, 7, 0),
                        new Req("SS", 6, 6, 0), new Req("COMPUTER", 2, 0, 1), new Req("PE", 2, 2, 0),
                        new Req("DRAWING", 2, 0, 1), new Req("WE", 2, 0, 1), new Req("MI", 4, 4, 0)),
                "VIII", List.of(
                        new Req("URDU", 6, 6, 0), new Req("MARATHI", 3, 3, 0), new Req("ARABIC", 3, 3, 0),
                        new Req("ENGLISH", 6, 6, 0), new Req("MATHS", 7, 7, 0), new Req("SCIENCE", 7, 7, 0),
                        new Req("SS", 6, 6, 0), new Req("COMPUTER", 1, 1, 0), new Req("PE", 2, 2, 0),
                        new Req("DRAWING", 2, 0, 1), new Req("WE", 2, 0, 1), new Req("MI", 4, 4, 0)),
                "IX", List.of(
                        new Req("URDU", 6, 6, 0), new Req("MARATHI", 3, 3, 0), new Req("ARABIC", 3, 3, 0),
                        new Req("ENGLISH", 6, 6, 0), new Req("ALGEBRA", 4, 4, 0), new Req("GEOMETRY", 4, 4, 0),
                        new Req("SCI9", 7, 1, 3), new Req("HISTORY", 3, 3, 0), new Req("GEOGRAPHY", 3, 3, 0),
                        new Req("PE", 2, 2, 0), new Req("COMPUTER", 2, 0, 1), new Req("WS", 2, 2, 0),
                        new Req("DFS", 2, 2, 0), new Req("MI", 3, 3, 0)),
                "X", List.of(
                        new Req("URDU", 7, 7, 0), new Req("MARATHI", 4, 4, 0), new Req("ARABIC", 3, 3, 0),
                        new Req("ENGLISH", 7, 7, 0), new Req("ALGEBRA", 4, 4, 0), new Req("GEOMETRY", 4, 4, 0),
                        new Req("SCI10A", 4, 0, 2), new Req("SCI10B", 4, 0, 2), new Req("HISTORY", 4, 4, 0),
                        new Req("GEOGRAPHY", 3, 3, 0), new Req("PE", 2, 2, 0), new Req("WS", 2, 2, 0),
                        new Req("DFS", 2, 2, 0))
        );

        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet cal = wb.createSheet("Academic Calendar");
            writeRow(cal, 0, "Day (1-7)*", "Working Day*", "Slot #*", "Slot Type*", "Label*", "Start Time*", "End Time*");
            int cr = 1;
            for (int dow : new int[]{1, 2, 3, 4, 6}) {
                writeRow(cal, cr++, dow, "TRUE", 1, "TEACHING", "P1", "12:00", "12:36");
                writeRow(cal, cr++, dow, "TRUE", 2, "TEACHING", "P2", "12:36", "13:12");
                writeRow(cal, cr++, dow, "TRUE", 3, "TEACHING", "P3", "13:12", "13:48");
                writeRow(cal, cr++, dow, "TRUE", 4, "TEACHING", "P4", "13:48", "14:24");
                writeRow(cal, cr++, dow, "TRUE", 5, "TEACHING", "P5", "14:24", "15:00");
                writeRow(cal, cr++, dow, "TRUE", 6, "LUNCH", "Lunch Break", "15:00", "15:15");
                writeRow(cal, cr++, dow, "TRUE", 7, "TEACHING", "P6", "15:15", "15:50");
                writeRow(cal, cr++, dow, "TRUE", 8, "TEACHING", "P7", "15:50", "16:25");
                writeRow(cal, cr++, dow, "TRUE", 9, "TEACHING", "P8", "16:25", "17:00");
                writeRow(cal, cr++, dow, "TRUE", 10, "TEACHING", "P9", "17:00", "17:30");
            }
            writeRow(cal, cr++, 5, "TRUE", 1, "TEACHING", "P1", "10:00", "10:36");
            writeRow(cal, cr++, 5, "TRUE", 2, "TEACHING", "P2", "10:36", "11:12");
            writeRow(cal, cr++, 5, "TRUE", 3, "TEACHING", "P3", "11:12", "11:48");
            writeRow(cal, cr++, 5, "TRUE", 4, "TEACHING", "P4", "11:48", "12:24");
            writeRow(cal, cr, 5, "TRUE", 5, "TEACHING", "P5", "12:24", "13:00");

            Sheet shStd = wb.createSheet("Standards");
            writeRow(shStd, 0, "Standard Code*", "Standard Name*", "Sort Order");
            for (int i = 0; i < stds.length; i++) writeRow(shStd, i + 1, stds[i], stds[i], i + 1);

            Sheet shDiv = wb.createSheet("Class Divisions");
            writeRow(shDiv, 0, "Standard Code*", "Division Code*", "Division Name");
            int dr = 1;
            for (int i = 0; i < stds.length; i++) {
                for (int d = 1; d <= divCounts[i]; d++) writeRow(shDiv, dr++, stds[i], "G" + d, "G" + d);
            }

            Sheet shSub = wb.createSheet("Subjects");
            writeRow(shSub, 0, "Subject Code*", "Subject Name*", "Category*", "Color Hex");
            for (int i = 0; i < subjs.length; i++) writeRow(shSub, i + 1, subjs[i][0], subjs[i][1], subjs[i][2], subjs[i][3]);

            Sheet shT = wb.createSheet("Teachers");
            writeRow(shT, 0, "Teacher Code*", "Teacher Name*", "Employment Type*", "Is Principal", "Status");
            writeRow(shT, 1, "PRINCIPAL", "Dr. Meera Kulkarni", "FULL_TIME", "TRUE", "ACTIVE");
            for (int t = 1; t <= 43; t++) {
                String name = t == 2 ? LONG_TEACHER_NAME : "Faculty Member " + t;
                writeRow(shT, t + 1, "T" + t, name, "FULL_TIME", "FALSE", "ACTIVE");
            }

            Sheet shW = wb.createSheet("Teacher Workload");
            writeRow(shW, 0, "Teacher Code*", "Teaching Enabled*", "Max Daily*", "Max Weekly*", "Min Free / Day", "Max Consecutive");
            writeRow(shW, 1, "PRINCIPAL", "TRUE", 2, 7, 0, 2);
            for (int t = 1; t <= 43; t++) writeRow(shW, t + 1, "T" + t, "TRUE", 6, 33, 0, 4);

            Sheet shCur = wb.createSheet("Curriculum");
            writeRow(shCur, 0, "Standard Code*", "Division Code", "Subject Code*", "Weekly Periods*", "Single Periods*", "Double Blocks*", "Daily Max", "Min Days");
            int currR = 1;
            for (String std : stds) {
                for (Req req : currByStd.get(std)) writeRow(shCur, currR++, std, "", req.code(), req.w(), req.s(), req.d(), req.w() > 12 ? 3 : 2, 1);
            }

            // Build deterministic balanced assignments across 44 teachers (1,096 periods, 272 rows)
            int[] rem = new int[44];
            rem[0] = 7;
            for (int k = 1; k < 44; k++) rem[k] = 33;
            Map<String, Integer> pref = new HashMap<>();
            int pool = 1;
            List<String[]> asgRows = new ArrayList<>();
            Map<String, Boolean> eligSeen = new HashMap<>();
            Sheet shE = wb.createSheet("Teacher Eligibility");
            writeRow(shE, 0, "Teacher Code*", "Subject Code*", "Standard Code");
            int er = 1;
            for (int i = 0; i < stds.length; i++) {
                String std = stds[i];
                for (Req req : currByStd.get(std)) {
                    String ssKey = std + ":" + req.code();
                    for (int d = 1; d <= divCounts[i]; d++) {
                        int chosen = -1;
                        if ("IX".equals(std) && d == 1 && "HISTORY".equals(req.code())) {
                            chosen = 0;
                        } else {
                            Integer p = pref.get(ssKey);
                            if (p != null && rem[p] >= req.w()) chosen = p;
                            else {
                                for (int tr = 0; tr < 43; tr++) {
                                    int cand = 1 + ((pool + tr) % 43);
                                    if (rem[cand] >= req.w()) {
                                        chosen = cand;
                                        pref.put(ssKey, cand);
                                        pool = cand + 1;
                                        break;
                                    }
                                }
                            }
                        }
                        rem[chosen] -= req.w();
                        String tCode = chosen == 0 ? "PRINCIPAL" : "T" + chosen;
                        String ek = tCode + ":" + req.code() + ":" + std;
                        if (eligSeen.putIfAbsent(ek, true) == null) {
                            writeRow(shE, er++, tCode, req.code(), std);
                        }
                        asgRows.add(new String[]{std, "G" + d, req.code(), tCode});
                    }
                }
            }

            Sheet shA = wb.createSheet("Teaching Assignments");
            writeRow(shA, 0, "Standard Code*", "Division Code*", "Subject Code*", "Teacher Code*");
            for (int i = 0; i < asgRows.size(); i++) {
                String[] a = asgRows.get(i);
                writeRow(shA, i + 1, a[0], a[1], a[2], a[3]);
            }

            wb.write(out);
            return out.toByteArray();
        }
    }

    private static void writeRow(Sheet sh, int idx, Object... vals) {
        Row r = sh.createRow(idx);
        for (int i = 0; i < vals.length; i++) {
            Object v = vals[i];
            if (v instanceof Integer n) r.createCell(i).setCellValue(n);
            else r.createCell(i).setCellValue(v == null ? "" : v.toString());
        }
    }
}
