package io.github.mohammadm01.ismtimetables.scheduler.infrastructure.ortools;

import com.google.ortools.sat.CpSolver;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CancellationToken;
import java.util.Objects;

/**
 * Adapter-local bridge translating a read-only {@link CancellationToken} into
 * direct {@link CpSolver#stopSearch()} without waiting for the first feasible solution callback.
 * <p>
 * Always use inside a {@code try (var watcher = CpSatCancellationWatcher.attach(...))} block
 * so the short-lived daemon thread is interrupted and joined cleanly with zero leaks.
 */
public final class CpSatCancellationWatcher implements AutoCloseable {

    private static final long POLL_INTERVAL_MS = 25L;
    private static final long JOIN_TIMEOUT_MS = 1_000L;

    private final Thread watcherThread;
    private volatile boolean closed = false;

    private CpSatCancellationWatcher(CpSolver solver, CancellationToken token) {
        this.watcherThread = new Thread(() -> {
            while (!closed && !Thread.currentThread().isInterrupted()) {
                if (token.isCancelled()) {
                    solver.stopSearch();
                    return;
                }
                try {
                    Thread.sleep(POLL_INTERVAL_MS);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }, "ism-cpsat-cancel-watcher");
        this.watcherThread.setDaemon(true);
        this.watcherThread.start();
    }

    public static CpSatCancellationWatcher attach(CpSolver solver, CancellationToken token) {
        Objects.requireNonNull(solver, "solver must not be null");
        Objects.requireNonNull(token, "token must not be null");
        if (token.isCancelled()) {
            solver.stopSearch();
        }
        return new CpSatCancellationWatcher(solver, token);
    }

    @Override
    public void close() {
        closed = true;
        watcherThread.interrupt();
        try {
            watcherThread.join(JOIN_TIMEOUT_MS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
