package io.github.mohammadm01.ismtimetables.scheduler.application;

import io.github.mohammadm01.ismtimetables.scheduler.domain.CancellationToken;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingOptions;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingResult;

/**
 * Primary port for executing the school timetable scheduling engine.
 * <p>
 * Full school CP-SAT solving belongs to Phase 15.1. Callers MUST invoke implementations
 * strictly outside open database transactions.
 */
public interface SchedulingEngine {
    SchedulingResult solve(
            SchedulingProblem problem,
            SchedulingOptions options,
            CancellationToken cancellationToken
    );
}
