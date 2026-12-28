package io.github.mohammadm01.ismtimetables.scheduler.domain;

/**
 * Execution metrics captured separately across preparation, model building, native solve,
 * and decoding. {@code estimatedHeapBytes} reflects JVM heap delta only — NOT total native RSS.
 */
public record SchedulingMetrics(
        long preparationNanos,
        long modelBuildNanos,
        long solveWallNanos,
        long decodeNanos,
        long totalNanos,
        int decisionVariables,
        int auxiliaryVariables,
        int totalConstraints,
        long numBranches,
        long numConflicts,
        double deterministicTime,
        long estimatedHeapBytes
) {
    public static SchedulingMetrics empty() {
        return new SchedulingMetrics(0L, 0L, 0L, 0L, 0L, 0, 0, 0, 0L, 0L, 0.0, 0L);
    }
}
