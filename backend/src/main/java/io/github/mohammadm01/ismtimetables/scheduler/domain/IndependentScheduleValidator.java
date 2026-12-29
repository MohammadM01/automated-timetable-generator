package io.github.mohammadm01.ismtimetables.scheduler.domain;

import io.github.mohammadm01.ismtimetables.scheduler.domain.IndependentPenaltyEvaluator.PenaltyEvaluation;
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
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Production-grade, pure-Java, OR-Tools-free independent timetable validator.
 * <p>
 * Evaluates an immutable {@link SchedulingProblem} snapshot and decoded {@link ScheduledLesson}
 * list directly without reusing CP-SAT decision variables, solver status claims, or database state.
 * A schedule with any {@link ValidationSeverity#ERROR} violation must never be accepted.
 */
public final class IndependentScheduleValidator {

    private static final Comparator<ScheduleViolation> VIOLATION_ORDER = Comparator
            .comparing(ScheduleViolation::severity)
            .thenComparing(ScheduleViolation::code)
            .thenComparing(ScheduleViolation::constraintId)
            .thenComparing(ScheduleViolation::dayOfWeek, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(ScheduleViolation::sequenceNo, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(ScheduleViolation::classSectionId, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(ScheduleViolation::teacherId, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(ScheduleViolation::assignmentId, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(ScheduleViolation::message);

    private IndependentScheduleValidator() {
    }

    public static ScheduleValidationResult validate(SchedulingProblem problem, List<ScheduledLesson> lessons) {
        Objects.requireNonNull(problem, "problem must not be null");
        if (lessons == null) {
            return new ScheduleValidationResult(
                    false, 1, 0,
                    List.of(new ScheduleViolation("NULL_LESSON_LIST", ValidationSeverity.ERROR, "INTEGRITY",
                            null, null, null, null, null, null, null, null,
                            "Schedule lesson list must not be null.")),
                    null, null, 0, 0
            );
        }

        List<ScheduleViolation> violations = new ArrayList<>();
        Set<Integer> workingDays = new HashSet<>(problem.workingDaysOfWeek());

        Map<UUID, TimeSlotSpec> slotById = new HashMap<>();
        Map<UUID, List<TimeSlotSpec>> slotsByDay = new TreeMap<>();
        for (TimeSlotSpec s : problem.teachingSlots()) {
            slotById.put(s.slotId(), s);
            slotsByDay.computeIfAbsent(s.dayId(), k -> new ArrayList<>()).add(s);
        }
        for (List<TimeSlotSpec> ds : slotsByDay.values()) {
            ds.sort(Comparator.comparingInt(TimeSlotSpec::sequenceNo).thenComparing(TimeSlotSpec::slotId));
        }

        Map<UUID, TeacherSpec> teacherById = new TreeMap<>();
        for (TeacherSpec t : problem.teachers()) teacherById.put(t.teacherId(), t);
        Map<UUID, ClassSectionSpec> classById = new TreeMap<>();
        for (ClassSectionSpec c : problem.classes()) classById.put(c.classSectionId(), c);
        Map<UUID, AssignmentSpec> assignById = new TreeMap<>();
        for (AssignmentSpec a : problem.assignments()) assignById.put(a.assignmentId(), a);

        Set<String> prohibited = new HashSet<>();
        for (SubjectSlotPrefSpec sp : problem.subjectSlotPreferences()) {
            if (sp.preference() == SubjectSlotPref.PROHIBITED) {
                prohibited.add(sp.classSectionId() + ":" + sp.subjectId() + ":" + sp.timeSlotId());
            }
        }

        // Declared locks indexed by exact signature for unexpected-lock & duplicate-lock detection
        Map<String, List<LockedPlacementSpec>> declaredLocksBySig = new HashMap<>();
        for (LockedPlacementSpec lp : problem.lockedPlacements()) {
            String sig = lockSignature(lp.assignmentId(), lp.classSectionId(), lp.teacherId(),
                    lp.durationPeriods(), lp.occupiedSlotIds());
            declaredLocksBySig.computeIfAbsent(sig, k -> new ArrayList<>()).add(lp);
        }

        Map<String, Integer> exactPlacementCounts = new HashMap<>();
        Map<String, List<ScheduledLesson>> teacherSlotOcc = new HashMap<>();
        Map<String, List<ScheduledLesson>> classSlotOcc = new HashMap<>();
        Map<UUID, Integer> singleCountByAssign = new HashMap<>();
        Map<UUID, Integer> doubleCountByAssign = new HashMap<>();
        Map<UUID, Set<UUID>> teacherOccupiedSlots = new HashMap<>();
        Map<String, Integer> subjectPeriodsByAssignDay = new HashMap<>();
        Map<UUID, Set<UUID>> subjectDaysByAssign = new HashMap<>();
        Map<String, Integer> matchedLockedCounts = new HashMap<>();

        boolean scoringBlocked = false;
        int totalPeriods = 0;

        for (ScheduledLesson l : lessons) {
            if (l == null) {
                scoringBlocked = true;
                violations.add(new ScheduleViolation("NULL_OR_MALFORMED_LESSON", ValidationSeverity.ERROR, "INTEGRITY",
                        null, null, null, null, null, null, null, null,
                        "Schedule contains a null lesson entry."));
                continue;
            }
            totalPeriods += l.durationPeriods();

            String exactKey = l.assignmentId() + "|" + l.classSectionId() + "|" + l.subjectId() + "|"
                    + l.teacherId() + "|" + l.durationPeriods() + "|" + l.occupiedSlotIds();
            int seenCount = exactPlacementCounts.merge(exactKey, 1, Integer::sum);
            if (seenCount == 2) {
                violations.add(new ScheduleViolation("DUPLICATE_LESSON_PLACEMENT", ValidationSeverity.ERROR, "INTEGRITY",
                        l.assignmentId(), l.teacherId(), l.classSectionId(), l.subjectId(),
                        l.dayId(), null, l.startSlotId(), null,
                        "Exact duplicate lesson placement detected."));
            }

            AssignmentSpec as = assignById.get(l.assignmentId());
            if (as == null) {
                scoringBlocked = true;
                violations.add(new ScheduleViolation("UNKNOWN_ASSIGNMENT", ValidationSeverity.ERROR, "CON-H04",
                        l.assignmentId(), l.teacherId(), l.classSectionId(), l.subjectId(),
                        l.dayId(), null, l.startSlotId(), null,
                        "Lesson references an assignment not present in the immutable scheduling snapshot."));
                continue;
            }

            TeacherSpec ts = teacherById.get(l.teacherId());
            if (ts == null || !l.teacherId().equals(as.teacherId())) {
                scoringBlocked = true;
                violations.add(new ScheduleViolation("INVALID_TEACHER", ValidationSeverity.ERROR, "CON-H16",
                        l.assignmentId(), l.teacherId(), l.classSectionId(), l.subjectId(),
                        l.dayId(), null, l.startSlotId(), null,
                        "Lesson teacher does not match the authorized teaching assignment."));
                continue;
            }

            ClassSectionSpec cs = classById.get(l.classSectionId());
            if (cs == null || !l.classSectionId().equals(as.classSectionId())) {
                scoringBlocked = true;
                violations.add(new ScheduleViolation("INVALID_CLASS", ValidationSeverity.ERROR, "CON-H02",
                        l.assignmentId(), l.teacherId(), l.classSectionId(), l.subjectId(),
                        l.dayId(), null, l.startSlotId(), null,
                        "Lesson class section does not match the authorized teaching assignment."));
                continue;
            }

            if (!l.subjectId().equals(as.subjectId())) {
                violations.add(new ScheduleViolation("INVALID_SUBJECT", ValidationSeverity.ERROR, "CON-H04",
                        l.assignmentId(), l.teacherId(), l.classSectionId(), l.subjectId(),
                        l.dayId(), null, l.startSlotId(), null,
                        "Lesson subject does not match the authorized teaching assignment."));
            }

            if (l.durationPeriods() != 1 && l.durationPeriods() != 2) {
                scoringBlocked = true;
                violations.add(new ScheduleViolation("INVALID_DURATION", ValidationSeverity.ERROR, "CON-H13",
                        l.assignmentId(), l.teacherId(), l.classSectionId(), l.subjectId(),
                        l.dayId(), null, l.startSlotId(), null,
                        "Unsupported lesson duration: " + l.durationPeriods() + " (must be 1 or 2)."));
                continue;
            }

            if (l.durationPeriods() == 2 && l.occupiedSlotIds().get(0).equals(l.occupiedSlotIds().get(1))) {
                scoringBlocked = true;
                violations.add(new ScheduleViolation("BROKEN_DOUBLE_ADJACENCY", ValidationSeverity.ERROR, "CON-H13",
                        l.assignmentId(), l.teacherId(), l.classSectionId(), l.subjectId(),
                        l.dayId(), null, l.startSlotId(), null,
                        "Double lesson occupies the same slot twice."));
                continue;
            }

            // Locked flag integrity
            if (l.locked()) {
                String sig = lockSignature(l.assignmentId(), l.classSectionId(), l.teacherId(),
                        l.durationPeriods(), l.occupiedSlotIds());
                if (!declaredLocksBySig.containsKey(sig)) {
                    violations.add(new ScheduleViolation("UNEXPECTED_LOCKED_FLAG", ValidationSeverity.ERROR, "CON-H17",
                            l.assignmentId(), l.teacherId(), l.classSectionId(), l.subjectId(),
                            l.dayId(), null, l.startSlotId(), null,
                            "Lesson is marked locked but does not match any locked placement in the input snapshot."));
                } else {
                    matchedLockedCounts.merge(sig, 1, Integer::sum);
                }
            }

            if (l.durationPeriods() == 1) singleCountByAssign.merge(l.assignmentId(), 1, Integer::sum);
            else doubleCountByAssign.merge(l.assignmentId(), 1, Integer::sum);

            TimeSlotSpec first = slotById.get(l.occupiedSlotIds().get(0));
            if (first == null) {
                scoringBlocked = true;
                violations.add(new ScheduleViolation("UNKNOWN_SLOT", ValidationSeverity.ERROR, "CON-H18",
                        l.assignmentId(), l.teacherId(), l.classSectionId(), l.subjectId(),
                        l.dayId(), null, l.occupiedSlotIds().get(0), null,
                        "Lesson references a teaching slot absent from the calendar snapshot."));
                continue;
            }

            if (!workingDays.contains(first.dayOfWeek())) {
                violations.add(new ScheduleViolation("INVALID_WORKING_DAY", ValidationSeverity.ERROR, "CON-H18",
                        l.assignmentId(), l.teacherId(), l.classSectionId(), l.subjectId(),
                        first.dayId(), first.dayOfWeek(), first.slotId(), first.sequenceNo(),
                        "Lesson placed on non-working day " + first.dayOfWeek() + "."));
            }

            if (!first.dayId().equals(l.dayId())) {
                violations.add(new ScheduleViolation("DAY_ID_MISMATCH", ValidationSeverity.ERROR, "INTEGRITY",
                        l.assignmentId(), l.teacherId(), l.classSectionId(), l.subjectId(),
                        l.dayId(), first.dayOfWeek(), first.slotId(), first.sequenceNo(),
                        "Lesson dayId does not match the start slot's dayId."));
            }

            // Double lesson continuity: same day, same breakGroupNo, adjacent teaching slot
            // Strictly independent of school breakResetsConsecutive setting!
            if (l.durationPeriods() == 2) {
                TimeSlotSpec second = slotById.get(l.occupiedSlotIds().get(1));
                if (second == null) {
                    scoringBlocked = true;
                    violations.add(new ScheduleViolation("UNKNOWN_SLOT", ValidationSeverity.ERROR, "CON-H18",
                            l.assignmentId(), l.teacherId(), l.classSectionId(), l.subjectId(),
                            l.dayId(), first.dayOfWeek(), l.occupiedSlotIds().get(1), null,
                            "Second period of double lesson references an unknown slot."));
                    continue;
                }
                List<TimeSlotSpec> dayList = slotsByDay.getOrDefault(first.dayId(), List.of());
                int i0 = dayList.indexOf(first);
                if (!first.dayId().equals(second.dayId())
                        || first.breakGroupNo() != second.breakGroupNo()
                        || !first.adjacentToNextTeachingSlot()
                        || i0 < 0 || i0 + 1 >= dayList.size()
                        || !dayList.get(i0 + 1).slotId().equals(second.slotId())) {
                    violations.add(new ScheduleViolation("BROKEN_DOUBLE_ADJACENCY", ValidationSeverity.ERROR, "CON-H13",
                            l.assignmentId(), l.teacherId(), l.classSectionId(), l.subjectId(),
                            first.dayId(), first.dayOfWeek(), first.slotId(), first.sequenceNo(),
                            "Double lesson must occupy two consecutive teaching periods on the same day without crossing breaks or gaps."));
                }
            }

            // Slot-level availability, prohibited slots, and occupancy tracking
            for (UUID sid : l.occupiedSlotIds()) {
                TimeSlotSpec spec = slotById.get(sid);
                if (spec == null) {
                    scoringBlocked = true;
                    violations.add(new ScheduleViolation("UNKNOWN_SLOT", ValidationSeverity.ERROR, "CON-H18",
                            l.assignmentId(), l.teacherId(), l.classSectionId(), l.subjectId(),
                            l.dayId(), null, sid, null,
                            "Lesson occupies a slot absent from the calendar snapshot."));
                    continue;
                }
                if (ts.hardBlockedSlotIds().contains(sid)) {
                    violations.add(new ScheduleViolation("TEACHER_UNAVAILABLE", ValidationSeverity.ERROR, "CON-H09",
                            l.assignmentId(), l.teacherId(), l.classSectionId(), l.subjectId(),
                            spec.dayId(), spec.dayOfWeek(), sid, spec.sequenceNo(),
                            "Teacher is marked unavailable during this teaching slot."));
                }
                if (ts.adminFreeSlotIds().contains(sid)) {
                    violations.add(new ScheduleViolation("TEACHER_ADMIN_FREE_VIOLATED", ValidationSeverity.ERROR, "CON-H11",
                            l.assignmentId(), l.teacherId(), l.classSectionId(), l.subjectId(),
                            spec.dayId(), spec.dayOfWeek(), sid, spec.sequenceNo(),
                            "Lesson violates a required administrative free period."));
                }
                if (cs.unavailableSlotIds().contains(sid)) {
                    violations.add(new ScheduleViolation("CLASS_UNAVAILABLE", ValidationSeverity.ERROR, "CON-H10",
                            l.assignmentId(), l.teacherId(), l.classSectionId(), l.subjectId(),
                            spec.dayId(), spec.dayOfWeek(), sid, spec.sequenceNo(),
                            "Class section is unavailable during this teaching slot."));
                }
                if (prohibited.contains(l.classSectionId() + ":" + l.subjectId() + ":" + sid)) {
                    violations.add(new ScheduleViolation("SUBJECT_PROHIBITED", ValidationSeverity.ERROR, "CON-H19",
                            l.assignmentId(), l.teacherId(), l.classSectionId(), l.subjectId(),
                            spec.dayId(), spec.dayOfWeek(), sid, spec.sequenceNo(),
                            "Subject is prohibited in this class and teaching slot."));
                }
                teacherSlotOcc.computeIfAbsent(l.teacherId() + ":" + sid, k -> new ArrayList<>()).add(l);
                classSlotOcc.computeIfAbsent(l.classSectionId() + ":" + sid, k -> new ArrayList<>()).add(l);
                teacherOccupiedSlots.computeIfAbsent(l.teacherId(), k -> new HashSet<>()).add(sid);
            }

            subjectPeriodsByAssignDay.merge(l.assignmentId() + ":" + first.dayId(), l.durationPeriods(), Integer::sum);
            subjectDaysByAssign.computeIfAbsent(l.assignmentId(), k -> new HashSet<>()).add(first.dayId());
        }

        // Teacher double-booking (CON-H01)
        teacherSlotOcc.forEach((key, occList) -> {
            if (occList.size() > 1) {
                ScheduledLesson first = occList.get(0);
                UUID sid = UUID.fromString(key.substring(key.indexOf(':') + 1));
                TimeSlotSpec s = slotById.get(sid);
                violations.add(new ScheduleViolation("TEACHER_COLLISION", ValidationSeverity.ERROR, "CON-H01",
                        first.assignmentId(), first.teacherId(), first.classSectionId(), first.subjectId(),
                        s != null ? s.dayId() : first.dayId(), s != null ? s.dayOfWeek() : null,
                        sid, s != null ? s.sequenceNo() : null,
                        "Teacher is double-booked across " + occList.size() + " overlapping lessons in this slot."));
            }
        });

        // Class double-booking (CON-H02)
        classSlotOcc.forEach((key, occList) -> {
            if (occList.size() > 1) {
                ScheduledLesson first = occList.get(0);
                UUID sid = UUID.fromString(key.substring(key.indexOf(':') + 1));
                TimeSlotSpec s = slotById.get(sid);
                violations.add(new ScheduleViolation("CLASS_COLLISION", ValidationSeverity.ERROR, "CON-H02",
                        first.assignmentId(), first.teacherId(), first.classSectionId(), first.subjectId(),
                        s != null ? s.dayId() : first.dayId(), s != null ? s.dayOfWeek() : null,
                        sid, s != null ? s.sequenceNo() : null,
                        "Class section is double-booked across " + occList.size() + " overlapping lessons in this slot."));
            }
        });

        // Assignment-level exact demand (CON-H04, CON-H13, CON-H14, CON-H15)
        for (AssignmentSpec as : assignById.values()) {
            int gs = singleCountByAssign.getOrDefault(as.assignmentId(), 0);
            int gd = doubleCountByAssign.getOrDefault(as.assignmentId(), 0);
            if (gs != as.requiredSingles()) {
                violations.add(new ScheduleViolation("SINGLE_DEMAND_MISMATCH", ValidationSeverity.ERROR, "CON-H04",
                        as.assignmentId(), as.teacherId(), as.classSectionId(), as.subjectId(),
                        null, null, null, null,
                        "Expected " + as.requiredSingles() + " single lesson(s), found " + gs + "."));
            }
            if (gd != as.requiredDoubles()) {
                violations.add(new ScheduleViolation("DOUBLE_DEMAND_MISMATCH", ValidationSeverity.ERROR, "CON-H13",
                        as.assignmentId(), as.teacherId(), as.classSectionId(), as.subjectId(),
                        null, null, null, null,
                        "Expected " + as.requiredDoubles() + " double lesson block(s), found " + gd + "."));
            }
            if (as.dailyMaxPeriods() != null) {
                for (Map.Entry<UUID, List<TimeSlotSpec>> entry : slotsByDay.entrySet()) {
                    UUID dId = entry.getKey();
                    int pCount = subjectPeriodsByAssignDay.getOrDefault(as.assignmentId() + ":" + dId, 0);
                    if (pCount > as.dailyMaxPeriods()) {
                        int dow = entry.getValue().isEmpty() ? 0 : entry.getValue().get(0).dayOfWeek();
                        violations.add(new ScheduleViolation("SUBJECT_DAILY_MAX_EXCEEDED", ValidationSeverity.ERROR, "CON-H14",
                                as.assignmentId(), as.teacherId(), as.classSectionId(), as.subjectId(),
                                dId, dow, null, null,
                                "Subject occupies " + pCount + " periods on day " + dow + ", exceeding daily max " + as.dailyMaxPeriods() + "."));
                    }
                }
            }
            if (as.minDistinctDays() != null && as.minDistinctDays() > 0) {
                int usedDays = subjectDaysByAssign.getOrDefault(as.assignmentId(), Set.of()).size();
                if (usedDays < as.minDistinctDays()) {
                    violations.add(new ScheduleViolation("SUBJECT_MIN_DISTINCT_DAYS_NOT_MET", ValidationSeverity.ERROR, "CON-H15",
                            as.assignmentId(), as.teacherId(), as.classSectionId(), as.subjectId(),
                            null, null, null, null,
                            "Subject spans " + usedDays + " day(s), below minimum required " + as.minDistinctDays() + " distinct day(s)."));
                }
            }
        }

        // Exact locked placement preservation (CON-H17)
        for (LockedPlacementSpec lp : problem.lockedPlacements()) {
            String sig = lockSignature(lp.assignmentId(), lp.classSectionId(), lp.teacherId(),
                    lp.durationPeriods(), lp.occupiedSlotIds());
            int expected = declaredLocksBySig.getOrDefault(sig, List.of()).size();
            int actual = matchedLockedCounts.getOrDefault(sig, 0);
            UUID startSid = lp.occupiedSlotIds().isEmpty() ? null : lp.occupiedSlotIds().get(0);
            TimeSlotSpec ss = startSid != null ? slotById.get(startSid) : null;
            if (actual < expected) {
                violations.add(new ScheduleViolation("LOCKED_LESSON_NOT_PRESERVED", ValidationSeverity.ERROR, "CON-H17",
                        lp.assignmentId(), lp.teacherId(), lp.classSectionId(), null,
                        ss != null ? ss.dayId() : null, ss != null ? ss.dayOfWeek() : null,
                        startSid, ss != null ? ss.sequenceNo() : null,
                        "Locked placement is missing or modified in the generated timetable."));
            } else if (actual > expected) {
                violations.add(new ScheduleViolation("LOCKED_LESSON_EXTRA_OR_DUPLICATE", ValidationSeverity.ERROR, "CON-H17",
                        lp.assignmentId(), lp.teacherId(), lp.classSectionId(), null,
                        ss != null ? ss.dayId() : null, ss != null ? ss.dayOfWeek() : null,
                        startSid, ss != null ? ss.sequenceNo() : null,
                        "Locked placement appears " + actual + " times (expected " + expected + ")."));
            }
        }

        // Teacher & unified Principal workload policies (CON-H05, H06, H07, H08, H11, H12)
        for (TeacherSpec ts : teacherById.values()) {
            Set<UUID> occ = teacherOccupiedSlots.getOrDefault(ts.teacherId(), Set.of());
            int wkLoad = occ.size();

            if (ts.principalProfile() && ts.maxWeeklyPeriods() == 0 && wkLoad > 0) {
                violations.add(new ScheduleViolation("PRINCIPAL_TEACHING_DISABLED_VIOLATION", ValidationSeverity.ERROR, "CON-H08",
                        null, ts.teacherId(), null, null, null, null, null, null,
                        "Principal teaching is disabled (max weekly 0) but " + wkLoad + " period(s) were assigned."));
            } else if (wkLoad > ts.maxWeeklyPeriods()) {
                String code = ts.principalProfile() ? "PRINCIPAL_WEEKLY_MAX_EXCEEDED" : "TEACHER_WEEKLY_MAX_EXCEEDED";
                String conId = ts.principalProfile() ? "CON-H07" : "CON-H06";
                violations.add(new ScheduleViolation(code, ValidationSeverity.ERROR, conId,
                        null, ts.teacherId(), null, null, null, null, null, null,
                        "Weekly load " + wkLoad + " exceeds maximum allowed " + ts.maxWeeklyPeriods() + "."));
            }

            if (ts.exactWeeklyTarget() != null && wkLoad != ts.exactWeeklyTarget()) {
                violations.add(new ScheduleViolation("TEACHER_EXACT_TARGET_MISMATCH", ValidationSeverity.ERROR, "CON-H06",
                        null, ts.teacherId(), null, null, null, null, null, null,
                        "Weekly load " + wkLoad + " does not equal exact weekly target " + ts.exactWeeklyTarget() + "."));
            }

            int eligibleWeek = 0;
            for (TimeSlotSpec s : problem.teachingSlots()) {
                if (!ts.hardBlockedSlotIds().contains(s.slotId()) && !ts.adminFreeSlotIds().contains(s.slotId())) {
                    eligibleWeek++;
                }
            }
            int minFreeW = ts.minFreePeriodsPerWeek() != null ? ts.minFreePeriodsPerWeek() : 0;
            if (wkLoad > Math.max(0, eligibleWeek - minFreeW)) {
                violations.add(new ScheduleViolation("TEACHER_WEEKLY_FREE_VIOLATED", ValidationSeverity.ERROR, "CON-H11",
                        null, ts.teacherId(), null, null, null, null, null, null,
                        "Weekly load " + wkLoad + " leaves fewer than " + minFreeW + " required weekly free periods."));
            }

            int minFreeD = ts.minFreePeriodsPerDay() != null ? ts.minFreePeriodsPerDay() : 0;
            for (Map.Entry<UUID, List<TimeSlotSpec>> entry : slotsByDay.entrySet()) {
                UUID dayId = entry.getKey();
                List<TimeSlotSpec> daySlots = entry.getValue();
                int dow = daySlots.isEmpty() ? 0 : daySlots.get(0).dayOfWeek();
                int dayLoad = 0;
                int dayEligible = 0;
                int run = 0;
                Integer prevBg = null;
                boolean consecutiveReported = false;

                for (TimeSlotSpec s : daySlots) {
                    if (!ts.hardBlockedSlotIds().contains(s.slotId()) && !ts.adminFreeSlotIds().contains(s.slotId())) {
                        dayEligible++;
                    }
                    if (problem.breakResetsConsecutive() && prevBg != null && prevBg != s.breakGroupNo()) {
                        run = 0;
                    }
                    if (occ.contains(s.slotId())) {
                        dayLoad++;
                        run++;
                        if (ts.maxConsecutivePeriods() != null && run > ts.maxConsecutivePeriods() && !consecutiveReported) {
                            consecutiveReported = true;
                            violations.add(new ScheduleViolation("TEACHER_MAX_CONSECUTIVE_EXCEEDED", ValidationSeverity.ERROR, "CON-H12",
                                    null, ts.teacherId(), null, null, dayId, dow, s.slotId(), s.sequenceNo(),
                                    "Consecutive teaching run (" + run + ") exceeds maximum allowed " + ts.maxConsecutivePeriods() + "."));
                        }
                    } else {
                        run = 0;
                    }
                    prevBg = s.breakGroupNo();
                }

                if (dayLoad > ts.maxDailyPeriods()) {
                    String code = ts.principalProfile() ? "PRINCIPAL_DAILY_MAX_EXCEEDED" : "TEACHER_DAILY_MAX_EXCEEDED";
                    String conId = ts.principalProfile() ? "CON-H07" : "CON-H05";
                    violations.add(new ScheduleViolation(code, ValidationSeverity.ERROR, conId,
                            null, ts.teacherId(), null, null, dayId, dow, null, null,
                            "Daily load " + dayLoad + " on day " + dow + " exceeds maximum allowed " + ts.maxDailyPeriods() + "."));
                }
                if (dayLoad > Math.max(0, dayEligible - minFreeD)) {
                    violations.add(new ScheduleViolation("TEACHER_DAILY_FREE_VIOLATED", ValidationSeverity.ERROR, "CON-H11",
                            null, ts.teacherId(), null, null, dayId, dow, null, null,
                            "Daily load " + dayLoad + " on day " + dow + " leaves fewer than " + minFreeD + " required free periods."));
                }
            }
        }

        // Total weekly period conservation
        int expectedPeriods = problem.assignments().stream().mapToInt(AssignmentSpec::requiredWeeklyPeriods).sum();
        if (totalPeriods != expectedPeriods) {
            violations.add(new ScheduleViolation("TOTAL_PERIOD_MISMATCH", ValidationSeverity.ERROR, "CON-H04",
                    null, null, null, null, null, null, null, null,
                    "Total scheduled periods (" + totalPeriods + ") do not match required total (" + expectedPeriods + ")."));
        }

        // Phase F13 optional room & resource constraint verification
        if (problem.roomSchedulingEnabled()) {
            validateRooms(problem, lessons, slotById, classById, assignById, violations);
        }

        violations.sort(VIOLATION_ORDER);
        int hardCount = 0;
        int warnCount = 0;
        for (ScheduleViolation v : violations) {
            if (v.isHardError()) hardCount++;
            else warnCount++;
        }

        PenaltyEvaluation eval = null;
        Long qualityScore = null;
        if (!scoringBlocked) {
            eval = IndependentPenaltyEvaluator.evaluate(problem, lessons);
            qualityScore = eval.totalWeightedPenalty();
        }

        return new ScheduleValidationResult(
                hardCount == 0,
                hardCount,
                warnCount,
                violations,
                qualityScore,
                eval,
                lessons.size(),
                totalPeriods
        );
    }

    private static String lockSignature(
            UUID assignmentId,
            UUID classSectionId,
            UUID teacherId,
            int durationPeriods,
            List<UUID> occupiedSlotIds
    ) {
        return assignmentId + "|" + classSectionId + "|" + teacherId + "|" + durationPeriods + "|" + occupiedSlotIds;
    }

    private static void validateRooms(
            SchedulingProblem problem,
            List<ScheduledLesson> lessons,
            Map<UUID, TimeSlotSpec> slotById,
            Map<UUID, ClassSectionSpec> classById,
            Map<UUID, AssignmentSpec> assignById,
            List<ScheduleViolation> violations
    ) {
        Map<UUID, SchedulingProblem.RoomSpec> roomById = new HashMap<>();
        for (SchedulingProblem.RoomSpec r : problem.rooms()) {
            roomById.put(r.roomId(), r);
        }

        // Index declared locked rooms by exact lock signature
        Map<String, UUID> lockedRoomBySig = new HashMap<>();
        for (LockedPlacementSpec lp : problem.lockedPlacements()) {
            if (lp.lockedRoomId() != null) {
                lockedRoomBySig.put(
                        lockSignature(lp.assignmentId(), lp.classSectionId(), lp.teacherId(),
                                lp.durationPeriods(), lp.occupiedSlotIds()),
                        lp.lockedRoomId()
                );
            }
        }

        Map<String, List<ScheduledLesson>> roomSlotOcc = new HashMap<>();
        for (ScheduledLesson l : lessons) {
            if (l == null) continue;
            AssignmentSpec as = assignById.get(l.assignmentId());
            if (as == null) continue;
            ClassSectionSpec cs = classById.get(l.classSectionId());
            SchedulingProblem.RoomRequirementSpec req = as.roomRequirement();

            // Locked room preservation
            if (l.locked()) {
                String sig = lockSignature(l.assignmentId(), l.classSectionId(), l.teacherId(),
                        l.durationPeriods(), l.occupiedSlotIds());
                UUID expectedRoom = lockedRoomBySig.get(sig);
                if (expectedRoom != null && !expectedRoom.equals(l.roomId())) {
                    violations.add(new ScheduleViolation("LOCKED_ROOM_VIOLATION", ValidationSeverity.ERROR, "CON-H22",
                            l.assignmentId(), l.teacherId(), l.classSectionId(), l.subjectId(),
                            l.dayId(), null, l.startSlotId(), null,
                            "Locked lesson room does not match required locked room reservation."));
                }
            }

            if (req != null && req.roomFree()) {
                continue;
            }
            if (l.roomId() == null) {
                violations.add(new ScheduleViolation("MISSING_REQUIRED_ROOM", ValidationSeverity.ERROR, "CON-H22",
                        l.assignmentId(), l.teacherId(), l.classSectionId(), l.subjectId(),
                        l.dayId(), null, l.startSlotId(), null,
                        "Room scheduling is enabled, but lesson has no assigned room."));
                continue;
            }
            SchedulingProblem.RoomSpec room = roomById.get(l.roomId());
            if (room == null || !room.active()) {
                violations.add(new ScheduleViolation("UNKNOWN_OR_INACTIVE_ROOM", ValidationSeverity.ERROR, "CON-H22",
                        l.assignmentId(), l.teacherId(), l.classSectionId(), l.subjectId(),
                        l.dayId(), null, l.startSlotId(), null,
                        "Lesson references an unknown or inactive room."));
                continue;
            }
            if (cs != null && cs.studentStrength() != null && room.capacity() < cs.studentStrength()) {
                violations.add(new ScheduleViolation("ROOM_CAPACITY_EXCEEDED", ValidationSeverity.ERROR, "CON-H22",
                        l.assignmentId(), l.teacherId(), l.classSectionId(), l.subjectId(),
                        l.dayId(), null, l.startSlotId(), null,
                        "Room " + room.roomCode() + " capacity (" + room.capacity()
                                + ") is below class strength (" + cs.studentStrength() + ")."));
            }
            if (req != null) {
                if (req.mandatoryRoomId() != null && !req.mandatoryRoomId().equals(room.roomId())) {
                    violations.add(new ScheduleViolation("MANDATORY_ROOM_MISMATCH", ValidationSeverity.ERROR, "CON-H22",
                            l.assignmentId(), l.teacherId(), l.classSectionId(), l.subjectId(),
                            l.dayId(), null, l.startSlotId(), null,
                            "Lesson must use its mandatory room."));
                }
                if (req.requiredCategory() != null && !req.requiredCategory().equals(room.category())) {
                    violations.add(new ScheduleViolation("ROOM_CATEGORY_MISMATCH", ValidationSeverity.ERROR, "CON-H22",
                            l.assignmentId(), l.teacherId(), l.classSectionId(), l.subjectId(),
                            l.dayId(), null, l.startSlotId(), null,
                            "Room " + room.roomCode() + " category (" + room.category()
                                    + ") does not match required " + req.requiredCategory() + "."));
                }
                if (!req.requiredEquipment().isEmpty() && !room.equipmentTags().containsAll(req.requiredEquipment())) {
                    violations.add(new ScheduleViolation("ROOM_EQUIPMENT_MISMATCH", ValidationSeverity.ERROR, "CON-H22",
                            l.assignmentId(), l.teacherId(), l.classSectionId(), l.subjectId(),
                            l.dayId(), null, l.startSlotId(), null,
                            "Room " + room.roomCode() + " lacks required equipment " + req.requiredEquipment() + "."));
                }
            }
            for (UUID sid : l.occupiedSlotIds()) {
                TimeSlotSpec spec = slotById.get(sid);
                if (room.unavailableSlotIds().contains(sid)) {
                    violations.add(new ScheduleViolation("ROOM_UNAVAILABLE", ValidationSeverity.ERROR, "CON-H22",
                            l.assignmentId(), l.teacherId(), l.classSectionId(), l.subjectId(),
                            spec != null ? spec.dayId() : l.dayId(),
                            spec != null ? spec.dayOfWeek() : null,
                            sid,
                            spec != null ? spec.sequenceNo() : null,
                            "Room " + room.roomCode() + " is unavailable during this teaching slot."));
                }
                roomSlotOcc.computeIfAbsent(room.roomId() + ":" + sid, k -> new ArrayList<>()).add(l);
            }
        }

        roomSlotOcc.forEach((key, occList) -> {
            if (occList.size() > 1) {
                ScheduledLesson first = occList.get(0);
                UUID sid = UUID.fromString(key.substring(key.indexOf(':') + 1));
                TimeSlotSpec s = slotById.get(sid);
                SchedulingProblem.RoomSpec room = roomById.get(first.roomId());
                violations.add(new ScheduleViolation("ROOM_COLLISION", ValidationSeverity.ERROR, "CON-H21",
                        first.assignmentId(), first.teacherId(), first.classSectionId(), first.subjectId(),
                        s != null ? s.dayId() : first.dayId(), s != null ? s.dayOfWeek() : null,
                        sid, s != null ? s.sequenceNo() : null,
                        "Room " + (room != null ? room.roomCode() : first.roomId())
                                + " is double-booked across " + occList.size() + " lessons in this slot."));
            }
        });
    }
}
