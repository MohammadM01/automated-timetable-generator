package io.github.mohammadm01.ismtimetables;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mohammadm01.ismtimetables.scheduler.domain.CancellationToken;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ExecutionMode;
import io.github.mohammadm01.ismtimetables.scheduler.domain.IndependentScheduleValidator;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduleValidationResult;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingOptions;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.AssignmentSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.ClassSectionSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.LockedPlacementSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.RoomRequirementSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.RoomSoftWeights;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.RoomSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingResult;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SoftConstraintId;
import io.github.mohammadm01.ismtimetables.scheduler.infrastructure.ortools.CpSatSchedulingEngine;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

/**
 * Phase F16.7 — Verifies all solver optimization invariants (global deadline, exact independent
 * penalty parity, teacher/class/double/locked/room constraints, cancellation, timeout &amp; best-solution
 * preservation) and runs apples-to-apples 30s vs 45s benchmarks across 3 seeds.
 */
class PhaseF167SolverInvariantsAndBenchmarkTest {

    @Test
    void optimizationPreservesInvariantsDeadlineRoomsLocksAndCancellation() {
        SchedulingProblem base = PhaseF166SolverBenchmarkTest.buildExactBellProblem();
        CpSatSchedulingEngine engine = new CpSatSchedulingEngine();

        // 1. Add 4 locked single lessons (Mon P1, Mon P6 after lunch, Fri P1, Fri P5)
        var monP1 = base.teachingSlots().stream().filter(s -> s.dayOfWeek() == 1 && s.teachingSequenceNo() == 1).findFirst().orElseThrow();
        var monP6 = base.teachingSlots().stream().filter(s -> s.dayOfWeek() == 1 && s.teachingSequenceNo() == 6).findFirst().orElseThrow();
        var friP1 = base.teachingSlots().stream().filter(s -> s.dayOfWeek() == 5 && s.teachingSequenceNo() == 1).findFirst().orElseThrow();
        var friP5 = base.teachingSlots().stream().filter(s -> s.dayOfWeek() == 5 && s.teachingSequenceNo() == 5).findFirst().orElseThrow();
        var lockSlots = List.of(monP1, monP6, friP1, friP5);

        Set<UUID> seenCls = new HashSet<>();
        Set<UUID> seenT = new HashSet<>();
        Map<UUID, UUID> lockedSlotByAsg = new HashMap<>();
        List<LockedPlacementSpec> locks = new ArrayList<>();
        for (AssignmentSpec a : base.assignments()) {
            if (a.remainingSingles() >= 2 && seenCls.add(a.classSectionId()) && seenT.add(a.teacherId())) {
                var slot = lockSlots.get(locks.size());
                locks.add(new LockedPlacementSpec(
                        UUID.nameUUIDFromBytes(("lk-" + locks.size()).getBytes()),
                        a.assignmentId(), a.classSectionId(), a.teacherId(), 1, List.of(slot.slotId())
                ));
                lockedSlotByAsg.put(a.assignmentId(), slot.slotId());
                if (locks.size() == 4) break;
            }
        }
        assertThat(locks).hasSize(4);

        List<AssignmentSpec> lockedAssignments = base.assignments().stream()
                .map(a -> lockedSlotByAsg.containsKey(a.assignmentId())
                        ? new AssignmentSpec(
                                a.assignmentId(), a.classSectionId(), a.standardId(), a.subjectId(), a.teacherId(),
                                a.requiredSingles(), a.requiredDoubles(),
                                a.lockedSingles() + 1, a.lockedDoubles(),
                                a.remainingSingles() - 1, a.remainingDoubles(),
                                a.dailyMaxPeriods(), a.minDistinctDays(), a.roomRequirement())
                        : a)
                .toList();

        SchedulingProblem lockedProblem = new SchedulingProblem(
                base.schoolId(), base.academicYearId(), base.schedulingConfigRevision(), base.calendarRevision(),
                base.breakResetsConsecutive(), base.softWeights(), base.workingDaysOfWeek(), base.teachingSlots(),
                base.teachers(), base.classes(), lockedAssignments, List.of(), locks
        );

        long t0 = System.nanoTime();
        SchedulingResult lockedRes = engine.solve(lockedProblem, new SchedulingOptions(
                42L, 2, Duration.ofSeconds(10), 0.30, ExecutionMode.TWO_STAGE_FEASIBILITY_THEN_OPTIMIZE, 1
        ), CancellationToken.none());
        long lockedMs = (System.nanoTime() - t0) / 1_000_000L;
        assertThat(lockedMs).as("Global deadline must be respected with bounded margin").isLessThan(18_000L);
        assertThat(lockedRes.status().name()).isIn("FEASIBLE", "OPTIMAL_PROVEN", "TIMED_OUT_WITH_INCUMBENT");
        ScheduleValidationResult lockedVal = IndependentScheduleValidator.validate(lockedProblem, lockedRes.lessons());
        assertThat(lockedVal.valid()).as("Violations: %s", lockedVal.violations()).isTrue();
        assertThat(lockedVal.hardViolationCount()).isZero();
        if (lockedRes.qualityReport() != null) {
            assertThat(lockedRes.qualityReport().finalWeightedPenalty())
                    .as("Stage 2 must preserve or improve Stage 1 solution")
                    .isLessThanOrEqualTo(lockedRes.qualityReport().initialWeightedPenalty());
            assertThat(lockedRes.qualityReport().finalWeightedPenalty())
                    .as("Independent penalty parity must be exact")
                    .isEqualTo(lockedVal.penaltyEvaluation().totalWeightedPenalty());
        }

        int totalPeriods = lockedRes.lessons().stream().mapToInt(l -> l.durationPeriods()).sum();
        long doubleCount = lockedRes.lessons().stream().filter(l -> l.durationPeriods() == 2).count();
        assertThat(totalPeriods).isEqualTo(1096);
        assertThat(doubleCount).isEqualTo(69L);
        for (LockedPlacementSpec lk : locks) {
            boolean found = lockedRes.lessons().stream()
                    .anyMatch(l -> l.assignmentId().equals(lk.assignmentId())
                            && l.occupiedSlotIds().equals(lk.occupiedSlotIds()));
            assertThat(found).as("Locked lesson %s must be placed exactly at requested slot", lk.lockId()).isTrue();
        }
        System.out.printf("F167_INV_LOCKS ok ms=%d s1Pen=%d finalPen=%d gaps=%d%n",
                lockedMs,
                lockedRes.qualityReport().initialWeightedPenalty(),
                lockedVal.penaltyEvaluation().totalWeightedPenalty(),
                lockedVal.penaltyEvaluation().rawPenaltyOf(SoftConstraintId.CON_S02));

        // 2. Room-enabled scheduling (22 classrooms + 4 computer labs = 26 rooms; polisher safely bypassed)
        List<RoomSpec> rooms = new ArrayList<>();
        List<ClassSectionSpec> roomClasses = new ArrayList<>();
        for (int i = 0; i < base.classes().size(); i++) {
            ClassSectionSpec c = base.classes().get(i);
            UUID rid = UUID.nameUUIDFromBytes(("rm-cls-" + i).getBytes());
            rooms.add(new RoomSpec(rid, "R" + (i + 1), "REGULAR_CLASSROOM", "Main", "Ground", 45, Set.of(), true, Set.of(), Set.of()));
            roomClasses.add(new ClassSectionSpec(c.classSectionId(), c.standardId(), c.displayName(), c.unavailableSlotIds(), 35, rid, Set.of()));
        }
        for (int i = 0; i < 4; i++) {
            UUID lid = UUID.nameUUIDFromBytes(("rm-lab-" + i).getBytes());
            rooms.add(new RoomSpec(lid, "LAB" + (i + 1), "COMPUTER_LAB", "Science", "First", 45, Set.of("PC"), true, Set.of(), Set.of()));
        }
        UUID computerId = UUID.nameUUIDFromBytes("subj-COMPUTER".getBytes());
        RoomRequirementSpec compReq = new RoomRequirementSpec("COMPUTER_LAB", Set.of("PC"), null, null, false, true);
        List<AssignmentSpec> roomAssigns = base.assignments().stream()
                .map(a -> a.subjectId().equals(computerId)
                        ? new AssignmentSpec(
                                a.assignmentId(), a.classSectionId(), a.standardId(), a.subjectId(), a.teacherId(),
                                a.requiredSingles(), a.requiredDoubles(), a.lockedSingles(), a.lockedDoubles(),
                                a.remainingSingles(), a.remainingDoubles(), a.dailyMaxPeriods(), a.minDistinctDays(), compReq)
                        : a)
                .toList();

        SchedulingProblem roomProblem = new SchedulingProblem(
                base.schoolId(), base.academicYearId(), base.schedulingConfigRevision(), base.calendarRevision(),
                base.breakResetsConsecutive(), base.softWeights(), base.workingDaysOfWeek(), base.teachingSlots(),
                base.teachers(), roomClasses, roomAssigns, List.of(), List.of(),
                true, rooms, new RoomSoftWeights(5, 3, 2, 4, 2)
        );
        long r0 = System.nanoTime();
        SchedulingResult roomRes = engine.solve(roomProblem, new SchedulingOptions(
                42L, 2, Duration.ofSeconds(15), 0.30, ExecutionMode.TWO_STAGE_FEASIBILITY_THEN_OPTIMIZE, 1
        ), CancellationToken.none());
        long roomMs = (System.nanoTime() - r0) / 1_000_000L;
        assertThat(roomRes.status().name()).isIn("FEASIBLE", "OPTIMAL_PROVEN", "TIMED_OUT_WITH_INCUMBENT");
        ScheduleValidationResult roomVal = IndependentScheduleValidator.validate(roomProblem, roomRes.lessons());
        assertThat(roomVal.valid()).as("Room violations: %s", roomVal.violations()).isTrue();
        assertThat(roomVal.hardViolationCount()).isZero();
        System.out.printf("F167_INV_ROOMS ok ms=%d finalPen=%d%n", roomMs, roomVal.penaltyEvaluation().totalWeightedPenalty());

        // 3. Cooperative cancellation mid-solve returns promptly
        AtomicBoolean cancelled = new AtomicBoolean(false);
        CancellationToken token = cancelled::get;
        var exec = Executors.newSingleThreadScheduledExecutor();
        exec.schedule(() -> cancelled.set(true), 250, TimeUnit.MILLISECONDS);
        long c0 = System.nanoTime();
        try {
            SchedulingResult cancelRes = engine.solve(base, new SchedulingOptions(
                    42L, 2, Duration.ofSeconds(30), 0.30, ExecutionMode.TWO_STAGE_FEASIBILITY_THEN_OPTIMIZE, 1
            ), token);
            long cancelMs = (System.nanoTime() - c0) / 1_000_000L;
            assertThat(cancelMs).as("Cancellation must stop promptly").isLessThan(12_000L);
            if (!cancelRes.lessons().isEmpty()) {
                assertThat(IndependentScheduleValidator.validate(base, cancelRes.lessons()).valid()).isTrue();
            }
            System.out.printf("F167_INV_CANCEL status=%s ms=%d lessons=%d%n",
                    cancelRes.status(), cancelMs, cancelRes.lessons().size());
        } finally {
            exec.shutdownNow();
        }
    }

    @Test
    void benchmark30sVs45sAcrossThreeSeeds() {
        SchedulingProblem problem = PhaseF166SolverBenchmarkTest.buildExactBellProblem();
        CpSatSchedulingEngine engine = new CpSatSchedulingEngine();
        long[] seeds = {42L, 101L, 777L};
        int[] budgets = {30, 45};

        for (int budgetSec : budgets) {
            double sumGaps = 0;
            double sumPen = 0;
            double sumMaxGap = 0;
            int feasible = 0;
            for (long seed : seeds) {
                long memBefore = usedMb();
                long t0 = System.nanoTime();
                SchedulingResult res = engine.solve(problem, new SchedulingOptions(
                        seed, 2, Duration.ofSeconds(budgetSec), 0.30,
                        ExecutionMode.TWO_STAGE_FEASIBILITY_THEN_OPTIMIZE, 1
                ), CancellationToken.none());
                long ms = (System.nanoTime() - t0) / 1_000_000L;
                long memDelta = Math.max(0L, usedMb() - memBefore);

                assertThat(res.status().name()).isIn("FEASIBLE", "OPTIMAL_PROVEN", "TIMED_OUT_WITH_INCUMBENT");
                ScheduleValidationResult val = IndependentScheduleValidator.validate(problem, res.lessons());
                assertThat(val.valid()).isTrue();
                assertThat(val.hardViolationCount()).isZero();

                var eval = val.penaltyEvaluation();
                long gaps = eval.rawPenaltyOf(SoftConstraintId.CON_S02);
                int maxGap = eval.internalGapsByTeacher().values().stream().mapToInt(Integer::intValue).max().orElse(0);
                double avgGap = eval.internalGapsByTeacher().values().stream().mapToInt(Integer::intValue).average().orElse(0.0);
                long s1Pen = res.qualityReport() != null ? res.qualityReport().initialWeightedPenalty() : eval.totalWeightedPenalty();
                assertThat(eval.totalWeightedPenalty()).isLessThanOrEqualTo(s1Pen);

                System.out.printf(
                        "F167_BENCH budget=%ds seed=%d status=%s hardViol=%d s1Pen=%d finalPen=%d gaps=%d avgGap=%.2f maxGap=%d bal=%d sameDay=%d adj=%d ms=%d memDeltaMb=%d%n",
                        budgetSec, seed, res.status(), val.hardViolationCount(), s1Pen, eval.totalWeightedPenalty(),
                        gaps, avgGap, maxGap,
                        eval.rawPenaltyOf(SoftConstraintId.CON_S01),
                        eval.rawPenaltyOf(SoftConstraintId.CON_S03),
                        eval.rawPenaltyOf(SoftConstraintId.CON_S09),
                        ms, memDelta
                );
                sumGaps += gaps;
                sumPen += eval.totalWeightedPenalty();
                sumMaxGap += maxGap;
                feasible++;
            }
            System.out.printf("F167_BENCH_AVG budget=%ds feasible=%d/%d avgGaps=%.1f avgPen=%.1f avgMaxGap=%.1f%n",
                    budgetSec, feasible, seeds.length, sumGaps / seeds.length, sumPen / seeds.length, sumMaxGap / seeds.length);
        }
    }

    private static long usedMb() {
        Runtime rt = Runtime.getRuntime();
        return (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);
    }
}
