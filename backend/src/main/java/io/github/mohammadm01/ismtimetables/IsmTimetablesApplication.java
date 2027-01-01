package io.github.mohammadm01.ismtimetables;

import io.github.mohammadm01.ismtimetables.scheduler.application.SolverRuntimeAvailability;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CancellationToken;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ExecutionMode;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingOptions;
import io.github.mohammadm01.ismtimetables.scheduler.infrastructure.ortools.OrToolsRuntimeInitializer;
import io.github.mohammadm01.ismtimetables.scheduler.infrastructure.ortools.OrToolsSmokeRunner;
import java.time.Duration;
import java.util.TimeZone;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Entry point for the iSM Timetables Modular Monolith backend.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class IsmTimetablesApplication {

    static {
        // Align JVM default timezone with hibernate.jdbc.time_zone=UTC so PostgreSQL
        // TIME WITHOUT TIME ZONE columns (time_slots.start_time/end_time) never shift
        // when running on non-UTC developer hosts. School business dates use SchoolEntity.timezone.
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
    }

    public static void main(String[] args) {
        // Explicit, disabled-by-default internal native-runtime packaging check (no HTTP endpoint, no DB).
        if (Boolean.getBoolean("ism.internal.ortools-smoke")) {
            System.exit(runInternalOrToolsSmoke());
        }
        SpringApplication.run(IsmTimetablesApplication.class, args);
    }

    private static int runInternalOrToolsSmoke() {
        String classLoaderName = IsmTimetablesApplication.class.getClassLoader().getClass().getName();
        String platform = System.getProperty("os.name") + " / " + System.getProperty("os.arch");
        OrToolsRuntimeInitializer runtime = OrToolsRuntimeInitializer.shared();
        OrToolsRuntimeInitializer.InitSnapshot init = runtime.initializeOnce();
        if (!init.initialized()
                || init.readinessState() != SolverRuntimeAvailability.ReadinessState.CAPABILITY_UNDER_DEVELOPMENT) {
            System.err.printf("FAT_JAR_SMOKE_FAIL platform=[%s] classLoader=[%s] state=%s msg=%s%n",
                    platform, classLoaderName, init.readinessState(), init.message());
            return 1;
        }
        OrToolsSmokeRunner runner = new OrToolsSmokeRunner(runtime);
        SchedulingOptions opts = new SchedulingOptions(42L, 1, Duration.ofSeconds(10), 0.4, ExecutionMode.FEASIBILITY_ONLY, 1);
        OrToolsSmokeRunner.SmokeResult feas = runner.runFeasibleSmoke(opts, CancellationToken.none());
        OrToolsSmokeRunner.SmokeResult infeas = runner.runInfeasibleSmoke(opts, CancellationToken.none());
        if (!feas.succeededAsExpectedFeasible()
                || !infeas.succeededAsExpectedInfeasible(ExecutionMode.FEASIBILITY_ONLY)) {
            System.err.printf("FAT_JAR_SMOKE_FAIL feas=%s infeas=%s%n", feas, infeas);
            return 1;
        }
        System.out.printf(
                "FAT_JAR_SMOKE_OK platform=[%s] classLoader=[%s] initMs=%d state=%s feasMs=%.2f x=%d y=%d infeasStatus=%s infeasMs=%.2f%n",
                platform, classLoaderName, init.durationMillis(), init.readinessState(),
                feas.solveWallNanos() / 1_000_000.0, feas.xValue(), feas.yValue(),
                infeas.status(), infeas.solveWallNanos() / 1_000_000.0);
        return 0;
    }
}
