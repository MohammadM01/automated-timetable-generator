package io.github.mohammadm01.ismtimetables.scheduler.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mohammadm01.ismtimetables.scheduler.application.SchedulingPreparationService;
import io.github.mohammadm01.ismtimetables.scheduler.application.SchedulingPreparationService.PreparedSchedulingInput;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.AssignmentSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.ClassSectionSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.LockedPlacementSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.SoftRuleWeights;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.SubjectSlotPref;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.SubjectSlotPrefSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TeacherSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TimeSlotSpec;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Pure domain tests for Phase 15.0: solver status mapping, options/deadline/cancellation,
 * dense deterministic indexing, demand normalization, candidate reverse indexes, diagnostics,
 * and 250 deterministic randomized exhaustive candidate comparisons.
 */
class SchedulerDomainAndCandidateUnitTest {

    private static final SoftRuleWeights DEFAULT_W = new SoftRuleWeights(10, 15, 10, 5, 5, 8, 5, 12);

    @Test
    void solverStatusMappingDistinguishesAllOutcomesSafely() {
        // UNKNOWN is NEVER INFEASIBLE_PROVEN!
        assertThat(SolverStatusMapper.map(SolverNativeStatus.UNKNOWN, ExecutionMode.FEASIBILITY_ONLY,
                false, true, false, false, false)).isEqualTo(SchedulingStatus.TIMED_OUT_NO_SOLUTION);
        assertThat(SolverStatusMapper.map(SolverNativeStatus.UNKNOWN, ExecutionMode.FEASIBILITY_ONLY,
                false, false, false, false, false)).isEqualTo(SchedulingStatus.INTERNAL_ERROR);
        assertThat(SolverStatusMapper.map(SolverNativeStatus.UNKNOWN, ExecutionMode.TWO_STAGE_FEASIBILITY_THEN_OPTIMIZE,
                true, true, false, false, false)).isEqualTo(SchedulingStatus.TIMED_OUT_WITH_INCUMBENT);

        // Feasibility-only OPTIMAL is NEVER OPTIMAL_PROVEN!
        assertThat(SolverStatusMapper.map(SolverNativeStatus.OPTIMAL, ExecutionMode.FEASIBILITY_ONLY,
                true, false, false, false, false)).isEqualTo(SchedulingStatus.OPTIMAL_FEASIBILITY_ONLY);
        assertThat(SolverStatusMapper.map(SolverNativeStatus.OPTIMAL, ExecutionMode.TWO_STAGE_FEASIBILITY_THEN_OPTIMIZE,
                true, false, false, false, false)).isEqualTo(SchedulingStatus.OPTIMAL_PROVEN);

        // Proven infeasible, model invalid, cancelled, runtime unavailable, internal error
        assertThat(SolverStatusMapper.map(SolverNativeStatus.INFEASIBLE, ExecutionMode.FEASIBILITY_ONLY,
                false, false, false, false, false)).isEqualTo(SchedulingStatus.INFEASIBLE_PROVEN);
        assertThat(SolverStatusMapper.map(SolverNativeStatus.INFEASIBLE, ExecutionMode.FEASIBILITY_ONLY,
                true, false, false, false, false)).isEqualTo(SchedulingStatus.FEASIBLE);
        assertThat(SolverStatusMapper.map(SolverNativeStatus.MODEL_INVALID, ExecutionMode.FEASIBILITY_ONLY,
                false, false, false, false, false)).isEqualTo(SchedulingStatus.MODEL_INVALID);
        assertThat(SolverStatusMapper.map(SolverNativeStatus.FEASIBLE, ExecutionMode.FEASIBILITY_ONLY,
                true, false, true, false, false)).isEqualTo(SchedulingStatus.CANCELLED);
        assertThat(SolverStatusMapper.map(SolverNativeStatus.UNKNOWN, ExecutionMode.FEASIBILITY_ONLY,
                false, false, false, true, false)).isEqualTo(SchedulingStatus.RUNTIME_UNAVAILABLE);
        assertThat(SolverStatusMapper.map(SolverNativeStatus.UNKNOWN, ExecutionMode.FEASIBILITY_ONLY,
                false, false, false, false, true)).isEqualTo(SchedulingStatus.INTERNAL_ERROR);
    }

    @Test
    void optionsDeadlineAndPreCancelledPreparationBehaveCorrectly() {
        assertThatThrownBy(() -> new SchedulingOptions(1L, 0, Duration.ofSeconds(5), 0.4, ExecutionMode.FEASIBILITY_ONLY, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SchedulingOptions(1L, 2, Duration.ofMillis(10), 0.4, ExecutionMode.FEASIBILITY_ONLY, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SchedulingOptions(1L, 2, Duration.ofSeconds(5), 0.99, ExecutionMode.FEASIBILITY_ONLY, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SchedulingOptions(1L, 2, Duration.ofSeconds(5), 0.4, ExecutionMode.FEASIBILITY_ONLY, 9))
                .isInstanceOf(IllegalArgumentException.class);

        ExecutionDeadline expired = ExecutionDeadline.ofNanos(System.nanoTime() - 10_000_000L, 1_000_000L);
        assertThat(expired.isExpired()).isTrue();
        assertThat(expired.remainingNanos()).isZero();

        CancellationSource src = new CancellationSource();
        src.requestCancel();
        PreparedSchedulingInput prep = new SchedulingPreparationService().prepare(minimalProblem(true), src.token());
        assertThat(prep.cancelled()).isTrue();
        assertThat(prep.candidateDomain()).isNull();
    }

    @Test
    void denseIndexingRoundTripDemandNormalizationAndDoubleReverseIndexes() {
        SchedulingProblem p = minimalProblem(true);
        IndexedSchedulingProblem idx1 = IndexedSchedulingProblem.index(p);
        IndexedSchedulingProblem idx2 = IndexedSchedulingProblem.index(p);

        // Deterministic bidirectional UUID round-trips across repeated indexings
        for (int t = 0; t < idx1.numTeachers(); t++) {
            UUID id = idx1.teacher(t).teacherId();
            assertThat(idx1.teacherIndex(id)).isEqualTo(t);
            assertThat(idx2.teacherIndex(id)).isEqualTo(t);
        }
        for (int s = 0; s < idx1.numSlots(); s++) {
            UUID id = idx1.slot(s).slotId();
            assertThat(idx1.slotIndex(id)).isEqualTo(s);
            assertThat(idx2.slotIndex(id)).isEqualTo(s);
        }
        for (int a = 0; a < idx1.numAssignments(); a++) {
            UUID id = idx1.assignment(a).assignmentId();
            assertThat(idx1.assignmentIndex(id)).isEqualTo(a);
            assertThat(idx2.assignmentIndex(id)).isEqualTo(a);
        }

        // Science 7 = 3s + 2d, locked 1s + 1d => 3 locked, 4 remaining
        LessonDemandNormalizer.NormalizationResult norm = LessonDemandNormalizer.normalize(idx1);
        assertThat(norm.requiredSingles()).isEqualTo(3);
        assertThat(norm.requiredDoubles()).isEqualTo(2);
        assertThat(norm.lockedSingles()).isEqualTo(1);
        assertThat(norm.lockedDoubles()).isEqualTo(1);
        assertThat(norm.remainingSingles()).isEqualTo(2);
        assertThat(norm.remainingDoubles()).isEqualTo(1);
        assertThat(norm.totalRequiredPeriods()).isEqualTo(7);
        assertThat(norm.totalLockedPeriods()).isEqualTo(3);
        assertThat(norm.totalRemainingPeriods()).isEqualTo(4);

        // Candidate reverse index MUST include double block in BOTH occupied slots!
        CandidateDomain dom = SparseCandidateGenerator.generate(idx1, norm.demands(), CancellationToken.none());
        CandidatePlacement dbl = dom.allCandidates().stream()
                .filter(cp -> cp.durationPeriods() == 2).findFirst().orElseThrow();
        int[] occ = dbl.occupiedSlotIndices();
        assertThat(dom.candidatesForTeacherSlot(dbl.teacherIndex(), occ[0])).contains(dbl.candidateIndex());
        assertThat(dom.candidatesForTeacherSlot(dbl.teacherIndex(), occ[1])).contains(dbl.candidateIndex());
        assertThat(dom.candidatesForClassSlot(dbl.classIndex(), occ[0])).contains(dbl.candidateIndex());
        assertThat(dom.candidatesForClassSlot(dbl.classIndex(), occ[1])).contains(dbl.candidateIndex());

        // Zero-period opt-out with lock throws; negative remaining throws
        assertThatThrownBy(() -> new LessonDemand(0, 0, UUID.randomUUID(), 0, 0, 0, 1, 2, 3, -1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new LessonDemand(0, 0, UUID.randomUUID(), 0, 0, 0, 2, 2, 1, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void candidateDomainValidatorFlagsMissingAndInvalidCandidates() {
        UUID d1 = UUID.randomUUID();
        UUID s1 = UUID.randomUUID();
        UUID s2 = UUID.randomUUID();
        UUID std = UUID.randomUUID();
        UUID cls = UUID.randomUUID();
        UUID subj = UUID.randomUUID();
        UUID tch = UUID.randomUUID();
        UUID ta = UUID.randomUUID();

        // Double block required, but clock gap splits s1 (bg=1) and s2 (bg=2) => NO_VALID_DOUBLE_CANDIDATE!
        SchedulingProblem prob = new SchedulingProblem(
                UUID.randomUUID(), UUID.randomUUID(), 1, 1, true, DEFAULT_W,
                List.of(1),
                List.of(
                        new TimeSlotSpec(s1, d1, 1, 1, 1, 1, "09:00", "09:40", false),
                        new TimeSlotSpec(s2, d1, 1, 2, 2, 2, "10:00", "10:40", false)),
                List.of(new TeacherSpec(tch, false, 4, 20, null, null, 0, 0, 3, Set.of(), Set.of(), Set.of())),
                List.of(new ClassSectionSpec(cls, std, "V-G1", Set.of())),
                List.of(new AssignmentSpec(ta, cls, std, subj, tch, 0, 1, 0, 0, 0, 1, null, null)),
                List.of(), List.of());

        PreparedSchedulingInput prep = new SchedulingPreparationService().prepare(prob, CancellationToken.none());
        assertThat(prep.hasBlockingDiagnostics()).isTrue();
        assertThat(prep.diagnostics().get(0).code()).isEqualTo("NO_VALID_DOUBLE_CANDIDATE");
        assertThat(prep.diagnostics().get(0).constraintId()).isEqualTo("CON-H15");
    }

    @Test
    void randomizedExhaustiveIndependentCandidateComparison250Cases() {
        Random rng = new Random(150_2026L);
        for (int seed = 0; seed < 250; seed++) {
            int numDays = 1 + rng.nextInt(3);
            boolean breakResets = rng.nextBoolean();
            List<Integer> workingDays = new ArrayList<>();
            List<TimeSlotSpec> allSlots = new ArrayList<>();
            List<UUID> slotIds = new ArrayList<>();

            for (int d = 0; d < numDays; d++) {
                int dow = d + 1;
                workingDays.add(dow);
                UUID dayId = UUID.randomUUID();
                int periods = 2 + rng.nextInt(5); // 2..6 teaching periods per day
                int bg = 1;
                int min = 8 * 60;
                List<TimeSlotSpec> dayList = new ArrayList<>();
                for (int p = 0; p < periods; p++) {
                    boolean breakOrGap = p > 0 && rng.nextInt(5) == 0;
                    if (breakOrGap) {
                        bg++;
                        min += 20; // explicit break or clock gap
                    }
                    String st = String.format("%02d:%02d", min / 60, min % 60);
                    String en = String.format("%02d:%02d", (min + 40) / 60, (min + 40) % 60);
                    min += 40;
                    UUID sid = UUID.randomUUID();
                    slotIds.add(sid);
                    dayList.add(new TimeSlotSpec(sid, dayId, dow, p + 1, p + 1, bg, st, en, false));
                }
                for (int p = 0; p < dayList.size(); p++) {
                    TimeSlotSpec cur = dayList.get(p);
                    boolean adj = p + 1 < dayList.size() && cur.breakGroupNo() == dayList.get(p + 1).breakGroupNo();
                    allSlots.add(new TimeSlotSpec(cur.slotId(), cur.dayId(), cur.dayOfWeek(), cur.sequenceNo(),
                            cur.teachingSequenceNo(), cur.breakGroupNo(), cur.startTime(), cur.endTime(), adj));
                }
            }

            UUID std = UUID.randomUUID();
            UUID cls = UUID.randomUUID();
            UUID subj = UUID.randomUUID();
            UUID tch = UUID.randomUUID();
            UUID ta = UUID.randomUUID();

            Set<UUID> tchBlocked = new HashSet<>();
            Set<UUID> adminFree = new HashSet<>();
            Set<UUID> clsUnavail = new HashSet<>();
            List<SubjectSlotPrefSpec> subjPrefs = new ArrayList<>();
            for (UUID sid : slotIds) {
                int r = rng.nextInt(12);
                if (r == 0) tchBlocked.add(sid);
                else if (r == 1) adminFree.add(sid);
                if (rng.nextInt(10) == 0) clsUnavail.add(sid);
                int pr = rng.nextInt(10);
                if (pr == 0) subjPrefs.add(new SubjectSlotPrefSpec(cls, subj, sid, SubjectSlotPref.PROHIBITED));
                else if (pr == 1) subjPrefs.add(new SubjectSlotPrefSpec(cls, subj, sid, SubjectSlotPref.AVOIDED));
                else if (pr == 2) subjPrefs.add(new SubjectSlotPrefSpec(cls, subj, sid, SubjectSlotPref.PREFERRED));
            }

            // Pick 0..2 valid-looking random locked single slots
            List<LockedPlacementSpec> locks = new ArrayList<>();
            Set<UUID> lockedSlots = new HashSet<>();
            for (TimeSlotSpec ts : allSlots) {
                if (locks.size() >= 2) break;
                if (rng.nextInt(9) == 0
                        && !tchBlocked.contains(ts.slotId())
                        && !adminFree.contains(ts.slotId())
                        && !clsUnavail.contains(ts.slotId())
                        && subjPrefs.stream().noneMatch(p -> p.timeSlotId().equals(ts.slotId()) && p.preference() == SubjectSlotPref.PROHIBITED)) {
                    locks.add(new LockedPlacementSpec(UUID.randomUUID(), ta, cls, tch, 1, List.of(ts.slotId())));
                    lockedSlots.add(ts.slotId());
                }
            }

            int maxDaily = 1 + rng.nextInt(5);
            Integer maxConsec = rng.nextBoolean() ? (1 + rng.nextInt(4)) : null;

            SchedulingProblem prob = new SchedulingProblem(
                    UUID.randomUUID(), UUID.randomUUID(), 1, 1, breakResets, DEFAULT_W,
                    workingDays, allSlots,
                    List.of(new TeacherSpec(tch, rng.nextBoolean(), maxDaily, 30, null, null, 0, 0, maxConsec,
                            tchBlocked, adminFree, Set.of())),
                    List.of(new ClassSectionSpec(cls, std, "R-G1", clsUnavail)),
                    List.of(new AssignmentSpec(ta, cls, std, subj, tch, locks.size() + 1, 1, locks.size(), 0, 1, 1, null, null)),
                    subjPrefs, locks);

            IndexedSchedulingProblem indexed = IndexedSchedulingProblem.index(prob);
            LessonDemandNormalizer.NormalizationResult norm = LessonDemandNormalizer.normalize(indexed);
            CandidateDomain prod = SparseCandidateGenerator.generate(indexed, norm.demands(), CancellationToken.none());

            // Collect production candidates as (duration, startSlotUUID) strings
            Set<String> prodSet = new TreeSet<>();
            for (CandidatePlacement cp : prod.allCandidates()) {
                prodSet.add(cp.durationPeriods() + ":" + indexed.slot(cp.startSlotIndex()).slotId());
            }

            // Independent naive reference enumeration (does NOT reuse SparseCandidateGenerator!)
            Set<String> refSet = independentEnumerate(prob, allSlots, tchBlocked, adminFree, clsUnavail, subjPrefs, lockedSlots, maxDaily, maxConsec, breakResets);

            assertThat(prodSet)
                    .as("Mismatch on seed=%d breakResets=%s maxDaily=%d maxConsec=%s", seed, breakResets, maxDaily, maxConsec)
                    .isEqualTo(refSet);
        }
    }

    private static Set<String> independentEnumerate(
            SchedulingProblem prob,
            List<TimeSlotSpec> slots,
            Set<UUID> tchBlocked,
            Set<UUID> adminFree,
            Set<UUID> clsUnavail,
            List<SubjectSlotPrefSpec> prefs,
            Set<UUID> lockedSlots,
            int maxDaily,
            Integer maxConsec,
            boolean breakResets
    ) {
        Set<UUID> prohibited = new HashSet<>();
        for (SubjectSlotPrefSpec sp : prefs) {
            if (sp.preference() == SubjectSlotPref.PROHIBITED) prohibited.add(sp.timeSlotId());
        }
        Set<String> out = new TreeSet<>();
        for (int dur = 1; dur <= 2; dur++) {
            if (maxConsec != null && maxConsec < dur) continue;
            for (int i = 0; i < slots.size(); i++) {
                TimeSlotSpec s1 = slots.get(i);
                List<TimeSlotSpec> occ = new ArrayList<>();
                occ.add(s1);
                if (dur == 2) {
                    if (i + 1 >= slots.size()) continue;
                    TimeSlotSpec s2 = slots.get(i + 1);
                    if (!s1.dayId().equals(s2.dayId()) || s1.breakGroupNo() != s2.breakGroupNo() || !s1.adjacentToNextTeachingSlot()) {
                        continue;
                    }
                    occ.add(s2);
                }
                boolean ok = true;
                for (TimeSlotSpec o : occ) {
                    if (tchBlocked.contains(o.slotId()) || adminFree.contains(o.slotId())
                            || clsUnavail.contains(o.slotId()) || prohibited.contains(o.slotId())
                            || lockedSlots.contains(o.slotId())) {
                        ok = false;
                        break;
                    }
                }
                if (!ok) continue;
                int dayLocks = 0;
                int run = 0;
                Integer prevBg = null;
                for (TimeSlotSpec ts : slots) {
                    if (!ts.dayId().equals(s1.dayId())) continue;
                    if (breakResets && prevBg != null && prevBg != ts.breakGroupNo()) run = 0;
                    boolean isL = lockedSlots.contains(ts.slotId());
                    boolean isP = occ.stream().anyMatch(x -> x.slotId().equals(ts.slotId()));
                    if (isL) dayLocks++;
                    if (isL || isP) {
                        run++;
                        if (maxConsec != null && run > maxConsec) {
                            ok = false;
                            break;
                        }
                    } else {
                        run = 0;
                    }
                    prevBg = ts.breakGroupNo();
                }
                if (ok && dayLocks + dur <= maxDaily) {
                    out.add(dur + ":" + s1.slotId());
                }
            }
        }
        return out;
    }

    private static SchedulingProblem minimalProblem(boolean adj) {
        UUID d1 = UUID.randomUUID();
        UUID s1 = UUID.randomUUID();
        UUID s2 = UUID.randomUUID();
        UUID s3 = UUID.randomUUID();
        UUID s4 = UUID.randomUUID();
        UUID s5 = UUID.randomUUID();
        UUID std = UUID.randomUUID();
        UUID cls = UUID.randomUUID();
        UUID subj = UUID.randomUUID();
        UUID tch = UUID.randomUUID();
        UUID ta = UUID.randomUUID();
        return new SchedulingProblem(
                UUID.randomUUID(), UUID.randomUUID(), 1, 1, true, DEFAULT_W,
                List.of(1),
                List.of(
                        new TimeSlotSpec(s1, d1, 1, 1, 1, 1, "08:00", "08:40", adj),
                        new TimeSlotSpec(s2, d1, 1, 2, 2, 1, "08:40", "09:20", false),
                        new TimeSlotSpec(s3, d1, 1, 3, 3, 2, "09:40", "10:20", adj),
                        new TimeSlotSpec(s4, d1, 1, 4, 4, 2, "10:20", "11:00", adj),
                        new TimeSlotSpec(s5, d1, 1, 5, 5, 2, "11:00", "11:40", false)),
                List.of(new TeacherSpec(tch, false, 6, 30, null, null, 0, 0, 4, Set.of(), Set.of(), Set.of())),
                List.of(new ClassSectionSpec(cls, std, "V-G1", Set.of())),
                List.of(new AssignmentSpec(ta, cls, std, subj, tch, 3, 2, 1, 1, 2, 1, null, null)),
                List.of(new SubjectSlotPrefSpec(cls, subj, s4, SubjectSlotPref.AVOIDED)),
                List.of(
                        new LockedPlacementSpec(UUID.randomUUID(), ta, cls, tch, 2, List.of(s1, s2)),
                        new LockedPlacementSpec(UUID.randomUUID(), ta, cls, tch, 1, List.of(s3))));
    }
}
