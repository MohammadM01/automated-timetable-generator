package io.github.mohammadm01.ismtimetables.solverpoc.validation;

import io.github.mohammadm01.ismtimetables.solverpoc.model.DomainModels.*;

import java.util.*;

/**
 * Pre-generation structural & aggregate capacity validator (zero OR-Tools imports).
 * Passing pre-validation is a necessary condition only — it does NOT prove global feasibility.
 */
public final class PreGenerationValidator {

    public ValidationResult validate(SchedulingProblem problem) {
        List<ConstraintViolation> violations = new ArrayList<>();

        Map<String, TimeSlot> slots = indexUnique(
            problem.timeSlots(), TimeSlot::id, "DUPLICATE_TIME_SLOT_ID", "CON-H19", violations);
        Map<String, Teacher> teachers = indexUnique(
            problem.teachers(), Teacher::id, "DUPLICATE_TEACHER_ID", "BR-004", violations);
        Map<String, ClassSection> classes = indexUnique(
            problem.classSections(), ClassSection::id, "DUPLICATE_CLASS_ID", "BR-004", violations);
        Map<String, Subject> subjects = indexUnique(
            problem.subjects(), Subject::id, "DUPLICATE_SUBJECT_ID", "BR-004", violations);
        Map<String, TeachingAssignment> assignments = indexUnique(
            problem.assignments(), TeachingAssignment::id, "DUPLICATE_ASSIGNMENT_ID", "CON-H18", violations);
        indexUnique(problem.lockedLessons(), LockedLesson::id, "DUPLICATE_LOCK_ID", "CON-H17", violations);

        List<TimeSlot> teachingSlots = slots.values().stream()
            .filter(TimeSlot::isTeaching)
            .sorted(Comparator.comparingInt(TimeSlot::dayOfWeek).thenComparingInt(TimeSlot::sequenceNo))
            .toList();

        Set<Integer> workingDays = new TreeSet<>();
        Map<Integer, List<TimeSlot>> teachingByDay = new TreeMap<>();
        for (TimeSlot ts : teachingSlots) {
            workingDays.add(ts.dayOfWeek());
            teachingByDay.computeIfAbsent(ts.dayOfWeek(), k -> new ArrayList<>()).add(ts);
            if (ts.teachingSequenceNo() == null || ts.teachingSequenceNo() < 1) {
                violations.add(err("INVALID_TIME_SLOT", "CON-H19", ts.id(),
                    "Teaching slot must have positive teachingSequenceNo: " + ts.id()));
            }
        }

        // Check teacher policies & bounds
        for (Teacher t : teachers.values()) {
            TeacherWorkload w = t.workload();
            if (w.maxDailyPeriods() < 0 || w.maxWeeklyPeriods() < 0) {
                violations.add(err("INVALID_WORKLOAD_LIMIT", "CON-H05", t.id(),
                    t.displayName() + " has negative daily or weekly limit"));
            }
            if (w.minFreeTeachingPerDay() != null && w.minFreeTeachingPerDay() < 0) {
                violations.add(err("INVALID_WORKLOAD_LIMIT", "CON-H11", t.id(),
                    t.displayName() + " has negative minFreeTeachingPerDay"));
            }
            if (w.maxConsecutivePeriods() != null && w.maxConsecutivePeriods() < 1) {
                violations.add(err("INVALID_WORKLOAD_LIMIT", "CON-H12", t.id(),
                    t.displayName() + " maxConsecutivePeriods must be >= 1"));
            }
            for (String sid : t.unavailableSlotIds()) {
                if (!slots.containsKey(sid)) {
                    violations.add(err("UNKNOWN_TIME_SLOT_REF", "CON-H09", t.id(),
                        t.displayName() + " references unknown unavailable slot: " + sid));
                }
            }
        }

        // Check class demand vs open teaching slots & teacher demand vs weekly/daily bounds
        Map<String, Integer> classDemand = new HashMap<>();
        Map<String, Integer> teacherDemand = new HashMap<>();
        for (TeachingAssignment a : assignments.values()) {
            ClassSection cls = classes.get(a.classSectionId());
            Teacher teacher = teachers.get(a.teacherId());
            Subject subj = subjects.get(a.subjectId());

            if (cls == null) {
                violations.add(err("MISSING_CLASS_REF", "CON-H18", a.id(),
                    "Assignment references missing class: " + a.classSectionId()));
            }
            if (teacher == null) {
                violations.add(err("MISSING_TEACHER_REF", "CON-H18", a.id(),
                    "Assignment references missing teacher: " + a.teacherId()));
            }
            if (subj == null) {
                violations.add(err("MISSING_SUBJECT_REF", "CON-H18", a.id(),
                    "Assignment references missing subject: " + a.subjectId()));
            }
            if (a.weeklyPeriods() < 0) {
                violations.add(err("NEGATIVE_WEEKLY_REQUIREMENT", "CON-H04", a.id(),
                    "Assignment weeklyPeriods cannot be negative: " + a.weeklyPeriods()));
                continue;
            }
            if (a.weeklyPeriods() > 0 && a.blocks().isEmpty()) {
                violations.add(err("MISSING_LESSON_BLOCKS", "CON-H13", a.id(),
                    "Positive weeklyPeriods requires explicit block decomposition"));
            }

            int blockSum = 0;
            for (LessonBlock b : a.blocks()) {
                if (b.durationPeriods() < 1 || b.durationPeriods() > 3 || b.count() < 1) {
                    violations.add(err("INVALID_LESSON_BLOCK", "CON-H13", a.id(),
                        "Invalid block spec: duration=" + b.durationPeriods() + ", count=" + b.count()));
                }
                blockSum += b.totalPeriods();
            }
            if (blockSum != a.weeklyPeriods()) {
                violations.add(err("BLOCK_SUM_MISMATCH", "CON-H13", a.id(),
                    "Block sum (" + blockSum + ") does not equal weeklyPeriods (" + a.weeklyPeriods() + ")"));
            }

            // Check that at least one valid contiguous start slot exists for every multi-period block
            if (cls != null && teacher != null) {
                for (LessonBlock b : a.blocks()) {
                    if (b.durationPeriods() > 1) {
                        boolean anyStart = findAnyValidStart(teachingByDay, cls, teacher, b.durationPeriods());
                        if (!anyStart) {
                            violations.add(err("NO_VALID_BLOCK_SLOT", "CON-H15", a.id(),
                                "No contiguous " + b.durationPeriods() + "-period slot exists for "
                                    + cls.displayName() + " / " + teacher.displayName()));
                        }
                    }
                }
            }

            classDemand.merge(a.classSectionId(), a.weeklyPeriods(), Integer::sum);
            teacherDemand.merge(a.teacherId(), a.weeklyPeriods(), Integer::sum);
        }

        for (ClassSection cls : classes.values()) {
            long openSlots = teachingSlots.stream()
                .filter(ts -> !cls.blockedSlotIds().contains(ts.id()))
                .count();
            int demand = classDemand.getOrDefault(cls.id(), 0);
            if (demand > openSlots) {
                violations.add(err("CLASS_CAPACITY_EXCEEDED", "CON-H04", cls.id(),
                    cls.displayName() + " requires " + demand + " periods but has only " + openSlots + " open teaching slots"));
            }
        }

        for (Teacher t : teachers.values()) {
            int demand = teacherDemand.getOrDefault(t.id(), 0);
            TeacherWorkload w = t.workload();
            String codePrefix = w.principalProfile() ? "PRINCIPAL" : "TEACHER";
            if (demand > w.maxWeeklyPeriods()) {
                violations.add(err(codePrefix + "_WEEKLY_CAPACITY_EXCEEDED",
                    w.principalProfile() ? "CON-H07" : "CON-H06", t.id(),
                    t.displayName() + " requires " + demand + " periods but has a weekly maximum of " + w.maxWeeklyPeriods()));
            }
            int dailyAchievable = 0;
            int minFreeDay = w.minFreeTeachingPerDay() == null ? 0 : w.minFreeTeachingPerDay();
            for (int day : workingDays) {
                int openDay = (int) teachingByDay.get(day).stream()
                    .filter(ts -> !t.unavailableSlotIds().contains(ts.id()))
                    .count();
                int dayCap = Math.min(w.maxDailyPeriods(), Math.max(0, openDay - minFreeDay));
                dailyAchievable += dayCap;
            }
            if (demand > dailyAchievable) {
                violations.add(err(codePrefix + "_DAILY_UPPER_BOUND_EXCEEDED",
                    w.principalProfile() ? "CON-H07" : "CON-H05", t.id(),
                    t.displayName() + " requires " + demand + " periods but daily/free-period limits allow at most " + dailyAchievable));
            }
        }

        // Validate locked lessons & detect direct lock collisions
        Map<String, String> lockTeacherSlot = new HashMap<>();
        Map<String, String> lockClassSlot = new HashMap<>();
        for (LockedLesson lock : problem.lockedLessons()) {
            TeachingAssignment a = assignments.get(lock.assignmentId());
            if (a == null) {
                violations.add(err("INVALID_LOCK_ASSIGNMENT", "CON-H17", lock.id(),
                    "Locked lesson references missing assignment: " + lock.assignmentId()));
                continue;
            }
            TimeSlot start = slots.get(lock.startSlotId());
            if (start == null || !start.isTeaching()) {
                violations.add(err("INVALID_LOCK_SLOT", "CON-H17", lock.id(),
                    "Locked lesson references missing or non-teaching slot: " + lock.startSlotId()));
                continue;
            }
            List<TimeSlot> span = resolveContiguousSpan(teachingByDay.getOrDefault(start.dayOfWeek(), List.of()), start, lock.durationPeriods());
            if (span.size() != lock.durationPeriods()) {
                violations.add(err("INVALID_LOCK_BLOCK_BOUNDARY", "CON-H15", lock.id(),
                    "Locked lesson " + lock.id() + " crosses day or break boundary"));
                continue;
            }
            Teacher t = teachers.get(a.teacherId());
            ClassSection cls = classes.get(a.classSectionId());
            for (TimeSlot occ : span) {
                if (t != null && t.unavailableSlotIds().contains(occ.id())) {
                    violations.add(err("LOCK_CONFLICTS_TEACHER_UNAVAILABILITY", "CON-H17", lock.id(),
                        "Locked lesson places unavailable teacher " + t.displayName() + " at " + occ.id()));
                }
                if (cls != null && cls.blockedSlotIds().contains(occ.id())) {
                    violations.add(err("LOCK_CONFLICTS_CLASS_BLOCK", "CON-H17", lock.id(),
                        "Locked lesson places class " + cls.displayName() + " in blocked slot " + occ.id()));
                }
                String tk = a.teacherId() + "|" + occ.id();
                String existingT = lockTeacherSlot.putIfAbsent(tk, lock.id());
                if (existingT != null) {
                    violations.add(err("CONFLICTING_LOCK_TEACHER", "CON-H17", lock.id(),
                        "Teacher lock collision at " + occ.id() + " between " + existingT + " and " + lock.id()));
                }
                String ck = a.classSectionId() + "|" + occ.id();
                String existingC = lockClassSlot.putIfAbsent(ck, lock.id());
                if (existingC != null) {
                    violations.add(err("CONFLICTING_LOCK_CLASS", "CON-H17", lock.id(),
                        "Class lock collision at " + occ.id() + " between " + existingC + " and " + lock.id()));
                }
            }
        }

        return ValidationResult.fromViolations(violations);
    }

    public static List<TimeSlot> resolveContiguousSpan(List<TimeSlot> dayTeachingSlots, TimeSlot start, int duration) {
        int idx = -1;
        for (int i = 0; i < dayTeachingSlots.size(); i++) {
            if (dayTeachingSlots.get(i).id().equals(start.id())) {
                idx = i;
                break;
            }
        }
        if (idx < 0 || idx + duration > dayTeachingSlots.size()) {
            return List.of();
        }
        List<TimeSlot> span = new ArrayList<>(duration);
        span.add(dayTeachingSlots.get(idx));
        for (int offset = 1; offset < duration; offset++) {
            TimeSlot prev = dayTeachingSlots.get(idx + offset - 1);
            TimeSlot curr = dayTeachingSlots.get(idx + offset);
            if (curr.dayOfWeek() != prev.dayOfWeek()
                || curr.breakGroupNo() != prev.breakGroupNo()
                || curr.teachingSequenceNo() == null
                || prev.teachingSequenceNo() == null
                || curr.teachingSequenceNo() != prev.teachingSequenceNo() + 1) {
                return List.of();
            }
            span.add(curr);
        }
        return span;
    }

    private boolean findAnyValidStart(
        Map<Integer, List<TimeSlot>> teachingByDay, ClassSection cls, Teacher t, int duration
    ) {
        for (List<TimeSlot> daySlots : teachingByDay.values()) {
            for (TimeSlot start : daySlots) {
                List<TimeSlot> span = resolveContiguousSpan(daySlots, start, duration);
                if (span.size() == duration) {
                    boolean blocked = span.stream().anyMatch(
                        s -> cls.blockedSlotIds().contains(s.id()) || t.unavailableSlotIds().contains(s.id()));
                    if (!blocked) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private <T> Map<String, T> indexUnique(
        List<T> items, java.util.function.Function<T, String> idFn,
        String dupCode, String ref, List<ConstraintViolation> violations
    ) {
        Map<String, T> map = new LinkedHashMap<>();
        for (T item : items) {
            String id = idFn.apply(item);
            if (map.putIfAbsent(id, item) != null) {
                violations.add(err(dupCode, ref, id, "Duplicate identifier: " + id));
            }
        }
        return map;
    }

    private static ConstraintViolation err(String code, String ref, String entity, String msg) {
        return new ConstraintViolation(code, ref, ViolationSeverity.ERROR, entity, msg);
    }
}
