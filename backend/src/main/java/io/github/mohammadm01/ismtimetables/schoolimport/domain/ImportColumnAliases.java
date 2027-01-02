package io.github.mohammadm01.ismtimetables.schoolimport.domain;

import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.ColumnFieldSpec;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.ImportSheetType;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.SheetMappingProposal;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Authoritative column specifications, common school spreadsheet aliases, and
 * conservative smart header mapper (flags ambiguities — never silently guesses).
 */
public final class ImportColumnAliases {

    private static final Map<ImportSheetType, List<ColumnFieldSpec>> SPECS = new EnumMap<>(ImportSheetType.class);

    static {
        SPECS.put(ImportSheetType.CALENDAR, List.of(
                new ColumnFieldSpec("dayOfWeek", "Day (1-7)*", true, "1=Mon … 7=Sun or weekday name", "1",
                        List.of("day", "day of week", "weekday", "dow")),
                new ColumnFieldSpec("workingDay", "Working Day*", true, "TRUE or FALSE", "TRUE",
                        List.of("working", "is working day", "open", "school day")),
                new ColumnFieldSpec("sequenceNo", "Slot #*", true, "Order of slot on that day (1..n)", "1",
                        List.of("sequence", "seq", "slot", "slot no", "order", "period order")),
                new ColumnFieldSpec("slotType", "Slot Type*", true, "TEACHING, ASSEMBLY, RECESS, LUNCH, BLOCKED", "TEACHING",
                        List.of("type", "period type", "kind")),
                new ColumnFieldSpec("label", "Label*", true, "Display name (e.g., P1, Short Recess)", "P1",
                        List.of("name", "slot label", "period label", "title")),
                new ColumnFieldSpec("startTime", "Start Time*", true, "24h HH:mm", "08:15",
                        List.of("start", "from", "from time", "begin")),
                new ColumnFieldSpec("endTime", "End Time*", true, "24h HH:mm", "08:55",
                        List.of("end", "to", "to time", "finish"))
        ));

        SPECS.put(ImportSheetType.STANDARDS, List.of(
                new ColumnFieldSpec("code", "Standard Code*", true, "Unique short code (e.g., V, IX)", "V",
                        List.of("standard code", "grade code", "class code", "std code")),
                new ColumnFieldSpec("name", "Standard Name*", true, "Display name (e.g., V or Grade 5)", "V",
                        List.of("standard name", "grade", "standard", "grade name", "std")),
                new ColumnFieldSpec("sortOrder", "Sort Order", false, "Numeric display order (1, 2, …)", "1",
                        List.of("order", "rank", "position", "display order"))
        ));

        SPECS.put(ImportSheetType.DIVISIONS, List.of(
                new ColumnFieldSpec("standardCode", "Standard Code*", true, "Must match Standards sheet", "V",
                        List.of("standard", "grade code", "std code", "std")),
                new ColumnFieldSpec("code", "Division Code*", true, "Unique within standard (e.g., G1, A)", "G1",
                        List.of("division code", "section code", "div code", "section", "division")),
                new ColumnFieldSpec("name", "Division Name", false, "Optional label (defaults to code)", "G1",
                        List.of("division name", "section name", "div name"))
        ));

        SPECS.put(ImportSheetType.SUBJECTS, List.of(
                new ColumnFieldSpec("code", "Subject Code*", true, "Unique uppercase code (e.g., MATH)", "MATH",
                        List.of("subject code", "subj code", "abbr", "short code")),
                new ColumnFieldSpec("name", "Subject Name*", true, "Full subject name", "Mathematics",
                        List.of("subject name", "subject", "title")),
                new ColumnFieldSpec("category", "Category*", true, "CORE, ELECTIVE, PRACTICAL, CO_CURRICULAR", "CORE",
                        List.of("type", "group", "subject category")),
                new ColumnFieldSpec("colorHex", "Color Hex", false, "Optional #RRGGBB display color", "#2563EB",
                        List.of("color", "colour", "hex", "color code"))
        ));

        SPECS.put(ImportSheetType.TEACHERS, List.of(
                new ColumnFieldSpec("teacherCode", "Teacher Code*", true, "Stable unique code (e.g., T1, PRINCIPAL)", "T1",
                        List.of("code", "staff code", "emp code", "employee code", "employee id", "staff id", "teacher id")),
                new ColumnFieldSpec("displayName", "Teacher Name*", true, "Full display name", "Aarav Sharma",
                        List.of("name", "full name", "staff name", "faculty name", "teacher", "name of teacher")),
                new ColumnFieldSpec("employmentType", "Employment Type", false, "FULL_TIME (default), PART_TIME, VISITING", "FULL_TIME",
                        List.of("type", "role type", "employment", "contract")),
                new ColumnFieldSpec("principalProfile", "Is Principal", false, "TRUE only for existing principal teaching profile", "FALSE",
                        List.of("principal", "is principal", "head", "principal profile")),
                new ColumnFieldSpec("active", "Status", false, "ACTIVE (default) or INACTIVE", "ACTIVE",
                        List.of("active", "is active", "teacher status"))
        ));

        SPECS.put(ImportSheetType.WORKLOAD, List.of(
                new ColumnFieldSpec("teacherCode", "Teacher Code*", true, "Must match Teachers sheet", "T1",
                        List.of("code", "staff code", "teacher id", "employee code")),
                new ColumnFieldSpec("teachingEnabled", "Teaching Enabled*", true, "TRUE or FALSE", "TRUE",
                        List.of("teaches", "teaching", "enabled")),
                new ColumnFieldSpec("maxDailyPeriods", "Max Daily*", true, "Maximum periods per day", "6",
                        List.of("daily max", "max per day", "max daily", "daily teaching limit")),
                new ColumnFieldSpec("maxWeeklyPeriods", "Max Weekly*", true, "Maximum periods per week", "33",
                        List.of("weekly max", "max per week", "weekly capacity", "max weekly", "weekly teaching limit", "maximum periods")),
                new ColumnFieldSpec("minFreePeriodsPerDay", "Min Free / Day", false, "Minimum free periods per day", "0",
                        List.of("min free", "free periods", "min free daily")),
                new ColumnFieldSpec("maxConsecutivePeriods", "Max Consecutive", false, "Max back-to-back periods (blank inherits school default)", "",
                        List.of("max consecutive", "consecutive max", "maximum consecutive periods")),
                new ColumnFieldSpec("targetWeeklyPeriods", "Target Weekly", false, "Optional requested teaching allocation (separate from Max Weekly)", "",
                        List.of("target", "target weekly", "exact weekly", "requested allocation"))
        ));

        SPECS.put(ImportSheetType.AVAILABILITY, List.of(
                new ColumnFieldSpec("teacherCode", "Teacher Code*", true, "Must match Teachers sheet", "T1",
                        List.of("code", "staff code", "teacher id")),
                new ColumnFieldSpec("dayOfWeek", "Day (1-7)*", true, "1=Mon … 7=Sun", "1",
                        List.of("day", "weekday", "dow")),
                new ColumnFieldSpec("sequenceNo", "Slot #*", true, "Slot sequence number on that day", "2",
                        List.of("slot", "seq", "sequence", "period")),
                new ColumnFieldSpec("state", "Availability*", true, "UNAVAILABLE, PREFERRED, AVOID, ADMIN_FREE", "UNAVAILABLE",
                        List.of("status", "availability", "availability state")),
                new ColumnFieldSpec("reason", "Reason", false, "Optional note", "Department meeting",
                        List.of("note", "notes", "comment"))
        ));

        SPECS.put(ImportSheetType.CURRICULUM, List.of(
                new ColumnFieldSpec("standardCode", "Standard Code*", true, "Must match Standards sheet", "V",
                        List.of("standard", "grade code", "std code", "std")),
                new ColumnFieldSpec("divisionCode", "Division Code", false, "Blank for standard default; code for override", "",
                        List.of("division", "section", "div code", "override division")),
                new ColumnFieldSpec("subjectCode", "Subject Code*", true, "Must match Subjects sheet", "MATH",
                        List.of("subject", "subj code")),
                new ColumnFieldSpec("weeklyPeriods", "Weekly Periods*", true, "Total periods per week", "8",
                        List.of("weekly", "periods", "total periods", "periods per week")),
                new ColumnFieldSpec("singlePeriods", "Single Periods*", true, "Number of 1-period lessons", "8",
                        List.of("singles", "single", "1p count")),
                new ColumnFieldSpec("doubleBlocks", "Double Blocks*", true, "Number of 2-period consecutive blocks", "0",
                        List.of("doubles", "double", "2p blocks", "double count")),
                new ColumnFieldSpec("dailyMaxPeriods", "Daily Max", false, "Optional max per day for subject", "2",
                        List.of("max daily", "daily max")),
                new ColumnFieldSpec("minDistinctDays", "Min Days", false, "Optional min distinct days per week", "1",
                        List.of("min days", "distinct days"))
        ));

        SPECS.put(ImportSheetType.ELIGIBILITY, List.of(
                new ColumnFieldSpec("teacherCode", "Teacher Code*", true, "Must match Teachers sheet", "T1",
                        List.of("code", "staff code", "teacher id")),
                new ColumnFieldSpec("subjectCode", "Subject Code*", true, "Must match Subjects sheet", "MATH",
                        List.of("subject", "subj code")),
                new ColumnFieldSpec("standardCode", "Standard Code", false, "Optional restriction (blank = all standards)", "",
                        List.of("standard", "grade code", "std code"))
        ));

        SPECS.put(ImportSheetType.ASSIGNMENTS, List.of(
                new ColumnFieldSpec("standardCode", "Standard Code*", true, "Must match Standards sheet", "V",
                        List.of("standard", "grade code", "std code", "std")),
                new ColumnFieldSpec("divisionCode", "Division Code*", true, "Must match Class Divisions sheet", "G1",
                        List.of("division", "section", "div code")),
                new ColumnFieldSpec("subjectCode", "Subject Code*", true, "Must match Subjects sheet", "MATH",
                        List.of("subject", "subj code")),
                new ColumnFieldSpec("teacherCode", "Teacher Code*", true, "Must match Teachers sheet", "T1",
                        List.of("teacher", "staff code", "teacher id"))
        ));

        SPECS.put(ImportSheetType.LOCKED_LESSONS, List.of(
                new ColumnFieldSpec("standardCode", "Standard Code*", true, "Must match Standards sheet", "V",
                        List.of("standard", "grade code", "std code")),
                new ColumnFieldSpec("divisionCode", "Division Code*", true, "Must match Class Divisions sheet", "G1",
                        List.of("division", "section", "div code")),
                new ColumnFieldSpec("subjectCode", "Subject Code*", true, "Must match Subjects sheet", "ENG",
                        List.of("subject", "subj code")),
                new ColumnFieldSpec("teacherCode", "Teacher Code*", true, "Must match assignment teacher", "T1",
                        List.of("teacher", "staff code")),
                new ColumnFieldSpec("dayOfWeek", "Day (1-7)*", true, "1=Mon … 7=Sun", "1",
                        List.of("day", "weekday", "dow")),
                new ColumnFieldSpec("teachingSequenceNo", "Teaching Period #*", true, "1..n teaching period (excludes breaks)", "1",
                        List.of("period", "period no", "teaching period", "slot")),
                new ColumnFieldSpec("durationPeriods", "Duration (1 or 2)*", true, "1 for single, 2 for double", "1",
                        List.of("duration", "length", "block size")),
                new ColumnFieldSpec("reason", "Reason", false, "Optional reason", "Fixed assembly duty",
                        List.of("lock reason", "note", "notes"))
        ));
    }

    private ImportColumnAliases() {
    }

    public static List<ColumnFieldSpec> specsFor(ImportSheetType type) {
        return SPECS.getOrDefault(type, List.of());
    }

    public static ImportSheetType detectSheetType(String rawSheetName) {
        String norm = normalize(rawSheetName);
        return switch (norm) {
            case "academic calendar", "calendar", "bell schedule", "timings" -> ImportSheetType.CALENDAR;
            case "standards", "grades", "std" -> ImportSheetType.STANDARDS;
            case "class divisions", "divisions", "classes", "sections" -> ImportSheetType.DIVISIONS;
            case "subjects", "subject catalogue", "subject catalog" -> ImportSheetType.SUBJECTS;
            case "teachers", "staff", "faculty" -> ImportSheetType.TEACHERS;
            case "teacher workload", "workload", "workload policies" -> ImportSheetType.WORKLOAD;
            case "teacher availability", "availability" -> ImportSheetType.AVAILABILITY;
            case "curriculum", "subject requirements", "requirements" -> ImportSheetType.CURRICULUM;
            case "teacher eligibility", "eligibility", "eligibilities" -> ImportSheetType.ELIGIBILITY;
            case "teaching assignments", "assignments", "allocation" -> ImportSheetType.ASSIGNMENTS;
            case "locked lessons", "locked", "fixed lessons", "pinned lessons" -> ImportSheetType.LOCKED_LESSONS;
            default -> null;
        };
    }

    public static SheetMappingProposal proposeMapping(
            ImportSheetType type,
            String sourceSheetName,
            List<String> sourceHeaders,
            Map<String, String> userOverrides
    ) {
        return proposeMapping(type, sourceSheetName, sourceHeaders, userOverrides, Map.of());
    }

    public static SheetMappingProposal proposeMapping(
            ImportSheetType type,
            String sourceSheetName,
            List<String> sourceHeaders,
            Map<String, String> userOverrides,
            Map<String, List<String>> sampleValuesByHeader
    ) {
        Map<String, String> normalizedHeaders = new LinkedHashMap<>();
        for (String h : sourceHeaders) {
            String clean = normalize(h);
            if (!clean.isEmpty()) normalizedHeaders.putIfAbsent(clean, h);
        }

        List<ColumnFieldSpec> specs = specsFor(type);
        Map<String, String> mapped = new LinkedHashMap<>();
        Map<String, List<String>> ambiguous = new LinkedHashMap<>();
        List<String> missing = new ArrayList<>();

        for (ColumnFieldSpec spec : specs) {
            if (userOverrides != null && userOverrides.containsKey(spec.fieldKey())) {
                String chosen = userOverrides.get(spec.fieldKey());
                if (chosen != null && !chosen.isBlank()) {
                    mapped.put(spec.fieldKey(), chosen);
                } else if (spec.required()) {
                    missing.add(spec.fieldKey());
                }
                // Explicit blank string ignores an optional field!
                continue;
            }
            // 1. Exact normalized match on header or fieldKey
            String exact = findExact(spec, normalizedHeaders);
            if (exact != null) {
                mapped.put(spec.fieldKey(), exact);
                continue;
            }
            // 2. Alias matches
            List<String> aliasHits = new ArrayList<>();
            for (String alias : spec.aliases()) {
                String hit = normalizedHeaders.get(normalize(alias));
                if (hit != null && !aliasHits.contains(hit)) aliasHits.add(hit);
            }
            if (aliasHits.size() == 1) {
                mapped.put(spec.fieldKey(), aliasHits.get(0));
            } else if (aliasHits.size() > 1) {
                ambiguous.put(spec.fieldKey(), aliasHits);
            } else if (spec.required()) {
                missing.add(spec.fieldKey());
            }
        }

        java.util.Set<String> usedHeaders = new java.util.HashSet<>(mapped.values());
        List<String> ignored = new ArrayList<>();
        for (String h : sourceHeaders) {
            if (!h.isBlank() && !usedHeaders.contains(h)) ignored.add(h);
        }
        boolean needsConfirm = !ambiguous.isEmpty() || !missing.isEmpty();
        return new SheetMappingProposal(type, sourceSheetName, sourceHeaders, mapped, ambiguous, missing,
                needsConfirm, sampleValuesByHeader, specs, ignored);
    }

    private static String findExact(ColumnFieldSpec spec, Map<String, String> normalizedHeaders) {
        String h1 = normalizedHeaders.get(normalize(spec.header()));
        if (h1 != null) return h1;
        String h2 = normalizedHeaders.get(normalize(spec.header().replace("*", "")));
        if (h2 != null) return h2;
        return normalizedHeaders.get(normalize(spec.fieldKey()));
    }

    public static boolean requiresAcademicYear(ImportModels.ImportScope scope) {
        return switch (scope) {
            case TEACHERS, SUBJECTS -> false;
            default -> true;
        };
    }

    public static String templateFileName(ImportModels.ImportScope scope, boolean sample) {
        String base = switch (scope) {
            case FULL_SCHOOL -> sample ? "iSM-Sample-School" : "iSM-School-Template";
            case TEACHERS -> "iSM-Teachers-Template";
            case STANDARDS -> "iSM-Standards-Template";
            case DIVISIONS -> "iSM-Classes-Template";
            case SUBJECTS -> "iSM-Subjects-Template";
            case CURRICULUM -> "iSM-Curriculum-Template";
            case ASSIGNMENTS -> "iSM-Assignments-Template";
            case CALENDAR -> "iSM-Calendar-Template";
            case WORKLOAD -> "iSM-Teacher-Workload-Template";
            case AVAILABILITY -> "iSM-Teacher-Availability-Template";
            case ELIGIBILITY -> "iSM-Teacher-Eligibility-Template";
            case LOCKED_LESSONS -> "iSM-Fixed-Periods-Template";
        };
        return (sample && scope != ImportModels.ImportScope.FULL_SCHOOL ? base.replace("-Template", "-Sample") : base) + ".xlsx";
    }

    public static String normalize(String raw) {
        if (raw == null) return "";
        return raw.trim()
                .replace("*", "")
                .replace('_', ' ')
                .replace('-', ' ')
                .replaceAll("\\s+", " ")
                .toLowerCase(Locale.ROOT);
    }
}
