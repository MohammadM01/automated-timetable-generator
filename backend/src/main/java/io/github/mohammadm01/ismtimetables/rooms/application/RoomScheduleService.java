package io.github.mohammadm01.ismtimetables.rooms.application;

import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.AvailableRoomView;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.RoomRecord;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.RoomUtilizationRow;
import io.github.mohammadm01.ismtimetables.rooms.infrastructure.RoomReportExporter;
import io.github.mohammadm01.ismtimetables.rooms.infrastructure.RoomReportExporter.RoomScheduleCell;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduledLesson;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.RoomSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TimeSlotSpec;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingDisplayMetadata;
import io.github.mohammadm01.ismtimetables.shared.error.ApiException;
import io.github.mohammadm01.ismtimetables.timetable.application.TimetableReportReadPort;
import io.github.mohammadm01.ismtimetables.timetable.application.TimetableReportReadPort.ReportSourceData;
import java.io.IOException;
import java.time.DayOfWeek;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Read/export projection service for Phase F13 room timetables, utilization analytics,
 * and available-room lookup built strictly from immutable historical timetable snapshots.
 */
@Service
public class RoomScheduleService {

    private final TimetableReportReadPort reportReadPort;
    private final RoomService roomService;
    private final RoomReportExporter exporter;
    private final ObjectMapper mapper;

    public RoomScheduleService(
            TimetableReportReadPort reportReadPort,
            RoomService roomService,
            RoomReportExporter exporter,
            ObjectMapper mapper
    ) {
        this.reportReadPort = reportReadPort;
        this.roomService = roomService;
        this.exporter = exporter;
        this.mapper = mapper;
    }

    public record RoomTimetableView(
            UUID versionId,
            String versionName,
            String status,
            boolean roomSchedulingEnabled,
            List<RoomUtilizationRow> utilization,
            List<RoomScheduleCell> cells
    ) {
    }

    @Transactional(readOnly = true)
    public RoomTimetableView loadRoomTimetable(UUID schoolId, UUID versionId, UUID filterRoomId) {
        ReportSourceData src = reportReadPort.loadVersionForSchool(schoolId, versionId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "TIMETABLE_NOT_FOUND", "Timetable version not found."));
        return buildView(schoolId, src, filterRoomId);
    }

    @Transactional(readOnly = true)
    public List<AvailableRoomView> findAvailableForSlot(UUID schoolId, UUID versionId, UUID slotId) {
        ReportSourceData src = reportReadPort.loadVersionForSchool(schoolId, versionId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "TIMETABLE_NOT_FOUND", "Timetable version not found."));
        Set<UUID> occupied = new HashSet<>();
        for (ScheduledLesson l : src.lessons()) {
            if (l.roomId() != null && l.occupiedSlotIds().contains(slotId)) {
                occupied.add(l.roomId());
            }
        }
        return roomService.findAvailableRooms(schoolId, src.academicYearId(), slotId, occupied);
    }

    @Transactional(readOnly = true)
    public byte[] exportXlsx(UUID schoolId, UUID versionId) throws IOException {
        ReportSourceData src = reportReadPort.loadVersionForSchool(schoolId, versionId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "TIMETABLE_NOT_FOUND", "Timetable version not found."));
        RoomTimetableView view = buildView(schoolId, src, null);
        List<AvailableRoomView> active = roomService.listRooms(schoolId, true, null, null).stream()
                .map(r -> new AvailableRoomView(
                        r.id(), r.roomCode(), r.displayName(), r.category(),
                        r.building(), r.floorLabel(), r.capacity(), r.equipmentTags()))
                .toList();
        return exporter.exportRoomXlsx(src.schoolName(), src.name(), view.utilization(), view.cells(), active);
    }

    @Transactional(readOnly = true)
    public byte[] exportPdf(UUID schoolId, UUID versionId) {
        ReportSourceData src = reportReadPort.loadVersionForSchool(schoolId, versionId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "TIMETABLE_NOT_FOUND", "Timetable version not found."));
        RoomTimetableView view = buildView(schoolId, src, null);
        return exporter.exportRoomPdf(src.schoolName(), src.name(), view.utilization(), view.cells());
    }

    private RoomTimetableView buildView(UUID schoolId, ReportSourceData src, UUID filterRoomId) {
        SchedulingProblem problem = readJson(src.inputSnapshotJson(), SchedulingProblem.class);
        SchedulingDisplayMetadata meta = src.displayMetadataJson() != null
                ? readJson(src.displayMetadataJson(), SchedulingDisplayMetadata.class)
                : null;

        Map<UUID, RoomSpec> snapRooms = new HashMap<>();
        if (problem != null && problem.rooms() != null) {
            for (RoomSpec r : problem.rooms()) snapRooms.put(r.roomId(), r);
        }
        Map<UUID, RoomRecord> liveRooms = new HashMap<>();
        for (RoomRecord r : roomService.listRooms(schoolId, false, null, null)) liveRooms.put(r.id(), r);

        Map<UUID, TimeSlotSpec> slotById = new HashMap<>();
        int totalSlots = 0;
        if (problem != null && problem.teachingSlots() != null) {
            totalSlots = problem.teachingSlots().size();
            for (TimeSlotSpec ts : problem.teachingSlots()) slotById.put(ts.slotId(), ts);
        }

        Map<UUID, String> classNames = new HashMap<>();
        Map<UUID, String> subjectCodes = new HashMap<>();
        Map<UUID, String> teacherNames = new HashMap<>();
        if (meta != null) {
            meta.classes().forEach(info -> classNames.put(info.classSectionId(), info.displayName()));
            meta.subjects().forEach(info -> subjectCodes.put(info.subjectId(), info.code()));
            meta.teachers().forEach(info -> teacherNames.put(info.teacherId(), info.displayName()));
        }

        Map<UUID, Integer> occByRoom = new HashMap<>();
        List<RoomScheduleCell> cells = new ArrayList<>();
        for (ScheduledLesson l : src.lessons()) {
            if (l.roomId() == null) continue;
            occByRoom.merge(l.roomId(), l.durationPeriods(), Integer::sum);
            if (filterRoomId != null && !filterRoomId.equals(l.roomId())) continue;
            RoomSpec sr = snapRooms.get(l.roomId());
            RoomRecord lr = liveRooms.get(l.roomId());
            String code = sr != null ? sr.roomCode() : (lr != null ? lr.roomCode() : l.roomId().toString().substring(0, 6));
            String name = lr != null ? lr.displayName() : code;
            for (UUID sid : l.occupiedSlotIds()) {
                TimeSlotSpec ts = slotById.get(sid);
                int dow = ts != null ? ts.dayOfWeek() : 1;
                int tSeq = ts != null ? ts.teachingSequenceNo() : 0;
                String dayLbl = DayOfWeek.of(Math.max(1, Math.min(7, dow))).name().substring(0, 3);
                String timeRange = ts != null && ts.startTime() != null && !ts.startTime().isBlank()
                        ? (ts.endTime() != null && !ts.endTime().isBlank()
                                ? ts.startTime() + "–" + ts.endTime()
                                : ts.startTime())
                        : "";
                String slotLbl = "P" + tSeq + (timeRange.isEmpty() ? "" : " (" + timeRange + ")");
                cells.add(new RoomScheduleCell(
                        code, name, dayLbl, dow, slotLbl, tSeq,
                        classNames.getOrDefault(l.classSectionId(), "Class"),
                        subjectCodes.getOrDefault(l.subjectId(), "SUBJ"),
                        teacherNames.getOrDefault(l.teacherId(), "Teacher")
                ));
            }
        }
        cells.sort(Comparator.comparing(RoomScheduleCell::roomCode)
                .thenComparingInt(RoomScheduleCell::dayOfWeek)
                .thenComparingInt(RoomScheduleCell::sequenceNo));

        List<RoomUtilizationRow> util = roomService.computeUtilization(schoolId, totalSlots, occByRoom);
        boolean roomsOn = problem != null && problem.roomSchedulingEnabled();
        return new RoomTimetableView(src.versionId(), src.name(), src.status(), roomsOn, util, cells);
    }

    private <T> T readJson(String json, Class<T> type) {
        try {
            return json == null || json.isBlank() ? null : mapper.readValue(json, type);
        } catch (Exception ex) {
            return null;
        }
    }
}
