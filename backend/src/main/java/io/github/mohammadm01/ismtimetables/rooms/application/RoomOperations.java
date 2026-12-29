package io.github.mohammadm01.ismtimetables.rooms.application;

import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.RoomReadinessIssue;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.RoomSettings;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.RoomSnapshotData;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Public cross-module port exposed by {@code rooms} so {@code generation}, {@code reporting},
 * {@code timetable}, and {@code substitution} never touch room persistence directly.
 */
public interface RoomOperations {

    RoomSettings getSettings(UUID schoolId);

    RoomSnapshotData loadSnapshotData(UUID schoolId, UUID academicYearId);

    Map<UUID, String> roomCodeMap(UUID schoolId);

    List<RoomReadinessIssue> checkReadiness(UUID schoolId, UUID academicYearId);
}
