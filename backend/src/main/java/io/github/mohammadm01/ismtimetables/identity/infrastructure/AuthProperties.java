package io.github.mohammadm01.ismtimetables.identity.infrastructure;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Typed security, session, Argon2id, and rate-limit configuration properties.
 */
@Validated
@ConfigurationProperties(prefix = "ism.security")
public record AuthProperties(
        boolean cookieSecure,
        boolean trustForwardedHeaders,

        @NotNull
        Duration sessionIdleTimeout,

        @NotNull
        Duration sessionAbsoluteTimeout,

        @Valid
        @NotNull
        Argon2Settings argon2,

        @Valid
        @NotNull
        RateLimitSettings rateLimit
) {
    /**
     * OWASP-aligned Argon2id defaults: salt=16B, hash=32B, parallelism=1, memory=19456 KiB (~19 MiB), iterations=2.
     */
    public record Argon2Settings(
            @Min(16) @Max(64) int saltLength,
            @Min(16) @Max(64) int hashLength,
            @Min(1) @Max(8) int parallelism,
            @Min(8192) @Max(262144) int memoryKib,
            @Min(1) @Max(10) int iterations
    ) {
    }

    public record RateLimitSettings(
            @Min(1) int loginPerEmailIpCapacity,
            @NotNull Duration loginPerEmailIpRefillPeriod,
            @Min(1) int loginPerIpCapacity,
            @NotNull Duration loginPerIpRefillPeriod,
            @Min(1) int registerPerIpCapacity,
            @NotNull Duration registerPerIpRefillPeriod,
            @Min(1) int csrfPerIpCapacity,
            @NotNull Duration csrfPerIpRefillPeriod,
            @Min(10) int maxBuckets
    ) {
    }
}
