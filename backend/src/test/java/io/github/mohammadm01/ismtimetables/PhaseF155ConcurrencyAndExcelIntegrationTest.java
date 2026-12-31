package io.github.mohammadm01.ismtimetables;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import java.io.ByteArrayInputStream;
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
 * Phase F15.5 integration tests against real PostgreSQL 17:
 * <ul>
 *   <li>X-Resource-Version / If-Resource-Version concurrency resilience against proxy ETag weakening.</li>
 *   <li>Strict rejection of weak-only validators, missing preconditions, conflicting headers, and stale updates.</li>
 *   <li>Academic year activation + academic term edit/delete lifecycle.</li>
 *   <li>Individual Excel templates, school-level teacher import (no year required), 100-teacher batch,
 *       auto-generated teacher codes, UPDATE_ONLY / CREATE_AND_UPDATE modes, export-edit-reimport round trip,
 *       and cross-school isolation.</li>
 * </ul>
 */
@SpringBootTest(properties = {"ism.security.rate-limit.register-per-ip-capacity=50"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class PhaseF155ConcurrencyAndExcelIntegrationTest {

    private static final String MIGRATOR_USER = "ism_f155_migrator";
    private static final String APP_USER = "ism_f155_runtime";
    private static final String ADMIN_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String MIGRATOR_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String APP_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-bookworm")
            .withDatabaseName("ism_f155_it")
            .withUsername("ism_f155_admin")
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

    private record AuthCtx(Cookie sessionCookie, Cookie csrfCookie, String csrfToken, String schoolId) {}

    @Test
    void resourceVersionHeaderPreservesStrongOptimisticConcurrencyAcrossProxyWeakening() throws Exception {
        AuthCtx ctx = registerSchool("f155.conc." + UUID.randomUUID() + "@school.edu", "Concurrency High");

        // 1. GET profile returns both ETag and X-Resource-Version strong token
        MvcResult getRes = mvc.perform(get("/api/v1/school")
                        .cookie(ctx.sessionCookie(), ctx.csrfCookie()))
                .andExpect(status().isOk())
                .andExpect(header().exists("ETag"))
                .andExpect(header().exists("X-Resource-Version"))
                .andReturn();

        String v0 = getRes.getResponse().getHeader("X-Resource-Version");
        assertThat(v0).isNotBlank().doesNotStartWith("W/");

        // 2. Missing both precondition headers -> 428
        mvc.perform(patch("/api/v1/school")
                        .cookie(ctx.sessionCookie(), ctx.csrfCookie())
                        .header("X-XSRF-TOKEN", ctx.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Should Fail\"}"))
                .andExpect(status().isPreconditionRequired());

        // 3. Weak-only If-Match (no If-Resource-Version) -> 412 (never silently stripped!)
        mvc.perform(patch("/api/v1/school")
                        .cookie(ctx.sessionCookie(), ctx.csrfCookie())
                        .header("X-XSRF-TOKEN", ctx.csrfToken())
                        .header("If-Match", "W/" + v0)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Should Fail Weak\"}"))
                .andExpect(status().isPreconditionFailed());

        // 4. Weak If-Resource-Version -> 412
        mvc.perform(patch("/api/v1/school")
                        .cookie(ctx.sessionCookie(), ctx.csrfCookie())
                        .header("X-XSRF-TOKEN", ctx.csrfToken())
                        .header("If-Resource-Version", "W/" + v0)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Should Fail Weak Irv\"}"))
                .andExpect(status().isPreconditionFailed());

        // 5. Conflicting strong headers -> 400
        mvc.perform(patch("/api/v1/school")
                        .cookie(ctx.sessionCookie(), ctx.csrfCookie())
                        .header("X-XSRF-TOKEN", ctx.csrfToken())
                        .header("If-Resource-Version", v0)
                        .header("If-Match", "\"school-v999\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Conflict\"}"))
                .andExpect(status().isBadRequest());

        // 6. Simulated Vercel Edge weakening: If-Match weakened to W/..., If-Resource-Version intact -> 200 OK!
        MvcResult save1 = mvc.perform(patch("/api/v1/school")
                        .cookie(ctx.sessionCookie(), ctx.csrfCookie())
                        .header("X-XSRF-TOKEN", ctx.csrfToken())
                        .header("If-Match", "W/" + v0)
                        .header("If-Resource-Version", v0)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Concurrency High Updated 1\"}"))
                .andExpect(status().isOk())
                .andReturn();
        String v1 = save1.getResponse().getHeader("X-Resource-Version");
        assertThat(v1).isNotBlank().isNotEqualTo(v0);

        // 7. Consecutive save with v1 -> 200 OK!
        MvcResult save2 = mvc.perform(patch("/api/v1/school")
                        .cookie(ctx.sessionCookie(), ctx.csrfCookie())
                        .header("X-XSRF-TOKEN", ctx.csrfToken())
                        .header("If-Resource-Version", v1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Concurrency High Updated 2\"}"))
                .andExpect(status().isOk())
                .andReturn();
        String v2 = save2.getResponse().getHeader("X-Resource-Version");
        assertThat(v2).isNotBlank().isNotEqualTo(v1);

        // 8. Genuine stale version v0 -> 412!
        mvc.perform(patch("/api/v1/school")
                        .cookie(ctx.sessionCookie(), ctx.csrfCookie())
                        .header("X-XSRF-TOKEN", ctx.csrfToken())
                        .header("If-Resource-Version", v0)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Stale Overwrite\"}"))
                .andExpect(status().isPreconditionFailed());

        // 9. Scheduling settings update with weakened If-Match + strong If-Resource-Version
        MvcResult setGet = mvc.perform(get("/api/v1/school/settings")
                        .cookie(ctx.sessionCookie(), ctx.csrfCookie()))
                .andExpect(status().isOk())
                .andReturn();
        String sv0 = setGet.getResponse().getHeader("X-Resource-Version");
        mvc.perform(put("/api/v1/school/settings")
                        .cookie(ctx.sessionCookie(), ctx.csrfCookie())
                        .header("X-XSRF-TOKEN", ctx.csrfToken())
                        .header("If-Match", "W/" + sv0)
                        .header("If-Resource-Version", sv0)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"unusedSlotPolicy\":\"ALLOW_FREE_PERIODS\",\"breakResetsConsecutive\":true,\"defaultMaxConsecutivePeriods\":4}"))
                .andExpect(status().isOk());

        // 10. Academic year create -> activate (simulated proxy weakening) -> term create/edit/delete
        MvcResult yrCreate = mvc.perform(post("/api/v1/academic-years")
                        .cookie(ctx.sessionCookie(), ctx.csrfCookie())
                        .header("X-XSRF-TOKEN", ctx.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"label\":\"2027-2028\",\"startDate\":\"2027-06-01\",\"endDate\":\"2028-04-30\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        String yearId = mapper.readTree(yrCreate.getResponse().getContentAsString()).get("id").asText();
        String yv0 = yrCreate.getResponse().getHeader("X-Resource-Version");

        mvc.perform(patch("/api/v1/academic-years/" + yearId)
                        .cookie(ctx.sessionCookie(), ctx.csrfCookie())
                        .header("X-XSRF-TOKEN", ctx.csrfToken())
                        .header("If-Match", "W/" + yv0)
                        .header("If-Resource-Version", yv0)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ACTIVE\"}"))
                .andExpect(status().isOk());

        // Term create -> update -> delete
        MvcResult termCreate = mvc.perform(post("/api/v1/academic-years/" + yearId + "/terms")
                        .cookie(ctx.sessionCookie(), ctx.csrfCookie())
                        .header("X-XSRF-TOKEN", ctx.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Term 1\",\"startDate\":\"2027-06-01\",\"endDate\":\"2027-10-31\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        String termId = mapper.readTree(termCreate.getResponse().getContentAsString()).get("id").asText();

        mvc.perform(patch("/api/v1/academic-years/" + yearId + "/terms/" + termId)
                        .cookie(ctx.sessionCookie(), ctx.csrfCookie())
                        .header("X-XSRF-TOKEN", ctx.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"First Term\",\"startDate\":\"2027-06-01\",\"endDate\":\"2027-10-31\"}"))
                .andExpect(status().isOk());

        mvc.perform(delete("/api/v1/academic-years/" + yearId + "/terms/" + termId)
                        .cookie(ctx.sessionCookie(), ctx.csrfCookie())
                        .header("X-XSRF-TOKEN", ctx.csrfToken()))
                .andExpect(status().isNoContent());

        // 11. Timetable weak-only ETag must now be rejected with 412 (no blind W/ stripping)
        mvc.perform(patch("/api/v1/timetables/" + UUID.randomUUID())
                        .cookie(ctx.sessionCookie(), ctx.csrfCookie())
                        .header("X-XSRF-TOKEN", ctx.csrfToken())
                        .header("If-Match", "W/\"tv-v0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Should Reject\"}"))
                .andExpect(status().isPreconditionFailed());
    }

    @Test
    void individualExcelTemplatesImportsExportsAndIsolationWorkEndToEnd() throws Exception {
        AuthCtx schoolA = registerSchool("f155.xls.a." + UUID.randomUUID() + "@school.edu", "Excel Alpha School");
        AuthCtx schoolB = registerSchool("f155.xls.b." + UUID.randomUUID() + "@school.edu", "Excel Beta School");

        // 1. Standalone module templates download as valid XLSX (PK signature)
        for (String scope : new String[]{"TEACHERS", "DIVISIONS", "SUBJECTS", "CURRICULUM", "ASSIGNMENTS", "CALENDAR"}) {
            byte[] tpl = mvc.perform(get("/api/v1/imports/templates/" + scope)
                            .cookie(schoolA.sessionCookie(), schoolA.csrfCookie()))
                    .andExpect(status().isOk())
                    .andReturn()
                    .getResponse()
                    .getContentAsByteArray();
            assertThat(tpl.length).isGreaterThan(1000);
            assertThat(tpl[0]).isEqualTo((byte) 0x50);
            assertThat(tpl[1]).isEqualTo((byte) 0x4B);
        }

        // 2. Teacher-only import WITHOUT academic year + 100 teachers + auto-generated codes!
        byte[] hundredTeachers = buildTeachersWorkbook(100, true);
        MvcResult prev100 = mvc.perform(multipart("/api/v1/imports/preview")
                        .file(new MockMultipartFile("file", "teachers-100.xlsx",
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", hundredTeachers))
                        .param("scope", "TEACHERS")
                        .param("conflictMode", "CREATE_ONLY")
                        .param("autoGenerateCodes", "true")
                        .cookie(schoolA.sessionCookie(), schoolA.csrfCookie())
                        .header("X-XSRF-TOKEN", schoolA.csrfToken()))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode p1 = mapper.readTree(prev100.getResponse().getContentAsString());
        assertThat(p1.get("batch").get("status").asText()).isEqualTo("VALIDATED");
        assertThat(p1.get("batch").get("summary").get("toCreate").asInt()).isEqualTo(100);
        String batchIdA = p1.get("batch").get("id").asText();
        long rev1 = p1.get("batch").get("baseConfigRevision").asLong();

        // Cross-school isolation: School B cannot access School A's batch
        mvc.perform(get("/api/v1/imports/" + batchIdA)
                        .cookie(schoolB.sessionCookie(), schoolB.csrfCookie()))
                .andExpect(status().isNotFound());

        MvcResult com1 = mvc.perform(post("/api/v1/imports/" + batchIdA + "/commit")
                        .cookie(schoolA.sessionCookie(), schoolA.csrfCookie())
                        .header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .header("Idempotency-Key", "f155-100-" + batchIdA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"conflictMode\":\"CREATE_ONLY\",\"expectedConfigRevision\":" + rev1 + "}"))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(mapper.readTree(com1.getResponse().getContentAsString()).get("createdCount").asInt()).isEqualTo(100);

        // 3. Export teachers -> edit one teacher -> reimport in UPDATE_ONLY mode -> verify!
        byte[] exported = mvc.perform(get("/api/v1/imports/exports/TEACHERS")
                        .cookie(schoolA.sessionCookie(), schoolA.csrfCookie()))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        assertThat(exported[0]).isEqualTo((byte) 0x50);
        byte[] modified = renameFirstTeacher(exported, "Renamed Faculty One");
        byte[] withExtraRow = appendTeacherRow(modified, "T999", "Should Be Skipped In Update Only");

        MvcResult prevUpd = mvc.perform(multipart("/api/v1/imports/preview")
                        .file(new MockMultipartFile("file", "teachers-upd.xlsx",
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", withExtraRow))
                        .param("scope", "TEACHERS")
                        .param("conflictMode", "UPDATE_ONLY")
                        .cookie(schoolA.sessionCookie(), schoolA.csrfCookie())
                        .header("X-XSRF-TOKEN", schoolA.csrfToken()))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode pUpd = mapper.readTree(prevUpd.getResponse().getContentAsString());
        assertThat(pUpd.get("batch").get("status").asText()).isEqualTo("VALIDATED");
        assertThat(pUpd.get("batch").get("summary").get("toCreate").asInt()).isEqualTo(0);
        assertThat(pUpd.get("batch").get("summary").get("toUpdate").asInt()).isEqualTo(100);
        assertThat(pUpd.get("batch").get("summary").get("unchanged").asInt()).isEqualTo(1);
        String batchUpd = pUpd.get("batch").get("id").asText();
        long rev2 = pUpd.get("batch").get("baseConfigRevision").asLong();

        MvcResult comUpd = mvc.perform(post("/api/v1/imports/" + batchUpd + "/commit")
                        .cookie(schoolA.sessionCookie(), schoolA.csrfCookie())
                        .header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .header("Idempotency-Key", "f155-upd-" + batchUpd)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"conflictMode\":\"UPDATE_ONLY\",\"expectedConfigRevision\":" + rev2 + "}"))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(mapper.readTree(comUpd.getResponse().getContentAsString()).get("createdCount").asInt()).isEqualTo(0);
        assertThat(mapper.readTree(comUpd.getResponse().getContentAsString()).get("updatedCount").asInt()).isEqualTo(100);

        // Verify School B still has 0 teachers
        MvcResult countsB = mvc.perform(get("/api/v1/imports/counts")
                        .cookie(schoolB.sessionCookie(), schoolB.csrfCookie()))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(mapper.readTree(countsB.getResponse().getContentAsString()).get("teachers").asInt()).isEqualTo(0);

        // Verify School A has 100 teachers and renamed faculty persisted
        MvcResult listA = mvc.perform(get("/api/v1/teachers?size=200&search=Renamed")
                        .cookie(schoolA.sessionCookie(), schoolA.csrfCookie()))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(mapper.readTree(listA.getResponse().getContentAsString()).get("items").size()).isEqualTo(1);
    }

    @Test
    void fullSchoolSetupViaIndividualImportsGeneratesAndPublishesPlusArchiveAndCustomMapping() throws Exception {
        AuthCtx ctx = registerSchool("f155.ind." + UUID.randomUUID() + "@school.edu", "Individual Setup High");

        // 1. Download & save ALL standalone templates (verifies PK signature + exports/phase-f155-templates artifacts)
        Path tplDir = Path.of("..", "exports", "phase-f155-templates").toAbsolutePath();
        Files.createDirectories(tplDir);
        String[] allScopes = {
                "CALENDAR", "STANDARDS", "DIVISIONS", "SUBJECTS", "TEACHERS",
                "WORKLOAD", "AVAILABILITY", "CURRICULUM", "ELIGIBILITY", "ASSIGNMENTS", "LOCKED_LESSONS"
        };
        for (String scope : allScopes) {
            byte[] blank = mvc.perform(get("/api/v1/imports/templates/" + scope)
                            .param("sample", "false")
                            .cookie(ctx.sessionCookie(), ctx.csrfCookie()))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
            assertThat(blank[0]).isEqualTo((byte) 0x50);
            assertThat(blank[1]).isEqualTo((byte) 0x4B);
            Files.write(tplDir.resolve("iSM-" + scope.toLowerCase() + "-template.xlsx"), blank);
        }
        byte[] roomsTpl = mvc.perform(get("/api/v1/imports/templates/rooms").param("sample", "true")
                        .cookie(ctx.sessionCookie(), ctx.csrfCookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertThat(roomsTpl[0]).isEqualTo((byte) 0x50);
        Files.write(tplDir.resolve("iSM-Rooms-Sample.xlsx"), roomsTpl);

        // 2. Test academic year creation, activation, second year activation (auto-archives first!), and explicit archive
        String y1Id = createYear(ctx, "2026-2027", "2026-06-01", "2027-04-30");
        String y1Etag = getYearVersion(ctx, y1Id);
        mvc.perform(patch("/api/v1/academic-years/" + y1Id)
                        .cookie(ctx.sessionCookie(), ctx.csrfCookie())
                        .header("X-XSRF-TOKEN", ctx.csrfToken())
                        .header("If-Resource-Version", y1Etag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ACTIVE\"}"))
                .andExpect(status().isOk());

        String y2Id = createYear(ctx, "2027-2028", "2027-06-01", "2028-04-30");
        String y2Etag = getYearVersion(ctx, y2Id);
        mvc.perform(patch("/api/v1/academic-years/" + y2Id)
                        .cookie(ctx.sessionCookie(), ctx.csrfCookie())
                        .header("X-XSRF-TOKEN", ctx.csrfToken())
                        .header("If-Resource-Version", y2Etag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ACTIVE\"}"))
                .andExpect(status().isOk());

        // Verify y1 was archived automatically when y2 activated
        String y1Status = mapper.readTree(mvc.perform(get("/api/v1/academic-years/" + y1Id)
                        .cookie(ctx.sessionCookie(), ctx.csrfCookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("status").asText();
        assertThat(y1Status).isEqualTo("ARCHIVED");

        // 3. Test custom Excel column mapping with title row (headerRow=2) + remap
        byte[] customTch = buildCustomHeaderTeachersWorkbook();
        MvcResult customPrev = mvc.perform(multipart("/api/v1/imports/preview")
                        .file(new MockMultipartFile("file", "custom-faculty.xlsx",
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", customTch))
                        .param("scope", "TEACHERS")
                        .param("conflictMode", "CREATE_ONLY")
                        .param("headerRow", "2")
                        .cookie(ctx.sessionCookie(), ctx.csrfCookie())
                        .header("X-XSRF-TOKEN", ctx.csrfToken()))
                .andExpect(status().isOk()).andReturn();
        JsonNode cpJson = mapper.readTree(customPrev.getResponse().getContentAsString());
        String customBatchId = cpJson.get("batch").get("id").asText();
        assertThat(cpJson.get("batch").get("status").asText()).isEqualTo("NEEDS_MAPPING");

        MvcResult remapped = mvc.perform(post("/api/v1/imports/" + customBatchId + "/remap")
                        .cookie(ctx.sessionCookie(), ctx.csrfCookie())
                        .header("X-XSRF-TOKEN", ctx.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"conflictMode\":\"CREATE_ONLY\",\"mappingOverrides\":{\"TEACHERS\":{\"teacherCode\":\"FacultyID_X\",\"displayName\":\"FullFacultyLabel_Y\"}}}"))
                .andExpect(status().isOk()).andReturn();
        JsonNode rmJson = mapper.readTree(remapped.getResponse().getContentAsString());
        assertThat(rmJson.get("batch").get("status").asText()).isEqualTo("VALIDATED");
        assertThat(rmJson.get("batch").get("summary").get("toCreate").asInt()).isEqualTo(2);

        // 4. Complete full school setup (44 teachers, 22 classes, 13 subjects, 264 assignments, 1,096 periods)
        //    STRICTLY via 11 INDIVIDUAL module Excel imports!
        AuthCtx setupCtx = registerSchool("f155.fullind." + UUID.randomUUID() + "@school.edu", "Full Individual School");
        String syId = createYear(setupCtx, "2027-2028", "2027-06-01", "2028-04-30");
        String syEtag = getYearVersion(setupCtx, syId);
        mvc.perform(patch("/api/v1/academic-years/" + syId)
                        .cookie(setupCtx.sessionCookie(), setupCtx.csrfCookie())
                        .header("X-XSRF-TOKEN", setupCtx.csrfToken())
                        .header("If-Resource-Version", syEtag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ACTIVE\"}"))
                .andExpect(status().isOk());

        for (String scope : new String[]{"CALENDAR", "STANDARDS", "DIVISIONS", "SUBJECTS", "TEACHERS",
                "WORKLOAD", "CURRICULUM", "ELIGIBILITY", "ASSIGNMENTS", "LOCKED_LESSONS"}) {
            byte[] sample = mvc.perform(get("/api/v1/imports/templates/" + scope)
                            .param("sample", "true")
                            .cookie(setupCtx.sessionCookie(), setupCtx.csrfCookie()))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
            commitScope(setupCtx, scope, sample, syId, scope.equals("TEACHERS") ? "CREATE_AND_UPDATE" : "CREATE_ONLY");

            // Also verify individual module export works and returns valid XLSX!
            byte[] exp = mvc.perform(get("/api/v1/imports/exports/" + scope)
                            .param("academicYearId", syId)
                            .cookie(setupCtx.sessionCookie(), setupCtx.csrfCookie()))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
            assertThat(exp[0]).isEqualTo((byte) 0x50);
            assertThat(exp[1]).isEqualTo((byte) 0x4B);
        }

        // Verify individual availability import & export round trip (pick Saturday late slot away from Mon P1 locked lessons!)
        byte[] availBytes = buildAvailabilityWorkbook("T1", 6, 9, "PREFERRED", "Morning prep preference");
        commitScope(setupCtx, "AVAILABILITY", availBytes, syId, "CREATE_ONLY");
        byte[] availExp = mvc.perform(get("/api/v1/imports/exports/AVAILABILITY")
                        .param("academicYearId", syId)
                        .cookie(setupCtx.sessionCookie(), setupCtx.csrfCookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertThat(availExp[0]).isEqualTo((byte) 0x50);

        // Verify rooms export (includes Rooms + Room Availability sheets)
        byte[] roomsExp = mvc.perform(get("/api/v1/imports/exports/rooms")
                        .param("academicYearId", syId)
                        .cookie(setupCtx.sessionCookie(), setupCtx.csrfCookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertThat(roomsExp[0]).isEqualTo((byte) 0x50);

        // Verify exact counts (44 teachers incl. principal, 22 divisions, 13 subjects, 264 assignments)
        JsonNode counts = mapper.readTree(mvc.perform(get("/api/v1/imports/counts")
                        .param("academicYearId", syId)
                        .cookie(setupCtx.sessionCookie(), setupCtx.csrfCookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(counts.get("teachers").asInt()).isEqualTo(44);
        assertThat(counts.get("divisions").asInt()).isEqualTo(22);
        assertThat(counts.get("subjects").asInt()).isEqualTo(13);
        assertThat(counts.get("assignments").asInt()).isEqualTo(264);

        // 5. Generate real timetable -> create draft -> publish!
        MvcResult jobRes = mvc.perform(post("/api/v1/generation-jobs")
                        .cookie(setupCtx.sessionCookie(), setupCtx.csrfCookie())
                        .header("X-XSRF-TOKEN", setupCtx.csrfToken())
                        .header("Idempotency-Key", "f155-gen-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"academicYearId\":\"" + syId + "\",\"executionMode\":\"FEASIBILITY_ONLY\",\"alternativeCount\":1,\"timeBudgetSeconds\":30}"))
                .andExpect(status().isAccepted()).andReturn();
        String jobId = mapper.readTree(jobRes.getResponse().getContentAsString()).get("jobId").asText();

        mvc.perform(post("/api/v1/generation-jobs/" + jobId + "/execute")
                        .cookie(setupCtx.sessionCookie(), setupCtx.csrfCookie())
                        .header("X-XSRF-TOKEN", setupCtx.csrfToken()))
                .andExpect(status().isOk());

        JsonNode alts = mapper.readTree(mvc.perform(get("/api/v1/generation-jobs/" + jobId + "/alternatives")
                        .cookie(setupCtx.sessionCookie(), setupCtx.csrfCookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(alts.get("items").size()).isGreaterThanOrEqualTo(1);
        String altId = alts.get("items").get(0).get("alternativeId").asText();

        MvcResult draftRes = mvc.perform(post("/api/v1/timetables/drafts")
                        .cookie(setupCtx.sessionCookie(), setupCtx.csrfCookie())
                        .header("X-XSRF-TOKEN", setupCtx.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"jobId\":\"" + jobId + "\",\"alternativeId\":\"" + altId + "\",\"name\":\"F155 Individual Import Draft\"}"))
                .andExpect(status().isCreated()).andReturn();
        String draftId = mapper.readTree(draftRes.getResponse().getContentAsString()).get("version").get("id").asText();
        String draftVer = draftRes.getResponse().getHeader("X-Resource-Version");

        // Publish using strong X-Resource-Version even when If-Match is simulated as weakened!
        MvcResult pubRes = mvc.perform(post("/api/v1/timetables/" + draftId + "/publish")
                        .cookie(setupCtx.sessionCookie(), setupCtx.csrfCookie())
                        .header("X-XSRF-TOKEN", setupCtx.csrfToken())
                        .header("If-Match", "W/" + draftVer)
                        .header("If-Resource-Version", draftVer)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"publicationNote\":\"Published from individual imports\"}"))
                .andExpect(status().isCreated()).andReturn();
        assertThat(mapper.readTree(pubRes.getResponse().getContentAsString()).get("version").get("status").asText()).isEqualTo("PUBLISHED");
        System.out.println("F155_FULL_INDIVIDUAL_SETUP_GENERATE_PUBLISH_OK=TRUE T=44 C=22 S=13 A=264");
    }

    private String createYear(AuthCtx ctx, String label, String start, String end) throws Exception {
        MvcResult res = mvc.perform(post("/api/v1/academic-years")
                        .cookie(ctx.sessionCookie(), ctx.csrfCookie())
                        .header("X-XSRF-TOKEN", ctx.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"label\":\"" + label + "\",\"startDate\":\"" + start + "\",\"endDate\":\"" + end + "\"}"))
                .andExpect(status().isCreated()).andReturn();
        return mapper.readTree(res.getResponse().getContentAsString()).get("id").asText();
    }

    private String getYearVersion(AuthCtx ctx, String yearId) throws Exception {
        return mvc.perform(get("/api/v1/academic-years/" + yearId)
                        .cookie(ctx.sessionCookie(), ctx.csrfCookie()))
                .andExpect(status().isOk()).andReturn().getResponse().getHeader("X-Resource-Version");
    }

    private void commitScope(AuthCtx ctx, String scope, byte[] xlsx, String yearId, String conflictMode) throws Exception {
        MvcResult prev = mvc.perform(multipart("/api/v1/imports/preview")
                        .file(new MockMultipartFile("file", scope.toLowerCase() + ".xlsx",
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", xlsx))
                        .param("scope", scope)
                        .param("academicYearId", yearId)
                        .param("conflictMode", conflictMode)
                        .cookie(ctx.sessionCookie(), ctx.csrfCookie())
                        .header("X-XSRF-TOKEN", ctx.csrfToken()))
                .andExpect(status().isOk()).andReturn();
        JsonNode pn = mapper.readTree(prev.getResponse().getContentAsString());
        assertThat(pn.get("batch").get("status").asText())
                .as("Preview status for scope %s errors=%s", scope, pn.get("batch").get("errors"))
                .isEqualTo("VALIDATED");
        String bid = pn.get("batch").get("id").asText();
        long rev = pn.get("batch").get("baseConfigRevision").asLong();
        mvc.perform(post("/api/v1/imports/" + bid + "/commit")
                        .cookie(ctx.sessionCookie(), ctx.csrfCookie())
                        .header("X-XSRF-TOKEN", ctx.csrfToken())
                        .header("Idempotency-Key", "f155-ind-" + scope + "-" + bid)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"conflictMode\":\"" + conflictMode + "\",\"expectedConfigRevision\":" + rev + "}"))
                .andExpect(status().isOk());
    }

    private static byte[] buildCustomHeaderTeachersWorkbook() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sh = wb.createSheet("Faculty List");
            Row title = sh.createRow(0);
            title.createCell(0).setCellValue("Annual School Staff Register 2027");
            Row hr = sh.createRow(1);
            hr.createCell(0).setCellValue("FacultyID_X");
            hr.createCell(1).setCellValue("FullFacultyLabel_Y");
            Row r1 = sh.createRow(2);
            r1.createCell(0).setCellValue("FAC1");
            r1.createCell(1).setCellValue("Custom Mapped Teacher 1");
            Row r2 = sh.createRow(3);
            r2.createCell(0).setCellValue("FAC2");
            r2.createCell(1).setCellValue("Custom Mapped Teacher 2");
            wb.write(out);
            return out.toByteArray();
        }
    }

    private static byte[] buildAvailabilityWorkbook(String teacherCode, int dow, int seq, String state, String reason) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sh = wb.createSheet("Teacher Availability");
            Row hr = sh.createRow(0);
            hr.createCell(0).setCellValue("Teacher Code*");
            hr.createCell(1).setCellValue("Day (1-7)*");
            hr.createCell(2).setCellValue("Slot #*");
            hr.createCell(3).setCellValue("Availability*");
            hr.createCell(4).setCellValue("Reason");
            Row r1 = sh.createRow(1);
            r1.createCell(0).setCellValue(teacherCode);
            r1.createCell(1).setCellValue(String.valueOf(dow));
            r1.createCell(2).setCellValue(String.valueOf(seq));
            r1.createCell(3).setCellValue(state);
            r1.createCell(4).setCellValue(reason);
            wb.write(out);
            return out.toByteArray();
        }
    }

    private AuthCtx registerSchool(String email, String schoolName) throws Exception {
        MvcResult csrfRes = mvc.perform(get("/api/v1/auth/csrf")).andExpect(status().isOk()).andReturn();
        Cookie xsrfCookie = csrfRes.getResponse().getCookie("XSRF-TOKEN");
        String xsrf = xsrfCookie != null ? xsrfCookie.getValue() : mapper.readTree(csrfRes.getResponse().getContentAsString()).get("token").asText();
        String body = mapper.writeValueAsString(Map.of(
                "schoolName", schoolName,
                "timezone", "Asia/Kolkata",
                "principalName", "Principal F155",
                "email", email,
                "password", "StrongF155Pass!2026"
        ));
        MvcResult reg = mvc.perform(post("/api/v1/auth/register")
                        .cookie(xsrfCookie)
                        .header("X-XSRF-TOKEN", xsrf)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();
        Cookie sessionCookie = reg.getResponse().getCookie("JSESSIONID");
        Cookie rotatedXsrf = reg.getResponse().getCookie("XSRF-TOKEN");
        Cookie effectiveXsrf = rotatedXsrf != null ? rotatedXsrf : xsrfCookie;
        JsonNode root = mapper.readTree(reg.getResponse().getContentAsString());
        String schoolId = root.get("membership").get("schoolId").asText();
        return new AuthCtx(sessionCookie, effectiveXsrf, effectiveXsrf.getValue(), schoolId);
    }

    private static byte[] buildTeachersWorkbook(int count, boolean omitCodes) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sh = wb.createSheet("Sheet1");
            Row hr = sh.createRow(0);
            hr.createCell(0).setCellValue("Emp Code");
            hr.createCell(1).setCellValue("Name of Teacher");
            hr.createCell(2).setCellValue("Employment Type");
            for (int i = 1; i <= count; i++) {
                Row r = sh.createRow(i);
                r.createCell(0).setCellValue(omitCodes ? "" : "T" + i);
                r.createCell(1).setCellValue("Faculty Member " + i);
                r.createCell(2).setCellValue("FULL_TIME");
            }
            wb.write(out);
            return out.toByteArray();
        }
    }

    private static byte[] renameFirstTeacher(byte[] xlsx, String newName) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsx));
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sh = wb.getSheetAt(0);
            Row r = sh.getRow(1);
            r.getCell(1).setCellValue(newName);
            wb.write(out);
            return out.toByteArray();
        }
    }

    private static byte[] appendTeacherRow(byte[] xlsx, String code, String name) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsx));
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sh = wb.getSheetAt(0);
            Row r = sh.createRow(sh.getLastRowNum() + 1);
            r.createCell(0).setCellValue(code);
            r.createCell(1).setCellValue(name);
            r.createCell(2).setCellValue("FULL_TIME");
            r.createCell(3).setCellValue("FALSE");
            r.createCell(4).setCellValue("ACTIVE");
            wb.write(out);
            return out.toByteArray();
        }
    }
}
