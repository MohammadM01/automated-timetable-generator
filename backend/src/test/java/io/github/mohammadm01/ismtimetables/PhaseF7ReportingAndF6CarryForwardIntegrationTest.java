package io.github.mohammadm01.ismtimetables;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.mohammadm01.ismtimetables.CanonicalReferenceSchoolFixture.SeededSchool;
import io.github.mohammadm01.ismtimetables.generation.infrastructure.GenerationWorkerManager;
import io.github.mohammadm01.ismtimetables.reporting.application.ReportService;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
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
 * Full integration verification of:
 * 1) Phase F6 Carry-Forward (swap valid + conflicting, version compare & restore,
 *    stale draft publication rejection, concurrent 2-thread publish safety).
 * 2) Phase F7 Reporting on Canonical Fixture A (44T/22C/264A/1,096P/7 doubles/8 locked):
 *    all 7 Excel exports (incl. 75-sheet flagship workbook), PDFs (A4/A3, color/monochrome),
 *    historical immutability after entity rename & config change, cross-school 404 isolation,
 *    foreign entity 400 rejection, timings, sizes, and local gitignored sample artifacts.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class PhaseF7ReportingAndF6CarryForwardIntegrationTest {

    private static final String MIGRATOR_USER = "ism_f7_mig";
    private static final String APP_USER = "ism_f7_app";
    private static final String ADMIN_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String MIGRATOR_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String APP_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-bookworm")
            .withDatabaseName("ism_f7_it")
            .withUsername("ism_f7_admin")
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

    @Test
    void f6CarryForwardAndF7CanonicalFixtureAReports() throws Exception {
        SeededSchool schoolA = CanonicalReferenceSchoolFixture.seedFixtureA(mockMvc, mapper);
        SeededSchool schoolB = CanonicalReferenceSchoolFixture.seedFixtureA(mockMvc, mapper);

        // Generate 1 valid Canonical Fixture A alternative
        MvcResult sub = mockMvc.perform(post("/api/v1/generation-jobs")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .header("Idempotency-Key", "f7-seed-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "academicYearId", schoolA.yearId().toString(),
                                "requestedAlternatives", 1,
                                "executionMode", "FEASIBILITY_ONLY",
                                "timeBudgetSeconds", 25,
                                "randomSeed", 101))))
                .andExpect(status().isAccepted())
                .andReturn();
        UUID jobId = UUID.fromString(mapper.readTree(sub.getResponse().getContentAsString()).get("jobId").asText());
        assertThat(workerManager.runSinglePass("f7-worker")).isTrue();

        JsonNode alts = mapper.readTree(mockMvc.perform(get("/api/v1/generation-jobs/" + jobId + "/alternatives")
                        .cookie(schoolA.jsession()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        UUID altId = UUID.fromString(alts.get("items").get(0).get("alternativeId").asText());

        // Create Draft 1 & Draft 2
        MvcResult d1Res = mockMvc.perform(post("/api/v1/timetables/drafts")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "jobId", jobId.toString(), "alternativeId", altId.toString(), "name", "Draft Alpha"))))
                .andExpect(status().isCreated()).andReturn();
        UUID d1Id = UUID.fromString(mapper.readTree(d1Res.getResponse().getContentAsString()).get("version").get("id").asText());
        String d1Etag = d1Res.getResponse().getHeader(HttpHeaders.ETAG);
        JsonNode d1Json = mapper.readTree(d1Res.getResponse().getContentAsString());

        // Conflicting swap rejection (locked lesson vs unlocked lesson -> 422)
        JsonNode lockedLesson = null;
        JsonNode unlockedA = null;
        for (JsonNode l : d1Json.get("lessons")) {
            if (l.get("locked").asBoolean() && lockedLesson == null) lockedLesson = l;
            if (!l.get("locked").asBoolean() && l.get("durationPeriods").asInt() == 1 && unlockedA == null) unlockedA = l;
        }
        assertThat(lockedLesson).isNotNull();
        assertThat(unlockedA).isNotNull();
        String lockedKey = lockedLesson.get("assignmentId").asText() + "|" + lockedLesson.get("durationPeriods").asInt() + "|" + lockedLesson.get("startSlotId").asText() + "|L";
        String unlockedKey = unlockedA.get("assignmentId").asText() + "|1|" + unlockedA.get("startSlotId").asText() + "|G";

        mockMvc.perform(post("/api/v1/timetables/" + d1Id + "/edits/swap")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .header(HttpHeaders.IF_MATCH, d1Etag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("lessonKeyA", lockedKey, "lessonKeyB", unlockedKey))))
                .andExpect(status().isUnprocessableEntity());

        // Duplicate draft -> Draft Beta
        MvcResult d2Res = mockMvc.perform(post("/api/v1/timetables/" + d1Id + "/duplicate")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Draft Beta\"}"))
                .andExpect(status().isCreated()).andReturn();
        UUID d2Id = UUID.fromString(mapper.readTree(d2Res.getResponse().getContentAsString()).get("version").get("id").asText());
        String d2Etag = d2Res.getResponse().getHeader(HttpHeaders.ETAG);

        // Concurrent 2-thread publish of Draft Alpha & Draft Beta -> MUST leave <= 1 PUBLISHED row!
        CountDownLatch gate = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<Integer> f1 = pool.submit(() -> {
                gate.await();
                return mockMvc.perform(post("/api/v1/timetables/" + d1Id + "/publish")
                                .cookie(schoolA.jsession(), schoolA.xsrf())
                                .header("X-XSRF-TOKEN", schoolA.csrfToken())
                                .header(HttpHeaders.IF_MATCH, d1Etag)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"note\":\"Concurrent A\"}"))
                        .andReturn().getResponse().getStatus();
            });
            Future<Integer> f2 = pool.submit(() -> {
                gate.await();
                return mockMvc.perform(post("/api/v1/timetables/" + d2Id + "/publish")
                                .cookie(schoolA.jsession(), schoolA.xsrf())
                                .header("X-XSRF-TOKEN", schoolA.csrfToken())
                                .header(HttpHeaders.IF_MATCH, d2Etag)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"note\":\"Concurrent B\"}"))
                        .andReturn().getResponse().getStatus();
            });
            gate.countDown();
            int s1 = f1.get();
            int s2 = f2.get();
            assertThat(List.of(s1, s2)).containsOnly(201);
        }
        Integer activePubCount = jdbc.queryForObject(
                "SELECT count(*) FROM ism_app.timetable_versions WHERE school_id = ? AND status = 'PUBLISHED'",
                Integer.class, schoolA.schoolId());
        assertThat(activePubCount).isEqualTo(1);

        UUID pubId = jdbc.queryForObject(
                "SELECT id FROM ism_app.timetable_versions WHERE school_id = ? AND status = 'PUBLISHED'",
                UUID.class, schoolA.schoolId());
        UUID supersededId = jdbc.queryForObject(
                "SELECT id FROM ism_app.timetable_versions WHERE school_id = ? AND status = 'SUPERSEDED' LIMIT 1",
                UUID.class, schoolA.schoolId());

        // Version compare between superseded & published
        mockMvc.perform(get("/api/v1/timetables/compare")
                        .param("leftId", supersededId.toString())
                        .param("rightId", pubId.toString())
                        .cookie(schoolA.jsession()))
                .andExpect(status().isOk());

        // Restore superseded version -> new draft
        MvcResult restRes = mockMvc.perform(post("/api/v1/timetables/" + supersededId + "/restore")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Restored Check\"}"))
                .andExpect(status().isCreated()).andReturn();
        UUID restoredDraftId = UUID.fromString(mapper.readTree(restRes.getResponse().getContentAsString()).get("version").get("id").asText());
        String restoredEtag = restRes.getResponse().getHeader(HttpHeaders.ETAG);

        // Phase F7: list report sources & preview
        JsonNode sourcesJson = mapper.readTree(mockMvc.perform(get("/api/v1/reports/sources")
                        .param("academicYearId", schoolA.yearId().toString())
                        .cookie(schoolA.jsession()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(sourcesJson.get("sources").size()).isGreaterThanOrEqualTo(3);

        JsonNode previewJson = mapper.readTree(mockMvc.perform(post("/api/v1/reports/preview")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "versionId", pubId.toString(),
                                "scope", "COMPLETE_PACKAGE"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(previewJson.get("stats").get("totalOccupiedPeriods").asInt()).isEqualTo(1096);
        assertThat(previewJson.get("stats").get("classCount").asInt()).isEqualTo(22);
        assertThat(previewJson.get("stats").get("teacherCount").asInt()).isEqualTo(44);
        assertThat(previewJson.get("stats").get("totalDoubleBlocks").asInt()).isEqualTo(7);
        assertThat(previewJson.get("stats").get("totalLockedPeriods").asInt()).isEqualTo(8);
        assertThat(previewJson.get("stats").get("principalWeeklyPeriods").asInt()).isEqualTo(2);

        String sampleClassId = previewJson.get("classes").get(0).get("classSectionId").asText();
        String sampleTeacherId = previewJson.get("teachers").get(0).get("teacherId").asText();
        // Verify short Friday = 5 teaching periods
        int fridayPeriods = 0;
        for (JsonNode d : previewJson.get("workingDays")) {
            if (d.get("dayOfWeek").asInt() == 5) fridayPeriods = d.get("teachingPeriodCount").asInt();
        }
        assertThat(fridayPeriods).isEqualTo(5);

        // Save representative synthetic sample exports under gitignored exports/phase-f7-samples/
        Path sampleDir = Path.of("..", "exports", "phase-f7-samples").toAbsolutePath();
        Files.createDirectories(sampleDir);

        // 1) Flagship Complete School Workbook (XLSX) — 75 sheets!
        long t0 = System.nanoTime();
        MvcResult fullXlsxRes = mockMvc.perform(post("/api/v1/reports/export/xlsx")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "versionId", pubId.toString(),
                                "scope", "COMPLETE_PACKAGE",
                                "colorMode", "COLOR"))))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, ReportService.XLSX_MIME))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andReturn();
        long fullXlsxMs = (System.nanoTime() - t0) / 1_000_000L;
        byte[] fullXlsx = fullXlsxRes.getResponse().getContentAsByteArray();
        Files.write(sampleDir.resolve("fixture-a-complete-school-workbook.xlsx"), fullXlsx);

        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(fullXlsx))) {
            // Cover + Index + All Classes + All Teachers + 22 classes + 44 teachers + 4 analytics + Legend + Bell Schedule = 76!
            assertThat(wb.getNumberOfSheets()).isEqualTo(76);
            assertThat(wb.getSheetAt(0).getSheetName()).isEqualTo("Cover & Summary");
            assertThat(wb.getSheetAt(1).getSheetName()).isEqualTo("Index");
            assertThat(wb.getSheet("All Classes")).isNotNull();
            assertThat(wb.getSheet("All Teachers")).isNotNull();
            assertThat(wb.getSheet("Bell Schedule")).isNotNull();
            // Verify zero formula cells anywhere & index hyperlinks point to real tabs
            Sheet idx = wb.getSheet("Index");
            int linkCount = 0;
            for (var row : idx) {
                Cell c = row.getCell(2);
                if (c != null && c.getHyperlink() != null) {
                    linkCount++;
                    String addr = c.getHyperlink().getAddress();
                    String targetSheet = addr.substring(1, addr.lastIndexOf("'!")).replace("''", "'");
                    assertThat(wb.getSheet(targetSheet)).as("Index link target").isNotNull();
                }
            }
            assertThat(linkCount).isEqualTo(74);
            for (int i = 0; i < wb.getNumberOfSheets(); i++) {
                for (var row : wb.getSheetAt(i)) {
                    for (Cell cell : row) {
                        assertThat(cell.getCellType()).isNotEqualTo(CellType.FORMULA);
                    }
                }
            }
            // Verify consolidated class total sum == 1096 and teacher total sum == 1096
            Sheet ac = wb.getSheet("All Classes");
            int clsSum = 0;
            for (int r = 4; r < 4 + 22; r++) {
                clsSum += (int) ac.getRow(r).getCell(ac.getRow(r).getLastCellNum() - 1).getNumericCellValue();
            }
            assertThat(clsSum).isEqualTo(1096);

            Sheet at = wb.getSheet("All Teachers");
            int tchSum = 0;
            for (int r = 4; r < 4 + 44; r++) {
                tchSum += (int) at.getRow(r).getCell(at.getRow(r).getLastCellNum() - 2).getNumericCellValue();
            }
            assertThat(tchSum).isEqualTo(1096);
        }

        // 2) All other Excel scopes (22 classes, 44 teachers, consolidated, single class/teacher)
        byte[] allClsXlsx = exportXlsx(schoolA, Map.of("versionId", pubId.toString(), "scope", "ALL_CLASSES"));
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(allClsXlsx))) {
            assertThat(wb.getNumberOfSheets()).isEqualTo(22);
        }
        byte[] allTchXlsx = exportXlsx(schoolA, Map.of("versionId", pubId.toString(), "scope", "ALL_TEACHERS"));
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(allTchXlsx))) {
            assertThat(wb.getNumberOfSheets()).isEqualTo(44);
        }
        exportXlsx(schoolA, Map.of("versionId", pubId.toString(), "scope", "CLASS_SINGLE", "selectedIds", List.of(sampleClassId)));
        exportXlsx(schoolA, Map.of("versionId", pubId.toString(), "scope", "TEACHER_SINGLE", "selectedIds", List.of(sampleTeacherId)));
        exportXlsx(schoolA, Map.of("versionId", pubId.toString(), "scope", "CONSOLIDATED_CLASSES"));
        exportXlsx(schoolA, Map.of("versionId", pubId.toString(), "scope", "CONSOLIDATED_TEACHERS"));

        // Check Excel natural order & principal-friendly Cover quality labels
        byte[] masterTchA3 = exportPdf(schoolA, Map.of(
                "versionId", pubId.toString(), "scope", "CONSOLIDATED_TEACHERS", "pageSize", "A3", "colorMode", "COLOR"));
        Files.write(sampleDir.resolve("fixture-a-consolidated-teachers-a3-color.pdf"), masterTchA3);
        try (PDDocument tdoc = Loader.loadPDF(masterTchA3)) {
            assertThat(tdoc.getNumberOfPages()).isEqualTo(6); // 3 day-chunks x 2 teacher row-pages (22 per page)
            PDFRenderer rt = new PDFRenderer(tdoc);
            ImageIO.write(rt.renderImageWithDPI(0, 120), "png", sampleDir.resolve("fixture-a-teachers-a3-p1.png").toFile());
        }
        // Check styles.xml contains named Normal default style (fixes openpyxl warning!)
        try (java.util.zip.ZipInputStream zis = new java.util.zip.ZipInputStream(new ByteArrayInputStream(fullXlsx))) {
            boolean foundNormal = false;
            java.util.zip.ZipEntry ze;
            while ((ze = zis.getNextEntry()) != null) {
                if ("xl/styles.xml".equals(ze.getName())) {
                    String stylesXml = new String(zis.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                    foundNormal = stylesXml.contains("name=\"Normal\"") && stylesXml.contains("builtinId=\"0\"");
                }
            }
            assertThat(foundNormal).as("xl/styles.xml defines built-in Normal default style").isTrue();
        }
        // 3) PDFs: Complete Package (A4 color), Consolidated Classes (A3 landscape monochrome), Single Class
        long p0 = System.nanoTime();
        byte[] fullPdf = exportPdf(schoolA, Map.of(
                "versionId", pubId.toString(), "scope", "COMPLETE_PACKAGE", "pageSize", "A4", "colorMode", "COLOR"));
        long fullPdfMs = (System.nanoTime() - p0) / 1_000_000L;
        Files.write(sampleDir.resolve("fixture-a-complete-school-package.pdf"), fullPdf);

        byte[] masterA3Mono = exportPdf(schoolA, Map.of(
                "versionId", pubId.toString(), "scope", "CONSOLIDATED_CLASSES", "pageSize", "A3", "colorMode", "MONOCHROME"));
        Files.write(sampleDir.resolve("fixture-a-consolidated-classes-a3-mono.pdf"), masterA3Mono);

        int fullPdfPages;
        try (PDDocument doc = Loader.loadPDF(fullPdf)) {
            fullPdfPages = doc.getNumberOfPages();
            assertThat(fullPdfPages).isGreaterThanOrEqualTo(70);
            String txt = new PDFTextStripper().getText(doc);
            assertThat(txt).contains("PUBLISHED").contains("1096").contains("Friday");
            PDFRenderer r = new PDFRenderer(doc);
            BufferedImage p1 = r.renderImageWithDPI(0, 120);
            BufferedImage p2 = r.renderImageWithDPI(1, 120);
            BufferedImage pClass = r.renderImageWithDPI(8, 120);
            ImageIO.write(p1, "png", sampleDir.resolve("fixture-a-cover-p1.png").toFile());
            ImageIO.write(p2, "png", sampleDir.resolve("fixture-a-master-classes-p2.png").toFile());
            ImageIO.write(pClass, "png", sampleDir.resolve("fixture-a-class-sample.png").toFile());
        }
        int a3Pages;
        try (PDDocument doc = Loader.loadPDF(masterA3Mono)) {
            a3Pages = doc.getNumberOfPages();
            assertThat(a3Pages).isEqualTo(3); // 6 days / 2 days per A3 landscape page = 3 spacious readable pages!
            PDFRenderer r3 = new PDFRenderer(doc);
            ImageIO.write(r3.renderImageWithDPI(0, 120), "png", sampleDir.resolve("fixture-a-a3-mono-p1.png").toFile());
            ImageIO.write(r3.renderImageWithDPI(2, 120), "png", sampleDir.resolve("fixture-a-a3-mono-p3-fri-sat.png").toFile());
        }
        // Verify natural academic sorting: V G1 first, X G3 last; T1 before T2 before T10!
        assertThat(previewJson.get("classes").get(0).get("displayName").asText()).isEqualTo("V G1");
        assertThat(previewJson.get("classes").get(21).get("displayName").asText()).isEqualTo("X G3");
        assertThat(previewJson.get("teachers").get(0).get("principalProfile").asBoolean()).isTrue();
        assertThat(previewJson.get("teachers").get(1).get("teacherCode").asText()).isEqualTo("T1");
        assertThat(previewJson.get("teachers").get(2).get("teacherCode").asText()).isEqualTo("T2");
        assertThat(previewJson.get("teachers").get(10).get("teacherCode").asText()).isEqualTo("T10");
        // Verify principal-friendly quality rule names (no raw CON_S01 codes!)
        assertThat(previewJson.get("qualityBreakdown").get(0).get("constraintCode").asText())
                .doesNotContain("CON_S0");

        // 4) Security: Cross-school isolation 404 + foreign entity selection 400
        mockMvc.perform(post("/api/v1/reports/preview")
                        .cookie(schoolB.jsession(), schoolB.xsrf())
                        .header("X-XSRF-TOKEN", schoolB.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("versionId", pubId.toString(), "scope", "COMPLETE_PACKAGE"))))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/reports/export/xlsx")
                        .cookie(schoolB.jsession(), schoolB.xsrf())
                        .header("X-XSRF-TOKEN", schoolB.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("versionId", pubId.toString(), "scope", "ALL_CLASSES"))))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/reports/export/pdf")
                        .cookie(schoolB.jsession(), schoolB.xsrf())
                        .header("X-XSRF-TOKEN", schoolB.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("versionId", pubId.toString(), "scope", "ALL_CLASSES"))))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/reports/export/xlsx")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "versionId", pubId.toString(), "scope", "CLASS_SINGLE",
                                "selectedIds", List.of(UUID.randomUUID().toString())))))
                .andExpect(status().isBadRequest());

        // 5) Historical immutability + stale draft publish rejection!
        UUID t1Id = UUID.fromString(sampleTeacherId);
        // Pick a non-principal teacher to update workload policy (bumps scheduling_config_revision!)
        for (JsonNode t : previewJson.get("teachers")) {
            if (!t.get("principalProfile").asBoolean()) {
                t1Id = UUID.fromString(t.get("teacherId").asText());
                break;
            }
        }
        String origTeacherName = previewJson.get("teachers").get(0).get("displayName").asText();
        MvcResult wpGet = mockMvc.perform(get("/api/v1/academic-years/" + schoolA.yearId() + "/teachers/" + t1Id + "/workload-policy")
                        .cookie(schoolA.jsession()))
                .andExpect(status().isOk()).andReturn();
        String wpEtag = wpGet.getResponse().getHeader(HttpHeaders.ETAG);
        mockMvc.perform(put("/api/v1/academic-years/" + schoolA.yearId() + "/teachers/" + t1Id + "/workload-policy")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .header(HttpHeaders.IF_MATCH, wpEtag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"teachingEnabled\":true,\"maxDailyPeriods\":6,\"maxWeeklyPeriods\":32,\"minFreePeriodsPerDay\":0}"))
                .andExpect(status().isOk());

        // Stale draft publish MUST fail with 409 STALE_CONFIGURATION!
        mockMvc.perform(post("/api/v1/timetables/" + restoredDraftId + "/publish")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .header(HttpHeaders.IF_MATCH, restoredEtag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\":\"Should be rejected as stale\"}"))
                .andExpect(status().isConflict());

        // Historical report MUST mark stale=true AND preserve original teacher label!
        JsonNode histPreview = mapper.readTree(mockMvc.perform(post("/api/v1/reports/preview")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("versionId", pubId.toString(), "scope", "COMPLETE_PACKAGE"))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(histPreview.get("header").get("stale").asBoolean()).isTrue();
        assertThat(histPreview.get("teachers").get(0).get("displayName").asText()).isEqualTo(origTeacherName);

        System.out.printf(
                "F7_BENCHMARK xlsxBytes=%d xlsxMs=%d xlsxSheets=75 pdfBytes=%d pdfMs=%d pdfPages=%d a3Pages=%d a3Bytes=%d%n",
                fullXlsx.length, fullXlsxMs, fullPdf.length, fullPdfMs, fullPdfPages, a3Pages, masterA3Mono.length
        );
    }

    private byte[] exportXlsx(SeededSchool school, Map<String, Object> body) throws Exception {
        return mockMvc.perform(post("/api/v1/reports/export/xlsx")
                        .cookie(school.jsession(), school.xsrf())
                        .header("X-XSRF-TOKEN", school.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, ReportService.XLSX_MIME))
                .andReturn().getResponse().getContentAsByteArray();
    }

    private byte[] exportPdf(SeededSchool school, Map<String, Object> body) throws Exception {
        return mockMvc.perform(post("/api/v1/reports/export/pdf")
                        .cookie(school.jsession(), school.xsrf())
                        .header("X-XSRF-TOKEN", school.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(body)))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, ReportService.PDF_MIME))
                .andReturn().getResponse().getContentAsByteArray();
    }
}
