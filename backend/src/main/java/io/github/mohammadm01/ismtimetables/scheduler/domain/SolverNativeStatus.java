package io.github.mohammadm01.ismtimetables.scheduler.domain;

/**
 * Solver-neutral mirror of native CP-SAT statuses so {@code scheduler.domain}
 * never imports {@code com.google.ortools.*}.
 */
public enum SolverNativeStatus {
    OPTIMAL,
    FEASIBLE,
    INFEASIBLE,
    MODEL_INVALID,
    UNKNOWN
}
