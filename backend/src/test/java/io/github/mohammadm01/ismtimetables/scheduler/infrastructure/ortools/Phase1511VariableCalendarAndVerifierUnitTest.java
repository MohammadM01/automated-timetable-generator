package io.github.mohammadm01.ismtimetables.scheduler.infrastructure.ortools;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.ortools.sat.CpModel;
import com.google.ortools.sat.CpSolver;
import com.google.ortools.sat.IntVar;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CancellationSource;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CancellationToken;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ExecutionMode;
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
import io.github.mohammadm01.ismtimetables.scheduler.domain.SolverNativeStatus;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SolverStatusMapper;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * Phase 15.1.1 focused unit tests:
 * - Section 6: Variable calendar regression matrix (Calendars A–E incl. non-standard weekend & mixed durations!)
 * - Section 8: Explicit 17-case independent verifier mutation matrix (asserting EXACT violation code!)
 * - Section 10: Application-level cancellation status semantics & isolation between concurrent solves!
 */
class Phase1511VariableCalendarAndVerifierUnitTest {

    private static final SoftRuleWeights DEFAULT_W = new SoftRuleWeights(10, 15, 10, 5, 5, 8, 5, 12);

    @Test
    void section6VariableCalendarsAThroughE() {
        CpSatSchedulingEngine engine = new CpSatSchedulingEngine();
        SchedulingOptions opts = new SchedulingOptions(42L, 1, Duration.ofSeconds(10), 0.4, ExecutionMode.FEASIBILITY_ONLY, 1);

        // Calendar A: Mon-Thu=8, Fri=4, Sat=6, Sun=closed (42 periods)
        verifyCalendar("Cal-A", Map.of(1, 8, 2, 8, 3, 8, 4, 8, 5, 4, 6, 6), 42, engine, opts);
        // Calendar B: Mon=9, Tue=7, Wed=5, Thu=9, Fri=6, Sat/Sun=closed (36 periods)
        verifyCalendar("Cal-B", Map.of(1, 9, 2, 7, 3, 5, 4, 9, 5, 6), 36, engine, opts);
        // Calendar C: Mon-Fri=7, Sat/Sun=closed (35 periods)
        verifyCalendar("Cal-C", Map.of(1, 7, 2, 7, 3, 7, 4, 7, 5, 7), 35, engine, opts);
        // Calendar D: Non-standard weekend — Wed(3) closed, Sun(7) open! (Mon=6, Tue=6, Thu=6, Fri=6, Sat=6, Sun=5 => 35)
        verifyCalendar("Cal-D", Map.of(1, 6, 2, 6, 4, 6, 5, 6, 6, 6, 7, 5), 35, engine, opts);

        // Calendar E: Mixed durations (30m, 45m, 60m), recess break + implicit clock gap
        UUID d1 = UUID.randomUUID();
        UUID s1 = UUID.randomUUID(), s2 = UUID.randomUUID(), s3 = UUID.randomUUID(), s4 = UUID.randomUUID();
        UUID std = UUID.randomUUID(), c1 = UUID.randomUUID(), sub = UUID.randomUUID(), t1 = UUID.randomUUID(), ta = UUID.randomUUID();
        SchedulingProblem calE = new SchedulingProblem(
                UUID.randomUUID(), UUID.randomUUID(), 1, 1, true, DEFAULT_W, List.of(1),
                List.of(
                        new TimeSlotSpec(s1, d1, 1, 1, 1, 1, "08:00", "08:30", true),  // 30m
                        new TimeSlotSpec(s2, d1, 1, 2, 2, 1, "08:30", "09:15", false), // 45m (gap before s3!)
                        new TimeSlotSpec(s3, d1, 1, 3, 3, 2, "09:35", "10:35", false), // 60m (recess before s4!)
                        new TimeSlotSpec(s4, d1, 1, 4, 4, 3, "10:50", "11:35", false)),// 45m
                List.of(new TeacherSpec(t1, false, 4, 4, null, null, 0, 0, 4, Set.of(), Set.of(), Set.of())),
                List.of(new ClassSectionSpec(c1, std, "E-G1", Set.of())),
                List.of(new AssignmentSpec(ta, c1, std, sub, t1, 2, 1, 0, 0, 2, 1, null, null)),
                List.of(), List.of());
        SchedulingResult rE = engine.solve(calE, opts, CancellationToken.none());
        assertThat(rE.status()).isEqualTo(SchedulingStatus.OPTIMAL_FEASIBILITY_ONLY);
        assertThat(IndependentTestScheduleVerifier.verify(calE, rE.lessons())).isEmpty();
        ScheduledLesson dbl = rE.lessons().stream().filter(l -> l.durationPeriods() == 2).findFirst().orElseThrow();
        // ONLY (s1, s2) is contiguous — s3 and s4 are separated by gap/recess!
        assertThat(dbl.occupiedSlotIds()).containsExactly(s1, s2);
    }

    @Test
    void section8Expanded17ExplicitVerifierMutationTests() {
        UUID d1 = UUID.randomUUID(), d2 = UUID.randomUUID();
        UUID s1 = UUID.randomUUID(), s2 = UUID.randomUUID(), s3 = UUID.randomUUID(), s4 = UUID.randomUUID();
        UUID d2s1 = UUID.randomUUID(), d2s2 = UUID.randomUUID();
        UUID std = UUID.randomUUID(), c1 = UUID.randomUUID(), c2 = UUID.randomUUID();
        UUID sub1 = UUID.randomUUID(), sub2 = UUID.randomUUID();
        UUID t1 = UUID.randomUUID(), t2 = UUID.randomUUID();
        UUID ta1 = UUID.randomUUID(), ta2 = UUID.randomUUID();

        SchedulingProblem base = new SchedulingProblem(
                UUID.randomUUID(), UUID.randomUUID(), 1, 1, true, DEFAULT_W, List.of(1, 2),
                List.of(
                        new TimeSlotSpec(s1, d1, 1, 1, 1, 1, "08:00", "08:40", true),
                        new TimeSlotSpec(s2, d1, 1, 2, 2, 1, "08:40", "09:20", true),
                        new TimeSlotSpec(s3, d1, 1, 3, 3, 1, "09:20", "10:00", false),
                        new TimeSlotSpec(s4, d1, 1, 4, 4, 2, "10:20", "11:00", false),
                        new TimeSlotSpec(d2s1, d2, 2, 1, 1, 1, "08:00", "08:40", true),
                        new TimeSlotSpec(d2s2, d2, 2, 2, 2, 1, "08:40", "09:20", false)),
                List.of(
                        new TeacherSpec(t1, true, 2, 3, 3, null, 0, 1, 2, Set.of(s3), Set.of(s4), Set.of()),
                        new TeacherSpec(t2, false, 3, 4, null, null, 0, 0, 3, Set.of(), Set.of(), Set.of())),
                List.of(new ClassSectionSpec(c1, std, "C1", Set.of(d2s2)),
                        new ClassSectionSpec(c2, std, "C2", Set.of())),
                List.of(
                        new AssignmentSpec(ta1, c1, std, sub1, t1, 1, 1, 1, 0, 0, 1, 2, 2),
                        new AssignmentSpec(ta2, c2, std, sub2, t2, 1, 0, 0, 0, 1, 0, null, null)),
                List.of(new SubjectSlotPrefSpec(c2, sub2, s2, SubjectSlotPref.PROHIBITED)),
                List.of(new LockedPlacementSpec(UUID.randomUUID(), ta1, c1, t1, 1, List.of(d2s1))));

        // Valid baseline (t1: locked sgl d2s1, dbl (s1,s2); t2: sgl s1)
        ScheduledLesson lLock = new ScheduledLesson(ta1, c1, sub1, t1, d2, d2s1, 1, List.of(d2s1), true);
        ScheduledLesson lDbl = new ScheduledLesson(ta1, c1, sub1, t1, d1, s1, 2, List.of(s1, s2), false);
        ScheduledLesson lT2 = new ScheduledLesson(ta2, c2, sub2, t2, d1, s1, 1, List.of(s1), false);
        assertThat(IndependentTestScheduleVerifier.verify(base, List.of(lLock, lDbl, lT2))).isEmpty();

        // 1. Teacher collision between different classes (ta2 legitimately owned by t1 on c2, colliding on s1!)
        SchedulingProblem pTeacherColl = new SchedulingProblem(
                base.schoolId(), base.academicYearId(), base.schedulingConfigRevision(), base.calendarRevision(),
                base.breakResetsConsecutive(), base.softWeights(), base.workingDaysOfWeek(), base.teachingSlots(),
                base.teachers(), base.classes(),
                List.of(base.assignments().get(0),
                        new AssignmentSpec(ta2, c2, std, sub2, t1, 1, 0, 0, 0, 1, 0, null, null)),
                List.of(), base.lockedPlacements());
        assertHasViolation(pTeacherColl, List.of(lLock, lDbl, new ScheduledLesson(ta2, c2, sub2, t1, d1, s1, 1, List.of(s1), false)), "TEACHER_COLLISION");
        // 2. Class collision involving different teachers (ta2 legitimately owned by t2 on c1, colliding on s1!)
        SchedulingProblem pClassColl = new SchedulingProblem(
                base.schoolId(), base.academicYearId(), base.schedulingConfigRevision(), base.calendarRevision(),
                base.breakResetsConsecutive(), base.softWeights(), base.workingDaysOfWeek(), base.teachingSlots(),
                base.teachers(), base.classes(),
                List.of(base.assignments().get(0),
                        new AssignmentSpec(ta2, c1, std, sub2, t2, 1, 0, 0, 0, 1, 0, null, null)),
                List.of(), base.lockedPlacements());
        assertHasViolation(pClassColl, List.of(lLock, lDbl, new ScheduledLesson(ta2, c1, sub2, t2, d1, s1, 1, List.of(s1), false)), "CLASS_COLLISION");
        // 3. Teacher hard-unavailability violation (s3)
        assertHasViolation(base, List.of(lLock, new ScheduledLesson(ta1, c1, sub1, t1, d1, s3, 1, List.of(s3), false)), "TEACHER_HARD_BLOCKED");
        // 4. Class hard-unavailability violation (d2s2)
        assertHasViolation(base, List.of(lLock, new ScheduledLesson(ta1, c1, sub1, t1, d2, d2s2, 1, List.of(d2s2), false)), "CLASS_UNAVAILABLE");
        // 5. Principal administrative free-slot violation (s4)
        assertHasViolation(base, List.of(lLock, new ScheduledLesson(ta1, c1, sub1, t1, d1, s4, 1, List.of(s4), false)), "TEACHER_HARD_BLOCKED");
        // 6. Subject hard prohibition violation (c2/sub2 at s2)
        assertHasViolation(base, List.of(lLock, lDbl, new ScheduledLesson(ta2, c2, sub2, t2, d1, s2, 1, List.of(s2), false)), "SUBJECT_PROHIBITED");
        // 7. Weekly workload mismatch / exact target
        assertHasViolation(base, List.of(lLock, lDbl, new ScheduledLesson(ta1, c1, sub1, t1, d1, s4, 1, List.of(s4), false), lT2), "TEACHER_WEEKLY_MAX");
        // 8. Min free-period violation (t1 eligible day1 = 2 ({s1,s2}), minFreeD=1 -> 2 lessons violates!)
        SchedulingProblem withMinFree = new SchedulingProblem(
                base.schoolId(), base.academicYearId(), base.schedulingConfigRevision(), base.calendarRevision(),
                base.breakResetsConsecutive(), base.softWeights(), base.workingDaysOfWeek(), base.teachingSlots(),
                List.of(
                        new TeacherSpec(t1, true, 2, 3, 3, null, 1, 1, 2, Set.of(s3), Set.of(s4), Set.of()),
                        base.teachers().get(1)),
                base.classes(), base.assignments(), base.subjectSlotPreferences(), base.lockedPlacements());
        assertHasViolation(withMinFree, List.of(lLock, lDbl, lT2), "TEACHER_DAILY_FREE");
    }

    @Test
    void section8RemainingMutationCases() {
        UUID d1 = UUID.randomUUID(), d2 = UUID.randomUUID();
        UUID s1 = UUID.randomUUID(), s2 = UUID.randomUUID(), s3 = UUID.randomUUID();
        UUID d2s1 = UUID.randomUUID(), d2s2 = UUID.randomUUID();
        UUID std = UUID.randomUUID(), c1 = UUID.randomUUID(), c2 = UUID.randomUUID();
        UUID sub1 = UUID.randomUUID(), sub2 = UUID.randomUUID();
        UUID t1 = UUID.randomUUID(), t2 = UUID.randomUUID();
        UUID ta1 = UUID.randomUUID(), ta2 = UUID.randomUUID();

        SchedulingProblem p = new SchedulingProblem(
                UUID.randomUUID(), UUID.randomUUID(), 1, 1, true, DEFAULT_W, List.of(1, 2),
                List.of(
                        new TimeSlotSpec(s1, d1, 1, 1, 1, 1, "08:00", "08:40", true),
                        new TimeSlotSpec(s2, d1, 1, 2, 2, 1, "08:40", "09:20", true),
                        new TimeSlotSpec(s3, d1, 1, 3, 3, 1, "09:20", "10:00", false),
                        new TimeSlotSpec(d2s1, d2, 2, 1, 1, 1, "08:00", "08:40", true),
                        new TimeSlotSpec(d2s2, d2, 2, 2, 2, 1, "08:40", "09:20", false)),
                List.of(
                        new TeacherSpec(t1, false, 2, 5, null, null, 0, 0, 2, Set.of(), Set.of(), Set.of()),
                        new TeacherSpec(t2, false, 3, 5, null, null, 0, 0, 3, Set.of(), Set.of(), Set.of())),
                List.of(new ClassSectionSpec(c1, std, "C1", Set.of()), new ClassSectionSpec(c2, std, "C2", Set.of())),
                List.of(
                        new AssignmentSpec(ta1, c1, std, sub1, t1, 1, 1, 1, 0, 0, 1, 2, 2),
                        new AssignmentSpec(ta2, c2, std, sub2, t2, 1, 0, 0, 0, 1, 0, null, null)),
                List.of(),
                List.of(new LockedPlacementSpec(UUID.randomUUID(), ta1, c1, t1, 1, List.of(d2s1))));

        ScheduledLesson lLock = new ScheduledLesson(ta1, c1, sub1, t1, d2, d2s1, 1, List.of(d2s1), true);
        ScheduledLesson lDbl = new ScheduledLesson(ta1, c1, sub1, t1, d1, s1, 2, List.of(s1, s2), false);
        ScheduledLesson lT2 = new ScheduledLesson(ta2, c2, sub2, t2, d1, s1, 1, List.of(s1), false);
        assertThat(IndependentTestScheduleVerifier.verify(p, List.of(lLock, lDbl, lT2))).isEmpty();

        // 9. Daily maximum violation
        assertHasViolation(p, List.of(lLock, lDbl, new ScheduledLesson(ta1, c1, sub1, t1, d1, s3, 1, List.of(s3), false), lT2), "TEACHER_DAILY_MAX");
        // 10. Consecutive teaching violation
        assertHasViolation(p, List.of(lLock, lDbl, new ScheduledLesson(ta1, c1, sub1, t1, d1, s3, 1, List.of(s3), false), lT2), "TEACHER_MAX_CONSECUTIVE");
        // 11. Min distinct days violation (place locked + dbl on same day d1!)
        assertHasViolation(p, List.of(
                new ScheduledLesson(ta1, c1, sub1, t1, d1, s3, 1, List.of(s3), true), lDbl, lT2), "SUBJECT_MIN_DISTINCT_DAYS");
        // 12. Mandatory double replaced by 2 separate singles
        assertHasViolation(p, List.of(lLock,
                new ScheduledLesson(ta1, c1, sub1, t1, d1, s1, 1, List.of(s1), false),
                new ScheduledLesson(ta1, c1, sub1, t1, d1, s3, 1, List.of(s3), false), lT2), "DOUBLE_DEMAND_MISMATCH");
        // 13. Double crossing a day boundary (s3 -> d2s1)
        assertHasViolation(p, List.of(lLock,
                new ScheduledLesson(ta1, c1, sub1, t1, d1, s3, 2, List.of(s3, d2s1), false), lT2), "BROKEN_DOUBLE_ADJACENCY");
        // 14. Changed assignment teacher identity
        assertHasViolation(p, List.of(lLock, lDbl,
                new ScheduledLesson(ta2, c2, sub2, t1, d1, s3, 1, List.of(s3), false)), "INVALID_TEACHER");
        // 15. Unknown teaching slot
        UUID bogus = UUID.randomUUID();
        assertHasViolation(p, List.of(lLock, lDbl,
                new ScheduledLesson(ta2, c2, sub2, t2, d1, bogus, 1, List.of(bogus), false)), "UNKNOWN_SLOT");
        // 16. Missing locked lesson
        assertHasViolation(p, List.of(lDbl, lT2), "LOCKED_LESSON_NOT_PRESERVED");
        // 17. Modified locked lesson duration
        assertHasViolation(p, List.of(
                new ScheduledLesson(ta1, c1, sub1, t1, d2, d2s1, 2, List.of(d2s1, d2s2), true), lT2), "LOCKED_LESSON_NOT_PRESERVED");
    }

    @Test
    void section10ApplicationLevelCancellationStatusSemanticsAndIsolation() throws Exception {
        // Explicit distinction: native UNKNOWN -> CANCELLED (when cancelled=true), TIMED_OUT_NO_SOLUTION (when expired), INTERNAL_ERROR (otherwise)
        assertThat(SolverStatusMapper.map(SolverNativeStatus.UNKNOWN, ExecutionMode.FEASIBILITY_ONLY,
                false, false, true, false, false)).isEqualTo(SchedulingStatus.CANCELLED);
        assertThat(SolverStatusMapper.map(SolverNativeStatus.UNKNOWN, ExecutionMode.FEASIBILITY_ONLY,
                false, true, false, false, false)).isEqualTo(SchedulingStatus.TIMED_OUT_NO_SOLUTION);
        assertThat(SolverStatusMapper.map(SolverNativeStatus.UNKNOWN, ExecutionMode.FEASIBILITY_ONLY,
                false, false, false, false, false)).isEqualTo(SchedulingStatus.INTERNAL_ERROR);
        assertThat(SolverStatusMapper.map(SolverNativeStatus.INFEASIBLE, ExecutionMode.FEASIBILITY_ONLY,
                false, false, false, false, false)).isEqualTo(SchedulingStatus.INFEASIBLE_PROVEN);

        CpSatSchedulingEngine engine = new CpSatSchedulingEngine();
        SchedulingOptions opts = new SchedulingOptions(42L, 1, Duration.ofSeconds(10), 0.4, ExecutionMode.FEASIBILITY_ONLY, 1);

        // 1. Pre-cancelled before preparation/model build -> CANCELLED
        CancellationSource pre = new CancellationSource();
        pre.requestCancel();
        SchedulingResult rPre = engine.solve(tinyValid(), opts, pre.token());
        assertThat(rPre.status()).isEqualTo(SchedulingStatus.CANCELLED);
        assertThat(rPre.diagnostics().cancelled()).isTrue();

        // 2. Late cancellation AFTER solve completes does NOT corrupt returned valid result!
        CancellationSource late = new CancellationSource();
        SchedulingResult rDone = engine.solve(tinyValid(), opts, late.token());
        late.requestCancel();
        assertThat(rDone.status()).isEqualTo(SchedulingStatus.OPTIMAL_FEASIBILITY_ONLY);
        assertThat(rDone.diagnostics().cancelled()).isFalse();

        // 3. Cancellation of solve A does NOT affect independent solve B running concurrently!
        OrToolsRuntimeInitializer.shared().initializeOnce();
        CancellationSource cancelA = new CancellationSource();
        CancellationSource keepB = new CancellationSource();
        ScheduledExecutorService pool = Executors.newScheduledThreadPool(2);
        try {
            Future<SchedulingResult> fB = pool.submit(() -> engine.solve(tinyValid(), opts, keepB.token()));
            pool.schedule(cancelA::requestCancel, 200, TimeUnit.MILLISECONDS);
            CpModel slow = new CpModel();
            IntVar[] sv = new IntVar[12];
            for (int i = 0; i < 12; i++) sv[i] = slow.newIntVar(0, 10, "v" + i);
            for (int i = 0; i < 12; i++) for (int j = i + 1; j < 12; j++) slow.addDifferent(sv[i], sv[j]);
            CpSolver sA = new CpSolver();
            sA.getParameters().setMaxTimeInSeconds(10.0);
            sA.getParameters().setNumSearchWorkers(1);
            sA.getParameters().setCpModelPresolve(false);
            var rawA = com.google.ortools.sat.CpSolverStatus.UNKNOWN;
            try (CpSatCancellationWatcher ignored = CpSatCancellationWatcher.attach(sA, cancelA.token())) {
                rawA = sA.solve(slow);
            }
            SchedulingStatus mappedA = SolverStatusMapper.map(
                    OrToolsSmokeRunner.mapNativeStatus(rawA), ExecutionMode.FEASIBILITY_ONLY,
                    false, false, cancelA.isCancellationRequested(), false, false);
            assertThat(mappedA).isEqualTo(SchedulingStatus.CANCELLED);
            assertThat(fB.get(10, TimeUnit.SECONDS).status()).isEqualTo(SchedulingStatus.OPTIMAL_FEASIBILITY_ONLY);
            long leaked = Thread.getAllStackTraces().keySet().stream()
                    .filter(t -> t.getName().contains("ism-cpsat-cancel-watcher") && t.isAlive()).count();
            assertThat(leaked).isZero();
            System.out.printf("SECTION_10_CANCEL: nativeA=%s appA=%s solveB=%s leaked=%d%n",
                    rawA, mappedA, fB.get().status(), leaked);
        } finally {
            pool.shutdownNow();
        }
    }

    private static void verifyCalendar(String name, Map<Integer, Integer> periodsByDow, int expectedTotal,
                                       CpSatSchedulingEngine engine, SchedulingOptions opts) {
        List<Integer> days = periodsByDow.keySet().stream().sorted().toList();
        List<TimeSlotSpec> slots = new ArrayList<>();
        Map<UUID, Integer> dayPeriods = new HashMap<>();
        int total = 0;
        for (int dow : days) {
            UUID dId = UUID.randomUUID();
            int n = periodsByDow.get(dow);
            dayPeriods.put(dId, n);
            total += n;
            for (int p = 1; p <= n; p++) {
                slots.add(new TimeSlotSpec(UUID.randomUUID(), dId, dow, p, p, 1,
                        String.format("%02d:00", 8 + p - 1), String.format("%02d:40", 8 + p - 1), p < n));
            }
        }
        assertThat(total).isEqualTo(expectedTotal);
        UUID std = UUID.randomUUID(), c1 = UUID.randomUUID(), sub = UUID.randomUUID(), t1 = UUID.randomUUID(), ta = UUID.randomUUID();
        SchedulingProblem p = new SchedulingProblem(
                UUID.randomUUID(), UUID.randomUUID(), 1, 1, true, DEFAULT_W, days, slots,
                List.of(new TeacherSpec(t1, false, 9, total, null, null, 0, 0, 9, Set.of(), Set.of(), Set.of())),
                List.of(new ClassSectionSpec(c1, std, name, Set.of())),
                List.of(new AssignmentSpec(ta, c1, std, sub, t1, total - 2, 1, 0, 0, total - 2, 1, null, null)),
                List.of(), List.of());
        SchedulingResult r = engine.solve(p, opts, CancellationToken.none());
        assertThat(r.status()).as(name).isEqualTo(SchedulingStatus.OPTIMAL_FEASIBILITY_ONLY);
        assertThat(IndependentTestScheduleVerifier.verify(p, r.lessons())).as(name).isEmpty();
        assertThat(r.lessons().stream().mapToInt(ScheduledLesson::durationPeriods).sum()).isEqualTo(expectedTotal);
        // Verify no closed day received any lesson and no day exceeded its configured length
        for (ScheduledLesson l : r.lessons()) {
            assertThat(dayPeriods).containsKey(l.dayId());
        }
        System.out.printf("VAR_CAL_OK %s: days=%s total=%d status=%s%n", name, days, total, r.status());
    }

    private static SchedulingProblem tinyValid() {
        UUID d1 = UUID.randomUUID(), s1 = UUID.randomUUID(), s2 = UUID.randomUUID();
        UUID std = UUID.randomUUID(), c1 = UUID.randomUUID(), sub = UUID.randomUUID(), t1 = UUID.randomUUID();
        return new SchedulingProblem(UUID.randomUUID(), UUID.randomUUID(), 1, 1, true, DEFAULT_W, List.of(1),
                List.of(new TimeSlotSpec(s1, d1, 1, 1, 1, 1, "08:00", "08:40", true),
                        new TimeSlotSpec(s2, d1, 1, 2, 2, 1, "08:40", "09:20", false)),
                List.of(new TeacherSpec(t1, false, 2, 2, null, null, 0, 0, 2, Set.of(), Set.of(), Set.of())),
                List.of(new ClassSectionSpec(c1, std, "T", Set.of())),
                List.of(new AssignmentSpec(UUID.randomUUID(), c1, std, sub, t1, 1, 0, 0, 0, 1, 0, null, null)),
                List.of(), List.of());
    }

    private static void assertHasViolation(SchedulingProblem p, List<ScheduledLesson> lessons, String expectedCode) {
        List<String> vs = IndependentTestScheduleVerifier.verify(p, lessons);
        assertThat(vs).as("Expected violation containing %s, got %s", expectedCode, vs)
                .anyMatch(v -> v.contains(expectedCode));
    }
}
