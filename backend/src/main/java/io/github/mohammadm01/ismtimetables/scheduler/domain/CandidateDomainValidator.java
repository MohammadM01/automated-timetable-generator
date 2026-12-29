package io.github.mohammadm01.ismtimetables.scheduler.domain;

import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.LockedPlacementSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TeacherSpec;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Pure pre-model necessary-condition validator over {@link IndexedSchedulingProblem},
 * normalized {@link LessonDemand}s, and generated {@link CandidateDomain}.
 * <p>
 * Passing these checks does <strong>not</strong> prove global school-wide timetable feasibility —
 * it catches invalid inputs and obvious local impossibilities before constructing a native CP-SAT model.
 */
public final class CandidateDomainValidator {

    private CandidateDomainValidator() {
    }

    public static List<CandidateDomainDiagnostic> validate(
            IndexedSchedulingProblem indexed,
            List<LessonDemand> demands,
            CandidateDomain domain
    ) {
        List<CandidateDomainDiagnostic> issues = new ArrayList<>();

        // 1. Validate locked placement consistency & collisions
        Map<String, UUID> seenClassLocks = new HashMap<>();
        Map<String, UUID> seenTeacherLocks = new HashMap<>();
        for (LockedPlacementSpec lp : indexed.problem().lockedPlacements()) {
            if (lp.durationPeriods() != 1 && lp.durationPeriods() != 2) {
                issues.add(new CandidateDomainDiagnostic(
                        "INVALID_LOCK_DURATION", "CON-H17", lp.assignmentId(), lp.classSectionId(),
                        null, lp.teacherId(), lp.occupiedSlotIds(), true,
                        "Locked lesson duration must be 1 or 2."));
                continue;
            }
            if (lp.occupiedSlotIds().size() != lp.durationPeriods()) {
                issues.add(new CandidateDomainDiagnostic(
                        "INCOMPLETE_LOCK_OCCUPANCY", "CON-H14", lp.assignmentId(), lp.classSectionId(),
                        null, lp.teacherId(), lp.occupiedSlotIds(), true,
                        "Locked lesson occupied slot count does not match its duration."));
            }
            if (lp.durationPeriods() == 2 && lp.occupiedSlotIds().size() == 2) {
                int s0 = indexed.slotIndex(lp.occupiedSlotIds().get(0));
                int s1 = indexed.slotIndex(lp.occupiedSlotIds().get(1));
                if (indexed.nextAdjacentTeachingSlot(s0) != s1) {
                    issues.add(new CandidateDomainDiagnostic(
                            "NON_CONTIGUOUS_LOCK_DOUBLE", "CON-H15", lp.assignmentId(), lp.classSectionId(),
                            null, lp.teacherId(), lp.occupiedSlotIds(), true,
                            "Locked double lesson does not occupy two contiguous teaching slots in the same break group."));
                }
            }
            int tIdx = indexed.teacherIndex(lp.teacherId());
            int cIdx = indexed.classIndex(lp.classSectionId());
            for (UUID sid : lp.occupiedSlotIds()) {
                int sIdx = indexed.slotIndex(sid);
                if (indexed.isTeacherHardBlocked(tIdx, sIdx)) {
                    issues.add(new CandidateDomainDiagnostic(
                            "LOCK_ON_TEACHER_BLOCKED_SLOT", "CON-H09", lp.assignmentId(), lp.classSectionId(),
                            null, lp.teacherId(), List.of(sid), true,
                            "Locked lesson occupies a teacher hard-blocked or admin-free slot."));
                }
                if (indexed.isClassUnavailable(cIdx, sIdx)) {
                    issues.add(new CandidateDomainDiagnostic(
                            "LOCK_ON_CLASS_UNAVAILABLE_SLOT", "CON-H10", lp.assignmentId(), lp.classSectionId(),
                            null, lp.teacherId(), List.of(sid), true,
                            "Locked lesson occupies a class-unavailable slot."));
                }
                if (seenClassLocks.putIfAbsent(cIdx + ":" + sIdx, lp.lockId()) != null) {
                    issues.add(new CandidateDomainDiagnostic(
                            "LOCK_CLASS_COLLISION", "CON-H02", lp.assignmentId(), lp.classSectionId(),
                            null, lp.teacherId(), List.of(sid), true,
                            "Multiple locked lessons occupy the same class and slot."));
                }
                if (seenTeacherLocks.putIfAbsent(tIdx + ":" + sIdx, lp.lockId()) != null) {
                    issues.add(new CandidateDomainDiagnostic(
                            "LOCK_TEACHER_COLLISION", "CON-H01", lp.assignmentId(), lp.classSectionId(),
                            null, lp.teacherId(), List.of(sid), true,
                            "Multiple locked lessons occupy the same teacher and slot."));
                }
            }
        }

        // 2. Check fixed locked occupancy against teacher daily/weekly/consecutive hard caps
        for (int tIdx = 0; tIdx < indexed.numTeachers(); tIdx++) {
            TeacherSpec ts = indexed.teacher(tIdx);
            int totalLocked = 0;
            for (int dIdx = 0; dIdx < indexed.numDays(); dIdx++) {
                int dayLocked = 0;
                int run = 0;
                Integer prevBg = null;
                for (int sIdx : indexed.daySlotIndices(dIdx)) {
                    int bg = indexed.slot(sIdx).breakGroupNo();
                    if (indexed.problem().breakResetsConsecutive() && prevBg != null && prevBg != bg) {
                        run = 0;
                    }
                    if (indexed.isTeacherLocked(tIdx, sIdx)) {
                        dayLocked++;
                        totalLocked++;
                        run++;
                        if (ts.maxConsecutivePeriods() != null && run > ts.maxConsecutivePeriods()) {
                            issues.add(new CandidateDomainDiagnostic(
                                    "LOCK_EXCEEDS_MAX_CONSECUTIVE", "CON-H12", null, null, null,
                                    ts.teacherId(), List.of(indexed.slot(sIdx).slotId()), true,
                                    "Fixed locked lessons exceed teacher maxConsecutivePeriods=" + ts.maxConsecutivePeriods() + "."));
                        }
                    } else {
                        run = 0;
                    }
                    prevBg = bg;
                }
                if (dayLocked > ts.maxDailyPeriods()) {
                    issues.add(new CandidateDomainDiagnostic(
                            "LOCK_EXCEEDS_DAILY_CAP", "CON-H05", null, null, null,
                            ts.teacherId(), List.of(), true,
                            "Fixed locked lessons exceed teacher maxDailyPeriods=" + ts.maxDailyPeriods() + "."));
                }
            }
            if (totalLocked > ts.maxWeeklyPeriods()) {
                issues.add(new CandidateDomainDiagnostic(
                        "LOCK_EXCEEDS_WEEKLY_CAP", "CON-H06", null, null, null,
                        ts.teacherId(), List.of(), true,
                        "Fixed locked lessons exceed teacher maxWeeklyPeriods=" + ts.maxWeeklyPeriods() + "."));
            }
        }

        // 3. Check per-demand candidate domain sufficiency
        for (LessonDemand demand : demands) {
            if (demand.remainingCount() == 0) {
                continue;
            }
            int[] cands = domain.candidatesForDemand(demand.demandIndex());
            UUID clsId = indexed.classSection(demand.classIndex()).classSectionId();
            UUID subjId = indexed.subjectId(demand.subjectIndex());
            UUID tchId = indexed.teacher(demand.teacherIndex()).teacherId();

            if (cands.length == 0) {
                String code = demand.durationPeriods() == 2
                        ? "NO_VALID_DOUBLE_CANDIDATE"
                        : "NO_VALID_SINGLE_CANDIDATE";
                String con = demand.durationPeriods() == 2 ? "CON-H15" : "CON-H09";
                issues.add(new CandidateDomainDiagnostic(
                        code, con, demand.assignmentId(), clsId, subjId, tchId, List.of(), true,
                        "No valid static candidate slot exists for remaining "
                                + (demand.durationPeriods() == 2 ? "double" : "single")
                                + " demand (" + demand.remainingCount() + ")."));
                continue;
            }

            if (demand.durationPeriods() == 1 && cands.length < demand.remainingCount()) {
                issues.add(new CandidateDomainDiagnostic(
                        "INSUFFICIENT_SINGLE_CANDIDATES", "CON-H04", demand.assignmentId(), clsId, subjId, tchId,
                        List.of(), true,
                        "Remaining single demand (" + demand.remainingCount()
                                + ") exceeds available candidate slots (" + cands.length + ")."));
            } else if (demand.durationPeriods() == 2) {
                // Maximum disjoint double blocks from sorted candidate start slots (greedy matching along each run)
                int maxDisjoint = countMaxDisjointDoubles(domain, cands);
                if (maxDisjoint < demand.remainingCount()) {
                    issues.add(new CandidateDomainDiagnostic(
                            "INSUFFICIENT_DISJOINT_DOUBLE_CANDIDATES", "CON-H13",
                            demand.assignmentId(), clsId, subjId, tchId, List.of(), true,
                            "Remaining double-block demand (" + demand.remainingCount()
                                    + ") exceeds maximum disjoint adjacent candidates (" + maxDisjoint + ")."));
                }
            }
        }

        // 4. Duplicate candidate sanity guard (includes roomIndex for Phase F13 room-enabled candidates)
        Set<String> seenKeys = new HashSet<>(domain.totalCandidates() * 2 + 1);
        for (CandidatePlacement cp : domain.allCandidates()) {
            String key = cp.demandIndex() + ":" + cp.startSlotIndex() + ":" + cp.roomIndex();
            if (!seenKeys.add(key)) {
                issues.add(new CandidateDomainDiagnostic(
                        "DUPLICATE_CANDIDATE", "CON-H13",
                        indexed.assignment(cp.assignmentIndex()).assignmentId(),
                        indexed.classSection(cp.classIndex()).classSectionId(),
                        indexed.subjectId(cp.subjectIndex()),
                        indexed.teacher(cp.teacherIndex()).teacherId(),
                        List.of(indexed.slot(cp.startSlotIndex()).slotId()),
                        true,
                        "Duplicate candidate placement detected."));
            }
        }

        return List.copyOf(issues);
    }

    private static int countMaxDisjointDoubles(CandidateDomain domain, int[] candIndices) {
        List<CandidatePlacement> all = domain.allCandidates();
        Set<Integer> used = new HashSet<>();
        int count = 0;
        // Greedy scan in deterministic ascending slot order is EXACT for interval graphs of uniform length 2!
        for (int ci : candIndices) {
            int[] occ = all.get(ci).occupiedSlotIndices();
            if (!used.contains(occ[0]) && !used.contains(occ[1])) {
                used.add(occ[0]);
                used.add(occ[1]);
                count++;
            }
        }
        return count;
    }
}
