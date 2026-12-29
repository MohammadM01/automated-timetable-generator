package io.github.mohammadm01.ismtimetables;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.mohammadm01.ismtimetables.CanonicalReferenceSchoolFixture.SeededSchool;
import io.github.mohammadm01.ismtimetables.generation.infrastructure.GenerationWorkerManager;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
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
 * End-to-end backend verification of Phase F6:
 * V12 migration, draft creation from Canonical Fixture A alternative, valid move/swap,
 * locked/invalid rejection, smart suggestions, undo/redo branch invalidation,
 * missing/stale ETag (428/412), atomic publication & supersession, DB immutability trigger,
 * historical restore as new draft, and cross-school isolation.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class PhaseF6TimetableLifecycleIntegrationTest {

    private static final String MIGRATOR_USER = "ism_f6_mig";
    private static final String APP_USER = "ism_f6_app";
    private static final String ADMIN_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String MIGRATOR_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String APP_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-bookworm")
            .withDatabaseName("ism_f6_it")
            .withUsername("ism_f6_admin")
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
    void fullLifecycleOnCanonicalFixtureA() throws Exception {
        SeededSchool schoolA = CanonicalReferenceSchoolFixture.seedFixtureA(mockMvc, mapper);

        // Generate 1 valid Fixture A alternative
        MvcResult sub = mockMvc.perform(post("/api/v1/generation-jobs")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .header("Idempotency-Key", "f6-seed-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "academicYearId", schoolA.yearId().toString(),
                                "requestedAlternatives", 1,
                                "executionMode", "FEASIBILITY_ONLY",
                                "timeBudgetSeconds", 25,
                                "randomSeed", 77))))
                .andExpect(status().isAccepted())
                .andReturn();
        UUID jobId = UUID.fromString(mapper.readTree(sub.getResponse().getContentAsString()).get("jobId").asText());
        assertThat(workerManager.runSinglePass("f6-worker")).isTrue();

        JsonNode alts = mapper.readTree(mockMvc.perform(get("/api/v1/generation-jobs/" + jobId + "/alternatives")
                        .cookie(schoolA.jsession()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        UUID altId = UUID.fromString(alts.get("items").get(0).get("alternativeId").asText());
        String origAltHash = alts.get("items").get(0).get("canonicalHash").asText();

        // 1. Create Draft from alternative
        MvcResult draftRes = mockMvc.perform(post("/api/v1/timetables/drafts")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "jobId", jobId.toString(),
                                "alternativeId", altId.toString(),
                                "name", "Principal Draft 1"))))
                .andExpect(status().isCreated())
                .andReturn();
        String draftEtag = draftRes.getResponse().getHeader(HttpHeaders.ETAG);
        JsonNode draftJson = mapper.readTree(draftRes.getResponse().getContentAsString());
        UUID draftId = UUID.fromString(draftJson.get("version").get("id").asText());
        assertThat(draftJson.get("version").get("totalPeriods").asInt()).isEqualTo(1096);
        assertThat(draftJson.get("version").get("status").asText()).isEqualTo("DRAFT");

        // Find one unlocked single lesson & one locked lesson
        JsonNode unlocked = null;
        JsonNode locked = null;
        for (JsonNode l : draftJson.get("lessons")) {
            if (l.get("locked").asBoolean() && locked == null) locked = l;
            if (!l.get("locked").asBoolean() && l.get("durationPeriods").asInt() == 1 && unlocked == null) unlocked = l;
        }
        assertThat(locked).isNotNull();
        assertThat(unlocked).isNotNull();
        String unlockedKey = unlocked.get("assignmentId").asText() + "|1|" + unlocked.get("startSlotId").asText() + "|G";
        String lockedKey = locked.get("assignmentId").asText() + "|" + locked.get("durationPeriods").asInt() + "|" + locked.get("startSlotId").asText() + "|L";

        // 2. Missing If-Match -> 428
        mockMvc.perform(post("/api/v1/timetables/" + draftId + "/undo")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.csrfToken()))
                .andExpect(status().isPreconditionRequired());

        // 3. Locked lesson edit rejected (422)
        mockMvc.perform(post("/api/v1/timetables/" + draftId + "/edits/move")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .header(HttpHeaders.IF_MATCH, draftEtag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "lessonKey", lockedKey,
                                "targetDayId", unlocked.get("dayId").asText(),
                                "targetStartSlotId", unlocked.get("startSlotId").asText()))))
                .andExpect(status().isUnprocessableEntity());

        // 4. Smart suggestions for an unlocked lesson -> apply first valid MOVE/SWAP!
        JsonNode sugRes = mapper.readTree(mockMvc.perform(get("/api/v1/timetables/" + draftId + "/suggestions")
                        .param("lessonKey", unlockedKey)
                        .cookie(schoolA.jsession()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(sugRes.get("suggestions").size()).isGreaterThan(0);
        JsonNode firstSug = sugRes.get("suggestions").get(0);

        MvcResult editRes;
        if ("MOVE".equals(firstSug.get("kind").asText())) {
            editRes = mockMvc.perform(post("/api/v1/timetables/" + draftId + "/edits/move")
                            .cookie(schoolA.jsession(), schoolA.xsrf())
                            .header("X-XSRF-TOKEN", schoolA.csrfToken())
                            .header(HttpHeaders.IF_MATCH, draftEtag)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "lessonKey", unlockedKey,
                                    "targetDayId", firstSug.get("targetDayId").asText(),
                                    "targetStartSlotId", firstSug.get("targetStartSlotId").asText(),
                                    "idempotencyKey", "edit-idem-1"))))
                    .andExpect(status().isOk()).andReturn();
        } else {
            editRes = mockMvc.perform(post("/api/v1/timetables/" + draftId + "/edits/swap")
                            .cookie(schoolA.jsession(), schoolA.xsrf())
                            .header("X-XSRF-TOKEN", schoolA.csrfToken())
                            .header(HttpHeaders.IF_MATCH, draftEtag)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(Map.of(
                                    "lessonKeyA", unlockedKey,
                                    "lessonKeyB", firstSug.get("targetLessonKey").asText(),
                                    "idempotencyKey", "edit-idem-1"))))
                    .andExpect(status().isOk()).andReturn();
        }
        String postEditEtag = editRes.getResponse().getHeader(HttpHeaders.ETAG);
        assertThat(postEditEtag).isNotEqualTo(draftEtag);

        // Stale ETag rejected (412)
        mockMvc.perform(post("/api/v1/timetables/" + draftId + "/undo")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .header(HttpHeaders.IF_MATCH, draftEtag))
                .andExpect(status().isPreconditionFailed());

        // 5. Undo -> Redo
        MvcResult undoRes = mockMvc.perform(post("/api/v1/timetables/" + draftId + "/undo")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .header(HttpHeaders.IF_MATCH, postEditEtag))
                .andExpect(status().isOk()).andReturn();
        String undoEtag = undoRes.getResponse().getHeader(HttpHeaders.ETAG);
        assertThat(mapper.readTree(undoRes.getResponse().getContentAsString()).get("version").get("canRedo").asBoolean()).isTrue();

        MvcResult redoRes = mockMvc.perform(post("/api/v1/timetables/" + draftId + "/redo")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .header(HttpHeaders.IF_MATCH, undoEtag))
                .andExpect(status().isOk()).andReturn();
        String redoEtag = redoRes.getResponse().getHeader(HttpHeaders.ETAG);

        // 6. Publish #1 -> PUBLISHED
        MvcResult pub1 = mockMvc.perform(post("/api/v1/timetables/" + draftId + "/publish")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .header(HttpHeaders.IF_MATCH, redoEtag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\":\"Official term release\"}"))
                .andExpect(status().isCreated()).andReturn();
        UUID pub1Id = UUID.fromString(mapper.readTree(pub1.getResponse().getContentAsString()).get("version").get("id").asText());

        // Mutating published version via API is rejected (409)
        mockMvc.perform(patch("/api/v1/timetables/" + pub1Id)
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .header(HttpHeaders.IF_MATCH, pub1.getResponse().getHeader(HttpHeaders.ETAG))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Illegal Rename\"}"))
                .andExpect(status().isConflict());

        // DB trigger blocks direct mutation of published placements!
        assertThatThrownBy(() -> jdbc.update(
                "UPDATE ism_app.timetable_versions SET canonical_hash = ? WHERE id = ?",
                "0".repeat(64), pub1Id))
                .hasMessageContaining("immutable");

        // 7. Restore pub1 as new draft & publish #2 -> pub1 becomes SUPERSEDED!
        MvcResult restored = mockMvc.perform(post("/api/v1/timetables/" + pub1Id + "/restore")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Restored Draft 2\"}"))
                .andExpect(status().isCreated()).andReturn();
        UUID restoredId = UUID.fromString(mapper.readTree(restored.getResponse().getContentAsString()).get("version").get("id").asText());
        mockMvc.perform(post("/api/v1/timetables/" + restoredId + "/publish")
                        .cookie(schoolA.jsession(), schoolA.xsrf())
                        .header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .header(HttpHeaders.IF_MATCH, restored.getResponse().getHeader(HttpHeaders.ETAG))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\":\"Second official release\"}"))
                .andExpect(status().isCreated());

        JsonNode oldPub = mapper.readTree(mockMvc.perform(get("/api/v1/timetables/" + pub1Id)
                        .cookie(schoolA.jsession()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(oldPub.get("version").get("status").asText()).isEqualTo("SUPERSEDED");

        // Original generation alternative remained completely unchanged!
        JsonNode altsAfter = mapper.readTree(mockMvc.perform(get("/api/v1/generation-jobs/" + jobId + "/alternatives")
                        .cookie(schoolA.jsession()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(altsAfter.get("items").get(0).get("canonicalHash").asText()).isEqualTo(origAltHash);

        // 8. Cross-school isolation: School B gets 404
        SeededSchool schoolB = CanonicalReferenceSchoolFixture.seedFixtureA(mockMvc, mapper);
        mockMvc.perform(get("/api/v1/timetables/" + pub1Id).cookie(schoolB.jsession()))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/timetables/" + draftId + "/metadata").cookie(schoolB.jsession()))
                .andExpect(status().isNotFound());
    }
}
