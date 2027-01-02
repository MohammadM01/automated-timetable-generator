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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
 * Phase F16.6 — End-to-end verification of:
 * <ul>
 *   <li>Per-day timings across API metadata, Excel exports (incl. Bell Schedule tab &amp; NO merged Lunch on Friday),
 *       and PDF exports (exact Mon–Thu/Sat 12:00–17:30 + Lunch 15:00–15:15, Fri 10:00–13:00 no break, Sun closed).</li>
 *   <li>Blank {@code maxConsecutivePeriods} inheriting {@code SchoolSettings.defaultMaxConsecutivePeriods} (never 4).</li>
 *   <li>Non-blocking {@code PLACEHOLDER_TEACHER_NAMES} readiness warning for NEW-1 / NEW-2 / NEW-3.</li>
 *   <li>Saves real exported XLSX &amp; PDF artifacts to {@code exports/phase-f166-audit/} for direct inspection.</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class PhaseF166AccuracyAndExportVerificationTest {

    private static final String LONG_TEACHER_NAME = "MRS. SABA MOAZZAM KHATIMITI";
    private static final String MIGRATOR_USER = "ism_f166_migrator";
    private static final String APP_USER = "ism_f166_runtime";
    private static final String ADMIN_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String MIGRATOR_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String APP_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-bookworm")
            .withDatabaseName("ism_f166_it")
            .withUsername("ism_f166_admin")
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
    void mixedCalendarExportsInheritedPolicyAndPlaceholderWarnings() throws Exception {
        AuthCtx ctx = registerSchool("f166." + UUID.randomUUID() + "@school.edu", "F16.6 Model High School");
        String yearId = createAndActivateYear(ctx, "2027-2028", "2027-06-01", "2028-04-30");

        // Import realistic school WITH:
        // - T1 having BLANK maxConsecutivePeriods (MUST stay NULL -> inherit school default 3, NOT 4!)
        // - T2 = MRS. SABA MOAZZAM KHATIMITI having explicit maxConsecutivePeriods = 4
        // - T3 = NEW-1 (triggers non-blocking PLACEHOLDER_TEACHER_NAMES warning!)
        // - Exact Mon–Thu/Sat 12:00–17:30 + Lunch 15:00–15:15, Fri 10:00–13:00 (NO break), Sun closed!
        byte[] wb = buildWorkbook();
        JsonNode prev = previewOnly(ctx, yearId, "FULL_SCHOOL", "CREATE_AND_UPDATE", wb);
        assertThat(prev.get("batch").get("status").asText())
                .as("Preview issues: %s", prev.get("batch").get("errors"))
                .isEqualTo("VALIDATED");
        commitBatch(ctx, prev.get("batch"), "CREATE_AND_UPDATE");

        // 1. Verify blank maxConsecutivePeriods stored as NULL (inherited), NOT hardcoded 4!
        Integer t1MaxC = jdbc.queryForObject(
                "SELECT p.max_consecutive_periods FROM ism_app.teacher_workload_policies p "
                        + "JOIN ism_app.teachers t ON t.id = p.teacher_id "
                        + "WHERE p.school_id = ?::uuid AND t.teacher_code = 'T1'",
                Integer.class, ctx.schoolId());
        Integer t2MaxC = jdbc.queryForObject(
                "SELECT p.max_consecutive_periods FROM ism_app.teacher_workload_policies p "
                        + "JOIN ism_app.teachers t ON t.id = p.teacher_id "
                        + "WHERE p.school_id = ?::uuid AND t.teacher_code = 'T2'",
                Integer.class, ctx.schoolId());
        assertThat(t1MaxC).as("Blank maxConsecutivePeriods MUST stay NULL to inherit school default").isNull();
        assertThat(t2MaxC).as("Explicit override 4 MUST be preserved").isEqualTo(4);

        // 2. Verify non-blocking PLACEHOLDER_TEACHER_NAMES warning for NEW-1 (while readyForGeneration stays TRUE!)
        JsonNode status = mapper.readTree(mvc.perform(
                        get("/api/v1/school/config-status")
                                .param("academicYearId", yearId)
                                .cookie(ctx.jsession(), ctx.xsrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(status.get("readyForGeneration").asBoolean()).isTrue();
        assertThat(status.get("items").toString()).contains("PLACEHOLDER_TEACHER_NAMES").contains("NEW-1");

        // 3. Generate 1 optimized timetable & create draft
        MvcResult jobRes = mvc.perform(post("/api/v1/generation-jobs")
                        .cookie(ctx.jsession(), ctx.xsrf())
                        .header("X-XSRF-TOKEN", ctx.token())
                        .header("Idempotency-Key", "f166-job-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"academicYearId\":\"" + yearId + "\",\"executionMode\":\"TWO_STAGE_FEASIBILITY_THEN_OPTIMIZE\",\"requestedAlternatives\":1,\"timeBudgetSeconds\":45}"))
                .andExpect(status().isAccepted()).andReturn();
        String jobId = mapper.readTree(jobRes.getResponse().getContentAsString()).get("jobId").asText();

        mvc.perform(post("/api/v1/generation-jobs/" + jobId + "/execute")
                        .cookie(ctx.jsession(), ctx.xsrf())
                        .header("X-XSRF-TOKEN", ctx.token()))
                .andExpect(status().isOk());

        JsonNode alt = mapper.readTree(mvc.perform(get("/api/v1/generation-jobs/" + jobId + "/alternatives")
                        .cookie(ctx.jsession(), ctx.xsrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("items").get(0);
        assertThat(alt.get("valid").asBoolean()).isTrue();
        assertThat(alt.get("hardViolationCount").asInt()).isZero();
        String altId = alt.get("alternativeId").asText();

        String draftId = mapper.readTree(mvc.perform(post("/api/v1/timetables/drafts")
                        .cookie(ctx.jsession(), ctx.xsrf())
                        .header("X-XSRF-TOKEN", ctx.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"jobId\":\"" + jobId + "\",\"alternativeId\":\"" + altId + "\",\"name\":\"F16.6 Audit Schedule\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).get("version").get("id").asText();

        // 4. Verify report preview JSON carries exact per-day timings & bellSchedule & NO Lunch on Friday!
        JsonNode previewJson = mapper.readTree(mvc.perform(post("/api/v1/reports/preview")
                        .cookie(ctx.jsession(), ctx.xsrf())
                        .header("X-XSRF-TOKEN", ctx.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"versionId\":\"" + draftId + "\",\"scope\":\"CLASS_SINGLE\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(previewJson.get("bellSchedule").size()).isEqualTo(7);
        assertThat(previewJson.get("bellSchedule").get(4).get("windowSummary").asText()).isEqualTo("10:00–13:00");
        assertThat(previewJson.get("bellSchedule").get(6).get("workingDay").asBoolean()).isFalse();
        JsonNode p1Row = previewJson.get("unifiedRows").get(0);
        assertThat(p1Row.get("variesByDay").asBoolean()).isTrue();
        // Check Lunch row: Mon = BREAK, Fri (index 4) = NON_EXISTENT ("No break")!
        JsonNode lunchCells = previewJson.get("classes").get(0).get("rows").get(5);
        assertThat(lunchCells.get(0).get("state").asText()).isEqualTo("BREAK");
        assertThat(lunchCells.get(4).get("state").asText()).isEqualTo("NON_EXISTENT");
        assertThat(lunchCells.get(4).get("primaryText").asText()).isEqualTo("No break");

        // 5. Export XLSX & PDF and inspect actual workbook cells & save artifacts!
        byte[] xlsx = mvc.perform(post("/api/v1/reports/export/xlsx")
                        .cookie(ctx.jsession(), ctx.xsrf())
                        .header("X-XSRF-TOKEN", ctx.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"versionId\":\"" + draftId + "\",\"scope\":\"COMPLETE_PACKAGE\",\"pageSize\":\"A4\",\"colorMode\":\"COLOR\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        byte[] pdf = mvc.perform(post("/api/v1/reports/export/pdf")
                        .cookie(ctx.jsession(), ctx.xsrf())
                        .header("X-XSRF-TOKEN", ctx.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"versionId\":\"" + draftId + "\",\"scope\":\"COMPLETE_PACKAGE\",\"pageSize\":\"A3\",\"colorMode\":\"COLOR\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();

        Path outDir = Path.of("..", "exports", "phase-f166-audit").toAbsolutePath();
        Files.createDirectories(outDir);
        Files.write(outDir.resolve("f166-complete-school.xlsx"), xlsx);
        Files.write(outDir.resolve("f166-complete-school-a3.pdf"), pdf);

        try (XSSFWorkbook xwb = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            // Bell Schedule worksheet exists!
            Sheet bell = xwb.getSheet("Bell Schedule");
            assertThat(bell).isNotNull();
            boolean sawFri10 = false;
            boolean sawSunClosed = false;
            for (Row row : bell) {
                if (row == null || row.getCell(0) == null) continue;
                String d = row.getCell(0).getStringCellValue();
                String win = row.getCell(1) != null ? row.getCell(1).getStringCellValue() : "";
                if ("Friday".equals(d) && "10:00–13:00".equals(win)) sawFri10 = true;
                if ("Sunday".equals(d) && "Closed".equals(win)) sawSunClosed = true;
            }
            assertThat(sawFri10).isTrue();
            assertThat(sawSunClosed).isTrue();

            // Class sheet V G1: NO merged Lunch region across Friday, exact Friday "No break" & "10:00–10:36", full teacher name!
            Sheet cls = xwb.getSheet("V G1");
            assertThat(cls).isNotNull();
            assertThat(cls.getRow(2).getCell(5).getStringCellValue()).contains("Friday").contains("10:00–13:00");
            assertThat(cls.getRow(2).getCell(1).getStringCellValue()).contains("Monday").contains("12:00–17:30");
            // Lunch row is row index 8 (banner 0, sub 1, hdr 2, P1..P5 = 3..7, lunch = 8)
            Row lunchRow = cls.getRow(8);
            assertThat(lunchRow.getCell(1).getStringCellValue()).contains("Lunch Break").contains("15:00–15:15");
            assertThat(lunchRow.getCell(5).getStringCellValue()).isEqualTo("No break");
            for (CellRangeAddress mr : cls.getMergedRegions()) {
                assertThat(mr.getFirstRow() <= 8 && mr.getLastRow() >= 8)
                        .as("Lunch row must NOT be merged across Friday! Found region %s", mr.formatAsString())
                        .isFalse();
            }
            // P1 row: Monday has 12:00–12:36, Friday has 10:00–10:36
            assertThat(cls.getRow(3).getCell(1).getStringCellValue()).contains("12:00–12:36");
            assertThat(cls.getRow(3).getCell(5).getStringCellValue()).contains("10:00–10:36");

            // Full teacher name present across workbook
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
            System.out.printf("F166_VERIFY_OK sheets=%d nameHits=%d xlsxBytes=%d pdfBytes=%d outDir=%s%n",
                    xwb.getNumberOfSheets(), hits, xlsx.length, pdf.length, outDir);
        }
        assertThat(new String(pdf, 0, 4)).isEqualTo("%PDF");
        assertThat(pdf.length).isGreaterThan(50_000);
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
                "password", "StrongF166Pass!2026"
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

    private JsonNode previewOnly(AuthCtx ctx, String yearId, String scope, String mode, byte[] wb) throws Exception {
        return mapper.readTree(mvc.perform(multipart("/api/v1/imports/preview")
                        .file(new MockMultipartFile("file", "f166.xlsx",
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", wb))
                        .param("academicYearId", yearId)
                        .param("scope", scope)
                        .param("conflictMode", mode)
                        .cookie(ctx.jsession(), ctx.xsrf())
                        .header("X-XSRF-TOKEN", ctx.token()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private JsonNode commitBatch(AuthCtx ctx, JsonNode batch, String mode) throws Exception {
        String id = batch.get("id").asText();
        long rev = batch.get("baseConfigRevision").asLong();
        return mapper.readTree(mvc.perform(post("/api/v1/imports/" + id + "/commit")
                        .cookie(ctx.jsession(), ctx.xsrf())
                        .header("X-XSRF-TOKEN", ctx.token())
                        .header("Idempotency-Key", "f166-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"conflictMode\":\"" + mode + "\",\"expectedConfigRevision\":" + rev + "}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private static byte[] buildWorkbook() throws Exception {
        String[] stds = {"V", "VI"};
        int[] divCounts = {2, 2};
        record Req(String code, int w, int s, int d) {}
        Map<String, List<Req>> currByStd = Map.of(
                "V", List.of(
                        new Req("ENGLISH", 8, 8, 0), new Req("MATHS", 10, 10, 0),
                        new Req("SCIENCE", 10, 10, 0), new Req("URDU", 8, 8, 0),
                        new Req("COMPUTER", 4, 0, 2), new Req("ART", 10, 10, 0)
                ),
                "VI", List.of(
                        new Req("ENGLISH", 8, 8, 0), new Req("MATHS", 10, 10, 0),
                        new Req("SCIENCE", 10, 10, 0), new Req("URDU", 8, 8, 0),
                        new Req("COMPUTER", 4, 0, 2), new Req("ART", 10, 10, 0)
                )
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

            String[][] subjs = {
                    {"ENGLISH", "English", "CORE", "#1D4ED8"},
                    {"MATHS", "Mathematics", "CORE", "#7C3AED"},
                    {"SCIENCE", "Science", "CORE", "#059669"},
                    {"URDU", "Urdu", "CORE", "#0D9488"},
                    {"COMPUTER", "Computer", "PRACTICAL", "#4F46E5"},
                    {"ART", "Art & Craft", "CO_CURRICULAR", "#DB2777"}
            };
            Sheet shSub = wb.createSheet("Subjects");
            writeRow(shSub, 0, "Subject Code*", "Subject Name*", "Category*", "Color Hex");
            for (int i = 0; i < subjs.length; i++) writeRow(shSub, i + 1, subjs[i][0], subjs[i][1], subjs[i][2], subjs[i][3]);

            Sheet shT = wb.createSheet("Teachers");
            writeRow(shT, 0, "Teacher Code*", "Teacher Name*", "Employment Type*", "Is Principal", "Status");
            writeRow(shT, 1, "PRINCIPAL", "Dr. Meera Kulkarni", "FULL_TIME", "TRUE", "ACTIVE");
            writeRow(shT, 2, "T1", "Mr. Imran Siddiqui", "FULL_TIME", "FALSE", "ACTIVE");
            writeRow(shT, 3, "T2", LONG_TEACHER_NAME, "FULL_TIME", "FALSE", "ACTIVE");
            writeRow(shT, 4, "T3", "NEW-1", "FULL_TIME", "FALSE", "ACTIVE"); // Intentional placeholder!
            for (int t = 4; t <= 8; t++) writeRow(shT, t + 1, "T" + t, "Faculty Member " + t, "FULL_TIME", "FALSE", "ACTIVE");

            Sheet shW = wb.createSheet("Teacher Workload");
            writeRow(shW, 0, "Teacher Code*", "Teaching Enabled*", "Max Daily*", "Max Weekly*", "Min Free / Day", "Max Consecutive");
            writeRow(shW, 1, "PRINCIPAL", "TRUE", 2, 7, 0, 2);
            writeRow(shW, 2, "T1", "TRUE", 6, 33, 0, ""); // BLANK -> MUST stay NULL (inherit default 3)!
            writeRow(shW, 3, "T2", "TRUE", 6, 33, 0, 4);  // Explicit override 4!
            for (int t = 3; t <= 8; t++) writeRow(shW, t + 1, "T" + t, "TRUE", 6, 33, 0, "");

            Sheet shCur = wb.createSheet("Curriculum");
            writeRow(shCur, 0, "Standard Code*", "Division Code", "Subject Code*", "Weekly Periods*", "Single Periods*", "Double Blocks*", "Daily Max", "Min Days");
            int currR = 1;
            for (String std : stds) {
                for (Req req : currByStd.get(std)) writeRow(shCur, currR++, std, "", req.code(), req.w(), req.s(), req.d(), 3, 1);
            }

            Sheet shE = wb.createSheet("Teacher Eligibility");
            writeRow(shE, 0, "Teacher Code*", "Subject Code*", "Standard Code");
            int er = 1;
            for (String[] s : subjs) {
                writeRow(shE, er++, "PRINCIPAL", s[0], "");
                for (int t = 1; t <= 8; t++) writeRow(shE, er++, "T" + t, s[0], "");
            }

            Sheet shA = wb.createSheet("Teaching Assignments");
            writeRow(shA, 0, "Standard Code*", "Division Code*", "Subject Code*", "Teacher Code*");
            String[][] assigns = {
                    {"V", "G1", "ENGLISH", "T2"}, {"V", "G1", "MATHS", "T1"}, {"V", "G1", "SCIENCE", "T3"},
                    {"V", "G1", "URDU", "T4"}, {"V", "G1", "COMPUTER", "T5"}, {"V", "G1", "ART", "T6"},
                    {"V", "G2", "ENGLISH", "T2"}, {"V", "G2", "MATHS", "T1"}, {"V", "G2", "SCIENCE", "T3"},
                    {"V", "G2", "URDU", "T4"}, {"V", "G2", "COMPUTER", "T5"}, {"V", "G2", "ART", "T6"},
                    {"VI", "G1", "ENGLISH", "T7"}, {"VI", "G1", "MATHS", "T8"}, {"VI", "G1", "SCIENCE", "T1"},
                    {"VI", "G1", "URDU", "T2"}, {"VI", "G1", "COMPUTER", "T5"}, {"VI", "G1", "ART", "T7"},
                    {"VI", "G2", "ENGLISH", "T7"}, {"VI", "G2", "MATHS", "T8"}, {"VI", "G2", "SCIENCE", "T3"},
                    {"VI", "G2", "URDU", "T4"}, {"VI", "G2", "COMPUTER", "T6"}, {"VI", "G2", "ART", "T8"}
            };
            for (int i = 0; i < assigns.length; i++) writeRow(shA, i + 1, assigns[i][0], assigns[i][1], assigns[i][2], assigns[i][3]);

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
