package io.github.mohammadm01.ismtimetables.config;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Mandatory foundation-level application properties validated at startup.
 * Future integration settings (email, billing, solver limits) stay intentionally optional
 * and are not required for the backend foundation to boot.
 */
@Validated
@ConfigurationProperties(prefix = "ism.app")
public record AppProperties(
        @NotBlank(message = "ism.app.environment must be configured")
        @Pattern(
                regexp = "^(local|test|staging|production)$",
                message = "ism.app.environment must be one of: local, test, staging, production"
        )
        String environment,

        @NotBlank(message = "ism.app.database-schema must be configured")
        @Pattern(
                regexp = "^[a-z_][a-z0-9_]{0,62}$",
                message = "ism.app.database-schema must be a valid lowercase PostgreSQL identifier"
        )
        String databaseSchema
) {
}
