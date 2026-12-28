package io.github.mohammadm01.ismtimetables.generation.domain;

/**
 * Explicit solver/job termination reason — strictly distinct from {@link GenerationJobStatus}.
 */
public enum GenerationTerminationReason {
    NATURAL_COMPLETION,
    TIME_LIMIT_EXCEEDED,
    EXHAUSTED_SEARCH_SPACE,
    CANCELLED_BY_USER,
    INVALID_INPUT,
    SOLVER_ERROR,
    WORKER_CRASH_EXHAUSTED
}
