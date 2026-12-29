package io.github.mohammadm01.ismtimetables.scheduler.domain;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Pure, deeply immutable, scheduler-owned problem definition containing all V1.0 inputs
 * plus optional Phase F13 room/resource scheduling inputs.
 * <p>
 * Zero dependencies on Spring, JPA, HTTP, {@code schoolconfig}, or Google OR-Tools.
 * Carries zero sensitive user, account, session, or authentication data.
 */
public record SchedulingProblem(
        UUID schoolId,
        UUID academicYearId,
        long schedulingConfigRevision,
        long calendarRevision,
        boolean breakResetsConsecutive,
        SoftRuleWeights softWeights,
        List<Integer> workingDaysOfWeek,
        List<TimeSlotSpec> teachingSlots,
        List<TeacherSpec> teachers,
        List<ClassSectionSpec> classes,
        List<AssignmentSpec> assignments,
        List<SubjectSlotPrefSpec> subjectSlotPreferences,
        List<LockedPlacementSpec> lockedPlacements,
        boolean roomSchedulingEnabled,
        List<RoomSpec> rooms,
        RoomSoftWeights roomSoftWeights
) {
    /** Backward-compatible 13-arg constructor with room scheduling disabled. */
    public SchedulingProblem(
            UUID schoolId,
            UUID academicYearId,
            long schedulingConfigRevision,
            long calendarRevision,
            boolean breakResetsConsecutive,
            SoftRuleWeights softWeights,
            List<Integer> workingDaysOfWeek,
            List<TimeSlotSpec> teachingSlots,
            List<TeacherSpec> teachers,
            List<ClassSectionSpec> classes,
            List<AssignmentSpec> assignments,
            List<SubjectSlotPrefSpec> subjectSlotPreferences,
            List<LockedPlacementSpec> lockedPlacements
    ) {
        this(schoolId, academicYearId, schedulingConfigRevision, calendarRevision,
                breakResetsConsecutive, softWeights, workingDaysOfWeek, teachingSlots,
                teachers, classes, assignments, subjectSlotPreferences, lockedPlacements,
                false, List.of(), RoomSoftWeights.ZERO);
    }

    public SchedulingProblem {
        Objects.requireNonNull(schoolId, "schoolId must not be null");
        Objects.requireNonNull(academicYearId, "academicYearId must not be null");
        Objects.requireNonNull(softWeights, "softWeights must not be null");
        workingDaysOfWeek = List.copyOf(workingDaysOfWeek);
        teachingSlots = List.copyOf(teachingSlots);
        teachers = List.copyOf(teachers);
        classes = List.copyOf(classes);
        assignments = List.copyOf(assignments);
        subjectSlotPreferences = List.copyOf(subjectSlotPreferences);
        lockedPlacements = List.copyOf(lockedPlacements);
        rooms = rooms == null ? List.of() : List.copyOf(rooms);
        roomSoftWeights = roomSoftWeights == null ? RoomSoftWeights.ZERO : roomSoftWeights;
    }

    public enum SubjectSlotPref {
        PREFERRED, AVOIDED, PROHIBITED
    }

    public record SoftRuleWeights(
            int balancedDailyLoad,
            int minimizeTeacherGaps,
            int subjectDistribution,
            int preferredMorningSubjects,
            int avoidLateSubjects,
            int preferredTeacherPeriods,
            int balancedFreeSpread,
            int avoidAdjacentSingles
    ) {
    }

    public record RoomSoftWeights(
            int homeRoomBonus,
            int minimizeRoomChanges,
            int minimizeBuildingChanges,
            int preferredSubjectRoom,
            int avoidUnnecessaryLab
    ) {
        public static final RoomSoftWeights ZERO = new RoomSoftWeights(0, 0, 0, 0, 0);
    }

    public record RoomSpec(
            UUID roomId,
            String roomCode,
            String category,
            String building,
            String floorLabel,
            int capacity,
            Set<String> equipmentTags,
            boolean active,
            Set<UUID> unavailableSlotIds,
            Set<UUID> preferredSlotIds
    ) {
        public RoomSpec {
            Objects.requireNonNull(roomId, "roomId must not be null");
            Objects.requireNonNull(roomCode, "roomCode must not be null");
            category = category == null ? "REGULAR_CLASSROOM" : category;
            building = building == null ? "Main" : building;
            floorLabel = floorLabel == null ? "Ground" : floorLabel;
            equipmentTags = equipmentTags == null ? Set.of() : Set.copyOf(equipmentTags);
            unavailableSlotIds = unavailableSlotIds == null ? Set.of() : Set.copyOf(unavailableSlotIds);
            preferredSlotIds = preferredSlotIds == null ? Set.of() : Set.copyOf(preferredSlotIds);
        }

        public boolean isSpecialistLab() {
            return "COMPUTER_LAB".equals(category)
                    || "SCIENCE_LAB".equals(category)
                    || "ART_MUSIC_ROOM".equals(category)
                    || "AUDITORIUM".equals(category)
                    || "SPORTS_GROUND".equals(category);
        }
    }

    public record RoomRequirementSpec(
            String requiredCategory,
            Set<String> requiredEquipment,
            UUID mandatoryRoomId,
            UUID preferredRoomId,
            boolean roomFree,
            boolean shareAcrossStandards
    ) {
        public RoomRequirementSpec {
            requiredEquipment = requiredEquipment == null ? Set.of() : Set.copyOf(requiredEquipment);
        }

        public boolean hasSpecialistRequirement() {
            return requiredCategory != null || mandatoryRoomId != null || !requiredEquipment.isEmpty();
        }
    }

    public record TimeSlotSpec(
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
        public TimeSlotSpec {
            Objects.requireNonNull(slotId, "slotId must not be null");
            Objects.requireNonNull(dayId, "dayId must not be null");
            Objects.requireNonNull(startTime, "startTime must not be null");
            Objects.requireNonNull(endTime, "endTime must not be null");
        }
    }

    public record TeacherSpec(
            UUID teacherId,
            boolean principalProfile,
            int maxDailyPeriods,
            int maxWeeklyPeriods,
            Integer exactWeeklyTarget,
            Integer preferredWeeklyTarget,
            Integer minFreePeriodsPerDay,
            Integer minFreePeriodsPerWeek,
            Integer maxConsecutivePeriods,
            Set<UUID> hardBlockedSlotIds,
            Set<UUID> adminFreeSlotIds,
            Set<UUID> preferredSlotIds
    ) {
        public TeacherSpec {
            Objects.requireNonNull(teacherId, "teacherId must not be null");
            hardBlockedSlotIds = Set.copyOf(hardBlockedSlotIds);
            adminFreeSlotIds = Set.copyOf(adminFreeSlotIds);
            preferredSlotIds = Set.copyOf(preferredSlotIds);
        }
    }

    public record ClassSectionSpec(
            UUID classSectionId,
            UUID standardId,
            String displayName,
            Set<UUID> unavailableSlotIds,
            Integer studentStrength,
            UUID homeRoomId,
            Set<UUID> permittedRoomIds
    ) {
        /** Backward-compatible 4-arg constructor. */
        public ClassSectionSpec(
                UUID classSectionId,
                UUID standardId,
                String displayName,
                Set<UUID> unavailableSlotIds
        ) {
            this(classSectionId, standardId, displayName, unavailableSlotIds, null, null, Set.of());
        }

        public ClassSectionSpec {
            Objects.requireNonNull(classSectionId, "classSectionId must not be null");
            Objects.requireNonNull(standardId, "standardId must not be null");
            Objects.requireNonNull(displayName, "displayName must not be null");
            unavailableSlotIds = Set.copyOf(unavailableSlotIds);
            permittedRoomIds = permittedRoomIds == null ? Set.of() : Set.copyOf(permittedRoomIds);
        }
    }

    public record AssignmentSpec(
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
            Integer minDistinctDays,
            RoomRequirementSpec roomRequirement
    ) {
        /** Backward-compatible 13-arg constructor. */
        public AssignmentSpec(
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
            this(assignmentId, classSectionId, standardId, subjectId, teacherId,
                    requiredSingles, requiredDoubles, lockedSingles, lockedDoubles,
                    remainingSingles, remainingDoubles, dailyMaxPeriods, minDistinctDays, null);
        }

        public AssignmentSpec {
            Objects.requireNonNull(assignmentId, "assignmentId must not be null");
            Objects.requireNonNull(classSectionId, "classSectionId must not be null");
            Objects.requireNonNull(subjectId, "subjectId must not be null");
            Objects.requireNonNull(teacherId, "teacherId must not be null");
        }

        public int requiredWeeklyPeriods() {
            return requiredSingles + (2 * requiredDoubles);
        }

        public int lockedPeriods() {
            return lockedSingles + (2 * lockedDoubles);
        }

        public int remainingPeriods() {
            return remainingSingles + (2 * remainingDoubles);
        }
    }

    public record SubjectSlotPrefSpec(
            UUID classSectionId,
            UUID subjectId,
            UUID timeSlotId,
            SubjectSlotPref preference
    ) {
        public SubjectSlotPrefSpec {
            Objects.requireNonNull(classSectionId, "classSectionId must not be null");
            Objects.requireNonNull(subjectId, "subjectId must not be null");
            Objects.requireNonNull(timeSlotId, "timeSlotId must not be null");
            Objects.requireNonNull(preference, "preference must not be null");
        }
    }

    public record LockedPlacementSpec(
            UUID lockId,
            UUID assignmentId,
            UUID classSectionId,
            UUID teacherId,
            int durationPeriods,
            List<UUID> occupiedSlotIds,
            UUID lockedRoomId
    ) {
        /** Backward-compatible 6-arg constructor. */
        public LockedPlacementSpec(
                UUID lockId,
                UUID assignmentId,
                UUID classSectionId,
                UUID teacherId,
                int durationPeriods,
                List<UUID> occupiedSlotIds
        ) {
            this(lockId, assignmentId, classSectionId, teacherId, durationPeriods, occupiedSlotIds, null);
        }

        public LockedPlacementSpec {
            Objects.requireNonNull(lockId, "lockId must not be null");
            Objects.requireNonNull(assignmentId, "assignmentId must not be null");
            Objects.requireNonNull(classSectionId, "classSectionId must not be null");
            Objects.requireNonNull(teacherId, "teacherId must not be null");
            occupiedSlotIds = List.copyOf(occupiedSlotIds);
        }
    }
}
