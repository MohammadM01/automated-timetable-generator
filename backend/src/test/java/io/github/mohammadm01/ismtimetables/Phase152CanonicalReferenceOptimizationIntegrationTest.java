package io.github.mohammadm01.ismtimetables;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.mohammadm01.ismtimetables.generation.application.SchedulingInputAdapter;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CancellationToken;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ExecutionMode;
import io.github.mohammadm01.ismtimetables.scheduler.domain.IndependentPenaltyEvaluator;
import io.github.mohammadm01.ismtimetables.scheduler.domain.IndependentPenaltyEvaluator.PenaltyEvaluation;
import io.github.mohammadm01.ismtimetables.scheduler.domain.IndependentTestScheduleVerifier;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduledLesson;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingOptions;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TimeSlotSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingResult;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingStatus;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SoftConstraintId;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SoftPenaltyItem;
import io.github.mohammadm01.ismtimetables.scheduler.domain.TimetableQualityReport;
import io.github.mohammadm01.ismtimetables.scheduler.infrastructure.ortools.CpSatSchedulingEngine;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.SchedulingConfigOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingInputSnapshot;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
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
 * Primary Phase 15.2 benchmark and quality verification on untouched
 * <strong>FIXTURE A — Canonical Variable-Day Reference School</strong>
 * (44T incl. principal=2, 22C, 264A, 1,096P, 8 locked, 7 doubles, Mon–Thu=9, Fri=5, Sat=9, Sun=closed).
 * <p>
 * Runs sequential bounded budgets: Run A (10s), Run B (30s), Run C (60s), all w=2, seed=42,
 * verifies exact objective parity &amp; zero hard violations, and emits real decoded BEFORE vs AFTER
 * Markdown timetables from the EXACT same Run C execution!
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class Phase152CanonicalReferenceOptimizationIntegrationTest {

    private static final String MIGRATOR_USER = "ism_p152_migrator";
    private static final String APP_USER = "ism_p152_runtime";
    private static final String ADMIN_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String MIGRATOR_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String APP_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-bookworm")
            .withDatabaseName("ism_p152_it")
            .withUsername("ism_p152_admin")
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
    void canonicalFixtureATwoStageBenchmarksParityAndBeforeAfterTables() throws Exception {
        CanonicalReferenceSchoolFixture.SeededSchool school =
                CanonicalReferenceSchoolFixture.seedFixtureA(mockMvc, objectMapper);
        AuthorizedSchool auth = new AuthorizedSchool(
                UUID.randomUUID(), school.schoolId(), UUID.randomUUID(), "Canonical Fixture A School", "PRINCIPAL");
        SchedulingInputSnapshot snap = schedulingInputs.buildPreviewSnapshot(auth, school.yearId());
        SchedulingProblem problem = SchedulingInputAdapter.adapt(snap);

        long safeUpperBound = IndependentPenaltyEvaluator.computeSafeWeightedUpperBound(problem);
        System.out.printf("P152_SAFE_UPPER_BOUND: %d (weights=%s)%n", safeUpperBound, problem.softWeights());

        CpSatSchedulingEngine engine = new CpSatSchedulingEngine();
        int[] budgets = {10, 30, 60};
        String[] labels = {"RunA-10s", "RunB-30s", "RunC-60s"};

        List<ScheduledLesson> runCBefore = null;
        List<ScheduledLesson> runCAfter = null;
        TimetableQualityReport runCReport = null;

        for (int idx = 0; idx < budgets.length; idx++) {
            int secs = budgets[idx];
            String label = labels[idx];
            AtomicReference<List<ScheduledLesson>> s1Ref = new AtomicReference<>();
            AtomicReference<PenaltyEvaluation> s1EvalRef = new AtomicReference<>();

            SchedulingResult r = engine.solveWithStage1Observer(
                    problem,
                    new SchedulingOptions(42L, 2, Duration.ofSeconds(secs), 0.4,
                            ExecutionMode.TWO_STAGE_FEASIBILITY_THEN_OPTIMIZE, 1),
                    CancellationToken.none(),
                    (lessons, ev) -> {
                        s1Ref.set(lessons);
                        s1EvalRef.set(ev);
                    }
            );

            assertThat(r.status())
                    .as("label=%s summary=%s diag=%s", label, r.diagnostics().summary(), r.diagnostics())
                    .isIn(
                            SchedulingStatus.OPTIMAL_PROVEN,
                            SchedulingStatus.FEASIBLE,
                            SchedulingStatus.TIMED_OUT_WITH_INCUMBENT);
            assertThat(IndependentTestScheduleVerifier.verify(problem, r.lessons())).isEmpty();
            assertThat(s1Ref.get()).isNotNull();
            assertThat(IndependentTestScheduleVerifier.verify(problem, s1Ref.get())).isEmpty();

            PenaltyEvaluation finalEval = IndependentPenaltyEvaluator.evaluate(problem, r.lessons());
            TimetableQualityReport qr = r.qualityReport();
            assertThat(qr).isNotNull();
            assertThat(qr.objectiveParityMatched()).isTrue();
            assertThat(r.objectiveValue()).isEqualTo(finalEval.totalWeightedPenalty());
            assertThat(qr.finalWeightedPenalty()).isLessThanOrEqualTo(qr.initialWeightedPenalty());

            // Verify exact 1,096 periods, 8 locked, 7 doubles, principal=2, Fri<=5, Sat<=9
            int tot = 0, lck = 0, dbl = 0, prinLoad = 0;
            for (ScheduledLesson l : r.lessons()) {
                tot += l.durationPeriods();
                if (l.locked()) lck += l.durationPeriods();
                if (l.durationPeriods() == 2) dbl++;
                if (l.teacherId().equals(school.principalId())) prinLoad += l.durationPeriods();
            }
            assertThat(tot).isEqualTo(1096);
            assertThat(lck).isEqualTo(8);
            assertThat(dbl).isEqualTo(7);
            assertThat(prinLoad).isEqualTo(2);

            System.out.printf("P152_BENCH %s: status=%s native=%s s1BuildMs=%.2f s1SolveMs=%.2f s2BuildMs=%.2f s2SolveMs=%.2f totalMs=%.2f s1Pen=%d finalPen=%d imp=%d pct=%s bestBound=%s optGap=%s optimal=%s accepted=%s decVars=%d auxVars=%d cons=%d branches=%d conflicts=%d heapDeltaMiB=%.2f%n",
                    label, r.status(), r.diagnostics().nativeStatus(),
                    qr.stage1ModelBuildNanos() / 1e6, qr.stage1SolveNanos() / 1e6,
                    qr.stage2ModelBuildNanos() / 1e6, qr.stage2SolveNanos() / 1e6,
                    r.metrics().totalNanos() / 1e6,
                    qr.initialWeightedPenalty(), qr.finalWeightedPenalty(),
                    qr.absoluteImprovement(),
                    qr.percentageImprovement() == null ? "null" : String.format("%.2f%%", qr.percentageImprovement()),
                    qr.bestObjectiveBound(), qr.optimalityGap() == null ? "null" : String.format("%.4f", qr.optimalityGap()),
                    qr.optimalProven(), qr.stage2Accepted(),
                    qr.stage1DecisionVariables(), qr.stage2AuxiliaryVariables(), qr.stage2Constraints(),
                    qr.stage2Branches(), qr.stage2Conflicts(),
                    r.metrics().estimatedHeapBytes() / (1024.0 * 1024.0));

            if (idx == budgets.length - 1) {
                runCBefore = s1Ref.get();
                runCAfter = r.lessons();
                runCReport = qr;
            }
        }

        // Emit per-constraint BEFORE vs AFTER quality breakdown for RunC-60s
        System.out.println("P152_BREAKDOWN_START");
        for (int i = 0; i < runCReport.initialBreakdown().size(); i++) {
            SoftPenaltyItem b = runCReport.initialBreakdown().get(i);
            SoftPenaltyItem a = runCReport.finalBreakdown().get(i);
            System.out.printf("P152_RULE %s: weight=%d entities=%d initRaw=%d initWeighted=%d finalRaw=%d finalWeighted=%d deltaRaw=%d deltaWeighted=%d%n",
                    b.constraintId().code(), b.weight(), b.applicableEntityCount(),
                    b.rawPenalty(), b.weightedPenalty(), a.rawPenalty(), a.weightedPenalty(),
                    a.rawPenalty() - b.rawPenalty(), a.weightedPenalty() - b.weightedPenalty());
        }
        System.out.println("P152_BREAKDOWN_END");

        // Keep SCHEDULING_ENGINE honestly NOT_IMPLEMENTED!
        JsonNode cs = objectMapper.readTree(mockMvc.perform(get("/api/v1/school/config-status")
                        .cookie(school.jsession())).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(cs.get("readyForGeneration").asBoolean()).isFalse();
        assertThat(cs.toString()).contains("\"SCHEDULING_ENGINE\"");

        // Emit REAL matched BEFORE vs AFTER Markdown tables from RunC-60s!
        printClassTable("P152 V G1 BEFORE", school.vG1Id(), problem, runCBefore, school.subjectCodes(), school.teacherLabels());
        printClassTable("P152 V G1 AFTER", school.vG1Id(), problem, runCAfter, school.subjectCodes(), school.teacherLabels());
        printClassTable("P152 IX G1 BEFORE", school.ixG1Id(), problem, runCBefore, school.subjectCodes(), school.teacherLabels());
        printClassTable("P152 IX G1 AFTER", school.ixG1Id(), problem, runCAfter, school.subjectCodes(), school.teacherLabels());
        printTeacherTable("P152 T1 BEFORE", school.sampleSharedTeacherId(), problem, runCBefore, school.subjectCodes(), school.classLabels());
        printTeacherTable("P152 T1 AFTER", school.sampleSharedTeacherId(), problem, runCAfter, school.subjectCodes(), school.classLabels());
        printTeacherTable("P152 PRIN AFTER", school.principalId(), problem, runCAfter, school.subjectCodes(), school.classLabels());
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
