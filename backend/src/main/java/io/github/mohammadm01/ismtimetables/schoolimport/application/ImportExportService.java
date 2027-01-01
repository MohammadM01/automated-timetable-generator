package io.github.mohammadm01.ismtimetables.schoolimport.application;

import io.github.mohammadm01.ismtimetables.reporting.domain.ReportSanitizers;
import io.github.mohammadm01.ismtimetables.rooms.application.RoomOperations;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.RoomRecord;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.RoomSnapshotData;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.ClassSectionResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.StandardResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.SubjectResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.TeacherEligibilityItemDto;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchedulingConfigDtos.LockedLessonResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.CalendarResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.CalendarTimeSlotDto;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.WorkingDayLayoutDto;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.TeacherAvailabilityResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.TeacherResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.WorkloadPolicyResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeachingAssignmentDtos.TeachingAssignmentResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.AcademicCalendarOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.AcademicStructureOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.CurriculumOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.SchedulingConfigOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.TeacherOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.TeachingAssignmentOperations;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportColumnAliases;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.ColumnFieldSpec;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.ImportScope;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.ImportSheetType;
import io.github.mohammadm01.ismtimetables.shared.error.ApiException;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.DataFormat;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Exports current authorized school configuration as professionally styled,
 * formula-injection-safe, reimport-compatible Excel workbooks (zero internal UUIDs or credentials).
 */
@Service
public class ImportExportService {

    private static final byte[] NAVY = {(byte) 0x0B, (byte) 0x12, (byte) 0x20};

    private final AcademicCalendarOperations calendarOps;
    private final AcademicStructureOperations.Standards standardOps;
    private final AcademicStructureOperations.ClassSections classOps;
    private final CurriculumOperations.Subjects subjectOps;
    private final CurriculumOperations.Requirements requirementOps;
    private final CurriculumOperations.TeacherEligibilities eligibilityOps;
    private final TeacherOperations.Directory teacherOps;
    private final TeacherOperations.Workload workloadOps;
    private final TeacherOperations.Availability availabilityOps;
    private final TeachingAssignmentOperations assignmentOps;
    private final SchedulingConfigOperations.LockedLessons lockedOps;
    private final RoomOperations roomOps;

    public ImportExportService(
            AcademicCalendarOperations calendarOps,
            AcademicStructureOperations.Standards standardOps,
            AcademicStructureOperations.ClassSections classOps,
            CurriculumOperations.Subjects subjectOps,
            CurriculumOperations.Requirements requirementOps,
            CurriculumOperations.TeacherEligibilities eligibilityOps,
            TeacherOperations.Directory teacherOps,
            TeacherOperations.Workload workloadOps,
            TeacherOperations.Availability availabilityOps,
            TeachingAssignmentOperations assignmentOps,
            SchedulingConfigOperations.LockedLessons lockedOps,
            RoomOperations roomOps
    ) {
        this.calendarOps = calendarOps;
        this.standardOps = standardOps;
        this.classOps = classOps;
        this.subjectOps = subjectOps;
        this.requirementOps = requirementOps;
        this.eligibilityOps = eligibilityOps;
        this.teacherOps = teacherOps;
        this.workloadOps = workloadOps;
        this.availabilityOps = availabilityOps;
        this.assignmentOps = assignmentOps;
        this.lockedOps = lockedOps;
        this.roomOps = roomOps;
    }

    public record ModuleCounts(
            int teachers,
            int standards,
            int divisions,
            int subjects,
            int curriculum,
            int assignments,
            int calendarSlots,
            int lockedLessons,
            int rooms
    ) {
    }

    public ModuleCounts countRecords(AuthorizedSchool auth, UUID academicYearId) {
        int teachers = listAllTeachers(auth).size();
        int subjects = listAllSubjects(auth).size();
        int rooms = roomOps.roomCodeMap(auth.schoolId()).size();
        if (academicYearId == null) {
            return new ModuleCounts(teachers, 0, 0, subjects, 0, 0, 0, 0, rooms);
        }
        calendarOps.getAcademicYear(auth, academicYearId);
        int standards = standardOps.listStandards(auth, academicYearId, null).items().size();
        int divisions = classOps.listClassSections(auth, academicYearId, null, null).items().size();
        int assignments = listAllAssignments(auth, academicYearId).size();
        int calSlots = calendarOps.getCalendar(auth, academicYearId).body().weeklyTeachingCapacity();
        int locked = lockedOps.listLocks(auth, academicYearId, null, null, null, null).items().size();
        int curriculum = 0;
        for (StandardResponse std : standardOps.listStandards(auth, academicYearId, null).items()) {
            curriculum += requirementOps.listEffectiveRequirements(auth, academicYearId, std.id(), null, true).items().size();
        }
        return new ModuleCounts(teachers, standards, divisions, subjects, curriculum, assignments, calSlots, locked, rooms);
    }

    private List<TeacherResponse> listAllTeachers(AuthorizedSchool auth) {
        List<TeacherResponse> out = new java.util.ArrayList<>();
        int page = 0;
        while (true) {
            var resp = teacherOps.listTeachers(auth, null, null, null, null, page, 100, "displayName,asc");
            out.addAll(resp.items());
            page++;
            if (page >= resp.totalPages() || resp.items().isEmpty()) break;
        }
        return out;
    }

    private List<SubjectResponse> listAllSubjects(AuthorizedSchool auth) {
        List<SubjectResponse> out = new java.util.ArrayList<>();
        int page = 0;
        while (true) {
            var resp = subjectOps.listSubjects(auth, null, null, page, 100, "code,asc");
            out.addAll(resp.items());
            page++;
            if (page >= resp.totalPages() || resp.items().isEmpty()) break;
        }
        return out;
    }

    private List<TeachingAssignmentResponse> listAllAssignments(AuthorizedSchool auth, UUID yearId) {
        List<TeachingAssignmentResponse> out = new java.util.ArrayList<>();
        int page = 0;
        while (true) {
            var resp = assignmentOps.listAssignments(auth, yearId, null, null, null, null, page, 100, "createdAt,asc");
            out.addAll(resp.items());
            page++;
            if (page >= resp.totalPages() || resp.items().isEmpty()) break;
        }
        return out;
    }

    public byte[] exportModule(AuthorizedSchool auth, ImportScope scope, UUID academicYearId) {
        if (ImportColumnAliases.requiresAcademicYear(scope) && academicYearId == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "ACADEMIC_YEAR_REQUIRED",
                    "Select an academic year before exporting " + scope.name().toLowerCase().replace('_', ' ') + ".");
        }
        if (academicYearId != null) {
            calendarOps.getAcademicYear(auth, academicYearId);
        }
        try (XSSFWorkbook wb = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream(32_768)) {
            ExportStyles styles = new ExportStyles(wb);
            switch (scope) {
                case TEACHERS -> writeTeachers(wb, styles, auth);
                case SUBJECTS -> writeSubjects(wb, styles, auth);
                case STANDARDS -> writeStandards(wb, styles, auth, academicYearId);
                case DIVISIONS -> writeDivisions(wb, styles, auth, academicYearId);
                case CALENDAR -> writeCalendar(wb, styles, auth, academicYearId);
                case WORKLOAD -> writeWorkloads(wb, styles, auth, academicYearId);
                case AVAILABILITY -> writeAvailabilities(wb, styles, auth, academicYearId);
                case CURRICULUM -> writeCurriculum(wb, styles, auth, academicYearId);
                case ELIGIBILITY -> writeEligibilities(wb, styles, auth, academicYearId);
                case ASSIGNMENTS -> writeAssignments(wb, styles, auth, academicYearId);
                case LOCKED_LESSONS -> writeLockedLessons(wb, styles, auth, academicYearId);
                case FULL_SCHOOL -> {
                    writeCalendar(wb, styles, auth, academicYearId);
                    writeStandards(wb, styles, auth, academicYearId);
                    writeDivisions(wb, styles, auth, academicYearId);
                    writeSubjects(wb, styles, auth);
                    writeTeachers(wb, styles, auth);
                    writeWorkloads(wb, styles, auth, academicYearId);
                    writeAvailabilities(wb, styles, auth, academicYearId);
                    writeCurriculum(wb, styles, auth, academicYearId);
                    writeEligibilities(wb, styles, auth, academicYearId);
                    writeAssignments(wb, styles, auth, academicYearId);
                    writeLockedLessons(wb, styles, auth, academicYearId);
                }
            }
            wb.write(out);
            return out.toByteArray();
        } catch (IOException ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "EXPORT_FAILED",
                    "Could not generate Excel export.");
        }
    }

    /**
     * Appends a read-only "School Reference" tab containing the school's existing teacher codes/full names,
     * subject codes/names, and (when an academic year is supplied) standard/division codes so principals
     * never need to retype existing directory entries when completing missing eligibility or assignments.
     * Never includes UUIDs, passwords, emails, or credentials.
     */
    public byte[] appendSchoolReferenceSheet(
            AuthorizedSchool auth,
            byte[] templateBytes,
            UUID academicYearId
    ) {
        try (XSSFWorkbook wb = new XSSFWorkbook(new java.io.ByteArrayInputStream(templateBytes));
             ByteArrayOutputStream out = new ByteArrayOutputStream(templateBytes.length + 16_384)) {
            ExportStyles styles = new ExportStyles(wb);
            Sheet ref = startSheet(wb, "School Reference",
                    List.of("Type", "Code", "Full Name / Label", "Details"),
                    styles);
            int r = 1;
            for (TeacherResponse t : listAllTeachers(auth)) {
                writeTextRow(ref, r++, styles.textCell,
                        "TEACHER",
                        t.teacherCode() == null ? "" : t.teacherCode(),
                        t.displayName(),
                        t.isPrincipalProfile() ? "Principal" : (t.active() ? "Active" : "Inactive"));
            }
            for (SubjectResponse s : listAllSubjects(auth)) {
                writeTextRow(ref, r++, styles.textCell,
                        "SUBJECT", s.code(), s.name(), s.category().name());
            }
            if (academicYearId != null) {
                calendarOps.getAcademicYear(auth, academicYearId);
                for (StandardResponse std : standardOps.listStandards(auth, academicYearId, null).items()) {
                    writeTextRow(ref, r++, styles.textCell,
                            "STANDARD", std.code(), std.name(), "");
                }
                for (ClassSectionResponse cs : classOps.listClassSections(auth, academicYearId, null, null).items()) {
                    writeTextRow(ref, r++, styles.textCell,
                            "DIVISION", cs.divisionLabel(), cs.displayName(), "Standard " + cs.standardCode());
                }
            }
            finishSheet(ref, 4);
            wb.write(out);
            return out.toByteArray();
        } catch (IOException ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "EXPORT_FAILED",
                    "Could not append school reference sheet to template.");
        }
    }

    public byte[] exportRooms(AuthorizedSchool auth, UUID academicYearId) {
        if (academicYearId != null) {
            calendarOps.getAcademicYear(auth, academicYearId);
        }
        RoomSnapshotData data = roomOps.loadSnapshotData(auth.schoolId(), academicYearId);
        try (XSSFWorkbook wb = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream(24_576)) {
            ExportStyles styles = new ExportStyles(wb);
            Sheet sh = startSheet(wb, "Rooms",
                    List.of("Room Code*", "Room Name*", "Category*", "Capacity*", "Building", "Floor", "Equipment", "Status"),
                    styles);
            Map<UUID, String> roomCodeById = new HashMap<>();
            int r = 1;
            for (RoomRecord rm : data.rooms()) {
                roomCodeById.put(rm.id(), rm.roomCode());
                writeTextRow(sh, r++, styles.textCell,
                        rm.roomCode(), rm.displayName(), rm.category().name(), String.valueOf(rm.capacity()),
                        rm.building() == null ? "" : rm.building(),
                        rm.floorLabel() == null ? "" : rm.floorLabel(),
                        String.join(", ", rm.equipmentTags()),
                        rm.active() ? "ACTIVE" : "INACTIVE");
            }
            finishSheet(sh, 8);

            // Include Room Availability sheet when academic year calendar exists
            if (academicYearId != null) {
                Map<UUID, int[]> slotMeta = new HashMap<>();
                for (WorkingDayLayoutDto d : calendarOps.getCalendar(auth, academicYearId).body().days()) {
                    for (CalendarTimeSlotDto sl : d.slots()) {
                        if (sl.id() != null) slotMeta.put(sl.id(), new int[]{d.dayOfWeek(), sl.sequenceNo()});
                    }
                }
                Sheet ash = startSheet(wb, "Room Availability",
                        List.of("Room Code*", "Day (1-7)*", "Slot #*", "Availability*", "Reason"),
                        styles);
                int ar = 1;
                for (var ov : data.availabilityOverrides()) {
                    String rCode = roomCodeById.get(ov.roomId());
                    int[] meta = slotMeta.get(ov.timeSlotId());
                    if (rCode == null || meta == null) continue;
                    writeTextRow(ash, ar++, styles.textCell,
                            rCode, String.valueOf(meta[0]), String.valueOf(meta[1]),
                            ov.availabilityType().name(), ov.reason() == null ? "" : ov.reason());
                }
                finishSheet(ash, 5);
            }
            wb.write(out);
            return out.toByteArray();
        } catch (IOException ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "EXPORT_FAILED",
                    "Could not generate rooms Excel export.");
        }
    }

    public byte[] generateRoomsStandaloneTemplate(boolean includeSample) {
        try (XSSFWorkbook wb = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream(24_576)) {
            ExportStyles styles = new ExportStyles(wb);
            Sheet sh = startSheet(wb, "Rooms",
                    List.of("Room Code*", "Room Name*", "Category*", "Capacity*", "Building", "Floor", "Equipment", "Status"),
                    styles);
            if (includeSample) {
                writeTextRow(sh, 1, styles.textCell, "R101", "Classroom 101", "REGULAR_CLASSROOM", "50", "Main", "1", "", "ACTIVE");
                writeTextRow(sh, 2, styles.textCell, "SLAB1", "Science Lab 1", "SCIENCE_LAB", "40", "Science Block", "2", "LAB_BENCH, SAFETY", "ACTIVE");
                writeTextRow(sh, 3, styles.textCell, "CLAB1", "Computer Lab 1", "COMPUTER_LAB", "45", "Tech Wing", "2", "COMPUTERS, PROJECTOR", "ACTIVE");
            }
            finishSheet(sh, 8);
            Sheet ash = startSheet(wb, "Room Availability",
                    List.of("Room Code*", "Day (1-7)*", "Slot #*", "Availability*", "Reason"),
                    styles);
            if (includeSample) {
                writeTextRow(ash, 1, styles.textCell, "SLAB1", "6", "5", "UNAVAILABLE", "Lab maintenance");
            }
            finishSheet(ash, 5);
            wb.write(out);
            return out.toByteArray();
        } catch (IOException ex) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "TEMPLATE_FAILED",
                    "Could not generate rooms Excel template.");
        }
    }

    private void writeTeachers(XSSFWorkbook wb, ExportStyles s, AuthorizedSchool auth) {
        Sheet sh = startSheetFromSpecs(wb, ImportSheetType.TEACHERS, s);
        int r = 1;
        for (TeacherResponse t : listAllTeachers(auth)) {
            writeTextRow(sh, r++, s.textCell,
                    t.teacherCode() == null ? "" : t.teacherCode(),
                    t.displayName(),
                    t.employmentType().name(),
                    t.isPrincipalProfile() ? "TRUE" : "FALSE",
                    t.active() ? "ACTIVE" : "INACTIVE");
        }
        finishSheet(sh, ImportColumnAliases.specsFor(ImportSheetType.TEACHERS).size());
    }

    private void writeSubjects(XSSFWorkbook wb, ExportStyles s, AuthorizedSchool auth) {
        Sheet sh = startSheetFromSpecs(wb, ImportSheetType.SUBJECTS, s);
        int r = 1;
        for (SubjectResponse sub : listAllSubjects(auth)) {
            writeTextRow(sh, r++, s.textCell,
                    sub.code(), sub.name(), sub.category().name(),
                    sub.colorHex() == null ? "#2563EB" : sub.colorHex());
        }
        finishSheet(sh, ImportColumnAliases.specsFor(ImportSheetType.SUBJECTS).size());
    }

    private void writeStandards(XSSFWorkbook wb, ExportStyles s, AuthorizedSchool auth, UUID yearId) {
        Sheet sh = startSheetFromSpecs(wb, ImportSheetType.STANDARDS, s);
        int r = 1;
        for (StandardResponse std : standardOps.listStandards(auth, yearId, null).items()) {
            writeTextRow(sh, r++, s.textCell, std.code(), std.name(), String.valueOf(std.sortOrder()));
        }
        finishSheet(sh, ImportColumnAliases.specsFor(ImportSheetType.STANDARDS).size());
    }

    private void writeDivisions(XSSFWorkbook wb, ExportStyles s, AuthorizedSchool auth, UUID yearId) {
        Sheet sh = startSheetFromSpecs(wb, ImportSheetType.DIVISIONS, s);
        int r = 1;
        for (ClassSectionResponse c : classOps.listClassSections(auth, yearId, null, null).items()) {
            writeTextRow(sh, r++, s.textCell, c.standardCode(), c.divisionLabel(), c.divisionLabel());
        }
        finishSheet(sh, ImportColumnAliases.specsFor(ImportSheetType.DIVISIONS).size());
    }

    private void writeCalendar(XSSFWorkbook wb, ExportStyles s, AuthorizedSchool auth, UUID yearId) {
        Sheet sh = startSheetFromSpecs(wb, ImportSheetType.CALENDAR, s);
        CalendarResponse cal = calendarOps.getCalendar(auth, yearId).body();
        int r = 1;
        for (WorkingDayLayoutDto d : cal.days()) {
            if (!d.isWorkingDay()) {
                writeTextRow(sh, r++, s.textCell, String.valueOf(d.dayOfWeek()), "FALSE", "1", "BLOCKED", "Off", "08:00", "08:40");
                continue;
            }
            for (CalendarTimeSlotDto sl : d.slots()) {
                writeTextRow(sh, r++, s.textCell,
                        String.valueOf(d.dayOfWeek()), "TRUE", String.valueOf(sl.sequenceNo()),
                        sl.slotType().name(), sl.label(), sl.startTime(), sl.endTime());
            }
        }
        finishSheet(sh, ImportColumnAliases.specsFor(ImportSheetType.CALENDAR).size());
    }

    private void writeWorkloads(XSSFWorkbook wb, ExportStyles s, AuthorizedSchool auth, UUID yearId) {
        Sheet sh = startSheetFromSpecs(wb, ImportSheetType.WORKLOAD, s);
        int r = 1;
        for (TeacherResponse t : listAllTeachers(auth)) {
            if (t.teacherCode() == null || t.teacherCode().isBlank()) continue;
            try {
                WorkloadPolicyResponse wp = workloadOps.getWorkloadPolicy(auth, yearId, t.id()).body();
                writeTextRow(sh, r++, s.textCell,
                        t.teacherCode(),
                        wp.teachingEnabled() ? "TRUE" : "FALSE",
                        String.valueOf(wp.maxDailyPeriods()),
                        String.valueOf(wp.maxWeeklyPeriods()),
                        wp.minFreePeriodsPerDay() == null ? "0" : String.valueOf(wp.minFreePeriodsPerDay()),
                        wp.maxConsecutivePeriods() == null ? "" : String.valueOf(wp.maxConsecutivePeriods()),
                        wp.exactWeeklyTarget() == null ? "" : String.valueOf(wp.exactWeeklyTarget()));
            } catch (ApiException ignored) {
                // Teacher has no workload policy yet for this year
            }
        }
        finishSheet(sh, ImportColumnAliases.specsFor(ImportSheetType.WORKLOAD).size());
    }

    private void writeAvailabilities(XSSFWorkbook wb, ExportStyles s, AuthorizedSchool auth, UUID yearId) {
        Sheet sh = startSheetFromSpecs(wb, ImportSheetType.AVAILABILITY, s);
        Map<UUID, int[]> slotMeta = new HashMap<>();
        for (WorkingDayLayoutDto d : calendarOps.getCalendar(auth, yearId).body().days()) {
            for (CalendarTimeSlotDto sl : d.slots()) {
                if (sl.id() != null) slotMeta.put(sl.id(), new int[]{d.dayOfWeek(), sl.sequenceNo()});
            }
        }
        int r = 1;
        for (TeacherResponse t : listAllTeachers(auth)) {
            if (t.teacherCode() == null || t.teacherCode().isBlank()) continue;
            try {
                TeacherAvailabilityResponse av = availabilityOps.getAvailability(auth, yearId, t.id()).body();
                for (var p : av.preferences()) {
                    int[] meta = slotMeta.get(p.timeSlotId());
                    if (meta == null) continue;
                    writeTextRow(sh, r++, s.textCell,
                            t.teacherCode(), String.valueOf(meta[0]), String.valueOf(meta[1]),
                            p.preferenceType().name(), p.reason() == null ? "" : p.reason());
                }
            } catch (ApiException ignored) {
            }
        }
        finishSheet(sh, ImportColumnAliases.specsFor(ImportSheetType.AVAILABILITY).size());
    }

    private void writeCurriculum(XSSFWorkbook wb, ExportStyles s, AuthorizedSchool auth, UUID yearId) {
        Sheet sh = startSheetFromSpecs(wb, ImportSheetType.CURRICULUM, s);
        int r = 1;
        for (StandardResponse std : standardOps.listStandards(auth, yearId, null).items()) {
            for (var req : requirementOps.listEffectiveRequirements(auth, yearId, std.id(), null, true).items()) {
                writeTextRow(sh, r++, s.textCell,
                        std.code(), "", req.subjectCode(),
                        String.valueOf(req.weeklyPeriods()),
                        String.valueOf(req.singlePeriods()),
                        String.valueOf(req.doubleBlocks()),
                        req.dailyMaxPeriods() == null ? "" : String.valueOf(req.dailyMaxPeriods()),
                        req.minDistinctDays() == null ? "" : String.valueOf(req.minDistinctDays()));
            }
        }
        finishSheet(sh, ImportColumnAliases.specsFor(ImportSheetType.CURRICULUM).size());
    }

    private void writeEligibilities(XSSFWorkbook wb, ExportStyles s, AuthorizedSchool auth, UUID yearId) {
        Sheet sh = startSheetFromSpecs(wb, ImportSheetType.ELIGIBILITY, s);
        Map<UUID, String> stdById = new HashMap<>();
        for (StandardResponse std : standardOps.listStandards(auth, yearId, null).items()) {
            stdById.put(std.id(), std.code());
        }
        Map<UUID, String> subjById = new HashMap<>();
        for (SubjectResponse sub : listAllSubjects(auth)) {
            subjById.put(sub.id(), sub.code());
        }
        int r = 1;
        for (TeacherResponse t : listAllTeachers(auth)) {
            if (t.teacherCode() == null || t.teacherCode().isBlank()) continue;
            for (TeacherEligibilityItemDto e : eligibilityOps.getEligibilities(auth, t.id()).body().eligibilities()) {
                // Only export school-wide eligibilities or rows belonging to the requested academic year.
                if (e.academicYearId() != null && !e.academicYearId().equals(yearId)) {
                    continue;
                }
                String subjCode = subjById.get(e.subjectId());
                if (subjCode == null) continue;
                String stdCode = e.standardId() == null ? "" : stdById.getOrDefault(e.standardId(), "");
                if (e.standardId() != null && stdCode.isBlank()) continue;
                writeTextRow(sh, r++, s.textCell, t.teacherCode(), subjCode, stdCode);
            }
        }
        finishSheet(sh, ImportColumnAliases.specsFor(ImportSheetType.ELIGIBILITY).size());
    }

    private void writeAssignments(XSSFWorkbook wb, ExportStyles s, AuthorizedSchool auth, UUID yearId) {
        Sheet sh = startSheetFromSpecs(wb, ImportSheetType.ASSIGNMENTS, s);
        Map<UUID, ClassSectionResponse> divById = new HashMap<>();
        for (ClassSectionResponse c : classOps.listClassSections(auth, yearId, null, null).items()) {
            divById.put(c.id(), c);
        }
        Map<UUID, String> teacherCodeById = new HashMap<>();
        for (TeacherResponse t : listAllTeachers(auth)) {
            teacherCodeById.put(t.id(), t.teacherCode() == null ? "" : t.teacherCode());
        }
        int r = 1;
        for (TeachingAssignmentResponse a : listAllAssignments(auth, yearId)) {
            ClassSectionResponse c = divById.get(a.classSectionId());
            if (c == null) continue;
            writeTextRow(sh, r++, s.textCell,
                    c.standardCode(), c.divisionLabel(), a.subjectCode(),
                    teacherCodeById.getOrDefault(a.teacherId(), ""));
        }
        finishSheet(sh, ImportColumnAliases.specsFor(ImportSheetType.ASSIGNMENTS).size());
    }

    private void writeLockedLessons(XSSFWorkbook wb, ExportStyles s, AuthorizedSchool auth, UUID yearId) {
        Sheet sh = startSheetFromSpecs(wb, ImportSheetType.LOCKED_LESSONS, s);
        Map<UUID, ClassSectionResponse> divById = new HashMap<>();
        for (ClassSectionResponse c : classOps.listClassSections(auth, yearId, null, null).items()) {
            divById.put(c.id(), c);
        }
        Map<UUID, String> teacherCodeById = new HashMap<>();
        for (TeacherResponse t : listAllTeachers(auth)) {
            teacherCodeById.put(t.id(), t.teacherCode() == null ? "" : t.teacherCode());
        }
        Map<UUID, int[]> slotMeta = new HashMap<>();
        for (WorkingDayLayoutDto d : calendarOps.getCalendar(auth, yearId).body().days()) {
            for (CalendarTimeSlotDto sl : d.slots()) {
                if (sl.id() != null && sl.teachingSequenceNo() != null) {
                    slotMeta.put(sl.id(), new int[]{d.dayOfWeek(), sl.teachingSequenceNo()});
                }
            }
        }
        int r = 1;
        for (LockedLessonResponse ll : lockedOps.listLocks(auth, yearId, null, null, null, null).items()) {
            ClassSectionResponse c = divById.get(ll.classSectionId());
            int[] meta = slotMeta.get(ll.startTimeSlotId());
            if (c == null || meta == null) continue;
            writeTextRow(sh, r++, s.textCell,
                    c.standardCode(), c.divisionLabel(), ll.subjectCode(),
                    teacherCodeById.getOrDefault(ll.teacherId(), ""),
                    String.valueOf(meta[0]), String.valueOf(meta[1]),
                    String.valueOf(ll.durationPeriods()),
                    ll.lockReason() == null ? "" : ll.lockReason());
        }
        finishSheet(sh, ImportColumnAliases.specsFor(ImportSheetType.LOCKED_LESSONS).size());
    }

    private static Sheet startSheetFromSpecs(XSSFWorkbook wb, ImportSheetType type, ExportStyles s) {
        List<String> headers = ImportColumnAliases.specsFor(type).stream().map(ColumnFieldSpec::header).toList();
        return startSheet(wb, type.displayName(), headers, s);
    }

    private static Sheet startSheet(XSSFWorkbook wb, String name, List<String> headers, ExportStyles s) {
        Sheet sh = wb.createSheet(name);
        Row hr = sh.createRow(0);
        hr.setHeightInPoints(22);
        for (int i = 0; i < headers.size(); i++) {
            Cell c = hr.createCell(i);
            c.setCellValue(headers.get(i));
            c.setCellStyle(s.header);
        }
        sh.createFreezePane(0, 1);
        return sh;
    }

    private static void writeTextRow(Sheet sh, int rowIdx, CellStyle textStyle, String... vals) {
        Row row = sh.createRow(rowIdx);
        for (int i = 0; i < vals.length; i++) {
            Cell c = row.createCell(i);
            // Force text cell style + formula-injection neutralization (preserves leading zeros!)
            c.setCellValue(ReportSanitizers.safeExcelText(vals[i] == null ? "" : vals[i]));
            c.setCellStyle(textStyle);
        }
    }

    private static void finishSheet(Sheet sh, int cols) {
        if (cols > 0) {
            sh.setAutoFilter(new CellRangeAddress(0, Math.max(0, sh.getLastRowNum()), 0, cols - 1));
            for (int i = 0; i < cols; i++) {
                sh.setColumnWidth(i, 20 * 256);
            }
        }
    }

    private static final class ExportStyles {
        final CellStyle header;
        final CellStyle textCell;

        ExportStyles(XSSFWorkbook wb) {
            Font hf = wb.createFont();
            hf.setBold(true);
            hf.setColor(IndexedColors.WHITE.getIndex());
            hf.setFontHeightInPoints((short) 10);
            header = wb.createCellStyle();
            header.setFillForegroundColor(new XSSFColor(NAVY, null));
            header.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            header.setFont(hf);
            header.setVerticalAlignment(VerticalAlignment.CENTER);
            header.setBorderBottom(BorderStyle.THIN);

            DataFormat fmt = wb.createDataFormat();
            textCell = wb.createCellStyle();
            textCell.setDataFormat(fmt.getFormat("@"));
            textCell.setVerticalAlignment(VerticalAlignment.CENTER);
        }
    }
}
