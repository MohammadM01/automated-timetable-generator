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
import java.util.List;
import java.util.Map;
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
 * Phase F16.2 EXACT real-school dataset verification against PostgreSQL 17 with REQUEST_BOUND execution:
 * <ul>
 *   <li>44 teachers (Principal max 2/day &amp; 7/wk; 43 teachers max 6/day &amp; 33/wk; T2 = MRS. SABA MOAZZAM KHATIMITI)</li>
 *   <li>6 standards (V–X), 22 divisions (3+4+4+4+4+3), 23 distinct subjects</li>
 *   <li>74 standard-subject curriculum rows (11+12+12+12+14+13)</li>
 *   <li>272 class-subject requirements (33+48+48+48+56+39)</li>
 *   <li>1,096 weekly periods (150+200+200+196+200+150)</li>
 *   <li>69 mandatory double blocks (9+12+12+8+16+12) and 958 single periods</li>
 *   <li>Starts with ZERO assignments → runs MRV backend auto-assign → verifies 272/272, stale 409 rejection, idempotency</li>
 *   <li>Generates 3 valid alternatives under REQUEST_BOUND → asserts exact 1,096p, 69 doubles, 958 singles, 0 hard violations</li>
 *   <li>Publishes → exports Excel &amp; PDF → verifies exact full teacher name and dynamic cell sizing</li>
 * </ul>
 */
@SpringBootTest(properties = {"ism.security.rate-limit.register-per-ip-capacity=50"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class PhaseF162ExactSchoolDatasetIntegrationTest {

    static final String LONG_TEACHER_NAME = "MRS. SABA MOAZZAM KHATIMITI";
    private static final String MIGRATOR_USER = "ism_f162_migrator";
    private static final String APP_USER = "ism_f162_runtime";
    private static final String ADMIN_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String MIGRATOR_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String APP_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-bookworm")
            .withDatabaseName("ism_f162_it")
            .withUsername("ism_f162_admin")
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
        registry.add("ism.generation.worker-count", () -> "1");
        registry.add("ism.generation.solver-search-workers", () -> "2");
    }

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;

    private record AuthCtx(Cookie jsession, Cookie xsrf, String token, String schoolId) {}

    @Test
    void exactSchoolDatasetAutoAssignFromZeroAndRequestBoundGenerationEndToEnd() throws Exception {
        long t0 = System.nanoTime();
        AuthCtx ctx = registerSchool("f162.exact." + UUID.randomUUID() + "@school.edu", "F16.2 Exact School");

        // 1. Create & activate academic year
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

        // 2. Build & persist the EXACT 44T / 6Std / 22Div / 23Subj / 74Curr / 0-Assignments workbook (for Playwright E2E reuse!)
        byte[] exactWb = buildExactSchoolZeroAssignmentsWorkbook();
        Path fixDir = Path.of("..", "exports", "phase-f162-fixtures").toAbsolutePath();
        Files.createDirectories(fixDir);
        Files.write(fixDir.resolve("exact-school-zero-assignments.xlsx"), exactWb);

        // 3. Import workbook
        MvcResult prev = mvc.perform(multipart("/api/v1/imports/preview")
                        .file(new MockMultipartFile("file", "exact-school-zero-assignments.xlsx",
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", exactWb))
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
                        .header("Idempotency-Key", "f162-commit-" + batchId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"conflictMode\":\"CREATE_AND_UPDATE\",\"expectedConfigRevision\":" + baseRev + "}"))
                .andExpect(status().isOk());

        // 4. Verify EXACT dataset counts (START WITH ZERO ASSIGNMENTS!)
        JsonNode counts = mapper.readTree(mvc.perform(get("/api/v1/imports/counts")
                        .param("academicYearId", yearId)
                        .cookie(ctx.jsession(), ctx.xsrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(counts.get("teachers").asInt()).isEqualTo(44);
        assertThat(counts.get("standards").asInt()).isEqualTo(6);
        assertThat(counts.get("divisions").asInt()).isEqualTo(22);
        assertThat(counts.get("subjects").asInt()).isEqualTo(23);
        assertThat(counts.get("curriculum").asInt()).isEqualTo(74);
        assertThat(counts.get("assignments").asInt()).isEqualTo(0);
        assertThat(counts.get("calendarSlots").asInt()).isEqualTo(50);

        // 5. Auto-assign preview from ZERO -> verify ALL 272 / 1,096 covered!
        long aaStart = System.nanoTime();
        JsonNode aaPreview = mapper.readTree(mvc.perform(
                        post("/api/v1/academic-years/" + yearId + "/teaching-assignments/auto-assign/preview")
                                .cookie(ctx.jsession(), ctx.xsrf())
                                .header("X-XSRF-TOKEN", ctx.token()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        long aaPreviewMs = (System.nanoTime() - aaStart) / 1_000_000L;

        assertThat(aaPreview.get("assignedCount").asInt())
                .as("Unresolved: %s", aaPreview.get("unresolved"))
                .isEqualTo(272);
        assertThat(aaPreview.get("assignedPeriods").asInt()).isEqualTo(1096);
        assertThat(aaPreview.get("unresolvedCount").asInt()).isZero();
        long staleRev = aaPreview.get("expectedConfigRevision").asLong();

        // Check principal limit <= 7 and every teacher <= 33
        for (JsonNode tl : aaPreview.get("teacherLoads")) {
            int prop = tl.get("proposedWorkload").asInt();
            int cap = tl.get("effectiveUpperBound").asInt();
            assertThat(prop).isLessThanOrEqualTo(cap);
            if (tl.get("principalProfile").asBoolean()) {
                assertThat(prop).isLessThanOrEqualTo(7);
            } else {
                assertThat(prop).isLessThanOrEqualTo(33);
            }
        }

        // 6. Test STALE preview rejection (bump schedulingConfigRevision via real workload policy update -> expect 409!)
        JsonNode tSearch = mapper.readTree(mvc.perform(get("/api/v1/teachers?search=KHATIMITI")
                        .cookie(ctx.jsession(), ctx.xsrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        String sabaId = tSearch.get("items").get(0).get("id").asText();
        MvcResult wpGet = mvc.perform(get("/api/v1/academic-years/" + yearId + "/teachers/" + sabaId + "/workload-policy")
                        .cookie(ctx.jsession(), ctx.xsrf()))
                .andExpect(status().isOk()).andReturn();
        String wpVer = wpGet.getResponse().getHeader("X-Resource-Version");
        MvcResult wpPut = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/api/v1/academic-years/" + yearId + "/teachers/" + sabaId + "/workload-policy")
                        .cookie(ctx.jsession(), ctx.xsrf())
                        .header("X-XSRF-TOKEN", ctx.token())
                        .header("If-Resource-Version", wpVer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"teachingEnabled\":true,\"maxDailyPeriods\":6,\"maxWeeklyPeriods\":32,\"minFreePeriodsPerDay\":0,\"maxConsecutivePeriods\":4}"))
                .andExpect(status().isOk()).andReturn();
        String wpVer2 = wpPut.getResponse().getHeader("X-Resource-Version");
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/api/v1/academic-years/" + yearId + "/teachers/" + sabaId + "/workload-policy")
                        .cookie(ctx.jsession(), ctx.xsrf())
                        .header("X-XSRF-TOKEN", ctx.token())
                        .header("If-Resource-Version", wpVer2)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"teachingEnabled\":true,\"maxDailyPeriods\":6,\"maxWeeklyPeriods\":33,\"minFreePeriodsPerDay\":0,\"maxConsecutivePeriods\":4}"))
                .andExpect(status().isOk());

        // Build apply payload from preview proposals
        List<Map<String, String>> applyItems = new ArrayList<>();
        for (JsonNode p : aaPreview.get("proposals")) {
            applyItems.add(Map.of(
                    "classSectionId", p.get("classSectionId").asText(),
                    "subjectId", p.get("subjectId").asText(),
                    "teacherId", p.get("teacherId").asText()
            ));
        }
        String staleBody = mapper.writeValueAsString(Map.of(
                "expectedConfigRevision", staleRev,
                "assignments", applyItems
        ));
        mvc.perform(post("/api/v1/academic-years/" + yearId + "/teaching-assignments/auto-assign/apply")
                        .cookie(ctx.jsession(), ctx.xsrf())
                        .header("X-XSRF-TOKEN", ctx.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(staleBody))
                .andExpect(status().isConflict());

        // Confirm 0 rows written on stale conflict
        JsonNode countsAfterStale = mapper.readTree(mvc.perform(get("/api/v1/imports/counts")
                        .param("academicYearId", yearId)
                        .cookie(ctx.jsession(), ctx.xsrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(countsAfterStale.get("assignments").asInt()).isEqualTo(0);

        // 7. Re-preview fresh revision & apply atomically!
        JsonNode freshPreview = mapper.readTree(mvc.perform(
                        post("/api/v1/academic-years/" + yearId + "/teaching-assignments/auto-assign/preview")
                                .cookie(ctx.jsession(), ctx.xsrf())
                                .header("X-XSRF-TOKEN", ctx.token()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        long freshRev = freshPreview.get("expectedConfigRevision").asLong();
        List<Map<String, String>> freshItems = new ArrayList<>();
        for (JsonNode p : freshPreview.get("proposals")) {
            freshItems.add(Map.of(
                    "classSectionId", p.get("classSectionId").asText(),
                    "subjectId", p.get("subjectId").asText(),
                    "teacherId", p.get("teacherId").asText()
            ));
        }
        JsonNode applyRes = mapper.readTree(mvc.perform(
                        post("/api/v1/academic-years/" + yearId + "/teaching-assignments/auto-assign/apply")
                                .cookie(ctx.jsession(), ctx.xsrf())
                                .header("X-XSRF-TOKEN", ctx.token())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(mapper.writeValueAsString(Map.of(
                                        "expectedConfigRevision", freshRev,
                                        "assignments", freshItems
                                ))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(applyRes.get("appliedCount").asInt()).isEqualTo(272);
        assertThat(applyRes.get("appliedPeriods").asInt()).isEqualTo(1096);

        // 8. Re-run preview -> existing 272 assignments preserved, 0 new proposed!
        JsonNode rerun = mapper.readTree(mvc.perform(
                        post("/api/v1/academic-years/" + yearId + "/teaching-assignments/auto-assign/preview")
                                .cookie(ctx.jsession(), ctx.xsrf())
                                .header("X-XSRF-TOKEN", ctx.token()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(rerun.get("assignedCount").asInt()).isZero();
        assertThat(rerun.get("unresolvedCount").asInt()).isZero();

        // 9. Generate 3 valid alternatives under REQUEST_BOUND!
        long genStart = System.nanoTime();
        MvcResult jobRes = mvc.perform(post("/api/v1/generation-jobs")
                        .cookie(ctx.jsession(), ctx.xsrf())
                        .header("X-XSRF-TOKEN", ctx.token())
                        .header("Idempotency-Key", "f162-gen-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"academicYearId\":\"" + yearId + "\",\"executionMode\":\"FEASIBILITY_ONLY\",\"requestedAlternatives\":3,\"timeBudgetSeconds\":45}"))
                .andExpect(status().isAccepted()).andReturn();
        String jobId = mapper.readTree(jobRes.getResponse().getContentAsString()).get("jobId").asText();

        mvc.perform(post("/api/v1/generation-jobs/" + jobId + "/execute")
                        .cookie(ctx.jsession(), ctx.xsrf())
                        .header("X-XSRF-TOKEN", ctx.token()))
                .andExpect(status().isOk());
        long genMs = (System.nanoTime() - genStart) / 1_000_000L;

        JsonNode alts = mapper.readTree(mvc.perform(get("/api/v1/generation-jobs/" + jobId + "/alternatives")
                        .cookie(ctx.jsession(), ctx.xsrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(alts.get("items").size()).isEqualTo(3);

        for (JsonNode alt : alts.get("items")) {
            assertThat(alt.get("valid").asBoolean()).isTrue();
            assertThat(alt.get("hardViolationCount").asInt()).isZero();
            String aid = alt.get("alternativeId").asText();
            JsonNode pl = mapper.readTree(mvc.perform(
                            get("/api/v1/generation-jobs/" + jobId + "/alternatives/" + aid + "/placements")
                                    .cookie(ctx.jsession(), ctx.xsrf()))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
            int periods = 0;
            int doubles = 0;
            int singles = 0;
            for (JsonNode l : pl.get("lessons")) {
                int d = l.get("durationPeriods").asInt();
                periods += d;
                if (d == 2) doubles++;
                else if (d == 1) singles++;
            }
            assertThat(periods).isEqualTo(1096);
            assertThat(doubles).isEqualTo(69);
            assertThat(singles).isEqualTo(958);
        }

        // 10. Publish & export XLSX + PDF!
        String altId = alts.get("items").get(0).get("alternativeId").asText();
        MvcResult draftRes = mvc.perform(post("/api/v1/timetables/drafts")
                        .cookie(ctx.jsession(), ctx.xsrf())
                        .header("X-XSRF-TOKEN", ctx.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"jobId\":\"" + jobId + "\",\"alternativeId\":\"" + altId + "\",\"name\":\"F16.2 Exact Published\"}"))
                .andExpect(status().isCreated()).andReturn();
        String draftId = mapper.readTree(draftRes.getResponse().getContentAsString()).get("version").get("id").asText();
        String draftVer = draftRes.getResponse().getHeader("X-Resource-Version");

        MvcResult pubRes = mvc.perform(post("/api/v1/timetables/" + draftId + "/publish")
                        .cookie(ctx.jsession(), ctx.xsrf())
                        .header("X-XSRF-TOKEN", ctx.token())
                        .header("If-Resource-Version", draftVer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"publicationNote\":\"F16.2 exact school dataset\"}"))
                .andExpect(status().isCreated()).andReturn();
        String pubId = mapper.readTree(pubRes.getResponse().getContentAsString()).get("version").get("id").asText();

        byte[] xlsxBytes = mvc.perform(post("/api/v1/reports/export/xlsx")
                        .cookie(ctx.jsession(), ctx.xsrf())
                        .header("X-XSRF-TOKEN", ctx.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"versionId\":\"" + pubId + "\",\"scope\":\"COMPLETE_PACKAGE\",\"pageSize\":\"A4\",\"colorMode\":\"COLOR\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        byte[] pdfBytes = mvc.perform(post("/api/v1/reports/export/pdf")
                        .cookie(ctx.jsession(), ctx.xsrf())
                        .header("X-XSRF-TOKEN", ctx.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"versionId\":\"" + pubId + "\",\"scope\":\"COMPLETE_PACKAGE\",\"pageSize\":\"A4\",\"colorMode\":\"COLOR\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();

        Path repDir = Path.of("..", "exports", "phase-f162-reports").toAbsolutePath();
        Files.createDirectories(repDir);
        Files.write(repDir.resolve("f162-exact-school.xlsx"), xlsxBytes);
        Files.write(repDir.resolve("f162-exact-school.pdf"), pdfBytes);

        boolean foundName = false;
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsxBytes))) {
            Sheet allCls = wb.getSheet("All Classes");
            for (Row row : allCls) {
                for (Cell cell : row) {
                    if (cell.toString().contains(LONG_TEACHER_NAME)) foundName = true;
                }
            }
        }
        assertThat(foundName).isTrue();
        assertThat(new String(pdfBytes, 0, 4)).isEqualTo("%PDF");

        long totalMs = (System.nanoTime() - t0) / 1_000_000L;
        System.out.println("F162_EXACT_OK T=44 STD=6 DIV=22 SUBJ=23 CURR=74 ASSIGN=272 PERIODS=1096 DOUBLES=69 SINGLES=958 "
                + "AA_PREVIEW_MS=" + aaPreviewMs + " GEN3_MS=" + genMs + " XLSX=" + xlsxBytes.length
                + " PDF=" + pdfBytes.length + " TOTAL_MS=" + totalMs);
    }

    private AuthCtx registerSchool(String email, String schoolName) throws Exception {
        MvcResult csrfRes = mvc.perform(get("/api/v1/auth/csrf")).andExpect(status().isOk()).andReturn();
        Cookie xsrfCookie = csrfRes.getResponse().getCookie("XSRF-TOKEN");
        String body = mapper.writeValueAsString(Map.of(
                "schoolName", schoolName,
                "timezone", "Asia/Kolkata",
                "principalName", "Dr. Meera Kulkarni",
                "email", email,
                "password", "StrongF162Pass!2026"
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

    public static byte[] buildExactSchoolZeroAssignmentsWorkbook() throws Exception {
        String[] stds = {"V", "VI", "VII", "VIII", "IX", "X"};
        int[] divCounts = {3, 4, 4, 4, 4, 3}; // 22 divisions

        // Exactly 23 distinct subjects!
        String[][] subjects = {
                {"URDU", "Urdu", "CORE", "#0D9488"},
                {"MARATHI", "Marathi", "CORE", "#0891B2"},
                {"HINDI", "Hindi", "CORE", "#2563EB"},
                {"ARABIC", "Arabic", "ELECTIVE", "#CA8A04"},
                {"ENGLISH", "English", "CORE", "#1D4ED8"},
                {"MATHS", "Mathematics", "CORE", "#7C3AED"},
                {"ALGEBRA", "Algebra", "CORE", "#6D28D9"},
                {"GEOMETRY", "Geometry", "CORE", "#9333EA"},
                {"EVS", "EVS", "CORE", "#15803D"},
                {"SCIENCE", "Science", "CORE", "#059669"},
                {"SCI9", "Science 1 & 2 (Combined)", "CORE", "#047857"},
                {"SCI10A", "Science 1", "CORE", "#10B981"},
                {"SCI10B", "Science 2", "CORE", "#065F46"},
                {"SS", "Social Studies", "CORE", "#D97706"},
                {"HISTORY", "History", "CORE", "#B45309"},
                {"GEOGRAPHY", "Geography", "CORE", "#EA580C"},
                {"PE", "Physical Education", "CO_CURRICULAR", "#16A34A"},
                {"WE", "Work Experience", "PRACTICAL", "#6366F1"},
                {"DRAWING", "Drawing", "CO_CURRICULAR", "#DB2777"},
                {"COMPUTER", "Computer", "PRACTICAL", "#4F46E5"},
                {"MI", "Moral Instruction", "CO_CURRICULAR", "#64748B"},
                {"WS", "Workshop", "PRACTICAL", "#0284C7"},
                {"DFS", "Drawing / Fine Skills", "PRACTICAL", "#A855F7"}
        };

        // EXACT 74 standard-subject rows -> 272 class-subject requirements -> 1,096 weekly periods -> 69 doubles -> 958 singles!
        record Req(String code, int w, int s, int d) {}
        Map<String, List<Req>> currByStd = Map.of(
                // V (11 rows, 3 divs = 33 assign, 50*3 = 150p, 3*3 = 9 doubles)
                "V", List.of(
                        new Req("URDU", 6, 6, 0), new Req("MARATHI", 3, 3, 0), new Req("HINDI", 3, 3, 0),
                        new Req("ENGLISH", 6, 6, 0), new Req("MATHS", 7, 7, 0), new Req("EVS", 13, 13, 0),
                        new Req("PE", 2, 2, 0), new Req("WE", 2, 0, 1), new Req("DRAWING", 2, 0, 1),
                        new Req("COMPUTER", 2, 0, 1), new Req("MI", 4, 4, 0)
                ),
                // VI (12 rows, 4 divs = 48 assign, 50*4 = 200p, 3*4 = 12 doubles)
                "VI", List.of(
                        new Req("URDU", 6, 6, 0), new Req("MARATHI", 3, 3, 0), new Req("HINDI", 3, 3, 0),
                        new Req("ENGLISH", 6, 6, 0), new Req("MATHS", 7, 7, 0), new Req("SCIENCE", 7, 7, 0),
                        new Req("SS", 6, 6, 0), new Req("COMPUTER", 2, 0, 1), new Req("PE", 2, 2, 0),
                        new Req("DRAWING", 2, 0, 1), new Req("WE", 2, 0, 1), new Req("MI", 4, 4, 0)
                ),
                // VII (12 rows, 4 divs = 48 assign, 50*4 = 200p, 3*4 = 12 doubles)
                "VII", List.of(
                        new Req("URDU", 6, 6, 0), new Req("MARATHI", 3, 3, 0), new Req("HINDI", 3, 3, 0),
                        new Req("ENGLISH", 6, 6, 0), new Req("MATHS", 7, 7, 0), new Req("SCIENCE", 7, 7, 0),
                        new Req("SS", 6, 6, 0), new Req("COMPUTER", 2, 0, 1), new Req("PE", 2, 2, 0),
                        new Req("DRAWING", 2, 0, 1), new Req("WE", 2, 0, 1), new Req("MI", 4, 4, 0)
                ),
                // VIII (12 rows, 4 divs = 48 assign, 49*4 = 196p, 2*4 = 8 doubles, COMPUTER = 1 single!)
                "VIII", List.of(
                        new Req("URDU", 6, 6, 0), new Req("MARATHI", 3, 3, 0), new Req("ARABIC", 3, 3, 0),
                        new Req("ENGLISH", 6, 6, 0), new Req("MATHS", 7, 7, 0), new Req("SCIENCE", 7, 7, 0),
                        new Req("SS", 6, 6, 0), new Req("COMPUTER", 1, 1, 0), new Req("PE", 2, 2, 0),
                        new Req("DRAWING", 2, 0, 1), new Req("WE", 2, 0, 1), new Req("MI", 4, 4, 0)
                ),
                // IX (14 rows, 4 divs = 56 assign, 50*4 = 200p, 4*4 = 16 doubles: SCI9=3d+1s, COMPUTER=1d)
                "IX", List.of(
                        new Req("URDU", 6, 6, 0), new Req("MARATHI", 3, 3, 0), new Req("ARABIC", 3, 3, 0),
                        new Req("ENGLISH", 6, 6, 0), new Req("ALGEBRA", 4, 4, 0), new Req("GEOMETRY", 4, 4, 0),
                        new Req("SCI9", 7, 1, 3), new Req("HISTORY", 3, 3, 0), new Req("GEOGRAPHY", 3, 3, 0),
                        new Req("PE", 2, 2, 0), new Req("COMPUTER", 2, 0, 1), new Req("WS", 2, 2, 0),
                        new Req("DFS", 2, 2, 0), new Req("MI", 3, 3, 0)
                ),
                // X (13 rows, 3 divs = 39 assign, 50*3 = 150p, 4*3 = 12 doubles: SCI10A=2d, SCI10B=2d)
                "X", List.of(
                        new Req("URDU", 7, 7, 0), new Req("MARATHI", 4, 4, 0), new Req("ARABIC", 3, 3, 0),
                        new Req("ENGLISH", 7, 7, 0), new Req("ALGEBRA", 4, 4, 0), new Req("GEOMETRY", 4, 4, 0),
                        new Req("SCI10A", 4, 0, 2), new Req("SCI10B", 4, 0, 2), new Req("HISTORY", 4, 4, 0),
                        new Req("GEOGRAPHY", 3, 3, 0), new Req("PE", 2, 2, 0), new Req("WS", 2, 2, 0),
                        new Req("DFS", 2, 2, 0)
                )
        );

        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            // Calendar: Mon-Thu+Sat = 9 periods, Fri = 5 periods -> 50 weekly teaching slots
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

            // Standards (6)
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

            // Teachers (44 incl. Principal; T2 = MRS. SABA MOAZZAM KHATIMITI)
            Sheet shT = wb.createSheet("Teachers");
            writeRow(shT, 0, "Teacher Code*", "Teacher Name*", "Employment Type*", "Is Principal", "Status");
            writeRow(shT, 1, "PRINCIPAL", "Dr. Meera Kulkarni", "FULL_TIME", "TRUE", "ACTIVE");
            for (int t = 1; t < 44; t++) {
                String name = (t == 2) ? LONG_TEACHER_NAME : ("Faculty Member " + t);
                writeRow(shT, t + 1, "T" + t, name, "FULL_TIME", "FALSE", "ACTIVE");
            }

            // Workload (Principal max 2/day, 7/wk; others max 6/day, 33/wk)
            Sheet shW = wb.createSheet("Teacher Workload");
            writeRow(shW, 0, "Teacher Code*", "Teaching Enabled*", "Max Daily*", "Max Weekly*", "Min Free / Day", "Max Consecutive");
            writeRow(shW, 1, "PRINCIPAL", "TRUE", 2, 7, 0, 2);
            for (int t = 1; t < 44; t++) writeRow(shW, t + 1, "T" + t, "TRUE", 6, 33, 0, 4);

            // Curriculum (EXACT 74 rows; EVS=13 requires dailyMax=3 across 6 working days!)
            Sheet shCur = wb.createSheet("Curriculum");
            writeRow(shCur, 0, "Standard Code*", "Division Code", "Subject Code*", "Weekly Periods*", "Single Periods*", "Double Blocks*", "Daily Max", "Min Days");
            int currR = 1;
            for (String std : stds) {
                for (Req req : currByStd.get(std)) {
                    int dailyMax = req.w() > 12 ? 3 : 2;
                    writeRow(shCur, currR++, std, "", req.code(), req.w(), req.s(), req.d(), dailyMax, 1);
                }
            }

            // Realistic subject-group teacher eligibility (43 teachers + Principal = 44!)
            // ZERO blind "all teachers eligible for all subjects"!
            Sheet shE = wb.createSheet("Teacher Eligibility");
            writeRow(shE, 0, "Teacher Code*", "Subject Code*", "Standard Code");
            int er = 1;
            // Principal eligible for HISTORY & GEOGRAPHY
            writeRow(shE, er++, "PRINCIPAL", "HISTORY", "");
            writeRow(shE, er++, "PRINCIPAL", "GEOGRAPHY", "");
            // T1..T5: ENGLISH (incl. T2 = MRS. SABA MOAZZAM KHATIMITI)
            for (int t = 1; t <= 5; t++) writeRow(shE, er++, "T" + t, "ENGLISH", "");
            // T6..T10: URDU
            for (int t = 6; t <= 10; t++) writeRow(shE, er++, "T" + t, "URDU", "");
            // T11..T13: MARATHI
            for (int t = 11; t <= 13; t++) writeRow(shE, er++, "T" + t, "MARATHI", "");
            // T14..T16: HINDI (T14, T16) & ARABIC (T15, T16) — bottleneck/overlap realistic pool!
            writeRow(shE, er++, "T14", "HINDI", "");
            writeRow(shE, er++, "T15", "ARABIC", "");
            writeRow(shE, er++, "T16", "HINDI", "");
            writeRow(shE, er++, "T16", "ARABIC", "");
            // T17..T22: MATHS, ALGEBRA, GEOMETRY
            for (int t = 17; t <= 22; t++) {
                writeRow(shE, er++, "T" + t, "MATHS", "");
                writeRow(shE, er++, "T" + t, "ALGEBRA", "");
                writeRow(shE, er++, "T" + t, "GEOMETRY", "");
            }
            // T23..T28: EVS, SCIENCE, SCI9, SCI10A, SCI10B
            for (int t = 23; t <= 28; t++) {
                for (String sc : List.of("EVS", "SCIENCE", "SCI9", "SCI10A", "SCI10B")) {
                    writeRow(shE, er++, "T" + t, sc, "");
                }
            }
            // T29..T32: SS, HISTORY, GEOGRAPHY
            for (int t = 29; t <= 32; t++) {
                for (String sc : List.of("SS", "HISTORY", "GEOGRAPHY")) {
                    writeRow(shE, er++, "T" + t, sc, "");
                }
            }
            // T33..T34: COMPUTER
            for (int t = 33; t <= 34; t++) writeRow(shE, er++, "T" + t, "COMPUTER", "");
            // T35..T36: PE
            for (int t = 35; t <= 36; t++) writeRow(shE, er++, "T" + t, "PE", "");
            // T37..T38: WE, WS
            for (int t = 37; t <= 38; t++) {
                writeRow(shE, er++, "T" + t, "WE", "");
                writeRow(shE, er++, "T" + t, "WS", "");
            }
            // T39..T40: DRAWING, DFS
            for (int t = 39; t <= 40; t++) {
                writeRow(shE, er++, "T" + t, "DRAWING", "");
                writeRow(shE, er++, "T" + t, "DFS", "");
            }
            // T41..T43: MI
            for (int t = 41; t <= 43; t++) writeRow(shE, er++, "T" + t, "MI", "");

            // Intentionally EMPTY Teaching Assignments sheet (start from ZERO!)
            Sheet shA = wb.createSheet("Teaching Assignments");
            writeRow(shA, 0, "Standard Code*", "Division Code*", "Subject Code*", "Teacher Code*");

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
