package io.github.mohammadm01.ismtimetables.solverpoc.validation;

import io.github.mohammadm01.ismtimetables.solverpoc.model.DomainModels.*;

import java.util.*;

/**
 * Completely independent deterministic hard-constraint & occupancy validator.
 * ZERO imports from Google OR-Tools — never trusts solver status or shares model-builder logic.
 */
public final class IndependentScheduleValidator implements ScheduleValidator {

    @Override
    public ValidationResult validate(SchedulingProblem problem, SchedulingCandidate candidate) {
        List<ConstraintViolation> violations = new ArrayList<>();

        Map<String, TimeSlot> slotsById = new HashMap<>();
        Map<Integer, List<TimeSlot>> teachingByDay = new TreeMap<>();
        for (TimeSlot ts : problem.timeSlots()) {
            slotsById.put(ts.id(), ts);
            if (ts.isTeaching()) {
                teachingByDay.computeIfAbsent(ts.dayOfWeek(), k -> new ArrayList<>()).add(ts);
            }
        }
        for (List<TimeSlot> list : teachingByDay.values()) {
            list.sort(Comparator.comparingInt(TimeSlot::sequenceNo));
        }

        Map<String, Teacher> teachersById = new HashMap<>();
        problem.teachers().forEach(t -> teachersById.put(t.id(), t));
        Map<String, ClassSection> classesById = new HashMap<>();
        problem.classSections().forEach(c -> classesById.put(c.id(), c));
        Map<String, Subject> subjectsById = new HashMap<>();
        problem.subjects().forEach(s -> subjectsById.put(s.id(), s));
        Map<String, TeachingAssignment> assignmentsById = new HashMap<>();
        problem.assignments().forEach(a -> assignmentsById.put(a.id(), a));

        Map<String, String> teacherSlotOwner = new HashMap<>();
        Map<String, String> classSlotOwner = new HashMap<>();
        Map<String, Integer> assignmentPeriods = new HashMap<>();
        Map<String, Map<Integer, Integer>> assignmentBlockCounts = new HashMap<>();
        Map<String, Map<Integer, Set<Integer>>> teacherDayTeachingSeqs = new HashMap<>();
        Map<String, Map<Integer, Set<Integer>>> teacherDayBreakGroups = new HashMap<>();
        Map<String, Set<String>> teacherAllSlots = new HashMap<>();

        for (ScheduledLesson lesson : candidate.lessons()) {
            TeachingAssignment a = assignmentsById.get(lesson.assignmentId());
            if (a == null) {
                violations.add(err("UNKNOWN_ASSIGNMENT_REF", "CON-H18", lesson.assignmentId(),
                    "Lesson references unknown assignment: " + lesson.assignmentId()));
            } else {
                if (!a.teacherId().equals(lesson.teacherId())) {
                    violations.add(err("WRONG_TEACHER", "CON-H18", lesson.assignmentId(),
                        "Expected teacher " + a.teacherId() + " but found " + lesson.teacherId()));
                }
                if (!a.classSectionId().equals(lesson.classSectionId())) {
                    violations.add(err("WRONG_CLASS", "CON-H18", lesson.assignmentId(),
                        "Expected class " + a.classSectionId() + " but found " + lesson.classSectionId()));
                }
                if (!a.subjectId().equals(lesson.subjectId())) {
                    violations.add(err("WRONG_SUBJECT", "CON-H18", lesson.assignmentId(),
                        "Expected subject " + a.subjectId() + " but found " + lesson.subjectId()));
                }
            }
            if (!teachersById.containsKey(lesson.teacherId())) {
                violations.add(err("UNKNOWN_TEACHER_REF", "CON-H18", lesson.teacherId(),
                    "Unknown teacher ID: " + lesson.teacherId()));
            }
            if (!classesById.containsKey(lesson.classSectionId())) {
                violations.add(err("UNKNOWN_CLASS_REF", "CON-H18", lesson.classSectionId(),
                    "Unknown class ID: " + lesson.classSectionId()));
            }
            if (!subjectsById.containsKey(lesson.subjectId())) {
                violations.add(err("UNKNOWN_SUBJECT_REF", "CON-H18", lesson.subjectId(),
                    "Unknown subject ID: " + lesson.subjectId()));
            }

            List<String> occIds = lesson.occupiedSlotIds();
            if (occIds.size() != lesson.durationPeriods() || lesson.durationPeriods() < 1) {
                violations.add(err("INVALID_OCCUPANCY_COUNT", "CON-H14", lesson.assignmentId(),
                    "Lesson duration=" + lesson.durationPeriods() + " but occupiedSlotIds.size=" + occIds.size()));
            }

            List<TimeSlot> occSlots = new ArrayList<>(occIds.size());
            boolean slotRefsOk = true;
            for (String slotId : occIds) {
                TimeSlot ts = slotsById.get(slotId);
                if (ts == null) {
                    violations.add(err("INVALID_TIME_SLOT", "CON-H19", lesson.assignmentId(),
                        "Lesson occupies unknown slot: " + slotId));
                    slotRefsOk = false;
                } else if (!ts.isTeaching()) {
                    violations.add(err("NON_TEACHING_SLOT_OCCUPIED", "CON-H08", lesson.assignmentId(),
                        "Lesson occupies non-teaching slot: " + slotId));
                    slotRefsOk = false;
                } else {
                    occSlots.add(ts);
                }
            }

            // Block continuity, same-day, no break crossing (HC-POC-08, 09, 10)
            if (slotRefsOk && occSlots.size() > 1) {
                int firstDay = occSlots.getFirst().dayOfWeek();
                int firstBreakGroup = occSlots.getFirst().breakGroupNo();
                for (int i = 1; i < occSlots.size(); i++) {
                    TimeSlot prev = occSlots.get(i - 1);
                    TimeSlot curr = occSlots.get(i);
                    if (curr.dayOfWeek() != firstDay) {
                        violations.add(err("BLOCK_CROSSES_DAY", "CON-H16", lesson.assignmentId(),
                            "Block crosses day boundary: " + prev.id() + " -> " + curr.id()));
                    } else if (curr.breakGroupNo() != firstBreakGroup) {
                        violations.add(err("BLOCK_CROSSES_BREAK", "CON-H15", lesson.assignmentId(),
                            "Block crosses break boundary: " + prev.id() + " -> " + curr.id()));
                    } else if (curr.teachingSequenceNo() == null || prev.teachingSequenceNo() == null
                        || curr.teachingSequenceNo() != prev.teachingSequenceNo() + 1) {
                        violations.add(err("BROKEN_BLOCK_CONTINUITY", "CON-H14", lesson.assignmentId(),
                            "Block slots are not contiguous: " + prev.id() + " -> " + curr.id()));
                    }
                }
            }

            Teacher teacher = teachersById.get(lesson.teacherId());
            ClassSection cls = classesById.get(lesson.classSectionId());

            for (TimeSlot ts : occSlots) {
                // Teacher collision (HC-POC-01)
                String tk = lesson.teacherId() + "|" + ts.id();
                String prevT = teacherSlotOwner.putIfAbsent(tk, lesson.assignmentId());
                if (prevT != null) {
                    violations.add(err("TEACHER_COLLISION", "CON-H01", lesson.teacherId(),
                        "Teacher " + lesson.teacherId() + " double-booked at " + ts.id()
                            + " (" + prevT + " and " + lesson.assignmentId() + ")"));
                }
                // Class collision (HC-POC-02)
                String ck = lesson.classSectionId() + "|" + ts.id();
                String prevC = classSlotOwner.putIfAbsent(ck, lesson.assignmentId());
                if (prevC != null) {
                    violations.add(err("CLASS_COLLISION", "CON-H02", lesson.classSectionId(),
                        "Class " + lesson.classSectionId() + " double-booked at " + ts.id()
                            + " (" + prevC + " and " + lesson.assignmentId() + ")"));
                }
                // Availability (HC-POC-07)
                if (teacher != null && teacher.unavailableSlotIds().contains(ts.id())) {
                    violations.add(err("TEACHER_UNAVAILABLE", "CON-H09", teacher.id(),
                        "Teacher " + teacher.displayName() + " scheduled in unavailable slot " + ts.id()));
                }
                if (cls != null && cls.blockedSlotIds().contains(ts.id())) {
                    violations.add(err("CLASS_BLOCKED_SLOT", "CON-H10", cls.id(),
                        "Class " + cls.displayName() + " scheduled in blocked slot " + ts.id()));
                }

                if (ts.teachingSequenceNo() != null) {
                    teacherDayTeachingSeqs
                        .computeIfAbsent(lesson.teacherId(), k -> new HashMap<>())
                        .computeIfAbsent(ts.dayOfWeek(), k -> new TreeSet<>())
                        .add(ts.teachingSequenceNo());
                    teacherDayBreakGroups
                        .computeIfAbsent(lesson.teacherId(), k -> new HashMap<>())
                        .computeIfAbsent(ts.breakGroupNo(), k -> new TreeSet<>())
                        .add(ts.teachingSequenceNo());
                }
                teacherAllSlots.computeIfAbsent(lesson.teacherId(), k -> new HashSet<>()).add(ts.id());
            }

            assignmentPeriods.merge(lesson.assignmentId(), occIds.size(), Integer::sum);
            assignmentBlockCounts
                .computeIfAbsent(lesson.assignmentId(), k -> new HashMap<>())
                .merge(lesson.durationPeriods(), 1, Integer::sum);
        }

        // Exact weekly demand & block decomposition (HC-POC-03, HC-POC-08)
        for (TeachingAssignment a : problem.assignments()) {
            int got = assignmentPeriods.getOrDefault(a.id(), 0);
            if (got != a.weeklyPeriods()) {
                violations.add(err("WEEKLY_DEMAND_MISMATCH", "CON-H04", a.id(),
                    "Assignment " + a.id() + " requires " + a.weeklyPeriods() + " periods, got " + got));
            }
            Map<Integer, Integer> gotBlocks = assignmentBlockCounts.getOrDefault(a.id(), Map.of());
            Map<Integer, Integer> expBlocks = new HashMap<>();
            a.blocks().forEach(b -> expBlocks.merge(b.durationPeriods(), b.count(), Integer::sum));
            if (!gotBlocks.equals(expBlocks)) {
                violations.add(err("BLOCK_DECOMPOSITION_MISMATCH", "CON-H13", a.id(),
                    "Assignment " + a.id() + " expected blocks " + expBlocks + ", got " + gotBlocks));
            }
        }

        // Teacher daily, weekly, principal, min-free, max-consecutive checks (HC-POC-04, 05, 06, 11, 12)
        for (Teacher t : problem.teachers()) {
            TeacherWorkload w = t.workload();
            String prefix = w.principalProfile() ? "PRINCIPAL_" : "TEACHER_";
            String ref = w.principalProfile() ? "CON-H07" : "CON-H05";
            int total = teacherAllSlots.getOrDefault(t.id(), Set.of()).size();
            if (total > w.maxWeeklyPeriods()) {
                violations.add(err(prefix + "WEEKLY_LIMIT_EXCEEDED",
                    w.principalProfile() ? "CON-H07" : "CON-H06", t.id(),
                    t.displayName() + " scheduled " + total + " > maxWeekly " + w.maxWeeklyPeriods()));
            }
            Map<Integer, Set<Integer>> byDay = teacherDayTeachingSeqs.getOrDefault(t.id(), Map.of());
            for (Map.Entry<Integer, List<TimeSlot>> dayEntry : teachingByDay.entrySet()) {
                int day = dayEntry.getKey();
                Set<Integer> taughtSeqs = byDay.getOrDefault(day, Set.of());
                if (taughtSeqs.size() > w.maxDailyPeriods()) {
                    violations.add(err(prefix + "DAILY_LIMIT_EXCEEDED", ref, t.id(),
                        t.displayName() + " on day " + day + " scheduled " + taughtSeqs.size()
                            + " > maxDaily " + w.maxDailyPeriods()));
                }
                if (w.minFreeTeachingPerDay() != null) {
                    int freeTeaching = dayEntry.getValue().size() - taughtSeqs.size();
                    if (freeTeaching < w.minFreeTeachingPerDay()) {
                        violations.add(err("MIN_FREE_PERIODS_VIOLATED", "CON-H11", t.id(),
                            t.displayName() + " on day " + day + " has " + freeTeaching
                                + " free teaching periods < min " + w.minFreeTeachingPerDay()));
                    }
                }
                if (w.maxConsecutivePeriods() != null && !taughtSeqs.isEmpty()) {
                    List<TimeSlot> daySlots = dayEntry.getValue();
                    int run = 0;
                    int prevBreakGroup = -1;
                    int maxRun = 0;
                    for (TimeSlot ts : daySlots) {
                        if (problem.breakResetsConsecutive() && prevBreakGroup != -1 && ts.breakGroupNo() != prevBreakGroup) {
                            run = 0;
                        }
                        if (taughtSeqs.contains(ts.teachingSequenceNo())) {
                            run++;
                            maxRun = Math.max(maxRun, run);
                        } else {
                            run = 0;
                        }
                        prevBreakGroup = ts.breakGroupNo();
                    }
                    if (maxRun > w.maxConsecutivePeriods()) {
                        violations.add(err("MAX_CONSECUTIVE_EXCEEDED", "CON-H12", t.id(),
                            t.displayName() + " on day " + day + " has " + maxRun
                                + " consecutive periods > max " + w.maxConsecutivePeriods()));
                    }
                }
            }
        }

        // Locked lesson verification (HC-POC-13)
        for (LockedLesson lock : problem.lockedLessons()) {
            boolean found = candidate.lessons().stream().anyMatch(l ->
                l.assignmentId().equals(lock.assignmentId())
                    && l.durationPeriods() == lock.durationPeriods()
                    && !l.occupiedSlotIds().isEmpty()
                    && l.occupiedSlotIds().getFirst().equals(lock.startSlotId()));
            if (!found) {
                violations.add(err("LOCKED_LESSON_MISSING", "CON-H17", lock.id(),
                    "Locked lesson " + lock.id() + " not placed at start slot " + lock.startSlotId()));
            }
        }

        return ValidationResult.fromViolations(violations);
    }

    private static ConstraintViolation err(String code, String ref, String entity, String msg) {
        return new ConstraintViolation(code, ref, ViolationSeverity.ERROR, entity, msg);
    }
}
