package io.github.mohammadm01.ismtimetables;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * Verifies upgrading cleanly from the Phase 8 V1 state to Phase 9 (V2 + V3),
 * preserving V1 checksum and confirming idempotent re-execution (checks #41, #45).
 */
@Testcontainers
class MigrationUpgradeIntegrationTest {

    private static final String MIGRATOR_USER = "ism_upg_migrator";
    private static final String APP_USER = "ism_upg_runtime";
    private static final String ADMIN_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String MIGRATOR_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");
    private static final String APP_PASSWORD = "it_" + UUID.randomUUID().toString().replace("-", "");

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17.12-bookworm")
            .withDatabaseName("ism_upgrade_it")
            .withUsername("ism_upg_admin")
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

    @Test
    void upgradesCleanlyFromPhase8V1ToV3AndRemainsIdempotent() {
        // Step 1: Migrate strictly to V1 (simulating Phase 8 state)
        Flyway v1Flyway = Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), MIGRATOR_USER, MIGRATOR_PASSWORD)
                .schemas("ism_app")
                .defaultSchema("ism_app")
                .placeholders(Map.of("appSchema", "ism_app", "appRuntimeRole", APP_USER))
                .locations("classpath:db/migration")
                .target("1")
                .cleanDisabled(true)
                .load();
        MigrateResult r1 = v1Flyway.migrate();
        assertThat(r1.migrationsExecuted).isEqualTo(1);
        Integer v1Checksum = v1Flyway.info().current().getChecksum();
        assertThat(v1Checksum).isEqualTo(593635578);

        // Step 2: Upgrade from V1 to V7 (Phase 13 state)
        Flyway v7Flyway = Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), MIGRATOR_USER, MIGRATOR_PASSWORD)
                .schemas("ism_app")
                .defaultSchema("ism_app")
                .placeholders(Map.of("appSchema", "ism_app", "appRuntimeRole", APP_USER))
                .locations("classpath:db/migration")
                .target("7")
                .cleanDisabled(true)
                .load();
        MigrateResult r2 = v7Flyway.migrate();
        assertThat(r2.migrationsExecuted).isEqualTo(6);
        assertThat(v7Flyway.info().current().getVersion().getVersion()).isEqualTo("7");
        assertThat(v7Flyway.info().current().getChecksum()).isEqualTo(-460463372);

        // Step 3: Upgrade from V7 to V8 (Phase 14 teaching_assignments)
        Flyway v8Flyway = Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), MIGRATOR_USER, MIGRATOR_PASSWORD)
                .schemas("ism_app")
                .defaultSchema("ism_app")
                .placeholders(Map.of("appSchema", "ism_app", "appRuntimeRole", APP_USER))
                .locations("classpath:db/migration")
                .target("8")
                .cleanDisabled(true)
                .load();
        MigrateResult r3 = v8Flyway.migrate();
        assertThat(r3.migrationsExecuted).isEqualTo(1);
        assertThat(v8Flyway.info().current().getVersion().getVersion()).isEqualTo("8");
        assertThat(v8Flyway.info().current().getChecksum()).isEqualTo(1452699375);

        // Step 4: Upgrade from V8 to V9 (Phase 14.1 scheduling rules & locked lessons)
        Flyway latestFlyway = Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), MIGRATOR_USER, MIGRATOR_PASSWORD)
                .schemas("ism_app")
                .defaultSchema("ism_app")
                .placeholders(Map.of("appSchema", "ism_app", "appRuntimeRole", APP_USER))
                .locations("classpath:db/migration")
                .cleanDisabled(true)
                .load();
        MigrateResult r4 = latestFlyway.migrate();
        assertThat(r4.migrationsExecuted).isEqualTo(1);
        assertThat(latestFlyway.info().current().getVersion().getVersion()).isEqualTo("9");
        latestFlyway.validate();

        // Confirm V1, V7, V8 checksums preserved untouched
        assertThat(latestFlyway.info().applied()[0].getChecksum()).isEqualTo(v1Checksum);
        assertThat(latestFlyway.info().applied()[6].getChecksum()).isEqualTo(-460463372);
        assertThat(latestFlyway.info().applied()[7].getChecksum()).isEqualTo(1452699375);

        // Step 5: Re-run is a no-op
        MigrateResult r5 = latestFlyway.migrate();
        assertThat(r5.migrationsExecuted).isZero();
    }
}
