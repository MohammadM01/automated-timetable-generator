package io.github.mohammadm01.ismtimetables.scheduler.infrastructure.ortools;

import com.google.ortools.sat.CpSolver;
import com.google.ortools.sat.CpSolverStatus;
import io.github.mohammadm01.ismtimetables.scheduler.application.SchedulingPreparationService;
import io.github.mohammadm01.ismtimetables.scheduler.application.SchedulingPreparationService.PreparedSchedulingInput;
import io.github.mohammadm01.ismtimetables.scheduler.domain.AlternativeDiversityMetrics;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CancellationToken;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CandidateDomainDiagnostic;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CanonicalTimetableFingerprint;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ExecutionDeadline;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ExecutionMode;
import io.github.mohammadm01.ismtimetables.scheduler.domain.IndependentPenaltyEvaluator;
import io.github.mohammadm01.ismtimetables.scheduler.domain.IndependentPenaltyEvaluator.PenaltyEvaluation;
import io.github.mohammadm01.ismtimetables.scheduler.domain.IndependentScheduleValidator;
import io.github.mohammadm01.ismtimetables.scheduler.domain.MultiAlternativeResult;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduleValidationResult;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduledLesson;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingOptions;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingStatus;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SoftConstraintId;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SolverNativeStatus;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SolverStatusMapper;
import io.github.mohammadm01.ismtimetables.scheduler.domain.TimetableAlternative;
import io.github.mohammadm01.ismtimetables.scheduler.domain.TimetableQualityReport;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Sequential, bounded, single-deadline orchestrator generating 1–5 genuinely distinct,
 * independently validated timetable alternatives using CP-SAT minimum-distance diversity
 * cuts with exact no-good fallback for complete search-space exhaustion.
 */
final class MultiAlternativeOrchestrator {

    private static final double DIVERSITY_RATIO = 0.08;
    private static final long MIN_ATTEMPT_NANOS = 150_000_000L; // 150 ms minimum slice to start an attempt
    private static final long MIN_STAGE2_NANOS = 120_000_000L;  // 120 ms minimum remaining to enter Stage 2
    private static final long SEED_STRIDE = 7919L;

    private MultiAlternativeOrchestrator() {
    }

    static MultiAlternativeResult execute(
            OrToolsRuntimeInitializer runtime,
            SchedulingPreparationService preparationService,
            SchedulingProblem problem,
            SchedulingOptions options,
            CancellationToken cancel
    ) {
        long totalStartNanos = System.nanoTime();
        int requested = options.requestedAlternatives();
        ExecutionDeadline deadline = ExecutionDeadline.startingNow(options.totalBudget());

        if (cancel.isCancelled()) {
            return emptyResult(SchedulingStatus.CANCELLED, requested, 0, 0, totalStartNanos,
                    "Cancelled before preparation.", true, false);
        }

        if (options.executionMode() == ExecutionMode.TWO_STAGE_FEASIBILITY_THEN_OPTIMIZE) {
            try {
                IndependentPenaltyEvaluator.computeSafeWeightedUpperBound(problem);
            } catch (IllegalArgumentException | ArithmeticException ex) {
                return emptyResult(SchedulingStatus.INVALID_INPUT, requested, 0, 0, totalStartNanos,
                        "Invalid soft weights or overflow bound: " + ex.getMessage(), false, false);
            }
        }

        // Prepare immutable snapshot ONCE and share across sequential attempts
        PreparedSchedulingInput prep = preparationService.prepare(problem, cancel);
        if (prep.cancelled() || cancel.isCancelled()) {
            return emptyResult(SchedulingStatus.CANCELLED, requested, 0, 0, totalStartNanos,
                    "Cancelled during candidate preparation.", true, false);
        }

        List<CandidateDomainDiagnostic> preIssues = new ArrayList<>(prep.diagnostics());
        preIssues.addAll(HardConstraintBuilder.validatePreSolveWorkload(prep.indexedProblem()));
        if (preIssues.stream().anyMatch(CandidateDomainDiagnostic::blocking)) {
            return emptyResult(SchedulingStatus.INVALID_INPUT, requested, 0, 0, totalStartNanos,
                    "Pre-model validation failed with " + preIssues.size() + " diagnostic(s).", false, false);
        }

        OrToolsRuntimeInitializer.InitSnapshot init = runtime.initializeOnce();
        if (!init.initialized()) {
            return emptyResult(SchedulingStatus.RUNTIME_UNAVAILABLE, requested, 0, 0, totalStartNanos,
                    init.message(), false, false);
        }

        List<AcceptedEntry> accepted = new ArrayList<>(requested);
        List<int[]> priorSelections = new ArrayList<>(requested);
        Set<String> seenHashes = new HashSet<>();
        int duplicatesRejected = 0;
        int invalidRejected = 0;
        long timeToFirstFeasibleNanos = 0L;
        int attemptCounter = 0;
        boolean exhausted = false;
        boolean cancelled = false;
        boolean timedOut = false;
        boolean relaxationUsed = false;
        SchedulingStatus lastFailureStatus = SchedulingStatus.TIMED_OUT_NO_SOLUTION;
        String incompleteReason = null;

        int maxDuplicateRetries = Math.max(4, requested * 2);
        int dupRetriesLeft = maxDuplicateRetries;

        while (accepted.size() < requested) {
            if (cancel.isCancelled()) {
                cancelled = true;
                incompleteReason = accepted.isEmpty()
                        ? "Cancelled before finding a valid timetable."
                        : "Cancelled between alternatives after finding " + accepted.size() + " valid timetable(s).";
                break;
            }
            long remainingNanos = deadline.remainingNanos();
            if (remainingNanos < MIN_ATTEMPT_NANOS) {
                timedOut = true;
                incompleteReason = accepted.isEmpty()
                        ? "Shared time budget expired before finding a valid timetable."
                        : "Shared time budget expired after finding " + accepted.size() + " of " + requested + " alternative(s).";
                break;
            }

            int remainingToFind = requested - accepted.size();
            long attemptBudgetNanos = Math.min(remainingNanos, Math.max(MIN_ATTEMPT_NANOS, remainingNanos / remainingToFind));
            long attemptStartNanos = System.nanoTime();
            long attemptSeed = options.randomSeed() + (attemptCounter * SEED_STRIDE);
            attemptCounter++;

            // Minimum-distance diversity cut for alternatives >= 2 (unless relaxed to exact no-good cut!)
            int minChanged = 0;
            if (!priorSelections.isEmpty()) {
                int refSize = priorSelections.get(0).length;
                minChanged = relaxationUsed
                        ? 1
                        : Math.max(1, (int) Math.ceil(refSize * DIVERSITY_RATIO));
            }

            // Stage 1: Feasibility (with exclusion/diversity cuts!)
            CpSatModelBuilder.BuildOutcome s1Built = CpSatModelBuilder.buildFeasibilityModel(
                    prep.indexedProblem(), prep.normalization().demands(), prep.candidateDomain(),
                    priorSelections, minChanged, cancel);
            if (s1Built.cancelled() || cancel.isCancelled()) {
                cancelled = true;
                incompleteReason = accepted.isEmpty()
                        ? "Cancelled during Stage 1 model construction."
                        : "Cancelled during alternative " + (accepted.size() + 1) + " model construction.";
                break;
            }

            double s1Seconds = Math.max(0.05, Math.min(deadline.remainingSeconds(), attemptBudgetNanos / 1_000_000_000.0));
            if (options.executionMode() == ExecutionMode.TWO_STAGE_FEASIBILITY_THEN_OPTIMIZE
                    && attemptBudgetNanos > 2 * MIN_STAGE2_NANOS) {
                s1Seconds = Math.max(0.05, s1Seconds * options.feasibilityShare());
            }

            CpSolver s1Solver = new CpSolver();
            s1Solver.getParameters().setMaxTimeInSeconds(s1Seconds);
            s1Solver.getParameters().setNumSearchWorkers(options.numSearchWorkers());
            s1Solver.getParameters().setRandomSeed((int) (attemptSeed & Integer.MAX_VALUE));

            CpSolverStatus s1RawStatus;
            try (CpSatCancellationWatcher ignored = CpSatCancellationWatcher.attach(s1Solver, cancel)) {
                s1RawStatus = s1Solver.solve(s1Built.model());
            } catch (RuntimeException ex) {
                lastFailureStatus = SchedulingStatus.INTERNAL_ERROR;
                incompleteReason = "Native solver fault during alternative " + (accepted.size() + 1)
                        + " (" + ex.getClass().getSimpleName() + ").";
                break;
            }

            if (cancel.isCancelled()) {
                cancelled = true;
                incompleteReason = accepted.isEmpty()
                        ? "Cancelled during initial solve."
                        : "Cancelled during alternative " + (accepted.size() + 1) + " solve.";
                break;
            }

            SolverNativeStatus s1Native = OrToolsSmokeRunner.mapNativeStatus(s1RawStatus);
            boolean s1HasCandidate = s1Native == SolverNativeStatus.OPTIMAL || s1Native == SolverNativeStatus.FEASIBLE;

            if (!s1HasCandidate) {
                if (s1Native == SolverNativeStatus.INFEASIBLE) {
                    if (!priorSelections.isEmpty() && minChanged > 1 && !relaxationUsed) {
                        // Diversity distance proved impossible — relax cleanly to exact no-good cut (delta=1)!
                        relaxationUsed = true;
                        continue;
                    }
                    exhausted = true;
                    lastFailureStatus = SchedulingStatus.INFEASIBLE_PROVEN;
                    incompleteReason = accepted.isEmpty()
                            ? "Problem proved infeasible (no valid timetable exists)."
                            : "Search space exhausted: only " + accepted.size() + " distinct valid timetable(s) exist.";
                    break;
                }
                if (s1Native == SolverNativeStatus.MODEL_INVALID) {
                    lastFailureStatus = SchedulingStatus.MODEL_INVALID;
                    incompleteReason = "CP-SAT reported MODEL_INVALID.";
                    break;
                }
                // UNKNOWN = timed out for this attempt slice (never claim infeasibility!)
                if (!priorSelections.isEmpty() && minChanged > 1 && !relaxationUsed && deadline.remainingNanos() > MIN_ATTEMPT_NANOS * 2) {
                    relaxationUsed = true;
                    continue;
                }
                timedOut = true;
                lastFailureStatus = SchedulingStatus.TIMED_OUT_NO_SOLUTION;
                incompleteReason = accepted.isEmpty()
                        ? "Shared time budget expired before finding a valid timetable."
                        : "Shared time budget expired after finding " + accepted.size() + " of " + requested + " alternative(s).";
                break;
            }

            // Decode Stage 1 + mandatory independent hard-constraint validation
            List<ScheduledLesson> s1Lessons = TimetableSolutionDecoder.decode(s1Solver, prep.indexedProblem(), s1Built.registry());
            int[] s1Selected = CpSatModelBuilder.extractSelectedCandidateIndices(s1Solver, s1Built.registry());
            ScheduleValidationResult s1Val = IndependentScheduleValidator.validate(problem, s1Lessons);
            if (!s1Val.valid()) {
                invalidRejected++;
                priorSelections.add(s1Selected);
                if (invalidRejected >= 3) {
                    lastFailureStatus = SchedulingStatus.INTERNAL_ERROR;
                    incompleteReason = "Rejected " + invalidRejected + " candidates failing independent validation.";
                    break;
                }
                continue;
            }

            if (timeToFirstFeasibleNanos == 0L) {
                timeToFirstFeasibleNanos = Math.max(0L, System.nanoTime() - totalStartNanos);
            }

            CanonicalTimetableFingerprint s1Fp = CanonicalTimetableFingerprint.of(s1Lessons);
            if (seenHashes.contains(s1Fp.sha256Hex())) {
                duplicatesRejected++;
                priorSelections.add(s1Selected);
                if (--dupRetriesLeft <= 0) {
                    incompleteReason = "Stopped after rejecting " + duplicatesRejected + " duplicate candidates.";
                    break;
                }
                continue;
            }

            // Default accepted candidate = Stage 1
            List<ScheduledLesson> chosenLessons = s1Lessons;
            int[] chosenSelected = s1Selected;
            ScheduleValidationResult chosenVal = s1Val;
            CanonicalTimetableFingerprint chosenFp = s1Fp;
            SchedulingStatus chosenStatus = SolverStatusMapper.map(
                    s1Native, ExecutionMode.FEASIBILITY_ONLY, true, false, false, false, false);
            boolean chosenOptimal = false;
            TimetableQualityReport chosenReport = null;

            // Optional Stage 2 Optimization (keeping ALL exclusion/diversity cuts!)
            if (options.executionMode() == ExecutionMode.TWO_STAGE_FEASIBILITY_THEN_OPTIMIZE) {
                PenaltyEvaluation s1Eval = s1Val.penaltyEvaluation();
                long s1Total = s1Eval.totalWeightedPenalty();
                long elapsedAttempt = Math.max(0L, System.nanoTime() - attemptStartNanos);
                long s2SliceNanos = Math.min(deadline.remainingNanos(), Math.max(0L, attemptBudgetNanos - elapsedAttempt));

                if (s1Eval.variableWeightedPenalty() == 0L) {
                    chosenStatus = SchedulingStatus.OPTIMAL_PROVEN;
                    chosenOptimal = true;
                    chosenReport = buildSimpleReport(s1Eval, 0L, true, "Stage 1 achieved zero variable penalty (proven optimal).");
                } else if (s2SliceNanos >= MIN_STAGE2_NANOS) {
                    // Apply fast hard-feasible local-search polish for the primary alternative (zero diversity cut interference)
                    List<ScheduledLesson> seedLessons = s1Lessons;
                    PenaltyEvaluation seedEval = s1Eval;
                    long seedTotal = s1Total;
                    boolean polished = false;
                    if (priorSelections.isEmpty()) {
                        long polishBudget = Math.min(8_000_000_000L, (long) (s2SliceNanos * 0.28));
                        TimetableLocalSearchPolisher.PolishResult pr = TimetableLocalSearchPolisher.polish(
                                problem, prep.indexedProblem(), s1Lessons, s1Eval, attemptSeed,
                                polishBudget, deadline, cancel
                        );
                        if (pr.improved()) {
                            seedLessons = pr.lessons();
                            seedEval = pr.eval();
                            seedTotal = seedEval.totalWeightedPenalty();
                            polished = true;
                        }
                        s2SliceNanos = Math.min(deadline.remainingNanos(), Math.max(0L, attemptBudgetNanos - Math.max(0L, System.nanoTime() - attemptStartNanos)));
                    }
                    if (polished && !seenHashes.contains(CanonicalTimetableFingerprint.of(seedLessons).sha256Hex())) {
                        chosenLessons = seedLessons;
                        chosenVal = IndependentScheduleValidator.validate(problem, seedLessons);
                        chosenFp = CanonicalTimetableFingerprint.of(seedLessons);
                        chosenReport = buildImprovedReport(s1Eval, seedEval, 0L, false);
                    }
                    CpSatModelBuilder.BuildOutcome s2Built = s2SliceNanos >= MIN_STAGE2_NANOS
                            ? CpSatModelBuilder.buildOptimizationModel(
                                    prep.indexedProblem(), prep.normalization().demands(), prep.candidateDomain(),
                                    seedLessons, seedTotal, priorSelections, minChanged, cancel)
                            : null;
                    if (s2Built != null && !s2Built.cancelled() && !cancel.isCancelled()) {
                        CpSolver s2Solver = new CpSolver();
                        s2Solver.getParameters().setMaxTimeInSeconds(Math.max(0.05, s2SliceNanos / 1_000_000_000.0));
                        s2Solver.getParameters().setNumSearchWorkers(options.numSearchWorkers());
                        s2Solver.getParameters().setRandomSeed((int) (attemptSeed & Integer.MAX_VALUE));
                        s2Solver.getParameters().setLinearizationLevel(2);

                        long s2Start = System.nanoTime();
                        CpSolverStatus s2Raw;
                        try (CpSatCancellationWatcher ignored = CpSatCancellationWatcher.attach(s2Solver, cancel)) {
                            s2Raw = s2Solver.solve(s2Built.model());
                        } catch (RuntimeException ex) {
                            s2Raw = CpSolverStatus.UNKNOWN;
                        }
                        long s2Nanos = Math.max(0L, System.nanoTime() - s2Start);

                        if (cancel.isCancelled()) {
                            // Preserve Stage 1 validated incumbent before stopping!
                            long dur = Math.max(0L, System.nanoTime() - attemptStartNanos);
                            seenHashes.add(chosenFp.sha256Hex());
                            priorSelections.add(chosenSelected);
                            accepted.add(new AcceptedEntry(attemptSeed, chosenFp, chosenVal,
                                    chosenVal.qualityScore(), chosenReport, dur, chosenStatus, chosenOptimal, chosenLessons));
                            cancelled = true;
                            incompleteReason = "Cancelled during Stage 2 optimization of alternative " + accepted.size()
                                    + "; validated Stage 1 incumbent preserved.";
                            break;
                        }

                        SolverNativeStatus s2Native = OrToolsSmokeRunner.mapNativeStatus(s2Raw);
                        if (s2Native == SolverNativeStatus.OPTIMAL || s2Native == SolverNativeStatus.FEASIBLE) {
                            List<ScheduledLesson> s2Lessons = TimetableSolutionDecoder.decode(
                                    s2Solver, prep.indexedProblem(), s2Built.registry());
                            ScheduleValidationResult s2Val = IndependentScheduleValidator.validate(problem, s2Lessons);
                            CanonicalTimetableFingerprint s2Fp = CanonicalTimetableFingerprint.of(s2Lessons);
                            double rawObj = s2Solver.objectiveValue();
                            long roundedObj = Math.round(rawObj);
                            boolean parityOk = s2Val.valid()
                                    && s2Val.qualityScore() != null
                                    && Double.isFinite(rawObj)
                                    && Math.abs(rawObj - roundedObj) < 1e-6
                                    && roundedObj == s2Val.qualityScore();

                            if (parityOk && !seenHashes.contains(s2Fp.sha256Hex())) {
                                long s2Total = s2Val.qualityScore();
                                if (s2Total < seedTotal) {
                                    chosenLessons = s2Lessons;
                                    chosenSelected = CpSatModelBuilder.extractSelectedCandidateIndices(s2Solver, s2Built.registry());
                                    chosenVal = s2Val;
                                    chosenFp = s2Fp;
                                    chosenOptimal = (s2Native == SolverNativeStatus.OPTIMAL);
                                    chosenStatus = SolverStatusMapper.map(
                                            s2Native, ExecutionMode.TWO_STAGE_FEASIBILITY_THEN_OPTIMIZE,
                                            true, deadline.isExpired(), false, false, false);
                                    chosenReport = buildImprovedReport(s1Eval, s2Val.penaltyEvaluation(), s2Nanos, chosenOptimal);
                                } else {
                                    chosenOptimal = (s2Native == SolverNativeStatus.OPTIMAL);
                                    chosenStatus = chosenOptimal ? SchedulingStatus.OPTIMAL_PROVEN : SchedulingStatus.FEASIBLE;
                                    if (!polished) {
                                        chosenReport = buildSimpleReport(s1Eval, s2Nanos, chosenOptimal,
                                                chosenOptimal ? "Equal tie; Stage 1 preserved and optimality proved." : "Equal tie; Stage 1 preserved.");
                                    }
                                }
                            } else if (!s2Val.valid()) {
                                invalidRejected++;
                            } else if (seenHashes.contains(s2Fp.sha256Hex())) {
                                duplicatesRejected++;
                            }
                        } else if (!polished) {
                            chosenReport = buildSimpleReport(s1Eval, s2Nanos, false,
                                    "Stage 2 did not improve within slice; Stage 1 preserved.");
                        }
                    }
                } else {
                    chosenReport = buildSimpleReport(s1Eval, 0L, false,
                            "Stage 2 skipped (insufficient slice remaining); Stage 1 preserved.");
                }
            }

            long attemptDuration = Math.max(0L, System.nanoTime() - attemptStartNanos);
            seenHashes.add(chosenFp.sha256Hex());
            priorSelections.add(chosenSelected);
            accepted.add(new AcceptedEntry(attemptSeed, chosenFp, chosenVal,
                    chosenVal.qualityScore(), chosenReport, attemptDuration, chosenStatus, chosenOptimal, chosenLessons));
        }

        // Rank alternatives deterministically: qualityScore ASC -> canonicalHash ASC -> seed ASC
        accepted.sort(Comparator
                .comparing(AcceptedEntry::qualityScore, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(e -> e.fingerprint().sha256Hex())
                .thenComparingLong(AcceptedEntry::seed));

        // Compute pairwise diversity metrics across ALL accepted alternatives
        List<TimetableAlternative> ranked = new ArrayList<>(accepted.size());
        double pairSum = 0.0;
        double pairMin = Double.MAX_VALUE;
        int pairCount = 0;

        for (int i = 0; i < accepted.size(); i++) {
            AcceptedEntry ei = accepted.get(i);
            int minChangedFromOthers = accepted.size() <= 1 ? 0 : Integer.MAX_VALUE;
            double minPct = accepted.size() <= 1 ? 0.0 : Double.MAX_VALUE;
            double sumPct = 0.0;
            int others = 0;
            for (int j = 0; j < accepted.size(); j++) {
                if (i == j) continue;
                AcceptedEntry ej = accepted.get(j);
                int changed = ei.fingerprint().changedMutablePlacementsComparedTo(ej.fingerprint());
                double pct = ei.fingerprint().diversityPercentComparedTo(ej.fingerprint());
                minChangedFromOthers = Math.min(minChangedFromOthers, changed);
                minPct = Math.min(minPct, pct);
                sumPct += pct;
                others++;
                if (j > i) {
                    pairSum += pct;
                    pairMin = Math.min(pairMin, pct);
                    pairCount++;
                }
            }
            AlternativeDiversityMetrics div = others == 0
                    ? AlternativeDiversityMetrics.single(ei.fingerprint().mutableCount())
                    : new AlternativeDiversityMetrics(
                            ei.fingerprint().mutableCount(), minChangedFromOthers, minPct, sumPct / others);

            ranked.add(new TimetableAlternative(
                    "alt-" + (i + 1),
                    i + 1,
                    ei.seed(),
                    ei.fingerprint().sha256Hex(),
                    ei.validation(),
                    ei.qualityScore(),
                    ei.qualityReport(),
                    div,
                    ei.durationNanos(),
                    ei.status(),
                    ei.optimalProven(),
                    ei.lessons()
            ));
        }

        double avgPairwise = pairCount == 0 ? 0.0 : pairSum / pairCount;
        double minPairwise = pairCount == 0 ? 0.0 : pairMin;

        SchedulingStatus overall;
        if (ranked.isEmpty()) {
            overall = cancelled ? SchedulingStatus.CANCELLED : (exhausted ? SchedulingStatus.INFEASIBLE_PROVEN : lastFailureStatus);
        } else if (cancelled) {
            overall = SchedulingStatus.CANCELLED;
        } else if (ranked.size() < requested && timedOut) {
            overall = SchedulingStatus.TIMED_OUT_WITH_INCUMBENT;
        } else {
            overall = ranked.get(0).optimalProven()
                    ? SchedulingStatus.OPTIMAL_PROVEN
                    : (options.executionMode() == ExecutionMode.FEASIBILITY_ONLY
                            ? SchedulingStatus.FEASIBLE
                            : ranked.get(0).solverStatus());
        }

        return new MultiAlternativeResult(
                overall,
                requested,
                ranked.size(),
                ranked,
                duplicatesRejected,
                invalidRejected,
                timeToFirstFeasibleNanos,
                Math.max(0L, System.nanoTime() - totalStartNanos),
                avgPairwise,
                minPairwise,
                incompleteReason,
                cancelled,
                timedOut
        );
    }

    private static TimetableQualityReport buildSimpleReport(
            PenaltyEvaluation eval,
            long s2SolveNanos,
            boolean optimalProven,
            String note
    ) {
        long t = eval.totalWeightedPenalty();
        return new TimetableQualityReport(
                t, t, 0L, t > 0L ? 0.0 : null,
                eval.variableWeightedPenalty(), eval.constantWeightedPenalty(),
                optimalProven ? t : null, optimalProven ? 0.0 : null,
                optimalProven, false, s2SolveNanos > 0L, false, true, note,
                eval.breakdown(), eval.breakdown(),
                0L, 0L, 0L, s2SolveNanos, 0, 0, 0, 0L, 0L
        );
    }

    private static TimetableQualityReport buildImprovedReport(
            PenaltyEvaluation s1Eval,
            PenaltyEvaluation s2Eval,
            long s2SolveNanos,
            boolean optimalProven
    ) {
        long s1Total = s1Eval.totalWeightedPenalty();
        long s2Total = s2Eval.totalWeightedPenalty();
        long absImp = s1Total - s2Total;
        Double pctImp = s1Total > 0L ? (absImp * 100.0) / s1Total : null;
        return new TimetableQualityReport(
                s1Total, s2Total, absImp, pctImp,
                s2Eval.variableWeightedPenalty(), s2Eval.constantWeightedPenalty(),
                optimalProven ? s2Total : null, optimalProven ? 0.0 : null,
                optimalProven, absImp > 0L, true, true, true,
                optimalProven ? "Stage 2 improved alternative and proved optimality." : "Stage 2 improved alternative within slice.",
                s1Eval.breakdown(), s2Eval.breakdown(),
                0L, 0L, 0L, s2SolveNanos, 0, 0, 0, 0L, 0L
        );
    }

    private static MultiAlternativeResult emptyResult(
            SchedulingStatus status,
            int requested,
            int dupRejected,
            int invalidRejected,
            long totalStartNanos,
            String reason,
            boolean cancelled,
            boolean timedOut
    ) {
        return new MultiAlternativeResult(
                status, requested, 0, List.of(), dupRejected, invalidRejected,
                0L, Math.max(0L, System.nanoTime() - totalStartNanos),
                0.0, 0.0, reason, cancelled, timedOut
        );
    }

    private record AcceptedEntry(
            long seed,
            CanonicalTimetableFingerprint fingerprint,
            ScheduleValidationResult validation,
            Long qualityScore,
            TimetableQualityReport qualityReport,
            long durationNanos,
            SchedulingStatus status,
            boolean optimalProven,
            List<ScheduledLesson> lessons
    ) {
    }
}
