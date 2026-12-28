package io.github.mohammadm01.ismtimetables.scheduler.application;

import io.github.mohammadm01.ismtimetables.scheduler.domain.CancellationToken;
import io.github.mohammadm01.ismtimetables.scheduler.domain.MultiAlternativeResult;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingOptions;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingResult;

/**
 * Primary port for executing the school timetable scheduling engine.
 * <p>
 * Callers MUST invoke implementations strictly outside open database transactions.
 */
public interface SchedulingEngine {
    SchedulingResult solve(
            SchedulingProblem problem,
            SchedulingOptions options,
            CancellationToken cancellationToken
    );

    MultiAlternativeResult solveAlternatives(
            SchedulingProblem problem,
            SchedulingOptions options,
            CancellationToken cancellationToken
    );
}
