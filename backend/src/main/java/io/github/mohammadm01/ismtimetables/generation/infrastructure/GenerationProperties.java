package io.github.mohammadm01.ismtimetables.generation.infrastructure;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Bounded, free-tier-friendly configuration for asynchronous timetable generation workers.
 */
@ConfigurationProperties(prefix = "ism.generation")
public record GenerationProperties(
        boolean enabled,
        int workerCount,
        int solverSearchWorkers,
        int maxQueuedGlobal,
        int maxAttempts,
        Duration leaseDuration,
        Duration heartbeatInterval,
        long pollIntervalMs,
        int defaultTimeBudgetSeconds,
        int maxTimeBudgetSeconds,
        Duration shutdownGracePeriod
) {
    public GenerationProperties {
        if (workerCount < 1 || workerCount > 8) {
            workerCount = Math.max(1, Math.min(8, workerCount == 0 ? 1 : workerCount));
        }
        if (solverSearchWorkers < 1 || solverSearchWorkers > 8) {
            solverSearchWorkers = Math.max(1, Math.min(8, solverSearchWorkers == 0 ? 2 : solverSearchWorkers));
        }
        if (maxQueuedGlobal < 1) maxQueuedGlobal = 10;
        if (maxAttempts < 1 || maxAttempts > 10) maxAttempts = 3;
        if (leaseDuration == null || leaseDuration.isZero() || leaseDuration.isNegative()) {
            leaseDuration = Duration.ofSeconds(60);
        }
        if (heartbeatInterval == null || heartbeatInterval.isZero() || heartbeatInterval.isNegative()) {
            heartbeatInterval = Duration.ofSeconds(15);
        }
        if (pollIntervalMs < 50) pollIntervalMs = 400;
        if (defaultTimeBudgetSeconds < 1) defaultTimeBudgetSeconds = 30;
        if (maxTimeBudgetSeconds < defaultTimeBudgetSeconds) maxTimeBudgetSeconds = 120;
        if (shutdownGracePeriod == null || shutdownGracePeriod.isNegative()) {
            shutdownGracePeriod = Duration.ofSeconds(10);
        }
    }
}
