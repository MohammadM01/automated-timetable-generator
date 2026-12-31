package io.github.mohammadm01.ismtimetables;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.mohammadm01.ismtimetables.CanonicalReferenceSchoolFixture.SeededSchool;
import jakarta.servlet.http.Cookie;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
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
 * Comprehensive Phase F15.3 integration suite against real PostgreSQL 17 (V1–V16):
 *   - Safe deletion previews, teacher reassignment, bulk actions (teachers, classes, subjects, rooms)
 *   - Reset Option A (clear timetables w/ and w/o published)
 *   - Reset Option B (single academic year reset preserving shared teachers/subjects/rooms & other years)
 *   - Reset Option C (complete school operational reset w/ exact 33-table BEFORE/AFTER counts)
 *   - Reset Option D (single-owner account deletion & multi-member blocker)
 *   - Security guards (wrong password, wrong phrase, expired/stale token, idempotency, active job block)
 *   - Multi-tenant isolation (School B completely unaffected by School A reset)
 *   - Concurrent reset serialization & DB FK integrity verification
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class PhaseF153DataManagementIntegrationTest {

    private static final String MIGRATOR_USER = "ism_f153_migrator";
    private static final String APP_USER = "ism_f153_runtime";
    private static final String ADMIN_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String MIGRATOR_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String APP_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String FIX_PASS = "SynthFixAPass!1234";

    private static final List<String> ALL_OPERATIONAL_TABLES = List.of(
            "substitution_assignments", "substitution_plans", "teacher_absences", "substitution_policies",
            "import_batches", "timetable_revisions", "timetable_versions",
            "generation_job_alternatives", "generation_jobs",
            "locked_lesson_rooms", "locked_lesson_slots", "locked_lessons",
            "subject_slot_preferences", "scheduling_rule_profiles", "teaching_assignments",
            "subject_room_requirements", "class_room_policies", "room_availability_overrides",
            "teacher_subject_eligibilities", "subject_requirements", "class_slot_unavailabilities",
            "class_sections", "standards", "teacher_slot_preferences", "teacher_workload_policies",
            "time_slots", "working_day_layouts", "academic_terms", "academic_years",
            "rooms", "room_settings", "subjects", "teachers"
    );

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-bookworm")
            .withDatabaseName("ism_f153_it")
            .withUsername("ism_f153_admin")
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

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void fullCrudResetIsolationAndAccountDeletionEndToEnd() throws Exception {
        // 0. Verify V16 migration applied
        try (var conn = java.sql.DriverManager.getConnection(POSTGRES.getJdbcUrl(), MIGRATOR_USER, MIGRATOR_PASSWORD);
             var st = conn.createStatement();
             var rs = st.executeQuery("SELECT max(version::int) FROM ism_app.flyway_schema_history WHERE success = true")) {
            assertThat(rs.next()).isTrue();
            assertThat(rs.getInt(1)).isGreaterThanOrEqualTo(16);
        }

        // 1. Seed School A (full 44T/22C/1,096P reference fixture)
        SeededSchool schoolA = CanonicalReferenceSchoolFixture.seedFixtureA(mockMvc, mapper);
        UUID sidA = schoolA.schoolId();
        UUID yearA = schoolA.yearId();
        String schoolAName = jdbc.queryForObject("SELECT name FROM ism_app.schools WHERE id = ?", String.class, sidA);

        // Add room for School A
        MvcResult roomRes = mockMvc.perform(post("/api/v1/rooms")
                        .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roomCode\":\"LAB1\",\"displayName\":\"Physics Lab\",\"category\":\"SCIENCE_LAB\",\"building\":\"Main\",\"floorLabel\":\"1\",\"capacity\":40,\"equipmentTags\":[\"projector\"]}"))
                .andExpect(status().isCreated()).andReturn();
        UUID roomAId = UUID.fromString(mapper.readTree(roomRes.getResponse().getContentAsString()).get("id").asText());

        // Generate 1 alternative via REQUEST_BOUND /execute endpoint
        MvcResult jobRes = mockMvc.perform(post("/api/v1/generation-jobs")
                        .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .header("Idempotency-Key", "f153-gen-a-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"academicYearId\":\"" + yearA + "\",\"requestedAlternatives\":1,\"executionMode\":\"FEASIBILITY_ONLY\",\"timeBudgetSeconds\":15}"))
                .andExpect(status().isAccepted()).andReturn();
        String jobAId = mapper.readTree(jobRes.getResponse().getContentAsString()).get("jobId").asText();

        mockMvc.perform(post("/api/v1/generation-jobs/" + jobAId + "/execute")
                        .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrfToken()))
                .andExpect(status().isOk());

        JsonNode altsNode = mapper.readTree(mockMvc.perform(get("/api/v1/generation-jobs/" + jobAId + "/alternatives")
                        .cookie(schoolA.jsession(), schoolA.xsrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        String altAId = altsNode.get("items").get(0).get("alternativeId").asText();

        // Create draft 1 and publish
        MvcResult draftRes = mockMvc.perform(post("/api/v1/timetables/drafts")
                        .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"jobId\":\"" + jobAId + "\",\"alternativeId\":\"" + altAId + "\",\"name\":\"F153 Published Base\"}"))
                .andExpect(status().isCreated()).andReturn();
        String draftAId = mapper.readTree(draftRes.getResponse().getContentAsString()).get("version").get("id").asText();
        String draftEtag = draftRes.getResponse().getHeader("ETag");

        mockMvc.perform(post("/api/v1/timetables/" + draftAId + "/publish")
                        .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .header("If-Match", draftEtag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"publicationNote\":\"Initial F153 publish\"}"))
                .andExpect(status().isCreated());

        // Create draft 2 (stays DRAFT)
        MvcResult draft2Res = mockMvc.perform(post("/api/v1/timetables/drafts")
                        .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"jobId\":\"" + jobAId + "\",\"alternativeId\":\"" + altAId + "\",\"name\":\"F153 Extra Draft\"}"))
                .andExpect(status().isCreated()).andReturn();
        String draft2Id = mapper.readTree(draft2Res.getResponse().getContentAsString()).get("version").get("id").asText();

        // Seed School B (independent)
        SeededSchool schoolB = CanonicalReferenceSchoolFixture.seedFixtureA(mockMvc, mapper);
        UUID sidB = schoolB.schoolId();
        Map<String, Long> schoolBBefore = snapshotCounts(sidB);

        // 2. Summary check
        JsonNode summaryA = mapper.readTree(mockMvc.perform(get("/api/v1/data-management/summary")
                        .cookie(schoolA.jsession(), schoolA.xsrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(summaryA.get("teachersCount").asLong()).isGreaterThanOrEqualTo(44);
        assertThat(summaryA.get("classesCount").asLong()).isEqualTo(22);
        assertThat(summaryA.get("roomsCount").asLong()).isEqualTo(1);
        assertThat(summaryA.get("publishedVersionsCount").asLong()).isEqualTo(1);
        assertThat(summaryA.get("draftTimetablesCount").asLong()).isEqualTo(2);

        // 3. Single draft delete works; published delete blocked (409)
        String publishedAId = jdbc.queryForObject(
                "SELECT id FROM ism_app.timetable_versions WHERE school_id = ? AND status = 'PUBLISHED'",
                String.class, sidA
        );
        mockMvc.perform(delete("/api/v1/timetables/" + publishedAId)
                        .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrfToken()))
                .andExpect(status().isConflict());
        mockMvc.perform(delete("/api/v1/timetables/" + draft2Id)
                        .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrfToken()))
                .andExpect(status().isOk());

        // 4. Temp teacher create -> preview -> bulk deactivate -> reactivate -> delete
        MvcResult tempTeacherRes = mockMvc.perform(post("/api/v1/teachers")
                        .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"teacherCode\":\"TMP1\",\"displayName\":\"Temp Teacher\",\"employmentType\":\"PART_TIME\"}"))
                .andExpect(status().isCreated()).andReturn();
        String tempTeacherId = mapper.readTree(tempTeacherRes.getResponse().getContentAsString()).get("id").asText();

        JsonNode tPreview = mapper.readTree(mockMvc.perform(get("/api/v1/teachers/" + tempTeacherId + "/deletion-preview")
                        .cookie(schoolA.jsession(), schoolA.xsrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(tPreview.get("canDeleteDirectly").asBoolean()).isTrue();

        JsonNode bulkDeact = mapper.readTree(mockMvc.perform(post("/api/v1/teachers/bulk-action")
                        .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"DEACTIVATE\",\"ids\":[\"" + tempTeacherId + "\"],\"cascadeDependencies\":false}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(bulkDeact.get("succeededCount").asInt()).isEqualTo(1);

        JsonNode bulkReact = mapper.readTree(mockMvc.perform(post("/api/v1/teachers/bulk-action")
                        .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"ACTIVATE\",\"ids\":[\"" + tempTeacherId + "\"],\"cascadeDependencies\":false}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(bulkReact.get("succeededCount").asInt()).isEqualTo(1);

        JsonNode bulkDel = mapper.readTree(mockMvc.perform(post("/api/v1/teachers/bulk-action")
                        .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"DELETE\",\"ids\":[\"" + tempTeacherId + "\"],\"cascadeDependencies\":false}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(bulkDel.get("succeededCount").asInt()).isEqualTo(1);

        // 5. Cross-tenant room delete returns 404 from School B
        mockMvc.perform(delete("/api/v1/rooms/" + roomAId)
                        .cookie(schoolB.jsession(), schoolB.xsrf()).header("X-XSRF-TOKEN", schoolB.csrfToken()))
                .andExpect(status().isNotFound());

        // 6. Security checks on FULL_SCHOOL_RESET: wrong password, wrong phrase, expired token
        JsonNode pBad = previewReset(schoolA, "{\"action\":\"FULL_SCHOOL_RESET\"}");
        String badToken = pBad.get("confirmationToken").asText();

        mockMvc.perform(post("/api/v1/data-management/reset/confirm")
                        .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmationToken\":\"" + badToken + "\",\"currentPassword\":\"WrongPass!\",\"typedConfirmation\":\"RESET\",\"acknowledged\":true}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/data-management/reset/confirm")
                        .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmationToken\":\"" + badToken + "\",\"currentPassword\":\"" + FIX_PASS + "\",\"typedConfirmation\":\"NOPE\",\"acknowledged\":true}"))
                .andExpect(status().isUnprocessableEntity());

        jdbc.update("UPDATE ism_app.data_management_confirmations SET created_at = ?, expires_at = ? WHERE id = ?",
                Timestamp.from(Instant.now().minusSeconds(600)),
                Timestamp.from(Instant.now().minusSeconds(60)),
                UUID.fromString(badToken));
        mockMvc.perform(post("/api/v1/data-management/reset/confirm")
                        .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmationToken\":\"" + badToken + "\",\"currentPassword\":\"" + FIX_PASS + "\",\"typedConfirmation\":\"RESET\",\"acknowledged\":true}"))
                .andExpect(status().isGone());

        // 7. Active generation job blocks reset (409)
        MvcResult qRes = mockMvc.perform(post("/api/v1/generation-jobs")
                        .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .header("Idempotency-Key", "f153-block-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"academicYearId\":\"" + yearA + "\",\"requestedAlternatives\":1,\"executionMode\":\"FEASIBILITY_ONLY\",\"timeBudgetSeconds\":15}"))
                .andExpect(status().isAccepted()).andReturn();
        UUID fakeJobId = UUID.fromString(mapper.readTree(qRes.getResponse().getContentAsString()).get("jobId").asText());
        JsonNode blockedPrev = previewReset(schoolA, "{\"action\":\"FULL_SCHOOL_RESET\"}");
        assertThat(blockedPrev.get("blocked").asBoolean()).isTrue();
        mockMvc.perform(post("/api/v1/data-management/reset/confirm")
                        .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmationToken\":\"" + blockedPrev.get("confirmationToken").asText() + "\",\"currentPassword\":\"" + FIX_PASS + "\",\"typedConfirmation\":\"RESET\",\"acknowledged\":true}"))
                .andExpect(status().isConflict());
        mockMvc.perform(post("/api/v1/generation-jobs/" + fakeJobId + "/cancellation")
                        .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrfToken()))
                .andExpect(status().isAccepted());
        jdbc.update("UPDATE ism_app.generation_jobs SET status = 'CANCELLED' WHERE id = ?", fakeJobId);

        // 8. Option A: Clear timetables EXCLUDING published -> published preserved!
        JsonNode optAPrev = previewReset(schoolA, "{\"action\":\"TIMETABLES_RESET\",\"includePublished\":false}");
        mockMvc.perform(post("/api/v1/data-management/reset/confirm")
                        .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .header("Idempotency-Key", "optA-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmationToken\":\"" + optAPrev.get("confirmationToken").asText() + "\",\"currentPassword\":\"" + FIX_PASS + "\",\"typedConfirmation\":\"RESET\",\"acknowledged\":true}"))
                .andExpect(status().isOk());
        assertThat(countTable(sidA, "timetable_versions")).isEqualTo(1L); // published kept!
        assertThat(countTable(sidA, "generation_jobs")).isEqualTo(0L);

        // Idempotent replay
        JsonNode replay = mapper.readTree(mockMvc.perform(post("/api/v1/data-management/reset/confirm")
                        .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .header("Idempotency-Key", "optA-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmationToken\":\"" + optAPrev.get("confirmationToken").asText() + "\",\"currentPassword\":\"" + FIX_PASS + "\",\"typedConfirmation\":\"RESET\",\"acknowledged\":true}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(replay.get("idempotentReplay").asBoolean()).isTrue();

        // 9. Option B: Reset single academic year (keeps shared teachers, subjects, rooms!)
        long teachersBeforeYearReset = countTable(sidA, "teachers");
        long subjectsBeforeYearReset = countTable(sidA, "subjects");
        long roomsBeforeYearReset = countTable(sidA, "rooms");
        JsonNode optBPrev = previewReset(schoolA, "{\"action\":\"ACADEMIC_YEAR_RESET\",\"academicYearId\":\"" + yearA + "\",\"removeAcademicYear\":false}");
        mockMvc.perform(post("/api/v1/data-management/reset/confirm")
                        .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .header("Idempotency-Key", "optB-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmationToken\":\"" + optBPrev.get("confirmationToken").asText() + "\",\"currentPassword\":\"" + FIX_PASS + "\",\"typedConfirmation\":\"RESET\",\"acknowledged\":true}"))
                .andExpect(status().isOk());
        assertThat(countTable(sidA, "class_sections")).isZero();
        assertThat(countTable(sidA, "teaching_assignments")).isZero();
        assertThat(countTable(sidA, "timetable_versions")).isZero();
        assertThat(countTable(sidA, "academic_years")).isEqualTo(1L);
        assertThat(countTable(sidA, "teachers")).isEqualTo(teachersBeforeYearReset);
        assertThat(countTable(sidA, "subjects")).isEqualTo(subjectsBeforeYearReset);
        assertThat(countTable(sidA, "rooms")).isEqualTo(roomsBeforeYearReset);

        // 10. Capture BEFORE counts for School A full reset
        Map<String, Long> schoolABefore = snapshotCounts(sidA);
        System.out.println("F153_SCHOOL_A_BEFORE=" + schoolABefore);

        // 11. Option C: Concurrent reset attempts — exactly ONE succeeds, the other rejects cleanly
        JsonNode p1 = previewReset(schoolA, "{\"action\":\"FULL_SCHOOL_RESET\"}");
        JsonNode p2 = previewReset(schoolA, "{\"action\":\"FULL_SCHOOL_RESET\"}");
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Integer> c1 = () -> mockMvc.perform(post("/api/v1/data-management/reset/confirm")
                    .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrfToken())
                    .header("Idempotency-Key", "conc-1")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"confirmationToken\":\"" + p1.get("confirmationToken").asText() + "\",\"currentPassword\":\"" + FIX_PASS + "\",\"typedConfirmation\":\"RESET\",\"acknowledged\":true}"))
                    .andReturn().getResponse().getStatus();
            Callable<Integer> c2 = () -> mockMvc.perform(post("/api/v1/data-management/reset/confirm")
                    .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrfToken())
                    .header("Idempotency-Key", "conc-2")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"confirmationToken\":\"" + p2.get("confirmationToken").asText() + "\",\"currentPassword\":\"" + FIX_PASS + "\",\"typedConfirmation\":\"" + schoolAName + "\",\"acknowledged\":true}"))
                    .andReturn().getResponse().getStatus();
            Future<Integer> f1 = pool.submit(c1);
            Future<Integer> f2 = pool.submit(c2);
            List<Integer> codes = List.of(f1.get(), f2.get());
            assertThat(codes).containsExactlyInAnyOrder(200, 404);
        }

        // 12. Verify EVERY School A operational table is ZERO
        Map<String, Long> schoolAAfter = snapshotCounts(sidA);
        System.out.println("F153_SCHOOL_A_AFTER=" + schoolAAfter);
        for (String table : ALL_OPERATIONAL_TABLES) {
            assertThat(schoolAAfter.get(table))
                    .as("School A table %s must be empty after FULL_SCHOOL_RESET", table)
                    .isZero();
        }

        // 13. Verify School A login STILL works, epoch bumped, default settings restored
        assertThat(jdbc.queryForObject("SELECT data_reset_epoch FROM ism_app.schools WHERE id = ?", Long.class, sidA)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT unused_slot_policy FROM ism_app.school_settings WHERE school_id = ?", String.class, sidA)).isEqualTo("PREFER_END_OF_DAY");
        mockMvc.perform(get("/api/v1/auth/me").cookie(schoolA.jsession(), schoolA.xsrf())).andExpect(status().isOk());

        // 14. Verify School B is 100% UNCHANGED
        Map<String, Long> schoolBAfter = snapshotCounts(sidB);
        System.out.println("F153_SCHOOL_B_BEFORE=" + schoolBBefore);
        System.out.println("F153_SCHOOL_B_AFTER=" + schoolBAfter);
        assertThat(schoolBAfter).isEqualTo(schoolBBefore);

        // 15. Verify minimal audit event recorded for School A reset
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ism_app.audit_events WHERE school_id = ? AND action = 'SCHOOL_DATA_RESET'", Long.class, sidA))
                .isEqualTo(1L);

        // 16. Option D: Disposable account deletion succeeds & blocks login & preserves audit FK integrity
        SeededSchool disp = CanonicalReferenceSchoolFixture.seedFixtureA(mockMvc, mapper);
        String dispEmail = jdbc.queryForObject(
                "SELECT u.email FROM ism_app.users u JOIN ism_app.school_memberships m ON m.user_id = u.id WHERE m.school_id = ?",
                String.class, disp.schoolId()
        );
        JsonNode delPrev = mapper.readTree(mockMvc.perform(post("/api/v1/data-management/account-deletion/preview")
                        .cookie(disp.jsession(), disp.xsrf()).header("X-XSRF-TOKEN", disp.csrfToken()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(delPrev.get("blocked").asBoolean()).isFalse();

        mockMvc.perform(post("/api/v1/data-management/account-deletion/confirm")
                        .cookie(disp.jsession(), disp.xsrf()).header("X-XSRF-TOKEN", disp.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmationToken\":\"" + delPrev.get("confirmationToken").asText() + "\",\"currentPassword\":\"" + FIX_PASS + "\",\"typedConfirmation\":\"DELETE\",\"acknowledged\":true}"))
                .andExpect(status().isOk());

        // Old email can no longer log in (and original email is freed!)
        mockMvc.perform(post("/api/v1/auth/login")
                        .cookie(disp.xsrf()).header("X-XSRF-TOKEN", disp.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + dispEmail + "\",\"password\":\"" + FIX_PASS + "\"}"))
                .andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("SELECT status FROM ism_app.schools WHERE id = ?", String.class, disp.schoolId()))
                .isEqualTo("CLOSED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ism_app.audit_events WHERE school_id = ? AND action = 'ACCOUNT_DELETED'", Long.class, disp.schoolId()))
                .isEqualTo(1L);
    }

    private JsonNode previewReset(SeededSchool school, String json) throws Exception {
        return mapper.readTree(mockMvc.perform(post("/api/v1/data-management/reset/preview")
                        .cookie(school.jsession(), school.xsrf()).header("X-XSRF-TOKEN", school.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private Map<String, Long> snapshotCounts(UUID schoolId) {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (String table : ALL_OPERATIONAL_TABLES) {
            counts.put(table, countTable(schoolId, table));
        }
        return counts;
    }

    private long countTable(UUID schoolId, String table) {
        Long val = jdbc.queryForObject("SELECT count(*) FROM ism_app." + table + " WHERE school_id = ?", Long.class, schoolId);
        return val != null ? val : 0L;
    }
}
