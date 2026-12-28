package io.github.mohammadm01.ismtimetables;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mohammadm01.ismtimetables.generation.application.SchedulingInputAdapter;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CancellationSource;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ExecutionMode;
import io.github.mohammadm01.ismtimetables.scheduler.domain.IndependentScheduleValidator;
import io.github.mohammadm01.ismtimetables.scheduler.domain.MultiAlternativeResult;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduleValidationResult;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingOptions;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingResult;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingStatus;
import io.github.mohammadm01.ismtimetables.scheduler.domain.TimetableAlternative;
import io.github.mohammadm01.ismtimetables.scheduler.infrastructure.ortools.CpSatSchedulingEngine;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.SchedulingConfigOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingInputSnapshot;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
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
import tools.jackson.databind.ObjectMapper;

/**
 * Canonical Fixture A (44T incl. principal=2, 22C, 264A, 1,096P, 7 doubles, 8 locked, asymmetric calendar)
 * benchmark for Phases 15.3 (multiple alternatives) &amp; 15.4 (production independent validator).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class Phase153And154CanonicalReferenceBenchmarkIntegrationTest {

    private static final String MIGRATOR_USER = "ism_p153_migrator";
    private static final String APP_USER = "ism_p153_runtime";
    private static final String ADMIN_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String MIGRATOR_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String APP_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-bookworm")
            .withDatabaseName("ism_p153_it")
            .withUsername("ism_p153_admin")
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
    void benchmarkFixtureASingleOptimizedThreeFiveAlternativesAndCancellation() throws Exception {
        CanonicalReferenceSchoolFixture.SeededSchool school =
                CanonicalReferenceSchoolFixture.seedFixtureA(mockMvc, objectMapper);
        AuthorizedSchool auth = new AuthorizedSchool(
                UUID.randomUUID(), school.schoolId(), UUID.randomUUID(), "Canonical Fixture A School", "PRINCIPAL");
        SchedulingInputSnapshot snap = schedulingInputs.buildPreviewSnapshot(auth, school.yearId());
        SchedulingProblem problem = SchedulingInputAdapter.adapt(snap);
        CpSatSchedulingEngine engine = new CpSatSchedulingEngine();

        long heap0 = usedHeapMb();

        // A. Single feasible timetable
        SchedulingOptions optA = new SchedulingOptions(42L, 2, Duration.ofSeconds(10), 0.4,
                ExecutionMode.FEASIBILITY_ONLY, 1);
        long tA = System.nanoTime();
        SchedulingResult resA = engine.solve(problem, optA, null);
        long durA = (System.nanoTime() - tA) / 1_000_000L;
        ScheduleValidationResult valA = IndependentScheduleValidator.validate(problem, resA.lessons());
        assertThat(resA.status()).isIn(SchedulingStatus.FEASIBLE, SchedulingStatus.OPTIMAL_FEASIBILITY_ONLY);
        assertThat(valA.valid()).isTrue();
        System.out.printf("BENCH_A_FEASIBLE: status=%s durMs=%d hardViol=%d quality=%d%n",
                resA.status(), durA, valA.hardViolationCount(), valA.qualityScore());

        // B. Single optimized timetable (15s bounded budget)
        SchedulingOptions optB = new SchedulingOptions(42L, 2, Duration.ofSeconds(15), 0.35,
                ExecutionMode.TWO_STAGE_FEASIBILITY_THEN_OPTIMIZE, 1);
        long tB = System.nanoTime();
        SchedulingResult resB = engine.solve(problem, optB, null);
        long durB = (System.nanoTime() - tB) / 1_000_000L;
        ScheduleValidationResult valB = IndependentScheduleValidator.validate(problem, resB.lessons());
        assertThat(valB.valid()).isTrue();
        System.out.printf("BENCH_B_OPTIMIZED: status=%s durMs=%d hardViol=%d quality=%d s1=%s improved=%s%n",
                resB.status(), durB, valB.hardViolationCount(), valB.qualityScore(),
                resB.qualityReport() != null ? resB.qualityReport().initialWeightedPenalty() : "n/a",
                resB.qualityReport() != null && resB.qualityReport().improvedOverStage1());

        // C. Three requested distinct alternatives (20s bounded budget)
        SchedulingOptions optC = new SchedulingOptions(42L, 2, Duration.ofSeconds(20), 0.4,
                ExecutionMode.FEASIBILITY_ONLY, 3);
        MultiAlternativeResult resC = engine.solveAlternatives(problem, optC, null);
        assertThat(resC.returnedAlternatives()).isEqualTo(3);
        assertDistinctValid(resC);
        System.out.printf("BENCH_C_ALT3: status=%s req=%d ret=%d ttffMs=%d totalMs=%d dupRej=%d invRej=%d minDiv=%.2f%% avgDiv=%.2f%% scores=%s%n",
                resC.overallStatus(), resC.requestedAlternatives(), resC.returnedAlternatives(),
                resC.timeToFirstFeasibleNanos() / 1_000_000L, resC.totalDurationNanos() / 1_000_000L,
                resC.duplicatesRejected(), resC.invalidCandidatesRejected(),
                resC.minPairwiseDiversityPercent(), resC.avgPairwiseDiversityPercent(),
                resC.alternatives().stream().map(TimetableAlternative::qualityScore).toList());

        // D. Five requested distinct alternatives (25s bounded budget)
        SchedulingOptions optD = new SchedulingOptions(42L, 2, Duration.ofSeconds(25), 0.4,
                ExecutionMode.FEASIBILITY_ONLY, 5);
        MultiAlternativeResult resD = engine.solveAlternatives(problem, optD, null);
        assertThat(resD.returnedAlternatives()).isGreaterThanOrEqualTo(3);
        assertDistinctValid(resD);
        System.out.printf("BENCH_D_ALT5: status=%s req=%d ret=%d ttffMs=%d totalMs=%d dupRej=%d invRej=%d minDiv=%.2f%% avgDiv=%.2f%% scores=%s reason=%s%n",
                resD.overallStatus(), resD.requestedAlternatives(), resD.returnedAlternatives(),
                resD.timeToFirstFeasibleNanos() / 1_000_000L, resD.totalDurationNanos() / 1_000_000L,
                resD.duplicatesRejected(), resD.invalidCandidatesRejected(),
                resD.minPairwiseDiversityPercent(), resD.avgPairwiseDiversityPercent(),
                resD.alternatives().stream().map(TimetableAlternative::qualityScore).toList(),
                resD.incompleteReason());

        // E. Mid-solve cancellation (fire after 150ms on TWO_STAGE 30s run)
        CancellationSource cs = new CancellationSource();
        long[] cancelAt = new long[1];
        ScheduledExecutorService sched = Executors.newSingleThreadScheduledExecutor();
        try {
            sched.schedule(() -> {
                cancelAt[0] = System.nanoTime();
                cs.requestCancel();
            }, 150, TimeUnit.MILLISECONDS);
            SchedulingOptions optE = new SchedulingOptions(99L, 2, Duration.ofSeconds(30), 0.35,
                    ExecutionMode.TWO_STAGE_FEASIBILITY_THEN_OPTIMIZE, 1);
            SchedulingResult resE = engine.solve(problem, optE, cs.token());
            long cancelLatencyMs = cancelAt[0] > 0 ? Math.max(0L, (System.nanoTime() - cancelAt[0]) / 1_000_000L) : 0L;
            assertThat(resE.status()).isEqualTo(SchedulingStatus.CANCELLED);
            System.out.printf("BENCH_E_CANCEL: status=%s cancelLatencyMs=%d heapUsedDeltaMb=%d%n",
                    resE.status(), cancelLatencyMs, Math.max(0L, usedHeapMb() - heap0));
        } finally {
            sched.shutdownNow();
        }
    }

    private static void assertDistinctValid(MultiAlternativeResult res) {
        Set<String> hashes = new HashSet<>();
        for (TimetableAlternative a : res.alternatives()) {
            assertThat(a.validation().valid()).isTrue();
            assertThat(a.validation().hardViolationCount()).isZero();
            assertThat(hashes.add(a.canonicalHash())).isTrue();
        }
    }

    private static long usedHeapMb() {
        Runtime rt = Runtime.getRuntime();
        return (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L);
    }
}
