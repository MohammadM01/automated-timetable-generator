package io.github.mohammadm01.ismtimetables.generation.domain;

/**
 * Durable lifecycle states for asynchronous timetable generation jobs.
 */
public enum GenerationJobStatus {
    QUEUED,
    RUNNING,
    CANCEL_REQUESTED,
    CANCELLED,
    SUCCEEDED,
    PARTIALLY_SUCCEEDED,
    INFEASIBLE,
    TIMED_OUT,
    FAILED;

    public boolean isActive() {
        return this == QUEUED || this == RUNNING || this == CANCEL_REQUESTED;
    }

    public boolean isTerminal() {
        return !isActive();
    }
}
