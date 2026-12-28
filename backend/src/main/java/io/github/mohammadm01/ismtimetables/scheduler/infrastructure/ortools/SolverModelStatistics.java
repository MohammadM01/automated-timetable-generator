package io.github.mohammadm01.ismtimetables.scheduler.infrastructure.ortools;

/**
 * Counts of variables and constraints constructed inside a single CP-SAT model build.
 */
public record SolverModelStatistics(
        int decisionVariables,
        int auxiliaryVariables,
        int totalConstraints
) {
}
