package io.github.mohammadm01.ismtimetables;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mohammadm01.ismtimetables.scheduler.domain.CanonicalTimetableFingerprint;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CancellationToken;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ExecutionMode;
import io.github.mohammadm01.ismtimetables.scheduler.domain.IndependentScheduleValidator;
import io.github.mohammadm01.ismtimetables.scheduler.domain.MultiAlternativeResult;
import io.github.mohammadm01.ismtimetables.scheduler.domain.RoomSoftPenaltyEvaluator;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduleValidationResult;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduleViolation;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduledLesson;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingOptions;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.AssignmentSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.ClassSectionSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.LockedPlacementSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.RoomRequirementSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.RoomSoftWeights;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.RoomSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.SoftRuleWeights;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TeacherSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TimeSlotSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingResult;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingStatus;
import io.github.mohammadm01.ismtimetables.scheduler.infrastructure.ortools.CpSatSchedulingEngine;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Targeted Phase F13 solver, validator, and Canonical Fixture A room-allocation benchmark suite.
 */
class PhaseF13RoomsUnitAndSolverTest {

    private static final SoftRuleWeights ZERO_SOFT = new SoftRuleWeights(0, 0, 0, 0, 0, 0, 0, 0);
    private static final RoomSoftWeights DEFAULT_ROOM_SOFT = new RoomSoftWeights(25, 15, 20, 30, 20);

    @Test
    void disabledRoomSchedulingBehavesIdenticallyWithNullRoomIds() {
        SchedulingProblem prob = buildSmallProblem(false, false, false, 40, Set.of("projector"), false);
        SchedulingResult res = solveFast(prob);
        assertThat(res.status()).isIn(SchedulingStatus.FEASIBLE, SchedulingStatus.OPTIMAL_FEASIBILITY_ONLY, SchedulingStatus.OPTIMAL_PROVEN);
        assertThat(res.lessons()).allMatch(l -> l.roomId() == null);
        ScheduleValidationResult val = IndependentScheduleValidator.validate(prob, res.lessons());
        assertThat(val.valid()).isTrue();
    }

    @Test
    void twoClassesCompetingForOneSharedLabScheduleWithoutCollision() {
        SchedulingProblem prob = buildSmallProblem(true, true, false, 40, Set.of("pc"), false);
        SchedulingResult res = solveFast(prob);
        assertThat(res.status()).isIn(SchedulingStatus.FEASIBLE, SchedulingStatus.OPTIMAL_FEASIBILITY_ONLY, SchedulingStatus.OPTIMAL_PROVEN);
        ScheduleValidationResult val = IndependentScheduleValidator.validate(prob, res.lessons());
        assertThat(val.valid()).withFailMessage("Violations: %s", val.violations()).isTrue();

        // Verify the two classes never occupy the shared computer lab in the same slot
        Map<String, Integer> occ = new HashMap<>();
        for (ScheduledLesson l : res.lessons()) {
            for (UUID sid : l.occupiedSlotIds()) {
                String k = l.roomId() + ":" + sid;
                assertThat(occ.merge(k, 1, Integer::sum)).isEqualTo(1);
            }
        }
    }

    @Test
    void insufficientCapacityAndEquipmentMismatchAndInfeasibleLabAreRejected() {
        // Capacity 15 < class strength 35 => infeasible
        SchedulingProblem tinyCap = buildSmallProblem(true, true, false, 15, Set.of("pc"), false);
        SchedulingResult resTiny = solveFast(tinyCap);
        assertThat(resTiny.status()).isIn(SchedulingStatus.INFEASIBLE_PROVEN, SchedulingStatus.INVALID_INPUT);

        // Equipment mismatch: room has no "fume-hood"
        SchedulingProblem badEquip = buildSmallProblem(true, true, false, 40, Set.of("fume-hood"), false);
        SchedulingResult resEquip = solveFast(badEquip);
        assertThat(resEquip.status()).isIn(SchedulingStatus.INFEASIBLE_PROVEN, SchedulingStatus.INVALID_INPUT);
    }

    @Test
    void consecutiveDoubleLabBlockPreservesSameRoomContinuityAndUnavailableRoom() {
        SchedulingProblem prob = buildSmallProblem(true, true, true, 40, Set.of("pc"), true);
        SchedulingResult res = solveFast(prob);
        assertThat(res.status()).isIn(SchedulingStatus.FEASIBLE, SchedulingStatus.OPTIMAL_FEASIBILITY_ONLY, SchedulingStatus.OPTIMAL_PROVEN);
        ScheduleValidationResult val = IndependentScheduleValidator.validate(prob, res.lessons());
        assertThat(val.valid()).withFailMessage("Violations: %s", val.violations()).isTrue();
        assertThat(res.lessons()).anyMatch(l -> l.durationPeriods() == 2 && l.roomId() != null);
    }

    @Test
    void independentValidatorDetectsEveryRoomViolationCode() {
        SchedulingProblem prob = buildSmallProblem(true, true, false, 40, Set.of("pc"), false);
        SchedulingResult ok = solveFast(prob);
        assertThat(ok.status()).isIn(SchedulingStatus.FEASIBLE, SchedulingStatus.OPTIMAL_FEASIBILITY_ONLY, SchedulingStatus.OPTIMAL_PROVEN);
        UUID labId = prob.rooms().stream().filter(r -> r.category().equals("COMPUTER_LAB")).findFirst().orElseThrow().roomId();
        UUID room1 = prob.rooms().stream().filter(r -> r.roomCode().equals("R101")).findFirst().orElseThrow().roomId();

        // 1. Missing required room
        ScheduledLesson first = ok.lessons().get(0);
        List<ScheduledLesson> missing = new ArrayList<>(ok.lessons());
        missing.set(0, new ScheduledLesson(first.assignmentId(), first.classSectionId(), first.subjectId(),
                first.teacherId(), first.dayId(), first.startSlotId(), first.durationPeriods(),
                first.occupiedSlotIds(), first.locked(), null));
        assertHasCode(prob, missing, "MISSING_REQUIRED_ROOM");

        // 2. Unknown room
        List<ScheduledLesson> unknown = new ArrayList<>(ok.lessons());
        unknown.set(0, new ScheduledLesson(first.assignmentId(), first.classSectionId(), first.subjectId(),
                first.teacherId(), first.dayId(), first.startSlotId(), first.durationPeriods(),
                first.occupiedSlotIds(), first.locked(), UUID.randomUUID()));
        assertHasCode(prob, unknown, "UNKNOWN_OR_INACTIVE_ROOM");

        // 3. Force a room collision by assigning two lessons in same slot to R101
        if (ok.lessons().size() >= 2) {
            ScheduledLesson l0 = ok.lessons().get(0);
            ScheduledLesson l1 = new ScheduledLesson(
                    ok.lessons().get(1).assignmentId(), ok.lessons().get(1).classSectionId(),
                    ok.lessons().get(1).subjectId(), ok.lessons().get(1).teacherId(),
                    l0.dayId(), l0.startSlotId(), 1, List.of(l0.startSlotId()), false, room1
            );
            List<ScheduledLesson> colliding = new ArrayList<>(ok.lessons());
            colliding.set(0, new ScheduledLesson(l0.assignmentId(), l0.classSectionId(), l0.subjectId(),
                    l0.teacherId(), l0.dayId(), l0.startSlotId(), 1, List.of(l0.startSlotId()), false, room1));
            colliding.set(1, l1);
            assertHasCode(prob, colliding, "ROOM_COLLISION");
        }

        // 4. Category mismatch: put CS lab lesson in regular classroom R101
        List<ScheduledLesson> wrongCat = new ArrayList<>(ok.lessons());
        for (int i = 0; i < wrongCat.size(); i++) {
            ScheduledLesson l = wrongCat.get(i);
            if (labId.equals(l.roomId())) {
                wrongCat.set(i, new ScheduledLesson(l.assignmentId(), l.classSectionId(), l.subjectId(),
                        l.teacherId(), l.dayId(), l.startSlotId(), l.durationPeriods(),
                        l.occupiedSlotIds(), l.locked(), room1));
                break;
            }
        }
        assertHasCode(prob, wrongCat, "ROOM_CATEGORY_MISMATCH");

        // 5. Locked room violation
        UUID lockId = UUID.randomUUID();
        ScheduledLesson lkBase = ok.lessons().get(0);
        LockedPlacementSpec lockSpec = new LockedPlacementSpec(
                lockId, lkBase.assignmentId(), lkBase.classSectionId(), lkBase.teacherId(),
                lkBase.durationPeriods(), lkBase.occupiedSlotIds(), room1);
        SchedulingProblem withLock = new SchedulingProblem(
                prob.schoolId(), prob.academicYearId(), 1, 1, true, ZERO_SOFT,
                prob.workingDaysOfWeek(), prob.teachingSlots(), prob.teachers(),
                prob.classes(), prob.assignments(), List.of(), List.of(lockSpec),
                true, prob.rooms(), DEFAULT_ROOM_SOFT
        );
        List<ScheduledLesson> brokenLock = new ArrayList<>(ok.lessons());
        brokenLock.set(0, new ScheduledLesson(lkBase.assignmentId(), lkBase.classSectionId(), lkBase.subjectId(),
                lkBase.teacherId(), lkBase.dayId(), lkBase.startSlotId(), lkBase.durationPeriods(),
                lkBase.occupiedSlotIds(), true, labId));
        assertHasCode(withLock, brokenLock, "LOCKED_ROOM_VIOLATION");
    }

    @Test
    void canonicalFixtureARoomBenchmarks() {
        // 44 teachers, 22 classes, 1,096 weekly periods (Mon-Thu=9, Fri=5, Sat=9 = 50 slots)
        SchedulingProblem noRooms = buildFixtureADerivative(false, false);
        SchedulingProblem classroomsOnly = buildFixtureADerivative(true, false);
        SchedulingProblem classroomsAndLabs = buildFixtureADerivative(true, true);

        long m0 = usedMemMb();
        SchedulingResult rNo = solveFast(noRooms);
        assertThat(rNo.status()).isIn(SchedulingStatus.FEASIBLE, SchedulingStatus.OPTIMAL_FEASIBILITY_ONLY, SchedulingStatus.OPTIMAL_PROVEN);
        assertThat(IndependentScheduleValidator.validate(noRooms, rNo.lessons()).valid()).isTrue();
        System.out.printf("F13_BENCH noRooms: status=%s elapsedMs=%d cands=%d cons=%d memMB=%d%n",
                rNo.status(), rNo.metrics().totalNanos() / 1_000_000, rNo.metrics().decisionVariables(),
                rNo.metrics().totalConstraints(), Math.max(0, usedMemMb() - m0));

        long m1 = usedMemMb();
        SchedulingResult rCls = solveFast(classroomsOnly);
        assertThat(rCls.status()).isIn(SchedulingStatus.FEASIBLE, SchedulingStatus.OPTIMAL_FEASIBILITY_ONLY, SchedulingStatus.OPTIMAL_PROVEN);
        assertThat(IndependentScheduleValidator.validate(classroomsOnly, rCls.lessons()).valid()).isTrue();
        System.out.printf("F13_BENCH classrooms22: status=%s elapsedMs=%d cands=%d cons=%d util=%.1f%% memMB=%d%n",
                rCls.status(), rCls.metrics().totalNanos() / 1_000_000, rCls.metrics().decisionVariables(),
                rCls.metrics().totalConstraints(), roomUtilization(classroomsOnly, rCls.lessons()),
                Math.max(0, usedMemMb() - m1));

        long m2 = usedMemMb();
        SchedulingResult rLab = solveFast(classroomsAndLabs);
        assertThat(rLab.status())
                .withFailMessage("rLab status=%s diag=%s", rLab.status(), rLab.diagnostics())
                .isIn(SchedulingStatus.FEASIBLE, SchedulingStatus.OPTIMAL_FEASIBILITY_ONLY, SchedulingStatus.OPTIMAL_PROVEN);
        ScheduleValidationResult vLab = IndependentScheduleValidator.validate(classroomsAndLabs, rLab.lessons());
        assertThat(vLab.valid()).withFailMessage("Violations: %s", vLab.violations()).isTrue();
        System.out.printf("F13_BENCH classrooms22_labs4: status=%s elapsedMs=%d cands=%d cons=%d util=%.1f%% viol=%d memMB=%d%n",
                rLab.status(), rLab.metrics().totalNanos() / 1_000_000, rLab.metrics().decisionVariables(),
                rLab.metrics().totalConstraints(), roomUtilization(classroomsAndLabs, rLab.lessons()),
                vLab.hardViolationCount(), Math.max(0, usedMemMb() - m2));

        // Multiple room-enabled alternatives (3 alternatives)
        CpSatSchedulingEngine engine = new CpSatSchedulingEngine();
        SchedulingOptions altOpts = new SchedulingOptions(
                17L, 2, Duration.ofSeconds(30), 0.4, ExecutionMode.FEASIBILITY_ONLY, 3);
        long t0 = System.currentTimeMillis();
        MultiAlternativeResult multi = engine.solveAlternatives(classroomsAndLabs, altOpts, CancellationToken.none());
        long altMs = System.currentTimeMillis() - t0;
        assertThat(multi.alternatives()).hasSizeGreaterThanOrEqualTo(2);
        assertThat(multi.alternatives()).allMatch(a -> IndependentScheduleValidator.validate(classroomsAndLabs, a.lessons()).valid());
        System.out.printf("F13_BENCH multiAlts_rooms: count=%d totalMs=%d%n", multi.alternatives().size(), altMs);
    }

    @Test
    void roomEnabledTwoStageOptimizationMaintainsExactParityAndRoomFingerprinting() {
        SchedulingProblem base = buildSmallProblem(true, true, false, 40, Set.of("pc"), false);
        SchedulingProblem prob = new SchedulingProblem(
                base.schoolId(), base.academicYearId(), 1, 1, true,
                new SoftRuleWeights(10, 10, 5, 0, 0, 0, 5, 0),
                base.workingDaysOfWeek(), base.teachingSlots(), base.teachers(),
                base.classes(), base.assignments(), List.of(), List.of(),
                true, base.rooms(), DEFAULT_ROOM_SOFT
        );
        CpSatSchedulingEngine engine = new CpSatSchedulingEngine();
        SchedulingOptions twoStage = new SchedulingOptions(
                42L, 2, Duration.ofSeconds(10), 0.4, ExecutionMode.TWO_STAGE_FEASIBILITY_THEN_OPTIMIZE, 1);
        SchedulingResult res = engine.solve(prob, twoStage, CancellationToken.none());
        assertThat(res.status()).isIn(SchedulingStatus.FEASIBLE, SchedulingStatus.OPTIMAL_PROVEN, SchedulingStatus.OPTIMAL_FEASIBILITY_ONLY);
        assertThat(res.qualityReport()).isNotNull();
        assertThat(res.qualityReport().objectiveParityMatched()).isTrue();
        assertThat(RoomSoftPenaltyEvaluator.evaluate(prob, res.lessons()).totalWeightedPenalty()).isGreaterThanOrEqualTo(0L);

        // Fingerprinting must distinguish two schedules that differ ONLY by roomId
        ScheduledLesson first = res.lessons().get(0);
        UUID otherRoom = base.rooms().stream().map(RoomSpec::roomId).filter(id -> !id.equals(first.roomId())).findFirst().orElseThrow();
        List<ScheduledLesson> swappedRoom = new ArrayList<>(res.lessons());
        swappedRoom.set(0, new ScheduledLesson(first.assignmentId(), first.classSectionId(), first.subjectId(),
                first.teacherId(), first.dayId(), first.startSlotId(), first.durationPeriods(),
                first.occupiedSlotIds(), first.locked(), otherRoom));
        assertThat(CanonicalTimetableFingerprint.of(res.lessons()).sha256Hex())
                .isNotEqualTo(CanonicalTimetableFingerprint.of(swappedRoom).sha256Hex());
    }

    private static double roomUtilization(SchedulingProblem p, List<ScheduledLesson> lessons) {
        int occ = lessons.stream().mapToInt(ScheduledLesson::durationPeriods).sum();
        int cap = p.rooms().size() * p.teachingSlots().size();
        return cap == 0 ? 0.0 : (occ * 100.0) / cap;
    }

    private static long usedMemMb() {
        Runtime rt = Runtime.getRuntime();
        return (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);
    }

    private static void assertHasCode(SchedulingProblem p, List<ScheduledLesson> lessons, String code) {
        ScheduleValidationResult r = IndependentScheduleValidator.validate(p, lessons);
        assertThat(r.valid()).isFalse();
        assertThat(r.violations()).extracting(ScheduleViolation::code).contains(code);
    }

    private static SchedulingResult solveFast(SchedulingProblem p) {
        CpSatSchedulingEngine engine = new CpSatSchedulingEngine();
        SchedulingOptions opts = new SchedulingOptions(
                42L, 2, Duration.ofSeconds(20), 0.4, ExecutionMode.FEASIBILITY_ONLY, 1);
        return engine.solve(p, opts, CancellationToken.none());
    }

    private static SchedulingProblem buildSmallProblem(
            boolean roomsOn, boolean withSharedLab, boolean doubleBlock, int labCap,
            Set<String> labEquip, boolean blockOneSlot
    ) {
        UUID schoolId = UUID.randomUUID();
        UUID yearId = UUID.randomUUID();
        UUID stdId = UUID.randomUUID();
        UUID dayId = UUID.randomUUID();
        List<TimeSlotSpec> slots = new ArrayList<>();
        for (int p = 1; p <= 4; p++) {
            slots.add(new TimeSlotSpec(UUID.randomUUID(), dayId, 1, p, p, 1,
                    String.format("%02d:00", 7 + p), String.format("%02d:45", 7 + p), p < 4));
        }
        UUID r1 = UUID.randomUUID();
        UUID r2 = UUID.randomUUID();
        UUID lab = UUID.randomUUID();
        Set<UUID> labUnavail = blockOneSlot ? Set.of(slots.get(0).slotId()) : Set.of();

        List<RoomSpec> rooms = roomsOn
                ? List.of(
                        new RoomSpec(r1, "R101", "REGULAR_CLASSROOM", "Main", "1", 40, Set.of("board"), true, Set.of(), Set.of()),
                        new RoomSpec(r2, "R102", "REGULAR_CLASSROOM", "Main", "1", 40, Set.of("board"), true, Set.of(), Set.of()),
                        new RoomSpec(lab, "CLAB1", "COMPUTER_LAB", "Lab", "G", labCap, Set.of("pc"), true, labUnavail, Set.of())
                )
                : List.of();

        UUID c1 = UUID.randomUUID();
        UUID c2 = UUID.randomUUID();
        UUID t1 = UUID.randomUUID();
        UUID t2 = UUID.randomUUID();
        UUID subjMath = UUID.randomUUID();
        UUID subjCs = UUID.randomUUID();

        List<ClassSectionSpec> classes = List.of(
                new ClassSectionSpec(c1, stdId, "VIII A", Set.of(), 35, roomsOn ? r1 : null, Set.of()),
                new ClassSectionSpec(c2, stdId, "VIII B", Set.of(), 35, roomsOn ? r2 : null, Set.of())
        );
        List<TeacherSpec> teachers = List.of(
                new TeacherSpec(t1, false, 4, 4, null, null, 0, 0, 4, Set.of(), Set.of(), Set.of()),
                new TeacherSpec(t2, false, 4, 4, null, null, 0, 0, 4, Set.of(), Set.of(), Set.of())
        );
        RoomRequirementSpec csReq = (roomsOn && withSharedLab)
                ? new RoomRequirementSpec("COMPUTER_LAB", labEquip, null, lab, false, true)
                : null;
        int csDoubles = doubleBlock ? 1 : 0;
        int csSingles = doubleBlock ? 0 : 1;
        List<AssignmentSpec> assigns = List.of(
                new AssignmentSpec(UUID.randomUUID(), c1, stdId, subjMath, t1, 1, 0, 0, 0, 1, 0, null, null, null),
                new AssignmentSpec(UUID.randomUUID(), c1, stdId, subjCs, t2, csSingles, csDoubles, 0, 0, csSingles, csDoubles, null, null, csReq),
                new AssignmentSpec(UUID.randomUUID(), c2, stdId, subjCs, t1, 1, 0, 0, 0, 1, 0, null, null, csReq)
        );
        return new SchedulingProblem(schoolId, yearId, 1, 1, true, ZERO_SOFT,
                List.of(1), slots, teachers, classes, assigns, List.of(), List.of(),
                roomsOn, rooms, roomsOn ? DEFAULT_ROOM_SOFT : RoomSoftWeights.ZERO);
    }

    private static SchedulingProblem buildFixtureADerivative(boolean roomsOn, boolean withSharedLabs) {
        UUID schoolId = UUID.randomUUID();
        UUID yearId = UUID.randomUUID();
        int[] dayCounts = {9, 9, 9, 9, 5, 9}; // Mon-Thu=9, Fri=5, Sat=9 => 50 teaching slots
        List<UUID> dayIds = new ArrayList<>();
        List<TimeSlotSpec> slots = new ArrayList<>();
        for (int d = 0; d < dayCounts.length; d++) {
            UUID did = UUID.randomUUID();
            dayIds.add(did);
            int cnt = dayCounts[d];
            for (int p = 1; p <= cnt; p++) {
                boolean adj = p < cnt && p != 4; // recess after P4
                int bg = p <= 4 ? 1 : 2;
                slots.add(new TimeSlotSpec(UUID.randomUUID(), did, d + 1, p, p, bg,
                        String.format("%02d:00", 7 + p), String.format("%02d:45", 7 + p), adj));
            }
        }

        UUID stdId = UUID.randomUUID();
        List<RoomSpec> rooms = new ArrayList<>();
        List<UUID> homeRoomIds = new ArrayList<>();
        if (roomsOn) {
            for (int c = 0; c < 22; c++) {
                UUID rid = UUID.randomUUID();
                homeRoomIds.add(rid);
                rooms.add(new RoomSpec(rid, "R" + (101 + c), "REGULAR_CLASSROOM",
                        c < 11 ? "Block A" : "Block B", c % 2 == 0 ? "1" : "2",
                        45, Set.of("board", "projector"), true, Set.of(), Set.of()));
            }
            if (withSharedLabs) {
                for (int l = 0; l < 4; l++) {
                    rooms.add(new RoomSpec(UUID.randomUUID(), "LAB" + (l + 1),
                            l < 2 ? "COMPUTER_LAB" : "SCIENCE_LAB", "Lab Wing", "G",
                            45, l < 2 ? Set.of("pc", "projector") : Set.of("bench", "safety"),
                            true, Set.of(), Set.of()));
                }
            }
        }

        List<ClassSectionSpec> classes = new ArrayList<>();
        for (int c = 0; c < 22; c++) {
            classes.add(new ClassSectionSpec(UUID.randomUUID(), stdId, "CLS-" + (c + 1), Set.of(),
                    38, roomsOn ? homeRoomIds.get(c) : null, Set.of()));
        }

        List<TeacherSpec> teachers = new ArrayList<>();
        for (int t = 0; t < 44; t++) {
            teachers.add(new TeacherSpec(UUID.randomUUID(), t == 0, 8, 30,
                    null, null, 0, 0, 6, Set.of(), Set.of(), Set.of()));
        }

        // Exact 1,096 weekly periods across 22 classes (20 classes x 50 + 2 classes x 48 = 1,096)
        List<UUID> subjects = new ArrayList<>();
        for (int s = 0; s < 8; s++) subjects.add(UUID.randomUUID());
        RoomRequirementSpec csLabReq = (roomsOn && withSharedLabs)
                ? new RoomRequirementSpec("COMPUTER_LAB", Set.of("pc"), null, null, false, true)
                : null;
        RoomRequirementSpec sciLabReq = (roomsOn && withSharedLabs)
                ? new RoomRequirementSpec("SCIENCE_LAB", Set.of("bench"), null, null, false, true)
                : null;

        // Shared labs: 2 CS labs (100 slots) for 88 CS periods (88% util); 2 Sci labs (100 slots) for 84 Sci periods (84% util)
        int[] tLoad = new int[44];
        List<AssignmentSpec> assigns = new ArrayList<>();
        for (int c = 0; c < 22; c++) {
            int total = c < 20 ? 50 : 48;
            int[] split = {7, 7, 7, 7, 7, 7, 4, total - 46};
            for (int s = 0; s < 8; s++) {
                int bestT = 0;
                for (int t = 1; t < 44; t++) {
                    if (tLoad[t] < tLoad[bestT]) bestT = t;
                }
                int reqDoubles = (s == 6 && withSharedLabs) ? 1 : 0;
                int reqSingles = split[s] - (2 * reqDoubles);
                tLoad[bestT] += split[s];
                RoomRequirementSpec req = (s == 6) ? csLabReq : (s == 7 ? sciLabReq : null);
                assigns.add(new AssignmentSpec(
                        UUID.randomUUID(), classes.get(c).classSectionId(), stdId,
                        subjects.get(s), teachers.get(bestT).teacherId(),
                        reqSingles, reqDoubles, 0, 0, reqSingles, reqDoubles, null, null, req
                ));
            }
        }
        return new SchedulingProblem(schoolId, yearId, 1, 1, true, ZERO_SOFT,
                List.of(1, 2, 3, 4, 5, 6), slots, teachers, classes, assigns, List.of(), List.of(),
                roomsOn, rooms, roomsOn ? DEFAULT_ROOM_SOFT : RoomSoftWeights.ZERO);
    }
}
