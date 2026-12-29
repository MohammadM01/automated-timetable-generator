package io.github.mohammadm01.ismtimetables.rooms.infrastructure;

import io.github.mohammadm01.ismtimetables.rooms.application.RoomService;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.RoomAvailabilityOverride;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.RoomAvailabilityType;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.RoomCategory;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.RoomRecord;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.AcademicCalendarOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.AcademicStructureOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.CurriculumOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.ClassSectionResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.SubjectResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.CalendarResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.CalendarTimeSlotDto;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.WorkingDayLayoutDto;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DataValidation;
import org.apache.poi.ss.usermodel.DataValidationConstraint;
import org.apache.poi.ss.usermodel.DataValidationHelper;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellRangeAddressList;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Phase F13.4 room-enabled Excel template builder and transactional importer.
 * <p>
 * Extends any standard F11 master workbook with four OPTIONAL sheets:
 * {@code Rooms}, {@code Room Availability}, {@code Class Room Policies},
 * and {@code Subject Room Requirements}. Never silently enables room scheduling.
 */
@Service
public class RoomExcelImportService {

    public static final String SHEET_ROOMS = "Rooms";
    public static final String SHEET_AVAIL = "Room Availability";
    public static final String SHEET_CLASS_POL = "Class Room Policies";
    public static final String SHEET_SUBJ_REQ = "Subject Room Requirements";

    private static final String[] STD_CODES = {"V", "VI", "VII", "VIII", "IX", "X"};
    private static final int[] DIV_COUNTS = {3, 4, 4, 4, 4, 3};

    private final RoomService roomService;
    private final AcademicStructureOperations.ClassSections classesOps;
    private final CurriculumOperations.Subjects subjectsOps;
    private final AcademicCalendarOperations calendarOps;

    public RoomExcelImportService(
            RoomService roomService,
            AcademicStructureOperations.ClassSections classesOps,
            CurriculumOperations.Subjects subjectsOps,
            AcademicCalendarOperations calendarOps
    ) {
        this.roomService = roomService;
        this.classesOps = classesOps;
        this.subjectsOps = subjectsOps;
        this.calendarOps = calendarOps;
    }

    public record RoomImportIssue(String sheet, int row, String column, String rejectedValue, String code, String message) {}

    public record RoomImportResult(
            boolean committed,
            int roomsCreated,
            int availabilityUpdated,
            int classPoliciesUpdated,
            int subjectRequirementsCreated,
            boolean roomSchedulingEnabled,
            List<RoomImportIssue> issues
    ) {}

    /**
     * Appends the four optional room sheets to an existing F11 XLSX template byte array.
     * Preserves 100% backward compatibility with all existing 12-sheet templates.
     */
    public byte[] appendRoomSheetsToTemplate(byte[] baseWorkbookBytes, boolean includeSampleFixtureA) throws IOException {
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(baseWorkbookBytes));
             ByteArrayOutputStream out = new ByteArrayOutputStream(65_536)) {
            CellStyle hdr = headerStyle(wb);
            CellStyle desc = descStyle(wb);

            // 1. Rooms
            Sheet rooms = wb.createSheet(SHEET_ROOMS);
            writeSheetHeader(rooms, hdr, desc,
                    new String[]{"Room Code*", "Room Name*", "Category*", "Building", "Floor", "Capacity*", "Equipment Tags", "Active"},
                    new String[]{"Unique code (e.g. R101)", "Display name", "REGULAR_CLASSROOM / COMPUTER_LAB / ...", "Building name", "Floor label", "1..5000", "Comma-separated tags", "TRUE/FALSE"});
            addDropdown(rooms, 2, new String[]{"REGULAR_CLASSROOM", "COMPUTER_LAB", "SCIENCE_LAB", "LIBRARY", "AUDITORIUM", "SPORTS_GROUND", "ART_MUSIC_ROOM", "CUSTOM"});
            addDropdown(rooms, 7, new String[]{"TRUE", "FALSE"});
            if (includeSampleFixtureA) {
                int r = 2;
                for (int i = 0; i < 22; i++) {
                    writeRow(rooms, r++, "R" + (101 + i), "Classroom " + (101 + i), "REGULAR_CLASSROOM",
                            i < 11 ? "Block A" : "Block B", i % 2 == 0 ? "1" : "2", "45", "board, projector", "TRUE");
                }
                writeRow(rooms, r++, "CLAB1", "Computer Lab 1", "COMPUTER_LAB", "Lab Wing", "G", "45", "pc, projector", "TRUE");
                writeRow(rooms, r++, "CLAB2", "Computer Lab 2", "COMPUTER_LAB", "Lab Wing", "G", "45", "pc, projector", "TRUE");
                writeRow(rooms, r++, "SLAB1", "Science Lab 1", "SCIENCE_LAB", "Lab Wing", "1", "45", "bench, safety", "TRUE");
                writeRow(rooms, r, "SLAB2", "Science Lab 2", "SCIENCE_LAB", "Lab Wing", "1", "45", "bench, safety", "TRUE");
            }
            sizeCols(rooms, 8);

            // 2. Room Availability
            Sheet avail = wb.createSheet(SHEET_AVAIL);
            writeSheetHeader(avail, hdr, desc,
                    new String[]{"Room Code*", "Day (1-7)*", "Slot #*", "Availability*", "Reason"},
                    new String[]{"Matches Rooms sheet", "1=Mon .. 7=Sun", "Period sequence #", "UNAVAILABLE / PREFERRED", "Optional note"});
            addDropdown(avail, 3, new String[]{"UNAVAILABLE", "PREFERRED"});
            sizeCols(avail, 5);

            // 3. Class Room Policies
            Sheet cp = wb.createSheet(SHEET_CLASS_POL);
            writeSheetHeader(cp, hdr, desc,
                    new String[]{"Standard Code*", "Division Code*", "Student Strength", "Home Room Code", "Permitted Room Codes"},
                    new String[]{"Matches Standards sheet", "Matches Divisions sheet", "1..5000", "Optional home room", "Optional comma-separated codes"});
            if (includeSampleFixtureA) {
                int r = 2;
                int roomIdx = 0;
                for (int s = 0; s < STD_CODES.length; s++) {
                    for (int d = 1; d <= DIV_COUNTS[s]; d++) {
                        writeRow(cp, r++, STD_CODES[s], "G" + d, "38", "R" + (101 + roomIdx++), "");
                    }
                }
            }
            sizeCols(cp, 5);

            // 4. Subject Room Requirements
            Sheet sr = wb.createSheet(SHEET_SUBJ_REQ);
            writeSheetHeader(sr, hdr, desc,
                    new String[]{"Subject Code*", "Standard Code", "Division Code", "Required Category", "Required Equipment", "Mandatory Room Code", "Preferred Room Code", "Room Free", "Share Across Standards"},
                    new String[]{"Matches Subjects sheet", "Optional restriction", "Optional restriction", "Optional category", "Comma-separated tags", "Optional mandatory code", "Optional preferred code", "TRUE/FALSE", "TRUE/FALSE"});
            addDropdown(sr, 3, new String[]{"REGULAR_CLASSROOM", "COMPUTER_LAB", "SCIENCE_LAB", "LIBRARY", "AUDITORIUM", "SPORTS_GROUND", "ART_MUSIC_ROOM", "CUSTOM"});
            addDropdown(sr, 7, new String[]{"TRUE", "FALSE"});
            addDropdown(sr, 8, new String[]{"TRUE", "FALSE"});
            if (includeSampleFixtureA) {
                writeRow(sr, 2, "COMP", "", "", "COMPUTER_LAB", "pc", "", "CLAB1", "FALSE", "TRUE");
                writeRow(sr, 3, "LAB", "", "", "SCIENCE_LAB", "bench", "", "SLAB1", "FALSE", "TRUE");
                writeRow(sr, 4, "PE", "", "", "", "", "", "", "TRUE", "TRUE");
            }
            sizeCols(sr, 9);

            wb.write(out);
            return out.toByteArray();
        }
    }

    /**
     * Validates and atomically imports any present optional room sheets from an XLSX workbook.
     * Existing templates without room sheets succeed as a clean no-op without modifying rooms.
     * Never silently enables room scheduling unless {@code enableRoomScheduling} is {@code true}.
     */
    @Transactional
    public RoomImportResult importRoomSheets(
            AuthorizedSchool auth,
            UUID academicYearId,
            byte[] xlsxBytes,
            boolean enableRoomScheduling
    ) throws IOException {
        UUID schoolId = auth.schoolId();
        UUID userId = auth.userId();
        List<RoomImportIssue> issues = new ArrayList<>();
        DataFormatter fmt = new DataFormatter(Locale.ROOT);

        try (Workbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsxBytes))) {
            Sheet roomsSheet = wb.getSheet(SHEET_ROOMS);
            Sheet availSheet = wb.getSheet(SHEET_AVAIL);
            Sheet cpSheet = wb.getSheet(SHEET_CLASS_POL);
            Sheet srSheet = wb.getSheet(SHEET_SUBJ_REQ);

            // Backward compatibility: no room sheets => clean no-op!
            if (roomsSheet == null && availSheet == null && cpSheet == null && srSheet == null) {
                return new RoomImportResult(true, 0, 0, 0, 0, false, List.of());
            }

            // Preload existing room codes (uppercase) for duplicate & reference checks
            Map<String, RoomRecord> roomByCode = new HashMap<>();
            for (RoomRecord r : roomService.listRooms(schoolId, false, null, null)) {
                roomByCode.put(r.roomCode().toUpperCase(Locale.ROOT), r);
            }

            // 1. Validate & stage Rooms
            record PendingRoom(String code, String name, RoomCategory cat, String bldg, String floor, int cap, List<String> equip) {}
            List<PendingRoom> pendingRooms = new ArrayList<>();
            Set<String> seenCodes = new HashSet<>();
            if (roomsSheet != null) {
                for (int r = 2; r <= roomsSheet.getLastRowNum(); r++) {
                    Row row = roomsSheet.getRow(r);
                    String code = cell(fmt, row, 0).trim().toUpperCase(Locale.ROOT);
                    String name = cell(fmt, row, 1).trim();
                    if (code.isEmpty() && name.isEmpty()) continue;
                    int excelRow = r + 1;
                    if (code.isEmpty()) {
                        issues.add(new RoomImportIssue(SHEET_ROOMS, excelRow, "Room Code", code, "MISSING_CODE", "Room code is required."));
                        continue;
                    }
                    if (!seenCodes.add(code) || roomByCode.containsKey(code)) {
                        issues.add(new RoomImportIssue(SHEET_ROOMS, excelRow, "Room Code", code, "DUPLICATE_ROOM_CODE", "Duplicate room code: " + code));
                        continue;
                    }
                    if (name.isEmpty()) {
                        issues.add(new RoomImportIssue(SHEET_ROOMS, excelRow, "Room Name", name, "MISSING_NAME", "Room display name is required."));
                        continue;
                    }
                    String catRaw = cell(fmt, row, 2).trim().toUpperCase(Locale.ROOT);
                    RoomCategory cat;
                    try {
                        cat = catRaw.isEmpty() ? RoomCategory.REGULAR_CLASSROOM : RoomCategory.valueOf(catRaw);
                    } catch (IllegalArgumentException ex) {
                        issues.add(new RoomImportIssue(SHEET_ROOMS, excelRow, "Category", catRaw, "INVALID_CATEGORY", "Unknown room category: " + catRaw));
                        continue;
                    }
                    int cap;
                    try {
                        cap = Integer.parseInt(cell(fmt, row, 5).trim());
                        if (cap <= 0 || cap > 5000) throw new NumberFormatException();
                    } catch (NumberFormatException ex) {
                        issues.add(new RoomImportIssue(SHEET_ROOMS, excelRow, "Capacity", cell(fmt, row, 5), "INVALID_CAPACITY", "Capacity must be an integer 1..5000."));
                        continue;
                    }
                    List<String> equip = splitTags(cell(fmt, row, 6));
                    pendingRooms.add(new PendingRoom(code, name, cat,
                            defaultIfBlank(cell(fmt, row, 3), "Main"),
                            defaultIfBlank(cell(fmt, row, 4), "Ground"),
                            cap, equip));
                }
            }

            // Build combined room code lookup (existing + staged) for downstream validation
            Set<String> validRoomCodes = new HashSet<>(roomByCode.keySet());
            Map<String, RoomCategory> catByCode = new HashMap<>();
            roomByCode.forEach((k, v) -> catByCode.put(k, v.category()));
            for (PendingRoom pr : pendingRooms) {
                validRoomCodes.add(pr.code());
                catByCode.put(pr.code(), pr.cat());
            }

            // Preload classes, subjects, calendar slots scoped strictly to authenticated school
            Map<String, UUID> classByKey = new HashMap<>();
            for (ClassSectionResponse c : classesOps.listClassSections(auth, academicYearId, null, null).items()) {
                classByKey.put((c.standardCode() + "|" + c.divisionLabel()).toUpperCase(Locale.ROOT), c.id());
            }
            Map<String, UUID> subjectByCode = new HashMap<>();
            for (SubjectResponse sub : subjectsOps.listSubjects(auth, null, null, 0, 500, null).items()) {
                subjectByCode.put(sub.code().toUpperCase(Locale.ROOT), sub.id());
            }
            Map<String, UUID> slotByDaySeq = new HashMap<>();
            CalendarResponse cal = calendarOps.getCalendar(auth, academicYearId).body();
            for (WorkingDayLayoutDto d : cal.days()) {
                if (!d.isWorkingDay()) continue;
                for (CalendarTimeSlotDto sl : d.slots()) {
                    if (sl.id() != null) {
                        slotByDaySeq.put(d.dayOfWeek() + "|" + sl.sequenceNo(), sl.id());
                    }
                }
            }

            // 2. Validate Room Availability rows
            record PendingAvail(String roomCode, UUID slotId, RoomAvailabilityType type, String reason) {}
            List<PendingAvail> pendingAvail = new ArrayList<>();
            if (availSheet != null) {
                for (int r = 2; r <= availSheet.getLastRowNum(); r++) {
                    Row row = availSheet.getRow(r);
                    String rc = cell(fmt, row, 0).trim().toUpperCase(Locale.ROOT);
                    if (rc.isEmpty()) continue;
                    int excelRow = r + 1;
                    if (!validRoomCodes.contains(rc)) {
                        issues.add(new RoomImportIssue(SHEET_AVAIL, excelRow, "Room Code", rc, "UNKNOWN_ROOM", "Unknown room code: " + rc));
                        continue;
                    }
                    String daySeq = cell(fmt, row, 1).trim() + "|" + cell(fmt, row, 2).trim();
                    UUID slotId = slotByDaySeq.get(daySeq);
                    if (slotId == null) {
                        issues.add(new RoomImportIssue(SHEET_AVAIL, excelRow, "Day/Slot", daySeq, "INVALID_SLOT", "Slot not found in working calendar: " + daySeq));
                        continue;
                    }
                    String tRaw = defaultIfBlank(cell(fmt, row, 3), "UNAVAILABLE").toUpperCase(Locale.ROOT);
                    RoomAvailabilityType type;
                    try {
                        type = RoomAvailabilityType.valueOf(tRaw);
                    } catch (IllegalArgumentException ex) {
                        issues.add(new RoomImportIssue(SHEET_AVAIL, excelRow, "Availability", tRaw, "INVALID_AVAILABILITY", "Use UNAVAILABLE or PREFERRED."));
                        continue;
                    }
                    pendingAvail.add(new PendingAvail(rc, slotId, type, cell(fmt, row, 4)));
                }
            }

            // 3. Validate Class Room Policies rows
            record PendingClassPolicy(UUID classId, Integer strength, String homeRoomCode, List<String> permCodes) {}
            List<PendingClassPolicy> pendingCp = new ArrayList<>();
            if (cpSheet != null) {
                for (int r = 2; r <= cpSheet.getLastRowNum(); r++) {
                    Row row = cpSheet.getRow(r);
                    String std = cell(fmt, row, 0).trim().toUpperCase(Locale.ROOT);
                    String div = cell(fmt, row, 1).trim().toUpperCase(Locale.ROOT);
                    if (std.isEmpty() && div.isEmpty()) continue;
                    int excelRow = r + 1;
                    UUID classId = classByKey.get(std + "|" + div);
                    if (classId == null) {
                        issues.add(new RoomImportIssue(SHEET_CLASS_POL, excelRow, "Standard/Division", std + " " + div, "UNKNOWN_CLASS", "Class not found: " + std + " " + div));
                        continue;
                    }
                    Integer strength = null;
                    String sRaw = cell(fmt, row, 2).trim();
                    if (!sRaw.isEmpty()) {
                        try {
                            strength = Integer.parseInt(sRaw);
                            if (strength <= 0 || strength > 5000) throw new NumberFormatException();
                        } catch (NumberFormatException ex) {
                            issues.add(new RoomImportIssue(SHEET_CLASS_POL, excelRow, "Student Strength", sRaw, "INVALID_CAPACITY", "Strength must be 1..5000."));
                            continue;
                        }
                    }
                    String homeCode = cell(fmt, row, 3).trim().toUpperCase(Locale.ROOT);
                    if (!homeCode.isEmpty() && !validRoomCodes.contains(homeCode)) {
                        issues.add(new RoomImportIssue(SHEET_CLASS_POL, excelRow, "Home Room Code", homeCode, "UNKNOWN_ROOM", "Unknown home room: " + homeCode));
                        continue;
                    }
                    List<String> perms = splitTags(cell(fmt, row, 4)).stream().map(x -> x.toUpperCase(Locale.ROOT)).toList();
                    boolean badPerm = false;
                    for (String pc : perms) {
                        if (!validRoomCodes.contains(pc)) {
                            issues.add(new RoomImportIssue(SHEET_CLASS_POL, excelRow, "Permitted Room Codes", pc, "UNKNOWN_ROOM", "Unknown permitted room: " + pc));
                            badPerm = true;
                        }
                    }
                    if (!badPerm) pendingCp.add(new PendingClassPolicy(classId, strength, homeCode.isEmpty() ? null : homeCode, perms));
                }
            }

            // 4. Validate Subject Room Requirements rows
            record PendingSubjReq(UUID subjId, RoomCategory reqCat, List<String> equip, String mandCode, String prefCode, boolean free, boolean share) {}
            List<PendingSubjReq> pendingSr = new ArrayList<>();
            if (srSheet != null) {
                for (int r = 2; r <= srSheet.getLastRowNum(); r++) {
                    Row row = srSheet.getRow(r);
                    String sc = cell(fmt, row, 0).trim().toUpperCase(Locale.ROOT);
                    if (sc.isEmpty()) continue;
                    int excelRow = r + 1;
                    UUID subjId = subjectByCode.get(sc);
                    if (subjId == null) {
                        issues.add(new RoomImportIssue(SHEET_SUBJ_REQ, excelRow, "Subject Code", sc, "UNKNOWN_SUBJECT", "Unknown subject code: " + sc));
                        continue;
                    }
                    boolean free = "TRUE".equalsIgnoreCase(cell(fmt, row, 7).trim());
                    boolean share = !"FALSE".equalsIgnoreCase(cell(fmt, row, 8).trim());
                    RoomCategory reqCat = null;
                    String cRaw = cell(fmt, row, 3).trim().toUpperCase(Locale.ROOT);
                    if (!free && !cRaw.isEmpty()) {
                        try {
                            reqCat = RoomCategory.valueOf(cRaw);
                        } catch (IllegalArgumentException ex) {
                            issues.add(new RoomImportIssue(SHEET_SUBJ_REQ, excelRow, "Required Category", cRaw, "INVALID_CATEGORY", "Unknown category: " + cRaw));
                            continue;
                        }
                    }
                    String mand = cell(fmt, row, 5).trim().toUpperCase(Locale.ROOT);
                    if (!free && !mand.isEmpty()) {
                        if (!validRoomCodes.contains(mand)) {
                            issues.add(new RoomImportIssue(SHEET_SUBJ_REQ, excelRow, "Mandatory Room Code", mand, "UNKNOWN_ROOM", "Unknown mandatory room: " + mand));
                            continue;
                        }
                        if (reqCat != null && catByCode.get(mand) != reqCat) {
                            issues.add(new RoomImportIssue(SHEET_SUBJ_REQ, excelRow, "Mandatory Room Code", mand, "INCOMPATIBLE_CATEGORY", "Mandatory room category does not match " + reqCat));
                            continue;
                        }
                    }
                    String pref = cell(fmt, row, 6).trim().toUpperCase(Locale.ROOT);
                    if (!free && !pref.isEmpty() && !validRoomCodes.contains(pref)) {
                        issues.add(new RoomImportIssue(SHEET_SUBJ_REQ, excelRow, "Preferred Room Code", pref, "UNKNOWN_ROOM", "Unknown preferred room: " + pref));
                        continue;
                    }
                    pendingSr.add(new PendingSubjReq(subjId, reqCat, free ? List.of() : splitTags(cell(fmt, row, 4)),
                            free || mand.isEmpty() ? null : mand,
                            free || pref.isEmpty() ? null : pref,
                            free, share));
                }
            }

            // Abort atomically with zero writes if ANY validation error exists
            if (!issues.isEmpty()) {
                return new RoomImportResult(false, 0, 0, 0, 0, false, issues);
            }

            // Commit atomically inside the active transaction
            int roomsCreated = 0;
            for (PendingRoom pr : pendingRooms) {
                RoomRecord created = roomService.createRoom(schoolId, userId, pr.code(), pr.name(), pr.cat(), null,
                        pr.bldg(), pr.floor(), pr.cap(), pr.equip(), null);
                roomByCode.put(created.roomCode().toUpperCase(Locale.ROOT), created);
                roomsCreated++;
            }

            Map<UUID, List<RoomAvailabilityOverride>> availByRoom = new HashMap<>();
            for (PendingAvail pa : pendingAvail) {
                UUID rid = roomByCode.get(pa.roomCode()).id();
                availByRoom.computeIfAbsent(rid, k -> new ArrayList<>())
                        .add(new RoomAvailabilityOverride(null, rid, pa.slotId(), pa.type(), pa.reason()));
            }
            for (Map.Entry<UUID, List<RoomAvailabilityOverride>> e : availByRoom.entrySet()) {
                roomService.saveAvailability(schoolId, userId, academicYearId, e.getKey(), e.getValue());
            }

            for (PendingClassPolicy pcp : pendingCp) {
                UUID homeId = pcp.homeRoomCode() != null ? roomByCode.get(pcp.homeRoomCode()).id() : null;
                Set<UUID> perms = new HashSet<>();
                for (String code : pcp.permCodes()) perms.add(roomByCode.get(code).id());
                roomService.saveClassPolicy(schoolId, userId, academicYearId, pcp.classId(), pcp.strength(), homeId, perms);
            }

            for (PendingSubjReq psr : pendingSr) {
                UUID mandId = psr.mandCode() != null ? roomByCode.get(psr.mandCode()).id() : null;
                UUID prefId = psr.prefCode() != null ? roomByCode.get(psr.prefCode()).id() : null;
                roomService.createSubjectRequirement(schoolId, userId, academicYearId, psr.subjId(),
                        null, null, psr.reqCat(), psr.equip(), mandId, prefId, psr.free(), psr.share());
            }

            boolean enabledNow = false;
            if (enableRoomScheduling) {
                var cur = roomService.getSettings(schoolId);
                roomService.updateSettings(schoolId, userId, true, cur.homeRoomBonusWeight(),
                        cur.minimizeRoomChangesWeight(), cur.minimizeBuildingChangesWeight(),
                        cur.preferredSubjectRoomWeight(), cur.avoidUnnecessaryLabWeight(),
                        cur.versionLock() > 0 ? cur.versionLock() : null);
                enabledNow = true;
            }
            return new RoomImportResult(true, roomsCreated, pendingAvail.size(), pendingCp.size(), pendingSr.size(), enabledNow, List.of());
        }
    }

    private static String cell(DataFormatter fmt, Row row, int col) {
        if (row == null) return "";
        Cell c = row.getCell(col);
        return c == null ? "" : fmt.formatCellValue(c);
    }

    private static String defaultIfBlank(String s, String def) {
        return (s == null || s.isBlank()) ? def : s.trim();
    }

    private static List<String> splitTags(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        return Arrays.stream(raw.split(",")).map(String::trim).filter(x -> !x.isEmpty()).toList();
    }

    private static CellStyle headerStyle(XSSFWorkbook wb) {
        CellStyle st = wb.createCellStyle();
        Font f = wb.createFont();
        f.setBold(true);
        f.setColor(IndexedColors.WHITE.getIndex());
        st.setFont(f);
        st.setFillForegroundColor(IndexedColors.DARK_BLUE.getIndex());
        st.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        return st;
    }

    private static CellStyle descStyle(XSSFWorkbook wb) {
        CellStyle st = wb.createCellStyle();
        st.setFillForegroundColor(IndexedColors.PALE_BLUE.getIndex());
        st.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        return st;
    }

    private static void writeSheetHeader(Sheet sh, CellStyle hdr, CellStyle desc, String[] cols, String[] hints) {
        Row r0 = sh.createRow(0);
        Row r1 = sh.createRow(1);
        for (int i = 0; i < cols.length; i++) {
            Cell c0 = r0.createCell(i);
            c0.setCellValue(cols[i]);
            c0.setCellStyle(hdr);
            Cell c1 = r1.createCell(i);
            c1.setCellValue(hints[i]);
            c1.setCellStyle(desc);
        }
        sh.createFreezePane(0, 2);
    }

    private static void writeRow(Sheet sh, int r, String... vals) {
        Row row = sh.createRow(r);
        for (int i = 0; i < vals.length; i++) {
            row.createCell(i).setCellValue(vals[i]);
        }
    }

    private static void addDropdown(Sheet sh, int col, String[] values) {
        DataValidationHelper h = sh.getDataValidationHelper();
        DataValidationConstraint c = h.createExplicitListConstraint(values);
        DataValidation dv = h.createValidation(c, new CellRangeAddressList(2, 200, col, col));
        dv.setShowErrorBox(true);
        sh.addValidationData(dv);
    }

    private static void sizeCols(Sheet sh, int n) {
        for (int i = 0; i < n; i++) sh.setColumnWidth(i, 4800);
    }
}
