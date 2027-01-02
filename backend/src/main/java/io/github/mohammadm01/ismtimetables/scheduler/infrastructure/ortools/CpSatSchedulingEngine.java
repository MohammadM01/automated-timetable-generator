package io.github.mohammadm01.ismtimetables.scheduler.infrastructure.ortools;

import com.google.ortools.sat.CpSolver;
import com.google.ortools.sat.CpSolverStatus;
import io.github.mohammadm01.ismtimetables.scheduler.application.SchedulingEngine;
import io.github.mohammadm01.ismtimetables.scheduler.application.SchedulingPreparationService;
import io.github.mohammadm01.ismtimetables.scheduler.application.SchedulingPreparationService.PreparedSchedulingInput;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CancellationToken;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CandidateDomainDiagnostic;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ExecutionDeadline;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ExecutionMode;
import io.github.mohammadm01.ismtimetables.scheduler.domain.IndependentPenaltyEvaluator;
import io.github.mohammadm01.ismtimetables.scheduler.domain.IndependentPenaltyEvaluator.PenaltyEvaluation;
import io.github.mohammadm01.ismtimetables.scheduler.domain.IndependentScheduleValidator;
import io.github.mohammadm01.ismtimetables.scheduler.domain.MultiAlternativeResult;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduleValidationResult;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduledLesson;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingDiagnostics;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingMetrics;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingOptions;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.SoftRuleWeights;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingResult;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingStatus;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SoftConstraintId;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SolverNativeStatus;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SolverStatusMapper;
import io.github.mohammadm01.ismtimetables.scheduler.domain.TimetableQualityReport;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Production Google OR-Tools CP-SAT scheduling engine supporting:
 * <ul>
 *   <li>{@link ExecutionMode#FEASIBILITY_ONLY} — Stage 1 hard constraints only ({@code CON-H01}, {@code H02}, {@code H04}–{@code H19}).</li>
 *   <li>{@link ExecutionMode#TWO_STAGE_FEASIBILITY_THEN_OPTIMIZE} — Stage 1 feasibility incumbent preserved immutably,
 *       followed by Stage 2 warm-started weighted soft optimization ({@code CON-S01}–{@code S07}, {@code CON-S09})
 *       under ONE shared monotonic deadline with strict independent objective parity verification.</li>
 * </ul>
 * <p>
 * Pure computation — zero Spring, JPA, HTTP, or database dependencies.
 * Every invocation owns isolated {@code CpModel} and {@code CpSolver} instances.
 */
public final class CpSatSchedulingEngine implements SchedulingEngine {

    private static final Logger log = LoggerFactory.getLogger(CpSatSchedulingEngine.class);
    private static final long MIN_STAGE2_NANOS = 100_000_000L; // 100 ms minimum remaining to enter Stage 2

    private final OrToolsRuntimeInitializer runtime;
    private final SchedulingPreparationService preparationService;

    public CpSatSchedulingEngine() {
        this(OrToolsRuntimeInitializer.shared(), new SchedulingPreparationService());
    }

    public CpSatSchedulingEngine(
            OrToolsRuntimeInitializer runtime,
            SchedulingPreparationService preparationService
    ) {
        this.runtime = Objects.requireNonNull(runtime, "runtime must not be null");
        this.preparationService = Objects.requireNonNull(preparationService, "preparationService must not be null");
    }

    @Override
    public SchedulingResult solve(
            SchedulingProblem problem,
            SchedulingOptions options,
            CancellationToken cancellationToken
    ) {
        return solveWithStage1Observer(problem, options, cancellationToken, null);
    }

    @Override
    public MultiAlternativeResult solveAlternatives(
            SchedulingProblem problem,
            SchedulingOptions options,
            CancellationToken cancellationToken
    ) {
        Objects.requireNonNull(problem, "problem must not be null");
        Objects.requireNonNull(options, "options must not be null");
        CancellationToken cancel = cancellationToken == null ? CancellationToken.none() : cancellationToken;
        return MultiAlternativeOrchestrator.execute(runtime, preparationService, problem, options, cancel);
    }

    /**
     * Executes the exact same single- or two-stage solve, optionally notifying {@code stage1Observer}
     * with the immutable Stage 1 incumbent and its independent penalty evaluation (primarily for
     * deterministic before/after quality evidence and between-stages cancellation tests).
     */
    public SchedulingResult solveWithStage1Observer(
            SchedulingProblem problem,
            SchedulingOptions options,
            CancellationToken cancellationToken,
            java.util.function.BiConsumer<List<ScheduledLesson>, PenaltyEvaluation> stage1Observer
    ) {
        long totalStartNanos = System.nanoTime();
        Objects.requireNonNull(problem, "problem must not be null");
        Objects.requireNonNull(options, "options must not be null");
        CancellationToken cancel = cancellationToken == null ? CancellationToken.none() : cancellationToken;
        ExecutionDeadline deadline = ExecutionDeadline.startingNow(options.totalBudget());

        if (cancel.isCancelled()) {
            return cancelledResult("Cancelled before preparation.", 0L, 0L, 0L, totalStartNanos,
                    new SolverModelStatistics(0, 0, 0));
        }

        // Validate soft weights & overflow bound upfront in TWO_STAGE mode (fail fast before native runtime)
        if (options.executionMode() == ExecutionMode.TWO_STAGE_FEASIBILITY_THEN_OPTIMIZE) {
            try {
                IndependentPenaltyEvaluator.computeSafeWeightedUpperBound(problem);
            } catch (IllegalArgumentException | ArithmeticException ex) {
                return new SchedulingResult(
                        SchedulingStatus.INVALID_INPUT,
                        List.of(),
                        null,
                        new SchedulingDiagnostics("Invalid soft objective weights or overflow bound: " + ex.getMessage(),
                                null, false, false, List.of()),
                        SchedulingMetrics.empty()
                );
            }
        }

        // 1. Preparation (indexing, demand normalization, sparse candidates, static domain validation)
        PreparedSchedulingInput prep = preparationService.prepare(problem, cancel);
        long prepNanos = prep.preparationNanos();
        if (prep.cancelled() || cancel.isCancelled()) {
            return cancelledResult("Cancelled during candidate preparation.", prepNanos, 0L, 0L, totalStartNanos,
                    new SolverModelStatistics(0, 0, 0));
        }

        List<CandidateDomainDiagnostic> preIssues = new ArrayList<>(prep.diagnostics());
        preIssues.addAll(HardConstraintBuilder.validatePreSolveWorkload(prep.indexedProblem()));
        if (preIssues.stream().anyMatch(CandidateDomainDiagnostic::blocking)) {
            return new SchedulingResult(
                    SchedulingStatus.INVALID_INPUT,
                    List.of(),
                    null,
                    new SchedulingDiagnostics(
                            "Pre-model validation failed with " + preIssues.size() + " diagnostic(s).",
                            null, false, false, preIssues),
                    new SchedulingMetrics(prepNanos, 0L, 0L, 0L,
                            Math.max(0L, System.nanoTime() - totalStartNanos), 0, 0, 0, 0L, 0L, 0.0, 0L)
            );
        }

        // 2. Native runtime initialization (thread-safe, once per process)
        OrToolsRuntimeInitializer.InitSnapshot init = runtime.initializeOnce();
        if (!init.initialized()) {
            return new SchedulingResult(
                    SchedulingStatus.RUNTIME_UNAVAILABLE,
                    List.of(),
                    null,
                    new SchedulingDiagnostics(init.message(), SolverNativeStatus.UNKNOWN, false, false, List.of()),
                    new SchedulingMetrics(prepNanos, 0L, 0L, 0L,
                            Math.max(0L, System.nanoTime() - totalStartNanos), 0, 0, 0, 0L, 0L, 0.0, 0L)
            );
        }

        if (deadline.isExpired()) {
            return new SchedulingResult(
                    SchedulingStatus.TIMED_OUT_NO_SOLUTION,
                    List.of(),
                    null,
                    new SchedulingDiagnostics("Execution deadline expired before model construction.",
                            SolverNativeStatus.UNKNOWN, true, false, List.of()),
                    new SchedulingMetrics(prepNanos, 0L, 0L, 0L,
                            Math.max(0L, System.nanoTime() - totalStartNanos), 0, 0, 0, 0L, 0L, 0.0, 0L)
            );
        }

        // 3. Stage 1 — CP-SAT feasibility model construction (zero soft objective!)
        long heapBefore = usedJvmHeapBytes();
        long s1BuildStart = System.nanoTime();
        CpSatModelBuilder.BuildOutcome s1Built = CpSatModelBuilder.buildFeasibilityModel(
                prep.indexedProblem(), prep.normalization().demands(), prep.candidateDomain(), cancel);
        long s1BuildNanos = Math.max(0L, System.nanoTime() - s1BuildStart);
        SolverModelStatistics s1Stats = s1Built.statistics();
        if (s1Built.cancelled() || cancel.isCancelled()) {
            return cancelledResult("Cancelled during Stage 1 CP-SAT model construction.", prepNanos, s1BuildNanos, 0L,
                    totalStartNanos, s1Stats);
        }

        // 4. Stage 1 native solve (strictly bounded by shared deadline; never fails early if budget remains)
        CpSolver s1Solver = new CpSolver();
        s1Solver.getParameters().setMaxTimeInSeconds(Math.max(0.05, deadline.remainingSeconds()));
        s1Solver.getParameters().setNumSearchWorkers(options.numSearchWorkers());
        s1Solver.getParameters().setRandomSeed((int) (options.randomSeed() & Integer.MAX_VALUE));

        long s1SolveStart = System.nanoTime();
        CpSolverStatus s1RawStatus;
        try (CpSatCancellationWatcher ignored = CpSatCancellationWatcher.attach(s1Solver, cancel)) {
            s1RawStatus = s1Solver.solve(s1Built.model());
        } catch (RuntimeException ex) {
            long s1SolveNanos = Math.max(0L, System.nanoTime() - s1SolveStart);
            return new SchedulingResult(
                    SchedulingStatus.INTERNAL_ERROR,
                    List.of(),
                    null,
                    new SchedulingDiagnostics("Stage 1 native solver fault (" + ex.getClass().getSimpleName() + ").",
                            SolverNativeStatus.UNKNOWN, deadline.isExpired(), cancel.isCancelled(), List.of()),
                    new SchedulingMetrics(prepNanos, s1BuildNanos, s1SolveNanos, 0L,
                            Math.max(0L, System.nanoTime() - totalStartNanos),
                            s1Stats.decisionVariables(), s1Stats.auxiliaryVariables(), s1Stats.totalConstraints(),
                            0L, 0L, 0.0, Math.max(0L, usedJvmHeapBytes() - heapBefore))
            );
        }
        long s1SolveNanos = Math.max(0L, System.nanoTime() - s1SolveStart);

        SolverNativeStatus s1Native = OrToolsSmokeRunner.mapNativeStatus(s1RawStatus);
        boolean s1HasCandidate = s1Native == SolverNativeStatus.OPTIMAL || s1Native == SolverNativeStatus.FEASIBLE;
        SchedulingStatus s1Mapped = SolverStatusMapper.map(
                s1Native,
                ExecutionMode.FEASIBILITY_ONLY,
                s1HasCandidate,
                deadline.isExpired(),
                cancel.isCancelled(),
                false,
                false
        );

        // Decode Stage 1 immutably when valid & not cancelled
        List<ScheduledLesson> s1Lessons = List.of();
        long s1DecodeNanos = 0L;
        if (s1HasCandidate && s1Mapped != SchedulingStatus.CANCELLED) {
            long dStart = System.nanoTime();
            s1Lessons = TimetableSolutionDecoder.decode(s1Solver, prep.indexedProblem(), s1Built.registry());
            s1DecodeNanos = Math.max(0L, System.nanoTime() - dStart);
        }

        // Exit immediately for FEASIBILITY_ONLY, cancelled, infeasible, timeout without candidate, or fault
        if (options.executionMode() == ExecutionMode.FEASIBILITY_ONLY
                || !s1HasCandidate
                || s1Mapped == SchedulingStatus.CANCELLED) {
            if (s1HasCandidate && s1Mapped != SchedulingStatus.CANCELLED) {
                ScheduleValidationResult s1Val = IndependentScheduleValidator.validate(problem, s1Lessons);
                if (!s1Val.valid()) {
                    return invalidOutputResult(s1Val, s1Native, deadline.isExpired(), preIssues,
                            prepNanos, s1BuildNanos, s1SolveNanos, s1DecodeNanos, totalStartNanos, s1Stats,
                            s1Solver, null, heapBefore);
                }
            }
            long totalNanos = Math.max(0L, System.nanoTime() - totalStartNanos);
            SchedulingMetrics metrics = new SchedulingMetrics(
                    prepNanos, s1BuildNanos, s1SolveNanos, s1DecodeNanos, totalNanos,
                    s1Stats.decisionVariables(), s1Stats.auxiliaryVariables(), s1Stats.totalConstraints(),
                    s1Solver.numBranches(), s1Solver.numConflicts(), s1Solver.response().getDeterministicTime(),
                    Math.max(0L, usedJvmHeapBytes() - heapBefore)
            );
            SchedulingDiagnostics diagnostics = new SchedulingDiagnostics(
                    "Feasibility-only CP-SAT solve finished with status " + s1Mapped + " (native=" + s1Native + ").",
                    s1Native, deadline.isExpired(), cancel.isCancelled(), preIssues
            );
            return new SchedulingResult(s1Mapped, s1Lessons, null, diagnostics, metrics, null);
        }

        // =========================================================================
        // STAGE 2 — Weighted Soft Objective Optimization (shared monotonic deadline)
        // =========================================================================
        ScheduleValidationResult s1Val = IndependentScheduleValidator.validate(problem, s1Lessons);
        if (!s1Val.valid()) {
            return invalidOutputResult(s1Val, s1Native, deadline.isExpired(), preIssues,
                    prepNanos, s1BuildNanos, s1SolveNanos, s1DecodeNanos, totalStartNanos, s1Stats,
                    s1Solver, null, heapBefore);
        }
        PenaltyEvaluation s1Eval = s1Val.penaltyEvaluation();
        long s1Total = s1Eval.totalWeightedPenalty();
        if (stage1Observer != null) {
            stage1Observer.accept(s1Lessons, s1Eval);
        }

        // Check cancellation BETWEEN stages
        if (cancel.isCancelled()) {
            return cancelledResult("Cancelled between Stage 1 and Stage 2.", prepNanos, s1BuildNanos, s1SolveNanos,
                    totalStartNanos, s1Stats);
        }

        // Skip Stage 2 early when all variable weights are zero or Stage 1 already reached proven lower bound (variable == 0)
        boolean allWeightsZero = allSoftWeightsZero(problem.softWeights());
        if (allWeightsZero || s1Eval.variableWeightedPenalty() == 0L) {
            String note = allWeightsZero
                    ? "Stage 2 skipped: all active soft weights are zero."
                    : "Stage 2 skipped: Stage 1 already achieved zero variable penalty (proven lower bound).";
            TimetableQualityReport qr = new TimetableQualityReport(
                    s1Total, s1Total, 0L, null,
                    s1Eval.variableWeightedPenalty(), s1Eval.constantWeightedPenalty(),
                    s1Total, 0.0, true, false, false, false, true, note,
                    s1Eval.breakdown(), s1Eval.breakdown(),
                    s1BuildNanos, s1SolveNanos, 0L, 0L,
                    s1Stats.decisionVariables(), 0, 0, 0L, 0L
            );
            long totalNanos = Math.max(0L, System.nanoTime() - totalStartNanos);
            return new SchedulingResult(
                    SchedulingStatus.OPTIMAL_PROVEN,
                    s1Lessons,
                    s1Total,
                    new SchedulingDiagnostics(note, s1Native, deadline.isExpired(), false, preIssues),
                    new SchedulingMetrics(prepNanos, s1BuildNanos, s1SolveNanos, s1DecodeNanos, totalNanos,
                            s1Stats.decisionVariables(), s1Stats.auxiliaryVariables(), s1Stats.totalConstraints(),
                            s1Solver.numBranches(), s1Solver.numConflicts(), s1Solver.response().getDeterministicTime(),
                            Math.max(0L, usedJvmHeapBytes() - heapBefore)),
                    qr
            );
        }

        // Skip Stage 2 safely if remaining budget is insufficient (< 100 ms)
        if (deadline.remainingNanos() < MIN_STAGE2_NANOS) {
            String note = "Stage 2 skipped: shared deadline exhausted after Stage 1; Stage 1 incumbent preserved.";
            TimetableQualityReport qr = new TimetableQualityReport(
                    s1Total, s1Total, 0L, 0.0,
                    s1Eval.variableWeightedPenalty(), s1Eval.constantWeightedPenalty(),
                    null, null, false, false, false, false, true, note,
                    s1Eval.breakdown(), s1Eval.breakdown(),
                    s1BuildNanos, s1SolveNanos, 0L, 0L,
                    s1Stats.decisionVariables(), 0, 0, 0L, 0L
            );
            long totalNanos = Math.max(0L, System.nanoTime() - totalStartNanos);
            return new SchedulingResult(
                    SchedulingStatus.TIMED_OUT_WITH_INCUMBENT,
                    s1Lessons,
                    s1Total,
                    new SchedulingDiagnostics(note, s1Native, true, false, preIssues),
                    new SchedulingMetrics(prepNanos, s1BuildNanos, s1SolveNanos, s1DecodeNanos, totalNanos,
                            s1Stats.decisionVariables(), s1Stats.auxiliaryVariables(), s1Stats.totalConstraints(),
                            s1Solver.numBranches(), s1Solver.numConflicts(), s1Solver.response().getDeterministicTime(),
                            Math.max(0L, usedJvmHeapBytes() - heapBefore)),
                    qr
            );
        }

        // Fast deterministic hard-feasible local-search warm-start polish (strictly bounded, zero deps,
        // independently validated before feeding into CP-SAT Stage 2).
        long polishBudgetNanos = Math.min(8_000_000_000L, (long) (deadline.remainingNanos() * 0.28));
        TimetableLocalSearchPolisher.PolishResult polish = TimetableLocalSearchPolisher.polish(
                problem, prep.indexedProblem(), s1Lessons, s1Eval, options.randomSeed(),
                polishBudgetNanos, deadline, cancel
        );
        List<ScheduledLesson> seedLessons = polish.lessons();
        PenaltyEvaluation seedEval = polish.eval();
        long seedTotal = seedEval.totalWeightedPenalty();
        if (polish.improved()) {
            log.info("Stage 2 local-search polish improved penalty {} -> {} (gaps {} -> {}) in {} ms ({} iters).",
                    s1Total, seedTotal,
                    s1Eval.rawPenaltyOf(SoftConstraintId.CON_S02),
                    seedEval.rawPenaltyOf(SoftConstraintId.CON_S02),
                    polish.elapsedNanos() / 1_000_000L, polish.iterations());
        }

        if (cancel.isCancelled()) {
            return cancelledResult("Cancelled during Stage 2 local-search polish.",
                    prepNanos, s1BuildNanos, s1SolveNanos + polish.elapsedNanos(), totalStartNanos, s1Stats);
        }

        // Build fresh Stage 2 model with exact weighted soft objective + warm-start hints + tight upper bound
        long s2BuildStart = System.nanoTime();
        CpSatModelBuilder.BuildOutcome s2Built = CpSatModelBuilder.buildOptimizationModel(
                prep.indexedProblem(), prep.normalization().demands(), prep.candidateDomain(),
                seedLessons, seedTotal, cancel);
        long s2BuildNanos = Math.max(0L, System.nanoTime() - s2BuildStart);
        SolverModelStatistics s2Stats = s2Built.statistics();
        if (s2Built.cancelled() || cancel.isCancelled()) {
            return cancelledResult("Cancelled during Stage 2 optimization model construction.",
                    prepNanos, s1BuildNanos + s2BuildNanos, s1SolveNanos, totalStartNanos, s2Stats);
        }

        if (deadline.remainingNanos() < 10_000_000L) {
            String note = "Stage 2 solve skipped: deadline exhausted during optimization model build; Stage 1 incumbent preserved.";
            TimetableQualityReport qr = new TimetableQualityReport(
                    s1Total, s1Total, 0L, 0.0,
                    s1Eval.variableWeightedPenalty(), s1Eval.constantWeightedPenalty(),
                    null, null, false, false, false, false, true, note,
                    s1Eval.breakdown(), s1Eval.breakdown(),
                    s1BuildNanos, s1SolveNanos, s2BuildNanos, 0L,
                    s1Stats.decisionVariables(), s2Stats.auxiliaryVariables(), s2Stats.totalConstraints(), 0L, 0L
            );
            long totalNanos = Math.max(0L, System.nanoTime() - totalStartNanos);
            return new SchedulingResult(
                    SchedulingStatus.TIMED_OUT_WITH_INCUMBENT,
                    s1Lessons,
                    s1Total,
                    new SchedulingDiagnostics(note, s1Native, true, false, preIssues),
                    new SchedulingMetrics(prepNanos, s1BuildNanos + s2BuildNanos, s1SolveNanos, s1DecodeNanos, totalNanos,
                            s2Stats.decisionVariables(), s2Stats.auxiliaryVariables(), s2Stats.totalConstraints(),
                            s1Solver.numBranches(), s1Solver.numConflicts(), s1Solver.response().getDeterministicTime(),
                            Math.max(0L, usedJvmHeapBytes() - heapBefore)),
                    qr
            );
        }

        CpSolver s2Solver = new CpSolver();
        s2Solver.getParameters().setMaxTimeInSeconds(Math.max(0.05, deadline.remainingSeconds()));
        s2Solver.getParameters().setNumSearchWorkers(options.numSearchWorkers());
        s2Solver.getParameters().setRandomSeed((int) (options.randomSeed() & Integer.MAX_VALUE));
        s2Solver.getParameters().setLinearizationLevel(2);

        long s2SolveStart = System.nanoTime();
        CpSolverStatus s2RawStatus;
        try (CpSatCancellationWatcher ignored = CpSatCancellationWatcher.attach(s2Solver, cancel)) {
            s2RawStatus = s2Solver.solve(s2Built.model());
        } catch (RuntimeException ex) {
            long s2SolveNanos = Math.max(0L, System.nanoTime() - s2SolveStart);
            log.warn("Stage 2 native solver exception: {}: {}", ex.getClass().getSimpleName(), ex.getMessage());
            String note = "Stage 2 native fault (" + ex.getClass().getSimpleName() + "); Stage 1 incumbent preserved.";
            TimetableQualityReport qr = fallbackReport(s1Eval, note, false, s1BuildNanos, s1SolveNanos,
                    s2BuildNanos, s2SolveNanos, s1Stats.decisionVariables(), s2Stats, 0L, 0L);
            return new SchedulingResult(
                    SchedulingStatus.INTERNAL_ERROR,
                    s1Lessons,
                    s1Total,
                    new SchedulingDiagnostics(note, SolverNativeStatus.UNKNOWN, deadline.isExpired(), cancel.isCancelled(), preIssues),
                    combinedMetrics(prepNanos, s1BuildNanos + s2BuildNanos, s1SolveNanos + s2SolveNanos, s1DecodeNanos,
                            totalStartNanos, s2Stats, s1Solver, null, heapBefore),
                    qr
            );
        }
        long s2SolveNanos = Math.max(0L, System.nanoTime() - s2SolveStart);

        // Explicit user cancellation MUST return CANCELLED (never disguised as success!)
        if (cancel.isCancelled()) {
            return cancelledResult("Cancelled during Stage 2 quality optimization.",
                    prepNanos, s1BuildNanos + s2BuildNanos, s1SolveNanos + s2SolveNanos, totalStartNanos, s2Stats);
        }

        SolverNativeStatus s2Native = OrToolsSmokeRunner.mapNativeStatus(s2RawStatus);
        boolean s2HasCandidate = s2Native == SolverNativeStatus.OPTIMAL || s2Native == SolverNativeStatus.FEASIBLE;
        long s2Branches = s2Solver.numBranches();
        long s2Conflicts = s2Solver.numConflicts();

        if (!s2HasCandidate) {
            if (s2Native == SolverNativeStatus.UNKNOWN) {
                String note = polish.improved()
                        ? "Stage 2 local-search polish improved penalty (" + s1Total + " -> " + seedTotal
                                + "); CP-SAT timed out before finding a further improvement."
                        : "Stage 2 timed out without finding an improved candidate; Stage 1 incumbent preserved.";
                TimetableQualityReport qr = new TimetableQualityReport(
                        s1Total, seedTotal, s1Total - seedTotal,
                        s1Total > 0L ? ((s1Total - seedTotal) * 100.0) / s1Total : null,
                        seedEval.variableWeightedPenalty(), seedEval.constantWeightedPenalty(),
                        null, null, false, polish.improved(), true, polish.improved(), true, note,
                        s1Eval.breakdown(), seedEval.breakdown(),
                        s1BuildNanos, s1SolveNanos, s2BuildNanos, s2SolveNanos + polish.elapsedNanos(),
                        s1Stats.decisionVariables(), s2Stats.auxiliaryVariables(), s2Stats.totalConstraints(),
                        s2Branches, s2Conflicts
                );
                return new SchedulingResult(
                        SchedulingStatus.TIMED_OUT_WITH_INCUMBENT,
                        seedLessons,
                        seedTotal,
                        new SchedulingDiagnostics(note, s2Native, deadline.isExpired(), false, preIssues),
                        combinedMetrics(prepNanos, s1BuildNanos + s2BuildNanos,
                                s1SolveNanos + polish.elapsedNanos() + s2SolveNanos,
                                s1DecodeNanos, totalStartNanos, s2Stats, s1Solver, s2Solver, heapBefore),
                        qr
                );
            }
            // MODEL_INVALID or unexpected INFEASIBLE after Stage 1 succeeded!
            log.warn("Stage 2 returned unexpected native status={} (deadlineExpired={}, s1Total={}, remainingSec={})",
                    s2Native, deadline.isExpired(), s1Total, String.format("%.3f", deadline.remainingSeconds()));
            List<CandidateDomainDiagnostic> errIssues = new ArrayList<>(preIssues);
            String errCode = s2Native == SolverNativeStatus.INFEASIBLE
                    ? "STAGE_2_INCONSISTENT_INFEASIBLE"
                    : "STAGE_2_MODEL_INVALID";
            errIssues.add(new CandidateDomainDiagnostic(errCode, "OBJECTIVE", null, null, null, null,
                    List.of(), true, "Stage 2 returned " + s2Native + " despite valid Stage 1 incumbent."));
            SchedulingStatus errStatus = s2Native == SolverNativeStatus.MODEL_INVALID
                    ? SchedulingStatus.MODEL_INVALID
                    : SchedulingStatus.INTERNAL_ERROR;
            String note = "Stage 2 returned unexpected " + s2Native + "; Stage 1 incumbent preserved safely.";
            TimetableQualityReport qr = fallbackReport(s1Eval, note, false, s1BuildNanos, s1SolveNanos,
                    s2BuildNanos, s2SolveNanos, s1Stats.decisionVariables(), s2Stats, s2Branches, s2Conflicts);
            return new SchedulingResult(
                    errStatus,
                    s1Lessons,
                    s1Total,
                    new SchedulingDiagnostics(note, s2Native, deadline.isExpired(), false, errIssues),
                    combinedMetrics(prepNanos, s1BuildNanos + s2BuildNanos, s1SolveNanos + s2SolveNanos,
                            s1DecodeNanos, totalStartNanos, s2Stats, s1Solver, s2Solver, heapBefore),
                    qr
            );
        }

        // Decode Stage 2 and run strict independent hard-constraint + objective parity verification!
        long s2DecStart = System.nanoTime();
        List<ScheduledLesson> s2Lessons = TimetableSolutionDecoder.decode(s2Solver, prep.indexedProblem(), s2Built.registry());
        long s2DecodeNanos = Math.max(0L, System.nanoTime() - s2DecStart);
        ScheduleValidationResult s2Val = IndependentScheduleValidator.validate(problem, s2Lessons);
        if (!s2Val.valid()) {
            List<CandidateDomainDiagnostic> vIssues = new ArrayList<>(preIssues);
            vIssues.add(new CandidateDomainDiagnostic(
                    "STAGE_2_HARD_VALIDATION_FAILED", "VALIDATOR", null, null, null, null, List.of(), true,
                    "Stage 2 produced " + s2Val.hardViolationCount() + " hard constraint violation(s); rejected."));
            String note = "Stage 2 failed independent hard validation (" + s2Val.hardViolationCount()
                    + " violation(s)); Stage 1 validated incumbent preserved.";
            TimetableQualityReport qr = fallbackReport(s1Eval, note, false, s1BuildNanos, s1SolveNanos,
                    s2BuildNanos, s2SolveNanos, s1Stats.decisionVariables(), s2Stats, s2Branches, s2Conflicts);
            return new SchedulingResult(
                    SchedulingStatus.INTERNAL_ERROR,
                    s1Lessons,
                    s1Total,
                    new SchedulingDiagnostics(note, s2Native, deadline.isExpired(), false, vIssues),
                    combinedMetrics(prepNanos, s1BuildNanos + s2BuildNanos, s1SolveNanos + s2SolveNanos,
                            s1DecodeNanos + s2DecodeNanos, totalStartNanos, s2Stats, s1Solver, s2Solver, heapBefore),
                    qr
            );
        }
        PenaltyEvaluation s2Eval = s2Val.penaltyEvaluation();
        long s2Total = s2Eval.totalWeightedPenalty();

        double rawSolverObj = s2Solver.objectiveValue();
        long roundedSolverObj = Math.round(rawSolverObj);
        boolean exactDoubleInt = Double.isFinite(rawSolverObj)
                && Math.abs(rawSolverObj - roundedSolverObj) < 1e-6
                && roundedSolverObj >= 0L
                && roundedSolverObj <= IndependentPenaltyEvaluator.MAX_EXACT_DOUBLE_INTEGER;
        long exprEval = s2Built.objectiveInfo() != null && s2Built.objectiveInfo().objectiveExpr() != null
                ? s2Solver.value(s2Built.objectiveInfo().objectiveExpr())
                : roundedSolverObj;
        // Require strict equality between the CP-SAT objective expression evaluated on the returned
        // assignment and IndependentPenaltyEvaluator. For OPTIMAL proofs, also require the response
        // scalar to match; for early-stopped multi-worker FEASIBLE incumbents, OR-Tools 9.15 can
        // report a slightly stale objectiveValue() summary (e.g., 9158.0 vs expr=9153 == independent=9153).
        boolean exactExprParity = exprEval == s2Total;
        boolean responseScalarMatched = exactDoubleInt && roundedSolverObj == s2Total;
        boolean parityMatched = exactExprParity && (s2Native != SolverNativeStatus.OPTIMAL || responseScalarMatched);

        if (parityMatched && !responseScalarMatched) {
            log.info("Stage 2 multi-worker FEASIBLE response objective summary ({}) trailed exact objective expression ({}) == independent ({}); accepting verified incumbent.",
                    rawSolverObj, exprEval, s2Total);
        }

        if (!parityMatched) {
            log.warn("Stage 2 objective parity mismatch: rawSolverObj={} solverValueOfExpr={} independent={} s2Native={}",
                    rawSolverObj, exprEval, s2Total, s2Native);
            List<CandidateDomainDiagnostic> mismatchIssues = new ArrayList<>(preIssues);
            mismatchIssues.add(new CandidateDomainDiagnostic(
                    "OBJECTIVE_PARITY_MISMATCH", "OBJECTIVE", null, null, null, null, List.of(), true,
                    "CP-SAT objective (" + rawSolverObj + ") != independent penalty (" + s2Total + ")."));
            String note = "OBJECTIVE_PARITY_MISMATCH detected (solver=" + rawSolverObj + ", independent=" + s2Total
                    + "); Stage 2 rejected and Stage 1 incumbent preserved.";
            TimetableQualityReport qr = fallbackReport(s1Eval, note, false, s1BuildNanos, s1SolveNanos,
                    s2BuildNanos, s2SolveNanos, s1Stats.decisionVariables(), s2Stats, s2Branches, s2Conflicts);
            return new SchedulingResult(
                    SchedulingStatus.INTERNAL_ERROR,
                    s1Lessons,
                    s1Total,
                    new SchedulingDiagnostics(note, s2Native, deadline.isExpired(), false, mismatchIssues),
                    combinedMetrics(prepNanos, s1BuildNanos + s2BuildNanos, s1SolveNanos + s2SolveNanos,
                            s1DecodeNanos + s2DecodeNanos, totalStartNanos, s2Stats, s1Solver, s2Solver, heapBefore),
                    qr
            );
        }

        // Apply strict candidate acceptance & deterministic tie policy:
        // - Strictly better (< s1Total): accept Stage 2.
        // - Equal (== s1Total): deterministic tie policy -> keep Stage 1 (already verified incumbent, avoids churn).
        // - Worse (> s1Total): reject Stage 2, preserve Stage 1.
        boolean s2Accepted;
        boolean improved;
        List<ScheduledLesson> finalLessons;
        PenaltyEvaluation finalEval;
        String tieNote;
        if (s2Total < seedTotal) {
            s2Accepted = true;
            improved = true;
            finalLessons = s2Lessons;
            finalEval = s2Eval;
            tieNote = s2Native == SolverNativeStatus.OPTIMAL
                    ? "Stage 2 improved solution and proved global optimality."
                    : "Stage 2 improved solution within time budget (optimality not proven).";
        } else if (polish.improved()) {
            s2Accepted = true;
            improved = true;
            finalLessons = seedLessons;
            finalEval = seedEval;
            tieNote = s2Native == SolverNativeStatus.OPTIMAL
                    ? "Stage 2 local-search polish reached proven global optimum (" + s1Total + " -> " + seedTotal + ")."
                    : "Stage 2 local-search polish improved penalty (" + s1Total + " -> " + seedTotal + "); CP-SAT matched bound.";
        } else if (s2Total == s1Total) {
            s2Accepted = false;
            improved = false;
            finalLessons = s1Lessons;
            finalEval = s1Eval;
            tieNote = s2Native == SolverNativeStatus.OPTIMAL
                    ? "Equal penalty tie: Stage 1 preserved deterministically; Stage 2 proved optimality."
                    : "Equal penalty tie: Stage 1 preserved deterministically (optimality not proven).";
        } else {
            s2Accepted = false;
            improved = false;
            finalLessons = s1Lessons;
            finalEval = s1Eval;
            tieNote = "Stage 2 penalty (" + s2Total + ") worse than Stage 1 (" + s1Total + "); Stage 1 preserved.";
        }

        long finalTotal = finalEval.totalWeightedPenalty();
        long absImp = s1Total - finalTotal;
        Double pctImp = s1Total > 0L ? (absImp * 100.0) / s1Total : null;

        boolean optimalProven = (s2Native == SolverNativeStatus.OPTIMAL);
        Long bestBound = computeSafeBestBound(s2Solver.bestObjectiveBound(), finalTotal, optimalProven);
        Double optGap = (bestBound != null && finalTotal > 0L)
                ? Math.max(0.0, (finalTotal - bestBound) / (double) finalTotal)
                : (optimalProven ? 0.0 : null);

        SchedulingStatus finalStatus = SolverStatusMapper.map(
                s2Native,
                ExecutionMode.TWO_STAGE_FEASIBILITY_THEN_OPTIMIZE,
                true,
                deadline.isExpired(),
                false,
                false,
                false
        );

        TimetableQualityReport qr = new TimetableQualityReport(
                s1Total, finalTotal, absImp, pctImp,
                finalEval.variableWeightedPenalty(), finalEval.constantWeightedPenalty(),
                bestBound, optGap, optimalProven, improved, true, s2Accepted, true, tieNote,
                s1Eval.breakdown(), finalEval.breakdown(),
                s1BuildNanos, s1SolveNanos, s2BuildNanos, s2SolveNanos,
                s1Stats.decisionVariables(), s2Stats.auxiliaryVariables(), s2Stats.totalConstraints(),
                s2Branches, s2Conflicts
        );
        SchedulingDiagnostics diagnostics = new SchedulingDiagnostics(
                "Two-stage solve finished with status " + finalStatus + " (native=" + s2Native
                        + ", s1=" + s1Total + ", final=" + finalTotal + "). " + tieNote,
                s2Native, deadline.isExpired(), false, preIssues
        );
        return new SchedulingResult(
                finalStatus,
                finalLessons,
                finalTotal,
                diagnostics,
                combinedMetrics(prepNanos, s1BuildNanos + s2BuildNanos, s1SolveNanos + s2SolveNanos,
                        s1DecodeNanos + s2DecodeNanos, totalStartNanos, s2Stats, s1Solver, s2Solver, heapBefore),
                qr
        );
    }

    private static boolean allSoftWeightsZero(SoftRuleWeights w) {
        for (SoftConstraintId id : SoftConstraintId.values()) {
            if (id.weightFrom(w) > 0) return false;
        }
        return true;
    }

    private static Long computeSafeBestBound(double rawBound, long finalTotal, boolean optimalProven) {
        if (optimalProven) return finalTotal;
        if (!Double.isFinite(rawBound) || rawBound < 0.0) return null;
        long ceilBound = (long) Math.ceil(rawBound - 1e-6);
        return Math.max(0L, Math.min(finalTotal, ceilBound));
    }

    private static TimetableQualityReport fallbackReport(
            PenaltyEvaluation s1Eval,
            String note,
            boolean parityOk,
            long s1BuildNanos,
            long s1SolveNanos,
            long s2BuildNanos,
            long s2SolveNanos,
            int s1DecVars,
            SolverModelStatistics s2Stats,
            long s2Branches,
            long s2Conflicts
    ) {
        long s1Total = s1Eval.totalWeightedPenalty();
        return new TimetableQualityReport(
                s1Total, s1Total, 0L, s1Total > 0L ? 0.0 : null,
                s1Eval.variableWeightedPenalty(), s1Eval.constantWeightedPenalty(),
                null, null, false, false, true, false, parityOk, note,
                s1Eval.breakdown(), s1Eval.breakdown(),
                s1BuildNanos, s1SolveNanos, s2BuildNanos, s2SolveNanos,
                s1DecVars, s2Stats.auxiliaryVariables(), s2Stats.totalConstraints(),
                s2Branches, s2Conflicts
        );
    }

    private static SchedulingMetrics combinedMetrics(
            long prepNanos,
            long buildNanos,
            long solveNanos,
            long decodeNanos,
            long totalStartNanos,
            SolverModelStatistics modelStats,
            CpSolver s1Solver,
            CpSolver s2Solver,
            long heapBefore
    ) {
        long branches = s1Solver.numBranches() + (s2Solver != null ? s2Solver.numBranches() : 0L);
        long conflicts = s1Solver.numConflicts() + (s2Solver != null ? s2Solver.numConflicts() : 0L);
        double detTime = s1Solver.response().getDeterministicTime()
                + (s2Solver != null ? s2Solver.response().getDeterministicTime() : 0.0);
        return new SchedulingMetrics(
                prepNanos, buildNanos, solveNanos, decodeNanos,
                Math.max(0L, System.nanoTime() - totalStartNanos),
                modelStats.decisionVariables(), modelStats.auxiliaryVariables(), modelStats.totalConstraints(),
                branches, conflicts, detTime,
                Math.max(0L, usedJvmHeapBytes() - heapBefore)
        );
    }

    private static SchedulingResult cancelledResult(
            String summary,
            long prepNanos,
            long buildNanos,
            long solveNanos,
            long totalStartNanos,
            SolverModelStatistics stats
    ) {
        return new SchedulingResult(
                SchedulingStatus.CANCELLED,
                List.of(),
                null,
                new SchedulingDiagnostics(summary, SolverNativeStatus.UNKNOWN, false, true, List.of()),
                new SchedulingMetrics(prepNanos, buildNanos, solveNanos, 0L,
                        Math.max(0L, System.nanoTime() - totalStartNanos),
                        stats.decisionVariables(), stats.auxiliaryVariables(), stats.totalConstraints(),
                        0L, 0L, 0.0, 0L),
                null
        );
    }

    private static SchedulingResult invalidOutputResult(
            ScheduleValidationResult val,
            SolverNativeStatus nativeStatus,
            boolean timedOut,
            List<CandidateDomainDiagnostic> preIssues,
            long prepNanos,
            long buildNanos,
            long solveNanos,
            long decodeNanos,
            long totalStartNanos,
            SolverModelStatistics stats,
            CpSolver s1Solver,
            CpSolver s2Solver,
            long heapBefore
    ) {
        List<CandidateDomainDiagnostic> issues = new ArrayList<>(preIssues);
        issues.add(new CandidateDomainDiagnostic(
                "INDEPENDENT_VALIDATION_FAILED", "VALIDATOR", null, null, null, null, List.of(), true,
                "Generated timetable failed independent validation with " + val.hardViolationCount() + " hard violation(s)."));
        return new SchedulingResult(
                SchedulingStatus.INTERNAL_ERROR,
                List.of(),
                null,
                new SchedulingDiagnostics("Independent validation rejected candidate (" + val.hardViolationCount()
                        + " hard violation(s)).", nativeStatus, timedOut, false, issues),
                combinedMetrics(prepNanos, buildNanos, solveNanos, decodeNanos,
                        totalStartNanos, stats, s1Solver, s2Solver, heapBefore),
                null
        );
    }

    private static long usedJvmHeapBytes() {
        Runtime rt = Runtime.getRuntime();
        return rt.totalMemory() - rt.freeMemory();
    }
}
