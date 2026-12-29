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
 * Targeted Phase F13.4 HTTP integration test:
 * saves blank & Fixture A sample room-enabled XLSX templates into exports/phase-f134-templates/,
 * verifies backward-compatible 12-sheet no-op, successful 26-room import (without silent auto-enable),
 * and atomic rollback on duplicate/unknown references.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class PhaseF134RoomExcelImportIntegrationTest {

    private static final String MIGRATOR_USER = "ism_f134_migrator";
    private static final String APP_USER = "ism_f134_runtime";
    private static final String ADMIN_PW = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String MIG_PW = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String APP_PW = "it_" + UUID.randomUUID().toString().replace("-", "");

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-bookworm")
            .withDatabaseName("ism_f134_it")
            .withUsername("ism_f134_admin")
            .withPassword(ADMIN_PW)
            .withEnv("DB_SCHEMA", "ism_app")
            .withEnv("DB_MIGRATOR_USER", MIGRATOR_USER)
            .withEnv("DB_MIGRATOR_PASSWORD", MIG_PW)
            .withEnv("DB_APP_USER", APP_USER)
            .withEnv("DB_APP_PASSWORD", APP_PW)
            .withCopyFileToContainer(
                    MountableFile.forHostPath(
                            Path.of("..", "infrastructure", "initdb", "01-init-roles.sh").toAbsolutePath(), 0755),
                    "/docker-entrypoint-initdb.d/01-init-roles.sh");

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("DB_URL", POSTGRES::getJdbcUrl);
        r.add("DB_SCHEMA", () -> "ism_app");
        r.add("DB_APP_USER", () -> APP_USER);
        r.add("DB_APP_PASSWORD", () -> APP_PW);
        r.add("DB_MIGRATOR_USER", () -> MIGRATOR_USER);
        r.add("DB_MIGRATOR_PASSWORD", () -> MIG_PW);
        r.add("ism.generation.enabled", () -> "false");
        r.add("ism.security.rate-limit.register-per-ip-capacity", () -> "50");
        r.add("ism.app.environment", () -> "test");
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper mapper;

    @Test
    void roomTemplateGenerationBackwardCompatImportAndRollback() throws Exception {
        // 1. Register isolated school via HTTP
        MvcResult csrfRes = mockMvc.perform(get("/api/v1/auth/csrf")).andExpect(status().isOk()).andReturn();
        Cookie xsrf = csrfRes.getResponse().getCookie("XSRF-TOKEN");
        String token = mapper.readTree(csrfRes.getResponse().getContentAsString()).get("token").asText();
        String email = "f134." + UUID.randomUUID().toString().substring(0, 8) + "@example.edu";
        MvcResult reg = mockMvc.perform(post("/api/v1/auth/register")
                        .cookie(xsrf).header("X-XSRF-TOKEN", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "principalName", "Dr. Meera Kulkarni",
                                "email", email,
                                "password", "StrongF134Pass!2026",
                                "schoolName", "F13.4 Room Import School",
                                "timezone", "Asia/Kolkata"))))
                .andExpect(status().isCreated()).andReturn();
        Cookie js = reg.getResponse().getCookie("JSESSIONID");
        Cookie xs2 = reg.getResponse().getCookie("XSRF-TOKEN");
        if (xs2 != null) xsrf = xs2;
        String csrf2 = xsrf != null ? xsrf.getValue() : token;

        MvcResult yr = mockMvc.perform(post("/api/v1/academic-years")
                        .cookie(js, xsrf).header("X-XSRF-TOKEN", csrf2)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"label\":\"2026-27\",\"startDate\":\"2026-06-01\",\"endDate\":\"2027-04-30\"}"))
                .andExpect(status().isCreated()).andReturn();
        String yearId = mapper.readTree(yr.getResponse().getContentAsString()).get("id").asText();
        String etag = yr.getResponse().getHeader("ETag");
        mockMvc.perform(patch("/api/v1/academic-years/" + yearId)
                        .cookie(js, xsrf).header("X-XSRF-TOKEN", csrf2).header("If-Match", etag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"ACTIVE\"}"))
                .andExpect(status().isOk());

        // 2. Download base 12-sheet template + room-enabled blank/sample templates
        byte[] baseSample = mockMvc.perform(get("/api/v1/imports/templates/sample").cookie(js, xsrf))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        byte[] roomBlank = mockMvc.perform(get("/api/v1/rooms/import/template?sample=false").cookie(js, xsrf))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        byte[] roomSample = mockMvc.perform(get("/api/v1/rooms/import/template?sample=true").cookie(js, xsrf))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();

        Path outDir = Path.of("..", "exports", "phase-f134-templates");
        Files.createDirectories(outDir);
        Files.write(outDir.resolve("room-template-blank.xlsx"), roomBlank);
        Files.write(outDir.resolve("room-template-fixture-a-sample.xlsx"), roomSample);
        System.out.printf("F134_TEMPLATES blankBytes=%d sampleBytes=%d%n", roomBlank.length, roomSample.length);

        // 3. Seed base Fixture A (12 sheets) via existing F11 import API
        MockMultipartFile baseFile = new MockMultipartFile(
                "file", "base.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", baseSample);
        MvcResult prev = mockMvc.perform(multipart("/api/v1/imports/preview")
                        .file(baseFile).param("academicYearId", yearId).param("scope", "FULL_SCHOOL")
                        .cookie(js, xsrf).header("X-XSRF-TOKEN", csrf2))
                .andExpect(status().isOk()).andReturn();
        JsonNode batchNode = mapper.readTree(prev.getResponse().getContentAsString()).get("batch");
        String batchId = batchNode.get("id").asText();
        long rev = batchNode.get("baseConfigRevision").asLong();
        mockMvc.perform(post("/api/v1/imports/" + batchId + "/commit")
                        .cookie(js, xsrf).header("X-XSRF-TOKEN", csrf2)
                        .header("Idempotency-Key", "f134-base")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedConfigRevision\":" + rev + "}"))
                .andExpect(status().isOk());

        // 4. Backward compatibility: 12-sheet workbook without room sheets => clean no-op
        MockMultipartFile oldFile = new MockMultipartFile(
                "file", "old.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", baseSample);
        MvcResult noOp = mockMvc.perform(multipart("/api/v1/rooms/import")
                        .file(oldFile).param("academicYearId", yearId).param("enableRoomScheduling", "false")
                        .cookie(js, xsrf).header("X-XSRF-TOKEN", csrf2))
                .andExpect(status().isOk()).andReturn();
        assertThat(mapper.readTree(noOp.getResponse().getContentAsString()).get("roomsCreated").asInt()).isZero();

        // 5. Invalid room workbook (duplicate DUP1 + unknown room GHOST) => 422, zero rows committed!
        byte[] badBytes;
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(roomBlank));
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            Sheet rs = wb.getSheet("Rooms");
            Row r2 = rs.createRow(2);
            r2.createCell(0).setCellValue("DUP1"); r2.createCell(1).setCellValue("One");
            r2.createCell(2).setCellValue("REGULAR_CLASSROOM"); r2.createCell(5).setCellValue("40");
            Row r3 = rs.createRow(3);
            r3.createCell(0).setCellValue("DUP1"); r3.createCell(1).setCellValue("Two");
            r3.createCell(2).setCellValue("REGULAR_CLASSROOM"); r3.createCell(5).setCellValue("40");
            Sheet cps = wb.getSheet("Class Room Policies");
            Row cp2 = cps.createRow(2);
            cp2.createCell(0).setCellValue("V"); cp2.createCell(1).setCellValue("G1");
            cp2.createCell(2).setCellValue("38"); cp2.createCell(3).setCellValue("GHOST");
            wb.write(bos);
            badBytes = bos.toByteArray();
        }
        MockMultipartFile badFile = new MockMultipartFile(
                "file", "bad.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", badBytes);
        MvcResult badRes = mockMvc.perform(multipart("/api/v1/rooms/import")
                        .file(badFile).param("academicYearId", yearId).param("enableRoomScheduling", "true")
                        .cookie(js, xsrf).header("X-XSRF-TOKEN", csrf2))
                .andExpect(status().isUnprocessableEntity()).andReturn();
        String badBody = badRes.getResponse().getContentAsString();
        assertThat(badBody).contains("DUPLICATE_ROOM_CODE", "UNKNOWN_ROOM");
        String roomsAfterBad = mockMvc.perform(get("/api/v1/rooms").cookie(js, xsrf))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(roomsAfterBad).isEqualTo("[]");

        // 6. Valid Fixture A room-enabled import (22 classrooms + 4 shared labs + 22 policies + 3 subject reqs)
        MockMultipartFile okFile = new MockMultipartFile(
                "file", "room-sample.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", roomSample);
        long t0 = System.currentTimeMillis();
        MvcResult okRes = mockMvc.perform(multipart("/api/v1/rooms/import")
                        .file(okFile).param("academicYearId", yearId).param("enableRoomScheduling", "false")
                        .cookie(js, xsrf).header("X-XSRF-TOKEN", csrf2))
                .andExpect(status().isOk()).andReturn();
        long importMs = System.currentTimeMillis() - t0;
        JsonNode okJson = mapper.readTree(okRes.getResponse().getContentAsString());
        assertThat(okJson.get("committed").asBoolean()).isTrue();
        assertThat(okJson.get("roomsCreated").asInt()).isEqualTo(26);
        assertThat(okJson.get("classPoliciesUpdated").asInt()).isEqualTo(22);
        assertThat(okJson.get("subjectRequirementsCreated").asInt()).isEqualTo(3);
        assertThat(okJson.get("roomSchedulingEnabled").asBoolean()).isFalse();
        System.out.printf("F134_ROOM_IMPORT rooms=26 classPolicies=22 subjReqs=3 importMs=%d%n", importMs);
    }
}
