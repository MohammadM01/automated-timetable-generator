package io.github.mohammadm01.ismtimetables;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduledLesson;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.AssignmentSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.ClassSectionSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.RoomRequirementSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.RoomSoftWeights;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.RoomSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.SoftRuleWeights;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TeacherSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TimeSlotSpec;
import io.github.mohammadm01.ismtimetables.timetable.domain.TimetableEditEngine;
import io.github.mohammadm01.ismtimetables.timetable.domain.TimetableEditEngine.EditOutcome;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Targeted unit test for Phase F13.2 manual room reassignment validation.
 */
class PhaseF132RoomReassignmentUnitTest {

    @Test
    void reassignRoomAllowsValidMoveAndRejectsCollisionCategoryMismatchAndLockedLesson() {
        UUID schoolId = UUID.randomUUID();
        UUID yearId = UUID.randomUUID();
        UUID stdId = UUID.randomUUID();
        UUID dayId = UUID.randomUUID();
        UUID s1 = UUID.randomUUID();
        UUID r1 = UUID.randomUUID();
        UUID r2 = UUID.randomUUID();
        UUID lab = UUID.randomUUID();
        UUID c1 = UUID.randomUUID();
        UUID c2 = UUID.randomUUID();
        UUID t1 = UUID.randomUUID();
        UUID t2 = UUID.randomUUID();
        UUID subMath = UUID.randomUUID();
        UUID subCs = UUID.randomUUID();
        UUID a1 = UUID.randomUUID();
        UUID a2 = UUID.randomUUID();

        SchedulingProblem prob = new SchedulingProblem(
                schoolId, yearId, 1, 1, true,
                new SoftRuleWeights(0, 0, 0, 0, 0, 0, 0, 0),
                List.of(1),
                List.of(new TimeSlotSpec(s1, dayId, 1, 1, 1, 1, "08:00", "08:45", false)),
                List.of(
                        new TeacherSpec(t1, false, 4, 4, null, null, 0, 0, 4, Set.of(), Set.of(), Set.of()),
                        new TeacherSpec(t2, false, 4, 4, null, null, 0, 0, 4, Set.of(), Set.of(), Set.of())
                ),
                List.of(
                        new ClassSectionSpec(c1, stdId, "VIII A", Set.of(), 35, r1, Set.of()),
                        new ClassSectionSpec(c2, stdId, "VIII B", Set.of(), 35, r2, Set.of())
                ),
                List.of(
                        new AssignmentSpec(a1, c1, stdId, subMath, t1, 1, 0, 0, 0, 1, 0, null, null, null),
                        new AssignmentSpec(a2, c2, stdId, subCs, t2, 1, 0, 0, 0, 1, 0, null, null,
                                new RoomRequirementSpec("COMPUTER_LAB", Set.of("pc"), null, lab, false, true))
                ),
                List.of(), List.of(), true,
                List.of(
                        new RoomSpec(r1, "R101", "REGULAR_CLASSROOM", "Main", "1", 40, Set.of("board"), true, Set.of(), Set.of()),
                        new RoomSpec(r2, "R102", "REGULAR_CLASSROOM", "Main", "1", 40, Set.of("board"), true, Set.of(), Set.of()),
                        new RoomSpec(lab, "CLAB1", "COMPUTER_LAB", "Lab", "G", 40, Set.of("pc"), true, Set.of(), Set.of())
                ),
                new RoomSoftWeights(25, 15, 20, 30, 20)
        );

        ScheduledLesson l1 = new ScheduledLesson(a1, c1, subMath, t1, dayId, s1, 1, List.of(s1), false, r1);
        ScheduledLesson l2 = new ScheduledLesson(a2, c2, subCs, t2, dayId, s1, 1, List.of(s1), false, lab);
        List<ScheduledLesson> current = List.of(l1, l2);

        // 1. Valid reassignment: move l1 to free regular classroom R102
        EditOutcome ok = TimetableEditEngine.applyRoomChange(prob, null, current, TimetableEditEngine.lessonKey(l1), r2);
        assertThat(ok.valid()).isTrue();
        assertThat(ok.afterLessons().get(0).roomId()).isEqualTo(r2);

        // 2. Collision: move l1 into CLAB1 occupied by l2 in same slot
        EditOutcome clash = TimetableEditEngine.applyRoomChange(prob, null, current, TimetableEditEngine.lessonKey(l1), lab);
        assertThat(clash.valid()).isFalse();
        assertThat(clash.conflicts()).anyMatch(c -> c.code().equals("ROOM_COLLISION"));

        // 3. Category mismatch: move CS lab lesson l2 into regular classroom R102
        EditOutcome catMismatch = TimetableEditEngine.applyRoomChange(prob, null, current, TimetableEditEngine.lessonKey(l2), r2);
        assertThat(catMismatch.valid()).isFalse();
        assertThat(catMismatch.conflicts()).anyMatch(c -> c.code().equals("ROOM_CATEGORY_MISMATCH"));

        // 4. Locked lesson protection
        ScheduledLesson locked = new ScheduledLesson(a1, c1, subMath, t1, dayId, s1, 1, List.of(s1), true, r1);
        EditOutcome lockedRes = TimetableEditEngine.applyRoomChange(prob, null, List.of(locked, l2), TimetableEditEngine.lessonKey(locked), r2);
        assertThat(lockedRes.valid()).isFalse();
        assertThat(lockedRes.conflicts()).anyMatch(c -> c.code().equals("LOCKED_LESSON"));
    }
}
