package io.github.mohammadm01.ismtimetables.scheduler.domain;

import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.AssignmentSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.ClassSectionSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.LockedPlacementSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.SubjectSlotPref;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.SubjectSlotPrefSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TeacherSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TimeSlotSpec;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Test-side independent schedule verifier (ZERO OR-Tools imports, zero reuse of solver vars).
 * <p>
 * Note: This is a Phase 15.1 verification harness — the full production independent validator
 * module belongs to Phase 15.4.
 */
public final class IndependentTestScheduleVerifier {

    private IndependentTestScheduleVerifier() {
    }

    public static List<String> verify(SchedulingProblem problem, List<ScheduledLesson> lessons) {
        List<String> violations = new ArrayList<>();

        Map<UUID, TimeSlotSpec> slotById = new HashMap<>();
        Map<UUID, List<TimeSlotSpec>> slotsByDay = new HashMap<>();
        for (TimeSlotSpec s : problem.teachingSlots()) {
            slotById.put(s.slotId(), s);
            slotsByDay.computeIfAbsent(s.dayId(), k -> new ArrayList<>()).add(s);
        }
        for (List<TimeSlotSpec> ds : slotsByDay.values()) {
            ds.sort(Comparator.comparingInt(TimeSlotSpec::sequenceNo));
        }

        Map<UUID, TeacherSpec> teacherById = new HashMap<>();
        for (TeacherSpec t : problem.teachers()) teacherById.put(t.teacherId(), t);
        Map<UUID, ClassSectionSpec> classById = new HashMap<>();
        for (ClassSectionSpec c : problem.classes()) classById.put(c.classSectionId(), c);
        Map<UUID, AssignmentSpec> assignById = new HashMap<>();
        for (AssignmentSpec a : problem.assignments()) assignById.put(a.assignmentId(), a);

        Set<String> prohibited = new HashSet<>();
        for (SubjectSlotPrefSpec sp : problem.subjectSlotPreferences()) {
            if (sp.preference() == SubjectSlotPref.PROHIBITED) {
                prohibited.add(sp.classSectionId() + ":" + sp.subjectId() + ":" + sp.timeSlotId());
            }
        }

        // Track occupancy, block counts, daily/weekly loads, subject daily periods & distinct days
        Map<String, List<ScheduledLesson>> teacherSlotOcc = new HashMap<>();
        Map<String, List<ScheduledLesson>> classSlotOcc = new HashMap<>();
        Map<UUID, Integer> singleCountByAssign = new HashMap<>();
        Map<UUID, Integer> doubleCountByAssign = new HashMap<>();
        Map<UUID, Set<UUID>> teacherOccupiedSlots = new HashMap<>();
        Map<String, Integer> subjectPeriodsByAssignDay = new HashMap<>();
        Map<UUID, Set<UUID>> subjectDaysByAssign = new HashMap<>();

        for (ScheduledLesson l : lessons) {
            AssignmentSpec as = assignById.get(l.assignmentId());
            if (as == null) {
                violations.add("UNKNOWN_ASSIGNMENT:" + l.assignmentId());
                continue;
            }
            if (!teacherById.containsKey(l.teacherId()) || !l.teacherId().equals(as.teacherId())) {
                violations.add("INVALID_TEACHER:" + l.assignmentId());
                continue;
            }
            if (!classById.containsKey(l.classSectionId()) || !l.classSectionId().equals(as.classSectionId())) {
                violations.add("INVALID_CLASS:" + l.assignmentId());
                continue;
            }
            if (!l.subjectId().equals(as.subjectId())) {
                violations.add("INVALID_SUBJECT:" + l.assignmentId());
            }
            if (l.occupiedSlotIds().size() != l.durationPeriods() || (l.durationPeriods() != 1 && l.durationPeriods() != 2)) {
                violations.add("INVALID_DURATION:" + l.assignmentId());
                continue;
            }

            if (l.durationPeriods() == 1) singleCountByAssign.merge(l.assignmentId(), 1, Integer::sum);
            else doubleCountByAssign.merge(l.assignmentId(), 1, Integer::sum);

            TeacherSpec ts = teacherById.get(l.teacherId());
            ClassSectionSpec cs = classById.get(l.classSectionId());

            TimeSlotSpec first = slotById.get(l.occupiedSlotIds().get(0));
            if (first == null) {
                violations.add("UNKNOWN_SLOT:" + l.occupiedSlotIds().get(0));
                continue;
            }
            if (!first.dayId().equals(l.dayId())) {
                violations.add("DAY_ID_MISMATCH:" + l.assignmentId());
            }

            // Double block continuity, break/clock-gap, and day boundary check (independent of breakResetsConsecutive!)
            if (l.durationPeriods() == 2) {
                TimeSlotSpec second = slotById.get(l.occupiedSlotIds().get(1));
                if (second == null) {
                    violations.add("UNKNOWN_SLOT:" + l.occupiedSlotIds().get(1));
                    continue;
                }
                List<TimeSlotSpec> dayList = slotsByDay.getOrDefault(first.dayId(), List.of());
                int i0 = dayList.indexOf(first);
                if (!first.dayId().equals(second.dayId())
                        || first.breakGroupNo() != second.breakGroupNo()
                        || !first.adjacentToNextTeachingSlot()
                        || i0 < 0 || i0 + 1 >= dayList.size()
                        || !dayList.get(i0 + 1).slotId().equals(second.slotId())) {
                    violations.add("BROKEN_DOUBLE_ADJACENCY:" + l.assignmentId());
                }
            }

            for (UUID sid : l.occupiedSlotIds()) {
                TimeSlotSpec spec = slotById.get(sid);
                if (spec == null) {
                    violations.add("UNKNOWN_SLOT:" + sid);
                    continue;
                }
                if (ts.hardBlockedSlotIds().contains(sid) || ts.adminFreeSlotIds().contains(sid)) {
                    violations.add("TEACHER_HARD_BLOCKED:" + l.teacherId() + ":" + sid);
                }
                if (cs.unavailableSlotIds().contains(sid)) {
                    violations.add("CLASS_UNAVAILABLE:" + l.classSectionId() + ":" + sid);
                }
                if (prohibited.contains(l.classSectionId() + ":" + l.subjectId() + ":" + sid)) {
                    violations.add("SUBJECT_PROHIBITED:" + l.assignmentId() + ":" + sid);
                }
                teacherSlotOcc.computeIfAbsent(l.teacherId() + ":" + sid, k -> new ArrayList<>()).add(l);
                classSlotOcc.computeIfAbsent(l.classSectionId() + ":" + sid, k -> new ArrayList<>()).add(l);
                teacherOccupiedSlots.computeIfAbsent(l.teacherId(), k -> new HashSet<>()).add(sid);
            }

            subjectPeriodsByAssignDay.merge(l.assignmentId() + ":" + first.dayId(), l.durationPeriods(), Integer::sum);
            subjectDaysByAssign.computeIfAbsent(l.assignmentId(), k -> new HashSet<>()).add(first.dayId());
        }

        // Collisions
        teacherSlotOcc.forEach((k, list) -> {
            if (list.size() > 1) violations.add("TEACHER_COLLISION:" + k);
        });
        classSlotOcc.forEach((k, list) -> {
            if (list.size() > 1) violations.add("CLASS_COLLISION:" + k);
        });

        // Exact demand fulfillment (singles & doubles separately!)
        for (AssignmentSpec as : problem.assignments()) {
            int gs = singleCountByAssign.getOrDefault(as.assignmentId(), 0);
            int gd = doubleCountByAssign.getOrDefault(as.assignmentId(), 0);
            if (gs != as.requiredSingles()) {
                violations.add("SINGLE_DEMAND_MISMATCH:" + as.assignmentId() + ":" + gs + "!=" + as.requiredSingles());
            }
            if (gd != as.requiredDoubles()) {
                violations.add("DOUBLE_DEMAND_MISMATCH:" + as.assignmentId() + ":" + gd + "!=" + as.requiredDoubles());
            }
            if (as.dailyMaxPeriods() != null) {
                for (UUID dId : slotsByDay.keySet()) {
                    int pCount = subjectPeriodsByAssignDay.getOrDefault(as.assignmentId() + ":" + dId, 0);
                    if (pCount > as.dailyMaxPeriods()) {
                        violations.add("SUBJECT_DAILY_MAX:" + as.assignmentId() + ":" + pCount + ">" + as.dailyMaxPeriods());
                    }
                }
            }
            if (as.minDistinctDays() != null && as.minDistinctDays() > 0) {
                int usedDays = subjectDaysByAssign.getOrDefault(as.assignmentId(), Set.of()).size();
                if (usedDays < as.minDistinctDays()) {
                    violations.add("SUBJECT_MIN_DISTINCT_DAYS:" + as.assignmentId() + ":" + usedDays + "<" + as.minDistinctDays());
                }
            }
        }

        // Locked lesson exact preservation
        for (LockedPlacementSpec lp : problem.lockedPlacements()) {
            long matches = lessons.stream()
                    .filter(l -> l.locked()
                            && l.assignmentId().equals(lp.assignmentId())
                            && l.teacherId().equals(lp.teacherId())
                            && l.classSectionId().equals(lp.classSectionId())
                            && l.durationPeriods() == lp.durationPeriods()
                            && l.occupiedSlotIds().equals(lp.occupiedSlotIds()))
                    .count();
            if (matches != 1) {
                violations.add("LOCKED_LESSON_NOT_PRESERVED:" + lp.lockId() + ":matches=" + matches);
            }
        }

        // Teacher & principal workload limits (daily, weekly, exact, minFree, maxConsecutive)
        for (TeacherSpec ts : problem.teachers()) {
            Set<UUID> occ = teacherOccupiedSlots.getOrDefault(ts.teacherId(), Set.of());
            if (occ.size() > ts.maxWeeklyPeriods()) {
                violations.add("TEACHER_WEEKLY_MAX:" + ts.teacherId() + ":" + occ.size() + ">" + ts.maxWeeklyPeriods());
            }
            if (ts.exactWeeklyTarget() != null && occ.size() != ts.exactWeeklyTarget()) {
                violations.add("TEACHER_EXACT_TARGET:" + ts.teacherId() + ":" + occ.size() + "!=" + ts.exactWeeklyTarget());
            }
            int eligibleWeek = 0;
            for (TimeSlotSpec s : problem.teachingSlots()) {
                if (!ts.hardBlockedSlotIds().contains(s.slotId()) && !ts.adminFreeSlotIds().contains(s.slotId())) {
                    eligibleWeek++;
                }
            }
            int minFreeW = ts.minFreePeriodsPerWeek() != null ? ts.minFreePeriodsPerWeek() : 0;
            if (occ.size() > Math.max(0, eligibleWeek - minFreeW)) {
                violations.add("TEACHER_WEEKLY_FREE:" + ts.teacherId());
            }
            int minFreeD = ts.minFreePeriodsPerDay() != null ? ts.minFreePeriodsPerDay() : 0;
            for (Map.Entry<UUID, List<TimeSlotSpec>> entry : slotsByDay.entrySet()) {
                int dayLoad = 0;
                int dayEligible = 0;
                int run = 0;
                Integer prevBg = null;
                for (TimeSlotSpec s : entry.getValue()) {
                    if (!ts.hardBlockedSlotIds().contains(s.slotId()) && !ts.adminFreeSlotIds().contains(s.slotId())) {
                        dayEligible++;
                    }
                    if (problem.breakResetsConsecutive() && prevBg != null && prevBg != s.breakGroupNo()) {
                        run = 0;
                    }
                    if (occ.contains(s.slotId())) {
                        dayLoad++;
                        run++;
                        if (ts.maxConsecutivePeriods() != null && run > ts.maxConsecutivePeriods()) {
                            violations.add("TEACHER_MAX_CONSECUTIVE:" + ts.teacherId() + ":run=" + run);
                        }
                    } else {
                        run = 0;
                    }
                    prevBg = s.breakGroupNo();
                }
                if (dayLoad > ts.maxDailyPeriods()) {
                    violations.add("TEACHER_DAILY_MAX:" + ts.teacherId() + ":" + dayLoad + ">" + ts.maxDailyPeriods());
                }
                if (dayLoad > Math.max(0, dayEligible - minFreeD)) {
                    violations.add("TEACHER_DAILY_FREE:" + ts.teacherId());
                }
            }
        }

        // Exact total period conservation check
        int expectedPeriods = problem.assignments().stream().mapToInt(AssignmentSpec::requiredWeeklyPeriods).sum();
        int actualPeriods = lessons.stream().mapToInt(ScheduledLesson::durationPeriods).sum();
        if (actualPeriods != expectedPeriods) {
            violations.add("TOTAL_PERIOD_MISMATCH:" + actualPeriods + "!=" + expectedPeriods);
        }

        return List.copyOf(violations);
    }
}
