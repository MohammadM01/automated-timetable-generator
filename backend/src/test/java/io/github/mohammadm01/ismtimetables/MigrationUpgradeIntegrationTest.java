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

        // Step 2: Upgrade from V1 to latest (V2 + V3 + V4 + V5 + V6 + V7)
        Flyway latestFlyway = Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), MIGRATOR_USER, MIGRATOR_PASSWORD)
                .schemas("ism_app")
                .defaultSchema("ism_app")
                .placeholders(Map.of("appSchema", "ism_app", "appRuntimeRole", APP_USER))
                .locations("classpath:db/migration")
                .cleanDisabled(true)
                .load();
        MigrateResult r2 = latestFlyway.migrate();
        assertThat(r2.migrationsExecuted).isEqualTo(6);
        assertThat(latestFlyway.info().current().getVersion().getVersion()).isEqualTo("7");
        latestFlyway.validate();

        // Confirm V1 checksum preserved untouched
        assertThat(latestFlyway.info().applied()[0].getChecksum()).isEqualTo(v1Checksum);

        // Step 3: Re-run is a no-op
        MigrateResult r3 = latestFlyway.migrate();
        assertThat(r3.migrationsExecuted).isZero();
    }
}
