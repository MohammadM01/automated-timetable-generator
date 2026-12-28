package io.github.mohammadm01.ismtimetables.scheduler.domain;

import java.time.Duration;
import java.util.Objects;

/**
 * Monotonic execution deadline using {@link System#nanoTime()} with overflow-safe clamping.
 * Shared across future Stage 1 (feasibility) and Stage 2 (optimization) solves so the
 * combined execution never exceeds the configured overall budget.
 */
public final class ExecutionDeadline {

    private static final long MAX_SAFE_NANOS = Long.MAX_VALUE / 4L;

    private final long startNanos;
    private final long budgetNanos;
    private final long deadlineNanos;

    private ExecutionDeadline(long startNanos, long budgetNanos) {
        this.startNanos = startNanos;
        this.budgetNanos = budgetNanos;
        this.deadlineNanos = startNanos + budgetNanos;
    }

    public static ExecutionDeadline startingNow(Duration budget) {
        Objects.requireNonNull(budget, "budget must not be null");
        if (budget.isNegative() || budget.isZero()) {
            throw new IllegalArgumentException("Execution budget must be strictly positive.");
        }
        return new ExecutionDeadline(System.nanoTime(), safeToNanos(budget));
    }

    /**
     * Creates a deadline for testing deterministic expiration behavior with an explicit clock origin.
     */
    public static ExecutionDeadline ofNanos(long startNanos, long budgetNanos) {
        if (budgetNanos < 0) {
            throw new IllegalArgumentException("budgetNanos must not be negative.");
        }
        return new ExecutionDeadline(startNanos, Math.min(budgetNanos, MAX_SAFE_NANOS));
    }

    public long budgetNanos() {
        return budgetNanos;
    }

    public long elapsedNanos() {
        return Math.max(0L, System.nanoTime() - startNanos);
    }

    public long remainingNanos() {
        long rem = deadlineNanos - System.nanoTime();
        return Math.max(0L, rem);
    }

    public double remainingSeconds() {
        return remainingNanos() / 1_000_000_000.0;
    }

    public boolean isExpired() {
        return System.nanoTime() - deadlineNanos >= 0L;
    }

    /**
     * Computes Stage 1's sub-deadline capped strictly by this overall deadline.
     */
    public long stage1BudgetNanos(double stage1Share) {
        if (stage1Share <= 0.0 || stage1Share > 1.0) {
            throw new IllegalArgumentException("stage1Share must be in (0.0, 1.0].");
        }
        long desired = (long) Math.floor(budgetNanos * stage1Share);
        return Math.max(0L, Math.min(desired, remainingNanos()));
    }

    private static long safeToNanos(Duration duration) {
        try {
            long nanos = duration.toNanos();
            return Math.min(nanos, MAX_SAFE_NANOS);
        } catch (ArithmeticException ex) {
            return MAX_SAFE_NANOS;
        }
    }
}
