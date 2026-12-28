package io.github.mohammadm01.ismtimetables.schoolconfig.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mohammadm01.ismtimetables.schoolconfig.domain.LockedLessonValidator.AssignmentDemandBalance;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.LockedLessonValidator.AssignmentMeta;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.LockedLessonValidator.CalendarDaySlots;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.LockedLessonValidator.LockInput;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.LockedLessonValidator.LockReconciliationResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.LockedLessonValidator.ResidualIntersectionResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.LockedLessonValidator.SlotRef;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.LockedLessonValidator.TeacherMeta;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingInputSnapshot.AssignmentSnapshot;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingInputSnapshot.ClassSnapshot;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingInputSnapshot.LockedLessonSnapshot;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingInputSnapshot.SlotSnapshot;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingInputSnapshot.SubjectSlotPrefSnapshot;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingInputSnapshot.TeacherSnapshot;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeacherCapacityCalculator.PolicyInput;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeacherCapacityCalculator.ResidualCapacityResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeacherCapacityCalculator.ResidualDayInput;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeacherCapacityCalculator.ResidualSlotInput;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Phase 14.2 pure domain verification suite:
 * adjacency matrix (both breakResetsConsecutive modes), residual capacity Cases A–G,
 * exhaustive brute-force DP cross-check, locked demand accounting, and snapshot deep immutability.
 */
class Phase142AdjacencyResidualAndSnapshotUnitTest {

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void adjacencyMatrixScenarios1To6EnforcedIndependentlyOfBreakResetPolicy(boolean breakResets) {
        UUID dMon = UUID.randomUUID();
        UUID dTue = UUID.randomUUID();

        // Scenario 1: P1 09:00-09:40, P2 09:40-10:20 (same working day, same breakGroup 1) -> PERMITTED
        SlotRef s1p1 = new SlotRef(UUID.randomUUID(), dMon, 1, true, 1, 1, SlotType.TEACHING);
        SlotRef s1p2 = new SlotRef(UUID.randomUUID(), dMon, 1, true, 2, 1, SlotType.TEACHING);
        assertThat(LockedLessonValidator.resolveOccupiedSlots(
                s1p1.slotId(), 2, Map.of(s1p1.slotId(), s1p1, s1p2.slotId(), s1p2),
                Map.of(dMon, List.of(s1p1, s1p2)))).containsExactly(s1p1, s1p2);

        // Scenario 2: P1, RECESS, P2 (breakGroup 1 vs 2) -> REJECTED regardless of breakResets!
        SlotRef s2rec = new SlotRef(UUID.randomUUID(), dMon, 1, true, 2, 1, SlotType.RECESS);
        SlotRef s2p2 = new SlotRef(UUID.randomUUID(), dMon, 1, true, 3, 2, SlotType.TEACHING);
        assertThatThrownBy(() -> LockedLessonValidator.resolveOccupiedSlots(
                s1p1.slotId(), 2,
                Map.of(s1p1.slotId(), s1p1, s2rec.slotId(), s2rec, s2p2.slotId(), s2p2),
                Map.of(dMon, List.of(s1p1, s2rec, s2p2))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("break");

        // Scenario 3: P1 09:00-09:40, P2 10:00-10:40 (20-min gap, NO break row -> breakGroup 1 vs 2) -> REJECTED!
        assertThatThrownBy(() -> LockedLessonValidator.resolveOccupiedSlots(
                s1p1.slotId(), 2,
                Map.of(s1p1.slotId(), s1p1, s2p2.slotId(), s2p2),
                Map.of(dMon, List.of(s1p1, s2p2))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("gap");

        // Verify ClassCapacityCalculator & AssignmentFeasibilityCalculator agree on Scenario 3
        ClassCapacityCalculator.CapacityResult clsCapGap = ClassCapacityCalculator.calculate(List.of(
                new ClassCapacityCalculator.DayInput(1, true, List.of(
                        new ClassCapacityCalculator.SlotInput(1, 1, SlotType.TEACHING, false),
                        new ClassCapacityCalculator.SlotInput(2, 2, SlotType.TEACHING, false)))));
        assertThat(clsCapGap.totalMaxDisjointDoubleBlocks()).isZero();
        AssignmentFeasibilityCalculator.IntersectionResult interGap = AssignmentFeasibilityCalculator.computeIntersection(
                List.of(new AssignmentFeasibilityCalculator.DayMaskInput(1, true, List.of(
                        new AssignmentFeasibilityCalculator.SlotMaskInput(1, 1, SlotType.TEACHING, AvailabilityState.AVAILABLE, false),
                        new AssignmentFeasibilityCalculator.SlotMaskInput(2, 2, SlotType.TEACHING, AvailabilityState.AVAILABLE, false)))),
                new PolicyInput(true, 6, 30, null, null, null, null, 3),
                breakResets);
        assertThat(interGap.commonMaxDisjointDoubleBlocks()).isZero();

        // Scenario 4: Monday last period -> Tuesday first period -> REJECTED!
        SlotRef monLast = new SlotRef(UUID.randomUUID(), dMon, 1, true, 1, 1, SlotType.TEACHING);
        SlotRef tueFirst = new SlotRef(UUID.randomUUID(), dTue, 2, true, 1, 1, SlotType.TEACHING);
        assertThatThrownBy(() -> LockedLessonValidator.resolveOccupiedSlots(
                monLast.slotId(), 2,
                Map.of(monLast.slotId(), monLast, tueFirst.slotId(), tueFirst),
                Map.of(dMon, List.of(monLast), dTue, List.of(tueFirst))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("end of the working day");

        // Scenario 5: Adjacent P1, P2; P2 unavailable for teacher -> REJECTED in intersection & reconcile!
        UUID taId = UUID.randomUUID();
        UUID clsId = UUID.randomUUID();
        UUID subjId = UUID.randomUUID();
        UUID tchId = UUID.randomUUID();
        LockReconciliationResult r5 = LockedLessonValidator.reconcile(
                List.of(new CalendarDaySlots(dMon, 1, true, List.of(s1p1, s1p2))),
                breakResets,
                Map.of(taId, new AssignmentMeta(taId, clsId, subjId, tchId, 0, 1, true)),
                Map.of(tchId, new TeacherMeta(tchId, true, true, true, 6, 30, null, null, 3)),
                Map.of(),
                Map.of(tchId, Map.of(s1p2.slotId(), PreferenceType.UNAVAILABLE)),
                Map.of(), Map.of(), Map.of(),
                List.of(new LockInput(UUID.randomUUID(), taId, clsId, tchId, s1p1.slotId(), 2,
                        List.of(s1p1.slotId(), s1p2.slotId()))));
        assertThat(r5.invalidLockCount()).isEqualTo(1);
        assertThat(r5.evaluatedLocks().get(0).issues()).contains("TEACHER_HARD_UNAVAILABLE");

        // Scenario 6: Adjacent P1, P2; P2 unavailable for class -> REJECTED in intersection & reconcile!
        LockReconciliationResult r6 = LockedLessonValidator.reconcile(
                List.of(new CalendarDaySlots(dMon, 1, true, List.of(s1p1, s1p2))),
                breakResets,
                Map.of(taId, new AssignmentMeta(taId, clsId, subjId, tchId, 0, 1, true)),
                Map.of(tchId, new TeacherMeta(tchId, true, true, true, 6, 30, null, null, 3)),
                Map.of(), Map.of(), Map.of(),
                Map.of(clsId, Map.of(s1p2.slotId(), "Sports")),
                Map.of(),
                List.of(new LockInput(UUID.randomUUID(), taId, clsId, tchId, s1p1.slotId(), 2,
                        List.of(s1p1.slotId(), s1p2.slotId()))));
        assertThat(r6.invalidLockCount()).isEqualTo(1);
        assertThat(r6.evaluatedLocks().get(0).issues()).contains("CLASS_UNAVAILABLE");
    }

    @Test
    void separateLessonsAcrossBreakAndClockGapRespectBreakResetPolicy() {
        // Two independent teaching blocks (2 + [recess or gap] + 2) under maxConsec=3
        List<ResidualSlotInput> withGap = List.of(
                new ResidualSlotInput(1, 1, SlotType.TEACHING, AvailabilityState.AVAILABLE, true),
                new ResidualSlotInput(2, 1, SlotType.TEACHING, AvailabilityState.AVAILABLE, true),
                new ResidualSlotInput(3, 2, SlotType.TEACHING, AvailabilityState.AVAILABLE, true),
                new ResidualSlotInput(4, 2, SlotType.TEACHING, AvailabilityState.AVAILABLE, true));
        assertThat(TeacherCapacityCalculator.maxTotalWithFixedOccupancy(withGap, 3, true)).isEqualTo(4);
        assertThat(TeacherCapacityCalculator.maxTotalWithFixedOccupancy(withGap, 3, false)).isEqualTo(-1);
    }

    @Test
    void residualCapacityCasesAToG() {
        // CASE A: maxConsec=3, P1..P4 available, P1 & P2 locked -> at most 1 more (total 3)
        ResidualCapacityResult caseA = TeacherCapacityCalculator.calculateResidual(
                List.of(new ResidualDayInput(1, true, List.of(
                        rSlot(1, 1, true), rSlot(2, 1, true), rSlot(3, 1, false), rSlot(4, 1, false)))),
                new PolicyInput(true, 6, 30, null, null, null, null, 3), true);
        assertThat(caseA.feasible()).isTrue();
        assertThat(caseA.maxTotalWeeklyAssignable()).isEqualTo(3);
        assertThat(caseA.residualWeeklyCapacity()).isEqualTo(1);

        // CASE B: maxConsec=2, P1 & P3 locked, P2 free -> P2 creates run of 3 > 2, so remaining = 0!
        ResidualCapacityResult caseB = TeacherCapacityCalculator.calculateResidual(
                List.of(new ResidualDayInput(1, true, List.of(
                        rSlot(1, 1, true), rSlot(2, 1, false), rSlot(3, 1, true)))),
                new PolicyInput(true, 6, 30, null, null, null, null, 2), true);
        assertThat(caseB.feasible()).isTrue();
        assertThat(caseB.maxTotalWeeklyAssignable()).isEqualTo(2);
        assertThat(caseB.residualWeeklyCapacity()).isZero();

        // CASE C: maxDaily=5, locked=4 -> remaining <= 1
        ResidualCapacityResult caseC = TeacherCapacityCalculator.calculateResidual(
                List.of(new ResidualDayInput(1, true, List.of(
                        rSlot(1, 1, true), rSlot(2, 1, true), rSlot(3, 1, true),
                        rSlot(4, 1, true), rSlot(5, 1, false), rSlot(6, 1, false)))),
                new PolicyInput(true, 5, 30, null, null, null, null, null), true);
        assertThat(caseC.residualWeeklyCapacity()).isEqualTo(1);

        // CASE D: eligible=6, minFree=2, locked=3 -> remaining <= 1
        ResidualCapacityResult caseD = TeacherCapacityCalculator.calculateResidual(
                List.of(new ResidualDayInput(1, true, List.of(
                        rSlot(1, 1, true), rSlot(2, 1, true), rSlot(3, 1, true),
                        rSlot(4, 1, false), rSlot(5, 1, false), rSlot(6, 1, false)))),
                new PolicyInput(true, 6, 30, null, null, 2, null, null), true);
        assertThat(caseD.residualWeeklyCapacity()).isEqualTo(1);

        // CASE E: P1 P2 P3 P4, P2 locked -> only (P3, P4) remains => 1 disjoint double!
        UUID d1 = UUID.randomUUID();
        SlotRef p1 = new SlotRef(UUID.randomUUID(), d1, 1, true, 1, 1, SlotType.TEACHING);
        SlotRef p2 = new SlotRef(UUID.randomUUID(), d1, 1, true, 2, 1, SlotType.TEACHING);
        SlotRef p3 = new SlotRef(UUID.randomUUID(), d1, 1, true, 3, 1, SlotType.TEACHING);
        SlotRef p4 = new SlotRef(UUID.randomUUID(), d1, 1, true, 4, 1, SlotType.TEACHING);
        ResidualIntersectionResult caseE = LockedLessonValidator.computeResidualIntersection(
                List.of(new CalendarDaySlots(d1, 1, true, List.of(p1, p2, p3, p4))),
                Set.of(p2.slotId()), Set.of(), Map.of(), Map.of(), Map.of(), Map.of(),
                new TeacherMeta(UUID.randomUUID(), true, true, true, 6, 30, null, null, 4), true);
        assertThat(caseE.remainingCommonSlots()).isEqualTo(3);
        assertThat(caseE.remainingDisjointDoubleBlocks()).isEqualTo(1);

        // CASE F: Teacher & class separately have 2 free slots each, but zero common remaining slots!
        ResidualIntersectionResult caseF = LockedLessonValidator.computeResidualIntersection(
                List.of(new CalendarDaySlots(d1, 1, true, List.of(p1, p2, p3, p4))),
                Set.of(p1.slotId(), p2.slotId()),
                Set.of(p3.slotId(), p4.slotId()),
                Map.of(), Map.of(), Map.of(), Map.of(),
                new TeacherMeta(UUID.randomUUID(), true, true, true, 6, 30, null, null, 4), true);
        assertThat(caseF.remainingCommonSlots()).isZero();
        assertThat(caseF.maxRemainingAssignablePeriods()).isZero();

        // CASE G: Principal weekly max=7, daily max=2, Monday locked=2 -> Monday rem=0, weekly rem=5
        ResidualCapacityResult caseG = TeacherCapacityCalculator.calculateResidual(
                List.of(
                        new ResidualDayInput(1, true, List.of(rSlot(1, 1, true), rSlot(2, 1, true), rSlot(3, 1, false))),
                        new ResidualDayInput(2, true, List.of(rSlot(1, 1, false), rSlot(2, 1, false), rSlot(3, 1, false))),
                        new ResidualDayInput(3, true, List.of(rSlot(1, 1, false), rSlot(2, 1, false), rSlot(3, 1, false))),
                        new ResidualDayInput(4, true, List.of(rSlot(1, 1, false), rSlot(2, 1, false), rSlot(3, 1, false)))),
                new PolicyInput(true, 2, 7, null, null, null, null, 2), true);
        assertThat(caseG.feasible()).isTrue();
        assertThat(caseG.dailyCapacities().get(0).maxRemainingAssignable()).isZero();
        assertThat(caseG.residualWeeklyCapacity()).isEqualTo(5);
    }

    @Test
    void bruteForceCrossChecks300RandomResidualPatterns() {
        Random rng = new Random(142_2026L);
        int checked = 0;
        for (int trial = 0; trial < 300; trial++) {
            int n = 1 + rng.nextInt(8);
            List<ResidualSlotInput> slots = new ArrayList<>(n);
            int bg = 1;
            int lockedCount = 0;
            int eligibleCount = 0;
            for (int i = 0; i < n; i++) {
                int roll = rng.nextInt(10);
                if (roll == 0) {
                    slots.add(new ResidualSlotInput(i + 1, bg, SlotType.RECESS, AvailabilityState.UNAVAILABLE, false));
                    bg++;
                } else {
                    if (i > 0 && rng.nextInt(6) == 0) {
                        bg++; // unmodeled clock gap!
                    }
                    int sRoll = rng.nextInt(10);
                    if (sRoll < 2) {
                        slots.add(new ResidualSlotInput(i + 1, bg, SlotType.TEACHING, AvailabilityState.UNAVAILABLE, false));
                    } else if (sRoll < 5) {
                        slots.add(new ResidualSlotInput(i + 1, bg, SlotType.TEACHING, AvailabilityState.AVAILABLE, true));
                        lockedCount++;
                        eligibleCount++;
                    } else {
                        slots.add(new ResidualSlotInput(i + 1, bg, SlotType.TEACHING, AvailabilityState.AVAILABLE, false));
                        eligibleCount++;
                    }
                }
            }
            Integer maxConsec = rng.nextBoolean() ? (1 + rng.nextInt(4)) : null;
            int minFree = rng.nextInt(4);
            int maxDaily = 1 + rng.nextInt(6);
            boolean breakResets = rng.nextBoolean();

            int bruteTotal = bruteForceMaxTotal(slots, maxConsec, breakResets);
            int dpTotal = TeacherCapacityCalculator.maxTotalWithFixedOccupancy(slots, maxConsec, breakResets);
            assertThat(dpTotal)
                    .as("trial=%d n=%d maxConsec=%s breakResets=%s slots=%s", trial, n, maxConsec, breakResets, slots)
                    .isEqualTo(bruteTotal);

            ResidualCapacityResult res = TeacherCapacityCalculator.calculateResidual(
                    List.of(new ResidualDayInput(1, true, slots)),
                    new PolicyInput(true, maxDaily, 20, null, null, minFree, null, maxConsec),
                    breakResets);
            int freeCap = minFree > eligibleCount ? 0 : (eligibleCount - minFree);
            boolean expectedFeas = bruteTotal >= lockedCount && lockedCount <= maxDaily && lockedCount <= freeCap;
            int expectedRem = expectedFeas ? Math.max(0, Math.min(maxDaily, Math.min(freeCap, bruteTotal)) - lockedCount) : 0;
            assertThat(res.feasible()).isEqualTo(expectedFeas);
            assertThat(res.residualWeeklyCapacity()).isEqualTo(expectedRem);
            checked++;
        }
        assertThat(checked).isEqualTo(300);
    }

    @Test
    void lockedDemandAccountingAndSnapshotDeepImmutability() {
        // Science 7 = 3 singles + 2 doubles; lock 1 single + 1 double => 3 locked, 4 remaining
        UUID d1 = UUID.randomUUID();
        SlotRef p1 = new SlotRef(UUID.randomUUID(), d1, 1, true, 1, 1, SlotType.TEACHING);
        SlotRef p2 = new SlotRef(UUID.randomUUID(), d1, 1, true, 2, 1, SlotType.TEACHING);
        SlotRef p3 = new SlotRef(UUID.randomUUID(), d1, 1, true, 3, 2, SlotType.TEACHING);
        UUID ta = UUID.randomUUID();
        UUID cls = UUID.randomUUID();
        UUID subj = UUID.randomUUID();
        UUID tch = UUID.randomUUID();
        LockReconciliationResult rec = LockedLessonValidator.reconcile(
                List.of(new CalendarDaySlots(d1, 1, true, List.of(p1, p2, p3))), true,
                Map.of(ta, new AssignmentMeta(ta, cls, subj, tch, 3, 2, true)),
                Map.of(tch, new TeacherMeta(tch, true, true, true, 6, 30, null, null, 4)),
                Map.of(), Map.of(), Map.of(), Map.of(), Map.of(),
                List.of(
                        new LockInput(UUID.randomUUID(), ta, cls, tch, p1.slotId(), 2, List.of(p1.slotId(), p2.slotId())),
                        new LockInput(UUID.randomUUID(), ta, cls, tch, p3.slotId(), 1, List.of(p3.slotId()))));
        AssignmentDemandBalance bal = rec.demandByAssignment().get(ta);
        assertThat(bal.lockedSingles()).isEqualTo(1);
        assertThat(bal.lockedDoubles()).isEqualTo(1);
        assertThat(bal.lockedPeriods()).isEqualTo(3);
        assertThat(bal.remainingSingles()).isEqualTo(2);
        assertThat(bal.remainingDoubles()).isEqualTo(1);
        assertThat(bal.remainingPeriods()).isEqualTo(4);
        assertThat(bal.lockedPeriods() + bal.remainingPeriods()).isEqualTo(7);

        // Deep immutability: mutating source lists does NOT affect snapshot; snapshot lists throw UnsupportedOperationException
        List<Integer> days = new ArrayList<>(List.of(1, 2));
        List<UUID> blocked = new ArrayList<>(List.of(p1.slotId()));
        List<UUID> adminFree = new ArrayList<>(List.of(p2.slotId()));
        List<UUID> pref = new ArrayList<>(List.of(p3.slotId()));
        List<UUID> occ = new ArrayList<>(List.of(p1.slotId(), p2.slotId()));
        List<String> issues = new ArrayList<>(List.of("issue-1"));

        SchedulingInputSnapshot snap = new SchedulingInputSnapshot(
                UUID.randomUUID(), UUID.randomUUID(), 5, 2, true,
                SchedulingRulesPolicy.DEFAULT_WEIGHTS, "Balanced", 1,
                days,
                new ArrayList<>(List.of(new SlotSnapshot(p1.slotId(), d1, 1, 1, 1, 1, "08:00", "08:40", true))),
                new ArrayList<>(List.of(new TeacherSnapshot(tch, true, 2, 7, null, null, 0, 0, 2, 7, blocked, adminFree, pref))),
                new ArrayList<>(List.of(new ClassSnapshot(cls, UUID.randomUUID(), "V-G1", 50, new ArrayList<>(List.of(p3.slotId()))))),
                new ArrayList<>(List.of(new AssignmentSnapshot(ta, cls, UUID.randomUUID(), subj, tch, 3, 2, 1, 1, 2, 1, null, null))),
                new ArrayList<>(List.of(new SubjectSlotPrefSnapshot(cls, subj, p1.slotId(), SubjectSlotPreferenceType.PREFERRED))),
                new ArrayList<>(List.of(new LockedLessonSnapshot(UUID.randomUUID(), ta, cls, tch, 2, occ))),
                7, 7, 0, 0, 3, 4, false, issues);

        // Mutate original source lists
        days.add(9);
        blocked.clear();
        adminFree.clear();
        pref.clear();
        occ.clear();
        issues.clear();

        assertThat(snap.workingDaysOfWeek()).containsExactly(1, 2);
        assertThat(snap.teachers().get(0).hardBlockedSlotIds()).containsExactly(p1.slotId());
        assertThat(snap.teachers().get(0).adminFreeSlotIds()).containsExactly(p2.slotId());
        assertThat(snap.teachers().get(0).preferredSlotIds()).containsExactly(p3.slotId());
        assertThat(snap.lockedLessons().get(0).occupiedSlotIds()).containsExactly(p1.slotId(), p2.slotId());
        assertThat(snap.blockingIssues()).containsExactly("issue-1");

        assertThatThrownBy(() -> snap.workingDaysOfWeek().add(3)).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> snap.teachingSlots().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> snap.teachers().get(0).hardBlockedSlotIds().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> snap.teachers().get(0).adminFreeSlotIds().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> snap.teachers().get(0).preferredSlotIds().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> snap.classes().get(0).unavailableSlotIds().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> snap.lockedLessons().get(0).occupiedSlotIds().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> snap.blockingIssues().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    private static ResidualSlotInput rSlot(int seq, int bg, boolean fixed) {
        return new ResidualSlotInput(seq, bg, SlotType.TEACHING, AvailabilityState.AVAILABLE, fixed);
    }

    private static int bruteForceMaxTotal(List<ResidualSlotInput> slots, Integer maxConsec, boolean breakResets) {
        int n = slots.size();
        int best = -1;
        int totalMasks = 1 << n;
        for (int mask = 0; mask < totalMasks; mask++) {
            boolean valid = true;
            int taught = 0;
            int run = 0;
            Integer prevBg = null;
            for (int i = 0; i < n; i++) {
                ResidualSlotInput s = slots.get(i);
                boolean pick = (mask & (1 << i)) != 0;
                if (s.slotType() != SlotType.TEACHING) {
                    if (pick || s.fixedOccupied()) {
                        valid = false;
                        break;
                    }
                    if (breakResets) {
                        run = 0;
                    }
                    continue;
                }
                if (s.fixedOccupied() && !pick) {
                    valid = false;
                    break;
                }
                boolean eligible = s.state() == AvailabilityState.AVAILABLE || s.state() == AvailabilityState.PREFERRED;
                if (pick && !eligible) {
                    valid = false;
                    break;
                }
                if (breakResets && prevBg != null && prevBg != s.breakGroupNo()) {
                    run = 0;
                }
                if (pick) {
                    taught++;
                    run++;
                    if (maxConsec != null && run > maxConsec) {
                        valid = false;
                        break;
                    }
                } else {
                    run = 0;
                }
                prevBg = s.breakGroupNo();
            }
            if (valid && taught > best) {
                best = taught;
            }
        }
        return best;
    }
}
