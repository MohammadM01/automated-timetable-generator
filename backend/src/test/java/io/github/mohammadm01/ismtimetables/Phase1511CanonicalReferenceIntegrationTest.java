package io.github.mohammadm01.ismtimetables;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.mohammadm01.ismtimetables.generation.application.SchedulingInputAdapter;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CancellationToken;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ExecutionMode;
import io.github.mohammadm01.ismtimetables.scheduler.domain.IndependentTestScheduleVerifier;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduledLesson;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingOptions;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TimeSlotSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingResult;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingStatus;
import io.github.mohammadm01.ismtimetables.scheduler.infrastructure.ortools.CpSatSchedulingEngine;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.SchedulingConfigOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingInputSnapshot;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Primary Phase 15.1.1 acceptance test on <strong>FIXTURE A — Canonical Variable-Day Reference School</strong>
 * (Mon–Thu=9, Fri=5, Sat=9, Sun=closed, ASSEMBLY+RECESS, principal=2, min=2, max=30, 1,096 required,
 * 8 locked, 1,088 generated, 4 unused in VIII, 7 mandatory LAB doubles).
 * <p>
 * Runs: input-to-output integrity checks, 3 sequential w=2 reproducibility runs + 1 w=1 baseline,
 * full 22-class &amp; 44-teacher bidirectional projection consistency, and emits real Markdown tables
 * directly from decoded CP-SAT output.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class Phase1511CanonicalReferenceIntegrationTest {

    private static final String MIGRATOR_USER = "ism_p1511_migrator";
    private static final String APP_USER = "ism_p1511_runtime";
    private static final String ADMIN_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String MIGRATOR_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String APP_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-bookworm")
            .withDatabaseName("ism_p1511_it")
            .withUsername("ism_p1511_admin")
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
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private SchedulingConfigOperations.SchedulingInputs schedulingInputs;

    @Test
    void canonicalFixtureAEndToEndReproducibilityAndFullProjectionConsistency() throws Exception {
        CanonicalReferenceSchoolFixture.SeededSchool school =
                CanonicalReferenceSchoolFixture.seedFixtureA(mockMvc, objectMapper);

        AuthorizedSchool auth = new AuthorizedSchool(
                UUID.randomUUID(), school.schoolId(), UUID.randomUUID(), "Canonical Fixture A School", "PRINCIPAL");
        SchedulingInputSnapshot snap = schedulingInputs.buildPreviewSnapshot(auth, school.yearId());
        assertThat(snap.inputsValid()).isTrue();
        assertThat(snap.workingDaysOfWeek()).containsExactly(1, 2, 3, 4, 5, 6);
        assertThat(snap.totalRequiredPeriods()).isEqualTo(1096);
        assertThat(snap.totalLockedPeriods()).isEqualTo(8);
        assertThat(snap.totalRemainingPeriods()).isEqualTo(1088);

        SchedulingProblem problem = SchedulingInputAdapter.adapt(snap);

        // Verify exact variable calendar preserved: Mon-Thu=9, Fri=5, Sat=9, Sun=0!
        Map<Integer, Long> slotsPerDay = new HashMap<>();
        for (TimeSlotSpec ts : problem.teachingSlots()) {
            slotsPerDay.merge(ts.dayOfWeek(), 1L, Long::sum);
        }
        assertThat(slotsPerDay).containsExactlyInAnyOrderEntriesOf(Map.of(1, 9L, 2, 9L, 3, 9L, 4, 9L, 5, 5L, 6, 9L));
        assertThat(slotsPerDay).doesNotContainKey(7);

        // Controlled reproducibility: 3 sequential w=2 runs (recorded seeds) + 1 w=1 baseline
        CpSatSchedulingEngine engine = new CpSatSchedulingEngine();
        long[] seeds = {42L, 101L, 2026L};
        List<Long> w2SolveMs = new ArrayList<>();
        SchedulingResult primary = null;
        for (long seed : seeds) {
            SchedulingResult r = engine.solve(problem,
                    new SchedulingOptions(seed, 2, Duration.ofSeconds(120), 0.4, ExecutionMode.FEASIBILITY_ONLY, 1),
                    CancellationToken.none());
            assertThat(r.status()).isEqualTo(SchedulingStatus.OPTIMAL_FEASIBILITY_ONLY);
            assertThat(IndependentTestScheduleVerifier.verify(problem, r.lessons())).isEmpty();
            w2SolveMs.add(Math.round(r.metrics().solveWallNanos() / 1e6));
            System.out.printf("FIXA_W2 seed=%d status=%s decVars=%d cons=%d solveMs=%.2f totalMs=%.2f branches=%d conflicts=%d%n",
                    seed, r.status(), r.metrics().decisionVariables(), r.metrics().totalConstraints(),
                    r.metrics().solveWallNanos() / 1e6, r.metrics().totalNanos() / 1e6,
                    r.metrics().numBranches(), r.metrics().numConflicts());
            if (primary == null) primary = r;
        }
        Collections.sort(w2SolveMs);
        System.out.printf("FIXA_W2_SUMMARY: minMs=%d medianMs=%d maxMs=%d%n",
                w2SolveMs.get(0), w2SolveMs.get(1), w2SolveMs.get(2));

        // 1-worker comparison run (seed=42, bounded 120s)
        SchedulingResult rW1 = engine.solve(problem,
                new SchedulingOptions(42L, 1, Duration.ofSeconds(120), 0.4, ExecutionMode.FEASIBILITY_ONLY, 1),
                CancellationToken.none());
        assertThat(rW1.status()).isEqualTo(SchedulingStatus.OPTIMAL_FEASIBILITY_ONLY);
        assertThat(IndependentTestScheduleVerifier.verify(problem, rW1.lessons())).isEmpty();
        System.out.printf("FIXA_W1 seed=42 status=%s solveMs=%.2f totalMs=%.2f branches=%d conflicts=%d%n",
                rW1.status(), rW1.metrics().solveWallNanos() / 1e6, rW1.metrics().totalNanos() / 1e6,
                rW1.metrics().numBranches(), rW1.metrics().numConflicts());

        // Full input-to-output integrity & ALL 22-class / ALL 44-teacher projection consistency!
        List<ScheduledLesson> lessons = primary.lessons();
        Map<String, ScheduledLesson> classProj = new HashMap<>();
        Map<String, ScheduledLesson> teacherProj = new HashMap<>();
        Map<UUID, Integer> finalTeacherLoad = new HashMap<>();
        int totalPeriods = 0, lockedPeriods = 0, doubleBlocks = 0;

        for (ScheduledLesson l : lessons) {
            totalPeriods += l.durationPeriods();
            if (l.locked()) lockedPeriods += l.durationPeriods();
            if (l.durationPeriods() == 2) doubleBlocks++;
            finalTeacherLoad.merge(l.teacherId(), l.durationPeriods(), Integer::sum);
            for (UUID sid : l.occupiedSlotIds()) {
                assertThat(classProj.put(l.classSectionId() + ":" + sid, l)).isNull();
                assertThat(teacherProj.put(l.teacherId() + ":" + sid, l)).isNull();
            }
        }
        assertThat(totalPeriods).isEqualTo(1096);
        assertThat(lockedPeriods).isEqualTo(8);
        assertThat(doubleBlocks).isEqualTo(7);
        assertThat(classProj.size()).isEqualTo(1096);
        assertThat(teacherProj.size()).isEqualTo(1096);

        // Bidirectional exact projection match across ALL 1,096 occupied cells!
        for (Map.Entry<String, ScheduledLesson> e : classProj.entrySet()) {
            ScheduledLesson cl = e.getValue();
            UUID sid = UUID.fromString(e.getKey().split(":")[1]);
            ScheduledLesson tl = teacherProj.get(cl.teacherId() + ":" + sid);
            assertThat(tl).isSameAs(cl);
        }
        // Every teacher's final weekly load equals exact original assigned demand; principal == 2!
        assertThat(finalTeacherLoad).isEqualTo(school.assignedWeeklyByTeacher());
        assertThat(finalTeacherLoad.get(school.principalId())).isEqualTo(2);
        int tMin = finalTeacherLoad.values().stream().mapToInt(Integer::intValue).min().orElse(0);
        int tMax = finalTeacherLoad.values().stream().mapToInt(Integer::intValue).max().orElse(0);
        double tAvg = finalTeacherLoad.values().stream().mapToInt(Integer::intValue).average().orElse(0);
        assertThat(tMin).isEqualTo(2);
        assertThat(tMax).isEqualTo(30);
        System.out.printf("FIXA_INTEGRITY: classes=22 teachers=44 periods=%d locked=%d gen=%d unused=%d doubles=%d tMin=%d tMax=%d tAvg=%.2f pLoad=%d%n",
                totalPeriods, lockedPeriods, totalPeriods - lockedPeriods, 1100 - totalPeriods, doubleBlocks, tMin, tMax, tAvg,
                finalTeacherLoad.get(school.principalId()));

        // Verify Friday has at most 5 teaching periods per class and Saturday has 9!
        Map<UUID, TimeSlotSpec> slotById = new HashMap<>();
        for (TimeSlotSpec ts : problem.teachingSlots()) slotById.put(ts.slotId(), ts);
        for (UUID cid : school.classLabels().keySet()) {
            int friCount = 0, satCount = 0;
            for (ScheduledLesson l : lessons) {
                if (!l.classSectionId().equals(cid)) continue;
                int dow = slotById.get(l.startSlotId()).dayOfWeek();
                if (dow == 5) friCount += l.durationPeriods();
                if (dow == 6) satCount += l.durationPeriods();
            }
            assertThat(friCount).isLessThanOrEqualTo(5);
            assertThat(satCount).isLessThanOrEqualTo(9);
        }

        // SCHEDULING_ENGINE stays honestly NOT_IMPLEMENTED!
        JsonNode cs = objectMapper.readTree(mockMvc.perform(get("/api/v1/school/config-status")
                        .cookie(school.jsession())).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(cs.get("readyForGeneration").asBoolean()).isFalse();
        assertThat(cs.toString()).contains("\"SCHEDULING_ENGINE\"");

        // Emit REAL Markdown tables from decoded Fixture A output!
        printClassTable("FIXA V G1", school.vG1Id(), problem, lessons, school.subjectCodes(), school.teacherLabels());
        printClassTable("FIXA VIII G1", school.viiiG1Id(), problem, lessons, school.subjectCodes(), school.teacherLabels());
        printClassTable("FIXA IX G1", school.ixG1Id(), problem, lessons, school.subjectCodes(), school.teacherLabels());
        printTeacherTable("FIXA SHARED TEACHER T1", school.sampleSharedTeacherId(), problem, lessons, school.subjectCodes(), school.classLabels());
        printTeacherTable("FIXA PRINCIPAL (PRIN)", school.principalId(), problem, lessons, school.subjectCodes(), school.classLabels());
    }

    private static void printClassTable(String title, UUID classId, SchedulingProblem prob, List<ScheduledLesson> lessons,
                                        Map<UUID, String> subjCode, Map<UUID, String> teacherLabels) {
        Map<String, String> cell = new HashMap<>();
        for (ScheduledLesson l : lessons) {
            if (!l.classSectionId().equals(classId)) continue;
            String tag = subjCode.get(l.subjectId()) + "(" + teacherLabels.get(l.teacherId()) + ")"
                    + (l.durationPeriods() == 2 ? "[DBL]" : "") + (l.locked() ? "[LOCK]" : "");
            for (UUID sid : l.occupiedSlotIds()) cell.put(sid.toString(), tag);
        }
        String[] dNames = {"", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"};
        System.out.println("TABLE_START:" + title);
        System.out.println("| Day | P1 | P2 | P3 | P4 | P5 | P6 | P7 | P8 | P9 |");
        System.out.println("|---|---|---|---|---|---|---|---|---|---|");
        for (int dow = 1; dow <= 6; dow++) {
            StringBuilder row = new StringBuilder("| ").append(dNames[dow]).append(" |");
            for (int p = 1; p <= 9; p++) {
                final int d = dow, tp = p;
                TimeSlotSpec spec = prob.teachingSlots().stream()
                        .filter(s -> s.dayOfWeek() == d && s.teachingSequenceNo() == tp).findFirst().orElse(null);
                if (spec == null) row.append(" N/A |");
                else row.append(" ").append(cell.getOrDefault(spec.slotId().toString(), "FREE")).append(" |");
            }
            System.out.println(row);
        }
        System.out.println("TABLE_END:" + title);
    }

    private static void printTeacherTable(String title, UUID teacherId, SchedulingProblem prob, List<ScheduledLesson> lessons,
                                          Map<UUID, String> subjCode, Map<UUID, String> classLabels) {
        Map<String, String> cell = new HashMap<>();
        int total = 0;
        for (ScheduledLesson l : lessons) {
            if (!l.teacherId().equals(teacherId)) continue;
            total += l.durationPeriods();
            String tag = classLabels.get(l.classSectionId()) + ":" + subjCode.get(l.subjectId())
                    + (l.durationPeriods() == 2 ? "[DBL]" : "") + (l.locked() ? "[LOCK]" : "");
            for (UUID sid : l.occupiedSlotIds()) cell.put(sid.toString(), tag);
        }
        String[] dNames = {"", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"};
        System.out.println("TABLE_START:" + title + " (total=" + total + ")");
        System.out.println("| Day | P1 | P2 | P3 | P4 | P5 | P6 | P7 | P8 | P9 | Load |");
        System.out.println("|---|---|---|---|---|---|---|---|---|---|---|");
        for (int dow = 1; dow <= 6; dow++) {
            int dayLoad = 0;
            StringBuilder row = new StringBuilder("| ").append(dNames[dow]).append(" |");
            for (int p = 1; p <= 9; p++) {
                final int d = dow, tp = p;
                TimeSlotSpec spec = prob.teachingSlots().stream()
                        .filter(s -> s.dayOfWeek() == d && s.teachingSequenceNo() == tp).findFirst().orElse(null);
                if (spec == null) row.append(" N/A |");
                else {
                    String v = cell.get(spec.slotId().toString());
                    if (v != null) dayLoad++;
                    row.append(" ").append(v == null ? "FREE" : v).append(" |");
                }
            }
            row.append(" ").append(dayLoad).append(" |");
            System.out.println(row);
        }
        System.out.println("TABLE_END:" + title);
    }
}
