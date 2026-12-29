package io.github.mohammadm01.ismtimetables.scheduler.domain;

import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.AssignmentSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.ClassSectionSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.RoomRequirementSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.RoomSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TeacherSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TimeSlotSpec;
import java.util.ArrayList;
import java.util.List;

/**
 * Pure Java sparse candidate placement generator using <strong>proven necessary conditions only</strong>.
 * <p>
 * When {@code roomSchedulingEnabled} is {@code true}, generates sparse compatible
 * {@code (lesson, slot, room)} candidates (enforcing room capacity, category, equipment,
 * active status, permitted rooms, mandatory room, availability, locked room reservations,
 * and same-room continuity for mandatory double blocks).
 * When {@code roomSchedulingEnabled} is {@code false}, emits identical {@code roomIndex = -1}
 * candidates with zero room overhead.
 */
public final class SparseCandidateGenerator {

    private SparseCandidateGenerator() {
    }

    public static CandidateDomain generate(
            IndexedSchedulingProblem indexed,
            List<LessonDemand> demands,
            CancellationToken cancellationToken
    ) {
        CancellationToken cancel = cancellationToken == null ? CancellationToken.none() : cancellationToken;
        int numSlots = indexed.numSlots();
        int numTeachers = indexed.numTeachers();
        int numClasses = indexed.numClasses();
        int numDays = indexed.numDays();
        boolean roomsOn = indexed.problem().roomSchedulingEnabled();
        int numRooms = roomsOn ? indexed.numRooms() : 0;

        List<CandidatePlacement> all = new ArrayList<>();
        List<List<Integer>> byDemand = initBuckets(demands.size());
        List<List<Integer>> byAssignment = initBuckets(indexed.numAssignments());
        List<List<Integer>> byTeacherSlot = initBuckets(numTeachers * numSlots);
        List<List<Integer>> byClassSlot = initBuckets(numClasses * numSlots);
        List<List<Integer>> byRoomSlot = roomsOn ? initBuckets(numRooms * numSlots) : List.of();
        List<List<Integer>> byDay = initBuckets(numDays);

        boolean breakResets = indexed.problem().breakResetsConsecutive();
        int singleCount = 0;
        int doubleCount = 0;

        for (LessonDemand demand : demands) {
            if (cancel.isCancelled()) {
                break;
            }
            if (demand.remainingCount() == 0) {
                continue;
            }

            int aIdx = demand.assignmentIndex();
            int cIdx = demand.classIndex();
            int subIdx = demand.subjectIndex();
            int tIdx = demand.teacherIndex();
            int dur = demand.durationPeriods();
            TeacherSpec teacher = indexed.teacher(tIdx);
            ClassSectionSpec classSpec = indexed.classSection(cIdx);
            AssignmentSpec assignSpec = indexed.assignment(aIdx);

            // Check teacher-level maxConsecutive < dur (impossible to place ANY double!)
            if (teacher.maxConsecutivePeriods() != null && teacher.maxConsecutivePeriods() < dur) {
                continue;
            }

            // Precompute statically compatible rooms for this assignment (sparse pruning!)
            int[] compatibleRooms = roomsOn
                    ? computeCompatibleRooms(indexed, classSpec, assignSpec)
                    : null;

            // Deterministic slot scan in (dayOfWeek, sequenceNo, slotId) order
            for (int sIdx = 0; sIdx < numSlots; sIdx++) {
                if (!isSlotStaticallyLegal(indexed, tIdx, cIdx, subIdx, sIdx)) {
                    continue;
                }
                int[] occupied;
                if (dur == 1) {
                    occupied = new int[]{sIdx};
                } else {
                    int s2Idx = indexed.nextAdjacentTeachingSlot(sIdx);
                    if (s2Idx < 0) {
                        continue; // cross-day, break, lunch, assembly, or clock-time gap!
                    }
                    if (!isSlotStaticallyLegal(indexed, tIdx, cIdx, subIdx, s2Idx)) {
                        continue;
                    }
                    occupied = new int[]{sIdx, s2Idx};
                }

                int dIdx = indexed.slotDayIndex(sIdx);
                if (teacher.maxDailyPeriods() < countTeacherLockedOnDay(indexed, tIdx, dIdx) + dur) {
                    continue;
                }
                if (teacher.maxConsecutivePeriods() != null
                        && violatesFixedConsecutive(indexed, tIdx, dIdx, occupied, teacher.maxConsecutivePeriods(), breakResets)) {
                    continue;
                }

                if (!roomsOn || (assignSpec.roomRequirement() != null && assignSpec.roomRequirement().roomFree())) {
                    int candIdx = all.size();
                    CandidatePlacement cp = new CandidatePlacement(
                            candIdx, demand.demandIndex(), aIdx, cIdx, subIdx, tIdx, dIdx, dur, sIdx, occupied, -1
                    );
                    addCandidate(all, byDemand, byAssignment, byTeacherSlot, byClassSlot, byRoomSlot, byDay,
                            numSlots, cp, demand.demandIndex(), aIdx, tIdx, cIdx, dIdx, occupied, -1);
                    if (dur == 1) singleCount++; else doubleCount++;
                } else {
                    for (int rIdx : compatibleRooms) {
                        if (!isRoomFreeInSlots(indexed, rIdx, occupied)) {
                            continue;
                        }
                        int candIdx = all.size();
                        CandidatePlacement cp = new CandidatePlacement(
                                candIdx, demand.demandIndex(), aIdx, cIdx, subIdx, tIdx, dIdx, dur, sIdx, occupied, rIdx
                        );
                        addCandidate(all, byDemand, byAssignment, byTeacherSlot, byClassSlot, byRoomSlot, byDay,
                                numSlots, cp, demand.demandIndex(), aIdx, tIdx, cIdx, dIdx, occupied, rIdx);
                        if (dur == 1) singleCount++; else doubleCount++;
                    }
                }
            }
        }

        return new CandidateDomain(
                all,
                numSlots,
                toIntMatrix(byDemand),
                toIntMatrix(byAssignment),
                toIntMatrix(byTeacherSlot),
                toIntMatrix(byClassSlot),
                roomsOn ? toIntMatrix(byRoomSlot) : null,
                toIntMatrix(byDay),
                singleCount,
                doubleCount
        );
    }

    private static void addCandidate(
            List<CandidatePlacement> all,
            List<List<Integer>> byDemand,
            List<List<Integer>> byAssignment,
            List<List<Integer>> byTeacherSlot,
            List<List<Integer>> byClassSlot,
            List<List<Integer>> byRoomSlot,
            List<List<Integer>> byDay,
            int numSlots,
            CandidatePlacement cp,
            int demandIdx,
            int aIdx,
            int tIdx,
            int cIdx,
            int dIdx,
            int[] occupied,
            int rIdx
    ) {
        int candIdx = cp.candidateIndex();
        all.add(cp);
        byDemand.get(demandIdx).add(candIdx);
        byAssignment.get(aIdx).add(candIdx);
        byDay.get(dIdx).add(candIdx);
        for (int os : occupied) {
            byTeacherSlot.get(tIdx * numSlots + os).add(candIdx);
            byClassSlot.get(cIdx * numSlots + os).add(candIdx);
            if (rIdx >= 0) {
                byRoomSlot.get(rIdx * numSlots + os).add(candIdx);
            }
        }
    }

    /**
     * Computes sparse compatible rooms for an assignment.
     * Enforces active status, capacity &gt;= studentStrength, mandatory room, required category,
     * required equipment, and class permitted rooms.
     * For regular (non-specialist) lessons when the class has a valid home room, keeps the home room
     * only if no permitted overflow is configured (prevents O(R) variable explosion on 22+ class schools
     * while preserving exact multi-room flexibility whenever specialist/shared/permitted rooms apply).
     */
    private static int[] computeCompatibleRooms(
            IndexedSchedulingProblem indexed,
            ClassSectionSpec classSpec,
            AssignmentSpec assignSpec
    ) {
        RoomRequirementSpec req = assignSpec.roomRequirement();
        if (req != null && req.roomFree()) {
            return new int[0];
        }
        boolean hasSpecialist = req != null && req.hasSpecialistRequirement();
        int homeIdx = indexed.roomIndexOrMinusOne(classSpec.homeRoomId());

        // Fast sparse pruning: plain lesson + valid home room + no explicit permitted-room list -> home room only
        if (!hasSpecialist && homeIdx >= 0 && classSpec.permittedRoomIds().isEmpty()) {
            RoomSpec hr = indexed.room(homeIdx);
            if (isRoomCompatible(hr, classSpec, req)) {
                return new int[]{homeIdx};
            }
        }

        List<Integer> matches = new ArrayList<>();
        for (int r = 0; r < indexed.numRooms(); r++) {
            RoomSpec rs = indexed.room(r);
            if (isRoomCompatible(rs, classSpec, req)) {
                matches.add(r);
            }
        }
        return matches.stream().mapToInt(Integer::intValue).toArray();
    }

    private static boolean isRoomCompatible(
            RoomSpec room,
            ClassSectionSpec classSpec,
            RoomRequirementSpec req
    ) {
        if (!room.active()) return false;
        if (classSpec.studentStrength() != null && room.capacity() < classSpec.studentStrength()) {
            return false;
        }
        if (!classSpec.permittedRoomIds().isEmpty()
                && !classSpec.permittedRoomIds().contains(room.roomId())
                && (req == null || req.mandatoryRoomId() == null)) {
            return false;
        }
        if (req != null) {
            if (req.mandatoryRoomId() != null && !req.mandatoryRoomId().equals(room.roomId())) {
                return false;
            }
            if (req.requiredCategory() != null && !req.requiredCategory().equals(room.category())) {
                return false;
            }
            if (!req.requiredEquipment().isEmpty() && !room.equipmentTags().containsAll(req.requiredEquipment())) {
                return false;
            }
        }
        return true;
    }

    private static boolean isRoomFreeInSlots(IndexedSchedulingProblem indexed, int rIdx, int[] occupied) {
        for (int os : occupied) {
            if (indexed.isRoomUnavailable(rIdx, os) || indexed.isRoomLocked(rIdx, os)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isSlotStaticallyLegal(
            IndexedSchedulingProblem indexed,
            int tIdx,
            int cIdx,
            int subIdx,
            int sIdx
    ) {
        if (indexed.isTeacherHardBlocked(tIdx, sIdx)) return false;
        if (indexed.isTeacherLocked(tIdx, sIdx)) return false;
        if (indexed.isClassUnavailable(cIdx, sIdx)) return false;
        if (indexed.isClassLocked(cIdx, sIdx)) return false;
        if (indexed.isSubjectProhibited(cIdx, subIdx, sIdx)) return false;
        return true;
    }

    private static int countTeacherLockedOnDay(IndexedSchedulingProblem indexed, int tIdx, int dIdx) {
        int count = 0;
        for (int s : indexed.daySlotIndices(dIdx)) {
            if (indexed.isTeacherLocked(tIdx, s)) {
                count++;
            }
        }
        return count;
    }

    private static boolean violatesFixedConsecutive(
            IndexedSchedulingProblem indexed,
            int tIdx,
            int dIdx,
            int[] proposedOccupied,
            int maxConsec,
            boolean breakResetsConsecutive
    ) {
        int run = 0;
        Integer prevBg = null;
        for (int s : indexed.daySlotIndices(dIdx)) {
            TimeSlotSpec spec = indexed.slot(s);
            if (breakResetsConsecutive && prevBg != null && prevBg != spec.breakGroupNo()) {
                run = 0;
            }
            boolean occupied = indexed.isTeacherLocked(tIdx, s) || contains(proposedOccupied, s);
            if (occupied) {
                run++;
                if (run > maxConsec) {
                    return true;
                }
            } else {
                run = 0;
            }
            prevBg = spec.breakGroupNo();
        }
        return false;
    }

    private static boolean contains(int[] arr, int target) {
        for (int v : arr) {
            if (v == target) return true;
        }
        return false;
    }

    private static List<List<Integer>> initBuckets(int size) {
        List<List<Integer>> buckets = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            buckets.add(new ArrayList<>());
        }
        return buckets;
    }

    private static int[][] toIntMatrix(List<List<Integer>> buckets) {
        int[][] out = new int[buckets.size()][];
        for (int i = 0; i < buckets.size(); i++) {
            List<Integer> b = buckets.get(i);
            int[] arr = new int[b.size()];
            for (int j = 0; j < b.size(); j++) {
                arr[j] = b.get(j);
            }
            out[i] = arr;
        }
        return out;
    }
}
