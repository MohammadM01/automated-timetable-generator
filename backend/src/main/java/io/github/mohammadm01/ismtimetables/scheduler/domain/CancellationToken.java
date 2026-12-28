package io.github.mohammadm01.ismtimetables.scheduler.domain;

/**
 * Read-only cancellation view passed into the scheduler and solver adapters.
 * The solver can only observe cancellation — it holds no authority to trigger it.
 */
@FunctionalInterface
public interface CancellationToken {
    boolean isCancelled();

    static CancellationToken none() {
        return () -> false;
    }
}
