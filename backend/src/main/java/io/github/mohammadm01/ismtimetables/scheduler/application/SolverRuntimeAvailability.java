package io.github.mohammadm01.ismtimetables.scheduler.application;

/**
 * Internal runtime availability contract distinguishing native library loading state
 * from full production timetable-generation readiness.
 * <p>
 * Native initialization success alone MUST NEVER report {@link ReadinessState#ENGINE_READY}.
 */
public interface SolverRuntimeAvailability {

    enum ReadinessState {
        RUNTIME_UNAVAILABLE,
        RUNTIME_INITIALIZED,
        CAPABILITY_UNDER_DEVELOPMENT,
        ENGINE_READY
    }

    ReadinessState readinessState();

    boolean isNativeRuntimeInitialized();

    long initializationDurationMillis();

    /**
     * Sanitized diagnostic message free of filesystem paths or secrets.
     */
    String diagnosticMessage();
}
