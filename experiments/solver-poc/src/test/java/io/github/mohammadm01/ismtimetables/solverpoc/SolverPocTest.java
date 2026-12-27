package io.github.mohammadm01.ismtimetables.solverpoc;

import io.github.mohammadm01.ismtimetables.solverpoc.fixture.SyntheticFixtures;
import io.github.mohammadm01.ismtimetables.solverpoc.model.DomainModels.*;
import io.github.mohammadm01.ismtimetables.solverpoc.solver.CpSatSchedulingEngine;
import io.github.mohammadm01.ismtimetables.solverpoc.solver.CpSatSmokeTest;
import io.github.mohammadm01.ismtimetables.solverpoc.validation.IndependentScheduleValidator;
import io.github.mohammadm01.ismtimetables.solverpoc.validation.PreGenerationValidator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Automated JUnit 5 suite covering native loading, hard/soft constraints, pre-validation,
 * independent validator mutation rejection, alternatives, cancellation, immutability & scale.
 */
class SolverPocTest {

    private final CpSatSchedulingEngine engine = new CpSatSchedulingEngine();
    private final PreGenerationValidator preValidator = new PreGenerationValidator();
    private final IndependentScheduleValidator validator = new IndependentScheduleValidator();

    // 1. Native library loading
    @Test
    @Timeout(value = 15, unit = TimeUnit.SECONDS)
    void nativeLibraryLoadsCleanly() {
        double ms = CpSatSmokeTest.ensureNativeLoaded();
        assertTrue(ms >= 0.0);
    }

    // 2 & 3. Basic feasible + infeasible smoke
    @Test
    @Timeout(value = 15, unit = TimeUnit.SECONDS)
    void smokeTestFeasibleAndInfeasible() {
        CpSatSmokeTest.SmokeResult r = CpSatSmokeTest.run();
        assertTrue(r.nativeLoaded());
        assertEquals("OPTIMAL", r.feasibleStatus());
        assertEquals(8, r.xValue());
        assertEquals(2, r.yValue());
        assertEquals("INFEASIBLE", r.infeasibleStatus());
    }

    // 4. Tiny timetable generation + independent validation
    @Test
    @Timeout(value = 15, unit = TimeUnit.SECONDS)
    void tinyTimetableSolvesAndPassesIndependentValidation() {
        SchedulingProblem p = SyntheticFixtures.tinySchool(SoftWeights.balancedDefaults());
        SolveOutcome out = engine.solve(p, SolverOptions.defaults(Duration.ofSeconds(5), 1), CancellationToken.none());
        assertTrue(out.hasValidCandidate(), "Expected valid candidate: " + out);
        assertTrue(validator.validate(p, out.candidates().getFirst()).valid());
    }

    // 5 & 6. Shared teacher collision & class collision prevention
    @Test
    @Timeout(value = 15, unit = TimeUnit.SECONDS)
    void smallSchoolPreventsCollisionsAndPassesValidation() {
        SchedulingProblem p = SyntheticFixtures.smallSchool(SoftWeights.balancedDefaults());
        SolveOutcome out = engine.solve(p, SolverOptions.defaults(Duration.ofSeconds(10), 1), CancellationToken.none());
        assertTrue(out.hasValidCandidate(), "Expected valid small schedule: " + out);
        assertTrue(validator.validate(p, out.candidates().getFirst()).valid());
    }

    // 7. Weekly subject demand matches exact counts
    @Test
    @Timeout(value = 15, unit = TimeUnit.SECONDS)
    void weeklySubjectDemandExact() {
        SchedulingProblem p = SyntheticFixtures.tinySchool(SoftWeights.feasibilityOnly());
        SolveOutcome out = engine.solve(p, SolverOptions.defaults(Duration.ofSeconds(5), 1), CancellationToken.none());
        Map<String, Integer> sums = new HashMap<>();
        for (ScheduledLesson l : out.candidates().getFirst().lessons()) {
            sums.merge(l.assignmentId(), l.occupiedSlotIds().size(), Integer::sum);
        }
        for (TeachingAssignment a : p.assignments()) {
            assertEquals(a.weeklyPeriods(), sums.getOrDefault(a.id(), 0));
        }
    }

    // 8 & 9. Daily & weekly teacher workload limits
    @Test
    void preValidatorRejectsTeacherOverWeeklyAndDailyCap() {
        List<TimeSlot> slots = SyntheticFixtures.buildCalendar(new int[]{3, 3, 3, 3, 3}, new int[]{});
        // Daily max 2 over 5 days -> achievable 10 < assigned 12; weekly max 11 < 12
        Teacher t1 = new Teacher("T1", "Teacher-001", new TeacherWorkload(2, 11, null, 3, false), Set.of(), Set.of());
        ClassSection c1 = new ClassSection("C1", "V", "Class-V-G1", Set.of());
        Subject s1 = new Subject("S1", "MATH", "Subject-MATH");
        TeachingAssignment a1 = new TeachingAssignment("A1", "C1", "S1", "T1", 12, List.of(new LessonBlock(1, 12)));
        SchedulingProblem p = new SchedulingProblem("Overload", slots, List.of(t1), List.of(c1), List.of(s1),
            List.of(a1), List.of(), SoftWeights.feasibilityOnly(), true);
        ValidationResult res = preValidator.validate(p);
        assertFalse(res.valid());
        assertTrue(res.violations().stream().anyMatch(v -> v.code().equals("TEACHER_WEEKLY_CAPACITY_EXCEEDED")));
        assertTrue(res.violations().stream().anyMatch(v -> v.code().equals("TEACHER_DAILY_UPPER_BOUND_EXCEEDED")));
    }

    // 10. Principal with zero teaching periods
    @Test
    @Timeout(value = 15, unit = TimeUnit.SECONDS)
    void principalWithZeroPeriodsAccepted() {
        List<TimeSlot> slots = SyntheticFixtures.buildCalendar(new int[]{2, 2}, new int[]{});
        Teacher principal = new Teacher("P1", "Principal-001", new TeacherWorkload(0, 0, null, 1, true), Set.of(), Set.of());
        Teacher t1 = new Teacher("T1", "Teacher-001", new TeacherWorkload(2, 4, null, 2, false), Set.of(), Set.of());
        ClassSection c1 = new ClassSection("C1", "V", "Class-V-G1", Set.of());
        Subject s1 = new Subject("S1", "MATH", "Subject-MATH");
        TeachingAssignment a1 = new TeachingAssignment("A1", "C1", "S1", "T1", 2, List.of(new LessonBlock(1, 2)));
        SchedulingProblem p = new SchedulingProblem("ZeroPrincipal", slots, List.of(principal, t1),
            List.of(c1), List.of(s1), List.of(a1), List.of(), SoftWeights.feasibilityOnly(), true);
        SolveOutcome out = engine.solve(p, SolverOptions.defaults(Duration.ofSeconds(5), 1), CancellationToken.none());
        assertTrue(out.hasValidCandidate());
        assertTrue(out.candidates().getFirst().lessons().stream().noneMatch(l -> l.teacherId().equals("P1")));
    }

    // 11. Principal with limited periods rejected when exceeded
    @Test
    void principalOverLimitRejected() {
        List<TimeSlot> slots = SyntheticFixtures.buildCalendar(new int[]{3, 3}, new int[]{});
        Teacher principal = new Teacher("P1", "Principal-001", new TeacherWorkload(1, 2, null, 1, true), Set.of(), Set.of());
        ClassSection c1 = new ClassSection("C1", "V", "Class-V-G1", Set.of());
        Subject s1 = new Subject("S1", "MATH", "Subject-MATH");
        TeachingAssignment a1 = new TeachingAssignment("A1", "C1", "S1", "P1", 3, List.of(new LessonBlock(1, 3)));
        SchedulingProblem p = new SchedulingProblem("PrincipalOver", slots, List.of(principal),
            List.of(c1), List.of(s1), List.of(a1), List.of(), SoftWeights.feasibilityOnly(), true);
        SolveOutcome out = engine.solve(p, SolverOptions.defaults(Duration.ofSeconds(5), 1), CancellationToken.none());
        assertEquals(OutcomeStatus.VALIDATION_FAILED, out.status());
        assertTrue(out.diagnostics().stream().anyMatch(v -> v.code().startsWith("PRINCIPAL_")));
    }

    // 12. Mandatory free teaching periods enforced (breaks excluded!)
    @Test
    @Timeout(value = 15, unit = TimeUnit.SECONDS)
    void mandatoryFreePeriodsExcludeBreaks() {
        List<TimeSlot> slots = SyntheticFixtures.buildCalendar(new int[]{3}, new int[]{2}); // 3 teaching + 1 break
        Teacher t1 = new Teacher("T1", "Teacher-001", new TeacherWorkload(3, 3, 1, 3, false), Set.of(), Set.of());
        ClassSection c1 = new ClassSection("C1", "V", "Class-V-G1", Set.of());
        Subject s1 = new Subject("S1", "MATH", "Subject-MATH");
        TeachingAssignment a1 = new TeachingAssignment("A1", "C1", "S1", "T1", 3, List.of(new LessonBlock(1, 3)));
        SchedulingProblem p = new SchedulingProblem("MinFreeBroken", slots, List.of(t1), List.of(c1), List.of(s1),
            List.of(a1), List.of(), SoftWeights.feasibilityOnly(), true);
        assertEquals(OutcomeStatus.VALIDATION_FAILED,
            engine.solve(p, SolverOptions.defaults(Duration.ofSeconds(5), 1), CancellationToken.none()).status());
    }

    // 13. Teacher unavailability respected
    @Test
    @Timeout(value = 15, unit = TimeUnit.SECONDS)
    void teacherUnavailabilityNeverScheduled() {
        SchedulingProblem p = SyntheticFixtures.tinySchool(SoftWeights.feasibilityOnly());
        SolveOutcome out = engine.solve(p, SolverOptions.defaults(Duration.ofSeconds(5), 1), CancellationToken.none());
        for (ScheduledLesson l : out.candidates().getFirst().lessons()) {
            if (l.teacherId().equals("T-001")) assertFalse(l.occupiedSlotIds().contains("D3_P3"));
            if (l.teacherId().equals("T-002")) assertFalse(l.occupiedSlotIds().contains("D1_P1"));
        }
    }

    // 14. Valid double lecture never crosses break or day
    @Test
    @Timeout(value = 15, unit = TimeUnit.SECONDS)
    void doubleLectureRespectsContiguityAndBreaks() {
        SchedulingProblem p = SyntheticFixtures.tinySchool(SoftWeights.feasibilityOnly());
        SolveOutcome out = engine.solve(p, SolverOptions.defaults(Duration.ofSeconds(5), 1), CancellationToken.none());
        long doubles = out.candidates().getFirst().lessons().stream().filter(l -> l.durationPeriods() == 2).count();
        assertEquals(2, doubles);
        assertTrue(validator.validate(p, out.candidates().getFirst()).valid());
    }

    // 15. Invalid break-crossing block rejected
    @Test
    void doubleBlockWithOnlyBreakSeparatedSlotsRejected() {
        List<TimeSlot> slots = SyntheticFixtures.buildCalendar(new int[]{2}, new int[]{1}); // P1 | BREAK | P2
        Teacher t1 = new Teacher("T1", "Teacher-001", new TeacherWorkload(2, 2, null, 2, false), Set.of(), Set.of());
        ClassSection c1 = new ClassSection("C1", "V", "Class-V-G1", Set.of());
        Subject s1 = new Subject("S1", "LAB", "Subject-LAB");
        TeachingAssignment a1 = new TeachingAssignment("A1", "C1", "S1", "T1", 2, List.of(new LessonBlock(2, 1)));
        SchedulingProblem p = new SchedulingProblem("NoContiguous", slots, List.of(t1), List.of(c1), List.of(s1),
            List.of(a1), List.of(), SoftWeights.feasibilityOnly(), true);
        ValidationResult res = preValidator.validate(p);
        assertFalse(res.valid());
        assertTrue(res.violations().stream().anyMatch(v -> v.code().equals("NO_VALID_BLOCK_SLOT")));
    }

    // 16. Invalid day-crossing block rejected by validator
    @Test
    void validatorRejectsDayCrossingBlock() {
        SchedulingProblem p = SyntheticFixtures.tinySchool(SoftWeights.feasibilityOnly());
        SchedulingCandidate bad = new SchedulingCandidate(1, List.of(
            new ScheduledLesson("A-1", "C-V-G1", "SUBJ-MATH", "T-001", 2, List.of("D1_P3", "D2_P1"), false)
        ), new SolutionScore(0, Map.of()), "FAKE", 0, 0, 0, 0);
        ValidationResult vr = validator.validate(p, bad);
        assertFalse(vr.valid());
        assertTrue(vr.violations().stream().anyMatch(v -> v.code().equals("BLOCK_CROSSES_DAY")));
    }

    // 17. Locked lesson placed exactly
    @Test
    @Timeout(value = 15, unit = TimeUnit.SECONDS)
    void lockedLessonIsHonored() {
        SchedulingProblem base = SyntheticFixtures.tinySchool(SoftWeights.feasibilityOnly());
        LockedLesson lock = new LockedLesson("L-1", "A-1", "D2_P1", 2);
        SchedulingProblem locked = new SchedulingProblem(base.name(), base.timeSlots(), base.teachers(),
            base.classSections(), base.subjects(), base.assignments(), List.of(lock), base.softWeights(), true);
        SolveOutcome out = engine.solve(locked, SolverOptions.defaults(Duration.ofSeconds(5), 1), CancellationToken.none());
        assertTrue(out.hasValidCandidate());
        assertTrue(out.candidates().getFirst().lessons().stream()
            .anyMatch(l -> l.assignmentId().equals("A-1") && l.occupiedSlotIds().equals(List.of("D2_P1", "D2_P2")) && l.locked()));
    }

    // 18. Conflicting locked placements rejected
    @Test
    void conflictingLockedLessonsRejected() {
        SchedulingProblem base = SyntheticFixtures.tinySchool(SoftWeights.feasibilityOnly());
        List<LockedLesson> locks = List.of(
            new LockedLesson("L-1", "A-1", "D2_P1", 1),
            new LockedLesson("L-2", "A-3", "D2_P1", 1) // same teacher T-001 at D2_P1!
        );
        SchedulingProblem p = new SchedulingProblem(base.name(), base.timeSlots(), base.teachers(),
            base.classSections(), base.subjects(), base.assignments(), locks, base.softWeights(), true);
        ValidationResult vr = preValidator.validate(p);
        assertFalse(vr.valid());
        assertTrue(vr.violations().stream().anyMatch(v -> v.code().equals("CONFLICTING_LOCK_TEACHER")));
    }

    // 19. Invalid block sum decomposition rejected
    @Test
    void invalidLessonBlockSumRejected() {
        List<TimeSlot> slots = SyntheticFixtures.buildCalendar(new int[]{4, 4}, new int[]{});
        Teacher t1 = new Teacher("T1", "Teacher-001", new TeacherWorkload(4, 8, null, 4, false), Set.of(), Set.of());
        ClassSection c1 = new ClassSection("C1", "V", "Class-V-G1", Set.of());
        Subject s1 = new Subject("S1", "MATH", "Subject-MATH");
        TeachingAssignment a1 = new TeachingAssignment("A1", "C1", "S1", "T1", 7,
            List.of(new LessonBlock(2, 2), new LessonBlock(1, 2))); // 6 != 7!
        SchedulingProblem p = new SchedulingProblem("BadSum", slots, List.of(t1), List.of(c1), List.of(s1),
            List.of(a1), List.of(), SoftWeights.feasibilityOnly(), true);
        assertTrue(preValidator.validate(p).violations().stream().anyMatch(v -> v.code().equals("BLOCK_SUM_MISMATCH")));
    }

    // 20. Insufficient class weekly capacity rejected
    @Test
    void insufficientClassCapacityRejected() {
        List<TimeSlot> slots = SyntheticFixtures.buildCalendar(new int[]{2, 2}, new int[]{}); // 4 open slots
        Teacher t1 = new Teacher("T1", "Teacher-001", new TeacherWorkload(4, 8, null, 4, false), Set.of(), Set.of());
        ClassSection c1 = new ClassSection("C1", "V", "Class-V-G1", Set.of());
        Subject s1 = new Subject("S1", "MATH", "Subject-MATH");
        TeachingAssignment a1 = new TeachingAssignment("A1", "C1", "S1", "T1", 5, List.of(new LessonBlock(1, 5)));
        SchedulingProblem p = new SchedulingProblem("ClassFull", slots, List.of(t1), List.of(c1), List.of(s1),
            List.of(a1), List.of(), SoftWeights.feasibilityOnly(), true);
        assertTrue(preValidator.validate(p).violations().stream().anyMatch(v -> v.code().equals("CLASS_CAPACITY_EXCEEDED")));
    }

    // 21. Solver-proven infeasible problem that PASSES pre-validation
    @Test
    @Timeout(value = 15, unit = TimeUnit.SECONDS)
    void infeasibleProblemPassesPreValidationButSolverProvesInfeasible() {
        SchedulingProblem p = SyntheticFixtures.solverProvenInfeasible();
        assertTrue(preValidator.validate(p).valid(), "Must pass aggregate pre-validation first!");
        SolveOutcome out = engine.solve(p, SolverOptions.defaults(Duration.ofSeconds(5), 1), CancellationToken.none());
        assertEquals(OutcomeStatus.INFEASIBLE, out.status());
        assertEquals("INFEASIBLE", out.rawSolverStatus());
    }

    // 22a-k. Independent validator mutation rejection suite (11 distinct defect mutations!)
    @Test
    @Timeout(value = 15, unit = TimeUnit.SECONDS)
    void independentValidatorRejectsTeacherAndClassCollisions() {
        SchedulingProblem p = SyntheticFixtures.tinySchool(SoftWeights.feasibilityOnly());
        SchedulingCandidate valid = engine.solve(p, SolverOptions.defaults(Duration.ofSeconds(5), 1), CancellationToken.none())
            .candidates().getFirst();
        List<ScheduledLesson> base = valid.lessons();

        // Teacher collision mutation
        List<ScheduledLesson> tClash = new ArrayList<>(base);
        tClash.add(new ScheduledLesson("A-3", "C-V-G2", "SUBJ-MATH", "T-001", 1,
            List.of(base.getFirst().occupiedSlotIds().getFirst()), false));
        assertTrue(validator.validate(p, wrap(tClash)).violations().stream()
            .anyMatch(v -> v.code().equals("TEACHER_COLLISION")));

        // Class collision mutation
        List<ScheduledLesson> cClash = new ArrayList<>(base);
        ScheduledLesson first = base.getFirst();
        cClash.add(new ScheduledLesson("A-2", first.classSectionId(), "SUBJ-ENG", "T-002", 1,
            List.of(first.occupiedSlotIds().getFirst()), false));
        assertTrue(validator.validate(p, wrap(cClash)).violations().stream()
            .anyMatch(v -> v.code().equals("CLASS_COLLISION")));
    }

    @Test
    @Timeout(value = 15, unit = TimeUnit.SECONDS)
    void independentValidatorRejectsMissingExtraWrongAndBrokenLessons() {
        SchedulingProblem p = SyntheticFixtures.tinySchool(SoftWeights.feasibilityOnly());
        SchedulingCandidate valid = engine.solve(p, SolverOptions.defaults(Duration.ofSeconds(5), 1), CancellationToken.none())
            .candidates().getFirst();
        List<ScheduledLesson> base = valid.lessons();

        // Missing lesson
        assertTrue(validator.validate(p, wrap(base.subList(1, base.size()))).violations().stream()
            .anyMatch(v -> v.code().equals("WEEKLY_DEMAND_MISMATCH")));

        // Extra lesson
        List<ScheduledLesson> extra = new ArrayList<>(base);
        extra.add(new ScheduledLesson("A-2", "C-V-G1", "SUBJ-ENG", "T-002", 1, List.of("D3_P3"), false));
        assertTrue(validator.validate(p, wrap(extra)).violations().stream()
            .anyMatch(v -> v.code().equals("WEEKLY_DEMAND_MISMATCH")));

        // Wrong teacher
        List<ScheduledLesson> wrongT = new ArrayList<>(base);
        ScheduledLesson f = wrongT.getFirst();
        wrongT.set(0, new ScheduledLesson(f.assignmentId(), f.classSectionId(), f.subjectId(), "T-002",
            f.durationPeriods(), f.occupiedSlotIds(), false));
        assertTrue(validator.validate(p, wrap(wrongT)).violations().stream()
            .anyMatch(v -> v.code().equals("WRONG_TEACHER")));

        // Wrong class
        List<ScheduledLesson> wrongC = new ArrayList<>(base);
        wrongC.set(0, new ScheduledLesson(f.assignmentId(), "C-V-G2", f.subjectId(), f.teacherId(),
            f.durationPeriods(), f.occupiedSlotIds(), false));
        assertTrue(validator.validate(p, wrap(wrongC)).violations().stream()
            .anyMatch(v -> v.code().equals("WRONG_CLASS")));

        // Invalid time slot
        assertTrue(validator.validate(p, wrap(List.of(
            new ScheduledLesson("A-1", "C-V-G1", "SUBJ-MATH", "T-001", 1, List.of("NO_SUCH_SLOT"), false)
        ))).violations().stream().anyMatch(v -> v.code().equals("INVALID_TIME_SLOT")));

        // Broken double (duration 2 with 1 occupied slot)
        assertTrue(validator.validate(p, wrap(List.of(
            new ScheduledLesson("A-1", "C-V-G1", "SUBJ-MATH", "T-001", 2, List.of("D1_P1"), false)
        ))).violations().stream().anyMatch(v -> v.code().equals("INVALID_OCCUPANCY_COUNT")));

        // Break-crossing double (D1_P2 -> D1_P3 across recess)
        assertTrue(validator.validate(p, wrap(List.of(
            new ScheduledLesson("A-1", "C-V-G1", "SUBJ-MATH", "T-001", 2, List.of("D1_P2", "D1_P3"), false)
        ))).violations().stream().anyMatch(v -> v.code().equals("BLOCK_CROSSES_BREAK")));
    }

    @Test
    void independentValidatorRejectsPrincipalOverloadAndBrokenLock() {
        List<TimeSlot> slots = SyntheticFixtures.buildCalendar(new int[]{2, 2}, new int[]{});
        Teacher prin = new Teacher("P1", "Principal-001", new TeacherWorkload(1, 1, null, 1, true), Set.of(), Set.of());
        ClassSection c1 = new ClassSection("C1", "V", "Class-V-G1", Set.of());
        Subject s1 = new Subject("S1", "ART", "Subject-ART");
        TeachingAssignment a1 = new TeachingAssignment("A1", "C1", "S1", "P1", 1, List.of(new LessonBlock(1, 1)));
        LockedLesson lock = new LockedLesson("L1", "A1", "D1_P1", 1);
        SchedulingProblem p = new SchedulingProblem("MutPrin", slots, List.of(prin), List.of(c1), List.of(s1),
            List.of(a1), List.of(lock), SoftWeights.feasibilityOnly(), true);

        // Excess principal workload + broken lock
        SchedulingCandidate bad = wrap(List.of(
            new ScheduledLesson("A1", "C1", "S1", "P1", 1, List.of("D2_P1"), false),
            new ScheduledLesson("A1", "C1", "S1", "P1", 1, List.of("D2_P2"), false)
        ));
        ValidationResult vr = validator.validate(p, bad);
        assertTrue(vr.violations().stream().anyMatch(v -> v.code().equals("PRINCIPAL_WEEKLY_LIMIT_EXCEEDED")));
        assertTrue(vr.violations().stream().anyMatch(v -> v.code().equals("PRINCIPAL_DAILY_LIMIT_EXCEEDED")));
        assertTrue(vr.violations().stream().anyMatch(v -> v.code().equals("LOCKED_LESSON_MISSING")));
    }

    // 23. Candidate diversity using canonical placements
    @Test
    @Timeout(value = 15, unit = TimeUnit.SECONDS)
    void multipleAlternativesAreMeaningfullyDistinct() {
        SchedulingProblem p = SyntheticFixtures.tinySchool(SoftWeights.feasibilityOnly());
        SolveOutcome out = engine.solve(p,
            new SolverOptions(Duration.ofSeconds(10), 1, 3, 2, 7L), CancellationToken.none());
        assertEquals(3, out.candidates().size(), "Should find 3 distinct tiny timetables");
        for (int i = 0; i < out.candidates().size(); i++) {
            assertTrue(validator.validate(p, out.candidates().get(i)).valid());
            for (int j = i + 1; j < out.candidates().size(); j++) {
                int diff = CpSatSchedulingEngine.measurePlacementDifference(
                    out.candidates().get(i), out.candidates().get(j));
                assertTrue(diff >= 2, "Expected meaningful canonical difference >= 2, got " + diff);
            }
        }
    }

    // 24. Single-solution honest reporting
    @Test
    @Timeout(value = 15, unit = TimeUnit.SECONDS)
    void singleSolutionFixtureReturnsOnlyOneHonestly() {
        SchedulingProblem p = SyntheticFixtures.singleSolutionSchool();
        SolveOutcome out = engine.solve(p,
            new SolverOptions(Duration.ofSeconds(5), 1, 3, 2, 7L), CancellationToken.none());
        assertEquals(1, out.candidates().size());
        assertTrue(validator.validate(p, out.candidates().getFirst()).valid());
    }

    // 25. Cancellation before execution
    @Test
    void cancellationBeforeStartReturnsCancelledImmediately() {
        CancellationSource src = new CancellationSource();
        src.requestCancel();
        SolveOutcome out = engine.solve(SyntheticFixtures.tinySchool(SoftWeights.feasibilityOnly()),
            SolverOptions.defaults(Duration.ofSeconds(5), 1), src.token());
        assertEquals(OutcomeStatus.CANCELLED, out.status());
        assertEquals("CANCEL_PRE_START", out.stopReason());
        assertTrue(out.candidates().isEmpty());
    }

    // 26. Max consecutive teaching periods constraint (HC-POC-12)
    @Test
    @Timeout(value = 15, unit = TimeUnit.SECONDS)
    void maxConsecutiveHonoredWithBreakReset() {
        List<TimeSlot> slots = SyntheticFixtures.buildCalendar(new int[]{4}, new int[]{2}); // P1,P2 | BREAK | P3,P4
        Teacher t1 = new Teacher("T1", "Teacher-001", new TeacherWorkload(4, 4, null, 2, false), Set.of(), Set.of());
        ClassSection c1 = new ClassSection("C1", "V", "Class-V-G1", Set.of());
        Subject s1 = new Subject("S1", "MATH", "Subject-MATH");
        TeachingAssignment a1 = new TeachingAssignment("A1", "C1", "S1", "T1", 4, List.of(new LessonBlock(1, 4)));
        SchedulingProblem p = new SchedulingProblem("ConsecBreakReset", slots, List.of(t1), List.of(c1), List.of(s1),
            List.of(a1), List.of(), SoftWeights.feasibilityOnly(), true);
        SolveOutcome out = engine.solve(p, SolverOptions.defaults(Duration.ofSeconds(5), 1), CancellationToken.none());
        assertTrue(out.hasValidCandidate(), "With break reset=true, 2+2 across recess is valid");
        // Without break reset, 4 consecutive exceeds maxConsecutive=2 -> INFEASIBLE
        SchedulingProblem strict = new SchedulingProblem("ConsecNoReset", slots, List.of(t1), List.of(c1), List.of(s1),
            List.of(a1), List.of(), SoftWeights.feasibilityOnly(), false);
        assertEquals(OutcomeStatus.INFEASIBLE,
            engine.solve(strict, SolverOptions.defaults(Duration.ofSeconds(5), 1), CancellationToken.none()).status());
    }

    // 27. Input immutability enforced
    @Test
    void domainRecordsDefensivelyCopyCollections() {
        List<TimeSlot> mutSlots = new ArrayList<>(SyntheticFixtures.buildCalendar(new int[]{2}, new int[]{}));
        Teacher t = new Teacher("T1", "Teacher-001", new TeacherWorkload(2, 2, null, 2, false),
            new HashSet<>(Set.of("D1_P1")), new HashSet<>());
        SchedulingProblem p = new SchedulingProblem("Immut", mutSlots, List.of(t), List.of(), List.of(),
            List.of(), List.of(), SoftWeights.feasibilityOnly(), true);
        mutSlots.clear();
        assertEquals(2, p.timeSlots().size());
        assertThrows(UnsupportedOperationException.class, () -> p.timeSlots().clear());
        assertThrows(UnsupportedOperationException.class, () -> t.unavailableSlotIds().add("X"));
    }

    // 28. Repeated execution has zero shared state leaks
    @Test
    @Timeout(value = 15, unit = TimeUnit.SECONDS)
    void repeatedExecutionProducesConsistentValidResults() {
        SchedulingProblem p = SyntheticFixtures.tinySchool(SoftWeights.balancedDefaults());
        for (int i = 0; i < 5; i++) {
            SolveOutcome out = engine.solve(p, SolverOptions.defaults(Duration.ofSeconds(5), 1), CancellationToken.none());
            assertTrue(out.hasValidCandidate());
            assertTrue(validator.validate(p, out.candidates().getFirst()).valid());
        }
    }

    // 29. Soft optimization computes objective & penalty breakdown
    @Test
    @Timeout(value = 15, unit = TimeUnit.SECONDS)
    void softOptimizationProducesIndependentPenaltyBreakdown() {
        SchedulingProblem p = SyntheticFixtures.tinySchool(SoftWeights.balancedDefaults());
        SolveOutcome out = engine.solve(p, SolverOptions.defaults(Duration.ofSeconds(5), 1), CancellationToken.none());
        assertTrue(out.hasValidCandidate());
        SchedulingCandidate c = out.candidates().getFirst();
        assertEquals(4, c.score().penaltyBreakdown().size());
        assertTrue(c.score().totalPenalty() >= 0);
    }

    // 30. Reference fixture builds cleanly with exact anonymized planning counts (44T, 22C, 6 std, 74 entries, 1,096P)
    @Test
    void referenceFixtureMatchesExactPlanningCounts() {
        SyntheticFixtures.ReferenceFixtureMeta meta = SyntheticFixtures.referenceSchool(SoftWeights.feasibilityOnly());
        assertEquals(44, meta.problem().teachers().size());
        assertEquals(22, meta.problem().classSections().size());
        assertEquals(6, meta.standardCount());
        assertEquals(74, meta.standardSubjectEntryCount());
        assertEquals(1096, meta.totalRequiredPeriods());
        assertEquals(1100, meta.totalClassSlots());
        assertEquals(4, meta.unusedClassSlots());
        assertEquals(1426, meta.nominalTeacherWeeklyCap());
        assertTrue(preValidator.validate(meta.problem()).valid(),
            () -> "Pre-val failed: " + preValidator.validate(meta.problem()).violations());
    }

    // 31. Objective & independent penalty EXACTLY match even on non-optimal incumbent (no slack bug!)
    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void solverObjectiveMatchesIndependentPenaltyExactlyOnNonOptimalIncumbent() {
        SchedulingProblem p = SyntheticFixtures.smallSchool(SoftWeights.balancedDefaults());
        SolveOutcome out = engine.solve(p, SolverOptions.defaults(Duration.ofSeconds(4), 1), CancellationToken.none());
        assertTrue(out.hasValidCandidate(), "Expected incumbent: " + out);
        SchedulingCandidate c = out.candidates().getFirst();
        assertEquals(c.score().totalPenalty(), c.objectiveValue(),
            () -> "Mismatch! solverObj=" + c.objectiveValue() + " independentPenalty=" + c.score().totalPenalty()
                + " breakdown=" + c.score().penaltyBreakdown());
        assertTrue(validator.validate(p, c).valid());
    }

    // 32. Realistic Reference fixture (44T, 22C, 264 assignments, 66 mandatory doubles, 1,096P) passes pre-val
    @Test
    void realisticReferenceFixtureMatchesCountsAndPassesPreValidation() {
        SyntheticFixtures.ReferenceFixtureMeta meta = SyntheticFixtures.referenceSchoolRealistic(SoftWeights.feasibilityOnly());
        assertEquals(44, meta.problem().teachers().size());
        assertEquals(22, meta.problem().classSections().size());
        assertEquals(6, meta.standardCount());
        assertEquals(74, meta.standardSubjectEntryCount());
        assertEquals(264, meta.problem().assignments().size());
        assertEquals(66, meta.mandatoryDoubleBlocks());
        assertEquals(1096, meta.totalRequiredPeriods());
        assertEquals(1100, meta.totalClassSlots());
        assertEquals(4, meta.unusedClassSlots());
        assertEquals(1426, meta.nominalTeacherWeeklyCap());
        assertTrue(preValidator.validate(meta.problem()).valid(),
            () -> "Realistic ref pre-val failed: " + preValidator.validate(meta.problem()).violations());
    }

    // 33. Mid-solve cooperative cancellation via CpSolver.stopSearch() terminates promptly
    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void cooperativeCancelViaStopSearchTerminatesBeforeTimeLimit() {
        SchedulingProblem ref = SyntheticFixtures.referenceSchoolRealistic(SoftWeights.balancedDefaults()).problem();
        CancellationSource src = new CancellationSource();
        long startNs = System.nanoTime();
        Thread trigger = new Thread(() -> {
            try { Thread.sleep(500); } catch (InterruptedException ignored) { return; }
            src.requestCancel();
        });
        trigger.setDaemon(true);
        trigger.start();
        SolveOutcome out = engine.solve(ref,
            new SolverOptions(Duration.ofSeconds(15), 2, 1, 0, 7L), src.token());
        double elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0;
        trigger.interrupt();
        assertEquals(OutcomeStatus.CANCELLED, out.status());
        assertTrue(out.candidates().isEmpty());
        assertTrue(elapsedMs < 12_000.0, "Expected stopSearch() well before 15s budget, got " + elapsedMs + "ms");
    }

    private static SchedulingCandidate wrap(List<ScheduledLesson> lessons) {
        return new SchedulingCandidate(1, lessons, new SolutionScore(0, Map.of()), "MUTATED", 0, 0, 0, 0);
    }
}
