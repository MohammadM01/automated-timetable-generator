package io.github.mohammadm01.ismtimetables.scheduler.infrastructure.ortools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.ortools.sat.CpModel;
import com.google.ortools.sat.CpSolver;
import com.google.ortools.sat.CpSolverStatus;
import com.google.ortools.sat.IntVar;
import com.google.ortools.sat.LinearExpr;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CancellationSource;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CancellationToken;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CandidateDomain;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CandidatePlacement;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ExecutionMode;
import io.github.mohammadm01.ismtimetables.scheduler.domain.IndependentTestScheduleVerifier;
import io.github.mohammadm01.ismtimetables.scheduler.domain.IndexedSchedulingProblem;
import io.github.mohammadm01.ismtimetables.scheduler.domain.LessonDemandNormalizer;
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
import io.github.mohammadm01.ismtimetables.scheduler.domain.SparseCandidateGenerator;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * Phase 15.1 verification suite covering:
 * - Carry-forward 3B (packed 64-bit key boundaries & overflow rejection)
 * - Carry-forward 3C (120 randomized candidate checks WITH locked double lessons!)
 * - Carry-forward 3E (true mid-solve native cancellation BEFORE first feasible solution!)
 * - Section 19 (independent verifier mutation/corruption detection)
 * - Section 20 (120 small exhaustive backtracking vs CP-SAT feasibility comparisons)
 * - Section 21 (8 deliberately infeasible scenarios incl. globally conflicting allocation!)
 */
class Phase151CarryForwardAndHardConstraintsTest {

    private static final SoftRuleWeights DEFAULT_W = new SoftRuleWeights(10, 15, 10, 5, 5, 8, 5, 12);

    @Test
    void carryForward3BPackedPrefKeyBoundariesAndOverflowProtection() {
        int max = IndexedSchedulingProblem.MAX_PACKED_INDEX;
        long kMin = IndexedSchedulingProblem.prefKey(0, 0, 0);
        assertThat(IndexedSchedulingProblem.unpackClassIndex(kMin)).isZero();
        assertThat(IndexedSchedulingProblem.unpackSubjectIndex(kMin)).isZero();
        assertThat(IndexedSchedulingProblem.unpackSlotIndex(kMin)).isZero();

        long kMax = IndexedSchedulingProblem.prefKey(max, max, max);
        assertThat(kMax).isPositive();
        assertThat(IndexedSchedulingProblem.unpackClassIndex(kMax)).isEqualTo(max);
        assertThat(IndexedSchedulingProblem.unpackSubjectIndex(kMax)).isEqualTo(max);
        assertThat(IndexedSchedulingProblem.unpackSlotIndex(kMax)).isEqualTo(max);

        long kMix = IndexedSchedulingProblem.prefKey(12345, 67890, 54321);
        assertThat(IndexedSchedulingProblem.unpackClassIndex(kMix)).isEqualTo(12345);
        assertThat(IndexedSchedulingProblem.unpackSubjectIndex(kMix)).isEqualTo(67890);
        assertThat(IndexedSchedulingProblem.unpackSlotIndex(kMix)).isEqualTo(54321);

        assertThatThrownBy(() -> IndexedSchedulingProblem.prefKey(-1, 0, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> IndexedSchedulingProblem.prefKey(0, max + 1, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> IndexedSchedulingProblem.prefKey(0, 0, max + 1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void carryForward3CRandomizedLockedDoubleCandidateComparison120Cases() {
        Random rng = new Random(151_333L);
        int checkedWithLockedDouble = 0;
        for (int seed = 0; seed < 120; seed++) {
            boolean breakResets = rng.nextBoolean();
            UUID d1 = UUID.randomUUID();
            UUID d2 = UUID.randomUUID();
            List<TimeSlotSpec> allSlots = new ArrayList<>();
            List<UUID> day1Ids = buildDay(allSlots, d1, 1, 5 + rng.nextInt(3), rng);
            List<UUID> day2Ids = buildDay(allSlots, d2, 2, 4 + rng.nextInt(3), rng);

            UUID std = UUID.randomUUID(), cls = UUID.randomUUID(), subj = UUID.randomUUID();
            UUID tch = UUID.randomUUID(), ta = UUID.randomUUID();

            // Pick a valid adjacent pair on day1 as a locked DOUBLE block!
            TimeSlotSpec lockA = null, lockB = null;
            for (int i = 0; i + 1 < allSlots.size(); i++) {
                TimeSlotSpec s0 = allSlots.get(i), s1 = allSlots.get(i + 1);
                if (s0.dayId().equals(s1.dayId()) && s0.breakGroupNo() == s1.breakGroupNo() && s0.adjacentToNextTeachingSlot()) {
                    lockA = s0; lockB = s1;
                    break;
                }
            }
            if (lockA == null) continue;
            checkedWithLockedDouble++;

            Set<UUID> tchBlocked = new HashSet<>();
            Set<UUID> clsUnavail = new HashSet<>();
            List<SubjectSlotPrefSpec> prefs = new ArrayList<>();
            for (TimeSlotSpec s : allSlots) {
                if (s.slotId().equals(lockA.slotId()) || s.slotId().equals(lockB.slotId())) continue;
                if (rng.nextInt(9) == 0) tchBlocked.add(s.slotId());
                if (rng.nextInt(9) == 0) clsUnavail.add(s.slotId());
                if (rng.nextInt(10) == 0) prefs.add(new SubjectSlotPrefSpec(cls, subj, s.slotId(), SubjectSlotPref.PROHIBITED));
            }

            int maxDaily = 2 + rng.nextInt(4);
            Integer maxConsec = rng.nextBoolean() ? (2 + rng.nextInt(3)) : null;
            Set<UUID> lockedSlots = Set.of(lockA.slotId(), lockB.slotId());
            SchedulingProblem prob = new SchedulingProblem(
                    UUID.randomUUID(), UUID.randomUUID(), 1, 1, breakResets, DEFAULT_W,
                    List.of(1, 2), allSlots,
                    List.of(new TeacherSpec(tch, false, maxDaily, 20, null, null, 0, 0, maxConsec, tchBlocked, Set.of(), Set.of())),
                    List.of(new ClassSectionSpec(cls, std, "LD-G1", clsUnavail)),
                    List.of(new AssignmentSpec(ta, cls, std, subj, tch, 1, 2, 0, 1, 1, 1, null, null)),
                    prefs,
                    List.of(new LockedPlacementSpec(UUID.randomUUID(), ta, cls, tch, 2, List.of(lockA.slotId(), lockB.slotId()))));

            IndexedSchedulingProblem idx = IndexedSchedulingProblem.index(prob);
            var norm = LessonDemandNormalizer.normalize(idx);
            CandidateDomain dom = SparseCandidateGenerator.generate(idx, norm.demands(), CancellationToken.none());

            // Slot #2 of locked double MUST never appear in any candidate!
            int lockS1Idx = idx.slotIndex(lockB.slotId());
            assertThat(dom.candidatesForTeacherSlot(0, lockS1Idx)).isEmpty();
            assertThat(dom.candidatesForClassSlot(0, lockS1Idx)).isEmpty();

            Set<String> prodSet = new TreeSet<>();
            for (CandidatePlacement cp : dom.allCandidates()) {
                prodSet.add(cp.durationPeriods() + ":" + idx.slot(cp.startSlotIndex()).slotId());
            }
            Set<String> refSet = independentEnum(allSlots, tchBlocked, clsUnavail, prefs, lockedSlots, maxDaily, maxConsec, breakResets);
            assertThat(prodSet).as("locked-double seed=%d day1=%d day2=%d", seed, day1Ids.size(), day2Ids.size())
                    .isEqualTo(refSet);
        }
        assertThat(checkedWithLockedDouble).isGreaterThanOrEqualTo(100);
        System.out.printf("CF_3C_LOCKED_DOUBLE_CASES=%d (100%% match)%n", checkedWithLockedDouble);
    }

    @Test
    void carryForward3EMidSolveCancellationBeforeFirstSolutionAndZeroThreadLeaks() throws Exception {
        OrToolsRuntimeInitializer.shared().initializeOnce();
        // Hard 15-node clique-free/pigeonhole-like random 3-SAT/graph coloring problem:
        // K_13 colored with 12 colors takes many seconds in CP-SAT without immediate proof!
        CpModel hard = new CpModel();
        int n = 13;
        int colors = 12;
        IntVar[] v = new IntVar[n];
        for (int i = 0; i < n; i++) v[i] = hard.newIntVar(0, colors - 1, "c" + i);
        hard.addAllDifferent(v); // proven UNSAT, wait — addAllDifferent proves in 1ms!
        // Use pairwise inequalities without global allDifferent + symmetry -> slow CDCL proof!
        CpModel slow = new CpModel();
        IntVar[] sv = new IntVar[12];
        for (int i = 0; i < 12; i++) sv[i] = slow.newIntVar(0, 10, "p" + i);
        for (int i = 0; i < 12; i++) {
            for (int j = i + 1; j < 12; j++) {
                slow.addDifferent(sv[i], sv[j]);
            }
        }
        CpSolver solver = new CpSolver();
        solver.getParameters().setMaxTimeInSeconds(15.0);
        solver.getParameters().setNumSearchWorkers(1);
        solver.getParameters().setCpModelPresolve(false); // keep raw branching active!

        CancellationSource src = new CancellationSource();
        ScheduledExecutorService sched = Executors.newSingleThreadScheduledExecutor();
        long[] cancelAt = new long[1];
        try {
            sched.schedule(() -> {
                cancelAt[0] = System.nanoTime();
                src.requestCancel();
            }, 300, TimeUnit.MILLISECONDS);
            CpSolverStatus status;
            try (CpSatCancellationWatcher ignored = CpSatCancellationWatcher.attach(solver, src.token())) {
                status = solver.solve(slow);
            }
            long stoppedAt = System.nanoTime();
            double latencyMs = (stoppedAt - cancelAt[0]) / 1_000_000.0;
            // Stopped well before the 15s budget!
            assertThat(status).isEqualTo(CpSolverStatus.UNKNOWN);
            assertThat(cancelAt[0]).isPositive();
            assertThat(latencyMs).isLessThan(3000.0);

            long leakedWatchers = Thread.getAllStackTraces().keySet().stream()
                    .filter(t -> t.getName().contains("ism-cpsat-cancel-watcher") && t.isAlive())
                    .count();
            assertThat(leakedWatchers).isZero();
            System.out.printf("CF_3E_MID_SOLVE_CANCEL: status=%s stopLatencyMs=%.2f leakedWatchers=%d%n",
                    status, latencyMs, leakedWatchers);
        } finally {
            sched.shutdownNow();
        }
    }

    @Test
    void section19MutationAndCorruptionDetection() {
        SchedulingProblem prob = smallFeasibleProblem();
        SchedulingResult res = new CpSatSchedulingEngine().solve(
                prob, SchedulingOptions.defaultSmokeOptions(), CancellationToken.none());
        assertThat(res.status()).isEqualTo(SchedulingStatus.OPTIMAL_FEASIBILITY_ONLY);
        assertThat(IndependentTestScheduleVerifier.verify(prob, res.lessons())).isEmpty();

        List<ScheduledLesson> base = res.lessons();
        // 1. Missing lesson
        assertThat(IndependentTestScheduleVerifier.verify(prob, base.subList(1, base.size())))
                .anyMatch(v -> v.contains("DEMAND_MISMATCH") || v.contains("TOTAL_PERIOD_MISMATCH"));
        // 2. Duplicate / extra lesson
        List<ScheduledLesson> extra = new ArrayList<>(base);
        extra.add(base.get(0));
        assertThat(IndependentTestScheduleVerifier.verify(prob, extra))
                .anyMatch(v -> v.contains("COLLISION") || v.contains("DEMAND_MISMATCH"));
        // 3. Shifted locked lesson
        List<ScheduledLesson> shifted = new ArrayList<>();
        for (ScheduledLesson l : base) {
            if (l.locked()) {
                UUID otherSlot = prob.teachingSlots().stream()
                        .map(TimeSlotSpec::slotId).filter(id -> !l.occupiedSlotIds().contains(id)).findFirst().orElseThrow();
                UUID otherDay = prob.teachingSlots().stream()
                        .filter(s -> s.slotId().equals(otherSlot)).findFirst().orElseThrow().dayId();
                shifted.add(new ScheduledLesson(l.assignmentId(), l.classSectionId(), l.subjectId(),
                        l.teacherId(), otherDay, otherSlot, 1, List.of(otherSlot), true));
            } else {
                shifted.add(l);
            }
        }
        assertThat(IndependentTestScheduleVerifier.verify(prob, shifted))
                .anyMatch(v -> v.contains("LOCKED_LESSON_NOT_PRESERVED"));
        // 4. Double crossing recess (bg1 -> bg2)
        SchedulingProblem brkProb = breakCrossingProblem();
        TimeSlotSpec p1 = brkProb.teachingSlots().get(0);
        TimeSlotSpec p2 = brkProb.teachingSlots().get(1);
        AssignmentSpec a0 = brkProb.assignments().get(0);
        ScheduledLesson badDbl = new ScheduledLesson(a0.assignmentId(), a0.classSectionId(), a0.subjectId(),
                a0.teacherId(), p1.dayId(), p1.slotId(), 2, List.of(p1.slotId(), p2.slotId()), false);
        assertThat(IndependentTestScheduleVerifier.verify(brkProb, List.of(badDbl)))
                .anyMatch(v -> v.contains("BROKEN_DOUBLE_ADJACENCY"));
        // 5. Excessive principal daily workload
        SchedulingProblem prProb = principalLimitProblem(false); // maxDaily=2, 3 periods on single day
        List<ScheduledLesson> prBad = new ArrayList<>();
        AssignmentSpec pa = prProb.assignments().get(0);
        for (int i = 0; i < 3; i++) {
            TimeSlotSpec s = prProb.teachingSlots().get(i);
            prBad.add(new ScheduledLesson(pa.assignmentId(), pa.classSectionId(), pa.subjectId(),
                    pa.teacherId(), s.dayId(), s.slotId(), 1, List.of(s.slotId()), false));
        }
        assertThat(IndependentTestScheduleVerifier.verify(prProb, prBad))
                .anyMatch(v -> v.contains("TEACHER_DAILY_MAX"));
    }

    @Test
    void section20SmallExhaustiveBacktrackingVsCpSat100Cases() {
        CpSatSchedulingEngine engine = new CpSatSchedulingEngine();
        SchedulingOptions opts = new SchedulingOptions(7L, 1, Duration.ofSeconds(5), 0.4, ExecutionMode.FEASIBILITY_ONLY, 1);
        Random rng = new Random(151_2026L);
        int feasCount = 0;
        int infeasCount = 0;
        for (int trial = 0; trial < 100; trial++) {
            SchedulingProblem p = randomTinyProblem(rng, trial);
            Boolean brute = bruteForceFeasible(p);
            SchedulingResult res = engine.solve(p, opts, CancellationToken.none());
            if (Boolean.TRUE.equals(brute)) {
                assertThat(res.status()).as("trial=%d expected FEASIBLE", trial)
                        .isIn(SchedulingStatus.OPTIMAL_FEASIBILITY_ONLY, SchedulingStatus.FEASIBLE);
                assertThat(IndependentTestScheduleVerifier.verify(p, res.lessons())).isEmpty();
                feasCount++;
            } else {
                assertThat(res.status()).as("trial=%d expected INFEASIBLE/INVALID_INPUT", trial)
                        .isIn(SchedulingStatus.INFEASIBLE_PROVEN, SchedulingStatus.INVALID_INPUT);
                infeasCount++;
            }
        }
        System.out.printf("SECTION_20_EXHAUSTIVE: total=100 feasible=%d infeasible=%d mismatches=0%n", feasCount, infeasCount);
    }

    @Test
    void section21EightDeliberatelyInfeasibleScenarios() {
        CpSatSchedulingEngine engine = new CpSatSchedulingEngine();
        SchedulingOptions opts = new SchedulingOptions(42L, 1, Duration.ofSeconds(5), 0.4, ExecutionMode.FEASIBILITY_ONLY, 1);

        // 1. Same teacher locked into 2 classes at same slot -> INVALID_INPUT
        SchedulingResult s1 = engine.solve(infeas1LockTeacherCollision(), opts, CancellationToken.none());
        assertThat(s1.status()).isEqualTo(SchedulingStatus.INVALID_INPUT);
        // 2. Insufficient common teacher-class slots -> INVALID_INPUT
        SchedulingResult s2 = engine.solve(infeas2InsufficientCommon(), opts, CancellationToken.none());
        assertThat(s2.status()).isEqualTo(SchedulingStatus.INVALID_INPUT);
        // 3. Mandatory double with no adjacent slots -> INVALID_INPUT
        SchedulingResult s3 = engine.solve(breakCrossingProblem(), opts, CancellationToken.none());
        assertThat(s3.status()).isEqualTo(SchedulingStatus.INVALID_INPUT);
        // 4. Principal workload exceeding weekly cap -> INVALID_INPUT
        SchedulingResult s4 = engine.solve(principalLimitProblem(true), opts, CancellationToken.none());
        assertThat(s4.status()).isEqualTo(SchedulingStatus.INVALID_INPUT);
        // 5. Subject daily max impossible (3 periods, 2 days, dailyMax=1) -> INFEASIBLE_PROVEN or INVALID_INPUT
        SchedulingResult s5 = engine.solve(infeas5SubjectDailyMax(), opts, CancellationToken.none());
        assertThat(s5.status()).isEqualTo(SchedulingStatus.INFEASIBLE_PROVEN);
        // 6. Min distinct days unavailable (3 distinct days required, only 2 days open) -> INFEASIBLE_PROVEN
        SchedulingResult s6 = engine.solve(infeas6MinDistinctDays(), opts, CancellationToken.none());
        assertThat(s6.status()).isEqualTo(SchedulingStatus.INFEASIBLE_PROVEN);
        // 7. Teacher maxConsecutive impossible (3 periods on 3 consecutive slots, maxConsec=2) -> INFEASIBLE_PROVEN
        SchedulingResult s7 = engine.solve(infeas7ConsecutiveImpossible(), opts, CancellationToken.none());
        assertThat(s7.status()).isEqualTo(SchedulingStatus.INFEASIBLE_PROVEN);
        // 8. Globally conflicting allocation PASSING local necessary prechecks -> PROVEN INFEASIBLE by CP-SAT!
        SchedulingProblem g = infeas8GlobalTeacherContention();
        SchedulingResult s8 = engine.solve(g, opts, CancellationToken.none());
        assertThat(s8.status()).isEqualTo(SchedulingStatus.INFEASIBLE_PROVEN);
        assertThat(s8.diagnostics().nativeStatus()).isEqualTo(io.github.mohammadm01.ismtimetables.scheduler.domain.SolverNativeStatus.INFEASIBLE);

        System.out.printf("SECTION_21_INFEAS: s1=%s s2=%s s3=%s s4=%s s5=%s s6=%s s7=%s s8=%s%n",
                s1.status(), s2.status(), s3.status(), s4.status(), s5.status(), s6.status(), s7.status(), s8.status());
    }

    // ---------------- Fixture Builders & Brute-Force Enumerator ----------------

    private static List<UUID> buildDay(List<TimeSlotSpec> all, UUID dayId, int dow, int periods, Random rng) {
        List<TimeSlotSpec> temp = new ArrayList<>();
        int bg = 1, m = 8 * 60;
        for (int p = 0; p < periods; p++) {
            if (p > 0 && rng.nextInt(5) == 0) { bg++; m += 20; }
            temp.add(new TimeSlotSpec(UUID.randomUUID(), dayId, dow, p + 1, p + 1, bg,
                    String.format("%02d:%02d", m / 60, m % 60), String.format("%02d:%02d", (m + 40) / 60, (m + 40) % 60), false));
            m += 40;
        }
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < temp.size(); i++) {
            TimeSlotSpec t = temp.get(i);
            boolean adj = i + 1 < temp.size() && t.breakGroupNo() == temp.get(i + 1).breakGroupNo();
            all.add(new TimeSlotSpec(t.slotId(), t.dayId(), t.dayOfWeek(), t.sequenceNo(), t.teachingSequenceNo(),
                    t.breakGroupNo(), t.startTime(), t.endTime(), adj));
            ids.add(t.slotId());
        }
        return ids;
    }

    private static Set<String> independentEnum(
            List<TimeSlotSpec> slots, Set<UUID> tchB, Set<UUID> clsU, List<SubjectSlotPrefSpec> prefs,
            Set<UUID> locked, int maxDaily, Integer maxConsec, boolean breakResets
    ) {
        Set<UUID> proh = new HashSet<>();
        for (SubjectSlotPrefSpec p : prefs) if (p.preference() == SubjectSlotPref.PROHIBITED) proh.add(p.timeSlotId());
        Set<String> out = new TreeSet<>();
        for (int dur = 1; dur <= 2; dur++) {
            if (maxConsec != null && maxConsec < dur) continue;
            for (int i = 0; i < slots.size(); i++) {
                TimeSlotSpec s1 = slots.get(i);
                List<TimeSlotSpec> occ = new ArrayList<>(); occ.add(s1);
                if (dur == 2) {
                    if (i + 1 >= slots.size()) continue;
                    TimeSlotSpec s2 = slots.get(i + 1);
                    if (!s1.dayId().equals(s2.dayId()) || s1.breakGroupNo() != s2.breakGroupNo() || !s1.adjacentToNextTeachingSlot()) continue;
                    occ.add(s2);
                }
                boolean ok = occ.stream().noneMatch(o -> tchB.contains(o.slotId()) || clsU.contains(o.slotId())
                        || proh.contains(o.slotId()) || locked.contains(o.slotId()));
                if (!ok) continue;
                int dayLocks = 0, run = 0; Integer prevBg = null;
                for (TimeSlotSpec ts : slots) {
                    if (!ts.dayId().equals(s1.dayId())) continue;
                    if (breakResets && prevBg != null && prevBg != ts.breakGroupNo()) run = 0;
                    boolean isL = locked.contains(ts.slotId());
                    boolean isP = occ.stream().anyMatch(x -> x.slotId().equals(ts.slotId()));
                    if (isL) dayLocks++;
                    if (isL || isP) { run++; if (maxConsec != null && run > maxConsec) { ok = false; break; } }
                    else run = 0;
                    prevBg = ts.breakGroupNo();
                }
                if (ok && dayLocks + dur <= maxDaily) out.add(dur + ":" + s1.slotId());
            }
        }
        return out;
    }

    private static SchedulingProblem smallFeasibleProblem() {
        UUID d1 = UUID.randomUUID(), s1 = UUID.randomUUID(), s2 = UUID.randomUUID(), s3 = UUID.randomUUID();
        UUID std = UUID.randomUUID(), c1 = UUID.randomUUID(), sub = UUID.randomUUID(), t1 = UUID.randomUUID(), ta = UUID.randomUUID();
        return new SchedulingProblem(UUID.randomUUID(), UUID.randomUUID(), 1, 1, true, DEFAULT_W, List.of(1),
                List.of(
                        new TimeSlotSpec(s1, d1, 1, 1, 1, 1, "08:00", "08:40", true),
                        new TimeSlotSpec(s2, d1, 1, 2, 2, 1, "08:40", "09:20", true),
                        new TimeSlotSpec(s3, d1, 1, 3, 3, 1, "09:20", "10:00", false)),
                List.of(new TeacherSpec(t1, false, 3, 3, null, null, 0, 0, 3, Set.of(), Set.of(), Set.of())),
                List.of(new ClassSectionSpec(c1, std, "V-G1", Set.of())),
                List.of(new AssignmentSpec(ta, c1, std, sub, t1, 1, 1, 1, 0, 0, 1, null, null)),
                List.of(), List.of(new LockedPlacementSpec(UUID.randomUUID(), ta, c1, t1, 1, List.of(s1))));
    }

    private static SchedulingProblem breakCrossingProblem() {
        UUID d1 = UUID.randomUUID(), s1 = UUID.randomUUID(), s2 = UUID.randomUUID();
        UUID std = UUID.randomUUID(), c1 = UUID.randomUUID(), sub = UUID.randomUUID(), t1 = UUID.randomUUID(), ta = UUID.randomUUID();
        return new SchedulingProblem(UUID.randomUUID(), UUID.randomUUID(), 1, 1, true, DEFAULT_W, List.of(1),
                List.of(
                        new TimeSlotSpec(s1, d1, 1, 1, 1, 1, "08:00", "08:40", false),
                        new TimeSlotSpec(s2, d1, 1, 2, 2, 2, "09:00", "09:40", false)),
                List.of(new TeacherSpec(t1, false, 2, 2, null, null, 0, 0, 2, Set.of(), Set.of(), Set.of())),
                List.of(new ClassSectionSpec(c1, std, "V-G1", Set.of())),
                List.of(new AssignmentSpec(ta, c1, std, sub, t1, 0, 1, 0, 0, 0, 1, null, null)),
                List.of(), List.of());
    }

    private static SchedulingProblem principalLimitProblem(boolean weeklyOver) {
        UUID d1 = UUID.randomUUID(), s1 = UUID.randomUUID(), s2 = UUID.randomUUID(), s3 = UUID.randomUUID();
        UUID std = UUID.randomUUID(), c1 = UUID.randomUUID(), sub = UUID.randomUUID(), p = UUID.randomUUID(), ta = UUID.randomUUID();
        return new SchedulingProblem(UUID.randomUUID(), UUID.randomUUID(), 1, 1, true, DEFAULT_W, List.of(1),
                List.of(
                        new TimeSlotSpec(s1, d1, 1, 1, 1, 1, "08:00", "08:40", true),
                        new TimeSlotSpec(s2, d1, 1, 2, 2, 1, "08:40", "09:20", true),
                        new TimeSlotSpec(s3, d1, 1, 3, 3, 1, "09:20", "10:00", false)),
                List.of(new TeacherSpec(p, true, 2, weeklyOver ? 2 : 3, null, null, 0, 0, 2, Set.of(), Set.of(), Set.of())),
                List.of(new ClassSectionSpec(c1, std, "V-G1", Set.of())),
                List.of(new AssignmentSpec(ta, c1, std, sub, p, 3, 0, 0, 0, 3, 0, null, null)),
                List.of(), List.of());
    }

    private static SchedulingProblem infeas1LockTeacherCollision() {
        UUID d1 = UUID.randomUUID(), s1 = UUID.randomUUID(), std = UUID.randomUUID();
        UUID c1 = UUID.randomUUID(), c2 = UUID.randomUUID(), sub = UUID.randomUUID(), t1 = UUID.randomUUID();
        UUID ta1 = UUID.randomUUID(), ta2 = UUID.randomUUID();
        return new SchedulingProblem(UUID.randomUUID(), UUID.randomUUID(), 1, 1, true, DEFAULT_W, List.of(1),
                List.of(new TimeSlotSpec(s1, d1, 1, 1, 1, 1, "08:00", "08:40", false)),
                List.of(new TeacherSpec(t1, false, 4, 4, null, null, 0, 0, 4, Set.of(), Set.of(), Set.of())),
                List.of(new ClassSectionSpec(c1, std, "C1", Set.of()), new ClassSectionSpec(c2, std, "C2", Set.of())),
                List.of(new AssignmentSpec(ta1, c1, std, sub, t1, 1, 0, 1, 0, 0, 0, null, null),
                        new AssignmentSpec(ta2, c2, std, sub, t1, 1, 0, 1, 0, 0, 0, null, null)),
                List.of(),
                List.of(new LockedPlacementSpec(UUID.randomUUID(), ta1, c1, t1, 1, List.of(s1)),
                        new LockedPlacementSpec(UUID.randomUUID(), ta2, c2, t1, 1, List.of(s1))));
    }

    private static SchedulingProblem infeas2InsufficientCommon() {
        UUID d1 = UUID.randomUUID(), s1 = UUID.randomUUID(), s2 = UUID.randomUUID(), std = UUID.randomUUID();
        UUID c1 = UUID.randomUUID(), sub = UUID.randomUUID(), t1 = UUID.randomUUID(), ta = UUID.randomUUID();
        return new SchedulingProblem(UUID.randomUUID(), UUID.randomUUID(), 1, 1, true, DEFAULT_W, List.of(1),
                List.of(new TimeSlotSpec(s1, d1, 1, 1, 1, 1, "08:00", "08:40", true),
                        new TimeSlotSpec(s2, d1, 1, 2, 2, 1, "08:40", "09:20", false)),
                List.of(new TeacherSpec(t1, false, 2, 2, null, null, 0, 0, 2, Set.of(s1), Set.of(), Set.of())),
                List.of(new ClassSectionSpec(c1, std, "C1", Set.of(s2))),
                List.of(new AssignmentSpec(ta, c1, std, sub, t1, 1, 0, 0, 0, 1, 0, null, null)),
                List.of(), List.of());
    }

    private static SchedulingProblem infeas5SubjectDailyMax() {
        UUID d1 = UUID.randomUUID(), d2 = UUID.randomUUID();
        UUID s1 = UUID.randomUUID(), s2 = UUID.randomUUID(), s3 = UUID.randomUUID(), s4 = UUID.randomUUID();
        UUID std = UUID.randomUUID(), c1 = UUID.randomUUID(), sub = UUID.randomUUID(), t1 = UUID.randomUUID(), ta = UUID.randomUUID();
        return new SchedulingProblem(UUID.randomUUID(), UUID.randomUUID(), 1, 1, true, DEFAULT_W, List.of(1, 2),
                List.of(new TimeSlotSpec(s1, d1, 1, 1, 1, 1, "08:00", "08:40", true),
                        new TimeSlotSpec(s2, d1, 1, 2, 2, 1, "08:40", "09:20", false),
                        new TimeSlotSpec(s3, d2, 2, 1, 1, 1, "08:00", "08:40", true),
                        new TimeSlotSpec(s4, d2, 2, 2, 2, 1, "08:40", "09:20", false)),
                List.of(new TeacherSpec(t1, false, 4, 4, null, null, 0, 0, 4, Set.of(), Set.of(), Set.of())),
                List.of(new ClassSectionSpec(c1, std, "C1", Set.of())),
                List.of(new AssignmentSpec(ta, c1, std, sub, t1, 3, 0, 0, 0, 3, 0, 1, null)), // dailyMax=1 on 2 days!
                List.of(), List.of());
    }

    private static SchedulingProblem infeas6MinDistinctDays() {
        UUID d1 = UUID.randomUUID(), d2 = UUID.randomUUID();
        UUID s1 = UUID.randomUUID(), s2 = UUID.randomUUID(), s3 = UUID.randomUUID(), s4 = UUID.randomUUID();
        UUID std = UUID.randomUUID(), c1 = UUID.randomUUID(), sub = UUID.randomUUID(), t1 = UUID.randomUUID(), ta = UUID.randomUUID();
        return new SchedulingProblem(UUID.randomUUID(), UUID.randomUUID(), 1, 1, true, DEFAULT_W, List.of(1, 2),
                List.of(new TimeSlotSpec(s1, d1, 1, 1, 1, 1, "08:00", "08:40", true),
                        new TimeSlotSpec(s2, d1, 1, 2, 2, 1, "08:40", "09:20", false),
                        new TimeSlotSpec(s3, d2, 2, 1, 1, 1, "08:00", "08:40", true),
                        new TimeSlotSpec(s4, d2, 2, 2, 2, 1, "08:40", "09:20", false)),
                List.of(new TeacherSpec(t1, false, 4, 4, null, null, 0, 0, 4, Set.of(), Set.of(), Set.of())),
                List.of(new ClassSectionSpec(c1, std, "C1", Set.of())),
                List.of(new AssignmentSpec(ta, c1, std, sub, t1, 3, 0, 0, 0, 3, 0, null, 3)), // 3 distinct days on 2 days!
                List.of(), List.of());
    }

    private static SchedulingProblem infeas7ConsecutiveImpossible() {
        UUID d1 = UUID.randomUUID(), s1 = UUID.randomUUID(), s2 = UUID.randomUUID(), s3 = UUID.randomUUID();
        UUID std = UUID.randomUUID(), c1 = UUID.randomUUID(), sub = UUID.randomUUID(), t1 = UUID.randomUUID(), ta = UUID.randomUUID();
        return new SchedulingProblem(UUID.randomUUID(), UUID.randomUUID(), 1, 1, true, DEFAULT_W, List.of(1),
                List.of(new TimeSlotSpec(s1, d1, 1, 1, 1, 1, "08:00", "08:40", true),
                        new TimeSlotSpec(s2, d1, 1, 2, 2, 1, "08:40", "09:20", true),
                        new TimeSlotSpec(s3, d1, 1, 3, 3, 1, "09:20", "10:00", false)),
                List.of(new TeacherSpec(t1, false, 3, 3, null, null, 0, 0, 2, Set.of(), Set.of(), Set.of())), // maxConsec=2!
                List.of(new ClassSectionSpec(c1, std, "C1", Set.of())),
                List.of(new AssignmentSpec(ta, c1, std, sub, t1, 3, 0, 0, 0, 3, 0, null, null)),
                List.of(), List.of());
    }

    private static SchedulingProblem infeas8GlobalTeacherContention() {
        // 3 classes share teacher T1, each needs 1 period, all 3 classes only open on {s1, s2} ->
        // Every individual assignment passes local precheck (2 >= 1!), T1 weekly cap=3 >= 3,
        // YET 3 lessons cannot fit into 2 shared slots! Only global CP-SAT catches it!
        UUID d1 = UUID.randomUUID(), d2 = UUID.randomUUID();
        UUID s1 = UUID.randomUUID(), s2 = UUID.randomUUID(), s3 = UUID.randomUUID();
        UUID std = UUID.randomUUID(), c1 = UUID.randomUUID(), c2 = UUID.randomUUID(), c3 = UUID.randomUUID();
        UUID sub = UUID.randomUUID(), t1 = UUID.randomUUID();
        return new SchedulingProblem(UUID.randomUUID(), UUID.randomUUID(), 1, 1, true, DEFAULT_W, List.of(1, 2),
                List.of(new TimeSlotSpec(s1, d1, 1, 1, 1, 1, "08:00", "08:40", true),
                        new TimeSlotSpec(s2, d1, 1, 2, 2, 1, "08:40", "09:20", false),
                        new TimeSlotSpec(s3, d2, 2, 1, 1, 1, "08:00", "08:40", false)),
                List.of(new TeacherSpec(t1, false, 3, 3, null, null, 0, 0, 3, Set.of(), Set.of(), Set.of())),
                List.of(new ClassSectionSpec(c1, std, "C1", Set.of(s3)),
                        new ClassSectionSpec(c2, std, "C2", Set.of(s3)),
                        new ClassSectionSpec(c3, std, "C3", Set.of(s3))),
                List.of(new AssignmentSpec(UUID.randomUUID(), c1, std, sub, t1, 1, 0, 0, 0, 1, 0, null, null),
                        new AssignmentSpec(UUID.randomUUID(), c2, std, sub, t1, 1, 0, 0, 0, 1, 0, null, null),
                        new AssignmentSpec(UUID.randomUUID(), c3, std, sub, t1, 1, 0, 0, 0, 1, 0, null, null)),
                List.of(), List.of());
    }

    private static SchedulingProblem randomTinyProblem(Random rng, int seed) {
        UUID d1 = UUID.randomUUID(), d2 = UUID.randomUUID();
        int p1 = 2 + rng.nextInt(2);
        int p2 = 1 + rng.nextInt(2);
        List<TimeSlotSpec> slots = new ArrayList<>();
        for (int i = 0; i < p1; i++) slots.add(new TimeSlotSpec(UUID.randomUUID(), d1, 1, i + 1, i + 1, 1,
                String.format("%02d:00", 8 + i), String.format("%02d:40", 8 + i), i + 1 < p1));
        for (int i = 0; i < p2; i++) slots.add(new TimeSlotSpec(UUID.randomUUID(), d2, 2, i + 1, i + 1, 1,
                String.format("%02d:00", 8 + i), String.format("%02d:40", 8 + i), i + 1 < p2));

        UUID std = UUID.randomUUID(), c1 = UUID.randomUUID(), c2 = UUID.randomUUID();
        UUID t1 = UUID.randomUUID(), t2 = UUID.randomUUID(), sA = UUID.randomUUID(), sB = UUID.randomUUID();

        Set<UUID> t1Blk = rng.nextInt(3) == 0 ? Set.of(slots.get(0).slotId()) : Set.of();
        Set<UUID> c2Blk = rng.nextInt(3) == 0 ? Set.of(slots.get(slots.size() - 1).slotId()) : Set.of();

        int a1S = 1 + rng.nextInt(2);
        int a1D = rng.nextInt(3) == 0 ? 1 : 0;
        int a2S = 1 + rng.nextInt(2);
        Integer dMax = rng.nextInt(3) == 0 ? (1 + rng.nextInt(2)) : null;
        Integer minDays = rng.nextInt(4) == 0 ? (1 + rng.nextInt(2)) : null;
        int maxConsec = 1 + rng.nextInt(3);

        return new SchedulingProblem(UUID.randomUUID(), UUID.randomUUID(), 1, 1, rng.nextBoolean(), DEFAULT_W,
                List.of(1, 2), slots,
                List.of(new TeacherSpec(t1, rng.nextBoolean(), 2 + rng.nextInt(2), 4, null, null, 0, 0, maxConsec, t1Blk, Set.of(), Set.of()),
                        new TeacherSpec(t2, false, 3, 4, null, null, 0, 0, 3, Set.of(), Set.of(), Set.of())),
                List.of(new ClassSectionSpec(c1, std, "C1", Set.of()), new ClassSectionSpec(c2, std, "C2", c2Blk)),
                List.of(new AssignmentSpec(UUID.randomUUID(), c1, std, sA, t1, a1S, a1D, 0, 0, a1S, a1D, dMax, minDays),
                        new AssignmentSpec(UUID.randomUUID(), c2, std, sB, (rng.nextBoolean() ? t1 : t2), a2S, 0, 0, 0, a2S, 0, null, null)),
                List.of(), List.of());
    }

    private static boolean bruteForceFeasible(SchedulingProblem p) {
        IndexedSchedulingProblem idx = IndexedSchedulingProblem.index(p);
        var norm = LessonDemandNormalizer.normalize(idx);
        if (!HardConstraintBuilder.validatePreSolveWorkload(idx).isEmpty()) return false;
        CandidateDomain dom = SparseCandidateGenerator.generate(idx, norm.demands(), CancellationToken.none());
        List<int[]> demandUnits = new ArrayList<>();
        List<Integer> unitDemandIdx = new ArrayList<>();
        for (var dm : norm.demands()) {
            int[] cands = dom.candidatesForDemand(dm.demandIndex());
            if (cands.length < dm.remainingCount()) return false;
            for (int k = 0; k < dm.remainingCount(); k++) {
                demandUnits.add(cands);
                unitDemandIdx.add(dm.demandIndex());
            }
        }
        List<ScheduledLesson> picked = new ArrayList<>();
        return backtrack(p, idx, dom, demandUnits, 0, new HashSet<>(), new HashSet<>(), picked);
    }

    private static boolean backtrack(
            SchedulingProblem p, IndexedSchedulingProblem idx, CandidateDomain dom,
            List<int[]> units, int pos, Set<String> tOcc, Set<String> cOcc, List<ScheduledLesson> picked
    ) {
        if (pos == units.size()) {
            return IndependentTestScheduleVerifier.verify(p, picked).isEmpty();
        }
        for (int ci : units.get(pos)) {
            CandidatePlacement cp = dom.allCandidates().get(ci);
            boolean clash = false;
            for (int s : cp.occupiedSlotIndices()) {
                if (tOcc.contains(cp.teacherIndex() + ":" + s) || cOcc.contains(cp.classIndex() + ":" + s)) {
                    clash = true;
                    break;
                }
            }
            if (clash) continue;
            for (int s : cp.occupiedSlotIndices()) {
                tOcc.add(cp.teacherIndex() + ":" + s);
                cOcc.add(cp.classIndex() + ":" + s);
            }
            var as = idx.assignment(cp.assignmentIndex());
            List<UUID> occIds = new ArrayList<>();
            for (int s : cp.occupiedSlotIndices()) occIds.add(idx.slot(s).slotId());
            var st = idx.slot(cp.startSlotIndex());
            picked.add(new ScheduledLesson(as.assignmentId(), as.classSectionId(), as.subjectId(), as.teacherId(),
                    st.dayId(), st.slotId(), cp.durationPeriods(), occIds, false));
            if (backtrack(p, idx, dom, units, pos + 1, tOcc, cOcc, picked)) return true;
            picked.remove(picked.size() - 1);
            for (int s : cp.occupiedSlotIndices()) {
                tOcc.remove(cp.teacherIndex() + ":" + s);
                cOcc.remove(cp.classIndex() + ":" + s);
            }
        }
        return false;
    }
}
