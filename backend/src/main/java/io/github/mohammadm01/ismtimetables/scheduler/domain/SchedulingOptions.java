package io.github.mohammadm01.ismtimetables.scheduler.domain;

import java.time.Duration;
import java.util.Objects;

/**
 * Validated, bounded execution options for scheduling runs.
 * Arbitrary raw OR-Tools parameters are intentionally never exposed here.
 */
public record SchedulingOptions(
        long randomSeed,
        int numSearchWorkers,
        Duration totalBudget,
        double feasibilityShare,
        ExecutionMode executionMode,
        int requestedAlternatives
) {
    public static final int MIN_WORKERS = 1;
    public static final int MAX_WORKERS = 16;
    public static final Duration MIN_BUDGET = Duration.ofMillis(100);
    public static final Duration MAX_BUDGET = Duration.ofMinutes(10);
    public static final int MIN_ALTERNATIVES = 1;
    public static final int MAX_ALTERNATIVES = 5;

    public SchedulingOptions {
        Objects.requireNonNull(totalBudget, "totalBudget must not be null");
        Objects.requireNonNull(executionMode, "executionMode must not be null");
        if (numSearchWorkers < MIN_WORKERS || numSearchWorkers > MAX_WORKERS) {
            throw new IllegalArgumentException(
                    "numSearchWorkers must be between " + MIN_WORKERS + " and " + MAX_WORKERS + ".");
        }
        if (totalBudget.compareTo(MIN_BUDGET) < 0 || totalBudget.compareTo(MAX_BUDGET) > 0) {
            throw new IllegalArgumentException(
                    "totalBudget must be between " + MIN_BUDGET + " and " + MAX_BUDGET + ".");
        }
        if (Double.isNaN(feasibilityShare) || feasibilityShare <= 0.1 || feasibilityShare > 0.9) {
            throw new IllegalArgumentException("feasibilityShare must be in (0.1, 0.9].");
        }
        if (requestedAlternatives < MIN_ALTERNATIVES || requestedAlternatives > MAX_ALTERNATIVES) {
            throw new IllegalArgumentException(
                    "requestedAlternatives must be between " + MIN_ALTERNATIVES + " and " + MAX_ALTERNATIVES + ".");
        }
    }

    public static SchedulingOptions defaultSmokeOptions() {
        return new SchedulingOptions(
                42L,
                1,
                Duration.ofSeconds(10),
                0.4,
                ExecutionMode.FEASIBILITY_ONLY,
                1
        );
    }
}
