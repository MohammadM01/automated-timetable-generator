package io.github.mohammadm01.ismtimetables;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduledLesson;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.AssignmentSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.ClassSectionSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.LockedPlacementSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.SoftRuleWeights;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TeacherSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TimeSlotSpec;
import io.github.mohammadm01.ismtimetables.timetable.domain.TimetableEditEngine;
import io.github.mohammadm01.ismtimetables.timetable.domain.TimetableEditEngine.EditOutcome;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TimetableEditEngineTest {

    @Test
    void enforcesLockedMoveClashDoubleBreakAndValidSwap() {
        UUID schoolId = UUID.randomUUID();
        UUID yearId = UUID.randomUUID();
        UUID mon = UUID.randomUUID();
        UUID std = UUID.randomUUID();
        UUID c1 = UUID.randomUUID();
        UUID c2 = UUID.randomUUID();
        UUID t1 = UUID.randomUUID();
        UUID t2 = UUID.randomUUID();
        UUID sMath = UUID.randomUUID();
        UUID sSci = UUID.randomUUID();
        UUID a1 = UUID.randomUUID();
        UUID a2 = UUID.randomUUID();
        UUID a3 = UUID.randomUUID();

        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();
        UUID p3 = UUID.randomUUID();
        UUID p4 = UUID.randomUUID();

        // p1-p2 same breakGroup 0; RECESS between p2 and p3; p3-p4 same breakGroup 1
        List<TimeSlotSpec> slots = List.of(
                new TimeSlotSpec(p1, mon, 1, 1, 1, 0, "08:00", "08:40", true),
                new TimeSlotSpec(p2, mon, 1, 2, 2, 0, "08:40", "09:20", false),
                new TimeSlotSpec(p3, mon, 1, 4, 3, 1, "09:35", "10:15", true),
                new TimeSlotSpec(p4, mon, 1, 5, 4, 1, "10:15", "10:55", false)
        );
        SchedulingProblem problem = new SchedulingProblem(
                schoolId, yearId, 1, 1, true,
                new SoftRuleWeights(10, 10, 10, 10, 10, 10, 10, 10),
                List.of(1), slots,
                List.of(
                        new TeacherSpec(t1, false, 4, 4, null, null, 0, 0, 4, Set.of(), Set.of(), Set.of()),
                        new TeacherSpec(t2, false, 4, 4, null, null, 0, 0, 4, Set.of(), Set.of(), Set.of())
                ),
                List.of(
                        new ClassSectionSpec(c1, std, "V G1", Set.of()),
                        new ClassSectionSpec(c2, std, "V G2", Set.of())
                ),
                List.of(
                        new AssignmentSpec(a1, c1, std, sMath, t1, 1, 0, 1, 0, 0, 0, null, null),
                        new AssignmentSpec(a2, c1, std, sSci, t2, 0, 1, 0, 0, 0, 1, null, null),
                        new AssignmentSpec(a3, c2, std, sMath, t1, 1, 0, 0, 0, 1, 0, null, null)
                ),
                List.of(),
                List.of(new LockedPlacementSpec(UUID.randomUUID(), a1, c1, t1, 1, List.of(p1)))
        );

        ScheduledLesson lockedMath = new ScheduledLesson(a1, c1, sMath, t1, mon, p1, 1, List.of(p1), true);
        ScheduledLesson dblSci = new ScheduledLesson(a2, c1, sSci, t2, mon, p3, 2, List.of(p3, p4), false);
        ScheduledLesson c2Math = new ScheduledLesson(a3, c2, sMath, t1, mon, p2, 1, List.of(p2), false);
        List<ScheduledLesson> base = List.of(lockedMath, dblSci, c2Math);

        // 1. Locked lesson cannot move
        EditOutcome lockedMove = TimetableEditEngine.applyMove(problem, null, base,
                TimetableEditEngine.lessonKey(lockedMath), mon, p4);
        assertThat(lockedMove.valid()).isFalse();
        assertThat(lockedMove.conflicts().get(0).code()).isEqualTo("LOCKED_LESSON_IMMOVABLE");

        // 2. Teacher collision (c2Math -> p1 collides with t1 teaching c1!)
        EditOutcome clash = TimetableEditEngine.applyMove(problem, null, base,
                TimetableEditEngine.lessonKey(c2Math), mon, p1);
        assertThat(clash.valid()).isFalse();
        assertThat(clash.conflicts().stream().anyMatch(c -> "TEACHER_COLLISION".equals(c.code()))).isTrue();

        // 3. Double block cannot start at p2 (would cross RECESS!)
        EditOutcome breakCross = TimetableEditEngine.applyMove(problem, null, base,
                TimetableEditEngine.lessonKey(dblSci), mon, p2);
        assertThat(breakCross.valid()).isFalse();
        assertThat(breakCross.conflicts().get(0).code()).isEqualTo("INVALID_TARGET_SLOTS");

        // 4. Valid single move c2Math: p2 -> p3
        EditOutcome validMove = TimetableEditEngine.applyMove(problem, null, base,
                TimetableEditEngine.lessonKey(c2Math), mon, p3);
        assertThat(validMove.valid()).isTrue();
        assertThat(validMove.canonicalHash()).hasSize(64);
    }
}
