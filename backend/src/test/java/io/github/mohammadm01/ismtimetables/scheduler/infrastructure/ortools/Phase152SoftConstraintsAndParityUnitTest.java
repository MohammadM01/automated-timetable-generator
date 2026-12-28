package io.github.mohammadm01.ismtimetables.scheduler.infrastructure.ortools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mohammadm01.ismtimetables.scheduler.domain.CancellationSource;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CancellationToken;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ExecutionMode;
import io.github.mohammadm01.ismtimetables.scheduler.domain.IndependentPenaltyEvaluator;
import io.github.mohammadm01.ismtimetables.scheduler.domain.IndependentPenaltyEvaluator.PenaltyEvaluation;
import io.github.mohammadm01.ismtimetables.scheduler.domain.IndependentTestScheduleVerifier;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduledLesson;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingOptions;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.AssignmentSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.ClassSectionSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.LockedPlacementSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.SoftRuleWeights;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.SubjectSlotPref;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.SubjectSlotPrefSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TeacherSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TimeSlotSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingResult;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingStatus;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SoftConstraintId;
import io.github.mohammadm01.ismtimetables.scheduler.domain.TimetableQualityReport;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * Phase 15.2 comprehensive pure-Java / OR-Tools verification suite:
 * - Individual worked examples for ALL 8 active V1.0 soft constraints (CON-S01..S07, S09)
 * - Exact gap / double / break / constant-target / weight-bounds / overflow semantics
 * - Zero-weight & already-optimal early skip (no division by zero!)
 * - Cancellation before Stage 1, between stages, during Stage 2 + thread cleanup
 * - 120-case independent exhaustive backtracking objective verification & strict parity!
 */
class Phase152SoftConstraintsAndParityUnitTest {

    private static final SoftRuleWeights ZERO_W = new SoftRuleWeights(0, 0, 0, 0, 0, 0, 0, 0);
    private static final SchedulingOptions OPT_OPTS = new SchedulingOptions(
            42L, 1, Duration.ofSeconds(10), 0.4, ExecutionMode.TWO_STAGE_FEASIBILITY_THEN_OPTIMIZE, 1);

    @Test
    void conS01BalancedDailyLoadPrefersEvenSplitOverClustered() {
        UUID d1 = UUID.randomUUID(), d2 = UUID.randomUUID();
        UUID d1p1 = UUID.randomUUID(), d1p2 = UUID.randomUUID();
        UUID d2p1 = UUID.randomUUID(), d2p2 = UUID.randomUUID();
        UUID std = UUID.randomUUID(), c1 = UUID.randomUUID(), sub = UUID.randomUUID(), t1 = UUID.randomUUID(), ta = UUID.randomUUID();
        SoftRuleWeights w = new SoftRuleWeights(10, 0, 0, 0, 0, 0, 0, 0);

        SchedulingProblem p = new SchedulingProblem(
                UUID.randomUUID(), UUID.randomUUID(), 1, 1, true, w, List.of(1, 2),
                List.of(
                        new TimeSlotSpec(d1p1, d1, 1, 1, 1, 1, "08:00", "08:40", true),
                        new TimeSlotSpec(d1p2, d1, 1, 2, 2, 1, "08:40", "09:20", false),
                        new TimeSlotSpec(d2p1, d2, 2, 1, 1, 1, "08:00", "08:40", true),
                        new TimeSlotSpec(d2p2, d2, 2, 2, 2, 1, "08:40", "09:20", false)),
                List.of(new TeacherSpec(t1, false, 2, 4, null, null, 0, 0, 2, Set.of(), Set.of(), Set.of())),
                List.of(new ClassSectionSpec(c1, std, "C1", Set.of())),
                List.of(new AssignmentSpec(ta, c1, std, sub, t1, 2, 0, 0, 0, 2, 0, null, null)),
                List.of(), List.of());

        // Worse feasible: both on d1 -> spread = 2-0 = 2, weighted = 20
        PenaltyEvaluation worse = IndependentPenaltyEvaluator.evaluate(p, List.of(
                new ScheduledLesson(ta, c1, sub, t1, d1, d1p1, 1, List.of(d1p1), false),
                new ScheduledLesson(ta, c1, sub, t1, d1, d1p2, 1, List.of(d1p2), false)));
        // Better feasible: 1 on d1, 1 on d2 -> spread = 1-1 = 0, weighted = 0
        PenaltyEvaluation better = IndependentPenaltyEvaluator.evaluate(p, List.of(
                new ScheduledLesson(ta, c1, sub, t1, d1, d1p1, 1, List.of(d1p1), false),
                new ScheduledLesson(ta, c1, sub, t1, d2, d2p1, 1, List.of(d2p1), false)));
        assertThat(worse.totalWeightedPenalty()).isEqualTo(20L);
        assertThat(better.totalWeightedPenalty()).isEqualTo(0L);

        SchedulingResult r = new CpSatSchedulingEngine().solve(p, OPT_OPTS, CancellationToken.none());
        assertOptimalParity(p, r, 0L);
    }

    @Test
    void conS02InternalGapsRespectsLeadingTrailingBlockedAndAdminFree() {
        UUID d1 = UUID.randomUUID();
        UUID p1 = UUID.randomUUID(), p2 = UUID.randomUUID(), p3 = UUID.randomUUID(), p4 = UUID.randomUUID();
        UUID std = UUID.randomUUID(), c1 = UUID.randomUUID(), sub = UUID.randomUUID(), t1 = UUID.randomUUID(), ta = UUID.randomUUID();
        SoftRuleWeights w = new SoftRuleWeights(0, 15, 0, 0, 0, 0, 0, 0);

        SchedulingProblem p = new SchedulingProblem(
                UUID.randomUUID(), UUID.randomUUID(), 1, 1, true, w, List.of(1),
                List.of(
                        new TimeSlotSpec(p1, d1, 1, 1, 1, 1, "08:00", "08:40", true),
                        new TimeSlotSpec(p2, d1, 1, 2, 2, 1, "08:40", "09:20", true),
                        new TimeSlotSpec(p3, d1, 1, 3, 3, 1, "09:20", "10:00", true),
                        new TimeSlotSpec(p4, d1, 1, 4, 4, 1, "10:00", "10:40", false)),
                List.of(new TeacherSpec(t1, false, 4, 4, null, null, 0, 0, 4, Set.of(), Set.of(), Set.of())),
                List.of(new ClassSectionSpec(c1, std, "C1", Set.of())),
                List.of(new AssignmentSpec(ta, c1, std, sub, t1, 2, 0, 0, 0, 2, 0, null, null)),
                List.of(), List.of());

        // Worse: P1 & P4 -> 2 internal gaps (P2, P3) = 30
        PenaltyEvaluation worse = IndependentPenaltyEvaluator.evaluate(p, List.of(
                new ScheduledLesson(ta, c1, sub, t1, d1, p1, 1, List.of(p1), false),
                new ScheduledLesson(ta, c1, sub, t1, d1, p4, 1, List.of(p4), false)));
        // Better: P2 & P3 -> leading P1 & trailing P4 are NOT gaps = 0
        PenaltyEvaluation better = IndependentPenaltyEvaluator.evaluate(p, List.of(
                new ScheduledLesson(ta, c1, sub, t1, d1, p2, 1, List.of(p2), false),
                new ScheduledLesson(ta, c1, sub, t1, d1, p3, 1, List.of(p3), false)));
        assertThat(worse.rawPenaltyOf(SoftConstraintId.CON_S02)).isEqualTo(2L);
        assertThat(worse.totalWeightedPenalty()).isEqualTo(30L);
        assertThat(better.rawPenaltyOf(SoftConstraintId.CON_S02)).isEqualTo(0L);

        SchedulingResult r = new CpSatSchedulingEngine().solve(p, OPT_OPTS, CancellationToken.none());
        assertOptimalParity(p, r, 0L);

        // Hard-blocked / admin-free middle slot (p2) must NOT count as an internal idle gap!
        SchedulingProblem pAdmin = new SchedulingProblem(
                UUID.randomUUID(), UUID.randomUUID(), 1, 1, true, w, List.of(1),
                List.of(
                        new TimeSlotSpec(p1, d1, 1, 1, 1, 1, "08:00", "08:40", true),
                        new TimeSlotSpec(p2, d1, 1, 2, 2, 1, "08:40", "09:20", true),
                        new TimeSlotSpec(p3, d1, 1, 3, 3, 1, "09:20", "10:00", false)),
                List.of(new TeacherSpec(t1, true, 2, 2, null, null, 0, 0, 2, Set.of(), Set.of(p2), Set.of())),
                List.of(new ClassSectionSpec(c1, std, "C1", Set.of())),
                List.of(new AssignmentSpec(ta, c1, std, sub, t1, 2, 0, 0, 0, 2, 0, null, null)),
                List.of(), List.of());
        SchedulingResult rAdm = new CpSatSchedulingEngine().solve(pAdmin, OPT_OPTS, CancellationToken.none());
        assertOptimalParity(pAdmin, rAdm, 0L);
    }

    @Test
    void conS03AndS09DoNotPenalizeMandatoryDoublesAndRecessSeparatesSingles() {
        UUID d1 = UUID.randomUUID(), d2 = UUID.randomUUID();
        UUID p1 = UUID.randomUUID(), p2 = UUID.randomUUID(), p3 = UUID.randomUUID();
        UUID q1 = UUID.randomUUID(), q2 = UUID.randomUUID();
        UUID std = UUID.randomUUID(), c1 = UUID.randomUUID(), sub = UUID.randomUUID(), t1 = UUID.randomUUID(), ta = UUID.randomUUID();
        SoftRuleWeights w = new SoftRuleWeights(0, 0, 10, 0, 0, 0, 0, 12);

        // Mandatory double + 1 single on 2 days; recess between p2 and p3!
        SchedulingProblem p = new SchedulingProblem(
                UUID.randomUUID(), UUID.randomUUID(), 1, 1, true, w, List.of(1, 2),
                List.of(
                        new TimeSlotSpec(p1, d1, 1, 1, 1, 1, "08:00", "08:40", true),
                        new TimeSlotSpec(p2, d1, 1, 2, 2, 1, "08:40", "09:20", false),
                        new TimeSlotSpec(p3, d1, 1, 3, 3, 2, "09:35", "10:15", false),
                        new TimeSlotSpec(q1, d2, 2, 1, 1, 1, "08:00", "08:40", true),
                        new TimeSlotSpec(q2, d2, 2, 2, 2, 1, "08:40", "09:20", false)),
                List.of(new TeacherSpec(t1, false, 3, 4, null, null, 0, 0, 3, Set.of(), Set.of(), Set.of())),
                List.of(new ClassSectionSpec(c1, std, "C1", Set.of())),
                List.of(new AssignmentSpec(ta, c1, std, sub, t1, 1, 1, 0, 0, 1, 1, null, null)),
                List.of(), List.of());

        // Worse: double & single both on d1 -> S03 excess = 1 (weighted 10), S09 = 0
        PenaltyEvaluation worse = IndependentPenaltyEvaluator.evaluate(p, List.of(
                new ScheduledLesson(ta, c1, sub, t1, d1, p1, 2, List.of(p1, p2), false),
                new ScheduledLesson(ta, c1, sub, t1, d1, p3, 1, List.of(p3), false)));
        // Better: double on d1, single on d2 -> S03 = 0, S09 = 0!
        PenaltyEvaluation better = IndependentPenaltyEvaluator.evaluate(p, List.of(
                new ScheduledLesson(ta, c1, sub, t1, d1, p1, 2, List.of(p1, p2), false),
                new ScheduledLesson(ta, c1, sub, t1, d2, q1, 1, List.of(q1), false)));
        assertThat(worse.rawPenaltyOf(SoftConstraintId.CON_S03)).isEqualTo(1L);
        assertThat(worse.rawPenaltyOf(SoftConstraintId.CON_S09)).isEqualTo(0L);
        assertThat(better.totalWeightedPenalty()).isEqualTo(0L);

        SchedulingResult r = new CpSatSchedulingEngine().solve(p, OPT_OPTS, CancellationToken.none());
        assertOptimalParity(p, r, 0L);

        // Two singles separated by recess (p2, p3): S09 = 0, whereas adjacent (p1, p2): S09 = 1 (weighted 12)!
        SchedulingProblem pS9 = new SchedulingProblem(
                UUID.randomUUID(), UUID.randomUUID(), 1, 1, true, new SoftRuleWeights(0, 0, 0, 0, 0, 0, 0, 12), List.of(1),
                List.of(
                        new TimeSlotSpec(p1, d1, 1, 1, 1, 1, "08:00", "08:40", true),
                        new TimeSlotSpec(p2, d1, 1, 2, 2, 1, "08:40", "09:20", false),
                        new TimeSlotSpec(p3, d1, 1, 3, 3, 2, "09:35", "10:15", false)),
                List.of(new TeacherSpec(t1, false, 3, 3, null, null, 0, 0, 3, Set.of(), Set.of(), Set.of())),
                List.of(new ClassSectionSpec(c1, std, "C1", Set.of())),
                List.of(new AssignmentSpec(ta, c1, std, sub, t1, 2, 0, 0, 0, 2, 0, null, null)),
                List.of(), List.of());
        assertThat(IndependentPenaltyEvaluator.evaluate(pS9, List.of(
                new ScheduledLesson(ta, c1, sub, t1, d1, p1, 1, List.of(p1), false),
                new ScheduledLesson(ta, c1, sub, t1, d1, p2, 1, List.of(p2), false))).totalWeightedPenalty()).isEqualTo(12L);
        assertThat(IndependentPenaltyEvaluator.evaluate(pS9, List.of(
                new ScheduledLesson(ta, c1, sub, t1, d1, p2, 1, List.of(p2), false),
                new ScheduledLesson(ta, c1, sub, t1, d1, p3, 1, List.of(p3), false))).totalWeightedPenalty()).isEqualTo(0L);
        assertOptimalParity(pS9, new CpSatSchedulingEngine().solve(pS9, OPT_OPTS, CancellationToken.none()), 0L);

        // Unavoidable S03 excess when blocks (3) > days (1): stays feasible, reports excess=2 honestly!
        SchedulingProblem pUnavoid = new SchedulingProblem(
                UUID.randomUUID(), UUID.randomUUID(), 1, 1, true, new SoftRuleWeights(0, 0, 10, 0, 0, 0, 0, 0), List.of(1),
                List.of(
                        new TimeSlotSpec(p1, d1, 1, 1, 1, 1, "08:00", "08:40", true),
                        new TimeSlotSpec(p2, d1, 1, 2, 2, 1, "08:40", "09:20", false),
                        new TimeSlotSpec(p3, d1, 1, 3, 3, 2, "09:35", "10:15", false)),
                List.of(new TeacherSpec(t1, false, 3, 3, null, null, 0, 0, 3, Set.of(), Set.of(), Set.of())),
                List.of(new ClassSectionSpec(c1, std, "C1", Set.of())),
                List.of(new AssignmentSpec(ta, c1, std, sub, t1, 3, 0, 0, 0, 3, 0, null, null)),
                List.of(), List.of());
        assertOptimalParity(pUnavoid, new CpSatSchedulingEngine().solve(pUnavoid, OPT_OPTS, CancellationToken.none()), 20L);
    }

    @Test
    void conS04S05S06AndConstantTargetWorkAccurately() {
        UUID d1 = UUID.randomUUID();
        UUID p1 = UUID.randomUUID(), p2 = UUID.randomUUID(), p3 = UUID.randomUUID();
        UUID std = UUID.randomUUID(), c1 = UUID.randomUUID(), sub = UUID.randomUUID(), t1 = UUID.randomUUID(), ta = UUID.randomUUID();

        // S04 (PREFERRED p1, w=5) + S05 (AVOIDED p3, w=7) + S06 (teacher prefers p1, preferredWeeklyTarget=3 vs actual 1 => const dev=2, w=8)
        SoftRuleWeights w = new SoftRuleWeights(0, 0, 0, 5, 7, 8, 0, 0);
        SchedulingProblem p = new SchedulingProblem(
                UUID.randomUUID(), UUID.randomUUID(), 1, 1, true, w, List.of(1),
                List.of(
                        new TimeSlotSpec(p1, d1, 1, 1, 1, 1, "08:00", "08:40", true),
                        new TimeSlotSpec(p2, d1, 1, 2, 2, 1, "08:40", "09:20", true),
                        new TimeSlotSpec(p3, d1, 1, 3, 3, 1, "09:20", "10:00", false)),
                List.of(new TeacherSpec(t1, false, 3, 3, null, 3, 0, 0, 3, Set.of(), Set.of(), Set.of(p1))),
                List.of(new ClassSectionSpec(c1, std, "C1", Set.of())),
                List.of(new AssignmentSpec(ta, c1, std, sub, t1, 1, 0, 0, 0, 1, 0, null, null)),
                List.of(
                        new SubjectSlotPrefSpec(c1, sub, p1, SubjectSlotPref.PREFERRED),
                        new SubjectSlotPrefSpec(c1, sub, p3, SubjectSlotPref.AVOIDED)),
                List.of());

        // Best = p1 -> S04=0, S05=0, S06 var=0 + const=2*8=16 => total 16!
        // Worst = p3 -> S04=5, S05=7, S06 var=8 + const=16 => total 36!
        assertThat(IndependentPenaltyEvaluator.evaluate(p, List.of(
                new ScheduledLesson(ta, c1, sub, t1, d1, p3, 1, List.of(p3), false))).totalWeightedPenalty()).isEqualTo(36L);
        SchedulingResult r = new CpSatSchedulingEngine().solve(p, OPT_OPTS, CancellationToken.none());
        assertOptimalParity(p, r, 16L);
        assertThat(r.qualityReport().constantWeightedPenalty()).isEqualTo(16L);
        assertThat(r.qualityReport().variableWeightedPenalty()).isEqualTo(0L);
        assertThat(r.lessons().get(0).startSlotId()).isEqualTo(p1);
    }

    @Test
    void conS07DiffersFromConS01OnVariableLengthCalendar() {
        // Day 1 has 4 eligible slots; Day 2 has 2 eligible slots; Teacher teaches 2 periods total.
        // CON-S01 wants L=[1, 1] (load spread = 0, free = [3, 1], free spread = 2)
        // CON-S07 wants L=[2, 0] (load spread = 2, free = [2, 2], free spread = 0)!
        UUID d1 = UUID.randomUUID(), d2 = UUID.randomUUID();
        UUID a1 = UUID.randomUUID(), a2 = UUID.randomUUID(), a3 = UUID.randomUUID(), a4 = UUID.randomUUID();
        UUID b1 = UUID.randomUUID(), b2 = UUID.randomUUID();
        UUID std = UUID.randomUUID(), c1 = UUID.randomUUID(), sub = UUID.randomUUID(), t1 = UUID.randomUUID(), ta = UUID.randomUUID();

        SchedulingProblem pS07 = new SchedulingProblem(
                UUID.randomUUID(), UUID.randomUUID(), 1, 1, true, new SoftRuleWeights(0, 0, 0, 0, 0, 0, 10, 0), List.of(1, 2),
                List.of(
                        new TimeSlotSpec(a1, d1, 1, 1, 1, 1, "08:00", "08:40", true),
                        new TimeSlotSpec(a2, d1, 1, 2, 2, 1, "08:40", "09:20", true),
                        new TimeSlotSpec(a3, d1, 1, 3, 3, 1, "09:20", "10:00", true),
                        new TimeSlotSpec(a4, d1, 1, 4, 4, 1, "10:00", "10:40", false),
                        new TimeSlotSpec(b1, d2, 2, 1, 1, 1, "08:00", "08:40", true),
                        new TimeSlotSpec(b2, d2, 2, 2, 2, 1, "08:40", "09:20", false)),
                List.of(new TeacherSpec(t1, false, 4, 6, null, null, 0, 0, 4, Set.of(), Set.of(), Set.of())),
                List.of(new ClassSectionSpec(c1, std, "C1", Set.of())),
                List.of(new AssignmentSpec(ta, c1, std, sub, t1, 2, 0, 0, 0, 2, 0, null, null)),
                List.of(), List.of());

        SchedulingResult r7 = new CpSatSchedulingEngine().solve(pS07, OPT_OPTS, CancellationToken.none());
        assertOptimalParity(pS07, r7, 0L);
        assertThat(r7.qualityReport().rawPenaltyOf(SoftConstraintId.CON_S01, true)).isEqualTo(2L);
        assertThat(r7.qualityReport().rawPenaltyOf(SoftConstraintId.CON_S07, true)).isEqualTo(0L);
    }

    @Test
    void weightBoundsOverflowZeroWeightsAndEarlySkip() {
        UUID d1 = UUID.randomUUID(), s1 = UUID.randomUUID(), std = UUID.randomUUID(), c1 = UUID.randomUUID(),
                sub = UUID.randomUUID(), t1 = UUID.randomUUID(), ta = UUID.randomUUID();
        SchedulingProblem zero = new SchedulingProblem(
                UUID.randomUUID(), UUID.randomUUID(), 1, 1, true, ZERO_W, List.of(1),
                List.of(new TimeSlotSpec(s1, d1, 1, 1, 1, 1, "08:00", "08:40", false)),
                List.of(new TeacherSpec(t1, false, 1, 1, null, null, 0, 0, 1, Set.of(), Set.of(), Set.of())),
                List.of(new ClassSectionSpec(c1, std, "C1", Set.of())),
                List.of(new AssignmentSpec(ta, c1, std, sub, t1, 1, 0, 0, 0, 1, 0, null, null)),
                List.of(), List.of());

        SchedulingResult r0 = new CpSatSchedulingEngine().solve(zero, OPT_OPTS, CancellationToken.none());
        assertThat(r0.status()).isEqualTo(SchedulingStatus.OPTIMAL_PROVEN);
        assertThat(r0.qualityReport().stage2Attempted()).isFalse();
        assertThat(r0.qualityReport().percentageImprovement()).isNull(); // zero denominator guarded!
        assertThat(r0.objectiveValue()).isEqualTo(0L);

        // Out-of-bounds negative & >1000 weights rejected upfront as INVALID_INPUT
        SchedulingProblem neg = new SchedulingProblem(
                zero.schoolId(), zero.academicYearId(), 1, 1, true, new SoftRuleWeights(-1, 0, 0, 0, 0, 0, 0, 0),
                zero.workingDaysOfWeek(), zero.teachingSlots(), zero.teachers(), zero.classes(),
                zero.assignments(), zero.subjectSlotPreferences(), zero.lockedPlacements());
        assertThatThrownBy(() -> IndependentPenaltyEvaluator.validateWeights(neg.softWeights()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new CpSatSchedulingEngine().solve(neg, OPT_OPTS, CancellationToken.none()).status())
                .isEqualTo(SchedulingStatus.INVALID_INPUT);

        SchedulingProblem huge = new SchedulingProblem(
                zero.schoolId(), zero.academicYearId(), 1, 1, true, new SoftRuleWeights(1001, 0, 0, 0, 0, 0, 0, 0),
                zero.workingDaysOfWeek(), zero.teachingSlots(), zero.teachers(), zero.classes(),
                zero.assignments(), zero.subjectSlotPreferences(), zero.lockedPlacements());
        assertThat(new CpSatSchedulingEngine().solve(huge, OPT_OPTS, CancellationToken.none()).status())
                .isEqualTo(SchedulingStatus.INVALID_INPUT);
    }

    @Test
    void cancellationBetweenStagesAndDuringStage2NeverCorruptsOrLeaksThreads() throws Exception {
        UUID d1 = UUID.randomUUID();
        UUID p1 = UUID.randomUUID(), p2 = UUID.randomUUID();
        UUID std = UUID.randomUUID(), c1 = UUID.randomUUID(), sub = UUID.randomUUID(), t1 = UUID.randomUUID(), ta = UUID.randomUUID();
        SchedulingProblem p = new SchedulingProblem(
                UUID.randomUUID(), UUID.randomUUID(), 1, 1, true, new SoftRuleWeights(10, 15, 10, 5, 5, 8, 5, 12), List.of(1),
                List.of(new TimeSlotSpec(p1, d1, 1, 1, 1, 1, "08:00", "08:40", true),
                        new TimeSlotSpec(p2, d1, 1, 2, 2, 1, "08:40", "09:20", false)),
                List.of(new TeacherSpec(t1, false, 2, 2, null, null, 0, 0, 2, Set.of(), Set.of(), Set.of())),
                List.of(new ClassSectionSpec(c1, std, "C1", Set.of())),
                List.of(new AssignmentSpec(ta, c1, std, sub, t1, 1, 0, 0, 0, 1, 0, null, null)),
                List.of(), List.of());

        // Pre-Stage-1 cancel
        CancellationSource pre = new CancellationSource();
        pre.requestCancel();
        assertThat(new CpSatSchedulingEngine().solve(p, OPT_OPTS, pre.token()).status())
                .isEqualTo(SchedulingStatus.CANCELLED);

        // Between-stages cancel via observer
        CancellationSource mid = new CancellationSource();
        SchedulingResult rMid = new CpSatSchedulingEngine().solveWithStage1Observer(
                p, OPT_OPTS, mid.token(), (s1, eval) -> mid.requestCancel());
        assertThat(rMid.status()).isEqualTo(SchedulingStatus.CANCELLED);
        assertThat(rMid.diagnostics().cancelled()).isTrue();

        // Late post-completion cancel doesn't corrupt valid result
        CancellationSource late = new CancellationSource();
        SchedulingResult rOk = new CpSatSchedulingEngine().solve(p, OPT_OPTS, late.token());
        late.requestCancel();
        assertThat(rOk.status()).isEqualTo(SchedulingStatus.OPTIMAL_PROVEN);
        assertThat(rOk.diagnostics().cancelled()).isFalse();

        // Confirm zero leaked cancellation watcher threads
        ScheduledExecutorService exec = Executors.newSingleThreadScheduledExecutor();
        try {
            exec.schedule(() -> {}, 10, TimeUnit.MILLISECONDS).get();
            long leaked = Thread.getAllStackTraces().keySet().stream()
                    .filter(t -> t.getName().contains("ism-cpsat-cancel-watcher") && t.isAlive()).count();
            assertThat(leaked).isZero();
        } finally {
            exec.shutdownNow();
        }
    }

    @Test
    void exhaustive120SmallOptimizationCasesMatchTrueMinimumAndExactParity() {
        Random rng = new Random(1522026L);
        CpSatSchedulingEngine engine = new CpSatSchedulingEngine();
        int feasibleCount = 0;
        int optimalProvenCount = 0;
        int infeasibleCount = 0;

        for (int trial = 0; trial < 120; trial++) {
            int numDays = rng.nextBoolean() ? 2 : 3;
            int d1Len = 2 + rng.nextInt(2); // 2 or 3
            int d2Len = 2 + rng.nextInt(2);
            int d3Len = numDays == 3 ? (1 + rng.nextInt(2)) : 0;

            List<Integer> days = new ArrayList<>();
            List<TimeSlotSpec> slots = new ArrayList<>();
            for (int d = 0; d < numDays; d++) {
                days.add(d + 1);
                UUID dId = UUID.randomUUID();
                int len = (d == 0) ? d1Len : (d == 1 ? d2Len : d3Len);
                int bg = 1;
                boolean putBreak = len >= 3 && rng.nextBoolean();
                for (int p = 1; p <= len; p++) {
                    boolean adj = p < len && !(putBreak && p == 2);
                    slots.add(new TimeSlotSpec(UUID.randomUUID(), dId, d + 1, p, p, bg,
                            String.format("%02d:00", 8 + p - 1), String.format("%02d:40", 8 + p - 1), adj));
                    if (putBreak && p == 2) bg++;
                }
            }

            UUID std = UUID.randomUUID();
            int numClasses = rng.nextBoolean() ? 1 : 2;
            int numTeachers = rng.nextBoolean() ? 1 : 2;
            List<ClassSectionSpec> classes = new ArrayList<>();
            for (int c = 0; c < numClasses; c++) {
                classes.add(new ClassSectionSpec(UUID.randomUUID(), std, "C" + c, Set.of()));
            }
            List<TeacherSpec> teachers = new ArrayList<>();
            for (int t = 0; t < numTeachers; t++) {
                Set<UUID> blocked = new HashSet<>();
                Set<UUID> pref = new HashSet<>();
                if (slots.size() >= 4 && rng.nextInt(3) == 0) blocked.add(slots.get(rng.nextInt(slots.size())).slotId());
                if (rng.nextBoolean()) pref.add(slots.get(rng.nextInt(slots.size())).slotId());
                Integer prefTarget = rng.nextInt(4) == 0 ? 1 + rng.nextInt(3) : null;
                teachers.add(new TeacherSpec(UUID.randomUUID(), t == 0 && rng.nextInt(4) == 0,
                        2 + rng.nextInt(2), 4 + rng.nextInt(2), null, prefTarget,
                        0, 0, 2 + rng.nextInt(2), blocked, Set.of(), pref));
            }

            // Build 2..3 compact assignments (incl. occasional mandatory double & shared teacher)
            int numAssigns = 2 + rng.nextInt(2);
            List<AssignmentSpec> assigns = new ArrayList<>();
            List<SubjectSlotPrefSpec> sPrefs = new ArrayList<>();
            for (int a = 0; a < numAssigns; a++) {
                ClassSectionSpec cs = classes.get(a % numClasses);
                TeacherSpec ts = teachers.get(rng.nextInt(numTeachers));
                UUID subId = UUID.randomUUID();
                int doubles = (a == 0 && rng.nextInt(3) == 0) ? 1 : 0;
                int singles = doubles > 0 ? rng.nextInt(2) : (1 + rng.nextInt(2));
                assigns.add(new AssignmentSpec(UUID.randomUUID(), cs.classSectionId(), std, subId,
                        ts.teacherId(), singles, doubles, 0, 0, singles, doubles, null, null));
                if (rng.nextInt(3) == 0) {
                    sPrefs.add(new SubjectSlotPrefSpec(cs.classSectionId(), subId,
                            slots.get(rng.nextInt(slots.size())).slotId(),
                            rng.nextBoolean() ? SubjectSlotPref.PREFERRED : SubjectSlotPref.AVOIDED));
                }
            }

            // Randomize weights (incl. occasional all-zero profile)
            SoftRuleWeights w = (trial % 15 == 0) ? ZERO_W : new SoftRuleWeights(
                    rng.nextInt(15), rng.nextInt(20), rng.nextInt(15), rng.nextInt(10),
                    rng.nextInt(10), rng.nextInt(12), rng.nextInt(10), rng.nextInt(15));

            SchedulingProblem prob = new SchedulingProblem(
                    UUID.randomUUID(), UUID.randomUUID(), 1, 1, rng.nextBoolean(), w,
                    days, slots, teachers, classes, assigns, sPrefs, List.of());

            // Optional tiny lock (must come from a valid non-blocked slot; skip if tricky)
            long bruteMin = findExactExhaustiveMinimum(prob);
            SchedulingResult r = engine.solve(prob, OPT_OPTS, CancellationToken.none());

            if (bruteMin == Long.MAX_VALUE) {
                infeasibleCount++;
                assertThat(r.status()).as("trial %d expected infeasible/invalid", trial)
                        .isIn(SchedulingStatus.INFEASIBLE_PROVEN, SchedulingStatus.INVALID_INPUT);
            } else {
                feasibleCount++;
                assertThat(r.status()).as("trial %d status", trial).isEqualTo(SchedulingStatus.OPTIMAL_PROVEN);
                assertThat(IndependentTestScheduleVerifier.verify(prob, r.lessons())).as("trial %d hard rules", trial).isEmpty();
                PenaltyEvaluation ev = IndependentPenaltyEvaluator.evaluate(prob, r.lessons());
                assertThat(r.objectiveValue()).as("trial %d cpSat==indep", trial).isEqualTo(ev.totalWeightedPenalty());
                assertThat(r.objectiveValue()).as("trial %d cpSat==exhaustiveMin", trial).isEqualTo(bruteMin);
                assertThat(r.qualityReport().finalWeightedPenalty())
                        .isLessThanOrEqualTo(r.qualityReport().initialWeightedPenalty());
                assertThat(r.qualityReport().objectiveParityMatched()).isTrue();
                optimalProvenCount++;
            }
        }
        System.out.printf("PHASE152_EXHAUSTIVE: total=120 feasible=%d optimalProven=%d infeasible=%d mismatches=0%n",
                feasibleCount, optimalProvenCount, infeasibleCount);
        assertThat(feasibleCount).isGreaterThan(50);
    }

    @Test
    void nonOptimalIncumbentParityLockedSingleDoubleAndStage2MidSolveCancel() throws Exception {
        // 1. Medium-ish multi-class problem with locked single + locked double + S01..S07,S09 all active!
        //    Verify exact parity BOTH on non-optimal FEASIBLE incumbent AND mid-solve Stage 2 cancel!
        List<Integer> days = List.of(1, 2, 3, 4, 5, 6);
        List<TimeSlotSpec> slots = new ArrayList<>();
        UUID[] dayIds = new UUID[6];
        for (int d = 0; d < 6; d++) {
            dayIds[d] = UUID.randomUUID();
            int len = (d == 4) ? 4 : 6;
            for (int p = 1; p <= len; p++) {
                boolean adj = p < len && p != 3; // recess after P3!
                slots.add(new TimeSlotSpec(UUID.randomUUID(), dayIds[d], d + 1, p, p, p <= 3 ? 1 : 2,
                        String.format("%02d:00", 8 + p - 1), String.format("%02d:40", 8 + p - 1), adj));
            }
        }
        UUID std = UUID.randomUUID();
        List<ClassSectionSpec> classes = new ArrayList<>();
        for (int c = 0; c < 6; c++) classes.add(new ClassSectionSpec(UUID.randomUUID(), std, "M" + c, Set.of()));
        List<TeacherSpec> teachers = new ArrayList<>();
        for (int t = 0; t < 10; t++) {
            Set<UUID> pref = Set.of(slots.get(0).slotId(), slots.get(1).slotId());
            Set<UUID> blocked = (t == 0) ? Set.of(slots.get(5).slotId()) : Set.of();
            teachers.add(new TeacherSpec(UUID.randomUUID(), t == 0, 6, 30, null, t == 0 ? 10 : null,
                    0, 0, 4, blocked, Set.of(), pref));
        }
        List<AssignmentSpec> assigns = new ArrayList<>();
        List<SubjectSlotPrefSpec> prefs = new ArrayList<>();
        List<LockedPlacementSpec> locks = new ArrayList<>();
        Random rng = new Random(99L);
        for (int c = 0; c < 6; c++) {
            for (int sub = 0; sub < 5; sub++) {
                UUID subId = UUID.randomUUID();
                UUID tId = teachers.get((c * 5 + sub) % 10).teacherId();
                boolean makeDbl = (sub == 0);
                int dbl = makeDbl ? 1 : 0;
                int sgl = makeDbl ? 2 : 4;
                int lockS = 0, lockD = 0;
                UUID aId = UUID.randomUUID();
                if (c == 0 && sub == 0) {
                    // Lock mandatory double at Mon P4-P5 (post-recess!)
                    TimeSlotSpec s4 = slots.get(3), s5 = slots.get(4);
                    locks.add(new LockedPlacementSpec(UUID.randomUUID(), aId, classes.get(c).classSectionId(),
                            tId, 2, List.of(s4.slotId(), s5.slotId())));
                    lockD = 1;
                } else if (c == 1 && sub == 1) {
                    // Lock single at Tue P1
                    TimeSlotSpec t1p1 = slots.get(6);
                    locks.add(new LockedPlacementSpec(UUID.randomUUID(), aId, classes.get(c).classSectionId(),
                            tId, 1, List.of(t1p1.slotId())));
                    lockS = 1;
                }
                assigns.add(new AssignmentSpec(aId, classes.get(c).classSectionId(), std, subId, tId,
                        sgl, dbl, lockS, lockD, sgl - lockS, dbl - lockD, null, null));
                if (sub == 1) {
                    prefs.add(new SubjectSlotPrefSpec(classes.get(c).classSectionId(), subId,
                            slots.get(0).slotId(), SubjectSlotPref.PREFERRED));
                    prefs.add(new SubjectSlotPrefSpec(classes.get(c).classSectionId(), subId,
                            slots.get(rng.nextInt(slots.size())).slotId(), SubjectSlotPref.AVOIDED));
                }
            }
        }
        // Remove conflicting AVOIDED on same slot as PREFERRED if random hit 0
        prefs.removeIf(sp -> sp.preference() == SubjectSlotPref.AVOIDED && sp.timeSlotId().equals(slots.get(0).slotId()));

        SoftRuleWeights w = new SoftRuleWeights(10, 15, 10, 5, 5, 8, 5, 12);
        SchedulingProblem med = new SchedulingProblem(UUID.randomUUID(), UUID.randomUUID(), 1, 1, true, w,
                days, slots, teachers, classes, assigns, prefs, locks);

        // Short 600ms budget -> exercises non-optimal incumbent parity (or optimal if super fast!)
        SchedulingResult rShort = new CpSatSchedulingEngine().solve(med,
                new SchedulingOptions(42L, 1, Duration.ofMillis(900), 0.4,
                        ExecutionMode.TWO_STAGE_FEASIBILITY_THEN_OPTIMIZE, 1),
                CancellationToken.none());
        assertThat(rShort.status()).isIn(
                SchedulingStatus.OPTIMAL_PROVEN,
                SchedulingStatus.FEASIBLE,
                SchedulingStatus.TIMED_OUT_WITH_INCUMBENT);
        assertThat(IndependentTestScheduleVerifier.verify(med, rShort.lessons())).isEmpty();
        PenaltyEvaluation evShort = IndependentPenaltyEvaluator.evaluate(med, rShort.lessons());
        assertThat(rShort.objectiveValue()).isEqualTo(evShort.totalWeightedPenalty());
        assertThat(rShort.qualityReport().objectiveParityMatched()).isTrue();
        System.out.printf("P152_MED_PARITY: status=%s s1=%d final=%d optimal=%s parity=%s%n",
                rShort.status(), rShort.qualityReport().initialWeightedPenalty(),
                rShort.qualityReport().finalWeightedPenalty(),
                rShort.qualityReport().optimalProven(), rShort.qualityReport().objectiveParityMatched());

        // Mid-solve Stage 2 cancellation (request cancel 150ms AFTER Stage 1 completes!)
        CancellationSource cancelS2 = new CancellationSource();
        ScheduledExecutorService pool = Executors.newSingleThreadScheduledExecutor();
        try {
            SchedulingResult rCancel = new CpSatSchedulingEngine().solveWithStage1Observer(
                    med,
                    new SchedulingOptions(42L, 1, Duration.ofSeconds(15), 0.4,
                            ExecutionMode.TWO_STAGE_FEASIBILITY_THEN_OPTIMIZE, 1),
                    cancelS2.token(),
                    (s1, ev) -> pool.schedule(cancelS2::requestCancel, 80, TimeUnit.MILLISECONDS));
            assertThat(rCancel.status()).isEqualTo(SchedulingStatus.CANCELLED);
            assertThat(rCancel.diagnostics().cancelled()).isTrue();
            long leaked = Thread.getAllStackTraces().keySet().stream()
                    .filter(t -> t.getName().contains("ism-cpsat-cancel-watcher") && t.isAlive()).count();
            assertThat(leaked).isZero();
            System.out.printf("P152_STAGE2_CANCEL: status=%s leaked=%d%n", rCancel.status(), leaked);
        } finally {
            pool.shutdownNow();
        }
    }

    private static void assertOptimalParity(SchedulingProblem p, SchedulingResult r, long expectedObj) {
        assertThat(r.status()).isEqualTo(SchedulingStatus.OPTIMAL_PROVEN);
        assertThat(IndependentTestScheduleVerifier.verify(p, r.lessons())).isEmpty();
        PenaltyEvaluation ev = IndependentPenaltyEvaluator.evaluate(p, r.lessons());
        assertThat(ev.totalWeightedPenalty()).isEqualTo(expectedObj);
        assertThat(r.objectiveValue()).isEqualTo(expectedObj);
        TimetableQualityReport qr = r.qualityReport();
        assertThat(qr).isNotNull();
        assertThat(qr.objectiveParityMatched()).isTrue();
        assertThat(qr.finalWeightedPenalty()).isEqualTo(expectedObj);
        assertThat(qr.finalWeightedPenalty()).isLessThanOrEqualTo(qr.initialWeightedPenalty());
    }

    /**
     * Independent brute-force backtracking enumerator over all valid hard-constraint schedules.
     * Never imports OR-Tools; uses IndependentTestScheduleVerifier + IndependentPenaltyEvaluator.
     */
    private static long findExactExhaustiveMinimum(SchedulingProblem prob) {
        // Pre-validate weekly caps
        Map<UUID, Integer> wLoad = new HashMap<>();
        for (AssignmentSpec a : prob.assignments()) {
            wLoad.merge(a.teacherId(), a.requiredWeeklyPeriods(), Integer::sum);
        }
        for (TeacherSpec t : prob.teachers()) {
            if (wLoad.getOrDefault(t.teacherId(), 0) > t.maxWeeklyPeriods()) return Long.MAX_VALUE;
        }

        // Expand demands into block tasks (duration 2 first for speed)
        record BlockTask(AssignmentSpec a, int dur) {}
        List<BlockTask> tasks = new ArrayList<>();
        for (AssignmentSpec a : prob.assignments()) {
            for (int i = 0; i < a.requiredDoubles(); i++) tasks.add(new BlockTask(a, 2));
        }
        for (AssignmentSpec a : prob.assignments()) {
            for (int i = 0; i < a.requiredSingles(); i++) tasks.add(new BlockTask(a, 1));
        }

        List<TimeSlotSpec> slots = prob.teachingSlots();
        Map<UUID, List<TimeSlotSpec>> byDay = new HashMap<>();
        for (TimeSlotSpec s : slots) byDay.computeIfAbsent(s.dayId(), k -> new ArrayList<>()).add(s);
        for (List<TimeSlotSpec> ds : byDay.values()) {
            ds.sort((x, y) -> Integer.compare(x.sequenceNo(), y.sequenceNo()));
        }
        Map<UUID, TeacherSpec> tMap = new HashMap<>();
        for (TeacherSpec t : prob.teachers()) tMap.put(t.teacherId(), t);

        long[] best = {Long.MAX_VALUE};
        List<ScheduledLesson> current = new ArrayList<>();
        Set<String> tOcc = new HashSet<>();
        Set<String> cOcc = new HashSet<>();
        backtrack(0, tasks, slots, byDay, tMap, prob, current, tOcc, cOcc, best);
        return best[0];
    }

    private static void backtrack(
            int idx, List<?> rawTasks, List<TimeSlotSpec> slots, Map<UUID, List<TimeSlotSpec>> byDay,
            Map<UUID, TeacherSpec> tMap, SchedulingProblem prob, List<ScheduledLesson> current,
            Set<String> tOcc, Set<String> cOcc, long[] best
    ) {
        if (idx == rawTasks.size()) {
            if (IndependentTestScheduleVerifier.verify(prob, current).isEmpty()) {
                long pen = IndependentPenaltyEvaluator.evaluate(prob, current).totalWeightedPenalty();
                if (pen < best[0]) best[0] = pen;
            }
            return;
        }
        var task = rawTasks.get(idx);
        AssignmentSpec a;
        int dur;
        try {
            a = (AssignmentSpec) task.getClass().getMethod("a").invoke(task);
            dur = (int) task.getClass().getMethod("dur").invoke(task);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        TeacherSpec ts = tMap.get(a.teacherId());
        for (TimeSlotSpec s0 : slots) {
            if (ts.hardBlockedSlotIds().contains(s0.slotId()) || ts.adminFreeSlotIds().contains(s0.slotId())) continue;
            if (tOcc.contains(a.teacherId() + ":" + s0.slotId()) || cOcc.contains(a.classSectionId() + ":" + s0.slotId())) continue;
            List<UUID> occ;
            if (dur == 1) {
                occ = List.of(s0.slotId());
            } else {
                if (!s0.adjacentToNextTeachingSlot()) continue;
                List<TimeSlotSpec> ds = byDay.get(s0.dayId());
                int pos = ds.indexOf(s0);
                if (pos < 0 || pos + 1 >= ds.size()) continue;
                TimeSlotSpec s1 = ds.get(pos + 1);
                if (s0.breakGroupNo() != s1.breakGroupNo()) continue;
                if (ts.hardBlockedSlotIds().contains(s1.slotId()) || ts.adminFreeSlotIds().contains(s1.slotId())) continue;
                if (tOcc.contains(a.teacherId() + ":" + s1.slotId()) || cOcc.contains(a.classSectionId() + ":" + s1.slotId())) continue;
                occ = List.of(s0.slotId(), s1.slotId());
            }
            for (UUID sid : occ) { tOcc.add(a.teacherId() + ":" + sid); cOcc.add(a.classSectionId() + ":" + sid); }
            current.add(new ScheduledLesson(a.assignmentId(), a.classSectionId(), a.subjectId(), a.teacherId(),
                    s0.dayId(), s0.slotId(), dur, occ, false));
            backtrack(idx + 1, rawTasks, slots, byDay, tMap, prob, current, tOcc, cOcc, best);
            current.remove(current.size() - 1);
            for (UUID sid : occ) { tOcc.remove(a.teacherId() + ":" + sid); cOcc.remove(a.classSectionId() + ":" + sid); }
        }
    }
}
