package io.github.mohammadm01.ismtimetables.scheduler.domain;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Orchestrator-owned cancellation handle. Only the outer caller (worker / lifecycle hook)
 * should hold a reference to {@code CancellationSource}; pass {@link #token()} inward.
 */
public final class CancellationSource {

    private final AtomicBoolean cancelled = new AtomicBoolean(false);

    public void requestCancel() {
        cancelled.set(true);
    }

    public boolean isCancellationRequested() {
        return cancelled.get();
    }

    public CancellationToken token() {
        return cancelled::get;
    }
}
