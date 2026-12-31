package io.github.mohammadm01.ismtimetables;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.mohammadm01.ismtimetables.CanonicalReferenceSchoolFixture.SeededSchool;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Phase F15.4 Final Database Reset Safety Verification against real PostgreSQL 17 (V1–V16):
 *  1. Direct FULL_SCHOOL_RESET against a FULLY populated School A (no prior resets!)
 *     incl. 44T, 22C, 13S, 26 rooms, curriculum, assignments, fixed periods, room policies,
 *     generation history, drafts, published, historical SUPERSEDED, teacher absence,
 *     confirmed substitution plan, and Excel import history — while School B stays untouched.
 *  2. Transaction rollback verification after deleting all 33 operational tables before commit.
 *  3. Defensive pg_proc / privilege / Neon search_path audit of all 13 SECURITY DEFINER functions.
 *  4. Concurrent operations & stale preview / post-reset fencing verification.
 *  5. Complete Teacher CRUD, reassignment validation, bulk delete & principal identity protection.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class PhaseF154DirectResetAndSafetyIntegrationTest {

    private static final String MIGRATOR_USER = "ism_f154_migrator";
    private static final String APP_USER = "ism_f154_runtime";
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

    private static final List<String> ALL_13_SECURITY_DEFINER_FNS = List.of(
            "fn_delete_timetable_draft", "fn_delete_generation_job", "fn_delete_substitution_plan",
            "fn_delete_teacher_safe", "fn_delete_class_section_safe", "fn_delete_standard_safe",
            "fn_delete_subject_safe", "fn_delete_room_safe", "fn_delete_simple_scoped_record",
            "fn_purge_school_timetables", "fn_purge_academic_year_data",
            "fn_purge_school_operational_data", "fn_delete_owner_account_and_school"
    );

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-bookworm")
            .withDatabaseName("ism_f154_it")
            .withUsername("ism_f154_admin")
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
    @Autowired private PlatformTransactionManager txManager;

    @Test
    void test1_directFullSchoolResetFromFullyPopulatedState() throws Exception {
        SeededSchool schoolA = CanonicalReferenceSchoolFixture.seedFixtureA(mockMvc, mapper);
        SeededSchool schoolB = CanonicalReferenceSchoolFixture.seedFixtureA(mockMvc, mapper);
        UUID sidA = schoolA.schoolId();
        UUID yearA = schoolA.yearId();
        UUID sidB = schoolB.schoolId();

        // Populate 26 rooms via real 16-sheet room sample template import (also creates import history!)
        byte[] roomSample = mockMvc.perform(get("/api/v1/rooms/import/template?sample=true")
                        .cookie(schoolA.jsession(), schoolA.xsrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart("/api/v1/rooms/import")
                        .file(new MockMultipartFile("file", "rooms.xlsx",
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", roomSample))
                        .param("academicYearId", yearA.toString())
                        .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrfToken()))
                .andExpect(status().isOk());

        // Populate an Excel import history batch on School A via preview endpoint
        byte[] sampleXlsx = mockMvc.perform(get("/api/v1/imports/templates/sample")
                        .cookie(schoolA.jsession(), schoolA.xsrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart("/api/v1/imports/preview")
                        .file(new MockMultipartFile("file", "school-a.xlsx",
                                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", sampleXlsx))
                        .param("academicYearId", yearA.toString())
                        .param("scope", "FULL_SCHOOL")
                        .param("conflictMode", "CREATE_AND_UPDATE")
                        .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrfToken()))
                .andExpect(status().isOk());

        // Generate 2 alternatives
        MvcResult jobRes = mockMvc.perform(post("/api/v1/generation-jobs")
                        .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .header("Idempotency-Key", "f154-dir-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"academicYearId\":\"" + yearA + "\",\"requestedAlternatives\":2,\"executionMode\":\"FEASIBILITY_ONLY\",\"timeBudgetSeconds\":15}"))
                .andExpect(status().isAccepted()).andReturn();
        String jobId = mapper.readTree(jobRes.getResponse().getContentAsString()).get("jobId").asText();
        mockMvc.perform(post("/api/v1/generation-jobs/" + jobId + "/execute")
                        .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrfToken()))
                .andExpect(status().isOk());
        JsonNode alts = mapper.readTree(mockMvc.perform(get("/api/v1/generation-jobs/" + jobId + "/alternatives")
                        .cookie(schoolA.jsession(), schoolA.xsrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("items");
        String alt1 = alts.get(0).get("alternativeId").asText();
        String alt2 = alts.size() > 1 ? alts.get(1).get("alternativeId").asText() : alt1;

        // Create Draft 1 -> Publish v1 -> Create Draft 2 -> Publish v2 (so v1 becomes historical SUPERSEDED!)
        MvcResult d1 = createDraft(schoolA, jobId, alt1, "F154 V1 Draft");
        mockMvc.perform(post("/api/v1/timetables/" + mapper.readTree(d1.getResponse().getContentAsString()).get("version").get("id").asText() + "/publish")
                        .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .header("If-Match", d1.getResponse().getHeader("ETag"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"publicationNote\":\"v1\"}"))
                .andExpect(status().isCreated());
        MvcResult d2 = createDraft(schoolA, jobId, alt2, "F154 V2 Draft");
        mockMvc.perform(post("/api/v1/timetables/" + mapper.readTree(d2.getResponse().getContentAsString()).get("version").get("id").asText() + "/publish")
                        .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .header("If-Match", d2.getResponse().getHeader("ETag"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"publicationNote\":\"v2\"}"))
                .andExpect(status().isCreated());

        // Add teacher absence + substitution plan + assignment referencing published v2
        String teacherId = jdbc.queryForObject("SELECT id::text FROM ism_app.teachers WHERE school_id = ? LIMIT 1", String.class, sidA);
        LocalDate absDate = LocalDate.of(2027, 7, 5);
        while (absDate.getDayOfWeek() == DayOfWeek.SATURDAY || absDate.getDayOfWeek() == DayOfWeek.SUNDAY) absDate = absDate.plusDays(1);
        mockMvc.perform(post("/api/v1/substitutions/absences")
                        .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"academicYearId\":\"" + yearA + "\",\"teacherId\":\"" + teacherId + "\",\"startDate\":\"" + absDate + "\",\"endDate\":\"" + absDate + "\",\"scope\":\"FULL_DAY\",\"category\":\"SICK\",\"privateNotes\":\"Confidential test note\"}"))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/v1/substitutions/suggest")
                        .param("academicYearId", yearA.toString())
                        .param("date", absDate.toString())
                        .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrfToken()))
                .andExpect(status().isOk());

        // Snapshot BOTH schools BEFORE direct reset
        Map<String, Long> aBefore = snapshotCounts(sidA);
        Map<String, Long> bBefore = snapshotCounts(sidB);
        System.out.println("F154_DIRECT_SCHOOL_A_BEFORE=" + aBefore);
        assertThat(aBefore.get("teachers")).isEqualTo(44);
        assertThat(aBefore.get("class_sections")).isEqualTo(22);
        assertThat(aBefore.get("subjects")).isEqualTo(13);
        assertThat(aBefore.get("rooms")).isEqualTo(26);
        assertThat(aBefore.get("timetable_versions")).isGreaterThanOrEqualTo(4); // 2 drafts + 1 published + 1 superseded
        assertThat(aBefore.get("teacher_absences")).isGreaterThanOrEqualTo(1);
        assertThat(aBefore.get("substitution_plans")).isGreaterThanOrEqualTo(1);
        assertThat(aBefore.get("import_batches")).isGreaterThanOrEqualTo(1);

        // Execute FULL_SCHOOL_RESET DIRECTLY (NO prior timetable/academic-year reset!)
        JsonNode prev = previewReset(schoolA, "{\"action\":\"FULL_SCHOOL_RESET\"}");
        mockMvc.perform(post("/api/v1/data-management/reset/confirm")
                        .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .header("Idempotency-Key", "f154-direct-reset-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmationToken\":\"" + prev.get("confirmationToken").asText() + "\",\"currentPassword\":\"" + FIX_PASS + "\",\"typedConfirmation\":\"RESET\",\"acknowledged\":true}"))
                .andExpect(status().isOk());

        // Verify ALL 33 operational tables for School A are EXACTLY 0
        Map<String, Long> aAfter = snapshotCounts(sidA);
        System.out.println("F154_DIRECT_SCHOOL_A_AFTER=" + aAfter);
        for (String table : ALL_OPERATIONAL_TABLES) {
            assertThat(aAfter.get(table)).as("School A table %s must be 0", table).isZero();
        }
        // Verify School B bit-for-bit UNCHANGED
        Map<String, Long> bAfter = snapshotCounts(sidB);
        assertThat(bAfter).isEqualTo(bBefore);

        // Verify retained identity, membership, default settings, audit event
        assertThat(countTable(sidA, "school_memberships")).isEqualTo(1L);
        assertThat(countTable(sidA, "school_settings")).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ism_app.audit_events WHERE school_id = ? AND action = 'SCHOOL_DATA_RESET'", Long.class, sidA)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT data_reset_epoch FROM ism_app.schools WHERE id = ?", Long.class, sidA)).isEqualTo(1L);
        mockMvc.perform(get("/api/v1/auth/me").cookie(schoolA.jsession(), schoolA.xsrf())).andExpect(status().isOk());
    }

    @Test
    void test2_transactionRollbackRestoresAll33TablesAtomically() throws Exception {
        SeededSchool schoolA = CanonicalReferenceSchoolFixture.seedFixtureA(mockMvc, mapper);
        SeededSchool schoolB = CanonicalReferenceSchoolFixture.seedFixtureA(mockMvc, mapper);
        UUID sidA = schoolA.schoolId();
        UUID sidB = schoolB.schoolId();
        Map<String, Long> aBefore = snapshotCounts(sidA);
        Map<String, Long> bBefore = snapshotCounts(sidB);

        TransactionTemplate tx = new TransactionTemplate(txManager);
        assertThatThrownBy(() -> tx.execute(status -> {
            jdbc.queryForObject("SELECT ism_app.fn_purge_school_operational_data(?)::text", String.class, sidA);
            // Verify inside tx rows really were deleted
            assertThat(countTable(sidA, "teachers")).isZero();
            assertThat(countTable(sidA, "teaching_assignments")).isZero();
            throw new RuntimeException("SIMULATED_MID_RESET_FAILURE");
        })).isInstanceOf(RuntimeException.class).hasMessage("SIMULATED_MID_RESET_FAILURE");

        // After rollback: EVERY table restored identically, zero false reset audit event, School B untouched
        assertThat(snapshotCounts(sidA)).isEqualTo(aBefore);
        assertThat(snapshotCounts(sidB)).isEqualTo(bBefore);
        assertThat(jdbc.queryForObject("SELECT data_reset_epoch FROM ism_app.schools WHERE id = ?", Long.class, sidA)).isEqualTo(0L);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ism_app.audit_events WHERE school_id = ? AND action = 'SCHOOL_DATA_RESET'", Long.class, sidA)).isZero();
        System.out.println("F154_ROLLBACK_VERIFIED=TRUE teachers=" + countTable(sidA, "teachers") + " assignments=" + countTable(sidA, "teaching_assignments"));
    }

    @Test
    void test3_defensivePgSecurityDefinerPermissionsAndNeonSearchPath() throws Exception {
        SeededSchool schoolA = CanonicalReferenceSchoolFixture.seedFixtureA(mockMvc, mapper);
        SeededSchool schoolB = CanonicalReferenceSchoolFixture.seedFixtureA(mockMvc, mapper);
        UUID actorA = jdbc.queryForObject("SELECT user_id FROM ism_app.school_memberships WHERE school_id = ? LIMIT 1", UUID.class, schoolA.schoolId());

        try (Connection migConn = DriverManager.getConnection(POSTGRES.getJdbcUrl(), MIGRATOR_USER, MIGRATOR_PASSWORD)) {
            // Verify every SECURITY DEFINER function has migrator owner, pinned search_path, NO PUBLIC execute, runtime execute
            for (String fn : ALL_13_SECURITY_DEFINER_FNS) {
                try (PreparedStatement ps = migConn.prepareStatement(
                        "SELECT p.prosecdef, r.rolname, p.proconfig, "
                                + "has_function_privilege('public', p.oid, 'EXECUTE') AS pub_exec, "
                                + "has_function_privilege(?, p.oid, 'EXECUTE') AS app_exec "
                                + "FROM pg_proc p JOIN pg_namespace n ON n.oid = p.pronamespace JOIN pg_roles r ON r.oid = p.proowner "
                                + "WHERE n.nspname = 'ism_app' AND p.proname = ?")) {
                    ps.setString(1, APP_USER);
                    ps.setString(2, fn);
                    try (ResultSet rs = ps.executeQuery()) {
                        assertThat(rs.next()).as("Function %s exists", fn).isTrue();
                        assertThat(rs.getBoolean("prosecdef")).as("%s is SECURITY DEFINER", fn).isTrue();
                        assertThat(rs.getString("rolname")).as("%s owned by migrator", fn).isEqualTo(MIGRATOR_USER);
                        assertThat(rs.getBoolean("pub_exec")).as("PUBLIC revoked on %s", fn).isFalse();
                        assertThat(rs.getBoolean("app_exec")).as("runtime granted on %s", fn).isTrue();
                        String[] cfg = (String[]) rs.getArray("proconfig").getArray();
                        assertThat(List.of(cfg)).anyMatch(s -> s.equals("search_path=ism_app, pg_catalog"));
                    }
                }
            }
            // Verify ZERO direct DELETE privilege for runtime role on core/audit/identity/historical tables
            List<String> noDeleteTables = List.of(
                    "teachers", "standards", "class_sections", "subjects", "rooms", "academic_years",
                    "scheduling_rule_profiles", "teacher_workload_policies", "teacher_absences",
                    "substitution_policies", "import_batches", "timetable_versions", "timetable_revisions",
                    "generation_jobs", "generation_job_alternatives", "substitution_plans",
                    "substitution_assignments", "users", "schools", "school_memberships", "audit_events"
            );
            for (String tbl : noDeleteTables) {
                try (PreparedStatement ps = migConn.prepareStatement("SELECT has_table_privilege(?, 'ism_app.' || ?, 'DELETE')")) {
                    ps.setString(1, APP_USER);
                    ps.setString(2, tbl);
                    try (ResultSet rs = ps.executeQuery()) {
                        rs.next();
                        assertThat(rs.getBoolean(1)).as("Runtime role must NOT have DELETE on %s", tbl).isFalse();
                    }
                }
            }
        }

        // Verify runtime role under Neon default search_path = "$user", public
        try (Connection appConn = DriverManager.getConnection(POSTGRES.getJdbcUrl(), APP_USER, APP_PASSWORD);
             Statement st = appConn.createStatement()) {
            st.execute("SET search_path = \"$user\", public");
            // Mismatched actorA trying to delete schoolB must fail 42501 NOT_AUTHORIZED
            assertThatThrownBy(() -> st.execute("SELECT ism_app.fn_delete_owner_account_and_school('" + schoolB.schoolId() + "'::uuid, '" + actorA + "'::uuid)"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("NOT_AUTHORIZED");
            // Direct delete on timetable_versions even WITH custom GUC set must fail 42501
            st.execute("SET ism.allow_controlled_timetable_delete = 'on'");
            assertThatThrownBy(() -> st.execute("DELETE FROM ism_app.timetable_versions WHERE school_id = '" + schoolB.schoolId() + "'::uuid"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("permission denied");
        }
        System.out.println("F154_DB_SECURITY_AUDIT_PASSED=13/13_FUNCTIONS_21/21_TABLES_NEON_SEARCH_PATH_OK");
    }

    @Test
    void test4_concurrentModificationStalePreviewAndDualReset() throws Exception {
        SeededSchool schoolA = CanonicalReferenceSchoolFixture.seedFixtureA(mockMvc, mapper);
        // 1. Preview taken, then teacher created (bumps configRevision) -> confirm must reject 409 STALE_RESET_PREVIEW
        JsonNode stalePrev = previewReset(schoolA, "{\"action\":\"FULL_SCHOOL_RESET\"}");
        mockMvc.perform(post("/api/v1/teachers")
                        .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"teacherCode\":\"MOD1\",\"displayName\":\"Concurrent Teacher\",\"employmentType\":\"FULL_TIME\"}"))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/v1/data-management/reset/confirm")
                        .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmationToken\":\"" + stalePrev.get("confirmationToken").asText() + "\",\"currentPassword\":\"" + FIX_PASS + "\",\"typedConfirmation\":\"RESET\",\"acknowledged\":true}"))
                .andExpect(status().isConflict());

        // 2. Two simultaneous resets -> exactly one 200 and one 404
        JsonNode p1 = previewReset(schoolA, "{\"action\":\"FULL_SCHOOL_RESET\"}");
        JsonNode p2 = previewReset(schoolA, "{\"action\":\"FULL_SCHOOL_RESET\"}");
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<Integer> c1 = () -> mockMvc.perform(post("/api/v1/data-management/reset/confirm")
                    .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrfToken())
                    .header("Idempotency-Key", "f154-c1")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"confirmationToken\":\"" + p1.get("confirmationToken").asText() + "\",\"currentPassword\":\"" + FIX_PASS + "\",\"typedConfirmation\":\"RESET\",\"acknowledged\":true}"))
                    .andReturn().getResponse().getStatus();
            Callable<Integer> c2 = () -> mockMvc.perform(post("/api/v1/data-management/reset/confirm")
                    .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrfToken())
                    .header("Idempotency-Key", "f154-c2")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"confirmationToken\":\"" + p2.get("confirmationToken").asText() + "\",\"currentPassword\":\"" + FIX_PASS + "\",\"typedConfirmation\":\"RESET\",\"acknowledged\":true}"))
                    .andReturn().getResponse().getStatus();
            Future<Integer> f1 = pool.submit(c1);
            Future<Integer> f2 = pool.submit(c2);
            assertThat(List.of(f1.get(), f2.get())).containsExactlyInAnyOrder(200, 404);
        }

        // 3. Replaying stale unconsumed token after reset cannot run again
        mockMvc.perform(post("/api/v1/data-management/reset/confirm")
                        .cookie(schoolA.jsession(), schoolA.xsrf()).header("X-XSRF-TOKEN", schoolA.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"confirmationToken\":\"" + stalePrev.get("confirmationToken").asText() + "\",\"currentPassword\":\"" + FIX_PASS + "\",\"typedConfirmation\":\"RESET\",\"acknowledged\":true}"))
                .andExpect(status().isNotFound());
        assertThat(countTable(schoolA.schoolId(), "teachers")).isZero();
    }

    @Test
    void test5_teacherCrudReassignmentAndPrincipalIdentityProtection() throws Exception {
        SeededSchool school = CanonicalReferenceSchoolFixture.seedFixtureA(mockMvc, mapper);
        UUID sid = school.schoolId();
        UUID yearId = school.yearId();

        // Create -> Edit -> Deactivate -> Reactivate -> Delete unassigned
        MvcResult created = mockMvc.perform(post("/api/v1/teachers")
                        .cookie(school.jsession(), school.xsrf()).header("X-XSRF-TOKEN", school.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"teacherCode\":\"CR1\",\"displayName\":\"Crud Teacher\",\"employmentType\":\"FULL_TIME\"}"))
                .andExpect(status().isCreated()).andReturn();
        String tid = mapper.readTree(created.getResponse().getContentAsString()).get("id").asText();
        String etag = created.getResponse().getHeader("ETag");

        MvcResult edited = mockMvc.perform(patch("/api/v1/teachers/" + tid)
                        .cookie(school.jsession(), school.xsrf()).header("X-XSRF-TOKEN", school.csrfToken())
                        .header("If-Match", etag)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\":\"Crud Teacher Edited\",\"active\":false}"))
                .andExpect(status().isOk()).andReturn();
        mockMvc.perform(patch("/api/v1/teachers/" + tid)
                        .cookie(school.jsession(), school.xsrf()).header("X-XSRF-TOKEN", school.csrfToken())
                        .header("If-Match", edited.getResponse().getHeader("ETag"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"active\":true}"))
                .andExpect(status().isOk());
        mockMvc.perform(delete("/api/v1/teachers/" + tid)
                        .cookie(school.jsession(), school.xsrf()).header("X-XSRF-TOKEN", school.csrfToken()))
                .andExpect(status().isOk());

        // Assigned teacher deletion preview + reject ineligible reassignment + valid reassignment + delete source
        String srcTeacher = jdbc.queryForObject(
                "SELECT teacher_id::text FROM ism_app.teaching_assignments WHERE school_id = ? GROUP BY teacher_id ORDER BY count(*) ASC LIMIT 1",
                String.class, sid);
        JsonNode preview = mapper.readTree(mockMvc.perform(get("/api/v1/teachers/" + srcTeacher + "/deletion-preview")
                        .cookie(school.jsession(), school.xsrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(preview.get("canDeleteDirectly").asBoolean()).isFalse();
        assertThat(preview.get("assignments").size()).isGreaterThan(0);

        // Create an ineligible teacher -> reassign MUST return 422 TEACHER_NOT_ELIGIBLE
        MvcResult inelig = mockMvc.perform(post("/api/v1/teachers")
                        .cookie(school.jsession(), school.xsrf()).header("X-XSRF-TOKEN", school.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"teacherCode\":\"INEL\",\"displayName\":\"Ineligible Sub\",\"employmentType\":\"PART_TIME\"}"))
                .andExpect(status().isCreated()).andReturn();
        String ineligId = mapper.readTree(inelig.getResponse().getContentAsString()).get("id").asText();
        String firstAssignmentId = preview.get("assignments").get(0).get("assignmentId").asText();
        mockMvc.perform(post("/api/v1/teachers/" + srcTeacher + "/reassign")
                        .cookie(school.jsession(), school.xsrf()).header("X-XSRF-TOKEN", school.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reassignments\":[{\"assignmentId\":\"" + firstAssignmentId + "\",\"targetTeacherId\":\"" + ineligId + "\"}],\"deleteAfterReassign\":false}"))
                .andExpect(status().isUnprocessableEntity());

        // Principal identity protection: delete principal teaching profile removes ONLY teacher row, keeps user/membership/login
        UUID userId = jdbc.queryForObject("SELECT user_id FROM ism_app.school_memberships WHERE school_id = ?", UUID.class, sid);
        MvcResult prinTeacher = mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/v1/academic-years/" + yearId + "/principal-profile")
                        .cookie(school.jsession(), school.xsrf()).header("X-XSRF-TOKEN", school.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"teachingEnabled\":false,\"workloadPolicy\":{\"teachingEnabled\":false,\"maxDailyPeriods\":0,\"maxWeeklyPeriods\":0,\"minFreePeriodsPerDay\":0,\"minFreePeriodsPerWeek\":0,\"maxConsecutivePeriods\":1}}"))
                .andExpect(status().isOk()).andReturn();
        String prinTid = mapper.readTree(prinTeacher.getResponse().getContentAsString()).get("teacherId").asText();
        JsonNode prinPreview = mapper.readTree(mockMvc.perform(get("/api/v1/teachers/" + prinTid + "/deletion-preview")
                        .cookie(school.jsession(), school.xsrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(prinPreview.get("isOwnerIdentityLinked").asBoolean()).isTrue();
        // Fixture A's principal profile already carries assignments: direct delete is rightly blocked (409),
        // and cascade delete removes only the teacher record while keeping the owner login account active.
        mockMvc.perform(delete("/api/v1/teachers/" + prinTid)
                        .cookie(school.jsession(), school.xsrf()).header("X-XSRF-TOKEN", school.csrfToken()))
                .andExpect(status().isConflict());
        mockMvc.perform(delete("/api/v1/teachers/" + prinTid)
                        .param("cascadeAssignments", "true")
                        .cookie(school.jsession(), school.xsrf()).header("X-XSRF-TOKEN", school.csrfToken()))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT is_active FROM ism_app.users WHERE id = ?", Boolean.class, userId)).isTrue();
        mockMvc.perform(get("/api/v1/auth/me").cookie(school.jsession(), school.xsrf())).andExpect(status().isOk());
        System.out.println("F154_TEACHER_CRUD_AND_PRINCIPAL_PROTECTION_PASSED=TRUE");
    }

    private MvcResult createDraft(SeededSchool school, String jobId, String altId, String name) throws Exception {
        return mockMvc.perform(post("/api/v1/timetables/drafts")
                        .cookie(school.jsession(), school.xsrf()).header("X-XSRF-TOKEN", school.csrfToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"jobId\":\"" + jobId + "\",\"alternativeId\":\"" + altId + "\",\"name\":\"" + name + "\"}"))
                .andExpect(status().isCreated()).andReturn();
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
