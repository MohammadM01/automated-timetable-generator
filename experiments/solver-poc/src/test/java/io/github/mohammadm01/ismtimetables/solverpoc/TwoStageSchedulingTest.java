package io.github.mohammadm01.ismtimetables.solverpoc;

import io.github.mohammadm01.ismtimetables.solverpoc.fixture.SyntheticFixtures;
import io.github.mohammadm01.ismtimetables.solverpoc.model.DomainModels.*;
import io.github.mohammadm01.ismtimetables.solverpoc.solver.CpSatSchedulingEngine;
import io.github.mohammadm01.ismtimetables.solverpoc.solver.TwoStageSchedulingService;
import io.github.mohammadm01.ismtimetables.solverpoc.solver.TwoStageSchedulingService.CandidateSource;
import io.github.mohammadm01.ismtimetables.solverpoc.solver.TwoStageSchedulingService.TwoStagePolicy;
import io.github.mohammadm01.ismtimetables.solverpoc.solver.TwoStageSchedulingService.TwoStageResult;
import io.github.mohammadm01.ismtimetables.solverpoc.validation.IndependentScheduleValidator;
import io.github.mohammadm01.ismtimetables.solverpoc.validation.PreGenerationValidator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Phase 7.1 automated test suite verifying two-stage feasibility->optimization,
 * safe candidate selection (all 9 scenarios), shared deadline, cancellation, and availability fixture.
 */
class TwoStageSchedulingTest {

    private final CpSatSchedulingEngine realEngine = new CpSatSchedulingEngine();
    private final IndependentScheduleValidator validator = new IndependentScheduleValidator();
    private final PreGenerationValidator preValidator = new PreGenerationValidator();

    private SchedulingProblem tinyOpt() {
        return SyntheticFixtures.tinySchool(SoftWeights.balancedDefaults());
    }

    private SchedulingCandidate validTinyCandidate() {
        SolveOutcome out = realEngine.solve(
            SyntheticFixtures.tinySchool(SoftWeights.feasibilityOnly()),
            SolverOptions.defaults(Duration.ofSeconds(5), 1),
            CancellationToken.none()
        );
        assertTrue(out.hasValidCandidate());
        return out.candidates().getFirst();
    }

    private SolveMetrics dummyMetrics() {
        return new SolveMetrics(10, 0, 10, 0, 1, 5, 1, 1, 8, 10, 0, 1024, 2048, 1);
    }

    private SchedulingCandidate withPenalty(SchedulingCandidate base, long penalty) {
        return new SchedulingCandidate(1, base.lessons(), new SolutionScore(penalty, Map.of("total", penalty)),
            "FEASIBLE", penalty, 0.0, 10, 0);
    }

    // 1. Stage 1 feasible solution retained when optimization not enabled
    @Test
    @Timeout(value = 15, unit = TimeUnit.SECONDS)
    void stage1FeasibleSolutionRetainedInFeasibilityOnlyMode() {
        SchedulingProblem p = SyntheticFixtures.tinySchool(SoftWeights.feasibilityOnly());
        TwoStageSchedulingService svc = new TwoStageSchedulingService(realEngine, TwoStagePolicy.defaults());
        TwoStageResult r = svc.solveTwoStage(p, SolverOptions.defaults(Duration.ofSeconds(5), 1), CancellationToken.none());
        assertEquals(CandidateSource.STAGE_1, r.selectedSource());
        assertNotNull(r.selectedCandidate());
        assertNull(r.stage2Outcome());
        assertTrue(validator.validate(p, r.selectedCandidate()).valid());
    }

    // 2. Better Stage 2 solution selected
    @Test
    void betterStage2CandidateIsSelected() {
        SchedulingCandidate base = validTinyCandidate();
        long s1Pen = CpSatSchedulingEngine.computeIndependentScore(tinyOpt(), base.lessons()).totalPenalty();
        long betterPen = Math.max(0, s1Pen - 5);
        TwoStageSchedulingService svc = new TwoStageSchedulingService((p, opts, tok, hint, ub) -> {
            if (hint == null) return new SolveOutcome(OutcomeStatus.FEASIBLE, "FEASIBLE", "NATURAL", List.of(base), List.of(), dummyMetrics(), "s1");
            return new SolveOutcome(OutcomeStatus.OPTIMAL, "OPTIMAL", "NATURAL", List.of(withPenalty(base, betterPen)), List.of(), dummyMetrics(), "s2");
        }, TwoStagePolicy.defaults());
        TwoStageResult r = svc.solveTwoStage(tinyOpt(), SolverOptions.defaults(Duration.ofSeconds(5), 1), CancellationToken.none());
        assertEquals(CandidateSource.STAGE_2, r.selectedSource());
        assertEquals(OutcomeStatus.OPTIMAL, r.finalStatus());
        assertEquals(betterPen, r.finalPenalty());
    }

    // 3. Worse Stage 2 solution rejected deterministically
    @Test
    void worseStage2CandidateRetainsStage1() {
        SchedulingCandidate base = validTinyCandidate();
        long s1Pen = CpSatSchedulingEngine.computeIndependentScore(tinyOpt(), base.lessons()).totalPenalty();
        TwoStageSchedulingService svc = new TwoStageSchedulingService((p, opts, tok, hint, ub) -> {
            if (hint == null) return new SolveOutcome(OutcomeStatus.FEASIBLE, "FEASIBLE", "NATURAL", List.of(base), List.of(), dummyMetrics(), "s1");
            return new SolveOutcome(OutcomeStatus.FEASIBLE, "FEASIBLE", "TIME_LIMIT_REACHED", List.of(withPenalty(base, s1Pen + 10)), List.of(), dummyMetrics(), "worse");
        }, TwoStagePolicy.defaults());
        TwoStageResult r = svc.solveTwoStage(tinyOpt(), SolverOptions.defaults(Duration.ofSeconds(5), 1), CancellationToken.none());
        assertEquals(CandidateSource.STAGE_1, r.selectedSource());
        assertEquals("STAGE_2_WORSE_RETAINED_STAGE_1", r.stopReason());
        assertEquals(s1Pen, r.finalPenalty());
    }

    // 4. Equal-quality candidate selection is deterministic (retains Stage 1)
    @Test
    void equalQualityStage2RetainsStage1Deterministically() {
        SchedulingCandidate base = validTinyCandidate();
        long s1Pen = CpSatSchedulingEngine.computeIndependentScore(tinyOpt(), base.lessons()).totalPenalty();
        TwoStageSchedulingService svc = new TwoStageSchedulingService((p, opts, tok, hint, ub) -> {
            if (hint == null) return new SolveOutcome(OutcomeStatus.FEASIBLE, "FEASIBLE", "NATURAL", List.of(base), List.of(), dummyMetrics(), "s1");
            return new SolveOutcome(OutcomeStatus.OPTIMAL, "OPTIMAL", "NATURAL", List.of(withPenalty(base, s1Pen)), List.of(), dummyMetrics(), "eq");
        }, TwoStagePolicy.defaults());
        TwoStageResult r = svc.solveTwoStage(tinyOpt(), SolverOptions.defaults(Duration.ofSeconds(5), 1), CancellationToken.none());
        assertEquals(CandidateSource.STAGE_1, r.selectedSource());
        assertEquals("EQUAL_QUALITY_RETAINED_STAGE_1", r.stopReason());
        assertEquals(OutcomeStatus.OPTIMAL, r.finalStatus());
    }

    // 5. Stage 2 timeout retains valid Stage 1 candidate
    @Test
    void stage2TimeoutRetainsValidStage1Candidate() {
        SchedulingCandidate base = validTinyCandidate();
        long s1Pen = CpSatSchedulingEngine.computeIndependentScore(tinyOpt(), base.lessons()).totalPenalty();
        TwoStageSchedulingService svc = new TwoStageSchedulingService((p, opts, tok, hint, ub) -> {
            if (hint == null) return new SolveOutcome(OutcomeStatus.FEASIBLE, "FEASIBLE", "NATURAL", List.of(base), List.of(), dummyMetrics(), "s1");
            return new SolveOutcome(OutcomeStatus.TIMED_OUT_NO_SOLUTION, "UNKNOWN", "TIME_LIMIT_REACHED", List.of(), List.of(), dummyMetrics(), "s2 timeout");
        }, TwoStagePolicy.defaults());
        TwoStageResult r = svc.solveTwoStage(tinyOpt(), SolverOptions.defaults(Duration.ofSeconds(5), 1), CancellationToken.none());
        assertEquals(OutcomeStatus.TIMED_OUT_WITH_INCUMBENT, r.finalStatus());
        assertEquals(CandidateSource.STAGE_1, r.selectedSource());
        assertEquals(s1Pen, r.finalPenalty());
    }

    // 6. Stage 1 infeasibility skips Stage 2 completely
    @Test
    @Timeout(value = 15, unit = TimeUnit.SECONDS)
    void stage1InfeasibilitySkipsStage2() {
        AtomicInteger calls = new AtomicInteger();
        TwoStageSchedulingService svc = new TwoStageSchedulingService((p, opts, tok, hint, ub) -> {
            calls.incrementAndGet();
            return realEngine.solveWithHint(p, opts, tok, hint, ub);
        }, TwoStagePolicy.defaults());
        TwoStageResult r = svc.solveTwoStage(SyntheticFixtures.solverProvenInfeasible(),
            SolverOptions.defaults(Duration.ofSeconds(5), 1), CancellationToken.none());
        assertEquals(OutcomeStatus.INFEASIBLE, r.finalStatus());
        assertEquals(1, calls.get(), "Stage 2 must NOT execute after proven Stage 1 INFEASIBLE");
        assertNull(r.stage2Outcome());
    }

    // 7. Cancellation during Stage 1 returns CANCELLED with zero candidates
    @Test
    void cancellationDuringStage1ReturnsCancelled() {
        CancellationSource src = new CancellationSource();
        TwoStageSchedulingService svc = new TwoStageSchedulingService((p, opts, tok, hint, ub) -> {
            src.requestCancel();
            return new SolveOutcome(OutcomeStatus.CANCELLED, "UNKNOWN", "CANCEL_SIGNALLED", List.of(), List.of(), dummyMetrics(), "cancelled");
        }, TwoStagePolicy.defaults());
        TwoStageResult r = svc.solveTwoStage(tinyOpt(), SolverOptions.defaults(Duration.ofSeconds(5), 1), src.token());
        assertEquals(OutcomeStatus.CANCELLED, r.finalStatus());
        assertEquals(CandidateSource.NONE, r.selectedSource());
        assertNull(r.selectedCandidate());
    }

    // 8. Cancellation during Stage 2 returns CANCELLED with zero publishable candidates
    @Test
    void cancellationDuringStage2ReturnsCancelled() {
        SchedulingCandidate base = validTinyCandidate();
        CancellationSource src = new CancellationSource();
        TwoStageSchedulingService svc = new TwoStageSchedulingService((p, opts, tok, hint, ub) -> {
            if (hint == null) return new SolveOutcome(OutcomeStatus.FEASIBLE, "FEASIBLE", "NATURAL", List.of(base), List.of(), dummyMetrics(), "s1");
            src.requestCancel();
            return new SolveOutcome(OutcomeStatus.CANCELLED, "UNKNOWN", "CANCEL_SIGNALLED", List.of(), List.of(), dummyMetrics(), "s2 cancelled");
        }, TwoStagePolicy.defaults());
        TwoStageResult r = svc.solveTwoStage(tinyOpt(), SolverOptions.defaults(Duration.ofSeconds(5), 1), src.token());
        assertEquals(OutcomeStatus.CANCELLED, r.finalStatus());
        assertEquals(CandidateSource.NONE, r.selectedSource());
        assertNull(r.selectedCandidate());
    }

    // 9. Shared deadline enforcement: Stage 2 receives ONLY remaining time, never full budget again!
    @Test
    void sharedDeadlineConstrainsStage2ToRemainingBudget() {
        SchedulingCandidate base = validTinyCandidate();
        AtomicLong stage2BudgetMs = new AtomicLong();
        TwoStageSchedulingService svc = new TwoStageSchedulingService((p, opts, tok, hint, ub) -> {
            if (hint == null) {
                try { Thread.sleep(250); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
                return new SolveOutcome(OutcomeStatus.FEASIBLE, "FEASIBLE", "NATURAL", List.of(base), List.of(), dummyMetrics(), "s1");
            }
            stage2BudgetMs.set(opts.maxWallTime().toMillis());
            return new SolveOutcome(OutcomeStatus.OPTIMAL, "OPTIMAL", "NATURAL", List.of(withPenalty(base, 0)), List.of(), dummyMetrics(), "s2");
        }, new TwoStagePolicy(0.40, true));

        svc.solveTwoStage(tinyOpt(), SolverOptions.defaults(Duration.ofSeconds(2), 1), CancellationToken.none());
        assertTrue(stage2BudgetMs.get() > 0 && stage2BudgetMs.get() < 1900,
            "Stage 2 must receive strictly less than the full 2000ms budget, got " + stage2BudgetMs.get() + "ms");
    }

    // 10. Invalid Stage 2 validation failure is NEVER hidden as normal timeout
    @Test
    void stage2ValidationErrorSurfacesAsSolverError() {
        SchedulingCandidate base = validTinyCandidate();
        TwoStageSchedulingService svc = new TwoStageSchedulingService((p, opts, tok, hint, ub) -> {
            if (hint == null) return new SolveOutcome(OutcomeStatus.FEASIBLE, "FEASIBLE", "NATURAL", List.of(base), List.of(), dummyMetrics(), "s1");
            return new SolveOutcome(OutcomeStatus.SOLVER_ERROR, "INDEPENDENT_VALIDATION_FAILED", "ERROR",
                List.of(), List.of(), dummyMetrics(), "validator rejected Stage 2");
        }, TwoStagePolicy.defaults());
        TwoStageResult r = svc.solveTwoStage(tinyOpt(), SolverOptions.defaults(Duration.ofSeconds(5), 1), CancellationToken.none());
        assertEquals(OutcomeStatus.SOLVER_ERROR, r.finalStatus());
        assertEquals(CandidateSource.NONE, r.selectedSource());
        assertTrue(r.stopReason().startsWith("STAGE_2_ERROR_"));
    }

    // 11. Inconsistent Stage 2 INFEASIBLE despite valid Stage 1 candidate -> SOLVER_ERROR (NOT school infeasible!)
    @Test
    void inconsistentStage2InfeasibleReportedAsSolverError() {
        SchedulingCandidate base = validTinyCandidate();
        TwoStageSchedulingService svc = new TwoStageSchedulingService((p, opts, tok, hint, ub) -> {
            if (hint == null) return new SolveOutcome(OutcomeStatus.FEASIBLE, "FEASIBLE", "NATURAL", List.of(base), List.of(), dummyMetrics(), "s1");
            return new SolveOutcome(OutcomeStatus.INFEASIBLE, "INFEASIBLE", "NATURAL", List.of(), List.of(), dummyMetrics(), "unexpected");
        }, TwoStagePolicy.defaults());
        TwoStageResult r = svc.solveTwoStage(tinyOpt(), SolverOptions.defaults(Duration.ofSeconds(5), 1), CancellationToken.none());
        assertEquals(OutcomeStatus.SOLVER_ERROR, r.finalStatus());
        assertEquals("STAGE_2_INCONSISTENT_INFEASIBLE", r.stopReason());
        assertNotEquals(OutcomeStatus.INFEASIBLE, r.finalStatus());
    }

    // 12. Teacher availability fixture passes pre-validation and includes day-off, part-time, principal admin block, minFree
    @Test
    void referenceAvailabilityFixtureContainsExpectedRestrictionsAndPassesPreValidation() {
        SyntheticFixtures.ReferenceFixtureMeta meta = SyntheticFixtures.referenceSchoolWithAvailability(SoftWeights.balancedDefaults());
        SchedulingProblem p = meta.problem();
        assertEquals(44, p.teachers().size());
        assertEquals(22, p.classSections().size());
        assertEquals(264, p.assignments().size());
        assertEquals(66, meta.mandatoryDoubleBlocks());
        assertEquals(1096, meta.totalRequiredPeriods());
        assertTrue(preValidator.validate(p).valid(), () -> "Pre-val failed: " + preValidator.validate(p).violations());

        Teacher dayOffTeacher = p.teachers().stream().filter(t -> t.id().equals("RR-T-003")).findFirst().orElseThrow();
        assertEquals(9, dayOffTeacher.unavailableSlotIds().size(), "Teacher-003 must have all 9 Day 6 slots unavailable");
        Teacher principal = p.teachers().stream().filter(t -> t.id().equals("RR-T-044")).findFirst().orElseThrow();
        assertEquals(18, principal.unavailableSlotIds().size(), "Principal-044 must have P1-P3 blocked on all 6 days");
        Teacher partTime = p.teachers().stream().filter(t -> t.id().equals("RR-T-007")).findFirst().orElseThrow();
        assertEquals(18, partTime.unavailableSlotIds().size(), "Part-time Teacher-007 must have 18 afternoon slots blocked");
    }

    // 13. End-to-end real CP-SAT two-stage execution preserves objective equivalence & validates output
    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void realTwoStageTinyMatchesObjectiveAndPassesValidator() {
        SchedulingProblem p = tinyOpt();
        TwoStageSchedulingService svc = new TwoStageSchedulingService(realEngine, TwoStagePolicy.defaults());
        TwoStageResult r = svc.solveTwoStage(p, SolverOptions.defaults(Duration.ofSeconds(8), 2), CancellationToken.none());
        assertNotNull(r.selectedCandidate());
        assertTrue(validator.validate(p, r.selectedCandidate()).valid());
        assertEquals(r.finalPenalty(), r.selectedCandidate().objectiveValue());
        assertTrue(r.finalPenalty() <= r.stage1Penalty(), "Final penalty must never exceed Stage 1 penalty");
    }

    // 14. Real CP-SAT Stage 2 improves or matches Medium fixture cleanly (previously timed out w/o solution in single-shot!)
    @Test
    @Timeout(value = 30, unit = TimeUnit.SECONDS)
    void realTwoStageMediumProducesValidCandidateWithinBudget() {
        SchedulingProblem p = SyntheticFixtures.mediumSchool(SoftWeights.balancedDefaults());
        TwoStageSchedulingService svc = new TwoStageSchedulingService(realEngine, TwoStagePolicy.defaults());
        TwoStageResult r = svc.solveTwoStage(p, SolverOptions.defaults(Duration.ofSeconds(15), 2), CancellationToken.none());
        assertNotNull(r.selectedCandidate(), "Two-stage must deliver a valid Stage 1 or improved Stage 2 candidate! " + r);
        assertTrue(validator.validate(p, r.selectedCandidate()).valid());
        assertTrue(r.finalPenalty() <= r.stage1Penalty());
    }
}
