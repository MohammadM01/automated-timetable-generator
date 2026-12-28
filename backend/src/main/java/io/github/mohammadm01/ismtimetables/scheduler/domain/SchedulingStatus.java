package io.github.mohammadm01.ismtimetables.scheduler.domain;

/**
 * Application-level scheduling engine outcomes — strictly distinct from OR-Tools'
 * native {@link SolverNativeStatus} and from future persistent job lifecycle states.
 */
public enum SchedulingStatus {
    INVALID_INPUT,
    MODEL_INVALID,
    FEASIBLE,
    OPTIMAL_PROVEN,
    OPTIMAL_FEASIBILITY_ONLY,
    INFEASIBLE_PROVEN,
    TIMED_OUT_NO_SOLUTION,
    TIMED_OUT_WITH_INCUMBENT,
    CANCELLED,
    INTERNAL_ERROR,
    RUNTIME_UNAVAILABLE
}
