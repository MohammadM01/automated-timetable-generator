package io.github.mohammadm01.ismtimetables.generation.application;

import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.AssignmentSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.ClassSectionSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.LockedPlacementSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.SoftRuleWeights;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.SubjectSlotPref;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.SubjectSlotPrefSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TeacherSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TimeSlotSpec;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingInputSnapshot;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingInputSnapshot.AssignmentSnapshot;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingInputSnapshot.ClassSnapshot;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingInputSnapshot.LockedLessonSnapshot;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingInputSnapshot.SlotSnapshot;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingInputSnapshot.SubjectSlotPrefSnapshot;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingInputSnapshot.TeacherSnapshot;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingRulesPolicy;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SubjectSlotPreferenceType;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Pure anti-corruption adapter converting {@code schoolconfig.domain.SchedulingInputSnapshot}
 * into the scheduler-owned, deeply immutable {@link SchedulingProblem}.
 * <p>
 * Keeps {@code scheduler} 100% decoupled from {@code schoolconfig} and can execute safely
 * after the Hibernate persistence context and database transaction are closed.
 */
public final class SchedulingInputAdapter {

    private SchedulingInputAdapter() {
    }

    public static SchedulingProblem adapt(SchedulingInputSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot must not be null");
        if (!snapshot.inputsValid()) {
            throw new IllegalArgumentException(
                    "SchedulingInputSnapshot is invalid and cannot be adapted for solving: "
                            + String.join("; ", snapshot.blockingIssues()));
        }

        SchedulingRulesPolicy.SoftWeights sw = snapshot.softWeights();
        SoftRuleWeights weights = new SoftRuleWeights(
                sw.balancedDailyLoad(),
                sw.minimizeTeacherGaps(),
                sw.subjectDistribution(),
                sw.preferredMorningSubjects(),
                sw.avoidLateSubjects(),
                sw.preferredTeacherPeriods(),
                sw.balancedFreeSpread(),
                sw.avoidAdjacentSingles()
        );

        Set<UUID> seenSlots = new HashSet<>();
        List<TimeSlotSpec> slots = new ArrayList<>(snapshot.teachingSlots().size());
        for (SlotSnapshot s : snapshot.teachingSlots()) {
            if (!seenSlots.add(s.slotId())) {
                throw new IllegalArgumentException("Duplicate teaching slotId in snapshot: " + s.slotId());
            }
            slots.add(new TimeSlotSpec(
                    s.slotId(), s.dayId(), s.dayOfWeek(), s.sequenceNo(),
                    s.teachingSequenceNo(), s.breakGroupNo(), s.startTime(), s.endTime(),
                    s.adjacentToNextTeachingSlot()
            ));
        }

        Set<UUID> seenTeachers = new HashSet<>();
        List<TeacherSpec> teachers = new ArrayList<>(snapshot.teachers().size());
        for (TeacherSnapshot t : snapshot.teachers()) {
            if (!seenTeachers.add(t.teacherId())) {
                throw new IllegalArgumentException("Duplicate teacherId in snapshot: " + t.teacherId());
            }
            teachers.add(new TeacherSpec(
                    t.teacherId(), t.principalProfile(), t.maxDailyPeriods(), t.maxWeeklyPeriods(),
                    t.exactWeeklyTarget(), t.preferredWeeklyTarget(),
                    t.minFreePeriodsPerDay(), t.minFreePeriodsPerWeek(), t.maxConsecutivePeriods(),
                    Set.copyOf(t.hardBlockedSlotIds()),
                    Set.copyOf(t.adminFreeSlotIds()),
                    Set.copyOf(t.preferredSlotIds())
            ));
        }

        Set<UUID> seenClasses = new HashSet<>();
        List<ClassSectionSpec> classes = new ArrayList<>(snapshot.classes().size());
        for (ClassSnapshot c : snapshot.classes()) {
            if (!seenClasses.add(c.classSectionId())) {
                throw new IllegalArgumentException("Duplicate classSectionId in snapshot: " + c.classSectionId());
            }
            classes.add(new ClassSectionSpec(
                    c.classSectionId(), c.standardId(), c.displayName(),
                    Set.copyOf(c.unavailableSlotIds())
            ));
        }

        Set<UUID> seenAssigns = new HashSet<>();
        List<AssignmentSpec> assignments = new ArrayList<>(snapshot.assignments().size());
        for (AssignmentSnapshot a : snapshot.assignments()) {
            if (!seenAssigns.add(a.assignmentId())) {
                throw new IllegalArgumentException("Duplicate assignmentId in snapshot: " + a.assignmentId());
            }
            if (!seenClasses.contains(a.classSectionId())) {
                throw new IllegalArgumentException("Assignment references unknown classSectionId: " + a.classSectionId());
            }
            if (!seenTeachers.contains(a.teacherId())) {
                throw new IllegalArgumentException("Assignment references unknown teacherId: " + a.teacherId());
            }
            assignments.add(new AssignmentSpec(
                    a.assignmentId(), a.classSectionId(), a.standardId(), a.subjectId(), a.teacherId(),
                    a.requiredSingles(), a.requiredDoubles(),
                    a.lockedSingles(), a.lockedDoubles(),
                    a.remainingSingles(), a.remainingDoubles(),
                    a.dailyMaxPeriods(), a.minDistinctDays()
            ));
        }

        List<SubjectSlotPrefSpec> prefs = new ArrayList<>(snapshot.subjectSlotPreferences().size());
        for (SubjectSlotPrefSnapshot p : snapshot.subjectSlotPreferences()) {
            prefs.add(new SubjectSlotPrefSpec(
                    p.classSectionId(), p.subjectId(), p.timeSlotId(), mapPref(p.preferenceType())
            ));
        }

        Set<UUID> seenLocks = new HashSet<>();
        List<LockedPlacementSpec> locks = new ArrayList<>(snapshot.lockedLessons().size());
        for (LockedLessonSnapshot l : snapshot.lockedLessons()) {
            if (!seenLocks.add(l.lockId())) {
                throw new IllegalArgumentException("Duplicate lockId in snapshot: " + l.lockId());
            }
            if (!seenAssigns.contains(l.teachingAssignmentId())) {
                throw new IllegalArgumentException("Locked lesson references unknown assignmentId: " + l.teachingAssignmentId());
            }
            locks.add(new LockedPlacementSpec(
                    l.lockId(), l.teachingAssignmentId(), l.classSectionId(),
                    l.teacherId(), l.durationPeriods(), l.occupiedSlotIds()
            ));
        }

        return new SchedulingProblem(
                snapshot.schoolId(),
                snapshot.academicYearId(),
                snapshot.schedulingConfigRevision(),
                snapshot.calendarRevision(),
                snapshot.breakResetsConsecutive(),
                weights,
                snapshot.workingDaysOfWeek(),
                slots,
                teachers,
                classes,
                assignments,
                prefs,
                locks
        );
    }

    private static SubjectSlotPref mapPref(SubjectSlotPreferenceType t) {
        return switch (t) {
            case PREFERRED -> SubjectSlotPref.PREFERRED;
            case AVOIDED -> SubjectSlotPref.AVOIDED;
            case PROHIBITED -> SubjectSlotPref.PROHIBITED;
        };
    }
}
