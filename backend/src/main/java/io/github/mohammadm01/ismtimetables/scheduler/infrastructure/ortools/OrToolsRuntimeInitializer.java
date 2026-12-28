package io.github.mohammadm01.ismtimetables.scheduler.infrastructure.ortools;

import com.google.ortools.Loader;
import io.github.mohammadm01.ismtimetables.scheduler.application.SolverRuntimeAvailability;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Thread-safe, idempotent, once-per-process initializer for Google OR-Tools native JNI libraries.
 * <p>
 * Never couples to HTTP controllers, never leaks filesystem paths in diagnostic messages,
 * and never claims full scheduling-engine readiness — in Phase 15.0 successful initialization
 * reports {@link ReadinessState#CAPABILITY_UNDER_DEVELOPMENT}.
 */
public final class OrToolsRuntimeInitializer implements SolverRuntimeAvailability {

    private static final OrToolsRuntimeInitializer INSTANCE = new OrToolsRuntimeInitializer();

    private final AtomicReference<InitSnapshot> state = new AtomicReference<>();

    private OrToolsRuntimeInitializer() {
    }

    public static OrToolsRuntimeInitializer shared() {
        return INSTANCE;
    }

    /**
     * Loads native libraries exactly once per JVM process across concurrent callers.
     */
    public InitSnapshot initializeOnce() {
        InitSnapshot existing = state.get();
        if (existing != null) {
            return existing;
        }
        synchronized (this) {
            existing = state.get();
            if (existing != null) {
                return existing;
            }
            long startNanos = System.nanoTime();
            try {
                Loader.loadNativeLibraries();
                long elapsedMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
                InitSnapshot loaded = new InitSnapshot(
                        true,
                        ReadinessState.CAPABILITY_UNDER_DEVELOPMENT,
                        elapsedMs,
                        "OR-Tools native runtime initialized; production scheduling engine is under development."
                );
                state.set(loaded);
                return loaded;
            } catch (UnsatisfiedLinkError | RuntimeException ex) {
                long elapsedMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
                InitSnapshot failed = new InitSnapshot(
                        false,
                        ReadinessState.RUNTIME_UNAVAILABLE,
                        elapsedMs,
                        "OR-Tools native runtime unavailable on this platform (" + sanitizeFailureClass(ex) + ")."
                );
                state.set(failed);
                return failed;
            }
        }
    }

    @Override
    public ReadinessState readinessState() {
        InitSnapshot snap = state.get();
        return snap == null ? ReadinessState.RUNTIME_UNAVAILABLE : snap.readinessState();
    }

    @Override
    public boolean isNativeRuntimeInitialized() {
        InitSnapshot snap = state.get();
        return snap != null && snap.initialized();
    }

    @Override
    public long initializationDurationMillis() {
        InitSnapshot snap = state.get();
        return snap == null ? 0L : snap.durationMillis();
    }

    @Override
    public String diagnosticMessage() {
        InitSnapshot snap = state.get();
        return snap == null
                ? "OR-Tools native runtime has not been initialized yet."
                : snap.message();
    }

    private static String sanitizeFailureClass(Throwable t) {
        return t == null ? "unknown" : t.getClass().getSimpleName();
    }

    public record InitSnapshot(
            boolean initialized,
            ReadinessState readinessState,
            long durationMillis,
            String message
    ) {
    }
}
