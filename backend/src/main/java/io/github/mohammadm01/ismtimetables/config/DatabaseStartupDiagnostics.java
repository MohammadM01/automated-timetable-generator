package io.github.mohammadm01.ismtimetables.config;

import java.util.Arrays;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Logs safe, non-secret startup diagnostics once the application context is ready.
 * Never logs database passwords, connection strings with credentials, or environment variables.
 */
@Component
public class DatabaseStartupDiagnostics {

    private static final Logger log = LoggerFactory.getLogger(DatabaseStartupDiagnostics.class);

    private final AppProperties appProperties;
    private final Environment environment;
    private final Flyway flyway;

    public DatabaseStartupDiagnostics(AppProperties appProperties, Environment environment, Flyway flyway) {
        this.appProperties = appProperties;
        this.environment = environment;
        this.flyway = flyway;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void logStartupSummary() {
        MigrationInfo current = flyway.info().current();
        String schemaVersion = current != null && current.getVersion() != null
                ? current.getVersion().getVersion()
                : "none";
        log.info(
                "iSM Timetables backend ready [environment={}, activeProfiles={}, schema={}, flywayVersion={}]",
                appProperties.environment(),
                Arrays.toString(environment.getActiveProfiles()),
                appProperties.databaseSchema(),
                schemaVersion
        );
    }
}
