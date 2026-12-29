package io.github.mohammadm01.ismtimetables.scheduler.infrastructure.ortools;

import com.google.ortools.sat.CpSolver;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CandidatePlacement;
import io.github.mohammadm01.ismtimetables.scheduler.domain.IndexedSchedulingProblem;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduledLesson;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.AssignmentSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.LockedPlacementSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TimeSlotSpec;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * Decodes selected CP-SAT decision variables plus original fixed locked lessons into
 * deterministically ordered, deeply immutable {@link ScheduledLesson} records using
 * stable original UUID identities.
 */
final class TimetableSolutionDecoder {

    private TimetableSolutionDecoder() {
    }

    static List<ScheduledLesson> decode(
            CpSolver solver,
            IndexedSchedulingProblem indexed,
            DecisionVariableRegistry registry
    ) {
        List<ScheduledLesson> lessons = new ArrayList<>();

        // 1. Preserve every pre-existing locked lesson exactly once
        for (LockedPlacementSpec lp : indexed.problem().lockedPlacements()) {
            int aIdx = indexed.assignmentIndex(lp.assignmentId());
            AssignmentSpec as = indexed.assignment(aIdx);
            UUID startSlotId = lp.occupiedSlotIds().get(0);
            TimeSlotSpec startSlot = indexed.slot(indexed.slotIndex(startSlotId));
            lessons.add(new ScheduledLesson(
                    lp.assignmentId(),
                    lp.classSectionId(),
                    as.subjectId(),
                    lp.teacherId(),
                    startSlot.dayId(),
                    startSlotId,
                    lp.durationPeriods(),
                    lp.occupiedSlotIds(),
                    true,
                    indexed.problem().roomSchedulingEnabled() ? lp.lockedRoomId() : null
            ));
        }

        // 2. Decode every selected generated candidate placement (x[candIdx] == 1)
        List<CandidatePlacement> all = registry.domain().allCandidates();
        for (int i = 0; i < all.size(); i++) {
            if (solver.booleanValue(registry.var(i))) {
                CandidatePlacement cp = all.get(i);
                AssignmentSpec as = indexed.assignment(cp.assignmentIndex());
                int[] occIdx = cp.occupiedSlotIndices();
                List<UUID> occIds = new ArrayList<>(occIdx.length);
                for (int sIdx : occIdx) {
                    occIds.add(indexed.slot(sIdx).slotId());
                }
                TimeSlotSpec startSlot = indexed.slot(cp.startSlotIndex());
                UUID roomId = (indexed.problem().roomSchedulingEnabled() && cp.roomIndex() >= 0)
                        ? indexed.room(cp.roomIndex()).roomId()
                        : null;
                lessons.add(new ScheduledLesson(
                        as.assignmentId(),
                        as.classSectionId(),
                        as.subjectId(),
                        as.teacherId(),
                        startSlot.dayId(),
                        startSlot.slotId(),
                        cp.durationPeriods(),
                        occIds,
                        false,
                        roomId
                ));
            }
        }

        // Deterministic output ordering: dayOfWeek -> sequenceNo -> classSectionId -> assignmentId
        lessons.sort(Comparator
                .comparingInt((ScheduledLesson l) -> indexed.slot(indexed.slotIndex(l.startSlotId())).dayOfWeek())
                .thenComparingInt(l -> indexed.slot(indexed.slotIndex(l.startSlotId())).sequenceNo())
                .thenComparing(ScheduledLesson::classSectionId)
                .thenComparing(ScheduledLesson::assignmentId));
        return List.copyOf(lessons);
    }
}
