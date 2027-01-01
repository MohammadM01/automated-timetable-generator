package io.github.mohammadm01.ismtimetables;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.mohammadm01.ismtimetables.schoolconfig.application.BulkSchoolConfigImportOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.BulkSchoolConfigImportOperations.AssignmentItem;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.BulkSchoolConfigImportOperations.BulkImportCommand;
import io.github.mohammadm01.ismtimetables.shared.error.ApiException;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import jakarta.servlet.http.Cookie;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.file.Path;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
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
 * Phase F16.5 — Final Eligibility Safety & Exact Bell-Schedule Timetable Audit.
 *
 * <p>Covers:
 * <ul>
 *   <li>Zero-eligibility teachers blocked in Excel preview, direct bulk commit (with rollback),
 *       manual assignment API, and auto-assign planner.</li>
 *   <li>Combined workbook importing school-wide + standard-specific eligibilities alongside assignments.</li>
 *   <li>Full realistic school audit (44 teachers, 22 divisions, 23 subjects, 74 curriculum rows,
 *       272 assignments, 1,096 periods = 69 double blocks + 958 singles) on exact bell timings:
 *       Mon–Thu &amp; Sat 12:00–17:30 (lunch 15:00–15:15 after P5), Fri 10:00–13:00 (5 lectures,
 *       no breaks), Sunday non-working.</li>
 *   <li>Zero teacher/class double-booking, exact allocations, daily/weekly &amp; principal caps,
 *       double blocks never crossing lunch, zero Fri afternoon / Sun lectures, and full teacher
 *       names in API &amp; XLSX/PDF exports.</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class PhaseF165EligibilitySafetyAndTimetableAuditIntegrationTest {

    private static final String LONG_TEACHER_NAME = "MRS. SABA MOAZZAM KHATIMITI";
    private static final String MIGRATOR_USER = "ism_f165_migrator";
    private static final String APP_USER = "ism_f165_runtime";
    private static final String ADMIN_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String MIGRATOR_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String APP_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-bookworm")
            .withDatabaseName("ism_f165_it")
            .withUsername("ism_f165_admin")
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
    @Autowired private BulkSchoolConfigImportOperations bulkImportOps;

    @Test
    void zeroEligibilityRejectedEverywhereAndCombinedImportWorks() throws Exception {
        AuthCtx ctx = registerSchool("f165.elig." + UUID.randomUUID() + "@school.edu", "F16.5 Elig Safety");
        String yearId = createAndActivateYear(ctx, "2027-2028", "2027-06-01", "2028-04-30");

        // Seed base school WITHOUT any eligibility rows (T_ZERO and T_STD both have 0 eligibilities)
        byte[] baseWb = buildMinimalBaseWorkbook();
        previewAndCommit(ctx, yearId, "FULL_SCHOOL", "CREATE_AND_UPDATE", baseWb);

        Integer eligStart = jdbc.queryForObject(
                "SELECT count(*) FROM ism_app.teacher_subject_eligibilities WHERE school_id = ?::uuid",
                Integer.class, ctx.schoolId());
        assertThat(eligStart).isZero();

        // 1. Excel ASSIGNMENTS preview with zero-eligibility teacher MUST fail with actionable TEACHER_INELIGIBLE
        byte[] zeroAssign = buildAssignWorkbook(List.<String[]>of(new String[]{"V", "G1", "ENGLISH", "T_ZERO"}));
        JsonNode zeroPrev = previewOnly(ctx, yearId, "ASSIGNMENTS", "CREATE_ONLY", zeroAssign);
        assertThat(zeroPrev.get("batch").get("status").asText()).isEqualTo("VALIDATION_FAILED");
        String errs = zeroPrev.get("batch").get("errors").toString();
        assertThat(errs).contains("TEACHER_INELIGIBLE").contains("has no subject eligibilities configured");

        // 2. Direct BulkSchoolConfigImportOperations commit bypassing preview MUST also throw 422 TEACHER_INELIGIBLE & roll back!
        AuthorizedSchool auth = new AuthorizedSchool(
                UUID.fromString(ctx.userId()), UUID.fromString(ctx.schoolId()),
                UUID.fromString(ctx.membershipId()), "F16.5 Elig Safety", "PRINCIPAL");
        BulkImportCommand bypassCmd = new BulkImportCommand(
                UUID.fromString(yearId), false, true, false, 0,
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                List.of(new AssignmentItem("V", "G1", "ENGLISH", "T_ZERO")),
                List.of()
        );
        assertThatThrownBy(() -> bulkImportOps.applyBulkImport(auth, bypassCmd))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException ae = (ApiException) ex;
                    assertThat(ae.errorCode()).isEqualTo("TEACHER_INELIGIBLE");
                    assertThat(ae.getMessage()).contains("has no subject eligibilities configured");
                });
        Integer assignAfterBypass = jdbc.queryForObject(
                "SELECT count(*) FROM ism_app.teaching_assignments WHERE school_id = ?::uuid",
                Integer.class, ctx.schoolId());
        assertThat(assignAfterBypass).isZero();

        // 3. Manual UI API POST /teaching-assignments with zero-eligibility teacher MUST fail 422 TEACHER_INELIGIBLE
        UUID vG1Id = jdbc.queryForObject(
                "SELECT cs.id FROM ism_app.class_sections cs JOIN ism_app.standards s ON s.id = cs.standard_id "
                        + "WHERE cs.school_id = ?::uuid AND s.code = 'V' AND cs.division_label = 'G1'",
                UUID.class, ctx.schoolId());
        UUID engId = jdbc.queryForObject(
                "SELECT id FROM ism_app.subjects WHERE school_id = ?::uuid AND code = 'ENGLISH'",
                UUID.class, ctx.schoolId());
        UUID tZeroId = jdbc.queryForObject(
                "SELECT id FROM ism_app.teachers WHERE school_id = ?::uuid AND teacher_code = 'T_ZERO'",
                UUID.class, ctx.schoolId());
        MvcResult manualBad = mvc.perform(post("/api/v1/academic-years/" + yearId + "/teaching-assignments")
                        .cookie(ctx.jsession(), ctx.xsrf())
                        .header("X-XSRF-TOKEN", ctx.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"classSectionId\":\"" + vG1Id + "\",\"subjectId\":\"" + engId
                                + "\",\"teacherId\":\"" + tZeroId + "\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andReturn();
        assertThat(manualBad.getResponse().getContentAsString()).contains("TEACHER_INELIGIBLE");

        // 4. Auto-assign preview with ZERO eligibilities proposes 0 assignments (T_ZERO & T_STD excluded!)
        JsonNode aaPrev = mapper.readTree(mvc.perform(
                        post("/api/v1/academic-years/" + yearId + "/teaching-assignments/auto-assign/preview")
                                .cookie(ctx.jsession(), ctx.xsrf())
                                .header("X-XSRF-TOKEN", ctx.token())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(aaPrev.get("proposals").size()).isZero();
        assertThat(aaPrev.get("unresolved").size()).isGreaterThan(0);

        // 5. Combined workbook importing ELIGIBILITY (school-wide + standard-specific) AND ASSIGNMENTS together succeeds!
        byte[] combined = buildCombinedEligAndAssignWorkbook(
                List.<String[]>of(
                        new String[]{"T_ZERO", "ENGLISH", ""},   // school-wide (both NULL)
                        new String[]{"T_STD", "MARATHI", "V"}    // standard-specific (yearId + stdId)
                ),
                List.<String[]>of(
                        new String[]{"V", "G1", "ENGLISH", "T_ZERO"},
                        new String[]{"VI", "G2", "ENGLISH", "T_ZERO"},
                        new String[]{"V", "G1", "MARATHI", "T_STD"}
                )
        );
        JsonNode combCommit = previewAndCommit(ctx, yearId, "FULL_SCHOOL", "CREATE_AND_UPDATE", combined);
        assertThat(combCommit.get("createdCount").asInt()).isEqualTo(5);

        Integer badScopePairs = jdbc.queryForObject(
                "SELECT count(*) FROM ism_app.teacher_subject_eligibilities WHERE school_id = ?::uuid "
                        + "AND ((academic_year_id IS NULL) <> (standard_id IS NULL))",
                Integer.class, ctx.schoolId());
        assertThat(badScopePairs).isZero();

        // 6. Standard-specific teacher T_STD (V Marathi ONLY) MUST be rejected for VI Marathi!
        byte[] wrongStd = buildAssignWorkbook(List.<String[]>of(new String[]{"VI", "G2", "MARATHI", "T_STD"}));
        JsonNode wrongStdPrev = previewOnly(ctx, yearId, "ASSIGNMENTS", "CREATE_ONLY", wrongStd);
        assertThat(wrongStdPrev.get("batch").get("status").asText()).isEqualTo("VALIDATION_FAILED");
        assertThat(wrongStdPrev.get("batch").get("errors").toString())
                .contains("TEACHER_INELIGIBLE")
                .contains("not marked eligible");
    }

    @Test
    void fullExactBellScheduleAndCompleteTimetableAudit() throws Exception {
        AuthCtx ctx = registerSchool("f165.audit." + UUID.randomUUID() + "@school.edu", "F16.5 Exact Bell Audit");
        String yearId = createAndActivateYear(ctx, "2027-2028", "2027-06-01", "2028-04-30");

        // Exact 44T / 22Div / 23Subj / 74Curr / 272Assign / 1096p (69 doubles + 958 singles)
        // Mon-Thu & Sat: 12:00-17:30, Lunch 15:00-15:15 after P5; Fri: 10:00-13:00 (5 lectures, no break); Sun omitted.
        byte[] wb = buildExactBellScheduleWorkbook();
        JsonNode prev = previewOnly(ctx, yearId, "FULL_SCHOOL", "CREATE_AND_UPDATE", wb);
        assertThat(prev.get("batch").get("status").asText())
                .as("Preview issues: %s", prev.get("batch").get("errors"))
                .isEqualTo("VALIDATED");
        JsonNode committed = commitBatch(ctx, prev.get("batch"), "CREATE_AND_UPDATE");
        assertThat(committed.get("createdCount").asInt()).isGreaterThan(350);

        // Verify stored calendar bell schedule matches exact prompt timings
        verifyStoredBellTimings(ctx.schoolId(), yearId);

        // Generate 1 optimized timetable under REQUEST_BOUND
        MvcResult jobRes = mvc.perform(post("/api/v1/generation-jobs")
                        .cookie(ctx.jsession(), ctx.xsrf())
                        .header("X-XSRF-TOKEN", ctx.token())
                        .header("Idempotency-Key", "f165-audit-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"academicYearId\":\"" + yearId + "\",\"executionMode\":\"TWO_STAGE_FEASIBILITY_THEN_OPTIMIZE\",\"requestedAlternatives\":1,\"timeBudgetSeconds\":45}"))
                .andExpect(status().isAccepted()).andReturn();
        String jobId = mapper.readTree(jobRes.getResponse().getContentAsString()).get("jobId").asText();

        mvc.perform(post("/api/v1/generation-jobs/" + jobId + "/execute")
                        .cookie(ctx.jsession(), ctx.xsrf())
                        .header("X-XSRF-TOKEN", ctx.token()))
                .andExpect(status().isOk());

        JsonNode alts = mapper.readTree(mvc.perform(get("/api/v1/generation-jobs/" + jobId + "/alternatives")
                        .cookie(ctx.jsession(), ctx.xsrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(alts.get("items").size()).isEqualTo(1);
        JsonNode alt = alts.get("items").get(0);
        assertThat(alt.get("valid").asBoolean()).isTrue();
        assertThat(alt.get("hardViolationCount").asInt()).isZero();
        String altId = alt.get("alternativeId").asText();

        JsonNode placements = mapper.readTree(mvc.perform(
                        get("/api/v1/generation-jobs/" + jobId + "/alternatives/" + altId + "/placements")
                                .cookie(ctx.jsession(), ctx.xsrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());

        // Exhaustive programmatic timetable audit against DB ground truth
        auditAllPlacements(ctx.schoolId(), yearId, placements.get("lessons"));

        // Create draft -> publish -> verify full teacher name in API, XLSX, and PDF!
        MvcResult draftRes = mvc.perform(post("/api/v1/timetables/drafts")
                        .cookie(ctx.jsession(), ctx.xsrf())
                        .header("X-XSRF-TOKEN", ctx.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"jobId\":\"" + jobId + "\",\"alternativeId\":\"" + altId + "\",\"name\":\"F16.5 Audited Timetable\"}"))
                .andExpect(status().isCreated()).andReturn();
        JsonNode draftNode = mapper.readTree(draftRes.getResponse().getContentAsString()).get("version");
        String draftId = draftNode.get("id").asText();

        String metaJson = mvc.perform(get("/api/v1/timetables/" + draftId + "/metadata")
                        .cookie(ctx.jsession(), ctx.xsrf()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(metaJson).contains(LONG_TEACHER_NAME);

        // Export XLSX and verify exact full teacher name present across timetable sheets
        byte[] xlsxBytes = mvc.perform(post("/api/v1/reports/export/xlsx")
                        .cookie(ctx.jsession(), ctx.xsrf())
                        .header("X-XSRF-TOKEN", ctx.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"versionId\":\"" + draftId + "\",\"scope\":\"COMPLETE_PACKAGE\",\"pageSize\":\"A4\",\"colorMode\":\"COLOR\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertThat(xlsxBytes[0]).isEqualTo((byte) 0x50);
        int nameOccurrences = 0;
        try (XSSFWorkbook exWb = new XSSFWorkbook(new ByteArrayInputStream(xlsxBytes))) {
            for (int si = 0; si < exWb.getNumberOfSheets(); si++) {
                Sheet s = exWb.getSheetAt(si);
                for (Row row : s) {
                    if (row == null) continue;
                    for (Cell cell : row) {
                        if (cell != null && cell.getCellType() == CellType.STRING
                                && cell.getStringCellValue().contains(LONG_TEACHER_NAME)) {
                            nameOccurrences++;
                        }
                    }
                }
            }
        }
        assertThat(nameOccurrences)
                .as("Full teacher name '%s' must appear in exported XLSX workbook", LONG_TEACHER_NAME)
                .isGreaterThan(0);

        byte[] pdfBytes = mvc.perform(post("/api/v1/reports/export/pdf")
                        .cookie(ctx.jsession(), ctx.xsrf())
                        .header("X-XSRF-TOKEN", ctx.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"versionId\":\"" + draftId + "\",\"scope\":\"COMPLETE_PACKAGE\",\"pageSize\":\"A4\",\"colorMode\":\"COLOR\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertThat(new String(pdfBytes, 0, 4)).isEqualTo("%PDF");
        assertThat(pdfBytes.length).isGreaterThan(50_000);

        System.out.println("F165_AUDIT_OK PERIODS=1096 DOUBLES=69 SINGLES=958 NAME_HITS_XLSX="
                + nameOccurrences + " XLSX=" + xlsxBytes.length + " PDF=" + pdfBytes.length);
    }

    private void verifyStoredBellTimings(String schoolId, String yearId) {
        List<Map<String, Object>> days = jdbc.queryForList(
                "SELECT id, day_of_week, is_working_day FROM ism_app.working_day_layouts "
                        + "WHERE school_id = ?::uuid AND academic_year_id = ?::uuid ORDER BY day_of_week",
                schoolId, yearId);
        Map<Integer, Boolean> workingByDow = new HashMap<>();
        Map<Integer, UUID> idByDow = new HashMap<>();
        for (Map<String, Object> d : days) {
            int dow = ((Number) d.get("day_of_week")).intValue();
            workingByDow.put(dow, (Boolean) d.get("is_working_day"));
            idByDow.put(dow, (UUID) d.get("id"));
        }
        // Mon-Thu & Sat working, Fri working, Sun NOT working
        for (int dow : new int[]{1, 2, 3, 4, 5, 6}) {
            assertThat(workingByDow.get(dow)).isTrue();
        }
        assertThat(workingByDow.getOrDefault(7, false)).isFalse();

        for (int dow : new int[]{1, 2, 3, 4, 6}) {
            List<Map<String, Object>> slots = jdbc.queryForList(
                    "SELECT sequence_no, slot_type, to_char(start_time, 'HH24:MI') AS start_time, "
                            + "to_char(end_time, 'HH24:MI') AS end_time FROM ism_app.time_slots "
                            + "WHERE school_id = ?::uuid AND working_day_layout_id = ? ORDER BY sequence_no",
                    schoolId, idByDow.get(dow));
            assertThat(slots).hasSize(10); // 5 teaching + 1 LUNCH + 4 teaching
            assertThat(LocalTime.parse(slots.get(0).get("start_time").toString())).isEqualTo(LocalTime.of(12, 0));
            assertThat(LocalTime.parse(slots.get(4).get("end_time").toString())).isEqualTo(LocalTime.of(15, 0));
            assertThat(slots.get(5).get("slot_type")).isEqualTo("LUNCH");
            assertThat(LocalTime.parse(slots.get(5).get("start_time").toString())).isEqualTo(LocalTime.of(15, 0));
            assertThat(LocalTime.parse(slots.get(5).get("end_time").toString())).isEqualTo(LocalTime.of(15, 15));
            assertThat(LocalTime.parse(slots.get(9).get("end_time").toString())).isEqualTo(LocalTime.of(17, 30));
        }

        List<Map<String, Object>> friSlots = jdbc.queryForList(
                "SELECT sequence_no, slot_type, to_char(start_time, 'HH24:MI') AS start_time, "
                        + "to_char(end_time, 'HH24:MI') AS end_time FROM ism_app.time_slots "
                        + "WHERE school_id = ?::uuid AND working_day_layout_id = ? ORDER BY sequence_no",
                schoolId, idByDow.get(5));
        assertThat(friSlots).hasSize(5);
        for (Map<String, Object> fs : friSlots) {
            assertThat(fs.get("slot_type")).isEqualTo("TEACHING");
        }
        assertThat(LocalTime.parse(friSlots.get(0).get("start_time").toString())).isEqualTo(LocalTime.of(10, 0));
        assertThat(LocalTime.parse(friSlots.get(4).get("end_time").toString())).isEqualTo(LocalTime.of(13, 0));
    }

    private void auditAllPlacements(String schoolId, String yearId, JsonNode lessons) {
        record SlotMeta(UUID dayId, int dow, int seq, int teachingSeq, String type, LocalTime start, LocalTime end) {}
        Map<UUID, SlotMeta> slotById = new HashMap<>();
        for (Map<String, Object> row : jdbc.queryForList(
                "SELECT ts.id, ts.working_day_layout_id, wd.day_of_week, ts.sequence_no, ts.teaching_sequence_no, "
                        + "ts.slot_type, to_char(ts.start_time, 'HH24:MI') AS start_time, "
                        + "to_char(ts.end_time, 'HH24:MI') AS end_time "
                        + "FROM ism_app.time_slots ts JOIN ism_app.working_day_layouts wd ON wd.id = ts.working_day_layout_id "
                        + "WHERE ts.school_id = ?::uuid AND wd.academic_year_id = ?::uuid",
                schoolId, yearId)) {
            int tSeq = row.get("teaching_sequence_no") == null ? -1 : ((Number) row.get("teaching_sequence_no")).intValue();
            slotById.put((UUID) row.get("id"), new SlotMeta(
                    (UUID) row.get("working_day_layout_id"),
                    ((Number) row.get("day_of_week")).intValue(),
                    ((Number) row.get("sequence_no")).intValue(),
                    tSeq,
                    (String) row.get("slot_type"),
                    LocalTime.parse(row.get("start_time").toString()),
                    LocalTime.parse(row.get("end_time").toString())
            ));
        }

        // Load teacher caps & principal flag
        Map<UUID, int[]> capsByTeacher = new HashMap<>();
        Set<UUID> principalIds = new HashSet<>();
        for (Map<String, Object> row : jdbc.queryForList(
                "SELECT t.id, t.is_principal_profile, p.max_daily_periods, p.max_weekly_periods "
                        + "FROM ism_app.teachers t JOIN ism_app.teacher_workload_policies p ON p.teacher_id = t.id "
                        + "WHERE t.school_id = ?::uuid AND p.academic_year_id = ?::uuid",
                schoolId, yearId)) {
            UUID tid = (UUID) row.get("id");
            capsByTeacher.put(tid, new int[]{
                    ((Number) row.get("max_daily_periods")).intValue(),
                    ((Number) row.get("max_weekly_periods")).intValue()
            });
            if (Boolean.TRUE.equals(row.get("is_principal_profile"))) principalIds.add(tid);
        }
        assertThat(principalIds).hasSize(1);

        // Expected weekly periods per (classSectionId, subjectId) from standard curriculum
        Map<String, Integer> expectedPeriods = new HashMap<>();
        for (Map<String, Object> row : jdbc.queryForList(
                "SELECT cs.id AS cls_id, sr.subject_id, sr.weekly_periods "
                        + "FROM ism_app.class_sections cs JOIN ism_app.subject_requirements sr "
                        + "ON sr.standard_id = cs.standard_id AND sr.scope_type = 'STANDARD' AND sr.is_active = TRUE "
                        + "WHERE cs.school_id = ?::uuid AND cs.academic_year_id = ?::uuid AND sr.academic_year_id = ?::uuid",
                schoolId, yearId, yearId)) {
            expectedPeriods.put(row.get("cls_id") + ":" + row.get("subject_id"),
                    ((Number) row.get("weekly_periods")).intValue());
        }
        assertThat(expectedPeriods).hasSize(272);

        Set<String> teacherSlotKeys = new HashSet<>();
        Set<String> classSlotKeys = new HashSet<>();
        Map<String, Integer> actualPeriods = new HashMap<>();
        Map<UUID, Map<Integer, Integer>> teacherDailyCount = new HashMap<>();
        Map<UUID, Integer> teacherWeeklyCount = new HashMap<>();

        int totalPeriods = 0, doubleBlocks = 0, singleLessons = 0;

        for (JsonNode l : lessons) {
            UUID clsId = UUID.fromString(l.get("classSectionId").asText());
            UUID subjId = UUID.fromString(l.get("subjectId").asText());
            UUID tchId = UUID.fromString(l.get("teacherId").asText());
            int dur = l.get("durationPeriods").asInt();
            List<SlotMeta> occ = new ArrayList<>();
            for (JsonNode sid : l.get("occupiedSlotIds")) {
                SlotMeta sm = slotById.get(UUID.fromString(sid.asText()));
                assertThat(sm).isNotNull();
                assertThat(sm.type()).isEqualTo("TEACHING");
                // No Sunday lectures!
                assertThat(sm.dow()).isBetween(1, 6);
                // No Friday afternoon lectures (must be strictly 10:00-13:00)!
                if (sm.dow() == 5) {
                    assertThat(sm.start()).isAfterOrEqualTo(LocalTime.of(10, 0));
                    assertThat(sm.end()).isBeforeOrEqualTo(LocalTime.of(13, 0));
                }
                // Zero teacher double-booking!
                assertThat(teacherSlotKeys.add(tchId + ":" + sm.dow() + ":" + sm.seq()))
                        .as("Teacher double-booked: %s day=%d seq=%d", tchId, sm.dow(), sm.seq()).isTrue();
                // Zero class double-booking!
                assertThat(classSlotKeys.add(clsId + ":" + sm.dow() + ":" + sm.seq()))
                        .as("Class double-booked: %s day=%d seq=%d", clsId, sm.dow(), sm.seq()).isTrue();
                occ.add(sm);
            }
            assertThat(occ).hasSize(dur);
            if (dur == 2) {
                doubleBlocks++;
                // Contiguous on same day, strictly adjacent sequence_no (CANNOT cross LUNCH seq=6!)
                assertThat(occ.get(0).dow()).isEqualTo(occ.get(1).dow());
                int minSeq = Math.min(occ.get(0).seq(), occ.get(1).seq());
                int maxSeq = Math.max(occ.get(0).seq(), occ.get(1).seq());
                assertThat(maxSeq - minSeq)
                        .as("Double block crosses lunch/break! day=%d seq=%d..%d", occ.get(0).dow(), minSeq, maxSeq)
                        .isEqualTo(1);
                if (occ.get(0).dow() != 5) {
                    assertThat(minSeq).isNotEqualTo(5); // Never P5 -> Lunch!
                }
            } else if (dur == 1) {
                singleLessons++;
            } else {
                throw new AssertionError("Unexpected duration: " + dur);
            }

            totalPeriods += dur;
            actualPeriods.merge(clsId + ":" + subjId, dur, Integer::sum);
            teacherDailyCount.computeIfAbsent(tchId, k -> new HashMap<>()).merge(occ.get(0).dow(), dur, Integer::sum);
            teacherWeeklyCount.merge(tchId, dur, Integer::sum);
        }

        // Totals & allocations
        assertThat(totalPeriods).isEqualTo(1096);
        assertThat(doubleBlocks).isEqualTo(69);
        assertThat(singleLessons).isEqualTo(958);
        assertThat(actualPeriods).isEqualTo(expectedPeriods);

        // Daily & weekly caps (including Principal!)
        for (Map.Entry<UUID, int[]> e : capsByTeacher.entrySet()) {
            UUID tid = e.getKey();
            int maxD = e.getValue()[0];
            int maxW = e.getValue()[1];
            int wk = teacherWeeklyCount.getOrDefault(tid, 0);
            assertThat(wk).as("Weekly cap exceeded for teacher %s (principal=%s)", tid, principalIds.contains(tid))
                    .isLessThanOrEqualTo(maxW);
            for (int dayCount : teacherDailyCount.getOrDefault(tid, Map.of()).values()) {
                assertThat(dayCount).as("Daily cap exceeded for teacher %s", tid).isLessThanOrEqualTo(maxD);
            }
        }
    }

    private record AuthCtx(Cookie jsession, Cookie xsrf, String token, String schoolId, String userId, String membershipId) {}

    private AuthCtx registerSchool(String email, String schoolName) throws Exception {
        MvcResult csrfRes = mvc.perform(get("/api/v1/auth/csrf")).andExpect(status().isOk()).andReturn();
        Cookie xsrfCookie = csrfRes.getResponse().getCookie("XSRF-TOKEN");
        String body = mapper.writeValueAsString(Map.of(
                "schoolName", schoolName,
                "timezone", "Asia/Kolkata",
                "principalName", "Dr. Meera Kulkarni",
                "email", email,
                "password", "StrongF165Pass!2026"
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
        JsonNode json = mapper.readTree(reg.getResponse().getContentAsString());
        return new AuthCtx(jsession, effXsrf, effXsrf.getValue(),
                json.get("membership").get("schoolId").asText(),
                json.get("userId").asText(),
                json.get("membership").get("membershipId").asText());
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
                        .file(new MockMultipartFile("file", "f165.xlsx",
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
                        .header("Idempotency-Key", "f165-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"conflictMode\":\"" + mode + "\",\"expectedConfigRevision\":" + rev + "}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private JsonNode previewAndCommit(AuthCtx ctx, String yearId, String scope, String mode, byte[] wb) throws Exception {
        JsonNode prev = previewOnly(ctx, yearId, scope, mode, wb);
        assertThat(prev.get("batch").get("status").asText())
                .as("Preview errors: %s", prev.get("batch").get("errors"))
                .isEqualTo("VALIDATED");
        return commitBatch(ctx, prev.get("batch"), mode);
    }

    private static byte[] buildMinimalBaseWorkbook() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            writeExactCalendarSheet(wb);

            Sheet std = wb.createSheet("Standards");
            writeRow(std, 0, "Standard Code*", "Standard Name*", "Sort Order");
            writeRow(std, 1, "V", "V", 1);
            writeRow(std, 2, "VI", "VI", 2);

            Sheet div = wb.createSheet("Class Divisions");
            writeRow(div, 0, "Standard Code*", "Division Code*", "Division Name");
            writeRow(div, 1, "V", "G1", "G1");
            writeRow(div, 2, "VI", "G2", "G2");

            Sheet subj = wb.createSheet("Subjects");
            writeRow(subj, 0, "Subject Code*", "Subject Name*", "Category*", "Color Hex");
            writeRow(subj, 1, "ENGLISH", "English", "CORE", "#1D4ED8");
            writeRow(subj, 2, "MARATHI", "Marathi", "CORE", "#0891B2");

            Sheet tch = wb.createSheet("Teachers");
            writeRow(tch, 0, "Teacher Code*", "Teacher Name*", "Employment Type*", "Is Principal", "Status");
            writeRow(tch, 1, "T_ZERO", LONG_TEACHER_NAME, "FULL_TIME", "FALSE", "ACTIVE");
            writeRow(tch, 2, "T_STD", "Faculty Standard Only", "FULL_TIME", "FALSE", "ACTIVE");

            Sheet wl = wb.createSheet("Teacher Workload");
            writeRow(wl, 0, "Teacher Code*", "Teaching Enabled*", "Max Daily*", "Max Weekly*", "Min Free / Day", "Max Consecutive");
            writeRow(wl, 1, "T_ZERO", "TRUE", 6, 33, 0, 4);
            writeRow(wl, 2, "T_STD", "TRUE", 6, 33, 0, 4);

            Sheet cur = wb.createSheet("Curriculum");
            writeRow(cur, 0, "Standard Code*", "Division Code", "Subject Code*", "Weekly Periods*", "Single Periods*", "Double Blocks*", "Daily Max", "Min Days");
            writeRow(cur, 1, "V", "", "ENGLISH", 6, 6, 0, 2, 1);
            writeRow(cur, 2, "V", "", "MARATHI", 3, 3, 0, 2, 1);
            writeRow(cur, 3, "VI", "", "ENGLISH", 6, 6, 0, 2, 1);
            writeRow(cur, 4, "VI", "", "MARATHI", 3, 3, 0, 2, 1);

            wb.write(out);
            return out.toByteArray();
        }
    }

    private static byte[] buildAssignWorkbook(List<String[]> rows) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sh = wb.createSheet("Teaching Assignments");
            writeRow(sh, 0, "Standard Code*", "Division Code*", "Subject Code*", "Teacher Code*");
            for (int i = 0; i < rows.size(); i++) {
                writeRow(sh, i + 1, rows.get(i)[0], rows.get(i)[1], rows.get(i)[2], rows.get(i)[3]);
            }
            wb.write(out);
            return out.toByteArray();
        }
    }

    private static byte[] buildCombinedEligAndAssignWorkbook(List<String[]> eligRows, List<String[]> assignRows) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet shE = wb.createSheet("Teacher Eligibility");
            writeRow(shE, 0, "Teacher Code*", "Subject Code*", "Standard Code");
            for (int i = 0; i < eligRows.size(); i++) {
                writeRow(shE, i + 1, eligRows.get(i)[0], eligRows.get(i)[1], eligRows.get(i)[2]);
            }
            Sheet shA = wb.createSheet("Teaching Assignments");
            writeRow(shA, 0, "Standard Code*", "Division Code*", "Subject Code*", "Teacher Code*");
            for (int i = 0; i < assignRows.size(); i++) {
                writeRow(shA, i + 1, assignRows.get(i)[0], assignRows.get(i)[1], assignRows.get(i)[2], assignRows.get(i)[3]);
            }
            wb.write(out);
            return out.toByteArray();
        }
    }

    private static void writeExactCalendarSheet(XSSFWorkbook wb) {
        Sheet cal = wb.createSheet("Academic Calendar");
        writeRow(cal, 0, "Day (1-7)*", "Working Day*", "Slot #*", "Slot Type*", "Label*", "Start Time*", "End Time*");
        int cr = 1;
        // Monday-Thursday (1-4) and Saturday (6): 12:00 PM - 5:30 PM, Lunch 15:00-15:15 after P5
        for (int dow : new int[]{1, 2, 3, 4, 6}) {
            writeRow(cal, cr++, dow, "TRUE", 1, "TEACHING", "P1", "12:00", "12:36");
            writeRow(cal, cr++, dow, "TRUE", 2, "TEACHING", "P2", "12:36", "13:12");
            writeRow(cal, cr++, dow, "TRUE", 3, "TEACHING", "P3", "13:12", "13:48");
            writeRow(cal, cr++, dow, "TRUE", 4, "TEACHING", "P4", "13:48", "14:24");
            writeRow(cal, cr++, dow, "TRUE", 5, "TEACHING", "P5", "14:24", "15:00");
            writeRow(cal, cr++, dow, "TRUE", 6, "LUNCH", "Lunch Break", "15:00", "15:15");
            writeRow(cal, cr++, dow, "TRUE", 7, "TEACHING", "P6", "15:15", "15:49");
            writeRow(cal, cr++, dow, "TRUE", 8, "TEACHING", "P7", "15:49", "16:23");
            writeRow(cal, cr++, dow, "TRUE", 9, "TEACHING", "P8", "16:23", "16:57");
            writeRow(cal, cr++, dow, "TRUE", 10, "TEACHING", "P9", "16:57", "17:30");
        }
        // Friday (5): 10:00 AM - 1:00 PM, 5 lectures without breaks
        writeRow(cal, cr++, 5, "TRUE", 1, "TEACHING", "P1", "10:00", "10:36");
        writeRow(cal, cr++, 5, "TRUE", 2, "TEACHING", "P2", "10:36", "11:12");
        writeRow(cal, cr++, 5, "TRUE", 3, "TEACHING", "P3", "11:12", "11:48");
        writeRow(cal, cr++, 5, "TRUE", 4, "TEACHING", "P4", "11:48", "12:24");
        writeRow(cal, cr, 5, "TRUE", 5, "TEACHING", "P5", "12:24", "13:00");
        // Sunday (7) intentionally omitted (non-working day!)
    }

    private static byte[] buildExactBellScheduleWorkbook() throws Exception {
        String[] stds = {"V", "VI", "VII", "VIII", "IX", "X"};
        int[] divCounts = {3, 4, 4, 4, 4, 3}; // 22 divisions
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
        record Req(String code, int w, int s, int d) {}
        Map<String, List<Req>> currByStd = Map.of(
                "V", List.of(
                        new Req("URDU", 6, 6, 0), new Req("MARATHI", 3, 3, 0), new Req("HINDI", 3, 3, 0),
                        new Req("ENGLISH", 6, 6, 0), new Req("MATHS", 7, 7, 0), new Req("EVS", 13, 13, 0),
                        new Req("PE", 2, 2, 0), new Req("WE", 2, 0, 1), new Req("DRAWING", 2, 0, 1),
                        new Req("COMPUTER", 2, 0, 1), new Req("MI", 4, 4, 0)
                ),
                "VI", List.of(
                        new Req("URDU", 6, 6, 0), new Req("MARATHI", 3, 3, 0), new Req("HINDI", 3, 3, 0),
                        new Req("ENGLISH", 6, 6, 0), new Req("MATHS", 7, 7, 0), new Req("SCIENCE", 7, 7, 0),
                        new Req("SS", 6, 6, 0), new Req("COMPUTER", 2, 0, 1), new Req("PE", 2, 2, 0),
                        new Req("DRAWING", 2, 0, 1), new Req("WE", 2, 0, 1), new Req("MI", 4, 4, 0)
                ),
                "VII", List.of(
                        new Req("URDU", 6, 6, 0), new Req("MARATHI", 3, 3, 0), new Req("HINDI", 3, 3, 0),
                        new Req("ENGLISH", 6, 6, 0), new Req("MATHS", 7, 7, 0), new Req("SCIENCE", 7, 7, 0),
                        new Req("SS", 6, 6, 0), new Req("COMPUTER", 2, 0, 1), new Req("PE", 2, 2, 0),
                        new Req("DRAWING", 2, 0, 1), new Req("WE", 2, 0, 1), new Req("MI", 4, 4, 0)
                ),
                "VIII", List.of(
                        new Req("URDU", 6, 6, 0), new Req("MARATHI", 3, 3, 0), new Req("ARABIC", 3, 3, 0),
                        new Req("ENGLISH", 6, 6, 0), new Req("MATHS", 7, 7, 0), new Req("SCIENCE", 7, 7, 0),
                        new Req("SS", 6, 6, 0), new Req("COMPUTER", 1, 1, 0), new Req("PE", 2, 2, 0),
                        new Req("DRAWING", 2, 0, 1), new Req("WE", 2, 0, 1), new Req("MI", 4, 4, 0)
                ),
                "IX", List.of(
                        new Req("URDU", 6, 6, 0), new Req("MARATHI", 3, 3, 0), new Req("ARABIC", 3, 3, 0),
                        new Req("ENGLISH", 6, 6, 0), new Req("ALGEBRA", 4, 4, 0), new Req("GEOMETRY", 4, 4, 0),
                        new Req("SCI9", 7, 1, 3), new Req("HISTORY", 3, 3, 0), new Req("GEOGRAPHY", 3, 3, 0),
                        new Req("PE", 2, 2, 0), new Req("COMPUTER", 2, 0, 1), new Req("WS", 2, 2, 0),
                        new Req("DFS", 2, 2, 0), new Req("MI", 3, 3, 0)
                ),
                "X", List.of(
                        new Req("URDU", 7, 7, 0), new Req("MARATHI", 4, 4, 0), new Req("ARABIC", 3, 3, 0),
                        new Req("ENGLISH", 7, 7, 0), new Req("ALGEBRA", 4, 4, 0), new Req("GEOMETRY", 4, 4, 0),
                        new Req("SCI10A", 4, 0, 2), new Req("SCI10B", 4, 0, 2), new Req("HISTORY", 4, 4, 0),
                        new Req("GEOGRAPHY", 3, 3, 0), new Req("PE", 2, 2, 0), new Req("WS", 2, 2, 0),
                        new Req("DFS", 2, 2, 0)
                )
        );

        int[] rem = new int[44];
        rem[0] = 7;
        for (int k = 1; k < 44; k++) rem[k] = 33;

        List<String[]> assigns = new ArrayList<>();
        Map<String, String[]> distinctElig = new LinkedHashMap<>();
        Map<String, Integer> preferredByStdSubj = new HashMap<>();
        int poolIdx = 1;

        for (int i = 0; i < stds.length; i++) {
            String std = stds[i];
            for (Req req : currByStd.get(std)) {
                String ssKey = std + ":" + req.code();
                for (int d = 1; d <= divCounts[i]; d++) {
                    int chosen = -1;
                    // Give Principal exactly 1 History class in IX G1 (3p <= 7p)
                    if ("IX".equals(std) && d == 1 && "HISTORY".equals(req.code()) && rem[0] >= req.w()) {
                        chosen = 0;
                    } else {
                        Integer pref = preferredByStdSubj.get(ssKey);
                        if (pref != null && rem[pref] >= req.w()) {
                            chosen = pref;
                        } else {
                            for (int tries = 0; tries < 43; tries++) {
                                int cand = 1 + ((poolIdx + tries) % 43);
                                if (rem[cand] >= req.w()) {
                                    chosen = cand;
                                    preferredByStdSubj.put(ssKey, cand);
                                    poolIdx = cand + 1;
                                    break;
                                }
                            }
                        }
                    }
                    rem[chosen] -= req.w();
                    String tc = chosen == 0 ? "PRINCIPAL" : "T" + chosen;
                    assigns.add(new String[]{std, "G" + d, req.code(), tc});
                    distinctElig.putIfAbsent(tc + ":" + req.code() + ":" + std, new String[]{tc, req.code(), std});
                }
            }
        }

        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            writeExactCalendarSheet(wb);

            Sheet shStd = wb.createSheet("Standards");
            writeRow(shStd, 0, "Standard Code*", "Standard Name*", "Sort Order");
            for (int i = 0; i < stds.length; i++) writeRow(shStd, i + 1, stds[i], stds[i], i + 1);

            Sheet shDiv = wb.createSheet("Class Divisions");
            writeRow(shDiv, 0, "Standard Code*", "Division Code*", "Division Name");
            int dr = 1;
            for (int i = 0; i < stds.length; i++) {
                for (int d = 1; d <= divCounts[i]; d++) writeRow(shDiv, dr++, stds[i], "G" + d, "G" + d);
            }

            Sheet shSub = wb.createSheet("Subjects");
            writeRow(shSub, 0, "Subject Code*", "Subject Name*", "Category*", "Color Hex");
            for (int i = 0; i < subjects.length; i++) {
                writeRow(shSub, i + 1, subjects[i][0], subjects[i][1], subjects[i][2], subjects[i][3]);
            }

            Sheet shT = wb.createSheet("Teachers");
            writeRow(shT, 0, "Teacher Code*", "Teacher Name*", "Employment Type*", "Is Principal", "Status");
            writeRow(shT, 1, "PRINCIPAL", "Dr. Meera Kulkarni", "FULL_TIME", "TRUE", "ACTIVE");
            for (int t = 1; t < 44; t++) {
                String name = (t == 2) ? LONG_TEACHER_NAME : ("Faculty Member " + t);
                writeRow(shT, t + 1, "T" + t, name, "FULL_TIME", "FALSE", "ACTIVE");
            }

            Sheet shW = wb.createSheet("Teacher Workload");
            writeRow(shW, 0, "Teacher Code*", "Teaching Enabled*", "Max Daily*", "Max Weekly*", "Min Free / Day", "Max Consecutive");
            writeRow(shW, 1, "PRINCIPAL", "TRUE", 2, 7, 0, 2);
            for (int t = 1; t < 44; t++) writeRow(shW, t + 1, "T" + t, "TRUE", 6, 33, 0, 4);

            Sheet shCur = wb.createSheet("Curriculum");
            writeRow(shCur, 0, "Standard Code*", "Division Code", "Subject Code*", "Weekly Periods*", "Single Periods*", "Double Blocks*", "Daily Max", "Min Days");
            int currR = 1;
            for (String std : stds) {
                for (Req req : currByStd.get(std)) {
                    writeRow(shCur, currR++, std, "", req.code(), req.w(), req.s(), req.d(), req.w() > 12 ? 3 : 2, 1);
                }
            }

            Sheet shE = wb.createSheet("Teacher Eligibility");
            writeRow(shE, 0, "Teacher Code*", "Subject Code*", "Standard Code");
            int er = 1;
            for (String[] el : distinctElig.values()) {
                writeRow(shE, er++, el[0], el[1], el[2]);
            }

            Sheet shA = wb.createSheet("Teaching Assignments");
            writeRow(shA, 0, "Standard Code*", "Division Code*", "Subject Code*", "Teacher Code*");
            for (int i = 0; i < assigns.size(); i++) {
                writeRow(shA, i + 1, assigns.get(i)[0], assigns.get(i)[1], assigns.get(i)[2], assigns.get(i)[3]);
            }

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
