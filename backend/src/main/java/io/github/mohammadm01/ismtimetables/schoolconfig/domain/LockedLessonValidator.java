package io.github.mohammadm01.ismtimetables.schoolconfig.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Pure, framework-independent validator and demand reconciler for CON-H17 locked lessons.
 * <p>
 * Preserves fixed locked occupancy when evaluating {@code maxConsecutivePeriods} (locked
 * teaching slots are NEVER treated as free breaks!) and verifies exact demand conservation:
 * {@code originalSingles = lockedSingles + remainingSingles},
 * {@code originalDoubles = lockedDoubles + remainingDoubles}.
 * <p>
 * Complexity: {@code O(D * S + L)} per reconciliation pass using hash maps.
 */
public final class LockedLessonValidator {

    private LockedLessonValidator() {
    }

    /**
     * Resolves the ordered list of teaching slot IDs occupied by placing a block of
     * {@code durationPeriods} (1 or 2) starting at {@code startSlotId}.
     */
    public static List<SlotRef> resolveOccupiedSlots(
            UUID startSlotId,
            int durationPeriods,
            Map<UUID, SlotRef> slotsById,
            Map<UUID, List<SlotRef>> orderedSlotsByDay
    ) {
        if (durationPeriods != 1 && durationPeriods != 2) {
            throw new IllegalArgumentException("V1.0 locked lesson durationPeriods must be 1 or 2.");
        }
        SlotRef start = slotsById.get(startSlotId);
        if (start == null) {
            throw new IllegalArgumentException("Start time slot does not exist in this academic year.");
        }
        if (!start.workingDay() || start.slotType() != SlotType.TEACHING) {
            throw new IllegalArgumentException("Locked lesson must start on a working-day TEACHING slot.");
        }
        if (durationPeriods == 1) {
            return List.of(start);
        }

        List<SlotRef> daySlots = orderedSlotsByDay.getOrDefault(start.dayId(), List.of());
        int idx = -1;
        for (int i = 0; i < daySlots.size(); i++) {
            if (daySlots.get(i).slotId().equals(startSlotId)) {
                idx = i;
                break;
            }
        }
        if (idx < 0 || idx + 1 >= daySlots.size()) {
            throw new IllegalArgumentException("Double block extends past the end of the working day.");
        }
        SlotRef next = daySlots.get(idx + 1);
        if (!next.workingDay() || !next.dayId().equals(start.dayId())) {
            throw new IllegalArgumentException("Double block cannot cross a working-day boundary.");
        }
        if (next.slotType() != SlotType.TEACHING) {
            throw new IllegalArgumentException("Double block cannot cross a break, recess, lunch, assembly, or blocked slot.");
        }
        if (next.breakGroupNo() != start.breakGroupNo()) {
            throw new IllegalArgumentException("Double block cannot cross a break boundary or clock-time gap.");
        }
        return List.of(start, next);
    }

    /**
     * Computes residual (post-lock) common teaching slots and disjoint double-block capacity
     * for a single {@code (teacher, classSection)} pair, excluding slots already occupied by
     * ANY fixed locked lesson for either that teacher or that class section.
     * <p>
     * Complexity: {@code O(D * S)} time, {@code O(1)} extra space beyond pre-sorted day lists.
     */
    public static ResidualIntersectionResult computeResidualIntersection(
            List<CalendarDaySlots> days,
            Set<UUID> teacherLockedSlots,
            Set<UUID> classLockedSlots,
            Map<UUID, PreferenceType> teacherDayPrefs,
            Map<UUID, PreferenceType> teacherSlotPrefs,
            Map<UUID, String> classDayReasons,
            Map<UUID, String> classSlotReasons,
            TeacherMeta teacherMeta,
            boolean breakResetsConsecutive
    ) {
        if (teacherMeta == null || !teacherMeta.active() || !teacherMeta.teachingEnabled()) {
            return new ResidualIntersectionResult(0, 0, 0);
        }
        int remainingCommonSlots = 0;
        int remainingDisjointDoubles = 0;
        int sumRemainingAssignable = 0;
        int teacherTotalLocked = 0;
        int teacherTotalEligible = 0;
        int minFreeD = teacherMeta.minFreePeriodsPerDay() != null ? teacherMeta.minFreePeriodsPerDay() : 0;

        for (CalendarDaySlots day : days) {
            if (!day.workingDay()) {
                continue;
            }
            List<SlotRef> ordered = new ArrayList<>(day.slots());
            ordered.sort(Comparator.comparingInt(SlotRef::sequenceNo));

            int currentRun = 0;
            Integer prevBg = null;
            int dayTeacherEligible = 0;
            int dayTeacherLocked = 0;
            int dayClassFree = 0;
            int dayRemainingCommon = 0;
            List<TeacherCapacityCalculator.ResidualSlotInput> dpSlots = new ArrayList<>(ordered.size());

            for (SlotRef s : ordered) {
                if (s.slotType() != SlotType.TEACHING) {
                    remainingDisjointDoubles += currentRun / 2;
                    currentRun = 0;
                    prevBg = null;
                    dpSlots.add(new TeacherCapacityCalculator.ResidualSlotInput(
                            s.sequenceNo(), s.breakGroupNo(), s.slotType(), AvailabilityState.UNAVAILABLE, false));
                    continue;
                }
                AvailabilityState tState = TeacherCapacityCalculator.resolveFromMaps(
                        day.dayId(), s.slotId(), teacherDayPrefs, teacherSlotPrefs);
                boolean tOk = tState == AvailabilityState.AVAILABLE || tState == AvailabilityState.PREFERRED;
                boolean tLocked = teacherLockedSlots.contains(s.slotId());
                boolean cLocked = classLockedSlots.contains(s.slotId());
                boolean cUnavail = ClassCapacityCalculator.isEffectivelyUnavailable(
                        day.dayId(), s.slotId(), classDayReasons, classSlotReasons);

                if (tOk) {
                    dayTeacherEligible++;
                }
                if (tLocked) {
                    dayTeacherLocked++;
                }
                if (!cUnavail && !cLocked) {
                    dayClassFree++;
                }

                boolean commonFree = tOk && !tLocked && !cUnavail && !cLocked;
                if (commonFree) {
                    dayRemainingCommon++;
                    if (prevBg != null && prevBg == s.breakGroupNo()) {
                        currentRun++;
                    } else {
                        remainingDisjointDoubles += currentRun / 2;
                        currentRun = 1;
                    }
                    prevBg = s.breakGroupNo();
                    dpSlots.add(new TeacherCapacityCalculator.ResidualSlotInput(
                            s.sequenceNo(), s.breakGroupNo(), SlotType.TEACHING, tState, false));
                } else {
                    remainingDisjointDoubles += currentRun / 2;
                    currentRun = 0;
                    prevBg = null;
                    // For DP feasibility of teacher consecutive runs, a slot locked by THIS teacher
                    // stays fixedOccupied=true even if unavailable to this class!
                    dpSlots.add(new TeacherCapacityCalculator.ResidualSlotInput(
                            s.sequenceNo(), s.breakGroupNo(), SlotType.TEACHING,
                            tLocked ? tState : AvailabilityState.UNAVAILABLE,
                            tLocked));
                }
            }
            remainingDisjointDoubles += currentRun / 2;
            remainingCommonSlots += dayRemainingCommon;
            teacherTotalLocked += dayTeacherLocked;
            teacherTotalEligible += dayTeacherEligible;

            int dpMaxTotal = TeacherCapacityCalculator.maxTotalWithFixedOccupancy(
                    dpSlots, teacherMeta.maxConsecutivePeriods(), breakResetsConsecutive);
            int teacherFreeCap = Math.max(0, dayTeacherEligible - minFreeD);
            int dayTeacherRemCap = dpMaxTotal < dayTeacherLocked
                    ? 0
                    : Math.max(0, Math.min(teacherMeta.maxDailyPeriods(), Math.min(teacherFreeCap, dpMaxTotal)) - dayTeacherLocked);
            sumRemainingAssignable += Math.min(Math.min(dayRemainingCommon, dayClassFree), dayTeacherRemCap);
        }

        int weeklyCapRem = Math.max(0, teacherMeta.maxWeeklyPeriods() - teacherTotalLocked);
        int weeklyFreeCapRem = teacherMeta.minFreePeriodsPerWeek() == null
                ? teacherTotalEligible
                : Math.max(0, teacherTotalEligible - teacherMeta.minFreePeriodsPerWeek() - teacherTotalLocked);
        int maxRemainingAssignable = Math.min(sumRemainingAssignable, Math.min(weeklyCapRem, weeklyFreeCapRem));
        return new ResidualIntersectionResult(remainingCommonSlots, remainingDisjointDoubles, Math.max(0, maxRemainingAssignable));
    }

    public record ResidualIntersectionResult(
            int remainingCommonSlots,
            int remainingDisjointDoubleBlocks,
            int maxRemainingAssignablePeriods
    ) {
    }

    /**
     * Validates a candidate teacher's consecutive-period runs on a single day given a set
     * of locked teaching slot IDs (existing + proposed). Locked slots count as taught, NOT free!
     */
    public static int maxConsecutiveRunWithLocks(
            List<SlotRef> orderedDaySlots,
            Set<UUID> lockedSlotIds,
            boolean breakResetsConsecutive
    ) {
        int current = 0;
        int maxRun = 0;
        for (SlotRef slot : orderedDaySlots) {
            if (slot.slotType() != SlotType.TEACHING) {
                if (breakResetsConsecutive) {
                    current = 0;
                }
                continue;
            }
            if (lockedSlotIds.contains(slot.slotId())) {
                current++;
                maxRun = Math.max(maxRun, current);
            } else {
                current = 0;
            }
        }
        return maxRun;
    }

    /**
     * Reconciles all existing locked lessons across an academic year, detecting invalid locks,
     * collisions, exceeded single/double demand, hard unavailability violations, daily/weekly/
     * consecutive overloads, and computing exact remaining unscheduled demand per assignment.
     */
    public static LockReconciliationResult reconcile(
            List<CalendarDaySlots> days,
            boolean breakResetsConsecutive,
            Map<UUID, AssignmentMeta> assignmentsById,
            Map<UUID, TeacherMeta> teachersById,
            Map<UUID, Map<UUID, PreferenceType>> teacherDayPrefs,
            Map<UUID, Map<UUID, PreferenceType>> teacherSlotPrefs,
            Map<UUID, Map<UUID, String>> classDayReasons,
            Map<UUID, Map<UUID, String>> classSlotReasons,
            Map<String, SubjectSlotPreferenceType> effectiveSubjectSlotPrefs, // key: classId:subjectId:slotId
            List<LockInput> locks
    ) {
        Map<UUID, SlotRef> slotsById = new HashMap<>();
        Map<UUID, List<SlotRef>> orderedSlotsByDay = new HashMap<>();
        for (CalendarDaySlots d : days) {
            List<SlotRef> ordered = new ArrayList<>(d.slots());
            ordered.sort(Comparator.comparingInt(SlotRef::sequenceNo));
            orderedSlotsByDay.put(d.dayId(), ordered);
            for (SlotRef s : ordered) {
                slotsById.put(s.slotId(), s);
            }
        }

        // Count slot collisions across all locks
        Map<String, List<UUID>> classSlotOwners = new HashMap<>();
        Map<String, List<UUID>> teacherSlotOwners = new HashMap<>();
        Map<UUID, Set<UUID>> teacherLockedSlots = new HashMap<>();
        Map<UUID, Map<UUID, Integer>> teacherLockedPerDay = new HashMap<>();
        Map<UUID, Integer> lockedSinglesByAssign = new HashMap<>();
        Map<UUID, Integer> lockedDoublesByAssign = new HashMap<>();

        int totalLockedSingles = 0;
        int totalLockedDoubles = 0;
        int totalLockedPeriods = 0;

        for (LockInput l : locks) {
            for (UUID sid : l.occupiedSlotIds()) {
                SlotRef sr = slotsById.get(sid);
                classSlotOwners.computeIfAbsent(l.classSectionId() + ":" + sid, k -> new ArrayList<>()).add(l.lockId());
                teacherSlotOwners.computeIfAbsent(l.teacherId() + ":" + sid, k -> new ArrayList<>()).add(l.lockId());
                teacherLockedSlots.computeIfAbsent(l.teacherId(), k -> new HashSet<>()).add(sid);
                if (sr != null) {
                    teacherLockedPerDay.computeIfAbsent(l.teacherId(), k -> new HashMap<>())
                            .merge(sr.dayId(), 1, Integer::sum);
                }
            }
            if (l.durationPeriods() == 1) {
                lockedSinglesByAssign.merge(l.teachingAssignmentId(), 1, Integer::sum);
                totalLockedSingles++;
            } else {
                lockedDoublesByAssign.merge(l.teachingAssignmentId(), 1, Integer::sum);
                totalLockedDoubles++;
            }
            totalLockedPeriods += l.durationPeriods();
        }

        int classCollisions = (int) classSlotOwners.values().stream().filter(v -> v.size() > 1).count();
        int teacherCollisions = (int) teacherSlotOwners.values().stream().filter(v -> v.size() > 1).count();

        List<EvaluatedLock> evaluated = new ArrayList<>(locks.size());
        int invalidCount = 0;
        for (LockInput l : locks) {
            List<String> issues = new ArrayList<>();
            AssignmentMeta am = assignmentsById.get(l.teachingAssignmentId());
            TeacherMeta tm = teachersById.get(l.teacherId());
            if (am == null || !am.valid()) {
                issues.add("INVALID_PARENT_ASSIGNMENT");
            } else {
                if (am.requiredSingles() < lockedSinglesByAssign.getOrDefault(l.teachingAssignmentId(), 0)) {
                    issues.add("LOCKED_SINGLES_EXCEED_DEMAND");
                }
                if (am.requiredDoubles() < lockedDoublesByAssign.getOrDefault(l.teachingAssignmentId(), 0)) {
                    issues.add("LOCKED_DOUBLES_EXCEED_DEMAND");
                }
            }
            if (tm == null || !tm.active() || !tm.teachingEnabled()) {
                issues.add("TEACHER_UNAVAILABLE_OR_DISABLED");
            }

            List<SlotRef> expectedSlots = null;
            try {
                expectedSlots = resolveOccupiedSlots(l.startTimeSlotId(), l.durationPeriods(), slotsById, orderedSlotsByDay);
            } catch (IllegalArgumentException ex) {
                issues.add("INVALID_LOCK_CALENDAR_SLOT");
            }

            Map<UUID, PreferenceType> tDays = teacherDayPrefs.getOrDefault(l.teacherId(), Map.of());
            Map<UUID, PreferenceType> tSlots = teacherSlotPrefs.getOrDefault(l.teacherId(), Map.of());
            Map<UUID, String> cDays = classDayReasons.getOrDefault(l.classSectionId(), Map.of());
            Map<UUID, String> cSlots = classSlotReasons.getOrDefault(l.classSectionId(), Map.of());

            for (UUID sid : l.occupiedSlotIds()) {
                SlotRef sr = slotsById.get(sid);
                if (sr == null || !sr.workingDay() || sr.slotType() != SlotType.TEACHING) {
                    issues.add("NON_TEACHING_OR_MISSING_SLOT");
                    continue;
                }
                if (classSlotOwners.getOrDefault(l.classSectionId() + ":" + sid, List.of()).size() > 1) {
                    issues.add("CLASS_SLOT_COLLISION");
                }
                if (teacherSlotOwners.getOrDefault(l.teacherId() + ":" + sid, List.of()).size() > 1) {
                    issues.add("TEACHER_SLOT_COLLISION");
                }
                AvailabilityState ts = TeacherCapacityCalculator.resolveFromMaps(sr.dayId(), sid, tDays, tSlots);
                if (ts == AvailabilityState.UNAVAILABLE || ts == AvailabilityState.ADMIN_FREE_REQUIRED) {
                    issues.add(ts == AvailabilityState.ADMIN_FREE_REQUIRED ? "PRINCIPAL_ADMIN_FREE" : "TEACHER_HARD_UNAVAILABLE");
                }
                if (ClassCapacityCalculator.isEffectivelyUnavailable(sr.dayId(), sid, cDays, cSlots)) {
                    issues.add("CLASS_UNAVAILABLE");
                }
                if (am != null && effectiveSubjectSlotPrefs.get(am.classSectionId() + ":" + am.subjectId() + ":" + sid)
                        == SubjectSlotPreferenceType.PROHIBITED) {
                    issues.add("SUBJECT_SLOT_PROHIBITED");
                }
                if (tm != null && tm.policyConfigured()) {
                    int dayLocked = teacherLockedPerDay.getOrDefault(l.teacherId(), Map.of()).getOrDefault(sr.dayId(), 0);
                    if (dayLocked > tm.maxDailyPeriods()) {
                        issues.add("LOCKED_EXCEEDS_TEACHER_DAILY_CAP");
                    }
                    int eligibleOnDay = 0;
                    for (SlotRef ds : orderedSlotsByDay.getOrDefault(sr.dayId(), List.of())) {
                        if (ds.slotType() == SlotType.TEACHING) {
                            AvailabilityState sState = TeacherCapacityCalculator.resolveFromMaps(sr.dayId(), ds.slotId(), tDays, tSlots);
                            if (sState == AvailabilityState.AVAILABLE || sState == AvailabilityState.PREFERRED) {
                                eligibleOnDay++;
                            }
                        }
                    }
                    int minFreeD = tm.minFreePeriodsPerDay() != null ? tm.minFreePeriodsPerDay() : 0;
                    if (dayLocked > Math.max(0, eligibleOnDay - minFreeD)) {
                        issues.add("LOCKED_VIOLATES_MIN_FREE_PER_DAY");
                    }
                    if (tm.maxConsecutivePeriods() != null) {
                        int maxRun = maxConsecutiveRunWithLocks(
                                orderedSlotsByDay.getOrDefault(sr.dayId(), List.of()),
                                teacherLockedSlots.getOrDefault(l.teacherId(), Set.of()),
                                breakResetsConsecutive
                        );
                        if (maxRun > tm.maxConsecutivePeriods()) {
                            issues.add("LOCKED_EXCEEDS_MAX_CONSECUTIVE");
                        }
                    }
                }
            }
            if (expectedSlots != null && expectedSlots.size() != l.occupiedSlotIds().size()) {
                issues.add("INCOMPLETE_BLOCK_OCCUPANCY");
            }
            if (tm != null && tm.policyConfigured()) {
                int totalT = teacherLockedSlots.getOrDefault(l.teacherId(), Set.of()).size();
                if (totalT > tm.maxWeeklyPeriods()) {
                    issues.add("LOCKED_EXCEEDS_TEACHER_WEEKLY_CAP");
                }
                if (tm.minFreePeriodsPerWeek() != null) {
                    int eligibleWeek = 0;
                    for (CalendarDaySlots d : days) {
                        if (!d.workingDay()) continue;
                        for (SlotRef ds : d.slots()) {
                            if (ds.slotType() == SlotType.TEACHING) {
                                AvailabilityState sState = TeacherCapacityCalculator.resolveFromMaps(d.dayId(), ds.slotId(), tDays, tSlots);
                                if (sState == AvailabilityState.AVAILABLE || sState == AvailabilityState.PREFERRED) {
                                    eligibleWeek++;
                                }
                            }
                        }
                    }
                    if (totalT > Math.max(0, eligibleWeek - tm.minFreePeriodsPerWeek())) {
                        issues.add("LOCKED_VIOLATES_MIN_FREE_PER_WEEK");
                    }
                }
            }

            List<String> distinctIssues = issues.stream().distinct().toList();
            boolean valid = distinctIssues.isEmpty();
            if (!valid) {
                invalidCount++;
            }
            evaluated.add(new EvaluatedLock(l.lockId(), l.teachingAssignmentId(), l.classSectionId(),
                    l.teacherId(), l.startTimeSlotId(), l.durationPeriods(), l.occupiedSlotIds(),
                    valid, distinctIssues));
        }

        // Per-assignment remaining unscheduled demand
        Map<UUID, AssignmentDemandBalance> balances = new HashMap<>();
        int totalRemainingPeriods = 0;
        for (AssignmentMeta am : assignmentsById.values()) {
            int ls = lockedSinglesByAssign.getOrDefault(am.assignmentId(), 0);
            int ld = lockedDoublesByAssign.getOrDefault(am.assignmentId(), 0);
            int rs = Math.max(0, am.requiredSingles() - ls);
            int rd = Math.max(0, am.requiredDoubles() - ld);
            int lp = ls + (2 * ld);
            int rp = rs + (2 * rd);
            totalRemainingPeriods += rp;
            balances.put(am.assignmentId(), new AssignmentDemandBalance(
                    am.assignmentId(), am.requiredSingles(), am.requiredDoubles(),
                    ls, ld, lp, rs, rd, rp
            ));
        }

        return new LockReconciliationResult(
                locks.size(), totalLockedSingles, totalLockedDoubles, totalLockedPeriods,
                totalRemainingPeriods, invalidCount, classCollisions, teacherCollisions,
                evaluated, balances
        );
    }

    public record SlotRef(UUID slotId, UUID dayId, int dayOfWeek, boolean workingDay,
                          int sequenceNo, int breakGroupNo, SlotType slotType) {
    }

    public record CalendarDaySlots(UUID dayId, int dayOfWeek, boolean workingDay, List<SlotRef> slots) {
    }

    public record AssignmentMeta(UUID assignmentId, UUID classSectionId, UUID subjectId, UUID teacherId,
                                 int requiredSingles, int requiredDoubles, boolean valid) {
    }

    public record TeacherMeta(UUID teacherId, boolean active, boolean policyConfigured, boolean teachingEnabled,
                              int maxDailyPeriods, int maxWeeklyPeriods, Integer minFreePeriodsPerDay,
                              Integer minFreePeriodsPerWeek, Integer maxConsecutivePeriods) {
    }

    public record LockInput(UUID lockId, UUID teachingAssignmentId, UUID classSectionId, UUID teacherId,
                            UUID startTimeSlotId, int durationPeriods, List<UUID> occupiedSlotIds) {
    }

    public record EvaluatedLock(UUID lockId, UUID teachingAssignmentId, UUID classSectionId, UUID teacherId,
                                UUID startTimeSlotId, int durationPeriods, List<UUID> occupiedSlotIds,
                                boolean valid, List<String> issues) {
    }

    public record AssignmentDemandBalance(UUID assignmentId, int requiredSingles, int requiredDoubles,
                                          int lockedSingles, int lockedDoubles, int lockedPeriods,
                                          int remainingSingles, int remainingDoubles, int remainingPeriods) {
    }

    public record LockReconciliationResult(int lockedLessonCount, int lockedSingleCount, int lockedDoubleBlockCount,
                                           int totalLockedPeriods, int totalRemainingPeriods, int invalidLockCount,
                                           int classCollisionCount, int teacherCollisionCount,
                                           List<EvaluatedLock> evaluatedLocks,
                                           Map<UUID, AssignmentDemandBalance> demandByAssignment) {
    }
}
