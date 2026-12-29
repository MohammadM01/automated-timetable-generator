package io.github.mohammadm01.ismtimetables.rooms.application;

import io.github.mohammadm01.ismtimetables.audit.application.AuditCommand;
import io.github.mohammadm01.ismtimetables.audit.application.AuditService;
import io.github.mohammadm01.ismtimetables.audit.domain.AuditOutcome;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.AvailableRoomView;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.ClassRoomPolicy;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.LockedLessonRoom;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.RoomAvailabilityOverride;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.RoomCategory;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.RoomReadinessIssue;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.RoomRecord;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.RoomSettings;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.RoomSnapshotData;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.RoomUtilizationRow;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.SubjectRoomRequirement;
import io.github.mohammadm01.ismtimetables.rooms.infrastructure.RoomStore;
import io.github.mohammadm01.ismtimetables.shared.error.ApiException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Application service for optional classroom, laboratory, and resource management.
 */
@Service
public class RoomService implements RoomOperations {

    private final RoomStore store;
    private final AuditService auditService;

    public RoomService(RoomStore store, AuditService auditService) {
        this.store = store;
        this.auditService = auditService;
    }

    @Override
    @Transactional(readOnly = true)
    public RoomSettings getSettings(UUID schoolId) {
        return store.findSettings(schoolId);
    }

    @Transactional
    public RoomSettings updateSettings(
            UUID schoolId,
            UUID actorUserId,
            boolean enabled,
            int homeRoomBonus,
            int minRoomChanges,
            int minBuildingChanges,
            int preferredSubjectRoom,
            int avoidUnnecessaryLab,
            Long expectedVersion
    ) {
        try {
            RoomSettings updated = store.upsertSettings(
                    schoolId, enabled, homeRoomBonus, minRoomChanges, minBuildingChanges,
                    preferredSubjectRoom, avoidUnnecessaryLab, expectedVersion
            );
            audit(schoolId, actorUserId, "ROOM_SETTINGS_UPDATED", "ROOM_SETTINGS",
                    schoolId, Map.of("enabled", enabled));
            return updated;
        } catch (IllegalStateException ex) {
            throw new ApiException(HttpStatus.PRECONDITION_FAILED, "STALE_VERSION",
                    "Room settings were updated by another session. Refresh and retry.");
        }
    }

    @Transactional(readOnly = true)
    public List<RoomRecord> listRooms(UUID schoolId, boolean activeOnly, RoomCategory category, String search) {
        return store.listRooms(schoolId, activeOnly, category, search);
    }

    @Transactional(readOnly = true)
    public RoomRecord getRoom(UUID schoolId, UUID roomId) {
        return store.findRoom(schoolId, roomId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ROOM_NOT_FOUND", "Room not found."));
    }

    @Transactional
    public RoomRecord createRoom(
            UUID schoolId,
            UUID actorUserId,
            String roomCode,
            String displayName,
            RoomCategory category,
            String customCategoryLabel,
            String building,
            String floorLabel,
            int capacity,
            List<String> equipmentTags,
            String notes
    ) {
        if (roomCode == null || roomCode.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ROOM_CODE", "Room code is required.");
        }
        if (displayName == null || displayName.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ROOM_NAME", "Room display name is required.");
        }
        if (capacity <= 0 || capacity > 5000) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CAPACITY", "Room capacity must be between 1 and 5000.");
        }
        try {
            RoomRecord created = store.insertRoom(
                    schoolId, roomCode, displayName,
                    category == null ? RoomCategory.REGULAR_CLASSROOM : category,
                    customCategoryLabel, building, floorLabel, capacity, equipmentTags, notes
            );
            audit(schoolId, actorUserId, "ROOM_CREATED", "ROOM",
                    created.id(), Map.of("roomCode", created.roomCode(), "category", created.category().name()));
            return created;
        } catch (DuplicateKeyException ex) {
            throw new ApiException(HttpStatus.CONFLICT, "DUPLICATE_ROOM_CODE",
                    "A room with code '" + roomCode.trim().toUpperCase() + "' already exists.");
        }
    }

    @Transactional
    public List<RoomRecord> bulkCreateRooms(
            UUID schoolId,
            UUID actorUserId,
            List<BulkRoomSpec> items
    ) {
        if (items == null || items.isEmpty() || items.size() > 200) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_BULK_SIZE",
                    "Provide between 1 and 200 rooms per bulk creation request.");
        }
        List<RoomRecord> created = new ArrayList<>(items.size());
        for (BulkRoomSpec spec : items) {
            created.add(createRoom(
                    schoolId, actorUserId, spec.roomCode(), spec.displayName(), spec.category(),
                    spec.customCategoryLabel(), spec.building(), spec.floorLabel(),
                    spec.capacity(), spec.equipmentTags(), spec.notes()
            ));
        }
        return created;
    }

    public record BulkRoomSpec(
            String roomCode,
            String displayName,
            RoomCategory category,
            String customCategoryLabel,
            String building,
            String floorLabel,
            int capacity,
            List<String> equipmentTags,
            String notes
    ) {
    }

    @Transactional
    public RoomRecord updateRoom(
            UUID schoolId,
            UUID actorUserId,
            UUID roomId,
            long expectedVersion,
            String roomCode,
            String displayName,
            RoomCategory category,
            String customCategoryLabel,
            String building,
            String floorLabel,
            int capacity,
            List<String> equipmentTags,
            boolean active,
            String notes
    ) {
        RoomRecord existing = getRoom(schoolId, roomId);
        if (existing.active() && !active) {
            int blockers = store.countActiveDeactivationBlockers(schoolId, roomId);
            if (blockers > 0) {
                throw new ApiException(HttpStatus.CONFLICT, "ROOM_IN_USE",
                        "Room cannot be deactivated while referenced by " + blockers
                                + " home-room, mandatory-room, or locked-lesson assignment(s).");
            }
        }
        try {
            RoomRecord updated = store.updateRoom(
                    schoolId, roomId, expectedVersion, roomCode, displayName,
                    category == null ? existing.category() : category,
                    customCategoryLabel, building, floorLabel, capacity, equipmentTags, active, notes
            );
            audit(schoolId, actorUserId, "ROOM_UPDATED", "ROOM",
                    roomId, Map.of("roomCode", updated.roomCode(), "active", active));
            return updated;
        } catch (DuplicateKeyException ex) {
            throw new ApiException(HttpStatus.CONFLICT, "DUPLICATE_ROOM_CODE",
                    "A room with code '" + roomCode.trim().toUpperCase() + "' already exists.");
        } catch (IllegalStateException ex) {
            throw new ApiException(HttpStatus.PRECONDITION_FAILED, "STALE_VERSION",
                    "Room was modified by another session. Refresh and retry.");
        }
    }

    @Transactional(readOnly = true)
    public List<RoomAvailabilityOverride> listAvailability(UUID schoolId, UUID academicYearId, UUID roomId) {
        return store.listAvailability(schoolId, academicYearId, roomId);
    }

    @Transactional
    public List<RoomAvailabilityOverride> saveAvailability(
            UUID schoolId,
            UUID actorUserId,
            UUID academicYearId,
            UUID roomId,
            List<RoomAvailabilityOverride> entries
    ) {
        getRoom(schoolId, roomId);
        store.replaceRoomAvailability(schoolId, academicYearId, roomId, entries == null ? List.of() : entries);
        audit(schoolId, actorUserId, "ROOM_AVAILABILITY_UPDATED", "ROOM",
                roomId, Map.of("overrideCount", entries == null ? 0 : entries.size()));
        return store.listAvailability(schoolId, academicYearId, roomId);
    }

    @Transactional(readOnly = true)
    public List<ClassRoomPolicy> listClassPolicies(UUID schoolId, UUID academicYearId) {
        return store.listClassPolicies(schoolId, academicYearId);
    }

    @Transactional
    public ClassRoomPolicy saveClassPolicy(
            UUID schoolId,
            UUID actorUserId,
            UUID academicYearId,
            UUID classSectionId,
            Integer studentStrength,
            UUID homeRoomId,
            Set<UUID> permittedRoomIds
    ) {
        if (homeRoomId != null) {
            RoomRecord home = getRoom(schoolId, homeRoomId);
            if (!home.active()) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INACTIVE_ROOM",
                        "Home room '" + home.roomCode() + "' is inactive.");
            }
            if (studentStrength != null && studentStrength > home.capacity()) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "ROOM_CAPACITY_EXCEEDED",
                        "Home room '" + home.roomCode() + "' capacity (" + home.capacity()
                                + ") is smaller than class strength (" + studentStrength + ").");
            }
        }
        ClassRoomPolicy saved = store.upsertClassPolicy(
                schoolId, academicYearId, classSectionId, studentStrength, homeRoomId, permittedRoomIds
        );
        audit(schoolId, actorUserId, "CLASS_ROOM_POLICY_UPDATED", "CLASS_SECTION",
                classSectionId, Map.of("hasHomeRoom", homeRoomId != null));
        return saved;
    }

    @Transactional(readOnly = true)
    public List<SubjectRoomRequirement> listSubjectRequirements(UUID schoolId, UUID academicYearId) {
        return store.listSubjectRequirements(schoolId, academicYearId);
    }

    @Transactional
    public SubjectRoomRequirement createSubjectRequirement(
            UUID schoolId,
            UUID actorUserId,
            UUID academicYearId,
            UUID subjectId,
            UUID standardId,
            UUID classSectionId,
            RoomCategory requiredCategory,
            List<String> requiredEquipment,
            UUID mandatoryRoomId,
            UUID preferredRoomId,
            boolean roomFree,
            boolean shareAcrossStandards
    ) {
        if (mandatoryRoomId != null) {
            RoomRecord r = getRoom(schoolId, mandatoryRoomId);
            if (!r.active()) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INACTIVE_ROOM",
                        "Mandatory room '" + r.roomCode() + "' is inactive.");
            }
            if (requiredCategory != null && r.category() != requiredCategory) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INCOMPATIBLE_ROOM_CATEGORY",
                        "Mandatory room '" + r.roomCode() + "' has category " + r.category()
                                + ", which does not match required " + requiredCategory + ".");
            }
        }
        SubjectRoomRequirement created = store.insertSubjectRequirement(
                schoolId, academicYearId, subjectId, standardId, classSectionId,
                requiredCategory, requiredEquipment, mandatoryRoomId, preferredRoomId,
                roomFree, shareAcrossStandards
        );
        audit(schoolId, actorUserId, "SUBJECT_ROOM_REQ_CREATED", "SUBJECT",
                subjectId, Map.of("roomFree", roomFree));
        return created;
    }

    @Transactional
    public void deleteSubjectRequirement(UUID schoolId, UUID actorUserId, UUID requirementId) {
        store.deleteSubjectRequirement(schoolId, requirementId);
        audit(schoolId, actorUserId, "SUBJECT_ROOM_REQ_DELETED", "SUBJECT_ROOM_REQ",
                requirementId, Map.of());
    }

    @Transactional(readOnly = true)
    public List<LockedLessonRoom> listLockedLessonRooms(UUID schoolId, UUID academicYearId) {
        return store.listLockedLessonRooms(schoolId, academicYearId);
    }

    @Transactional
    public void setLockedLessonRoom(UUID schoolId, UUID actorUserId, UUID academicYearId, UUID lockId, UUID roomId) {
        if (roomId != null) {
            RoomRecord r = getRoom(schoolId, roomId);
            if (!r.active()) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INACTIVE_ROOM",
                        "Locked lesson room '" + r.roomCode() + "' is inactive.");
            }
        }
        store.setLockedLessonRoom(schoolId, academicYearId, lockId, roomId);
        audit(schoolId, actorUserId, "LOCKED_LESSON_ROOM_UPDATED", "LOCKED_LESSON",
                lockId, Map.of("assigned", roomId != null));
    }

    @Override
    @Transactional(readOnly = true)
    public RoomSnapshotData loadSnapshotData(UUID schoolId, UUID academicYearId) {
        RoomSettings settings = store.findSettings(schoolId);
        if (!settings.roomSchedulingEnabled()) {
            return new RoomSnapshotData(settings, List.of(), List.of(), List.of(), List.of(), List.of());
        }
        return new RoomSnapshotData(
                settings,
                store.listRooms(schoolId, false, null, null),
                store.listAvailability(schoolId, academicYearId, null),
                store.listClassPolicies(schoolId, academicYearId),
                store.listSubjectRequirements(schoolId, academicYearId),
                store.listLockedLessonRooms(schoolId, academicYearId)
        );
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, String> roomCodeMap(UUID schoolId) {
        return store.roomCodeMap(schoolId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<RoomReadinessIssue> checkReadiness(UUID schoolId, UUID academicYearId) {
        RoomSettings settings = store.findSettings(schoolId);
        if (!settings.roomSchedulingEnabled()) {
            return List.of();
        }
        List<RoomReadinessIssue> issues = new ArrayList<>();
        List<RoomRecord> activeRooms = store.listRooms(schoolId, true, null, null);
        if (activeRooms.isEmpty()) {
            issues.add(new RoomReadinessIssue("ERROR", "NO_ACTIVE_ROOMS",
                    "Room scheduling is enabled, but no active rooms are configured.", null));
            return issues;
        }
        Map<UUID, RoomRecord> byId = new HashMap<>();
        for (RoomRecord r : activeRooms) byId.put(r.id(), r);

        for (ClassRoomPolicy cp : store.listClassPolicies(schoolId, academicYearId)) {
            if (cp.homeRoomId() != null) {
                RoomRecord hr = byId.get(cp.homeRoomId());
                if (hr == null) {
                    issues.add(new RoomReadinessIssue("ERROR", "HOME_ROOM_INACTIVE",
                            "A class home room is inactive or missing.", cp.classSectionId()));
                } else if (cp.studentStrength() != null && cp.studentStrength() > hr.capacity()) {
                    issues.add(new RoomReadinessIssue("ERROR", "HOME_ROOM_CAPACITY_EXCEEDED",
                            "Home room " + hr.roomCode() + " capacity (" + hr.capacity()
                                    + ") < class strength (" + cp.studentStrength() + ").", cp.classSectionId()));
                }
            }
        }

        for (SubjectRoomRequirement sr : store.listSubjectRequirements(schoolId, academicYearId)) {
            if (sr.roomFree()) continue;
            boolean hasMatch = activeRooms.stream().anyMatch(r -> {
                if (sr.mandatoryRoomId() != null && !r.id().equals(sr.mandatoryRoomId())) return false;
                if (sr.requiredCategory() != null && r.category() != sr.requiredCategory()) return false;
                if (sr.requiredEquipment() != null && !sr.requiredEquipment().isEmpty()) {
                    Set<String> have = new HashSet<>(r.equipmentTags());
                    if (!have.containsAll(sr.requiredEquipment())) return false;
                }
                return true;
            });
            if (!hasMatch) {
                issues.add(new RoomReadinessIssue("ERROR", "NO_COMPATIBLE_ROOM",
                        "No active room satisfies the category/equipment requirement for a subject.", sr.id()));
            }
        }
        return issues;
    }

    @Transactional(readOnly = true)
    public List<RoomUtilizationRow> computeUtilization(
            UUID schoolId,
            int totalTeachingSlotsPerWeek,
            Map<UUID, Integer> occupiedCountByRoom
    ) {
        List<RoomRecord> active = store.listRooms(schoolId, true, null, null);
        List<RoomUtilizationRow> out = new ArrayList<>(active.size());
        for (RoomRecord r : active) {
            int occ = occupiedCountByRoom.getOrDefault(r.id(), 0);
            int avail = Math.max(0, totalTeachingSlotsPerWeek);
            double pct = avail == 0 ? 0.0 : Math.round((occ * 1000.0) / avail) / 10.0;
            out.add(new RoomUtilizationRow(
                    r.id(), r.roomCode(), r.displayName(), r.category(), r.building(),
                    r.capacity(), occ, avail, pct
            ));
        }
        return out;
    }

    @Transactional(readOnly = true)
    public List<AvailableRoomView> findAvailableRooms(
            UUID schoolId,
            UUID academicYearId,
            UUID timeSlotId,
            Set<UUID> occupiedRoomIds
    ) {
        Set<UUID> blocked = new HashSet<>();
        for (RoomAvailabilityOverride ov : store.listAvailability(schoolId, academicYearId, null)) {
            if (ov.timeSlotId().equals(timeSlotId) && ov.availabilityType().name().equals("UNAVAILABLE")) {
                blocked.add(ov.roomId());
            }
        }
        return store.listRooms(schoolId, true, null, null).stream()
                .filter(r -> !blocked.contains(r.id()) && !occupiedRoomIds.contains(r.id()))
                .map(r -> new AvailableRoomView(
                        r.id(), r.roomCode(), r.displayName(), r.category(),
                        r.building(), r.floorLabel(), r.capacity(), r.equipmentTags()
                ))
                .toList();
    }

    private void audit(UUID schoolId, UUID actorUserId, String action, String entityType,
                       UUID entityId, Map<String, Object> meta) {
        auditService.record(new AuditCommand(
                schoolId, actorUserId, action, entityType, entityId, AuditOutcome.SUCCESS, meta));
    }
}
