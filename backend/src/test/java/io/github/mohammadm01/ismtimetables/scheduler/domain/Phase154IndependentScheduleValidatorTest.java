package io.github.mohammadm01.ismtimetables.scheduler.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.AssignmentSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.ClassSectionSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.LockedPlacementSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.SoftRuleWeights;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.SubjectSlotPref;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.SubjectSlotPrefSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TeacherSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TimeSlotSpec;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class Phase154IndependentScheduleValidatorTest {

    private static final UUID SCHOOL = UUID.randomUUID();
    private static final UUID YEAR = UUID.randomUUID();
    private static final UUID DAY1 = UUID.randomUUID();
    private static final UUID DAY2 = UUID.randomUUID();
    private static final UUID S1_1 = UUID.randomUUID();
    private static final UUID S1_2 = UUID.randomUUID();
    private static final UUID S1_3 = UUID.randomUUID(); // breakGroup 2 (after recess!)
    private static final UUID S2_1 = UUID.randomUUID();
    private static final UUID S2_2 = UUID.randomUUID();
    private static final UUID T1 = UUID.randomUUID();
    private static final UUID TP = UUID.randomUUID(); // Principal
    private static final UUID C1 = UUID.randomUUID();
    private static final UUID STD1 = UUID.randomUUID();
    private static final UUID SUB_M = UUID.randomUUID();
    private static final UUID SUB_L = UUID.randomUUID();
    private static final UUID A1 = UUID.randomUUID();
    private static final UUID A_LOCK = UUID.randomUUID();
    private static final UUID LOCK1 = UUID.randomUUID();

    private static final SoftRuleWeights WEIGHTS = new SoftRuleWeights(10, 20, 15, 5, 5, 10, 5, 10);

    private SchedulingProblem baseProblem(boolean breakResetsConsecutive, boolean principalEnabled) {
        List<TimeSlotSpec> slots = List.of(
                new TimeSlotSpec(S1_1, DAY1, 1, 1, 1, 1, "08:00", "08:40", true),
                new TimeSlotSpec(S1_2, DAY1, 1, 2, 2, 1, "08:40", "09:20", false),
                new TimeSlotSpec(S1_3, DAY1, 1, 4, 3, 2, "09:35", "10:15", false),
                new TimeSlotSpec(S2_1, DAY2, 2, 1, 1, 1, "08:00", "08:40", true),
                new TimeSlotSpec(S2_2, DAY2, 2, 2, 2, 1, "08:40", "09:20", false)
        );
        List<TeacherSpec> teachers = List.of(
                new TeacherSpec(T1, false, 4, 5, null, null, 0, 0, 2, Set.of(), Set.of(), Set.of(S1_1)),
                new TeacherSpec(TP, true, principalEnabled ? 2 : 0, principalEnabled ? 2 : 0,
                        null, null, 0, 0, null, Set.of(), Set.of(), Set.of())
        );
        List<ClassSectionSpec> classes = List.of(new ClassSectionSpec(C1, STD1, "V G1", Set.of()));
        List<AssignmentSpec> assigns = List.of(
                new AssignmentSpec(A1, C1, STD1, SUB_M, T1, 1, 1, 0, 0, 1, 1, 2, 2),
                new AssignmentSpec(A_LOCK, C1, STD1, SUB_L, TP, 1, 0, 1, 0, 0, 0, 1, 1)
        );
        List<LockedPlacementSpec> locks = principalEnabled
                ? List.of(new LockedPlacementSpec(LOCK1, A_LOCK, C1, TP, 1, List.of(S1_3)))
                : List.of();
        return new SchedulingProblem(
                SCHOOL, YEAR, 1L, 1L, breakResetsConsecutive, WEIGHTS,
                List.of(1, 2), slots, teachers, classes, assigns, List.of(), locks
        );
    }

    private List<ScheduledLesson> validLessons() {
        return List.of(
                new ScheduledLesson(A1, C1, SUB_M, T1, DAY1, S1_1, 2, List.of(S1_1, S1_2), false),
                new ScheduledLesson(A_LOCK, C1, SUB_L, TP, DAY1, S1_3, 1, List.of(S1_3), true),
                new ScheduledLesson(A1, C1, SUB_M, T1, DAY2, S2_1, 1, List.of(S2_1), false)
        );
    }

    @Test
    void validSchedulePassesWithExactIndependentScore() {
        SchedulingProblem p = baseProblem(true, true);
        List<ScheduledLesson> lessons = validLessons();
        ScheduleValidationResult res = IndependentScheduleValidator.validate(p, lessons);
        assertThat(res.valid()).isTrue();
        assertThat(res.hardViolationCount()).isZero();
        assertThat(res.totalLessonsChecked()).isEqualTo(3);
        assertThat(res.totalPeriodsChecked()).isEqualTo(4);
        assertThat(res.qualityScore()).isEqualTo(IndependentPenaltyEvaluator.evaluate(p, lessons).totalWeightedPenalty());
    }

    @Test
    void detectsNullMalformedUnknownAndDuplicateViolations() {
        SchedulingProblem p = baseProblem(true, true);
        assertThat(IndependentScheduleValidator.validate(p, null).hasCode("NULL_LESSON_LIST")).isTrue();

        List<ScheduledLesson> withNull = new ArrayList<>(validLessons());
        withNull.add(null);
        assertThat(IndependentScheduleValidator.validate(p, withNull).hasCode("NULL_OR_MALFORMED_LESSON")).isTrue();

        UUID badAssign = UUID.randomUUID();
        UUID badSlot = UUID.randomUUID();
        List<ScheduledLesson> corrupted = List.of(
                new ScheduledLesson(badAssign, C1, SUB_M, T1, DAY1, S1_1, 1, List.of(S1_1), false),
                new ScheduledLesson(A1, C1, SUB_M, T1, DAY1, badSlot, 1, List.of(badSlot), false),
                new ScheduledLesson(A1, C1, SUB_L, TP, DAY1, S1_1, 1, List.of(S1_1), false),
                new ScheduledLesson(A1, UUID.randomUUID(), SUB_M, T1, DAY1, S1_1, 1, List.of(S1_1), false),
                new ScheduledLesson(A1, C1, UUID.randomUUID(), T1, DAY2, S2_1, 1, List.of(S2_1), false),
                new ScheduledLesson(A1, C1, SUB_M, T1, DAY2, S2_1, 1, List.of(S2_1), false),
                new ScheduledLesson(A1, C1, SUB_M, T1, DAY2, S2_1, 1, List.of(S2_1), false)
        );
        ScheduleValidationResult res = IndependentScheduleValidator.validate(p, corrupted);
        assertThat(res.valid()).isFalse();
        assertThat(res.hasCode("UNKNOWN_ASSIGNMENT")).isTrue();
        assertThat(res.hasCode("UNKNOWN_SLOT")).isTrue();
        assertThat(res.hasCode("INVALID_TEACHER")).isTrue();
        assertThat(res.hasCode("INVALID_CLASS")).isTrue();
        assertThat(res.hasCode("INVALID_SUBJECT")).isTrue();
        assertThat(res.hasCode("DUPLICATE_LESSON_PLACEMENT")).isTrue();
    }

    @Test
    void detectsBrokenDoubleAcrossBreakAndDayBoundaryRegardlessOfBreakResetSetting() {
        SchedulingProblem p = baseProblem(true, true);
        List<ScheduledLesson> acrossBreak = List.of(
                new ScheduledLesson(A1, C1, SUB_M, T1, DAY1, S1_2, 2, List.of(S1_2, S1_3), false),
                new ScheduledLesson(A_LOCK, C1, SUB_L, TP, DAY1, S1_3, 1, List.of(S1_3), true),
                new ScheduledLesson(A1, C1, SUB_M, T1, DAY2, S2_1, 1, List.of(S2_1), false)
        );
        ScheduleValidationResult r1 = IndependentScheduleValidator.validate(p, acrossBreak);
        assertThat(r1.hasCode("BROKEN_DOUBLE_ADJACENCY")).isTrue();
        assertThat(r1.hasCode("CLASS_COLLISION")).isTrue();

        List<ScheduledLesson> acrossDay = List.of(
                new ScheduledLesson(A1, C1, SUB_M, T1, DAY1, S1_3, 2, List.of(S1_3, S2_1), false),
                new ScheduledLesson(A1, C1, SUB_M, T1, DAY2, S2_2, 1, List.of(S2_2), false)
        );
        assertThat(IndependentScheduleValidator.validate(p, acrossDay).hasCode("BROKEN_DOUBLE_ADJACENCY")).isTrue();
    }

    @Test
    void detectsAvailabilityAdminFreeProhibitedLockAndDemandViolations() {
        List<TimeSlotSpec> slots = List.of(
                new TimeSlotSpec(S1_1, DAY1, 1, 1, 1, 1, "08:00", "08:40", true),
                new TimeSlotSpec(S1_2, DAY1, 1, 2, 2, 1, "08:40", "09:20", false),
                new TimeSlotSpec(S1_3, DAY1, 1, 4, 3, 2, "09:35", "10:15", false),
                new TimeSlotSpec(S2_1, DAY2, 2, 1, 1, 1, "08:00", "08:40", true)
        );
        SchedulingProblem p = new SchedulingProblem(
                SCHOOL, YEAR, 1L, 1L, true, WEIGHTS,
                List.of(1), // DAY2 deliberately NOT in workingDaysOfWeek!
                slots,
                List.of(
                        new TeacherSpec(T1, false, 1, 2, 3, null, 1, 2, 1,
                                Set.of(S1_1), Set.of(S1_2), Set.of()),
                        new TeacherSpec(TP, true, 0, 0, null, null, 0, 0, null, Set.of(), Set.of(), Set.of())
                ),
                List.of(new ClassSectionSpec(C1, STD1, "V G1", Set.of(S1_3))),
                List.of(
                        new AssignmentSpec(A1, C1, STD1, SUB_M, T1, 1, 1, 0, 0, 1, 1, 1, 2),
                        new AssignmentSpec(A_LOCK, C1, STD1, SUB_L, TP, 1, 0, 1, 0, 0, 0, 1, 1)
                ),
                List.of(new SubjectSlotPrefSpec(C1, SUB_M, S1_1, SubjectSlotPref.PROHIBITED)),
                List.of(new LockedPlacementSpec(LOCK1, A_LOCK, C1, TP, 1, List.of(S2_1)))
        );

        List<ScheduledLesson> bad = List.of(
                new ScheduledLesson(A1, C1, SUB_M, T1, DAY2, S1_1, 1, List.of(S1_1), false), // unavail + prohibited + day mismatch
                new ScheduledLesson(A1, C1, SUB_M, T1, DAY1, S1_2, 1, List.of(S1_2), true),  // admin-free + unexpected locked flag
                new ScheduledLesson(A1, C1, SUB_M, T1, DAY1, S1_3, 1, List.of(S1_3), false), // class unavailable
                new ScheduledLesson(A_LOCK, C1, SUB_L, TP, DAY2, S2_1, 1, List.of(S2_1), false) // principal disabled + non-working day + lock missing
        );
        ScheduleValidationResult res = IndependentScheduleValidator.validate(p, bad);
        assertThat(res.valid()).isFalse();
        assertThat(res.hasCode("TEACHER_UNAVAILABLE")).isTrue();
        assertThat(res.hasCode("TEACHER_ADMIN_FREE_VIOLATED")).isTrue();
        assertThat(res.hasCode("CLASS_UNAVAILABLE")).isTrue();
        assertThat(res.hasCode("SUBJECT_PROHIBITED")).isTrue();
        assertThat(res.hasCode("UNEXPECTED_LOCKED_FLAG")).isTrue();
        assertThat(res.hasCode("LOCKED_LESSON_NOT_PRESERVED")).isTrue();
        assertThat(res.hasCode("DAY_ID_MISMATCH")).isTrue();
        assertThat(res.hasCode("INVALID_WORKING_DAY")).isTrue();
        assertThat(res.hasCode("DOUBLE_DEMAND_MISMATCH")).isTrue();
        assertThat(res.hasCode("SINGLE_DEMAND_MISMATCH")).isTrue();
        assertThat(res.hasCode("SUBJECT_DAILY_MAX_EXCEEDED")).isTrue();
        assertThat(res.hasCode("SUBJECT_MIN_DISTINCT_DAYS_NOT_MET")).isTrue();
        assertThat(res.hasCode("PRINCIPAL_TEACHING_DISABLED_VIOLATION")).isTrue();
        assertThat(res.hasCode("TEACHER_DAILY_MAX_EXCEEDED")).isTrue();
        assertThat(res.hasCode("TEACHER_WEEKLY_MAX_EXCEEDED")).isTrue();
        assertThat(res.hasCode("TEACHER_DAILY_FREE_VIOLATED")).isTrue();
        assertThat(res.hasCode("TEACHER_WEEKLY_FREE_VIOLATED")).isTrue();
    }

    @Test
    void detectsMaxConsecutiveRespectingBreakResetSetting() {
        List<ScheduledLesson> twoConsecAfterBreak = List.of(
                new ScheduledLesson(A1, C1, SUB_M, T1, DAY1, S1_2, 1, List.of(S1_2), false),
                new ScheduledLesson(A1, C1, SUB_M, T1, DAY1, S1_3, 1, List.of(S1_3), false)
        );
        SchedulingProblem resetFalse = new SchedulingProblem(
                SCHOOL, YEAR, 1L, 1L, false, WEIGHTS, List.of(1),
                baseProblem(false, false).teachingSlots().subList(0, 3),
                List.of(new TeacherSpec(T1, false, 3, 3, null, null, 0, 0, 1, Set.of(), Set.of(), Set.of())),
                List.of(new ClassSectionSpec(C1, STD1, "V G1", Set.of())),
                List.of(new AssignmentSpec(A1, C1, STD1, SUB_M, T1, 2, 0, 0, 0, 2, 0, null, null)),
                List.of(), List.of()
        );
        assertThat(IndependentScheduleValidator.validate(resetFalse, twoConsecAfterBreak)
                .hasCode("TEACHER_MAX_CONSECUTIVE_EXCEEDED")).isTrue();

        SchedulingProblem resetTrue = new SchedulingProblem(
                SCHOOL, YEAR, 1L, 1L, true, WEIGHTS, List.of(1),
                resetFalse.teachingSlots(), resetFalse.teachers(), resetFalse.classes(),
                resetFalse.assignments(), List.of(), List.of()
        );
        assertThat(IndependentScheduleValidator.validate(resetTrue, twoConsecAfterBreak).valid()).isTrue();
    }

    @Test
    void canonicalFingerprintIsPermutationInvariantAndExcludesLockedFromDiversity() {
        ScheduledLesson l1 = new ScheduledLesson(A1, C1, SUB_M, T1, DAY1, S1_1, 1, List.of(S1_1), false);
        ScheduledLesson l2 = new ScheduledLesson(A1, C1, SUB_M, T1, DAY1, S1_2, 1, List.of(S1_2), false);
        ScheduledLesson lk = new ScheduledLesson(A_LOCK, C1, SUB_L, TP, DAY1, S1_3, 1, List.of(S1_3), true);

        CanonicalTimetableFingerprint fpA = CanonicalTimetableFingerprint.of(List.of(l1, l2, lk));
        CanonicalTimetableFingerprint fpB = CanonicalTimetableFingerprint.of(List.of(lk, l2, l1));

        assertThat(fpA.sha256Hex()).isEqualTo(fpB.sha256Hex());
        assertThat(fpA.changedMutablePlacementsComparedTo(fpB)).isZero();
        assertThat(fpA.mutableCount()).isEqualTo(2);

        ScheduledLesson l2Moved = new ScheduledLesson(A1, C1, SUB_M, T1, DAY2, S2_1, 1, List.of(S2_1), false);
        CanonicalTimetableFingerprint fpC = CanonicalTimetableFingerprint.of(List.of(l1, l2Moved, lk));
        assertThat(fpA.sha256Hex()).isNotEqualTo(fpC.sha256Hex());
        assertThat(fpA.changedMutablePlacementsComparedTo(fpC)).isEqualTo(1);
        assertThat(fpA.diversityPercentComparedTo(fpC)).isEqualTo(50.0);
    }
}
