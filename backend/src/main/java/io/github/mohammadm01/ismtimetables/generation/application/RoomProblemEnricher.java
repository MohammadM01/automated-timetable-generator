package io.github.mohammadm01.ismtimetables.generation.application;

import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.ClassRoomPolicy;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.LockedLessonRoom;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.RoomAvailabilityOverride;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.RoomAvailabilityType;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.RoomRecord;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.RoomSettings;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.RoomSnapshotData;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.SubjectRoomRequirement;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.AssignmentSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.ClassSectionSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.LockedPlacementSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.RoomRequirementSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.RoomSoftWeights;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.RoomSpec;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Pure enricher that merges optional Phase F13 {@link RoomSnapshotData} into a
 * {@link SchedulingProblem}. Returns the original problem unchanged when disabled.
 */
public final class RoomProblemEnricher {

    private RoomProblemEnricher() {
    }

    public static SchedulingProblem enrich(SchedulingProblem base, RoomSnapshotData data) {
        if (data == null || data.settings() == null || !data.settings().roomSchedulingEnabled()) {
            return base;
        }
        RoomSettings rs = data.settings();
        Map<UUID, Set<UUID>> unavailByRoom = new HashMap<>();
        Map<UUID, Set<UUID>> prefByRoom = new HashMap<>();
        for (RoomAvailabilityOverride ov : data.availabilityOverrides()) {
            if (ov.availabilityType() == RoomAvailabilityType.UNAVAILABLE) {
                unavailByRoom.computeIfAbsent(ov.roomId(), k -> new HashSet<>()).add(ov.timeSlotId());
            } else {
                prefByRoom.computeIfAbsent(ov.roomId(), k -> new HashSet<>()).add(ov.timeSlotId());
            }
        }

        List<RoomSpec> rooms = data.rooms().stream()
                .map(r -> new RoomSpec(
                        r.id(), r.roomCode(), r.category().name(), r.building(), r.floorLabel(),
                        r.capacity(), Set.copyOf(r.equipmentTags()), r.active(),
                        unavailByRoom.getOrDefault(r.id(), Set.of()),
                        prefByRoom.getOrDefault(r.id(), Set.of())
                ))
                .toList();

        Map<UUID, ClassRoomPolicy> policyByClass = new HashMap<>();
        for (ClassRoomPolicy p : data.classPolicies()) {
            policyByClass.put(p.classSectionId(), p);
        }
        List<ClassSectionSpec> classes = base.classes().stream()
                .map(c -> {
                    ClassRoomPolicy p = policyByClass.get(c.classSectionId());
                    if (p == null) return c;
                    return new ClassSectionSpec(
                            c.classSectionId(), c.standardId(), c.displayName(), c.unavailableSlotIds(),
                            p.studentStrength(), p.homeRoomId(), p.permittedRoomIds()
                    );
                })
                .toList();

        // Precedence: class-specific > standard-specific > subject-wide
        List<SubjectRoomRequirement> reqs = data.subjectRequirements();
        List<AssignmentSpec> assignments = base.assignments().stream()
                .map(a -> {
                    SubjectRoomRequirement matched = resolveRequirement(reqs, a.subjectId(), a.standardId(), a.classSectionId());
                    if (matched == null) return a;
                    RoomRequirementSpec rr = new RoomRequirementSpec(
                            matched.requiredCategory() != null ? matched.requiredCategory().name() : null,
                            Set.copyOf(matched.requiredEquipment()),
                            matched.mandatoryRoomId(),
                            matched.preferredRoomId(),
                            matched.roomFree(),
                            matched.shareAcrossStandards()
                    );
                    return new AssignmentSpec(
                            a.assignmentId(), a.classSectionId(), a.standardId(), a.subjectId(), a.teacherId(),
                            a.requiredSingles(), a.requiredDoubles(), a.lockedSingles(), a.lockedDoubles(),
                            a.remainingSingles(), a.remainingDoubles(), a.dailyMaxPeriods(), a.minDistinctDays(), rr
                    );
                })
                .toList();

        Map<UUID, UUID> lockRooms = new HashMap<>();
        for (LockedLessonRoom lr : data.lockedLessonRooms()) {
            lockRooms.put(lr.lockId(), lr.roomId());
        }
        Map<UUID, ClassSectionSpec> classById = new HashMap<>();
        for (ClassSectionSpec c : classes) classById.put(c.classSectionId(), c);
        Map<UUID, AssignmentSpec> assignById = new HashMap<>();
        for (AssignmentSpec a : assignments) assignById.put(a.assignmentId(), a);
        Map<String, Boolean> lockedRoomSlotUsed = new HashMap<>();
        for (LockedPlacementSpec lp : base.lockedPlacements()) {
            UUID explicit = lockRooms.get(lp.lockId());
            if (explicit != null) {
                for (UUID sid : lp.occupiedSlotIds()) {
                    lockedRoomSlotUsed.put(explicit + ":" + sid, Boolean.TRUE);
                }
            }
        }

        // Process locked lessons with explicit rooms first, then unassigned locks in MRV order
        // (fewest compatible rooms first) so a constrained lab lock never loses its only room to a flexible class!
        Map<UUID, UUID> resolvedLockRooms = new HashMap<>(lockRooms);
        List<LockedPlacementSpec> unassigned = base.lockedPlacements().stream()
                .filter(lp -> !resolvedLockRooms.containsKey(lp.lockId()))
                .filter(lp -> {
                    AssignmentSpec as = assignById.get(lp.assignmentId());
                    RoomRequirementSpec req = as != null ? as.roomRequirement() : null;
                    return req == null || !req.roomFree();
                })
                .sorted(java.util.Comparator.comparingInt(lp -> {
                    AssignmentSpec as = assignById.get(lp.assignmentId());
                    ClassSectionSpec cs = classById.get(lp.classSectionId());
                    RoomRequirementSpec req = as != null ? as.roomRequirement() : null;
                    return countCompatibleRoomsForLock(rooms, cs, req, lp.occupiedSlotIds(), lockedRoomSlotUsed);
                }))
                .toList();
        for (LockedPlacementSpec lp : unassigned) {
            AssignmentSpec as = assignById.get(lp.assignmentId());
            ClassSectionSpec cs = classById.get(lp.classSectionId());
            RoomRequirementSpec req = as != null ? as.roomRequirement() : null;
            UUID picked = pickFallbackRoomForLock(rooms, cs, req, lp.occupiedSlotIds(), lockedRoomSlotUsed);
            if (picked != null) {
                resolvedLockRooms.put(lp.lockId(), picked);
                for (UUID sid : lp.occupiedSlotIds()) {
                    lockedRoomSlotUsed.put(picked + ":" + sid, Boolean.TRUE);
                }
            }
        }
        List<LockedPlacementSpec> locks = base.lockedPlacements().stream()
                .map(lp -> new LockedPlacementSpec(
                        lp.lockId(), lp.assignmentId(), lp.classSectionId(), lp.teacherId(),
                        lp.durationPeriods(), lp.occupiedSlotIds(), resolvedLockRooms.get(lp.lockId())
                ))
                .toList();

        RoomSoftWeights rsw = new RoomSoftWeights(
                rs.homeRoomBonusWeight(),
                rs.minimizeRoomChangesWeight(),
                rs.minimizeBuildingChangesWeight(),
                rs.preferredSubjectRoomWeight(),
                rs.avoidUnnecessaryLabWeight()
        );

        return new SchedulingProblem(
                base.schoolId(), base.academicYearId(), base.schedulingConfigRevision(),
                base.calendarRevision(), base.breakResetsConsecutive(), base.softWeights(),
                base.workingDaysOfWeek(), base.teachingSlots(), base.teachers(),
                classes, assignments, base.subjectSlotPreferences(), locks,
                true, rooms, rsw
        );
    }

    private static SubjectRoomRequirement resolveRequirement(
            List<SubjectRoomRequirement> reqs,
            UUID subjectId,
            UUID standardId,
            UUID classSectionId
    ) {
        SubjectRoomRequirement best = null;
        int bestScore = -1;
        for (SubjectRoomRequirement r : reqs) {
            if (!r.subjectId().equals(subjectId)) continue;
            if (r.classSectionId() != null && !r.classSectionId().equals(classSectionId)) continue;
            if (r.standardId() != null && !r.standardId().equals(standardId)) continue;
            int score = r.classSectionId() != null ? 3 : (r.standardId() != null ? 2 : 1);
            if (score > bestScore) {
                bestScore = score;
                best = r;
            }
        }
        return best;
    }

    private static int countCompatibleRoomsForLock(
            List<RoomSpec> rooms,
            ClassSectionSpec cs,
            RoomRequirementSpec req,
            List<UUID> occupiedSlotIds,
            Map<String, Boolean> usedRoomSlots
    ) {
        int count = 0;
        for (RoomSpec r : rooms) {
            if (!r.active()) continue;
            if (cs != null && cs.studentStrength() != null && r.capacity() < cs.studentStrength()) continue;
            if (req != null) {
                if (req.mandatoryRoomId() != null && !req.mandatoryRoomId().equals(r.roomId())) continue;
                if (req.requiredCategory() != null && !req.requiredCategory().equals(r.category())) continue;
                if (!req.requiredEquipment().isEmpty() && !r.equipmentTags().containsAll(req.requiredEquipment())) continue;
            }
            boolean free = true;
            for (UUID sid : occupiedSlotIds) {
                if (r.unavailableSlotIds().contains(sid) || usedRoomSlots.containsKey(r.roomId() + ":" + sid)) {
                    free = false;
                    break;
                }
            }
            if (free) count++;
        }
        return count;
    }

    private static UUID pickFallbackRoomForLock(
            List<RoomSpec> rooms,
            ClassSectionSpec cs,
            RoomRequirementSpec req,
            List<UUID> occupiedSlotIds,
            Map<String, Boolean> usedRoomSlots
    ) {
        // Order candidates: mandatory -> preferred -> home -> remaining active rooms
        List<UUID> preferredOrder = new java.util.ArrayList<>();
        if (req != null && req.mandatoryRoomId() != null) preferredOrder.add(req.mandatoryRoomId());
        if (req != null && req.preferredRoomId() != null) preferredOrder.add(req.preferredRoomId());
        if (cs != null && cs.homeRoomId() != null) preferredOrder.add(cs.homeRoomId());
        for (RoomSpec r : rooms) {
            if (!preferredOrder.contains(r.roomId())) preferredOrder.add(r.roomId());
        }
        Map<UUID, RoomSpec> byId = new HashMap<>();
        for (RoomSpec r : rooms) byId.put(r.roomId(), r);

        for (UUID candId : preferredOrder) {
            RoomSpec r = byId.get(candId);
            if (r == null || !r.active()) continue;
            if (cs != null && cs.studentStrength() != null && r.capacity() < cs.studentStrength()) continue;
            if (req != null) {
                if (req.mandatoryRoomId() != null && !req.mandatoryRoomId().equals(r.roomId())) continue;
                if (req.requiredCategory() != null && !req.requiredCategory().equals(r.category())) continue;
                if (!req.requiredEquipment().isEmpty() && !r.equipmentTags().containsAll(req.requiredEquipment())) continue;
            }
            boolean free = true;
            for (UUID sid : occupiedSlotIds) {
                if (r.unavailableSlotIds().contains(sid) || usedRoomSlots.containsKey(r.roomId() + ":" + sid)) {
                    free = false;
                    break;
                }
            }
            if (free) return r.roomId();
        }
        return null;
    }
}
