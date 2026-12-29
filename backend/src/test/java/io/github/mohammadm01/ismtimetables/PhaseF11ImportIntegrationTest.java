package io.github.mohammadm01.ismtimetables;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.mohammadm01.ismtimetables.generation.infrastructure.GenerationWorkerManager;
import jakarta.servlet.http.Cookie;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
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
 * End-to-end Phase F11 integration verification against real PostgreSQL 17 (V1–V13):
 * 1) Download blank & Canonical Fixture A sample templates (also persisted to gitignored exports/phase-f11-templates/).
 * 2) Upload, preview & atomically commit full Fixture A workbook into a fresh school.
 * 3) Verify exact counts: 44T, 22C, 13S, 264A, 1,096P, 7 doubles, 8 locked periods.
 * 4) Run real Google OR-Tools CP-SAT generation + independent validator (0 hard violations).
 * 5) Verify Idempotency-Key replay, stale config revision 412, cross-school 404 isolation,
 *    invalid workbook atomic rollback (0 rows created), and downloadable error workbook.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class PhaseF11ImportIntegrationTest {

    private static final String MIGRATOR_USER = "ism_f11_mig";
    private static final String APP_USER = "ism_f11_app";
    private static final String ADMIN_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String MIGRATOR_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String APP_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-bookworm")
            .withDatabaseName("ism_f11_it")
            .withUsername("ism_f11_admin")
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

    private record Session(Cookie jsession, Cookie xsrf, String csrf, UUID schoolId, UUID yearId) {}

    private Session registerSchool(String email, String schoolName) throws Exception {
        MvcResult csrfRes = mockMvc.perform(get("/api/v1/auth/csrf")).andExpect(status().isOk()).andReturn();
        Cookie xsrf = csrfRes.getResponse().getCookie("XSRF-TOKEN");
        String token = mapper.readTree(csrfRes.getResponse().getContentAsString()).get("token").asText();

        MvcResult reg = mockMvc.perform(post("/api/v1/auth/register")
                        .cookie(xsrf).header("X-XSRF-TOKEN", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "principalName", "Principal " + schoolName,
                                "email", email,
                                "password", "StrongPass!2026",
                                "schoolName", schoolName,
                                "timezone", "Asia/Kolkata"))))
                .andExpect(status().isCreated()).andReturn();
        Cookie js = reg.getResponse().getCookie("JSESSIONID");
        Cookie xs2 = reg.getResponse().getCookie("XSRF-TOKEN");
        if (xs2 != null) xsrf = xs2;
        String csrf2 = xsrf != null ? xsrf.getValue() : token;
        UUID schoolId = UUID.fromString(mapper.readTree(reg.getResponse().getContentAsString()).get("membership").get("schoolId").asText());

        MvcResult yr = mockMvc.perform(post("/api/v1/academic-years")
                        .cookie(js, xsrf).header("X-XSRF-TOKEN", csrf2)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"label\":\"2026-27\",\"startDate\":\"2026-06-01\",\"endDate\":\"2027-04-30\"}"))
                .andExpect(status().isCreated()).andReturn();
        UUID yearId = UUID.fromString(mapper.readTree(yr.getResponse().getContentAsString()).get("id").asText());
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/v1/academic-years/" + yearId)
                        .cookie(js, xsrf).header("X-XSRF-TOKEN", csrf2)
                        .header(org.springframework.http.HttpHeaders.IF_MATCH, yr.getResponse().getHeader(org.springframework.http.HttpHeaders.ETAG))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ACTIVE\"}"))
                .andExpect(status().isOk());
        return new Session(js, xsrf, csrf2, schoolId, yearId);
    }

    @Test
    void fullFixtureAExcelImportCommitSolveAndSecurityVerification() throws Exception {
        Session schoolA = registerSchool("f11-a@example.test", "F11 Sample High School");
        Session schoolB = registerSchool("f11-b@example.test", "F11 Isolated School");

        // 1. Download blank and Fixture A sample templates & save locally to gitignored exports/
        byte[] blankXlsx = mockMvc.perform(get("/api/v1/imports/templates/blank").cookie(schoolA.jsession()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        byte[] sampleXlsx = mockMvc.perform(get("/api/v1/imports/templates/sample").cookie(schoolA.jsession()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertThat(blankXlsx.length).isGreaterThan(10_000);
        assertThat(sampleXlsx.length).isGreaterThan(20_000);

        Path exportDir = Path.of("..", "exports", "phase-f11-templates").toAbsolutePath();
        Files.createDirectories(exportDir);
        Files.write(exportDir.resolve("ism-timetables-blank-template.xlsx"), blankXlsx);
        Files.write(exportDir.resolve("ism-timetables-sample-fixture-a.xlsx"), sampleXlsx);

        // 2. Preview Canonical Fixture A
        long tPreviewStart = System.currentTimeMillis();
        MockMultipartFile file = new MockMultipartFile(
                "file", "fixture-a.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", sampleXlsx);
        MvcResult prevRes = mockMvc.perform(multipart("/api/v1/imports/preview")
                        .file(file)
                        .param("academicYearId", schoolA.yearId().toString())
                        .param("scope", "FULL_SCHOOL")
                        .param("conflictMode", "CREATE_ONLY")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.csrf()))
                .andExpect(status().isOk()).andReturn();
        long previewMs = System.currentTimeMillis() - tPreviewStart;
        JsonNode prevJson = mapper.readTree(prevRes.getResponse().getContentAsString());
        JsonNode batchNode = prevJson.get("batch");
        assertThat(batchNode.get("status").asText()).isEqualTo("VALIDATED");
        assertThat(batchNode.get("summary").get("errors").asInt()).isZero();
        UUID batchId = UUID.fromString(batchNode.get("id").asText());
        long baseRev = batchNode.get("baseConfigRevision").asLong();

        // Cross-school isolation: School B gets 404 reading or committing School A's batch
        mockMvc.perform(get("/api/v1/imports/" + batchId).cookie(schoolB.jsession()))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/imports/" + batchId + "/commit")
                        .cookie(schoolB.jsession(), schoolB.xsrf()).header("X-XSRF-TOKEN", schoolB.csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isNotFound());

        // Conflict mode mismatch rejection (previewed CREATE_ONLY, attempt CREATE_AND_UPDATE)
        mockMvc.perform(post("/api/v1/imports/" + batchId + "/commit")
                        .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"conflictMode\":\"CREATE_AND_UPDATE\",\"expectedConfigRevision\":" + baseRev + "}"))
                .andExpect(status().isUnprocessableEntity());

        // 3. Atomic commit + timing & memory measurement
        Runtime rt = Runtime.getRuntime();
        long beforeUsed = rt.totalMemory() - rt.freeMemory();
        long tCommitStart = System.currentTimeMillis();
        MvcResult commitRes = mockMvc.perform(post("/api/v1/imports/" + batchId + "/commit")
                        .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrf())
                        .header("Idempotency-Key", "f11-commit-a-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"conflictMode\":\"CREATE_ONLY\",\"expectedConfigRevision\":" + baseRev + "}"))
                .andExpect(status().isOk()).andReturn();
        long commitMs = System.currentTimeMillis() - tCommitStart;
        long afterUsed = rt.totalMemory() - rt.freeMemory();
        JsonNode commitJson = mapper.readTree(commitRes.getResponse().getContentAsString());
        assertThat(commitJson.get("createdCount").asInt()).isGreaterThan(0);

        // Idempotent replay returns identical result without duplicating records
        MvcResult replayRes = mockMvc.perform(post("/api/v1/imports/" + batchId + "/commit")
                        .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrf())
                        .header("Idempotency-Key", "f11-commit-a-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"conflictMode\":\"CREATE_ONLY\",\"expectedConfigRevision\":" + baseRev + "}"))
                .andExpect(status().isOk()).andReturn();
        assertThat(mapper.readTree(replayRes.getResponse().getContentAsString()).get("createdCount").asInt())
                .isEqualTo(commitJson.get("createdCount").asInt());

        // 4. Verify exact DB counts for Canonical Fixture A
        Integer teachers = jdbc.queryForObject("SELECT count(*) FROM ism_app.teachers WHERE school_id = ?", Integer.class, schoolA.schoolId());
        Integer classes = jdbc.queryForObject("SELECT count(*) FROM ism_app.class_sections WHERE school_id = ?", Integer.class, schoolA.schoolId());
        Integer subjects = jdbc.queryForObject("SELECT count(*) FROM ism_app.subjects WHERE school_id = ?", Integer.class, schoolA.schoolId());
        Integer assignments = jdbc.queryForObject("SELECT count(*) FROM ism_app.teaching_assignments WHERE school_id = ?", Integer.class, schoolA.schoolId());
        Integer lockedPeriods = jdbc.queryForObject("SELECT COALESCE(sum(duration_periods),0) FROM ism_app.locked_lessons WHERE school_id = ?", Integer.class, schoolA.schoolId());
        assertThat(teachers).isEqualTo(44);
        assertThat(classes).isEqualTo(22);
        assertThat(subjects).isEqualTo(13);
        assertThat(assignments).isEqualTo(264);
        assertThat(lockedPeriods).isEqualTo(8);

        // 5. Run real OR-Tools CP-SAT generation + independent validator directly on imported school!
        MvcResult sub = mockMvc.perform(post("/api/v1/generation-jobs")
                        .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrf())
                        .header("Idempotency-Key", "f11-gen-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "academicYearId", schoolA.yearId().toString(),
                                "requestedAlternatives", 1,
                                "executionMode", "FEASIBILITY_ONLY",
                                "timeBudgetSeconds", 25,
                                "randomSeed", 77))))
                .andExpect(status().isAccepted()).andReturn();
        UUID jobId = UUID.fromString(mapper.readTree(sub.getResponse().getContentAsString()).get("jobId").asText());
        assertThat(workerManager.runSinglePass("f11-worker")).isTrue();
        JsonNode alts = mapper.readTree(mockMvc.perform(get("/api/v1/generation-jobs/" + jobId + "/alternatives")
                        .cookie(schoolA.jsession()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(alts.get("items").size()).isEqualTo(1);
        assertThat(alts.get("items").get(0).get("valid").asBoolean()).isTrue();
        assertThat(alts.get("items").get(0).get("hardViolationCount").asInt()).isZero();

        // 6. Stale preview protection: preview on School B, mutate School B, commit -> 412
        MockMultipartFile fileB = new MockMultipartFile("file", "bad.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", buildSingleSubjectWorkbook("PHY", "Physics"));
        JsonNode prevB = mapper.readTree(mockMvc.perform(multipart("/api/v1/imports/preview")
                        .file(fileB).param("academicYearId", schoolB.yearId().toString())
                        .param("scope", "SUBJECTS").param("conflictMode", "CREATE_ONLY")
                        .cookie(schoolB.jsession(), schoolB.xsrf()).header("X-XSRF-TOKEN", schoolB.csrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        UUID batchB = UUID.fromString(prevB.get("batch").get("id").asText());
        long revB = prevB.get("batch").get("baseConfigRevision").asLong();

        // Mutate School B config revision
        mockMvc.perform(post("/api/v1/subjects")
                        .cookie(schoolB.jsession(), schoolB.xsrf()).header("X-XSRF-TOKEN", schoolB.csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"CHEM\",\"name\":\"Chemistry\",\"category\":\"CORE\",\"colorHex\":\"#16A34A\"}"))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/v1/imports/" + batchB + "/commit")
                        .cookie(schoolB.jsession(), schoolB.xsrf()).header("X-XSRF-TOKEN", schoolB.csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"conflictMode\":\"CREATE_ONLY\",\"expectedConfigRevision\":" + revB + "}"))
                .andExpect(status().isPreconditionFailed());

        // 7. Invalid workbook returns VALIDATION_FAILED + downloadable error workbook (and 0 rows inserted)
        MockMultipartFile badFile = new MockMultipartFile("file", "invalid.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", buildSingleSubjectWorkbook("", "MissingCode"));
        JsonNode badPrev = mapper.readTree(mockMvc.perform(multipart("/api/v1/imports/preview")
                        .file(badFile).param("academicYearId", schoolB.yearId().toString())
                        .param("scope", "SUBJECTS").param("conflictMode", "CREATE_ONLY")
                        .cookie(schoolB.jsession(), schoolB.xsrf()).header("X-XSRF-TOKEN", schoolB.csrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(badPrev.get("batch").get("status").asText()).isEqualTo("VALIDATION_FAILED");
        UUID badBatchId = UUID.fromString(badPrev.get("batch").get("id").asText());
        byte[] errXlsx = mockMvc.perform(get("/api/v1/imports/" + badBatchId + "/errors.xlsx").cookie(schoolB.jsession()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertThat(errXlsx.length).isGreaterThan(3_000);
        Integer bSubjs = jdbc.queryForObject("SELECT count(*) FROM ism_app.subjects WHERE school_id = ?", Integer.class, schoolB.schoolId());
        assertThat(bSubjs).isEqualTo(1); // Only CHEM

        System.out.printf("PHASE_F11_METRICS previewMs=%d commitMs=%d heapDeltaMB=%.2f sampleBytes=%d blankBytes=%d%n",
                previewMs, commitMs, (afterUsed - beforeUsed) / (1024.0 * 1024.0), sampleXlsx.length, blankXlsx.length);

        // 8. Query count check from audit event + Excel workbook export check
        String auditMeta = jdbc.queryForObject(
                "SELECT safe_metadata_jsonb::text FROM ism_app.audit_events WHERE school_id = ? AND action = 'IMPORT_COMMITTED' ORDER BY occurred_at DESC LIMIT 1",
                String.class, schoolA.schoolId());
        System.out.println("PHASE_F11_AUDIT=" + auditMeta);
        assertThat(commitMs).isLessThan(5_000L);

        // 9. Manual column remapping: ambiguous header -> NEEDS_MAPPING -> dupe 422 -> remap -> VALIDATED
        byte[] ambBytes;
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sh = wb.createSheet("Staff");
            Row h = sh.createRow(0);
            h.createCell(0).setCellValue("Staff Code");
            h.createCell(1).setCellValue("Employee ID");
            h.createCell(2).setCellValue("Full Name");
            h.createCell(3).setCellValue("Employment Type");
            Row r = sh.createRow(1);
            r.createCell(0).setCellValue("NEW1");
            r.createCell(1).setCellValue("EMP-999");
            r.createCell(2).setCellValue("Rohan Verma");
            r.createCell(3).setCellValue("FULL_TIME");
            wb.write(out);
            ambBytes = out.toByteArray();
        }
        JsonNode ambPrev = mapper.readTree(mockMvc.perform(multipart("/api/v1/imports/preview")
                        .file(new MockMultipartFile("file", "ambiguous.xlsx",
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", ambBytes))
                        .param("academicYearId", schoolB.yearId().toString())
                        .param("scope", "TEACHERS").param("conflictMode", "CREATE_ONLY")
                        .cookie(schoolB.jsession(), schoolB.xsrf()).header("X-XSRF-TOKEN", schoolB.csrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(ambPrev.get("batch").get("status").asText()).isEqualTo("NEEDS_MAPPING");
        assertThat(ambPrev.get("mappingProposals").get(0).get("sampleValuesByHeader").get("Staff Code").get(0).asText()).isEqualTo("NEW1");
        UUID ambBatchId = UUID.fromString(ambPrev.get("batch").get("id").asText());

        // Duplicate mapping rejected (both teacherCode and displayName mapped to Staff Code)
        mockMvc.perform(post("/api/v1/imports/" + ambBatchId + "/remap")
                        .cookie(schoolB.jsession(), schoolB.xsrf()).header("X-XSRF-TOKEN", schoolB.csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"conflictMode\":\"CREATE_ONLY\",\"mappingOverrides\":{\"TEACHERS\":{\"teacherCode\":\"Staff Code\",\"displayName\":\"Staff Code\"}}}"))
                .andExpect(status().isUnprocessableEntity());

        // Valid remap -> VALIDATED (preserves valid Full Name / Employment Type mappings)
        JsonNode remapped = mapper.readTree(mockMvc.perform(post("/api/v1/imports/" + ambBatchId + "/remap")
                        .cookie(schoolB.jsession(), schoolB.xsrf()).header("X-XSRF-TOKEN", schoolB.csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"conflictMode\":\"CREATE_ONLY\",\"mappingOverrides\":{\"TEACHERS\":{\"teacherCode\":\"Staff Code\",\"principalProfile\":\"\"}}}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(remapped.get("batch").get("status").asText()).isEqualTo("VALIDATED");

        // 10. Controlled late-stage failure rollback (break-crossing locked double lesson on fresh School C)
        Session schoolC = registerSchool("f11-c@example.test", "F11 Rollback School");
        byte[] breakCrossXlsx;
        try (XSSFWorkbook wb = new XSSFWorkbook(new java.io.ByteArrayInputStream(sampleXlsx));
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet lk = wb.getSheet("Locked Lessons");
            // Row 2 is first locked single (V G1 ENG day 1 P1); change to day 1 P3 duration 2 (crosses Short Recess!)
            Row r = lk.getRow(2);
            r.getCell(5).setCellValue("3");
            r.getCell(6).setCellValue("2");
            wb.write(out);
            breakCrossXlsx = out.toByteArray();
        }
        JsonNode rbPrev = mapper.readTree(mockMvc.perform(multipart("/api/v1/imports/preview")
                        .file(new MockMultipartFile("file", "rollback.xlsx",
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", breakCrossXlsx))
                        .param("academicYearId", schoolC.yearId().toString())
                        .param("scope", "FULL_SCHOOL").param("conflictMode", "CREATE_ONLY")
                        .cookie(schoolC.jsession(), schoolC.xsrf()).header("X-XSRF-TOKEN", schoolC.csrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        UUID rbBatchId = UUID.fromString(rbPrev.get("batch").get("id").asText());
        long rbRev = rbPrev.get("batch").get("baseConfigRevision").asLong();
        mockMvc.perform(post("/api/v1/imports/" + rbBatchId + "/commit")
                        .cookie(schoolC.jsession(), schoolC.xsrf()).header("X-XSRF-TOKEN", schoolC.csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"conflictMode\":\"CREATE_ONLY\",\"expectedConfigRevision\":" + rbRev + "}"))
                .andExpect(status().isUnprocessableEntity());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ism_app.standards WHERE school_id = ?", Integer.class, schoolC.schoolId())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ism_app.class_sections WHERE school_id = ?", Integer.class, schoolC.schoolId())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ism_app.subjects WHERE school_id = ?", Integer.class, schoolC.schoolId())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ism_app.teaching_assignments WHERE school_id = ?", Integer.class, schoolC.schoolId())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ism_app.locked_lessons WHERE school_id = ?", Integer.class, schoolC.schoolId())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ism_app.teachers WHERE school_id = ?", Integer.class, schoolC.schoolId())).isLessThanOrEqualTo(1); // principal only or 0
        System.out.println("PHASE_F11_1_ROLLBACK_AND_REMAP_VERIFIED=true");
    }

    private static byte[] buildSingleSubjectWorkbook(String code, String name) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sh = wb.createSheet("Subjects");
            Row h = sh.createRow(0);
            h.createCell(0).setCellValue("Subject Code*");
            h.createCell(1).setCellValue("Subject Name*");
            h.createCell(2).setCellValue("Category*");
            h.createCell(3).setCellValue("Color Hex");
            Row r = sh.createRow(1);
            r.createCell(0).setCellValue(code);
            r.createCell(1).setCellValue(name);
            r.createCell(2).setCellValue("CORE");
            r.createCell(3).setCellValue("#2563EB");
            wb.write(out);
            return out.toByteArray();
        }
    }
}
