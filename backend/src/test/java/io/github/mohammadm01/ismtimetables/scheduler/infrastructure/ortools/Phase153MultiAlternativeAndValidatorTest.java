package io.github.mohammadm01.ismtimetables.scheduler.infrastructure.ortools;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mohammadm01.ismtimetables.scheduler.domain.CancellationSource;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ExecutionMode;
import io.github.mohammadm01.ismtimetables.scheduler.domain.MultiAlternativeResult;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingOptions;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.AssignmentSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.ClassSectionSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.LockedPlacementSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.SoftRuleWeights;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TeacherSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TimeSlotSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingStatus;
import io.github.mohammadm01.ismtimetables.scheduler.domain.TimetableAlternative;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

class Phase153MultiAlternativeAndValidatorTest {

    private static final SoftRuleWeights WEIGHTS = new SoftRuleWeights(10, 20, 15, 5, 5, 10, 5, 10);

    private SchedulingProblem multiSolutionFixture() {
        UUID school = UUID.randomUUID();
        UUID year = UUID.randomUUID();
        List<TimeSlotSpec> slots = new ArrayList<>();
        List<Integer> dows = List.of(1, 2, 3);
        for (int d : dows) {
            UUID dayId = UUID.nameUUIDFromBytes(("day-" + d).getBytes());
            for (int p = 1; p <= 4; p++) {
                UUID sid = UUID.nameUUIDFromBytes(("slot-" + d + "-" + p).getBytes());
                slots.add(new TimeSlotSpec(sid, dayId, d, p, p, 1,
                        String.format("%02d:00", 7 + p), String.format("%02d:40", 7 + p), p < 4));
            }
        }
        UUID std = UUID.randomUUID();
        List<TeacherSpec> teachers = new ArrayList<>();
        List<ClassSectionSpec> classes = new ArrayList<>();
        List<AssignmentSpec> assigns = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            UUID tid = UUID.nameUUIDFromBytes(("t-" + i).getBytes());
            UUID cid = UUID.nameUUIDFromBytes(("c-" + i).getBytes());
            UUID sub = UUID.nameUUIDFromBytes(("sub-" + i).getBytes());
            teachers.add(new TeacherSpec(tid, false, 4, 12, null, null, 0, 0, 3,
                    Set.of(), Set.of(), Set.of()));
            classes.add(new ClassSectionSpec(cid, std, "Class " + (i + 1), Set.of()));
            for (int j = 0; j < 3; j++) {
                UUID subj = UUID.nameUUIDFromBytes(("sub-" + j).getBytes());
                UUID tj = UUID.nameUUIDFromBytes(("t-" + ((i + j) % 3)).getBytes());
                assigns.add(new AssignmentSpec(
                        UUID.nameUUIDFromBytes(("a-" + i + "-" + j).getBytes()),
                        cid, std, subj, tj, 3, 0, 0, 0, 3, 0, null, null));
            }
            // keep sub unused warning away
            assertThat(sub).isNotNull();
        }
        // Add 1 locked lesson on Day 1 P1
        UUID lockA = assigns.get(0).assignmentId();
        UUID lockS = slots.get(0).slotId();
        AssignmentSpec orig = assigns.get(0);
        assigns.set(0, new AssignmentSpec(orig.assignmentId(), orig.classSectionId(), orig.standardId(),
                orig.subjectId(), orig.teacherId(), 3, 0, 1, 0, 2, 0, null, null));
        List<LockedPlacementSpec> locks = List.of(
                new LockedPlacementSpec(UUID.randomUUID(), lockA, orig.classSectionId(), orig.teacherId(), 1, List.of(lockS))
        );
        return new SchedulingProblem(school, year, 1L, 1L, true, WEIGHTS, dows, slots,
                teachers, classes, assigns, List.of(), locks);
    }

    private SchedulingProblem singleSolutionOnlyFixture() {
        UUID school = UUID.randomUUID();
        UUID year = UUID.randomUUID();
        UUID d1 = UUID.randomUUID();
        UUID s1 = UUID.randomUUID();
        UUID t1 = UUID.randomUUID();
        UUID c1 = UUID.randomUUID();
        UUID std = UUID.randomUUID();
        UUID sub = UUID.randomUUID();
        UUID a1 = UUID.randomUUID();
        return new SchedulingProblem(
                school, year, 1L, 1L, true, WEIGHTS, List.of(1),
                List.of(new TimeSlotSpec(s1, d1, 1, 1, 1, 1, "08:00", "08:40", false)),
                List.of(new TeacherSpec(t1, false, 1, 1, null, null, 0, 0, null, Set.of(), Set.of(), Set.of())),
                List.of(new ClassSectionSpec(c1, std, "Only1", Set.of())),
                List.of(new AssignmentSpec(a1, c1, std, sub, t1, 1, 0, 0, 0, 1, 0, null, null)),
                List.of(), List.of()
        );
    }

    private SchedulingProblem infeasibleFixture() {
        UUID school = UUID.randomUUID();
        UUID year = UUID.randomUUID();
        UUID d1 = UUID.randomUUID();
        UUID s1 = UUID.randomUUID();
        UUID s2 = UUID.randomUUID();
        UUID t1 = UUID.randomUUID();
        UUID t2 = UUID.randomUUID();
        UUID c1 = UUID.randomUUID();
        UUID std = UUID.randomUUID();
        // Both teachers are available on s1 & s2 (so static weekly free check passes!),
        // but both must teach class c1 at s1 (due to class unavailability on s2) => CP-SAT INFEASIBLE_PROVEN!
        // Actually even better: 2 classes, 1 shared teacher with maxDaily=1 on 1 day with 2 slots, 2 demands!
        return new SchedulingProblem(
                school, year, 1L, 1L, true, WEIGHTS, List.of(1),
                List.of(
                        new TimeSlotSpec(s1, d1, 1, 1, 1, 1, "08:00", "08:40", true),
                        new TimeSlotSpec(s2, d1, 1, 2, 2, 1, "08:40", "09:20", false)
                ),
                List.of(
                        new TeacherSpec(t1, false, 1, 2, null, null, 0, 0, null, Set.of(), Set.of(), Set.of()),
                        new TeacherSpec(t2, false, 1, 2, null, null, 0, 0, null, Set.of(), Set.of(), Set.of())
                ),
                List.of(new ClassSectionSpec(c1, std, "Inf1", Set.of())),
                List.of(
                        new AssignmentSpec(UUID.randomUUID(), c1, std, UUID.randomUUID(), t1, 1, 0, 0, 0, 1, 0, null, null),
                        new AssignmentSpec(UUID.randomUUID(), c1, std, UUID.randomUUID(), t2, 1, 0, 0, 0, 1, 0, null, null),
                        new AssignmentSpec(UUID.randomUUID(), c1, std, UUID.randomUUID(), t1, 1, 0, 0, 0, 1, 0, null, null)
                ),
                List.of(), List.of()
        );
    }

    @Test
    void generatesDistinctValidatedAndRankedAlternativesInTwoStageMode() {
        CpSatSchedulingEngine engine = new CpSatSchedulingEngine();
        SchedulingOptions opts = new SchedulingOptions(
                42L, 1, Duration.ofSeconds(15), 0.4,
                ExecutionMode.TWO_STAGE_FEASIBILITY_THEN_OPTIMIZE, 3);

        MultiAlternativeResult res = engine.solveAlternatives(multiSolutionFixture(), opts, null);
        assertThat(res.returnedAlternatives()).isEqualTo(3);
        assertThat(res.duplicatesRejected()).isZero();
        assertThat(res.invalidCandidatesRejected()).isZero();
        assertThat(res.minPairwiseDiversityPercent()).isGreaterThan(0.0);

        Set<String> hashes = new HashSet<>();
        long prevScore = Long.MIN_VALUE;
        for (int i = 0; i < res.alternatives().size(); i++) {
            TimetableAlternative alt = res.alternatives().get(i);
            assertThat(alt.rank()).isEqualTo(i + 1);
            assertThat(alt.validation().valid()).isTrue();
            assertThat(alt.validation().hardViolationCount()).isZero();
            assertThat(hashes.add(alt.canonicalHash())).isTrue();
            assertThat(alt.qualityScore()).isGreaterThanOrEqualTo(prevScore);
            prevScore = alt.qualityScore();
        }
    }

    @Test
    void singleSolutionFixtureReturnsHonestlyOneNotInfeasible() {
        CpSatSchedulingEngine engine = new CpSatSchedulingEngine();
        SchedulingOptions opts = new SchedulingOptions(
                42L, 1, Duration.ofSeconds(10), 0.4,
                ExecutionMode.FEASIBILITY_ONLY, 3);

        MultiAlternativeResult res = engine.solveAlternatives(singleSolutionOnlyFixture(), opts, null);
        assertThat(res.returnedAlternatives()).isEqualTo(1);
        assertThat(res.overallStatus()).isNotEqualTo(SchedulingStatus.INFEASIBLE_PROVEN);
        assertThat(res.alternatives().get(0).validation().valid()).isTrue();
        assertThat(res.incompleteReason()).containsIgnoringCase("exhausted");
    }

    @Test
    void infeasibleFixtureReturnsInfeasibleProvenWithZeroAlternatives() {
        CpSatSchedulingEngine engine = new CpSatSchedulingEngine();
        SchedulingOptions opts = new SchedulingOptions(
                42L, 1, Duration.ofSeconds(10), 0.4,
                ExecutionMode.FEASIBILITY_ONLY, 3);

        MultiAlternativeResult res = engine.solveAlternatives(infeasibleFixture(), opts, null);
        assertThat(res.returnedAlternatives()).isZero();
        assertThat(res.overallStatus()).isEqualTo(SchedulingStatus.INFEASIBLE_PROVEN);
        assertThat(res.timedOut()).isFalse();
    }

    @Test
    void preCancelledTokenStopsImmediately() {
        CpSatSchedulingEngine engine = new CpSatSchedulingEngine();
        CancellationSource cs = new CancellationSource();
        cs.requestCancel();
        SchedulingOptions opts = new SchedulingOptions(
                42L, 1, Duration.ofSeconds(10), 0.4,
                ExecutionMode.FEASIBILITY_ONLY, 3);

        MultiAlternativeResult res = engine.solveAlternatives(multiSolutionFixture(), opts, cs.token());
        assertThat(res.cancelled()).isTrue();
        assertThat(res.overallStatus()).isEqualTo(SchedulingStatus.CANCELLED);
        assertThat(res.returnedAlternatives()).isZero();
    }

    @Test
    void deterministicSingleWorkerProducesIdenticalCanonicalHashes() {
        CpSatSchedulingEngine engine = new CpSatSchedulingEngine();
        SchedulingProblem p = multiSolutionFixture();
        SchedulingOptions opts = new SchedulingOptions(
                101L, 1, Duration.ofSeconds(10), 0.4,
                ExecutionMode.FEASIBILITY_ONLY, 3);

        MultiAlternativeResult r1 = engine.solveAlternatives(p, opts, null);
        MultiAlternativeResult r2 = engine.solveAlternatives(p, opts, null);
        assertThat(r1.returnedAlternatives()).isEqualTo(3);
        assertThat(r1.alternatives().stream().map(TimetableAlternative::canonicalHash).toList())
                .isEqualTo(r2.alternatives().stream().map(TimetableAlternative::canonicalHash).toList());
    }

    @Test
    void concurrentIndependentAlternativeRequestsHaveNoSharedStateLeakage() throws Exception {
        CpSatSchedulingEngine engine = new CpSatSchedulingEngine();
        SchedulingProblem p1 = multiSolutionFixture();
        SchedulingProblem p2 = singleSolutionOnlyFixture();
        SchedulingOptions opts = new SchedulingOptions(
                7L, 1, Duration.ofSeconds(10), 0.4,
                ExecutionMode.FEASIBILITY_ONLY, 3);

        try (var pool = Executors.newFixedThreadPool(2)) {
            Future<MultiAlternativeResult> f1 = pool.submit((Callable<MultiAlternativeResult>) () ->
                    engine.solveAlternatives(p1, opts, null));
            Future<MultiAlternativeResult> f2 = pool.submit((Callable<MultiAlternativeResult>) () ->
                    engine.solveAlternatives(p2, opts, null));
            MultiAlternativeResult r1 = f1.get();
            MultiAlternativeResult r2 = f2.get();
            assertThat(r1.returnedAlternatives()).isEqualTo(3);
            assertThat(r2.returnedAlternatives()).isEqualTo(1);
            assertThat(r1.alternatives().stream().allMatch(a -> a.validation().valid())).isTrue();
            assertThat(r2.alternatives().get(0).validation().valid()).isTrue();
        }
    }
}
