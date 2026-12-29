package io.github.mohammadm01.ismtimetables.rooms.infrastructure;

import io.github.mohammadm01.ismtimetables.config.AppProperties;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.ClassRoomPolicy;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.LockedLessonRoom;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.RoomAvailabilityOverride;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.RoomAvailabilityType;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.RoomCategory;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.RoomRecord;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.RoomSettings;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.SubjectRoomRequirement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Tenant-scoped JDBC repository for Phase F13 room &amp; resource tables ({@code V15}).
 * Every query strictly filters by {@code school_id}.
 */
@Repository
public class RoomStore {

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final String s;

    public RoomStore(JdbcTemplate jdbc, ObjectMapper mapper, AppProperties props) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.s = props.databaseSchema();
    }

    public RoomSettings findSettings(UUID schoolId) {
        List<RoomSettings> rows = jdbc.query(
                "SELECT school_id, room_scheduling_enabled, home_room_bonus_weight, minimize_room_changes_weight, "
                        + "minimize_building_changes_weight, preferred_subject_room_weight, avoid_unnecessary_lab_weight, "
                        + "version_lock, updated_at FROM \"" + s + "\".room_settings WHERE school_id = ?",
                (rs, rn) -> new RoomSettings(
                        rs.getObject("school_id", UUID.class),
                        rs.getBoolean("room_scheduling_enabled"),
                        rs.getInt("home_room_bonus_weight"),
                        rs.getInt("minimize_room_changes_weight"),
                        rs.getInt("minimize_building_changes_weight"),
                        rs.getInt("preferred_subject_room_weight"),
                        rs.getInt("avoid_unnecessary_lab_weight"),
                        rs.getLong("version_lock"),
                        toInstant(rs.getTimestamp("updated_at"))
                ),
                schoolId
        );
        return rows.isEmpty() ? RoomSettings.defaultDisabled(schoolId) : rows.get(0);
    }

    public RoomSettings upsertSettings(
            UUID schoolId,
            boolean enabled,
            int homeRoomBonus,
            int minRoomChanges,
            int minBuildingChanges,
            int preferredSubjectRoom,
            int avoidUnnecessaryLab,
            Long expectedVersion
    ) {
        RoomSettings existing = findSettings(schoolId);
        if (existing.updatedAt().equals(Instant.EPOCH)) {
            jdbc.update(
                    "INSERT INTO \"" + s + "\".room_settings (school_id, room_scheduling_enabled, home_room_bonus_weight, "
                            + "minimize_room_changes_weight, minimize_building_changes_weight, preferred_subject_room_weight, "
                            + "avoid_unnecessary_lab_weight, version_lock, updated_at) VALUES (?,?,?,?,?,?,?,1,now()) "
                            + "ON CONFLICT (school_id) DO NOTHING",
                    schoolId, enabled, homeRoomBonus, minRoomChanges, minBuildingChanges,
                    preferredSubjectRoom, avoidUnnecessaryLab
            );
            return findSettings(schoolId);
        }
        int updated = expectedVersion != null
                ? jdbc.update(
                "UPDATE \"" + s + "\".room_settings SET room_scheduling_enabled=?, home_room_bonus_weight=?, "
                        + "minimize_room_changes_weight=?, minimize_building_changes_weight=?, "
                        + "preferred_subject_room_weight=?, avoid_unnecessary_lab_weight=?, "
                        + "version_lock=version_lock+1, updated_at=now() WHERE school_id=? AND version_lock=?",
                enabled, homeRoomBonus, minRoomChanges, minBuildingChanges,
                preferredSubjectRoom, avoidUnnecessaryLab, schoolId, expectedVersion)
                : jdbc.update(
                "UPDATE \"" + s + "\".room_settings SET room_scheduling_enabled=?, home_room_bonus_weight=?, "
                        + "minimize_room_changes_weight=?, minimize_building_changes_weight=?, "
                        + "preferred_subject_room_weight=?, avoid_unnecessary_lab_weight=?, "
                        + "version_lock=version_lock+1, updated_at=now() WHERE school_id=?",
                enabled, homeRoomBonus, minRoomChanges, minBuildingChanges,
                preferredSubjectRoom, avoidUnnecessaryLab, schoolId);
        if (updated == 0) {
            throw new IllegalStateException("STALE_VERSION");
        }
        return findSettings(schoolId);
    }

    public List<RoomRecord> listRooms(UUID schoolId, boolean activeOnly, RoomCategory category, String search) {
        StringBuilder sql = new StringBuilder(
                "SELECT id, school_id, room_code, display_name, category, custom_category_label, building, "
                        + "floor_label, capacity, equipment_tags, active, notes, version_lock, created_at, updated_at "
                        + "FROM \"" + s + "\".rooms WHERE school_id = ?"
        );
        List<Object> params = new java.util.ArrayList<>();
        params.add(schoolId);
        if (activeOnly) {
            sql.append(" AND active = true");
        }
        if (category != null) {
            sql.append(" AND category = ?");
            params.add(category.name());
        }
        if (search != null && !search.isBlank()) {
            sql.append(" AND (room_code ILIKE ? OR display_name ILIKE ? OR building ILIKE ?)");
            String like = "%" + search.trim() + "%";
            params.add(like);
            params.add(like);
            params.add(like);
        }
        sql.append(" ORDER BY building ASC, floor_label ASC, room_code ASC");
        return jdbc.query(sql.toString(), this::mapRoom, params.toArray());
    }

    public Optional<RoomRecord> findRoom(UUID schoolId, UUID roomId) {
        List<RoomRecord> rows = jdbc.query(
                "SELECT id, school_id, room_code, display_name, category, custom_category_label, building, "
                        + "floor_label, capacity, equipment_tags, active, notes, version_lock, created_at, updated_at "
                        + "FROM \"" + s + "\".rooms WHERE school_id = ? AND id = ?",
                this::mapRoom, schoolId, roomId
        );
        return rows.stream().findFirst();
    }

    public Map<UUID, String> roomCodeMap(UUID schoolId) {
        Map<UUID, String> map = new HashMap<>();
        jdbc.query(
                "SELECT id, room_code FROM \"" + s + "\".rooms WHERE school_id = ?",
                rs -> {
                    map.put(rs.getObject("id", UUID.class), rs.getString("room_code"));
                },
                schoolId
        );
        return map;
    }

    public RoomRecord insertRoom(
            UUID schoolId,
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
        UUID id = UUID.randomUUID();
        String tagsJson = writeJson(normalizeTags(equipmentTags));
        jdbc.update(
                "INSERT INTO \"" + s + "\".rooms (id, school_id, room_code, display_name, category, "
                        + "custom_category_label, building, floor_label, capacity, equipment_tags, active, notes, "
                        + "version_lock, created_at, updated_at) VALUES (?,?,?,?,?,?,?,?,?,?::jsonb,true,?,0,now(),now())",
                id, schoolId, roomCode.trim().toUpperCase(), displayName.trim(), category.name(),
                blankToNull(customCategoryLabel),
                building == null || building.isBlank() ? "Main" : building.trim(),
                floorLabel == null || floorLabel.isBlank() ? "Ground" : floorLabel.trim(),
                capacity, tagsJson, blankToNull(notes)
        );
        return findRoom(schoolId, id).orElseThrow();
    }

    public RoomRecord updateRoom(
            UUID schoolId,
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
        String tagsJson = writeJson(normalizeTags(equipmentTags));
        int updated = jdbc.update(
                "UPDATE \"" + s + "\".rooms SET room_code=?, display_name=?, category=?, custom_category_label=?, "
                        + "building=?, floor_label=?, capacity=?, equipment_tags=?::jsonb, active=?, notes=?, "
                        + "version_lock=version_lock+1, updated_at=now() WHERE school_id=? AND id=? AND version_lock=?",
                roomCode.trim().toUpperCase(), displayName.trim(), category.name(),
                blankToNull(customCategoryLabel),
                building == null || building.isBlank() ? "Main" : building.trim(),
                floorLabel == null || floorLabel.isBlank() ? "Ground" : floorLabel.trim(),
                capacity, tagsJson, active, blankToNull(notes), schoolId, roomId, expectedVersion
        );
        if (updated == 0) {
            throw new IllegalStateException("STALE_VERSION");
        }
        return findRoom(schoolId, roomId).orElseThrow();
    }

    public int countActiveDeactivationBlockers(UUID schoolId, UUID roomId) {
        Integer homeCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM \"" + s + "\".class_room_policies WHERE school_id=? AND home_room_id=?",
                Integer.class, schoolId, roomId);
        Integer mandCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM \"" + s + "\".subject_room_requirements WHERE school_id=? AND mandatory_room_id=?",
                Integer.class, schoolId, roomId);
        Integer lockCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM \"" + s + "\".locked_lesson_rooms WHERE school_id=? AND room_id=?",
                Integer.class, schoolId, roomId);
        return (homeCount == null ? 0 : homeCount)
                + (mandCount == null ? 0 : mandCount)
                + (lockCount == null ? 0 : lockCount);
    }

    public List<RoomAvailabilityOverride> listAvailability(UUID schoolId, UUID academicYearId, UUID roomId) {
        String sql = "SELECT id, room_id, time_slot_id, availability_type, reason FROM \"" + s
                + "\".room_availability_overrides WHERE school_id=? AND academic_year_id=?"
                + (roomId != null ? " AND room_id=?" : "");
        return roomId != null
                ? jdbc.query(sql, this::mapAvailability, schoolId, academicYearId, roomId)
                : jdbc.query(sql, this::mapAvailability, schoolId, academicYearId);
    }

    public void replaceRoomAvailability(
            UUID schoolId,
            UUID academicYearId,
            UUID roomId,
            List<RoomAvailabilityOverride> entries
    ) {
        jdbc.update(
                "DELETE FROM \"" + s + "\".room_availability_overrides WHERE school_id=? AND academic_year_id=? AND room_id=?",
                schoolId, academicYearId, roomId
        );
        for (RoomAvailabilityOverride e : entries) {
            jdbc.update(
                    "INSERT INTO \"" + s + "\".room_availability_overrides (id, school_id, academic_year_id, room_id, "
                            + "time_slot_id, availability_type, reason) VALUES (?,?,?,?,?,?,?)",
                    UUID.randomUUID(), schoolId, academicYearId, roomId, e.timeSlotId(),
                    e.availabilityType().name(), blankToNull(e.reason())
            );
        }
    }

    public List<ClassRoomPolicy> listClassPolicies(UUID schoolId, UUID academicYearId) {
        return jdbc.query(
                "SELECT class_section_id, student_strength, home_room_id, permitted_room_ids, version_lock "
                        + "FROM \"" + s + "\".class_room_policies WHERE school_id=? AND academic_year_id=?",
                (rs, rn) -> new ClassRoomPolicy(
                        rs.getObject("class_section_id", UUID.class),
                        (Integer) rs.getObject("student_strength"),
                        rs.getObject("home_room_id", UUID.class),
                        new HashSet<>(readUuidList(rs.getString("permitted_room_ids"))),
                        rs.getLong("version_lock")
                ),
                schoolId, academicYearId
        );
    }

    public ClassRoomPolicy upsertClassPolicy(
            UUID schoolId,
            UUID academicYearId,
            UUID classSectionId,
            Integer studentStrength,
            UUID homeRoomId,
            Set<UUID> permittedRoomIds
    ) {
        String permJson = writeJson(permittedRoomIds == null ? List.of() : List.copyOf(permittedRoomIds));
        jdbc.update(
                "INSERT INTO \"" + s + "\".class_room_policies (school_id, academic_year_id, class_section_id, "
                        + "student_strength, home_room_id, permitted_room_ids, version_lock, updated_at) "
                        + "VALUES (?,?,?,?,?,?::jsonb,1,now()) "
                        + "ON CONFLICT (school_id, academic_year_id, class_section_id) DO UPDATE SET "
                        + "student_strength=EXCLUDED.student_strength, home_room_id=EXCLUDED.home_room_id, "
                        + "permitted_room_ids=EXCLUDED.permitted_room_ids, "
                        + "version_lock=\"" + s + "\".class_room_policies.version_lock+1, updated_at=now()",
                schoolId, academicYearId, classSectionId, studentStrength, homeRoomId, permJson
        );
        return listClassPolicies(schoolId, academicYearId).stream()
                .filter(p -> p.classSectionId().equals(classSectionId))
                .findFirst().orElseThrow();
    }

    public List<SubjectRoomRequirement> listSubjectRequirements(UUID schoolId, UUID academicYearId) {
        return jdbc.query(
                "SELECT id, subject_id, standard_id, class_section_id, required_category, required_equipment, "
                        + "mandatory_room_id, preferred_room_id, room_free, share_across_standards, version_lock "
                        + "FROM \"" + s + "\".subject_room_requirements WHERE school_id=? AND academic_year_id=?",
                (rs, rn) -> {
                    String cat = rs.getString("required_category");
                    return new SubjectRoomRequirement(
                            rs.getObject("id", UUID.class),
                            rs.getObject("subject_id", UUID.class),
                            rs.getObject("standard_id", UUID.class),
                            rs.getObject("class_section_id", UUID.class),
                            cat != null ? RoomCategory.valueOf(cat) : null,
                            readStringList(rs.getString("required_equipment")),
                            rs.getObject("mandatory_room_id", UUID.class),
                            rs.getObject("preferred_room_id", UUID.class),
                            rs.getBoolean("room_free"),
                            rs.getBoolean("share_across_standards"),
                            rs.getLong("version_lock")
                    );
                },
                schoolId, academicYearId
        );
    }

    public SubjectRoomRequirement insertSubjectRequirement(
            UUID schoolId,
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
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO \"" + s + "\".subject_room_requirements (id, school_id, academic_year_id, subject_id, "
                        + "standard_id, class_section_id, required_category, required_equipment, mandatory_room_id, "
                        + "preferred_room_id, room_free, share_across_standards, version_lock, created_at, updated_at) "
                        + "VALUES (?,?,?,?,?,?,?,?::jsonb,?,?,?,?,0,now(),now())",
                id, schoolId, academicYearId, subjectId, standardId, classSectionId,
                roomFree ? null : (requiredCategory != null ? requiredCategory.name() : null),
                writeJson(normalizeTags(requiredEquipment)),
                roomFree ? null : mandatoryRoomId,
                roomFree ? null : preferredRoomId,
                roomFree, shareAcrossStandards
        );
        return listSubjectRequirements(schoolId, academicYearId).stream()
                .filter(r -> r.id().equals(id))
                .findFirst().orElseThrow();
    }

    public void deleteSubjectRequirement(UUID schoolId, UUID requirementId) {
        jdbc.update(
                "DELETE FROM \"" + s + "\".subject_room_requirements WHERE school_id=? AND id=?",
                schoolId, requirementId
        );
    }

    public List<LockedLessonRoom> listLockedLessonRooms(UUID schoolId, UUID academicYearId) {
        return jdbc.query(
                "SELECT lock_id, room_id FROM \"" + s + "\".locked_lesson_rooms WHERE school_id=? AND academic_year_id=?",
                (rs, rn) -> new LockedLessonRoom(
                        rs.getObject("lock_id", UUID.class),
                        rs.getObject("room_id", UUID.class)
                ),
                schoolId, academicYearId
        );
    }

    public void setLockedLessonRoom(UUID schoolId, UUID academicYearId, UUID lockId, UUID roomId) {
        if (roomId == null) {
            jdbc.update(
                    "DELETE FROM \"" + s + "\".locked_lesson_rooms WHERE school_id=? AND academic_year_id=? AND lock_id=?",
                    schoolId, academicYearId, lockId
            );
            return;
        }
        jdbc.update(
                "INSERT INTO \"" + s + "\".locked_lesson_rooms (school_id, academic_year_id, lock_id, room_id, updated_at) "
                        + "VALUES (?,?,?,?,now()) ON CONFLICT (school_id, academic_year_id, lock_id) "
                        + "DO UPDATE SET room_id=EXCLUDED.room_id, updated_at=now()",
                schoolId, academicYearId, lockId, roomId
        );
    }

    private RoomRecord mapRoom(java.sql.ResultSet rs, int rn) throws java.sql.SQLException {
        return new RoomRecord(
                rs.getObject("id", UUID.class),
                rs.getObject("school_id", UUID.class),
                rs.getString("room_code"),
                rs.getString("display_name"),
                RoomCategory.valueOf(rs.getString("category")),
                rs.getString("custom_category_label"),
                rs.getString("building"),
                rs.getString("floor_label"),
                rs.getInt("capacity"),
                readStringList(rs.getString("equipment_tags")),
                rs.getBoolean("active"),
                rs.getString("notes"),
                rs.getLong("version_lock"),
                toInstant(rs.getTimestamp("created_at")),
                toInstant(rs.getTimestamp("updated_at"))
        );
    }

    private RoomAvailabilityOverride mapAvailability(java.sql.ResultSet rs, int rn) throws java.sql.SQLException {
        return new RoomAvailabilityOverride(
                rs.getObject("id", UUID.class),
                rs.getObject("room_id", UUID.class),
                rs.getObject("time_slot_id", UUID.class),
                RoomAvailabilityType.valueOf(rs.getString("availability_type")),
                rs.getString("reason")
        );
    }

    private List<String> normalizeTags(List<String> tags) {
        if (tags == null || tags.isEmpty()) return List.of();
        return tags.stream()
                .filter(t -> t != null && !t.isBlank())
                .map(t -> t.trim().toLowerCase())
                .distinct()
                .sorted()
                .toList();
    }

    private String writeJson(Object obj) {
        try {
            return mapper.writeValueAsString(obj);
        } catch (Exception e) {
            throw new IllegalStateException("JSON serialization failed", e);
        }
    }

    private List<String> readStringList(String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            return mapper.readValue(json, new TypeReference<>() {});
        } catch (Exception e) {
            return List.of();
        }
    }

    private List<UUID> readUuidList(String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            return mapper.readValue(json, new TypeReference<>() {});
        } catch (Exception e) {
            return List.of();
        }
    }

    private static Instant toInstant(Timestamp ts) {
        return ts == null ? Instant.EPOCH : ts.toInstant();
    }

    private static String blankToNull(String s) {
        return (s == null || s.isBlank()) ? null : s.trim();
    }
}
