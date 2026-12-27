package io.github.mohammadm01.ismtimetables.solverpoc.solver;

import io.github.mohammadm01.ismtimetables.solverpoc.model.DomainModels.*;

import java.time.Duration;
import java.util.List;

/**
 * Two-stage scheduling orchestrator (Stage 1 Feasibility -> Stage 2 Warm-Started Optimization)
 * sharing ONE overall wall-clock deadline and enforcing safe candidate selection rules.
 */
public final class TwoStageSchedulingService {

    public enum CandidateSource {
        NONE,
        STAGE_1,
        STAGE_2
    }

    public record TwoStagePolicy(
        double stage1ShareFraction,
        boolean applyObjectiveUpperBound
    ) {
        public TwoStagePolicy {
            if (stage1ShareFraction <= 0.0 || stage1ShareFraction >= 1.0) {
                throw new IllegalArgumentException("stage1ShareFraction must be in (0, 1)");
            }
        }

        public static TwoStagePolicy defaults() {
            return new TwoStagePolicy(0.40, true);
        }
    }

    public record TwoStageResult(
        OutcomeStatus finalStatus,
        CandidateSource selectedSource,
        String stopReason,
        SolveOutcome stage1Outcome,
        SolveOutcome stage2Outcome,
        SchedulingCandidate selectedCandidate,
        Long stage1Penalty,
        Long stage2Penalty,
        Long finalPenalty,
        Double improvementPercent,
        double totalElapsedMs,
        String summaryMessage
    ) {}

    /** Testable abstraction over the underlying solver stage calls (enables deterministic unit doubles). */
    public interface StageSolverPort {
        SolveOutcome runStage(
            SchedulingProblem problem,
            SolverOptions options,
            CancellationToken cancellationToken,
            SchedulingCandidate hintCandidate,
            Long objectiveUpperBound
        );
    }

    private final StageSolverPort solverPort;
    private final TwoStagePolicy policy;

    public TwoStageSchedulingService(CpSatSchedulingEngine engine, TwoStagePolicy policy) {
        this(engine::solveWithHint, policy);
    }

    public TwoStageSchedulingService(StageSolverPort solverPort, TwoStagePolicy policy) {
        this.solverPort = solverPort;
        this.policy = policy;
    }

    public TwoStageResult solveTwoStage(
        SchedulingProblem problem,
        SolverOptions options,
        CancellationToken cancellationToken
    ) {
        long startNanos = System.nanoTime();
        long budgetNanos = safeToNanos(options.maxWallTime());
        long deadlineNanos = addNanosCapped(startNanos, budgetNanos);

        if (cancellationToken.isCancelled()) {
            return new TwoStageResult(
                OutcomeStatus.CANCELLED, CandidateSource.NONE, "CANCEL_PRE_START",
                null, null, null, null, null, null, null,
                elapsedMs(startNanos), "Cancelled before Stage 1 started"
            );
        }

        // --- STAGE 1: FEASIBILITY (up to policy share initially; extends inside total deadline if needed!) ---
        SchedulingProblem feasProblem = new SchedulingProblem(
            problem.name(), problem.timeSlots(), problem.teachers(), problem.classSections(),
            problem.subjects(), problem.assignments(), problem.lockedLessons(),
            SoftWeights.feasibilityOnly(), problem.breakResetsConsecutive()
        );
        long stage1InitialNanos = Math.max(50_000_000L, Math.round(budgetNanos * policy.stage1ShareFraction()));
        if (!problem.softWeights().isOptimizationEnabled()) {
            stage1InitialNanos = budgetNanos;
        }
        SolverOptions s1Opts = new SolverOptions(
            Duration.ofNanos(stage1InitialNanos), options.numSearchWorkers(), 1, 0, options.randomSeed()
        );
        SolveOutcome s1 = solverPort.runStage(feasProblem, s1Opts, cancellationToken, null, null);

        // If Stage 1 timed out without a candidate AND shared deadline still has meaningful time left,
        // continue feasibility search within the remaining total budget (never fail from arbitrary split!).
        if (s1.status() == OutcomeStatus.TIMED_OUT_NO_SOLUTION && !cancellationToken.isCancelled()) {
            long remNanos = deadlineNanos - System.nanoTime();
            if (remNanos > 150_000_000L) {
                SolverOptions s1ExtOpts = new SolverOptions(
                    Duration.ofNanos(remNanos), options.numSearchWorkers(), 1, 0,
                    options.randomSeed() == null ? null : options.randomSeed() + 1000L
                );
                s1 = solverPort.runStage(feasProblem, s1ExtOpts, cancellationToken, null, null);
            }
        }

        // Handle Stage 1 non-producing outcomes (Scenarios 5, 6, 7, validation/error)
        if (cancellationToken.isCancelled() || s1.status() == OutcomeStatus.CANCELLED) {
            return new TwoStageResult(
                OutcomeStatus.CANCELLED, CandidateSource.NONE, "CANCEL_STAGE_1",
                s1, null, null, null, null, null, null,
                elapsedMs(startNanos), "Cancelled during Stage 1 feasibility"
            );
        }
        if (s1.status() == OutcomeStatus.INFEASIBLE) {
            return new TwoStageResult(
                OutcomeStatus.INFEASIBLE, CandidateSource.NONE, "STAGE_1_INFEASIBLE",
                s1, null, null, null, null, null, null,
                elapsedMs(startNanos), "Stage 1 proved infeasibility; Stage 2 skipped"
            );
        }
        if (!s1.hasValidCandidate()) {
            return new TwoStageResult(
                s1.status(), CandidateSource.NONE, s1.stopReason(),
                s1, null, null, null, null, null, null,
                elapsedMs(startNanos), "Stage 1 did not produce a valid candidate: " + s1.message()
            );
        }

        // Compute Stage 1's INDEPENDENT penalty under the FULL requested soft weights
        SchedulingCandidate s1Cand = s1.candidates().getFirst();
        SolutionScore s1Score = CpSatSchedulingEngine.computeIndependentScore(problem, s1Cand.lessons());
        long s1Penalty = s1Score.totalPenalty();
        SchedulingCandidate s1Scored = new SchedulingCandidate(
            1, s1Cand.lessons(), s1Score, s1Cand.rawSolverStatus(),
            s1Penalty, s1Cand.bestBound(), s1Cand.branches(), s1Cand.conflicts()
        );

        // If feasibility-only OR already zero penalty (mathematically optimal under non-negative integer penalties!)
        if (!problem.softWeights().isOptimizationEnabled() || s1Penalty == 0L) {
            OutcomeStatus st = (s1Penalty == 0L) ? OutcomeStatus.OPTIMAL : s1.status();
            return new TwoStageResult(
                st, CandidateSource.STAGE_1, s1Penalty == 0L ? "ZERO_PENALTY_OPTIMAL" : s1.stopReason(),
                s1, null, s1Scored, s1Penalty, null, s1Penalty,
                s1Penalty == 0L ? null : 0.0,
                elapsedMs(startNanos),
                s1Penalty == 0L ? "Stage 1 achieved zero penalty (no Stage 2 needed)" : "Feasibility-only mode completed"
            );
        }

        // --- STAGE 2: WARM-STARTED OPTIMIZATION (STRICTLY remaining shared budget!) ---
        long remainingNanos = deadlineNanos - System.nanoTime();
        if (remainingNanos <= 100_000_000L) {
            return new TwoStageResult(
                OutcomeStatus.TIMED_OUT_WITH_INCUMBENT, CandidateSource.STAGE_1, "NO_TIME_FOR_STAGE_2",
                s1, null, s1Scored, s1Penalty, null, s1Penalty, 0.0,
                elapsedMs(startNanos), "Shared deadline exhausted after Stage 1; retained valid Stage 1 candidate"
            );
        }

        SolverOptions s2Opts = new SolverOptions(
            Duration.ofNanos(remainingNanos), options.numSearchWorkers(), 1, 0, options.randomSeed()
        );
        Long upperBound = policy.applyObjectiveUpperBound() ? s1Penalty : null;
        SolveOutcome s2 = solverPort.runStage(problem, s2Opts, cancellationToken, s1Scored, upperBound);

        return selectSafeResult(s1, s1Scored, s1Penalty, s2, cancellationToken, elapsedMs(startNanos));
    }

    /**
     * Explicit candidate selection policy covering Scenarios 1–9 cleanly.
     */
    public static TwoStageResult selectSafeResult(
        SolveOutcome s1,
        SchedulingCandidate s1Scored,
        long s1Penalty,
        SolveOutcome s2,
        CancellationToken cancellationToken,
        double totalElapsedMs
    ) {
        // Scenario 7: Cancel during Stage 2 -> NEVER return a publishable candidate!
        if (cancellationToken.isCancelled() || s2.status() == OutcomeStatus.CANCELLED) {
            return new TwoStageResult(
                OutcomeStatus.CANCELLED, CandidateSource.NONE, "CANCEL_STAGE_2",
                s1, s2, null, s1Penalty, null, null, null,
                totalElapsedMs, "Cancelled during Stage 2 optimization"
            );
        }

        // Scenario 8: Independent validator failure or explicit solver error -> DO NOT mask as normal timeout!
        if (s2.status() == OutcomeStatus.SOLVER_ERROR || s2.status() == OutcomeStatus.MODEL_INVALID) {
            return new TwoStageResult(
                OutcomeStatus.SOLVER_ERROR, CandidateSource.NONE, "STAGE_2_ERROR_" + s2.rawSolverStatus(),
                s1, s2, null, s1Penalty, null, null, null,
                totalElapsedMs, "Stage 2 failed correctness/solver check: " + s2.message()
            );
        }

        // Scenario 9: Stage 2 reports INFEASIBLE despite valid Stage 1 candidate under identical hard rules!
        if (s2.status() == OutcomeStatus.INFEASIBLE) {
            return new TwoStageResult(
                OutcomeStatus.SOLVER_ERROR, CandidateSource.NONE, "STAGE_2_INCONSISTENT_INFEASIBLE",
                s1, s2, null, s1Penalty, null, null, null,
                totalElapsedMs,
                "Model inconsistency detected: Stage 2 reported INFEASIBLE despite valid Stage 1 candidate (NOT school infeasibility)"
            );
        }

        // Scenario 2: Stage 2 reached time limit / no candidate -> keep valid Stage 1 candidate!
        if (!s2.hasValidCandidate()) {
            return new TwoStageResult(
                OutcomeStatus.TIMED_OUT_WITH_INCUMBENT, CandidateSource.STAGE_1,
                "STAGE_2_" + s2.stopReason(),
                s1, s2, s1Scored, s1Penalty, null, s1Penalty, 0.0,
                totalElapsedMs,
                "Stage 2 ended without candidate (" + s2.status() + "); retained valid Stage 1 candidate"
            );
        }

        SchedulingCandidate s2Cand = s2.candidates().getFirst();
        long s2Penalty = s2Cand.score().totalPenalty();

        // Scenario 1: Stage 2 strictly better
        if (s2Penalty < s1Penalty) {
            Double pct = s1Penalty > 0 ? ((s1Penalty - s2Penalty) * 100.0) / s1Penalty : null;
            return new TwoStageResult(
                s2.status(), CandidateSource.STAGE_2, s2.stopReason(),
                s1, s2, s2Cand, s1Penalty, s2Penalty, s2Penalty, pct,
                totalElapsedMs,
                "Stage 2 improved penalty from " + s1Penalty + " to " + s2Penalty
            );
        }

        // Scenario 3 (equal) & Scenario 4 (worse): deterministically keep Stage 1!
        String reason = (s2Penalty == s1Penalty) ? "EQUAL_QUALITY_RETAINED_STAGE_1" : "STAGE_2_WORSE_RETAINED_STAGE_1";
        OutcomeStatus status = (s2.status() == OutcomeStatus.OPTIMAL) ? OutcomeStatus.OPTIMAL : s2.status();
        return new TwoStageResult(
            status, CandidateSource.STAGE_1, reason,
            s1, s2, s1Scored, s1Penalty, s2Penalty, s1Penalty, 0.0,
            totalElapsedMs,
            (s2Penalty == s1Penalty)
                ? "Stage 2 matched Stage 1 penalty (" + s1Penalty + "); deterministically retained Stage 1"
                : "Stage 2 penalty (" + s2Penalty + ") worse than Stage 1 (" + s1Penalty + "); retained Stage 1"
        );
    }

    private static long safeToNanos(Duration d) {
        try {
            return d.toNanos();
        } catch (ArithmeticException ex) {
            return Long.MAX_VALUE / 4;
        }
    }

    private static long addNanosCapped(long start, long delta) {
        long maxDelta = Long.MAX_VALUE - 1_000_000L;
        if (delta > maxDelta) return start + maxDelta;
        return start + delta;
    }

    private static double elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000.0;
    }
}
