package io.github.mohammadm01.ismtimetables.schoolimport.application;

import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.ClassSectionResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.StandardResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.SubjectResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.TeacherResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeachingAssignmentDtos.TeachingAssignmentResponse;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.AssignmentRow;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.AvailabilityRow;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.CalendarSlotRow;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.ConflictMode;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.CurriculumRow;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.DivisionRow;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.EligibilityRow;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.ImportIssue;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.ImportPreviewSummary;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.ImportSheetType;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.IssueSeverity;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.LockedLessonRow;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.ParsedImportPayload;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.RawRow;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.RawSheetData;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.SheetPreviewCounts;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.StandardRow;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.SubjectRow;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.TeacherRow;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.WorkloadRow;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Pure, batch-indexed spreadsheet validator (zero per-row DB queries).
 * Converts mapped raw sheets into strongly-typed {@link ParsedImportPayload} rows,
 * checks cross-sheet references, arithmetic invariants, calendar overlaps, workload caps,
 * eligibility, locked lesson clashes, and existing DB conflicts.
 */
@Component
public class ImportValidator {

    private static final Pattern HEX_COLOR = Pattern.compile("^#[0-9A-Fa-f]{6}$");
    private static final Set<String> SLOT_TYPES = Set.of("TEACHING", "ASSEMBLY", "RECESS", "LUNCH", "BLOCKED");
    private static final Set<String> SUBJECT_CATS = Set.of("CORE", "ELECTIVE", "PRACTICAL", "CO_CURRICULAR");
    private static final Set<String> EMP_TYPES = Set.of("FULL_TIME", "PART_TIME", "VISITING");
    private static final Set<String> AVAIL_STATES = Set.of("UNAVAILABLE", "PREFERRED", "AVOID", "ADMIN_FREE");

    public record ExistingSnapshot(
            Map<String, StandardResponse> standardsByCode,
            Map<String, ClassSectionResponse> divisionsByKey,
            Map<String, SubjectResponse> subjectsByCode,
            Map<String, TeacherResponse> teachersByCode,
            Map<String, TeachingAssignmentResponse> assignmentsByKey,
            Map<String, Set<String>> existingTeacherEligCodes,
            int existingCalendarDays,
            boolean hasAcademicYear,
            Map<String, Set<String>> existingTeacherEligScopedKeys
    ) {
        public ExistingSnapshot(
                Map<String, StandardResponse> standardsByCode,
                Map<String, ClassSectionResponse> divisionsByKey,
                Map<String, SubjectResponse> subjectsByCode,
                Map<String, TeacherResponse> teachersByCode,
                Map<String, TeachingAssignmentResponse> assignmentsByKey,
                Map<String, Set<String>> existingTeacherEligCodes,
                int existingCalendarDays
        ) {
            this(standardsByCode, divisionsByKey, subjectsByCode, teachersByCode, assignmentsByKey,
                    existingTeacherEligCodes, existingCalendarDays, true, Map.of());
        }
    }

    public record ValidationResult(
            ParsedImportPayload payload,
            ImportPreviewSummary summary,
            List<ImportIssue> issues
    ) {
    }

    public ValidationResult parseAndValidate(
            Map<ImportSheetType, RawSheetData> sheets,
            Map<String, Map<String, String>> mappingBySheet,
            ConflictMode conflictMode,
            ExistingSnapshot existing
    ) {
        List<ImportIssue> issues = new ArrayList<>();
        Map<ImportSheetType, int[]> counts = new LinkedHashMap<>();
        for (ImportSheetType t : ImportSheetType.values()) counts.put(t, new int[7]);

        List<CalendarSlotRow> calendar = parseCalendar(sheets.get(ImportSheetType.CALENDAR), mappingBySheet, issues);
        List<StandardRow> standards = parseStandards(sheets.get(ImportSheetType.STANDARDS), mappingBySheet, issues);
        List<DivisionRow> divisions = parseDivisions(sheets.get(ImportSheetType.DIVISIONS), mappingBySheet, issues);
        List<SubjectRow> subjects = parseSubjects(sheets.get(ImportSheetType.SUBJECTS), mappingBySheet, issues);
        List<TeacherRow> teachers = parseTeachers(sheets.get(ImportSheetType.TEACHERS), mappingBySheet, issues);
        List<WorkloadRow> workloads = parseWorkloads(sheets.get(ImportSheetType.WORKLOAD), mappingBySheet, issues);
        List<AvailabilityRow> availabilities = parseAvailabilities(sheets.get(ImportSheetType.AVAILABILITY), mappingBySheet, issues);
        List<CurriculumRow> curriculum = parseCurriculum(sheets.get(ImportSheetType.CURRICULUM), mappingBySheet, issues);
        List<EligibilityRow> eligibilities = parseEligibilities(sheets.get(ImportSheetType.ELIGIBILITY), mappingBySheet, issues);
        List<AssignmentRow> assignments = parseAssignments(sheets.get(ImportSheetType.ASSIGNMENTS), mappingBySheet, issues);
        List<LockedLessonRow> locked = parseLocked(sheets.get(ImportSheetType.LOCKED_LESSONS), mappingBySheet, issues);

        // Build unified code indexes (existing + incoming)
        Set<String> allStd = new HashSet<>(existing.standardsByCode().keySet());
        Set<String> allDiv = new HashSet<>(existing.divisionsByKey().keySet());
        Set<String> allSubj = new HashSet<>(existing.subjectsByCode().keySet());
        Set<String> allTch = new HashSet<>(existing.teachersByCode().keySet());

        // 1. Calendar validation (overlaps, invalid times, working days)
        Map<Integer, List<CalendarSlotRow>> calByDay = new HashMap<>();
        Set<String> calKeys = new HashSet<>();
        for (CalendarSlotRow row : calendar) {
            bump(counts, ImportSheetType.CALENDAR, 0);
            String key = row.dayOfWeek() + ":" + row.sequenceNo();
            if (!calKeys.add(key)) {
                err(issues, counts, ImportSheetType.CALENDAR, row.rowNumber(), "Slot #", key,
                        "DUPLICATE_CALENDAR_SLOT", "Duplicate slot number on day " + row.dayOfWeek() + ".",
                        "Use unique sequential slot numbers per day.");
                continue;
            }
            if (!row.workingDay()) continue;
            LocalTime st = parseTime(row.startTime());
            LocalTime en = parseTime(row.endTime());
            if (st == null || en == null || !en.isAfter(st)) {
                err(issues, counts, ImportSheetType.CALENDAR, row.rowNumber(), "Start/End Time",
                        row.startTime() + "-" + row.endTime(), "INVALID_TIME_RANGE",
                        "End time must be after start time (HH:mm).", "Correct start/end times.");
                continue;
            }
            calByDay.computeIfAbsent(row.dayOfWeek(), k -> new ArrayList<>()).add(row);
        }
        for (var e : calByDay.entrySet()) {
            List<CalendarSlotRow> daySlots = e.getValue();
            daySlots.sort(Comparator.comparingInt(CalendarSlotRow::sequenceNo));
            for (int i = 1; i < daySlots.size(); i++) {
                LocalTime prevEnd = parseTime(daySlots.get(i - 1).endTime());
                LocalTime curStart = parseTime(daySlots.get(i).startTime());
                if (prevEnd != null && curStart != null && curStart.isBefore(prevEnd)) {
                    err(issues, counts, ImportSheetType.CALENDAR, daySlots.get(i).rowNumber(), "Start Time",
                            daySlots.get(i).startTime(), "CALENDAR_OVERLAP",
                            "Overlaps previous slot on day " + e.getKey() + ".", "Adjust slot timings so they do not overlap.");
                }
            }
        }
        if (!calendar.isEmpty()) {
            if (existing.existingCalendarDays() > 0 && conflictMode == ConflictMode.CREATE_ONLY) {
                counts.get(ImportSheetType.CALENDAR)[4] += 1;
                issues.add(new ImportIssue(ImportSheetType.CALENDAR.displayName(), 0, "Calendar", "Existing",
                        IssueSeverity.ERROR, "CALENDAR_EXISTS_CREATE_ONLY",
                        "Academic calendar already exists for this year.",
                        "Switch conflict mode to Create & Update to replace the calendar."));
            } else if (existing.existingCalendarDays() > 0) {
                counts.get(ImportSheetType.CALENDAR)[2] = calendar.size();
            } else {
                counts.get(ImportSheetType.CALENDAR)[1] = calendar.size();
            }
        }

        // 2. Standards
        Set<String> seenStd = new HashSet<>();
        for (StandardRow r : standards) {
            bump(counts, ImportSheetType.STANDARDS, 0);
            String k = norm(r.code());
            if (!seenStd.add(k)) {
                err(issues, counts, ImportSheetType.STANDARDS, r.rowNumber(), "Standard Code", r.code(),
                        "DUPLICATE_STANDARD_CODE", "Duplicate standard code in upload.", "Keep each standard code unique.");
                continue;
            }
            allStd.add(k);
            classifyExisting(counts, issues, ImportSheetType.STANDARDS, r.rowNumber(), "Standard Code", r.code(),
                    existing.standardsByCode().containsKey(k), conflictMode);
        }

        // 3. Class Divisions
        Set<String> seenDiv = new HashSet<>();
        for (DivisionRow r : divisions) {
            bump(counts, ImportSheetType.DIVISIONS, 0);
            String sk = norm(r.standardCode());
            if (!allStd.contains(sk)) {
                err(issues, counts, ImportSheetType.DIVISIONS, r.rowNumber(), "Standard Code", r.standardCode(),
                        "UNKNOWN_STANDARD", "Standard '" + r.standardCode() + "' not found.", "Add it to the Standards sheet first.");
                continue;
            }
            String dk = sk + ":" + norm(r.code());
            if (!seenDiv.add(dk)) {
                err(issues, counts, ImportSheetType.DIVISIONS, r.rowNumber(), "Division Code", r.code(),
                        "DUPLICATE_DIVISION_CODE", "Duplicate division inside standard " + r.standardCode() + ".", "Use unique division codes per standard.");
                continue;
            }
            allDiv.add(dk);
            classifyExisting(counts, issues, ImportSheetType.DIVISIONS, r.rowNumber(), "Division Code", dk,
                    existing.divisionsByKey().containsKey(dk), conflictMode);
        }

        // 4. Subjects
        Set<String> seenSubj = new HashSet<>();
        for (SubjectRow r : subjects) {
            bump(counts, ImportSheetType.SUBJECTS, 0);
            String k = norm(r.code());
            if (!seenSubj.add(k)) {
                err(issues, counts, ImportSheetType.SUBJECTS, r.rowNumber(), "Subject Code", r.code(),
                        "DUPLICATE_SUBJECT_CODE", "Duplicate subject code in upload.", "Use unique subject codes.");
                continue;
            }
            allSubj.add(k);
            classifyExisting(counts, issues, ImportSheetType.SUBJECTS, r.rowNumber(), "Subject Code", r.code(),
                    existing.subjectsByCode().containsKey(k), conflictMode);
        }

        // 5. Teachers
        Set<String> seenTch = new HashSet<>();
        int principalCount = 0;
        for (TeacherRow r : teachers) {
            bump(counts, ImportSheetType.TEACHERS, 0);
            String k = norm(r.teacherCode());
            if (!seenTch.add(k)) {
                err(issues, counts, ImportSheetType.TEACHERS, r.rowNumber(), "Teacher Code", r.teacherCode(),
                        "DUPLICATE_TEACHER_CODE", "Duplicate teacher code in upload.", "Keep teacher codes unique.");
                continue;
            }
            if (r.principalProfile()) principalCount += 1;
            allTch.add(k);
            classifyExisting(counts, issues, ImportSheetType.TEACHERS, r.rowNumber(), "Teacher Code", r.teacherCode(),
                    existing.teachersByCode().containsKey(k) || r.principalProfile(), conflictMode);
        }
        if (principalCount > 1) {
            err(issues, counts, ImportSheetType.TEACHERS, 0, "Is Principal", String.valueOf(principalCount),
                    "MULTIPLE_PRINCIPAL_PROFILES", "Only one row may be marked as the principal teaching profile.",
                    "Set Is Principal = TRUE for at most one row.");
        }

        // 6. Teacher Workload
        Map<String, Integer> maxWeeklyByTeacher = new HashMap<>();
        Set<String> seenWl = new HashSet<>();
        for (WorkloadRow r : workloads) {
            bump(counts, ImportSheetType.WORKLOAD, 0);
            String tk = norm(r.teacherCode());
            if (!allTch.contains(tk)) {
                err(issues, counts, ImportSheetType.WORKLOAD, r.rowNumber(), "Teacher Code", r.teacherCode(),
                        "UNKNOWN_TEACHER", "Teacher '" + r.teacherCode() + "' not found.", "Add the teacher to the Teachers sheet first.");
                continue;
            }
            if (!seenWl.add(tk)) {
                err(issues, counts, ImportSheetType.WORKLOAD, r.rowNumber(), "Teacher Code", r.teacherCode(),
                        "DUPLICATE_WORKLOAD", "Duplicate workload row for teacher " + r.teacherCode() + ".", "Keep one row per teacher.");
                continue;
            }
            if (r.teachingEnabled() && (r.maxWeeklyPeriods() == null || r.maxWeeklyPeriods() < 1)) {
                err(issues, counts, ImportSheetType.WORKLOAD, r.rowNumber(), "Max Weekly", String.valueOf(r.maxWeeklyPeriods()),
                        "INVALID_WORKLOAD_LIMIT", "Teaching-enabled teacher needs Max Weekly >= 1.", "Set a valid weekly cap or disable teaching.");
                continue;
            }
            if (r.maxWeeklyPeriods() != null) maxWeeklyByTeacher.put(tk, r.maxWeeklyPeriods());
            counts.get(ImportSheetType.WORKLOAD)[existing.teachersByCode().containsKey(tk) ? 2 : 1] += 1;
        }

        // 7. Teacher Availability
        for (AvailabilityRow r : availabilities) {
            bump(counts, ImportSheetType.AVAILABILITY, 0);
            if (!allTch.contains(norm(r.teacherCode()))) {
                err(issues, counts, ImportSheetType.AVAILABILITY, r.rowNumber(), "Teacher Code", r.teacherCode(),
                        "UNKNOWN_TEACHER", "Teacher '" + r.teacherCode() + "' not found.", "Add the teacher first.");
                continue;
            }
            counts.get(ImportSheetType.AVAILABILITY)[1] += 1;
        }

        // 8. Curriculum (weeklyPeriods == singlePeriods + 2 * doubleBlocks!)
        Map<String, Integer> stdSubjWeekly = new HashMap<>();
        Map<String, Integer> divSubjWeekly = new HashMap<>();
        Map<String, Integer> stdTotal = new HashMap<>();
        Set<String> seenCurr = new HashSet<>();
        for (CurriculumRow r : curriculum) {
            bump(counts, ImportSheetType.CURRICULUM, 0);
            String sk = norm(r.standardCode());
            String sjk = norm(r.subjectCode());
            if (!allStd.contains(sk)) {
                err(issues, counts, ImportSheetType.CURRICULUM, r.rowNumber(), "Standard Code", r.standardCode(),
                        "UNKNOWN_STANDARD", "Standard '" + r.standardCode() + "' not found.", "Add it in Standards.");
                continue;
            }
            if (!allSubj.contains(sjk)) {
                err(issues, counts, ImportSheetType.CURRICULUM, r.rowNumber(), "Subject Code", r.subjectCode(),
                        "UNKNOWN_SUBJECT", "Subject '" + r.subjectCode() + "' not found.", "Add it in Subjects.");
                continue;
            }
            boolean isOverride = r.divisionCode() != null && !r.divisionCode().isBlank();
            String ck = isOverride ? (sk + ":" + norm(r.divisionCode()) + ":" + sjk) : (sk + "::" + sjk);
            if (isOverride && !allDiv.contains(sk + ":" + norm(r.divisionCode()))) {
                err(issues, counts, ImportSheetType.CURRICULUM, r.rowNumber(), "Division Code", r.divisionCode(),
                        "UNKNOWN_DIVISION", "Division '" + r.divisionCode() + "' not found in " + r.standardCode() + ".",
                        "Leave blank for standard default or fix division code.");
                continue;
            }
            if (!seenCurr.add(ck)) {
                err(issues, counts, ImportSheetType.CURRICULUM, r.rowNumber(), "Subject Code", r.subjectCode(),
                        "DUPLICATE_CURRICULUM", "Duplicate curriculum row.", "Keep one row per standard/division and subject.");
                continue;
            }
            if (r.weeklyPeriods() < 0 || r.singlePeriods() < 0 || r.doubleBlocks() < 0
                    || r.singlePeriods() + 2 * r.doubleBlocks() != r.weeklyPeriods()) {
                err(issues, counts, ImportSheetType.CURRICULUM, r.rowNumber(), "Single/Double",
                        r.singlePeriods() + "+2*" + r.doubleBlocks() + " != " + r.weeklyPeriods(),
                        "LESSON_BLOCK_MISMATCH",
                        "Singles + 2 × Doubles must equal Weekly Periods exactly.",
                        "Adjust singles or double blocks so total equals " + r.weeklyPeriods() + ".");
                continue;
            }
            if (isOverride) divSubjWeekly.put(ck, r.weeklyPeriods());
            else {
                stdSubjWeekly.put(sk + ":" + sjk, r.weeklyPeriods());
                stdTotal.merge(sk, r.weeklyPeriods(), Integer::sum);
            }
            counts.get(ImportSheetType.CURRICULUM)[1] += 1;
        }
        // Check standard total vs calendar weekly teaching capacity
        int weeklyCap = (int) calendar.stream().filter(c -> c.workingDay() && "TEACHING".equalsIgnoreCase(c.slotType())).count();
        if (weeklyCap > 0) {
            for (var e : stdTotal.entrySet()) {
                if (e.getValue() > weeklyCap) {
                    err(issues, counts, ImportSheetType.CURRICULUM, 0, "Weekly Periods", String.valueOf(e.getValue()),
                            "CURRICULUM_EXCEEDS_CAPACITY",
                            "Standard " + e.getKey().toUpperCase(Locale.ROOT) + " demands " + e.getValue()
                                    + " periods/week, exceeding calendar capacity (" + weeklyCap + ").",
                            "Reduce weekly subject periods or add teaching periods to the calendar.");
                }
            }
        }

        // 9. Teacher Eligibility (validates standardCode, academic year, intra-file & DB duplicates, and exact scope!)
        Map<String, Set<String>> eligScopedByTeacher = new HashMap<>();
        existing.existingTeacherEligScopedKeys().forEach((k, v) -> eligScopedByTeacher.put(k, new HashSet<>(v)));
        // Back-compat fallback for callers supplying only subject-only snapshot maps
        if (existing.existingTeacherEligScopedKeys().isEmpty() && !existing.existingTeacherEligCodes().isEmpty()) {
            existing.existingTeacherEligCodes().forEach((k, v) -> {
                Set<String> set = eligScopedByTeacher.computeIfAbsent(k, x -> new HashSet<>());
                for (String sj : v) set.add(sj + "::");
            });
        }
        Set<String> seenEligInFile = new HashSet<>();
        for (EligibilityRow r : eligibilities) {
            bump(counts, ImportSheetType.ELIGIBILITY, 0);
            String tk = norm(r.teacherCode());
            String sjk = norm(r.subjectCode());
            String rawStd = r.standardCode() == null ? "" : r.standardCode().trim();
            String stdKey = rawStd.isEmpty() ? "" : norm(rawStd);
            if (!allTch.contains(tk)) {
                err(issues, counts, ImportSheetType.ELIGIBILITY, r.rowNumber(), "Teacher Code", r.teacherCode(),
                        "UNKNOWN_TEACHER", "Teacher '" + r.teacherCode() + "' not found.", "Add the teacher first.");
                continue;
            }
            if (!allSubj.contains(sjk)) {
                err(issues, counts, ImportSheetType.ELIGIBILITY, r.rowNumber(), "Subject Code", r.subjectCode(),
                        "UNKNOWN_SUBJECT", "Subject '" + r.subjectCode() + "' not found.", "Add the subject first.");
                continue;
            }
            if (!stdKey.isEmpty()) {
                if (!existing.hasAcademicYear()) {
                    err(issues, counts, ImportSheetType.ELIGIBILITY, r.rowNumber(), "Standard Code", rawStd,
                            "ACADEMIC_YEAR_REQUIRED",
                            "Standard-specific eligibility requires an active or selected academic year.",
                            "Select an academic year before importing standard-specific eligibility, or leave Standard Code blank for school-wide eligibility.");
                    continue;
                }
                if (!allStd.contains(stdKey)) {
                    err(issues, counts, ImportSheetType.ELIGIBILITY, r.rowNumber(), "Standard Code", rawStd,
                            "UNKNOWN_STANDARD",
                            "Standard '" + rawStd + "' not found in this academic year.",
                            "Add the standard first, fix the standard code, or leave blank for school-wide eligibility.");
                    continue;
                }
            }
            String scopedEntry = sjk + "::" + stdKey;
            String fileKey = tk + ":" + scopedEntry;
            if (!seenEligInFile.add(fileKey)) {
                counts.get(ImportSheetType.ELIGIBILITY)[3] += 1;
                issues.add(new ImportIssue(ImportSheetType.ELIGIBILITY.displayName(), r.rowNumber(), "Standard/Subject",
                        r.teacherCode() + " / " + r.subjectCode() + (stdKey.isEmpty() ? "" : " / " + rawStd),
                        IssueSeverity.WARNING, "DUPLICATE_ELIGIBILITY_SKIPPED",
                        "Duplicate eligibility row in this workbook will be skipped.",
                        "Remove the duplicate row."));
                continue;
            }
            Set<String> teacherSet = eligScopedByTeacher.computeIfAbsent(tk, k -> new HashSet<>());
            if (!teacherSet.add(scopedEntry)) {
                counts.get(ImportSheetType.ELIGIBILITY)[3] += 1;
                issues.add(new ImportIssue(ImportSheetType.ELIGIBILITY.displayName(), r.rowNumber(), "Standard/Subject",
                        r.teacherCode() + " / " + r.subjectCode() + (stdKey.isEmpty() ? "" : " / " + rawStd),
                        IssueSeverity.WARNING, "ALREADY_EXISTS_SKIPPED",
                        "This teacher eligibility already exists and will be left unchanged.",
                        "No action needed."));
                continue;
            }
            counts.get(ImportSheetType.ELIGIBILITY)[1] += 1;
        }

        // 10. Teaching Assignments (duplicates, exact standard/year eligibility scope, workload cap)
        Set<String> seenAssign = new HashSet<>();
        Map<String, String> assignTeacher = new HashMap<>();
        Map<String, Integer> teacherAssignedLoad = new HashMap<>();
        for (AssignmentRow r : assignments) {
            bump(counts, ImportSheetType.ASSIGNMENTS, 0);
            String sk = norm(r.standardCode());
            String dk = sk + ":" + norm(r.divisionCode());
            String sjk = norm(r.subjectCode());
            String tk = norm(r.teacherCode());
            if (!allDiv.contains(dk)) {
                err(issues, counts, ImportSheetType.ASSIGNMENTS, r.rowNumber(), "Division Code", r.standardCode() + " " + r.divisionCode(),
                        "UNKNOWN_DIVISION", "Class division not found.", "Verify Standards and Class Divisions sheets.");
                continue;
            }
            if (!allSubj.contains(sjk)) {
                err(issues, counts, ImportSheetType.ASSIGNMENTS, r.rowNumber(), "Subject Code", r.subjectCode(),
                        "UNKNOWN_SUBJECT", "Subject not found.", "Add subject in Subjects sheet.");
                continue;
            }
            if (!allTch.contains(tk)) {
                err(issues, counts, ImportSheetType.ASSIGNMENTS, r.rowNumber(), "Teacher Code", r.teacherCode(),
                        "UNKNOWN_TEACHER", "Teacher not found.", "Add teacher in Teachers sheet.");
                continue;
            }
            String ak = dk + ":" + sjk;
            if (!seenAssign.add(ak)) {
                err(issues, counts, ImportSheetType.ASSIGNMENTS, r.rowNumber(), "Assignment", ak,
                        "DUPLICATE_ASSIGNMENT", "Duplicate assignment for class and subject.", "Keep one teacher per class-subject.");
                continue;
            }
            Set<String> eligSet = eligScopedByTeacher.getOrDefault(tk, Set.of());
            boolean allowedByScope = eligSet.contains(sjk + "::") || eligSet.contains(sjk + "::" + sk);
            if (!allowedByScope) {
                String msg = eligSet.isEmpty()
                        ? "Teacher '" + r.teacherCode() + "' has no subject eligibilities configured."
                        : "Teacher '" + r.teacherCode() + "' is not marked eligible for '" + r.subjectCode()
                                + "' in standard '" + r.standardCode() + "'.";
                String fix = eligSet.isEmpty()
                        ? "Add school-wide (blank Standard Code) or standard-specific eligibility for '"
                                + r.subjectCode() + "' in the Teacher Eligibility sheet or on the Teachers page before assigning."
                        : "Add school-wide (blank Standard Code) or standard-specific eligibility for '"
                                + r.subjectCode() + "' (Standard " + r.standardCode()
                                + ") in the Teacher Eligibility sheet, or choose an eligible teacher.";
                err(issues, counts, ImportSheetType.ASSIGNMENTS, r.rowNumber(), "Teacher Code", r.teacherCode(),
                        "TEACHER_INELIGIBLE", msg, fix);
                continue;
            }
            Integer reqW = divSubjWeekly.getOrDefault(dk + ":" + sjk, stdSubjWeekly.get(sk + ":" + sjk));
            if (reqW != null) {
                int nextLoad = teacherAssignedLoad.merge(tk, reqW, Integer::sum);
                Integer cap = maxWeeklyByTeacher.get(tk);
                if (cap != null && nextLoad > cap) {
                    err(issues, counts, ImportSheetType.ASSIGNMENTS, r.rowNumber(), "Teacher Code", r.teacherCode(),
                            "WORKLOAD_EXCEEDED", "Assigned load (" + nextLoad + ") exceeds weekly cap (" + cap + ") for " + r.teacherCode() + ".",
                            "Reassign a class or increase Max Weekly in Teacher Workload.");
                    continue;
                }
            }
            assignTeacher.put(ak, tk);
            classifyExisting(counts, issues, ImportSheetType.ASSIGNMENTS, r.rowNumber(), "Assignment", ak,
                    existing.assignmentsByKey().containsKey(ak), conflictMode);
        }

        // 11. Locked Lessons (clash detection & break-crossing check)
        Set<String> lockClsSlot = new HashSet<>();
        Set<String> lockTchSlot = new HashSet<>();
        for (LockedLessonRow r : locked) {
            bump(counts, ImportSheetType.LOCKED_LESSONS, 0);
            String dk = norm(r.standardCode()) + ":" + norm(r.divisionCode());
            String ak = dk + ":" + norm(r.subjectCode());
            String tk = norm(r.teacherCode());
            if (assignTeacher.containsKey(ak) && !assignTeacher.get(ak).equals(tk)) {
                err(issues, counts, ImportSheetType.LOCKED_LESSONS, r.rowNumber(), "Teacher Code", r.teacherCode(),
                        "LOCKED_TEACHER_MISMATCH", "Locked teacher does not match teaching assignment.",
                        "Match teacher code to Teaching Assignments sheet.");
                continue;
            }
            if (!assignTeacher.containsKey(ak) && !existing.assignmentsByKey().containsKey(ak)) {
                err(issues, counts, ImportSheetType.LOCKED_LESSONS, r.rowNumber(), "Assignment", ak,
                        "LOCKED_ASSIGNMENT_MISSING", "No teaching assignment exists for this locked lesson.",
                        "Add the assignment in Teaching Assignments first.");
                continue;
            }
            if (r.durationPeriods() != 1 && r.durationPeriods() != 2) {
                err(issues, counts, ImportSheetType.LOCKED_LESSONS, r.rowNumber(), "Duration", String.valueOf(r.durationPeriods()),
                        "INVALID_LOCK_DURATION", "Duration must be 1 or 2.", "Enter 1 for single or 2 for double block.");
                continue;
            }
            boolean clash = false;
            for (int off = 0; off < r.durationPeriods(); off++) {
                String cs = dk + ":" + r.dayOfWeek() + ":" + (r.teachingSequenceNo() + off);
                String ts = tk + ":" + r.dayOfWeek() + ":" + (r.teachingSequenceNo() + off);
                if (!lockClsSlot.add(cs)) {
                    err(issues, counts, ImportSheetType.LOCKED_LESSONS, r.rowNumber(), "Period", cs,
                            "LOCKED_CLASS_CLASH", "Two locked lessons occupy the same class period.", "Move one locked lesson.");
                    clash = true;
                }
                if (!lockTchSlot.add(ts)) {
                    err(issues, counts, ImportSheetType.LOCKED_LESSONS, r.rowNumber(), "Teacher Code", ts,
                            "LOCKED_TEACHER_CLASH", "Teacher already has another locked lesson at this slot.", "Move one locked lesson.");
                    clash = true;
                }
            }
            if (!clash) counts.get(ImportSheetType.LOCKED_LESSONS)[1] += 1;
        }

        // Derive warning/error counts strictly from authoritative issues list (includes parse-time errors!)
        for (int[] arr : counts.values()) {
            arr[5] = 0;
            arr[6] = 0;
        }
        Map<String, ImportSheetType> byDisplay = new HashMap<>();
        for (ImportSheetType st : ImportSheetType.values()) {
            byDisplay.put(st.displayName(), st);
        }
        int totalWarnings = 0, totalErrors = 0;
        for (ImportIssue iss : issues) {
            if (iss.severity() == IssueSeverity.ERROR) totalErrors++;
            else totalWarnings++;
            ImportSheetType st = byDisplay.get(iss.sheet());
            if (st != null) {
                counts.get(st)[iss.severity() == IssueSeverity.ERROR ? 6 : 5] += 1;
            }
        }

        List<SheetPreviewCounts> sheetCounts = new ArrayList<>();
        int totalRows = 0, toCreate = 0, toUpdate = 0, unchanged = 0, conflicts = 0;
        for (var e : counts.entrySet()) {
            int[] c = e.getValue();
            if (c[0] == 0 && c[5] == 0 && c[6] == 0) continue;
            sheetCounts.add(new SheetPreviewCounts(e.getKey(), e.getKey().displayName(), c[0], c[1], c[2], c[3], c[4], c[5], c[6]));
            totalRows += c[0]; toCreate += c[1]; toUpdate += c[2]; unchanged += c[3]; conflicts += c[4];
        }
        return new ValidationResult(
                new ParsedImportPayload(calendar, standards, divisions, subjects, teachers, workloads,
                        availabilities, curriculum, eligibilities, assignments, locked),
                new ImportPreviewSummary(totalRows, toCreate, toUpdate, unchanged, conflicts, totalWarnings, totalErrors, sheetCounts),
                issues
        );
    }

    private void classifyExisting(
            Map<ImportSheetType, int[]> counts,
            List<ImportIssue> issues,
            ImportSheetType type,
            int row,
            String col,
            String val,
            boolean exists,
            ConflictMode mode
    ) {
        if (!exists) {
            if (mode == ConflictMode.UPDATE_ONLY) {
                counts.get(type)[3] += 1;
                issues.add(new ImportIssue(type.displayName(), row, col, val, IssueSeverity.WARNING,
                        "NOT_FOUND_SKIPPED", "No matching record exists yet and will be skipped (Update-only mode).",
                        "Switch to Add new & update existing to create new records."));
            } else {
                counts.get(type)[1] += 1;
            }
        } else if (mode == ConflictMode.CREATE_AND_UPDATE || mode == ConflictMode.UPDATE_ONLY) {
            counts.get(type)[2] += 1;
        } else {
            counts.get(type)[4] += 1;
            counts.get(type)[3] += 1;
            issues.add(new ImportIssue(type.displayName(), row, col, val, IssueSeverity.WARNING,
                    "ALREADY_EXISTS_SKIPPED", "Record already exists and will be left unchanged (Create-only mode).",
                    "Switch to Create & Update or Update-only if you intend to update existing records."));
        }
    }

    // ---- Lightweight column parsers ----

    private List<CalendarSlotRow> parseCalendar(RawSheetData s, Map<String, Map<String, String>> map, List<ImportIssue> issues) {
        if (s == null) return List.of();
        Map<String, Integer> idx = headerIndex(s, map.get(ImportSheetType.CALENDAR.name()));
        List<CalendarSlotRow> out = new ArrayList<>();
        for (RawRow r : s.rows()) {
            Integer dow = parseDay(get(r, idx, "dayOfWeek"));
            Boolean wd = parseBool(get(r, idx, "workingDay"));
            Integer seq = parseInt(get(r, idx, "sequenceNo"));
            String st = get(r, idx, "slotType").toUpperCase(Locale.ROOT);
            String label = get(r, idx, "label");
            if (dow == null || wd == null || seq == null || !SLOT_TYPES.contains(st) || label.isEmpty()) {
                issues.add(new ImportIssue(ImportSheetType.CALENDAR.displayName(), r.rowNumber(), "Row", label,
                        IssueSeverity.ERROR, "INVALID_CALENDAR_ROW", "Missing or invalid calendar slot fields.",
                        "Provide Day (1-7), Working Day (TRUE/FALSE), Slot #, valid Slot Type, and Label."));
                continue;
            }
            out.add(new CalendarSlotRow(r.rowNumber(), dow, wd, seq, st, label, get(r, idx, "startTime"), get(r, idx, "endTime")));
        }
        return out;
    }

    private List<StandardRow> parseStandards(RawSheetData s, Map<String, Map<String, String>> map, List<ImportIssue> issues) {
        if (s == null) return List.of();
        Map<String, Integer> idx = headerIndex(s, map.get(ImportSheetType.STANDARDS.name()));
        List<StandardRow> out = new ArrayList<>();
        for (RawRow r : s.rows()) {
            String code = get(r, idx, "code");
            String name = get(r, idx, "name");
            if (code.isEmpty() || name.isEmpty()) {
                issues.add(new ImportIssue(ImportSheetType.STANDARDS.displayName(), r.rowNumber(), "Code/Name", code,
                        IssueSeverity.ERROR, "REQUIRED_FIELD_MISSING", "Standard code and name are required.", "Enter both code and name."));
                continue;
            }
            out.add(new StandardRow(r.rowNumber(), code, name, parseIntOpt(get(r, idx, "sortOrder"))));
        }
        return out;
    }

    private List<DivisionRow> parseDivisions(RawSheetData s, Map<String, Map<String, String>> map, List<ImportIssue> issues) {
        if (s == null) return List.of();
        Map<String, Integer> idx = headerIndex(s, map.get(ImportSheetType.DIVISIONS.name()));
        List<DivisionRow> out = new ArrayList<>();
        for (RawRow r : s.rows()) {
            String sc = get(r, idx, "standardCode");
            String code = get(r, idx, "code");
            String name = get(r, idx, "name");
            if (sc.isEmpty() || code.isEmpty()) {
                issues.add(new ImportIssue(ImportSheetType.DIVISIONS.displayName(), r.rowNumber(), "Standard/Division", code,
                        IssueSeverity.ERROR, "REQUIRED_FIELD_MISSING", "Standard code and division code are required.", "Fill both columns."));
                continue;
            }
            out.add(new DivisionRow(r.rowNumber(), sc, code, name.isEmpty() ? code : name));
        }
        return out;
    }

    private List<SubjectRow> parseSubjects(RawSheetData s, Map<String, Map<String, String>> map, List<ImportIssue> issues) {
        if (s == null) return List.of();
        Map<String, Integer> idx = headerIndex(s, map.get(ImportSheetType.SUBJECTS.name()));
        List<SubjectRow> out = new ArrayList<>();
        for (RawRow r : s.rows()) {
            String code = get(r, idx, "code");
            String name = get(r, idx, "name");
            String cat = get(r, idx, "category").toUpperCase(Locale.ROOT);
            String color = get(r, idx, "colorHex");
            if (code.isEmpty() || name.isEmpty() || !SUBJECT_CATS.contains(cat)) {
                issues.add(new ImportIssue(ImportSheetType.SUBJECTS.displayName(), r.rowNumber(), "Subject", code,
                        IssueSeverity.ERROR, "INVALID_SUBJECT_ROW", "Subject code, name, and valid category are required.",
                        "Use category: CORE, ELECTIVE, PRACTICAL, or CO_CURRICULAR."));
                continue;
            }
            if (!color.isEmpty() && !HEX_COLOR.matcher(color).matches()) color = "#2563EB";
            out.add(new SubjectRow(r.rowNumber(), code, name, cat, color.isEmpty() ? "#2563EB" : color));
        }
        return out;
    }

    private List<TeacherRow> parseTeachers(RawSheetData s, Map<String, Map<String, String>> map, List<ImportIssue> issues) {
        if (s == null) return List.of();
        Map<String, Integer> idx = headerIndex(s, map.get(ImportSheetType.TEACHERS.name()));
        List<TeacherRow> out = new ArrayList<>();
        for (RawRow r : s.rows()) {
            String code = get(r, idx, "teacherCode");
            String name = get(r, idx, "displayName");
            String empRaw = get(r, idx, "employmentType").toUpperCase(Locale.ROOT);
            String emp = empRaw.isEmpty() ? "FULL_TIME" : empRaw;
            String statusRaw = get(r, idx, "active").toUpperCase(Locale.ROOT);
            Boolean active = statusRaw.isEmpty()
                    ? Boolean.TRUE
                    : switch (statusRaw) {
                        case "ACTIVE", "TRUE", "YES", "1" -> Boolean.TRUE;
                        case "INACTIVE", "FALSE", "NO", "0" -> Boolean.FALSE;
                        default -> null;
                    };
            if (code.isEmpty() || name.isEmpty() || !EMP_TYPES.contains(emp) || active == null) {
                issues.add(new ImportIssue(ImportSheetType.TEACHERS.displayName(), r.rowNumber(), "Teacher", code,
                        IssueSeverity.ERROR, "INVALID_TEACHER_ROW",
                        "Teacher code and name are required; employment type must be FULL_TIME, PART_TIME, or VISITING; status ACTIVE or INACTIVE.",
                        "Fill required columns or enable auto-generated teacher codes."));
                continue;
            }
            boolean isPrin = Boolean.TRUE.equals(parseBool(get(r, idx, "principalProfile")));
            out.add(new TeacherRow(r.rowNumber(), code, name, emp, isPrin, active));
        }
        return out;
    }

    private List<WorkloadRow> parseWorkloads(RawSheetData s, Map<String, Map<String, String>> map, List<ImportIssue> issues) {
        if (s == null) return List.of();
        Map<String, Integer> idx = headerIndex(s, map.get(ImportSheetType.WORKLOAD.name()));
        List<WorkloadRow> out = new ArrayList<>();
        for (RawRow r : s.rows()) {
            String tc = get(r, idx, "teacherCode");
            Boolean te = parseBool(get(r, idx, "teachingEnabled"));
            if (tc.isEmpty() || te == null) {
                issues.add(new ImportIssue(ImportSheetType.WORKLOAD.displayName(), r.rowNumber(), "Workload", tc,
                        IssueSeverity.ERROR, "INVALID_WORKLOAD_ROW", "Teacher code and Teaching Enabled (TRUE/FALSE) required.", "Fix row."));
                continue;
            }
            out.add(new WorkloadRow(r.rowNumber(), tc, te,
                    parseIntOpt(get(r, idx, "maxDailyPeriods")),
                    parseIntOpt(get(r, idx, "maxWeeklyPeriods")),
                    parseIntOpt(get(r, idx, "minFreePeriodsPerDay")),
                    parseIntOpt(get(r, idx, "maxConsecutivePeriods")),
                    parseIntOpt(get(r, idx, "targetWeeklyPeriods"))));
        }
        return out;
    }

    private List<AvailabilityRow> parseAvailabilities(RawSheetData s, Map<String, Map<String, String>> map, List<ImportIssue> issues) {
        if (s == null) return List.of();
        Map<String, Integer> idx = headerIndex(s, map.get(ImportSheetType.AVAILABILITY.name()));
        List<AvailabilityRow> out = new ArrayList<>();
        for (RawRow r : s.rows()) {
            String tc = get(r, idx, "teacherCode");
            Integer dow = parseDay(get(r, idx, "dayOfWeek"));
            Integer seq = parseInt(get(r, idx, "sequenceNo"));
            String st = get(r, idx, "state").toUpperCase(Locale.ROOT);
            if (tc.isEmpty() || dow == null || seq == null || !AVAIL_STATES.contains(st)) {
                issues.add(new ImportIssue(ImportSheetType.AVAILABILITY.displayName(), r.rowNumber(), "Availability", tc,
                        IssueSeverity.ERROR, "INVALID_AVAILABILITY_ROW", "Invalid teacher availability row.", "Fix required fields."));
                continue;
            }
            out.add(new AvailabilityRow(r.rowNumber(), tc, dow, seq, st, get(r, idx, "reason")));
        }
        return out;
    }

    private List<CurriculumRow> parseCurriculum(RawSheetData s, Map<String, Map<String, String>> map, List<ImportIssue> issues) {
        if (s == null) return List.of();
        Map<String, Integer> idx = headerIndex(s, map.get(ImportSheetType.CURRICULUM.name()));
        List<CurriculumRow> out = new ArrayList<>();
        for (RawRow r : s.rows()) {
            String sc = get(r, idx, "standardCode");
            String sj = get(r, idx, "subjectCode");
            Integer w = parseInt(get(r, idx, "weeklyPeriods"));
            Integer sgl = parseInt(get(r, idx, "singlePeriods"));
            Integer dbl = parseInt(get(r, idx, "doubleBlocks"));
            if (sc.isEmpty() || sj.isEmpty() || w == null || sgl == null || dbl == null) {
                issues.add(new ImportIssue(ImportSheetType.CURRICULUM.displayName(), r.rowNumber(), "Curriculum", sj,
                        IssueSeverity.ERROR, "INVALID_CURRICULUM_ROW", "Missing required curriculum fields.", "Enter standard, subject, weekly, singles, doubles."));
                continue;
            }
            out.add(new CurriculumRow(r.rowNumber(), sc, get(r, idx, "divisionCode"), sj, w, sgl, dbl,
                    parseIntOpt(get(r, idx, "dailyMaxPeriods")), parseIntOpt(get(r, idx, "minDistinctDays"))));
        }
        return out;
    }

    private List<EligibilityRow> parseEligibilities(RawSheetData s, Map<String, Map<String, String>> map, List<ImportIssue> issues) {
        if (s == null) return List.of();
        Map<String, Integer> idx = headerIndex(s, map.get(ImportSheetType.ELIGIBILITY.name()));
        List<EligibilityRow> out = new ArrayList<>();
        for (RawRow r : s.rows()) {
            String tc = get(r, idx, "teacherCode");
            String sj = get(r, idx, "subjectCode");
            if (tc.isEmpty() || sj.isEmpty()) {
                issues.add(new ImportIssue(ImportSheetType.ELIGIBILITY.displayName(), r.rowNumber(), "Eligibility", tc,
                        IssueSeverity.ERROR, "INVALID_ELIGIBILITY_ROW", "Teacher and subject codes are required.", "Fix row."));
                continue;
            }
            out.add(new EligibilityRow(r.rowNumber(), tc, sj, get(r, idx, "standardCode")));
        }
        return out;
    }

    private List<AssignmentRow> parseAssignments(RawSheetData s, Map<String, Map<String, String>> map, List<ImportIssue> issues) {
        if (s == null) return List.of();
        Map<String, Integer> idx = headerIndex(s, map.get(ImportSheetType.ASSIGNMENTS.name()));
        List<AssignmentRow> out = new ArrayList<>();
        for (RawRow r : s.rows()) {
            String sc = get(r, idx, "standardCode");
            String dc = get(r, idx, "divisionCode");
            String sj = get(r, idx, "subjectCode");
            String tc = get(r, idx, "teacherCode");
            if (sc.isEmpty() || dc.isEmpty() || sj.isEmpty() || tc.isEmpty()) {
                issues.add(new ImportIssue(ImportSheetType.ASSIGNMENTS.displayName(), r.rowNumber(), "Assignment", sj,
                        IssueSeverity.ERROR, "REQUIRED_FIELD_MISSING", "Standard, division, subject, and teacher are required.", "Fill all four columns."));
                continue;
            }
            out.add(new AssignmentRow(r.rowNumber(), sc, dc, sj, tc));
        }
        return out;
    }

    private List<LockedLessonRow> parseLocked(RawSheetData s, Map<String, Map<String, String>> map, List<ImportIssue> issues) {
        if (s == null) return List.of();
        Map<String, Integer> idx = headerIndex(s, map.get(ImportSheetType.LOCKED_LESSONS.name()));
        List<LockedLessonRow> out = new ArrayList<>();
        for (RawRow r : s.rows()) {
            String sc = get(r, idx, "standardCode");
            String dc = get(r, idx, "divisionCode");
            String sj = get(r, idx, "subjectCode");
            String tc = get(r, idx, "teacherCode");
            Integer dow = parseDay(get(r, idx, "dayOfWeek"));
            Integer seq = parseInt(get(r, idx, "teachingSequenceNo"));
            Integer dur = parseInt(get(r, idx, "durationPeriods"));
            if (sc.isEmpty() || dc.isEmpty() || sj.isEmpty() || tc.isEmpty() || dow == null || seq == null || dur == null) {
                issues.add(new ImportIssue(ImportSheetType.LOCKED_LESSONS.displayName(), r.rowNumber(), "Locked Lesson", sj,
                        IssueSeverity.ERROR, "INVALID_LOCKED_ROW", "Missing required locked lesson fields.", "Fix row."));
                continue;
            }
            out.add(new LockedLessonRow(r.rowNumber(), sc, dc, sj, tc, dow, seq, dur, get(r, idx, "reason")));
        }
        return out;
    }

    private static Map<String, Integer> headerIndex(RawSheetData s, Map<String, String> mapping) {
        Map<String, Integer> out = new HashMap<>();
        if (mapping == null) return out;
        Map<String, Integer> colPos = new HashMap<>();
        for (int i = 0; i < s.headers().size(); i++) {
            colPos.putIfAbsent(s.headers().get(i), i);
        }
        for (var e : mapping.entrySet()) {
            Integer pos = colPos.get(e.getValue());
            if (pos != null) out.put(e.getKey(), pos);
        }
        return out;
    }

    private static String get(RawRow r, Map<String, Integer> idx, String key) {
        Integer pos = idx.get(key);
        if (pos == null || pos >= r.values().size()) return "";
        return r.values().get(pos) == null ? "" : r.values().get(pos).trim();
    }

    private static void bump(Map<ImportSheetType, int[]> c, ImportSheetType t, int slot) {
        c.get(t)[slot] += 1;
    }

    private static void err(
            List<ImportIssue> issues, Map<ImportSheetType, int[]> c, ImportSheetType t,
            int row, String col, String val, String code, String msg, String fix
    ) {
        c.get(t)[6] += 1;
        issues.add(new ImportIssue(t.displayName(), row, col, val, IssueSeverity.ERROR, code, msg, fix));
    }

    private static Integer parseInt(String s) {
        try { return s == null || s.isBlank() ? null : Integer.parseInt(s.trim()); }
        catch (NumberFormatException ex) { return null; }
    }

    private static Integer parseIntOpt(String s) {
        return s == null || s.isBlank() ? null : parseInt(s);
    }

    private static Boolean parseBool(String s) {
        if (s == null) return null;
        String u = s.trim().toUpperCase(Locale.ROOT);
        if (u.equals("TRUE") || u.equals("YES") || u.equals("1")) return true;
        if (u.equals("FALSE") || u.equals("NO") || u.equals("0")) return false;
        return null;
    }

    private static Integer parseDay(String s) {
        Integer n = parseInt(s);
        if (n != null && n >= 1 && n <= 7) return n;
        if (s == null) return null;
        return switch (s.trim().toLowerCase(Locale.ROOT)) {
            case "mon", "monday" -> 1;
            case "tue", "tuesday" -> 2;
            case "wed", "wednesday" -> 3;
            case "thu", "thursday" -> 4;
            case "fri", "friday" -> 5;
            case "sat", "saturday" -> 6;
            case "sun", "sunday" -> 7;
            default -> null;
        };
    }

    private static LocalTime parseTime(String s) {
        if (s == null || s.isBlank()) return null;
        try {
            String t = s.trim();
            if (t.length() == 4 && t.charAt(1) == ':') t = "0" + t;
            if (t.length() > 5) t = t.substring(0, 5);
            return LocalTime.parse(t, DateTimeFormatter.ofPattern("HH:mm"));
        } catch (Exception ex) {
            return null;
        }
    }

    public static String norm(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
    }
}
