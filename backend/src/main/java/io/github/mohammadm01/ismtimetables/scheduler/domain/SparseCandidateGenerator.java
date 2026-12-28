package io.github.mohammadm01.ismtimetables.scheduler.domain;

import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TeacherSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TimeSlotSpec;
import java.util.ArrayList;
import java.util.List;

/**
 * Pure Java sparse candidate placement generator using <strong>proven necessary conditions only</strong>.
 * <p>
 * Soft preferences ({@code PREFERRED}, {@code AVOIDED}) are NEVER used to prune candidates.
 * Mandatory double-block adjacency ({@code nextAdjacentTeachingSlot}) is strictly independent
 * of {@code breakResetsConsecutive}.
 * <p>
 * Complexity: {@code O(L * S)} time where {@code L} = number of active lesson demands and
 * {@code S} = teaching slots (far smaller than the full {@code T × C × Subj × S} Cartesian product);
 * {@code O(P)} space where {@code P} = surviving valid candidate placements.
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

        List<CandidatePlacement> all = new ArrayList<>();
        List<List<Integer>> byDemand = initBuckets(demands.size());
        List<List<Integer>> byAssignment = initBuckets(indexed.numAssignments());
        List<List<Integer>> byTeacherSlot = initBuckets(numTeachers * numSlots);
        List<List<Integer>> byClassSlot = initBuckets(numClasses * numSlots);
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

            // Check teacher-level maxConsecutive < dur (impossible to place ANY double!)
            if (teacher.maxConsecutivePeriods() != null && teacher.maxConsecutivePeriods() < dur) {
                continue;
            }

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

                // Necessary check: placing this candidate alongside ONLY fixed locked slots on this day
                // must not immediately violate maxDailyPeriods or maxConsecutivePeriods!
                int dIdx = indexed.slotDayIndex(sIdx);
                if (teacher.maxDailyPeriods() < countTeacherLockedOnDay(indexed, tIdx, dIdx) + dur) {
                    continue;
                }
                if (teacher.maxConsecutivePeriods() != null
                        && violatesFixedConsecutive(indexed, tIdx, dIdx, occupied, teacher.maxConsecutivePeriods(), breakResets)) {
                    continue;
                }

                int candIdx = all.size();
                CandidatePlacement cp = new CandidatePlacement(
                        candIdx, demand.demandIndex(), aIdx, cIdx, subIdx, tIdx, dIdx, dur, sIdx, occupied
                );
                all.add(cp);
                byDemand.get(demand.demandIndex()).add(candIdx);
                byAssignment.get(aIdx).add(candIdx);
                byDay.get(dIdx).add(candIdx);
                // Index BOTH occupied slots for double blocks!
                for (int os : occupied) {
                    byTeacherSlot.get(tIdx * numSlots + os).add(candIdx);
                    byClassSlot.get(cIdx * numSlots + os).add(candIdx);
                }
                if (dur == 1) {
                    singleCount++;
                } else {
                    doubleCount++;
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
                toIntMatrix(byDay),
                singleCount,
                doubleCount
        );
    }

    private static boolean isSlotStaticallyLegal(
            IndexedSchedulingProblem indexed,
            int tIdx,
            int cIdx,
            int subIdx,
            int sIdx
    ) {
        if (indexed.isTeacherHardBlocked(tIdx, sIdx)) return false; // includes ADMIN_FREE_REQUIRED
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
