package io.github.mohammadm01.ismtimetables.scheduler.infrastructure.ortools;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mohammadm01.ismtimetables.scheduler.application.SolverRuntimeAvailability.ReadinessState;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CancellationSource;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CancellationToken;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ExecutionMode;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingOptions;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingStatus;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SolverNativeStatus;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * Isolated native Google OR-Tools CP-SAT infrastructure smoke tests verifying thread-safe
 * single initialization, readiness honesty, feasible/infeasible solves, cancellation,
 * and concurrent solver-instance isolation.
 */
class OrToolsNativeRuntimeTest {

    @Test
    void concurrentInitializationLoadsOnceAndDoesNotClaimEngineReady() throws Exception {
        OrToolsRuntimeInitializer runtime = OrToolsRuntimeInitializer.shared();
        int threads = 8;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<OrToolsRuntimeInitializer.InitSnapshot>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await(5, TimeUnit.SECONDS);
                    return runtime.initializeOnce();
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            go.countDown();

            OrToolsRuntimeInitializer.InitSnapshot first = null;
            for (Future<OrToolsRuntimeInitializer.InitSnapshot> f : futures) {
                OrToolsRuntimeInitializer.InitSnapshot snap = f.get(30, TimeUnit.SECONDS);
                assertThat(snap.initialized()).isTrue();
                // Must NEVER report ENGINE_READY in Phase 15.0!
                assertThat(snap.readinessState()).isEqualTo(ReadinessState.CAPABILITY_UNDER_DEVELOPMENT);
                assertThat(snap.readinessState()).isNotEqualTo(ReadinessState.ENGINE_READY);
                assertThat(snap.message()).doesNotContain("C:\\").doesNotContain("/usr/");
                if (first == null) first = snap;
                else assertThat(snap).isSameAs(first);
            }
            System.out.printf("ORTOOLS_INIT: initialized=%s state=%s durationMs=%d%n",
                    runtime.isNativeRuntimeInitialized(), runtime.readinessState(), runtime.initializationDurationMillis());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void feasibleInfeasiblePreCancelledAndConcurrentSmokeSolvesSucceed() throws Exception {
        OrToolsSmokeRunner runner = new OrToolsSmokeRunner();
        SchedulingOptions opts = new SchedulingOptions(42L, 1, Duration.ofSeconds(10), 0.4, ExecutionMode.FEASIBILITY_ONLY, 1);

        OrToolsSmokeRunner.SmokeResult feas = runner.runFeasibleSmoke(opts, CancellationToken.none());
        assertThat(feas.succeededAsExpectedFeasible()).isTrue();
        assertThat(feas.status()).isEqualTo(SchedulingStatus.OPTIMAL_FEASIBILITY_ONLY);

        OrToolsSmokeRunner.SmokeResult infeas = runner.runInfeasibleSmoke(opts, CancellationToken.none());
        assertThat(infeas.succeededAsExpectedInfeasible(ExecutionMode.FEASIBILITY_ONLY)).isTrue();
        assertThat(infeas.nativeStatus()).isEqualTo(SolverNativeStatus.INFEASIBLE);

        CancellationSource cancel = new CancellationSource();
        cancel.requestCancel();
        OrToolsSmokeRunner.SmokeResult cancelled = runner.runFeasibleSmoke(opts, cancel.token());
        assertThat(cancelled.status()).isEqualTo(SchedulingStatus.CANCELLED);

        // 4 concurrent independent solver instances
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Future<OrToolsSmokeRunner.SmokeResult>> fs = List.of(
                    pool.submit(() -> runner.runFeasibleSmoke(opts, CancellationToken.none())),
                    pool.submit(() -> runner.runInfeasibleSmoke(opts, CancellationToken.none())),
                    pool.submit(() -> runner.runFeasibleSmoke(opts, CancellationToken.none())),
                    pool.submit(() -> runner.runInfeasibleSmoke(opts, CancellationToken.none())));
            assertThat(fs.get(0).get(20, TimeUnit.SECONDS).succeededAsExpectedFeasible()).isTrue();
            assertThat(fs.get(1).get(20, TimeUnit.SECONDS).succeededAsExpectedInfeasible(ExecutionMode.FEASIBILITY_ONLY)).isTrue();
            assertThat(fs.get(2).get(20, TimeUnit.SECONDS).succeededAsExpectedFeasible()).isTrue();
            assertThat(fs.get(3).get(20, TimeUnit.SECONDS).succeededAsExpectedInfeasible(ExecutionMode.FEASIBILITY_ONLY)).isTrue();
        } finally {
            pool.shutdownNow();
        }
        System.out.printf("ORTOOLS_SMOKE: feasMs=%.2f infeasMs=%.2f conflicts=%d%n",
                feas.solveWallNanos() / 1_000_000.0, infeas.solveWallNanos() / 1_000_000.0, infeas.numConflicts());
    }
}
