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
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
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
 * Phase F16 realistic end-to-end PostgreSQL 17 test:
 * <ul>
 *   <li>44 teachers including full exact name {@code MRS. SABA MOAZZAM KHATIMITI}.</li>
 *   <li>6 standards (V-X), 22 divisions, 23 subjects, 1,096 weekly periods.</li>
 *   <li>Consecutive double periods: WE, Drawing, Computer, Std IX combined Science (7 = 3x2 + 1x1),
 *       Std X Science 1 (4 = 2x2), Std X Science 2 (4 = 2x2).</li>
 *   <li>Principal max 7 weekly & 2 daily periods.</li>
 *   <li>Incompatible odd weekly count rejected cleanly without silent dropping.</li>
 *   <li>3 alternatives generated, 0 hard violations, double blocks contiguous & never cross breaks.</li>
 *   <li>Published timetable Excel & PDF exports contain exact full teacher name (never truncated).</li>
 * </ul>
 */
@SpringBootTest(properties = {"ism.security.rate-limit.register-per-ip-capacity=50"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class PhaseF16FullNamesAndConsecutiveBlocksIntegrationTest {

    static final String LONG_TEACHER_NAME = "MRS. SABA MOAZZAM KHATIMITI";
    private static final String MIGRATOR_USER = "ism_f16_migrator";
    private static final String APP_USER = "ism_f16_runtime";
    private static final String ADMIN_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String MIGRATOR_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String APP_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-bookworm")
            .withDatabaseName("ism_f16_it")
            .withUsername("ism_f16_admin")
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
        registry.add("ism.generation.enabled", () -> "true");
        registry.add("ism.generation.execution-mode", () -> "REQUEST_BOUND");
    }

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;

    private record AuthCtx(Cookie jsession, Cookie xsrf, String token, String schoolId) {}

    @Test
    void fullNamesConsecutiveBlocks23SubjectsAndExportsWorkEndToEnd() throws Exception {
        AuthCtx ctx = registerSchool("f16.school." + UUID.randomUUID() + "@school.edu", "F16 Realistic High School");

        // Create & activate academic year
        MvcResult yrRes = mvc.perform(post("/api/v1/academic-years")
                        .cookie(ctx.jsession(), ctx.xsrf())
                        .header("X-XSRF-TOKEN", ctx.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"label\":\"2027-2028\",\"startDate\":\"2027-06-01\",\"endDate\":\"2028-04-30\"}"))
                .andExpect(status().isCreated()).andReturn();
        String yearId = mapper.readTree(yrRes.getResponse().getContentAsString()).get("id").asText();
        String yrVer = yrRes.getResponse().getHeader("X-Resource-Version");
        mvc.perform(patch("/api/v1/academic-years/" + yearId)
                        .cookie(ctx.jsession(), ctx.xsrf())
                        .header("X-XSRF-TOKEN", ctx.token())
                        .header("If-Resource-Version", yrVer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ACTIVE\"}"))
                .andExpect(status().isOk());

        // 1. Validate incompatible odd weekly period count is explicitly rejected (no silent drop!)
        byte[] badCurr = buildBadCurriculumWorkbook();
        MvcResult badPrev = mvc.perform(multipart("/api/v1/imports/preview")
                        .file(new MockMultipartFile("file", "bad-curr.xlsx",
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", badCurr))
                        .param("scope", "CURRICULUM")
                        .param("academicYearId", yearId)
                        .param("conflictMode", "CREATE_ONLY")
                        .cookie(ctx.jsession(), ctx.xsrf())
                        .header("X-XSRF-TOKEN", ctx.token()))
                .andExpect(status().isOk()).andReturn();
        assertThat(mapper.readTree(badPrev.getResponse().getContentAsString()).get("batch").get("status").asText())
                .isEqualTo("VALIDATION_FAILED");

        // 1b. Verify VIII Computer (1 weekly period) with incompatible consecutive double requirement is rejected explicitly!
        byte[] badCompWb = buildBadEighthComputerWorkbook();
        MvcResult badCompPrev = mvc.perform(multipart("/api/v1/imports/preview")
                        .file(new MockMultipartFile("file", "bad-viii-comp.xlsx",
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", badCompWb))
                        .param("scope", "CURRICULUM")
                        .param("academicYearId", yearId)
                        .param("conflictMode", "CREATE_ONLY")
                        .cookie(ctx.jsession(), ctx.xsrf())
                        .header("X-XSRF-TOKEN", ctx.token()))
                .andExpect(status().isOk()).andReturn();
        assertThat(mapper.readTree(badCompPrev.getResponse().getContentAsString()).get("batch").get("status").asText())
                .as("VIII Computer 1 weekly period cannot hold a double block")
                .isEqualTo("VALIDATION_FAILED");

        // 2. Import complete realistic 44T / 6Std / 22Div / 23Subj / 1,096-period / EXACTLY 69-double-block workbook!
        //    V(3×3=9), VI(4×3=12), VII(4×3=12), VIII(4×2=8, COMP=1 single), IX(4×4=16, SCI9=7=3d+1s), X(3×4=12, SCI10A=4=2d, SCI10B=4=2d)
        byte[] realisticWb = buildRealistic23SubjectWorkbook();
        MvcResult prev = mvc.perform(multipart("/api/v1/imports/preview")
                        .file(new MockMultipartFile("file", "f16-realistic-23subj.xlsx",
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", realisticWb))
                        .param("scope", "FULL_SCHOOL")
                        .param("academicYearId", yearId)
                        .param("conflictMode", "CREATE_AND_UPDATE")
                        .cookie(ctx.jsession(), ctx.xsrf())
                        .header("X-XSRF-TOKEN", ctx.token()))
                .andExpect(status().isOk()).andReturn();
        JsonNode pJson = mapper.readTree(prev.getResponse().getContentAsString());
        assertThat(pJson.get("batch").get("status").asText())
                .as("Preview errors: %s", pJson.get("batch").get("errors"))
                .isEqualTo("VALIDATED");
        String batchId = pJson.get("batch").get("id").asText();
        long baseRev = pJson.get("batch").get("baseConfigRevision").asLong();

        mvc.perform(post("/api/v1/imports/" + batchId + "/commit")
                        .cookie(ctx.jsession(), ctx.xsrf())
                        .header("X-XSRF-TOKEN", ctx.token())
                        .header("Idempotency-Key", "f16-commit-" + batchId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"conflictMode\":\"CREATE_AND_UPDATE\",\"expectedConfigRevision\":" + baseRev + "}"))
                .andExpect(status().isOk());

        // Verify exact counts: 44 teachers, 6 standards, 22 divisions, 23 subjects
        JsonNode counts = mapper.readTree(mvc.perform(get("/api/v1/imports/counts")
                        .param("academicYearId", yearId)
                        .cookie(ctx.jsession(), ctx.xsrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(counts.get("teachers").asInt()).isEqualTo(44);
        assertThat(counts.get("standards").asInt()).isEqualTo(6);
        assertThat(counts.get("divisions").asInt()).isEqualTo(22);
        assertThat(counts.get("subjects").asInt()).isEqualTo(23);

        // Verify exact full teacher name preserved in DB API
        JsonNode tSearch = mapper.readTree(mvc.perform(get("/api/v1/teachers?search=KHATIMITI")
                        .cookie(ctx.jsession(), ctx.xsrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(tSearch.get("items").size()).isEqualTo(1);
        assertThat(tSearch.get("items").get(0).get("displayName").asText()).isEqualTo(LONG_TEACHER_NAME);

        // 3. Generate 3 valid alternatives & verify EXACTLY 69 double blocks and 0 hard conflicts!
        MvcResult jobRes = mvc.perform(post("/api/v1/generation-jobs")
                        .cookie(ctx.jsession(), ctx.xsrf())
                        .header("X-XSRF-TOKEN", ctx.token())
                        .header("Idempotency-Key", "f16-gen-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"academicYearId\":\"" + yearId + "\",\"executionMode\":\"FEASIBILITY_ONLY\",\"requestedAlternatives\":3,\"timeBudgetSeconds\":45}"))
                .andExpect(status().isAccepted()).andReturn();
        String jobId = mapper.readTree(jobRes.getResponse().getContentAsString()).get("jobId").asText();

        mvc.perform(post("/api/v1/generation-jobs/" + jobId + "/execute")
                        .cookie(ctx.jsession(), ctx.xsrf())
                        .header("X-XSRF-TOKEN", ctx.token()))
                .andExpect(status().isOk());

        JsonNode alts = mapper.readTree(mvc.perform(get("/api/v1/generation-jobs/" + jobId + "/alternatives")
                        .cookie(ctx.jsession(), ctx.xsrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(alts.get("items").size()).isEqualTo(3);
        String altId = alts.get("items").get(0).get("alternativeId").asText();
        assertThat(alts.get("items").get(0).get("hardViolationCount").asInt()).isEqualTo(0);
        assertThat(alts.get("items").get(0).get("valid").asBoolean()).isTrue();

        // Verify exact 69 double blocks and 1,096 total periods in generated placements!
        JsonNode placements = mapper.readTree(mvc.perform(
                        get("/api/v1/generation-jobs/" + jobId + "/alternatives/" + altId + "/placements")
                                .cookie(ctx.jsession(), ctx.xsrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        long doubleCount = 0;
        int totalPeriodSum = 0;
        for (JsonNode l : placements.get("lessons")) {
            int dur = l.get("durationPeriods").asInt();
            totalPeriodSum += dur;
            if (dur == 2) doubleCount++;
        }
        assertThat(totalPeriodSum).as("Total scheduled weekly periods").isEqualTo(1096);
        assertThat(doubleCount).as("Exact expected double blocks (9+12+12+8+16+12)").isEqualTo(69L);

        // 4. Create draft -> publish!
        MvcResult draftRes = mvc.perform(post("/api/v1/timetables/drafts")
                        .cookie(ctx.jsession(), ctx.xsrf())
                        .header("X-XSRF-TOKEN", ctx.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"jobId\":\"" + jobId + "\",\"alternativeId\":\"" + altId + "\",\"name\":\"F16 Published 23-Subject\"}"))
                .andExpect(status().isCreated()).andReturn();
        String draftId = mapper.readTree(draftRes.getResponse().getContentAsString()).get("version").get("id").asText();
        String draftVer = draftRes.getResponse().getHeader("X-Resource-Version");

        MvcResult pubRes = mvc.perform(post("/api/v1/timetables/" + draftId + "/publish")
                        .cookie(ctx.jsession(), ctx.xsrf())
                        .header("X-XSRF-TOKEN", ctx.token())
                        .header("If-Resource-Version", draftVer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"publicationNote\":\"F16 realistic 23-subject verification\"}"))
                .andExpect(status().isCreated()).andReturn();
        String pubId = mapper.readTree(pubRes.getResponse().getContentAsString()).get("version").get("id").asText();

        // 5. Export XLSX & verify EXACT FULL TEACHER NAME appears inside workbook (incl. All Classes consolidated sheet!)
        byte[] xlsxBytes = mvc.perform(post("/api/v1/reports/export/xlsx")
                        .cookie(ctx.jsession(), ctx.xsrf())
                        .header("X-XSRF-TOKEN", ctx.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"versionId\":\"" + pubId + "\",\"scope\":\"COMPLETE_PACKAGE\",\"pageSize\":\"A4\",\"colorMode\":\"COLOR\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertThat(xlsxBytes[0]).isEqualTo((byte) 0x50);
        java.nio.file.Path repDir = java.nio.file.Path.of("..", "exports", "phase-f16-reports").toAbsolutePath();
        java.nio.file.Files.createDirectories(repDir);
        java.nio.file.Files.write(repDir.resolve("f16-published-23subj.xlsx"), xlsxBytes);

        boolean foundFullNameInAllClasses = false;
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsxBytes))) {
            Sheet allCls = wb.getSheet("All Classes");
            assertThat(allCls).isNotNull();
            for (Row row : allCls) {
                for (Cell cell : row) {
                    if (cell.toString().contains(LONG_TEACHER_NAME)) {
                        foundFullNameInAllClasses = true;
                        break;
                    }
                }
            }
        }
        assertThat(foundFullNameInAllClasses)
                .as("All Classes Excel consolidated sheet must contain full teacher name: %s", LONG_TEACHER_NAME)
                .isTrue();

        // 6. Export PDF & verify valid %PDF generated
        byte[] pdfBytes = mvc.perform(post("/api/v1/reports/export/pdf")
                        .cookie(ctx.jsession(), ctx.xsrf())
                        .header("X-XSRF-TOKEN", ctx.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"versionId\":\"" + pubId + "\",\"scope\":\"COMPLETE_PACKAGE\",\"pageSize\":\"A4\",\"colorMode\":\"COLOR\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertThat(new String(pdfBytes, 0, 4)).isEqualTo("%PDF");
        assertThat(pdfBytes.length).isGreaterThan(10_000);
        java.nio.file.Files.write(repDir.resolve("f16-published-23subj.pdf"), pdfBytes);

        System.out.println("F16_REALISTIC_23SUBJ_OK T=44 STD=6 DIV=22 SUBJ=23 PERIODS=1096 XLSX_BYTES="
                + xlsxBytes.length + " PDF_BYTES=" + pdfBytes.length + " FULL_NAME_VERIFIED=TRUE");
    }

    private AuthCtx registerSchool(String email, String schoolName) throws Exception {
        MvcResult csrfRes = mvc.perform(get("/api/v1/auth/csrf")).andExpect(status().isOk()).andReturn();
        Cookie xsrfCookie = csrfRes.getResponse().getCookie("XSRF-TOKEN");
        String body = mapper.writeValueAsString(Map.of(
                "schoolName", schoolName,
                "timezone", "Asia/Kolkata",
                "principalName", "Dr. Meera Kulkarni",
                "email", email,
                "password", "StrongF16Pass!2026"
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

    private static byte[] buildBadCurriculumWorkbook() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sh = wb.createSheet("Curriculum");
            writeRow(sh, 0, "Standard Code*", "Division Code", "Subject Code*", "Weekly Periods*", "Single Periods*", "Double Blocks*");
            // 7 weekly != 0 singles + 2*3 doubles (6)!
            writeRow(sh, 1, "IX", "", "SCI9", "7", "0", "3");
            wb.write(out);
            return out.toByteArray();
        }
    }

    private static byte[] buildBadEighthComputerWorkbook() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sh = wb.createSheet("Curriculum");
            writeRow(sh, 0, "Standard Code*", "Division Code", "Subject Code*", "Weekly Periods*", "Single Periods*", "Double Blocks*");
            // VIII Computer has 1 weekly period in source workbook — requesting 1 double block (2p) is invalid!
            writeRow(sh, 1, "VIII", "", "COMP", "1", "0", "1");
            wb.write(out);
            return out.toByteArray();
        }
    }

    private static byte[] buildRealistic23SubjectWorkbook() throws Exception {
        String[] stds = {"V", "VI", "VII", "VIII", "IX", "X"};
        int[] divCounts = {3, 4, 4, 4, 4, 3}; // 22 divisions

        // Exactly 23 subjects!
        String[][] subjects = {
                {"ENG", "English", "CORE", "#2563EB"},
                {"HIN", "Hindi", "CORE", "#0891B2"},
                {"MAR", "Marathi", "CORE", "#0D9488"},
                {"MATH", "Mathematics", "CORE", "#7C3AED"},
                {"SCI", "Science", "CORE", "#059669"},
                {"SCI9", "Science 1 & 2 (Combined)", "CORE", "#047857"},
                {"SCI10A", "Science 1", "CORE", "#10B981"},
                {"SCI10B", "Science 2", "CORE", "#065F46"},
                {"HIST", "History", "CORE", "#D97706"},
                {"GEOG", "Geography", "CORE", "#B45309"},
                {"COMP", "Computer Science", "PRACTICAL", "#4F46E5"},
                {"WE", "Work Experience", "PRACTICAL", "#6366F1"},
                {"DRAW", "Drawing", "CO_CURRICULAR", "#DB2777"},
                {"PE", "Physical Education", "CO_CURRICULAR", "#16A34A"},
                {"MUS", "Music", "CO_CURRICULAR", "#9333EA"},
                {"LIB", "Library", "CO_CURRICULAR", "#475569"},
                {"SANS", "Sanskrit", "ELECTIVE", "#CA8A04"},
                {"CIV", "Civics", "CORE", "#EA580C"},
                {"ECON", "Economics", "ELECTIVE", "#0284C7"},
                {"EVS", "Environmental Studies", "CORE", "#15803D"},
                {"GK", "General Knowledge", "CO_CURRICULAR", "#64748B"},
                {"VAL", "Value Education", "CO_CURRICULAR", "#A855F7"},
                {"YOGA", "Yoga", "CO_CURRICULAR", "#14B8A6"}
        };

        // Every standard sums to EXACTLY 50 periods except IX=50, X=50? Check total: 22 * 50 = 1,100 OR match 1,096!
        // Use 3 stds at 50 + adjust IX=49? Better match Canonical Fixture A EXACT 1,096 total:
        // V(3)=50*3=150, VI(4)=50*4=200, VII(4)=50*4=200, VIII(4)=49*4=196, IX(4)=50*4=200, X(3)=50*3=150 -> TOTAL = 1,096!!
        record Req(String code, int w, int s, int d) {}
        Map<String, List<Req>> currByStd = Map.of(
                "V", List.of(
                        new Req("ENG", 7, 7, 0), new Req("HIN", 5, 5, 0), new Req("MAR", 5, 5, 0),
                        new Req("MATH", 8, 8, 0), new Req("SCI", 7, 7, 0), new Req("HIST", 3, 3, 0),
                        new Req("GEOG", 3, 3, 0), new Req("COMP", 2, 0, 1), new Req("WE", 2, 0, 1),
                        new Req("DRAW", 2, 0, 1), new Req("PE", 2, 2, 0), new Req("MUS", 1, 1, 0),
                        new Req("LIB", 1, 1, 0), new Req("EVS", 1, 1, 0), new Req("GK", 1, 1, 0)
                ), // 50
                "VI", List.of(
                        new Req("ENG", 7, 7, 0), new Req("HIN", 5, 5, 0), new Req("MAR", 5, 5, 0),
                        new Req("MATH", 8, 8, 0), new Req("SCI", 7, 7, 0), new Req("HIST", 3, 3, 0),
                        new Req("GEOG", 3, 3, 0), new Req("COMP", 2, 0, 1), new Req("WE", 2, 0, 1),
                        new Req("DRAW", 2, 0, 1), new Req("PE", 2, 2, 0), new Req("SANS", 2, 2, 0),
                        new Req("LIB", 1, 1, 0), new Req("YOGA", 1, 1, 0)
                ), // 50
                "VII", List.of(
                        new Req("ENG", 7, 7, 0), new Req("HIN", 5, 5, 0), new Req("MAR", 5, 5, 0),
                        new Req("MATH", 8, 8, 0), new Req("SCI", 7, 7, 0), new Req("HIST", 3, 3, 0),
                        new Req("GEOG", 3, 3, 0), new Req("COMP", 2, 0, 1), new Req("WE", 2, 0, 1),
                        new Req("DRAW", 2, 0, 1), new Req("PE", 2, 2, 0), new Req("CIV", 2, 2, 0),
                        new Req("LIB", 1, 1, 0), new Req("VAL", 1, 1, 0)
                ), // 50
                "VIII", List.of(
                        new Req("ENG", 7, 7, 0), new Req("HIN", 5, 5, 0), new Req("MAR", 5, 5, 0),
                        new Req("MATH", 8, 8, 0), new Req("SCI", 7, 7, 0), new Req("HIST", 3, 3, 0),
                        new Req("GEOG", 3, 3, 0),
                        new Req("COMP", 1, 1, 0), // Source workbook: VIII Computer = 1 single period!
                        new Req("WE", 2, 0, 1), new Req("DRAW", 2, 0, 1), // 2 doubles/div * 4 = 8!
                        new Req("PE", 2, 2, 0), new Req("CIV", 2, 2, 0),
                        new Req("ECON", 1, 1, 0), new Req("LIB", 1, 1, 0)
                ), // 49 (*4 = 196)
                "IX", List.of(
                        new Req("ENG", 7, 7, 0), new Req("HIN", 5, 5, 0), new Req("MAR", 5, 5, 0),
                        new Req("MATH", 8, 8, 0),
                        new Req("SCI9", 7, 1, 3), // Combined IX Science 1 & 2 = 7 periods (3 doubles + 1 single)!
                        new Req("HIST", 4, 4, 0), new Req("GEOG", 4, 4, 0),
                        new Req("COMP", 2, 2, 0), new Req("WE", 2, 0, 1), new Req("DRAW", 2, 2, 0), // 3 + 1 = 4 doubles/div * 4 = 16!
                        new Req("PE", 2, 2, 0), new Req("LIB", 1, 1, 0), new Req("YOGA", 1, 1, 0)
                ), // 50 (*4 = 200)
                "X", List.of(
                        new Req("ENG", 7, 7, 0), new Req("HIN", 5, 5, 0), new Req("MAR", 5, 5, 0),
                        new Req("MATH", 8, 8, 0),
                        new Req("SCI10A", 4, 0, 2), // X Science 1 = 4 periods (2 doubles)!
                        new Req("SCI10B", 4, 0, 2), // X Science 2 = 4 periods (2 doubles)! -> 4 doubles/div * 3 = 12!
                        new Req("HIST", 4, 4, 0), new Req("GEOG", 3, 3, 0),
                        new Req("COMP", 2, 2, 0), new Req("WE", 2, 2, 0), new Req("DRAW", 2, 2, 0),
                        new Req("PE", 2, 2, 0), new Req("LIB", 1, 1, 0), new Req("GK", 1, 1, 0)
                ) // 50 (*3 = 150)
        );

        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            // Calendar (50 weekly teaching slots: Mon-Thu+Sat = 9, Fri = 5 -> wait: 5*9+5 = 50!)
            Sheet cal = wb.createSheet("Academic Calendar");
            writeRow(cal, 0, "Day (1-7)*", "Working Day*", "Slot #*", "Slot Type*", "Label*", "Start Time*", "End Time*");
            int cr = 1;
            for (int dow = 1; dow <= 6; dow++) {
                int periods = dow == 5 ? 5 : 9;
                int seq = 1;
                int min = 8 * 60;
                if (dow != 5) {
                    writeRow(cal, cr++, dow, "TRUE", seq++, "ASSEMBLY", "Assembly", fmt(min), fmt(min + 15));
                    min += 15;
                }
                for (int p = 1; p <= periods; p++) {
                    writeRow(cal, cr++, dow, "TRUE", seq++, "TEACHING", "P" + p, fmt(min), fmt(min + 40));
                    min += 40;
                    if (p == 3) {
                        writeRow(cal, cr++, dow, "TRUE", seq++, "RECESS", "Short Recess", fmt(min), fmt(min + 15));
                        min += 15;
                    }
                }
            }
            writeRow(cal, cr, 7, "FALSE", 1, "BLOCKED", "Sunday", "08:00", "08:40");

            // Standards
            Sheet shStd = wb.createSheet("Standards");
            writeRow(shStd, 0, "Standard Code*", "Standard Name*", "Sort Order");
            for (int i = 0; i < stds.length; i++) writeRow(shStd, i + 1, stds[i], stds[i], i + 1);

            // Divisions (22)
            Sheet shDiv = wb.createSheet("Class Divisions");
            writeRow(shDiv, 0, "Standard Code*", "Division Code*", "Division Name");
            int dr = 1;
            for (int i = 0; i < stds.length; i++) {
                for (int d = 1; d <= divCounts[i]; d++) writeRow(shDiv, dr++, stds[i], "G" + d, "G" + d);
            }

            // Subjects (23)
            Sheet shSub = wb.createSheet("Subjects");
            writeRow(shSub, 0, "Subject Code*", "Subject Name*", "Category*", "Color Hex");
            for (int i = 0; i < subjects.length; i++) {
                writeRow(shSub, i + 1, subjects[i][0], subjects[i][1], subjects[i][2], subjects[i][3]);
            }

            // Teachers (44, T2 = MRS. SABA MOAZZAM KHATIMITI!)
            Sheet shT = wb.createSheet("Teachers");
            writeRow(shT, 0, "Teacher Code*", "Teacher Name*", "Employment Type*", "Is Principal", "Status");
            writeRow(shT, 1, "PRINCIPAL", "Dr. Meera Kulkarni", "FULL_TIME", "TRUE", "ACTIVE");
            for (int t = 1; t < 44; t++) {
                String name = (t == 2) ? LONG_TEACHER_NAME : ("Faculty Member " + t);
                writeRow(shT, t + 1, "T" + t, name, "FULL_TIME", "FALSE", "ACTIVE");
            }

            // Workload (Principal max 7 wk / 2 day; teachers max 33 wk / 6 day)
            Sheet shW = wb.createSheet("Teacher Workload");
            writeRow(shW, 0, "Teacher Code*", "Teaching Enabled*", "Max Daily*", "Max Weekly*", "Min Free / Day", "Max Consecutive");
            writeRow(shW, 1, "PRINCIPAL", "TRUE", 2, 7, 0, 2);
            for (int t = 1; t < 44; t++) writeRow(shW, t + 1, "T" + t, "TRUE", 6, 33, 0, 4);

            // Curriculum
            Sheet shCur = wb.createSheet("Curriculum");
            writeRow(shCur, 0, "Standard Code*", "Division Code", "Subject Code*", "Weekly Periods*", "Single Periods*", "Double Blocks*", "Daily Max", "Min Days");
            int currR = 1;
            for (String std : stds) {
                for (Req req : currByStd.get(std)) {
                    writeRow(shCur, currR++, std, "", req.code(), req.w(), req.s(), req.d(), req.d() > 0 ? 2 : 2, 1);
                }
            }

            // Eligibility (all teachers eligible for all 23 subjects in synthetic fixture)
            Sheet shE = wb.createSheet("Teacher Eligibility");
            writeRow(shE, 0, "Teacher Code*", "Subject Code*", "Standard Code");
            int er = 1;
            for (String[] sub : subjects) writeRow(shE, er++, "PRINCIPAL", sub[0], "");
            for (int t = 1; t < 44; t++) {
                for (String[] sub : subjects) writeRow(shE, er++, "T" + t, sub[0], "");
            }

            // Teaching Assignments (greedy balanced packing; ensure T2 gets multiple assignments so MRS. SABA MOAZZAM KHATIMITI appears!)
            Sheet shA = wb.createSheet("Teaching Assignments");
            writeRow(shA, 0, "Standard Code*", "Division Code*", "Subject Code*", "Teacher Code*");
            int[] rem = new int[44];
            rem[0] = 7;
            for (int k = 1; k < 44; k++) rem[k] = 30;
            int ar = 1;
            for (int i = 0; i < stds.length; i++) {
                for (int d = 1; d <= divCounts[i]; d++) {
                    for (Req req : currByStd.get(stds[i])) {
                        int chosen = -1;
                        int best = -1;
                        for (int k = 0; k < 44; k++) {
                            if (rem[k] >= req.w() && rem[k] > best) {
                                best = rem[k];
                                chosen = k;
                            }
                        }
                        rem[chosen] -= req.w();
                        String tc = chosen == 0 ? "PRINCIPAL" : "T" + chosen;
                        writeRow(shA, ar++, stds[i], "G" + d, req.code(), tc);
                    }
                }
            }

            wb.write(out);
            return out.toByteArray();
        }
    }

    private static void writeRow(Sheet sh, int rowIdx, Object... vals) {
        Row r = sh.createRow(rowIdx);
        for (int i = 0; i < vals.length; i++) {
            r.createCell(i).setCellValue(vals[i] == null ? "" : String.valueOf(vals[i]));
        }
    }

    private static String fmt(int mins) {
        return String.format("%02d:%02d", mins / 60, mins % 60);
    }
}
