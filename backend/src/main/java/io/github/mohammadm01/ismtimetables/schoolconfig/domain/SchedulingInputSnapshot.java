package io.github.mohammadm01.ismtimetables.schoolconfig.domain;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Pure, deeply immutable, solver-independent scheduling input snapshot for a single consistent
 * {@code schedulingConfigRevision}. Zero JPA, Spring, HTTP, or OR-Tools dependencies.
 * <p>
 * Every collection field is defensively copied with {@link List#copyOf} in its compact constructor
 * so callers cannot mutate snapshot contents after assembly.
 * <p>
 * Future Phase 15 generation jobs persist this snapshot's revision and reject stale results
 * whenever {@code schools.scheduling_config_revision} advances past {@code schedulingConfigRevision}.
 */
public record SchedulingInputSnapshot(
        UUID schoolId,
        UUID academicYearId,
        long schedulingConfigRevision,
        long calendarRevision,
        boolean breakResetsConsecutive,
        SchedulingRulesPolicy.SoftWeights softWeights,
        String ruleProfileName,
        int ruleProfileVersion,
        List<Integer> workingDaysOfWeek,
        List<SlotSnapshot> teachingSlots,
        List<TeacherSnapshot> teachers,
        List<ClassSnapshot> classes,
        List<AssignmentSnapshot> assignments,
        List<SubjectSlotPrefSnapshot> subjectSlotPreferences,
        List<LockedLessonSnapshot> lockedLessons,
        int totalRequiredPeriods,
        int totalValidAssignedPeriods,
        int totalUnassignedPeriods,
        int totalInvalidAssignedPeriods,
        int totalLockedPeriods,
        int totalRemainingPeriods,
        boolean inputsValid,
        List<String> blockingIssues
) {

    public SchedulingInputSnapshot {
        Objects.requireNonNull(schoolId, "schoolId must not be null");
        Objects.requireNonNull(academicYearId, "academicYearId must not be null");
        Objects.requireNonNull(softWeights, "softWeights must not be null");
        Objects.requireNonNull(ruleProfileName, "ruleProfileName must not be null");
        workingDaysOfWeek = List.copyOf(workingDaysOfWeek);
        teachingSlots = List.copyOf(teachingSlots);
        teachers = List.copyOf(teachers);
        classes = List.copyOf(classes);
        assignments = List.copyOf(assignments);
        subjectSlotPreferences = List.copyOf(subjectSlotPreferences);
        lockedLessons = List.copyOf(lockedLessons);
        blockingIssues = List.copyOf(blockingIssues);
    }

    public record SlotSnapshot(
            UUID slotId,
            UUID dayId,
            int dayOfWeek,
            int sequenceNo,
            int teachingSequenceNo,
            int breakGroupNo,
            String startTime,
            String endTime,
            boolean adjacentToNextTeachingSlot
    ) {
        public SlotSnapshot {
            Objects.requireNonNull(slotId, "slotId must not be null");
            Objects.requireNonNull(dayId, "dayId must not be null");
            Objects.requireNonNull(startTime, "startTime must not be null");
            Objects.requireNonNull(endTime, "endTime must not be null");
        }
    }

    public record TeacherSnapshot(
            UUID teacherId,
            boolean principalProfile,
            int maxDailyPeriods,
            int maxWeeklyPeriods,
            Integer exactWeeklyTarget,
            Integer preferredWeeklyTarget,
            Integer minFreePeriodsPerDay,
            Integer minFreePeriodsPerWeek,
            Integer maxConsecutivePeriods,
            int effectiveWeeklyUpperBound,
            List<UUID> hardBlockedSlotIds,
            List<UUID> adminFreeSlotIds,
            List<UUID> preferredSlotIds
    ) {
        public TeacherSnapshot {
            Objects.requireNonNull(teacherId, "teacherId must not be null");
            hardBlockedSlotIds = List.copyOf(hardBlockedSlotIds);
            adminFreeSlotIds = List.copyOf(adminFreeSlotIds);
            preferredSlotIds = List.copyOf(preferredSlotIds);
        }
    }

    public record ClassSnapshot(
            UUID classSectionId,
            UUID standardId,
            String displayName,
            int effectiveAvailablePeriods,
            List<UUID> unavailableSlotIds
    ) {
        public ClassSnapshot {
            Objects.requireNonNull(classSectionId, "classSectionId must not be null");
            Objects.requireNonNull(standardId, "standardId must not be null");
            Objects.requireNonNull(displayName, "displayName must not be null");
            unavailableSlotIds = List.copyOf(unavailableSlotIds);
        }
    }

    public record AssignmentSnapshot(
            UUID assignmentId,
            UUID classSectionId,
            UUID standardId,
            UUID subjectId,
            UUID teacherId,
            int requiredSingles,
            int requiredDoubles,
            int lockedSingles,
            int lockedDoubles,
            int remainingSingles,
            int remainingDoubles,
            Integer dailyMaxPeriods,
            Integer minDistinctDays
    ) {
        public AssignmentSnapshot {
            Objects.requireNonNull(assignmentId, "assignmentId must not be null");
            Objects.requireNonNull(classSectionId, "classSectionId must not be null");
            Objects.requireNonNull(subjectId, "subjectId must not be null");
            Objects.requireNonNull(teacherId, "teacherId must not be null");
        }
    }

    public record SubjectSlotPrefSnapshot(
            UUID classSectionId,
            UUID subjectId,
            UUID timeSlotId,
            SubjectSlotPreferenceType preferenceType
    ) {
        public SubjectSlotPrefSnapshot {
            Objects.requireNonNull(classSectionId, "classSectionId must not be null");
            Objects.requireNonNull(subjectId, "subjectId must not be null");
            Objects.requireNonNull(timeSlotId, "timeSlotId must not be null");
            Objects.requireNonNull(preferenceType, "preferenceType must not be null");
        }
    }

    public record LockedLessonSnapshot(
            UUID lockId,
            UUID teachingAssignmentId,
            UUID classSectionId,
            UUID teacherId,
            int durationPeriods,
            List<UUID> occupiedSlotIds
    ) {
        public LockedLessonSnapshot {
            Objects.requireNonNull(lockId, "lockId must not be null");
            Objects.requireNonNull(teachingAssignmentId, "teachingAssignmentId must not be null");
            Objects.requireNonNull(classSectionId, "classSectionId must not be null");
            Objects.requireNonNull(teacherId, "teacherId must not be null");
            occupiedSlotIds = List.copyOf(occupiedSlotIds);
        }
    }
}
