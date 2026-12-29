package io.github.mohammadm01.ismtimetables.schoolconfig.domain;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable, safe display-only metadata captured at generation job submission time.
 * Allows historical timetable views (class, teacher, consolidated, analytics) to render
 * exact days, breaks, variable periods, entity labels, and availability states without
 * exposing raw internal solver JSON or combining old placements with mutable school config.
 */
public record SchedulingDisplayMetadata(
        UUID academicYearId,
        long schedulingConfigRevision,
        long calendarRevision,
        String ruleProfileName,
        int ruleProfileVersion,
        boolean breakResetsConsecutive,
        List<DayMetadata> days,
        List<ClassMetadata> classes,
        List<TeacherMetadata> teachers,
        List<SubjectMetadata> subjects,
        List<AssignmentMetadata> assignments
) {
    public SchedulingDisplayMetadata {
        Objects.requireNonNull(academicYearId, "academicYearId must not be null");
        Objects.requireNonNull(ruleProfileName, "ruleProfileName must not be null");
        days = List.copyOf(days);
        classes = List.copyOf(classes);
        teachers = List.copyOf(teachers);
        subjects = List.copyOf(subjects);
        assignments = List.copyOf(assignments);
    }

    public record SlotMetadata(
            UUID slotId,
            int sequenceNo,
            Integer teachingSequenceNo,
            int breakGroupNo,
            String slotType,
            String label,
            String startTime,
            String endTime,
            boolean adjacentToNextTeachingSlot
    ) {
    }

    public record DayMetadata(
            UUID dayId,
            int dayOfWeek,
            boolean workingDay,
            List<SlotMetadata> slots
    ) {
        public DayMetadata {
            slots = List.copyOf(slots);
        }
    }

    public record ClassMetadata(
            UUID classSectionId,
            UUID standardId,
            String standardName,
            String divisionLabel,
            String displayName,
            int effectiveAvailablePeriods,
            List<UUID> unavailableSlotIds
    ) {
        public ClassMetadata {
            unavailableSlotIds = List.copyOf(unavailableSlotIds);
        }
    }

    public record TeacherMetadata(
            UUID teacherId,
            String teacherCode,
            String displayName,
            boolean principalProfile,
            int maxDailyPeriods,
            int maxWeeklyPeriods,
            List<UUID> hardBlockedSlotIds,
            List<UUID> adminFreeSlotIds,
            List<UUID> preferredSlotIds
    ) {
        public TeacherMetadata {
            hardBlockedSlotIds = List.copyOf(hardBlockedSlotIds);
            adminFreeSlotIds = List.copyOf(adminFreeSlotIds);
            preferredSlotIds = List.copyOf(preferredSlotIds);
        }
    }

    public record SubjectMetadata(
            UUID subjectId,
            String code,
            String name,
            String colorHex,
            String category
    ) {
    }

    public record AssignmentMetadata(
            UUID assignmentId,
            UUID classSectionId,
            UUID subjectId,
            UUID teacherId,
            int requiredPeriods,
            int requiredSingles,
            int requiredDoubles,
            int lockedPeriods
    ) {
    }

    public record SnapshotBundle(
            SchedulingInputSnapshot snapshot,
            SchedulingDisplayMetadata displayMetadata
    ) {
    }
}

