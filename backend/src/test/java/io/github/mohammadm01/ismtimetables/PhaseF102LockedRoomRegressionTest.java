package io.github.mohammadm01.ismtimetables;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mohammadm01.ismtimetables.generation.application.RoomProblemEnricher;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.ClassRoomPolicy;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.RoomCategory;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.RoomRecord;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.RoomSettings;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.RoomSnapshotData;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.SubjectRoomRequirement;
import io.github.mohammadm01.ismtimetables.scheduler.domain.IndependentScheduleValidator;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduledLesson;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.AssignmentSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.ClassSectionSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.LockedPlacementSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.SoftRuleWeights;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TeacherSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TimeSlotSpec;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Targeted Phase F10.2 regression test: two simultaneous locked lessons where the FIRST
 * lesson in input order can use either room (CLAB1 or R101) while the SECOND lesson can
 * ONLY use CLAB1. MRV ordering guarantees both receive compatible collision-free rooms.
 */
class PhaseF102LockedRoomRegressionTest {

    @Test
    void mrvFallbackAssignsConstrainedLockedLabBeforeFlexibleLockedLesson() {
        UUID schoolId = UUID.randomUUID();
        UUID yearId = UUID.randomUUID();
        UUID stdId = UUID.randomUUID();
        UUID dayId = UUID.randomUUID();
        UUID s1 = UUID.randomUUID();
        UUID c1 = UUID.randomUUID();
        UUID c2 = UUID.randomUUID();
        UUID t1 = UUID.randomUUID();
        UUID t2 = UUID.randomUUID();
        UUID subFlex = UUID.randomUUID();
        UUID subLab = UUID.randomUUID();
        UUID aFlex = UUID.randomUUID();
        UUID aLab = UUID.randomUUID();
        UUID labId = UUID.randomUUID();
        UUID r101Id = UUID.randomUUID();

        SchedulingProblem base = new SchedulingProblem(
                schoolId, yearId, 1, 1, true,
                new SoftRuleWeights(0, 0, 0, 0, 0, 0, 0, 0),
                List.of(1),
                List.of(new TimeSlotSpec(s1, dayId, 1, 1, 1, 1, "08:00", "08:45", false)),
                List.of(
                        new TeacherSpec(t1, false, 4, 4, null, null, 0, 0, 4, Set.of(), Set.of(), Set.of()),
                        new TeacherSpec(t2, false, 4, 4, null, null, 0, 0, 4, Set.of(), Set.of(), Set.of())
                ),
                List.of(
                        new ClassSectionSpec(c1, stdId, "VIII A", Set.of()),
                        new ClassSectionSpec(c2, stdId, "VIII B", Set.of())
                ),
                List.of(
                        new AssignmentSpec(aFlex, c1, stdId, subFlex, t1, 1, 0, 1, 0, 0, 0, null, null),
                        new AssignmentSpec(aLab, c2, stdId, subLab, t2, 1, 0, 1, 0, 0, 0, null, null)
                ),
                List.of(),
                // Intentionally put flexible lock FIRST to trap naive first-come greedy assignment!
                List.of(
                        new LockedPlacementSpec(UUID.randomUUID(), aFlex, c1, t1, 1, List.of(s1)),
                        new LockedPlacementSpec(UUID.randomUUID(), aLab, c2, t2, 1, List.of(s1))
                )
        );

        RoomSettings settings = new RoomSettings(schoolId, true, 25, 15, 20, 30, 20, 1, Instant.now());
        List<RoomRecord> rooms = List.of(
                new RoomRecord(labId, schoolId, "CLAB1", "Computer Lab 1", RoomCategory.COMPUTER_LAB, null,
                        "Lab", "G", 45, List.of("pc"), true, null, 0, Instant.now(), Instant.now()),
                new RoomRecord(r101Id, schoolId, "R101", "Room 101", RoomCategory.REGULAR_CLASSROOM, null,
                        "Main", "1", 45, List.of("board"), true, null, 0, Instant.now(), Instant.now())
        );
        // Set flexible class homeRoom = CLAB1 so a naive greedy algorithm would steal CLAB1!
        List<ClassRoomPolicy> policies = List.of(
                new ClassRoomPolicy(c1, 35, labId, Set.of(), 0),
                new ClassRoomPolicy(c2, 35, null, Set.of(), 0)
        );
        List<SubjectRoomRequirement> reqs = List.of(
                new SubjectRoomRequirement(UUID.randomUUID(), subLab, null, null,
                        RoomCategory.COMPUTER_LAB, List.of("pc"), null, labId, false, true, 0)
        );

        RoomSnapshotData snap = new RoomSnapshotData(settings, rooms, List.of(), policies, reqs, List.of());
        SchedulingProblem enriched = RoomProblemEnricher.enrich(base, snap);

        UUID flexRoom = enriched.lockedPlacements().get(0).lockedRoomId();
        UUID labRoom = enriched.lockedPlacements().get(1).lockedRoomId();
        assertThat(labRoom).isEqualTo(labId);
        assertThat(flexRoom).isEqualTo(r101Id);

        List<ScheduledLesson> lessons = List.of(
                new ScheduledLesson(aFlex, c1, subFlex, t1, dayId, s1, 1, List.of(s1), true, flexRoom),
                new ScheduledLesson(aLab, c2, subLab, t2, dayId, s1, 1, List.of(s1), true, labRoom)
        );
        assertThat(IndependentScheduleValidator.validate(enriched, lessons).valid()).isTrue();
    }
}
