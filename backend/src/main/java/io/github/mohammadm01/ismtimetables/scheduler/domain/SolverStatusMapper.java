package io.github.mohammadm01.ismtimetables.scheduler.domain;

import java.util.Objects;

/**
 * Deterministic mapping from solver-native CP-SAT status + execution context to
 * application-level {@link SchedulingStatus}.
 * <p>
 * Core correctness guarantees:
 * <ul>
 *   <li>{@link SolverNativeStatus#UNKNOWN} is NEVER mapped to {@link SchedulingStatus#INFEASIBLE_PROVEN}.</li>
 *   <li>Feasibility-only {@code OPTIMAL} is mapped to {@link SchedulingStatus#OPTIMAL_FEASIBILITY_ONLY},
 *       never claimed as globally optimal timetable quality.</li>
 *   <li>Timeouts are reported only when {@code deadlineExhausted == true}.</li>
 * </ul>
 */
public final class SolverStatusMapper {

    private SolverStatusMapper() {
    }

    public static SchedulingStatus map(
            SolverNativeStatus nativeStatus,
            ExecutionMode mode,
            boolean hasValidCandidate,
            boolean deadlineExhausted,
            boolean cancelled,
            boolean runtimeUnavailable,
            boolean internalError
    ) {
        if (runtimeUnavailable) {
            return SchedulingStatus.RUNTIME_UNAVAILABLE;
        }
        if (internalError) {
            return SchedulingStatus.INTERNAL_ERROR;
        }
        Objects.requireNonNull(nativeStatus, "nativeStatus must not be null");
        Objects.requireNonNull(mode, "mode must not be null");

        if (cancelled) {
            return SchedulingStatus.CANCELLED;
        }

        return switch (nativeStatus) {
            case MODEL_INVALID -> SchedulingStatus.MODEL_INVALID;
            case INFEASIBLE -> hasValidCandidate
                    ? SchedulingStatus.FEASIBLE
                    : SchedulingStatus.INFEASIBLE_PROVEN;
            case OPTIMAL -> {
                if (!hasValidCandidate) {
                    yield SchedulingStatus.INTERNAL_ERROR;
                }
                yield mode == ExecutionMode.FEASIBILITY_ONLY
                        ? SchedulingStatus.OPTIMAL_FEASIBILITY_ONLY
                        : SchedulingStatus.OPTIMAL_PROVEN;
            }
            case FEASIBLE -> {
                if (!hasValidCandidate) {
                    yield SchedulingStatus.INTERNAL_ERROR;
                }
                yield deadlineExhausted
                        ? SchedulingStatus.TIMED_OUT_WITH_INCUMBENT
                        : SchedulingStatus.FEASIBLE;
            }
            case UNKNOWN -> {
                if (hasValidCandidate) {
                    yield deadlineExhausted
                            ? SchedulingStatus.TIMED_OUT_WITH_INCUMBENT
                            : SchedulingStatus.FEASIBLE;
                }
                yield deadlineExhausted
                        ? SchedulingStatus.TIMED_OUT_NO_SOLUTION
                        : SchedulingStatus.INTERNAL_ERROR;
            }
        };
    }
}
