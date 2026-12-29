package io.github.mohammadm01.ismtimetables.scheduler.domain;

import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.AssignmentSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.ClassSectionSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.RoomRequirementSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.RoomSoftWeights;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.RoomSpec;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Pure-Java, OR-Tools-free exact room soft-penalty evaluator shared by Stage 2 CP-SAT
 * objective construction and independent post-solve quality scoring.
 * <p>
 * Every term is strictly linear per lesson placement (zero auxiliary variables),
 * guaranteeing zero objective-parity drift when room scheduling is enabled and zero
 * change when room scheduling is disabled.
 */
public final class RoomSoftPenaltyEvaluator {

    private RoomSoftPenaltyEvaluator() {
    }

    public record RoomPenaltyBreakdown(
            long nonHomeRoomCount,
            long unnecessaryRoomChangeCount,
            long buildingChangeCount,
            long missedPreferredRoomCount,
            long unnecessaryLabCount,
            long totalWeightedPenalty
    ) {
        public static final RoomPenaltyBreakdown ZERO = new RoomPenaltyBreakdown(0, 0, 0, 0, 0, 0);
    }

    public static long placementPenalty(
            RoomSoftWeights w,
            ClassSectionSpec classSpec,
            AssignmentSpec assignSpec,
            RoomSpec assignedRoom,
            RoomSpec homeRoom
    ) {
        if (assignedRoom == null || w == null) {
            return 0L;
        }
        long p = 0L;
        RoomRequirementSpec req = assignSpec != null ? assignSpec.roomRequirement() : null;
        boolean hasSpecialist = req != null && req.hasSpecialistRequirement();
        boolean inHome = homeRoom != null && assignedRoom.roomId().equals(homeRoom.roomId());

        if (homeRoom != null && !inHome) {
            p += w.homeRoomBonus();
            if (!hasSpecialist) {
                p += w.minimizeRoomChanges();
            }
            if (!assignedRoom.building().equalsIgnoreCase(homeRoom.building())) {
                p += w.minimizeBuildingChanges();
            }
        }
        if (req != null && req.preferredRoomId() != null && !req.preferredRoomId().equals(assignedRoom.roomId())) {
            p += w.preferredSubjectRoom();
        }
        if (!hasSpecialist && assignedRoom.isSpecialistLab()) {
            p += w.avoidUnnecessaryLab();
        }
        return p;
    }

    public static RoomPenaltyBreakdown evaluate(SchedulingProblem problem, List<ScheduledLesson> lessons) {
        if (!problem.roomSchedulingEnabled() || lessons == null || lessons.isEmpty()) {
            return RoomPenaltyBreakdown.ZERO;
        }
        RoomSoftWeights w = problem.roomSoftWeights();
        Map<UUID, RoomSpec> roomById = new HashMap<>();
        for (RoomSpec r : problem.rooms()) roomById.put(r.roomId(), r);
        Map<UUID, ClassSectionSpec> classById = new HashMap<>();
        for (ClassSectionSpec c : problem.classes()) classById.put(c.classSectionId(), c);
        Map<UUID, AssignmentSpec> assignById = new HashMap<>();
        for (AssignmentSpec a : problem.assignments()) assignById.put(a.assignmentId(), a);

        long nonHome = 0, roomChg = 0, bldgChg = 0, missedPref = 0, unnecLab = 0, total = 0;
        for (ScheduledLesson l : lessons) {
            if (l == null || l.roomId() == null) continue;
            RoomSpec assigned = roomById.get(l.roomId());
            if (assigned == null) continue;
            ClassSectionSpec cs = classById.get(l.classSectionId());
            AssignmentSpec as = assignById.get(l.assignmentId());
            RoomSpec home = (cs != null && cs.homeRoomId() != null) ? roomById.get(cs.homeRoomId()) : null;
            RoomRequirementSpec req = as != null ? as.roomRequirement() : null;
            boolean hasSpecialist = req != null && req.hasSpecialistRequirement();
            boolean inHome = home != null && assigned.roomId().equals(home.roomId());

            if (home != null && !inHome) {
                nonHome++;
                total += w.homeRoomBonus();
                if (!hasSpecialist) {
                    roomChg++;
                    total += w.minimizeRoomChanges();
                }
                if (!assigned.building().equalsIgnoreCase(home.building())) {
                    bldgChg++;
                    total += w.minimizeBuildingChanges();
                }
            }
            if (req != null && req.preferredRoomId() != null && !req.preferredRoomId().equals(assigned.roomId())) {
                missedPref++;
                total += w.preferredSubjectRoom();
            }
            if (!hasSpecialist && assigned.isSpecialistLab()) {
                unnecLab++;
                total += w.avoidUnnecessaryLab();
            }
        }
        return new RoomPenaltyBreakdown(nonHome, roomChg, bldgChg, missedPref, unnecLab, total);
    }
}
