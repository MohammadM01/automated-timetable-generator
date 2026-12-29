package io.github.mohammadm01.ismtimetables.rooms.domain;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Pure domain records and enums for optional classroom, laboratory, and resource allocation.
 */
public final class RoomModels {

    private RoomModels() {
    }

    public enum RoomCategory {
        REGULAR_CLASSROOM,
        COMPUTER_LAB,
        SCIENCE_LAB,
        LIBRARY,
        AUDITORIUM,
        SPORTS_GROUND,
        ART_MUSIC_ROOM,
        CUSTOM
    }

    public enum RoomAvailabilityType {
        UNAVAILABLE,
        PREFERRED
    }

    public record RoomSettings(
            UUID schoolId,
            boolean roomSchedulingEnabled,
            int homeRoomBonusWeight,
            int minimizeRoomChangesWeight,
            int minimizeBuildingChangesWeight,
            int preferredSubjectRoomWeight,
            int avoidUnnecessaryLabWeight,
            long versionLock,
            Instant updatedAt
    ) {
        public static RoomSettings defaultDisabled(UUID schoolId) {
            return new RoomSettings(schoolId, false, 25, 15, 20, 30, 20, 0L, Instant.EPOCH);
        }
    }

    public record RoomRecord(
            UUID id,
            UUID schoolId,
            String roomCode,
            String displayName,
            RoomCategory category,
            String customCategoryLabel,
            String building,
            String floorLabel,
            int capacity,
            List<String> equipmentTags,
            boolean active,
            String notes,
            long versionLock,
            Instant createdAt,
            Instant updatedAt
    ) {
    }

    public record RoomAvailabilityOverride(
            UUID id,
            UUID roomId,
            UUID timeSlotId,
            RoomAvailabilityType availabilityType,
            String reason
    ) {
    }

    public record ClassRoomPolicy(
            UUID classSectionId,
            Integer studentStrength,
            UUID homeRoomId,
            Set<UUID> permittedRoomIds,
            long versionLock
    ) {
    }

    public record SubjectRoomRequirement(
            UUID id,
            UUID subjectId,
            UUID standardId,
            UUID classSectionId,
            RoomCategory requiredCategory,
            List<String> requiredEquipment,
            UUID mandatoryRoomId,
            UUID preferredRoomId,
            boolean roomFree,
            boolean shareAcrossStandards,
            long versionLock
    ) {
    }

    public record LockedLessonRoom(
            UUID lockId,
            UUID roomId
    ) {
    }

    public record RoomReadinessIssue(
            String severity,
            String code,
            String message,
            UUID entityId
    ) {
    }

    public record RoomUtilizationRow(
            UUID roomId,
            String roomCode,
            String displayName,
            RoomCategory category,
            String building,
            int capacity,
            int occupiedPeriods,
            int availablePeriods,
            double utilizationPercent
    ) {
    }

    public record AvailableRoomView(
            UUID roomId,
            String roomCode,
            String displayName,
            RoomCategory category,
            String building,
            String floorLabel,
            int capacity,
            List<String> equipmentTags
    ) {
    }

    public record RoomSnapshotData(
            RoomSettings settings,
            List<RoomRecord> rooms,
            List<RoomAvailabilityOverride> availabilityOverrides,
            List<ClassRoomPolicy> classPolicies,
            List<SubjectRoomRequirement> subjectRequirements,
            List<LockedLessonRoom> lockedLessonRooms
    ) {
    }
}
