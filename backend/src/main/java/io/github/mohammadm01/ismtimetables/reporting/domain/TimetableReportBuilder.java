package io.github.mohammadm01.ismtimetables.reporting.domain;

import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.BellScheduleDay;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.BellScheduleSlot;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.CellState;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.ClassScheduleTable;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.QualityPenaltyRow;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.ReportCell;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.ReportDay;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.ReportHeader;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.ReportRow;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.ReportSummaryStats;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.SubjectAllocationRow;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.SubjectLegendItem;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.TeacherLegendItem;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.TeacherScheduleTable;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.TimetableReportModel;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduledLesson;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SoftPenaltyItem;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingDisplayMetadata;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingDisplayMetadata.AssignmentMetadata;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingDisplayMetadata.ClassMetadata;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingDisplayMetadata.DayMetadata;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingDisplayMetadata.SlotMetadata;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingDisplayMetadata.SubjectMetadata;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingDisplayMetadata.TeacherMetadata;
import io.github.mohammadm01.ismtimetables.timetable.application.TimetableReportReadPort.ReportSourceData;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Single authoritative transformation engine converting an immutable historical timetable
 * snapshot + metadata + lessons into a {@link TimetableReportModel} shared across Excel,
 * PDF, and Print Preview. Counts double periods as exactly two occupied periods and
 * strictly distinguishes FREE, UNAVAILABLE, BREAK, NON_EXISTENT, and UNUSED_CLASS_PERIOD.
 */
public final class TimetableReportBuilder {

    private static final String[] DAY_NAMES = {"", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"};
    private static final String[] DAY_SHORT = {"", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"};

    private TimetableReportBuilder() {
    }

    public static TimetableReportModel build(
            ReportSourceData source,
            SchedulingDisplayMetadata meta,
            Instant exportedAt
    ) {
        ReportHeader header = new ReportHeader(
                source.schoolName(),
                source.schoolAddress(),
                source.academicYearLabel(),
                source.academicYearId(),
                source.versionId(),
                source.jobId(),
                source.alternativeId(),
                source.versionNumber(),
                source.name(),
                source.status(),
                source.snapshotConfigRevision(),
                source.snapshotCalendarRevision(),
                source.currentConfigRevision(),
                source.stale(),
                source.canonicalHash(),
                source.qualityScore(),
                meta.ruleProfileName(),
                meta.ruleProfileVersion(),
                source.createdByName(),
                source.publishedByName(),
                source.publishedAt(),
                exportedAt
        );

        List<DayMetadata> workingDayMetas = meta.days().stream()
                .filter(DayMetadata::workingDay)
                .sorted(Comparator.comparingInt(DayMetadata::dayOfWeek))
                .toList();

        List<ReportDay> workingDays = new ArrayList<>();
        Map<String, SlotMetadata> slotByDaySeq = new HashMap<>();
        int maxTeachingSeq = 0;

        for (DayMetadata d : workingDayMetas) {
            int tCount = 0;
            for (SlotMetadata s : d.slots()) {
                if ("TEACHING".equals(s.slotType()) && s.teachingSequenceNo() != null) {
                    tCount++;
                    maxTeachingSeq = Math.max(maxTeachingSeq, s.teachingSequenceNo());
                    slotByDaySeq.put(d.dayId() + ":" + s.teachingSequenceNo(), s);
                }
            }
            String dName = d.dayOfWeek() >= 1 && d.dayOfWeek() <= 7 ? DAY_NAMES[d.dayOfWeek()] : "Day " + d.dayOfWeek();
            String dShort = d.dayOfWeek() >= 1 && d.dayOfWeek() <= 7 ? DAY_SHORT[d.dayOfWeek()] : "D" + d.dayOfWeek();
            workingDays.add(new ReportDay(d.dayId(), d.dayOfWeek(), dName, dShort, tCount));
        }

        // Build unified calendar rows WITH per-day timing maps and per-day breaks (never forcing Monday or Lunch onto Friday!)
        BuiltUnifiedRows builtRows = buildUnifiedRows(workingDayMetas, maxTeachingSeq);
        List<ReportRow> unifiedRows = builtRows.rows();
        Map<String, Map<UUID, SlotMetadata>> sepBreaksByRowKey = builtRows.sepBreaksByRowKey();
        List<BellScheduleDay> bellSchedule = buildBellSchedule(meta.days());

        // Natural academic sorting: V, VI, VII, VIII, IX, X (Roman, numeric, or custom) then G1, G2... G10
        List<ClassMetadata> sortedClasses = meta.classes().stream()
                .sorted(Comparator
                        .comparingInt((ClassMetadata c) -> ReportSanitizers.standardSortRank(c.standardName()))
                        .thenComparing(ClassMetadata::standardName, ReportSanitizers::naturalCompare)
                        .thenComparing(ClassMetadata::divisionLabel, ReportSanitizers::naturalCompare)
                        .thenComparing(ClassMetadata::displayName, ReportSanitizers::naturalCompare))
                .toList();

        // Natural numeric-aware teacher ordering: principal first (if flagged), then T1, T2, ..., T10, T11...
        List<TeacherMetadata> sortedTeachers = meta.teachers().stream()
                .sorted(Comparator
                        .comparing((TeacherMetadata t) -> !t.principalProfile())
                        .thenComparing(TeacherMetadata::teacherCode, ReportSanitizers::naturalCompare)
                        .thenComparing(TeacherMetadata::displayName, ReportSanitizers::naturalCompare))
                .toList();

        Map<UUID, ClassMetadata> classById = new HashMap<>();
        for (ClassMetadata c : sortedClasses) classById.put(c.classSectionId(), c);
        Map<UUID, TeacherMetadata> teacherById = new HashMap<>();
        for (TeacherMetadata t : sortedTeachers) teacherById.put(t.teacherId(), t);
        Map<UUID, SubjectMetadata> subjectById = new HashMap<>();
        for (SubjectMetadata s : meta.subjects()) subjectById.put(s.subjectId(), s);

        // Index lesson placements per (class, slot) and (teacher, slot)
        Map<String, SlotOccupancy> classOcc = new HashMap<>();
        Map<String, SlotOccupancy> teacherOcc = new HashMap<>();
        Map<UUID, Integer> reqByClass = new HashMap<>();
        Map<UUID, Integer> reqBySubject = new HashMap<>();
        Map<UUID, Integer> occBySubject = new HashMap<>();
        Map<UUID, Integer> lockedBySubject = new HashMap<>();
        Map<UUID, Integer> doubleBySubject = new HashMap<>();
        Map<UUID, Set<UUID>> classesBySubject = new HashMap<>();
        Map<UUID, Set<UUID>> teachersBySubject = new HashMap<>();

        int totalRequired = 0;
        for (AssignmentMetadata a : meta.assignments()) {
            totalRequired += a.requiredPeriods();
            reqByClass.merge(a.classSectionId(), a.requiredPeriods(), Integer::sum);
            reqBySubject.merge(a.subjectId(), a.requiredPeriods(), Integer::sum);
            classesBySubject.computeIfAbsent(a.subjectId(), k -> new HashSet<>()).add(a.classSectionId());
            teachersBySubject.computeIfAbsent(a.subjectId(), k -> new HashSet<>()).add(a.teacherId());
        }

        int totalOccupied = 0;
        int totalLockedPeriods = 0;
        int totalDoubleBlocks = 0;
        int hardCollisions = 0;

        for (ScheduledLesson lesson : source.lessons()) {
            totalOccupied += lesson.durationPeriods();
            if (lesson.locked()) totalLockedPeriods += lesson.durationPeriods();
            if (lesson.durationPeriods() == 2) {
                totalDoubleBlocks++;
                doubleBySubject.merge(lesson.subjectId(), 1, Integer::sum);
            }
            occBySubject.merge(lesson.subjectId(), lesson.durationPeriods(), Integer::sum);
            if (lesson.locked()) {
                lockedBySubject.merge(lesson.subjectId(), lesson.durationPeriods(), Integer::sum);
            }
            List<UUID> slots = lesson.occupiedSlotIds();
            for (int i = 0; i < slots.size(); i++) {
                UUID sid = slots.get(i);
                SlotOccupancy occ = new SlotOccupancy(lesson, i > 0);
                if (classOcc.putIfAbsent(lesson.classSectionId() + ":" + sid, occ) != null) {
                    hardCollisions++;
                }
                if (teacherOcc.putIfAbsent(lesson.teacherId() + ":" + sid, occ) != null) {
                    hardCollisions++;
                }
            }
        }

        // Build per-class schedules in natural academic order
        List<ClassScheduleTable> classTables = new ArrayList<>();
        int totalClassCapacity = 0;
        int totalUnusedClass = 0;
        for (ClassMetadata cm : sortedClasses) {
            Set<UUID> unavailSet = new HashSet<>(cm.unavailableSlotIds());
            Map<Integer, Integer> dailyOcc = new LinkedHashMap<>();
            for (ReportDay d : workingDays) dailyOcc.put(d.dayOfWeek(), 0);
            int occCount = 0;
            int unusedCount = 0;
            int unavailCount = 0;
            int lockedCount = 0;
            int doubleCount = 0;

            List<List<ReportCell>> rows = new ArrayList<>();
            for (ReportRow rr : unifiedRows) {
                List<ReportCell> cells = new ArrayList<>();
                for (ReportDay rd : workingDays) {
                    if (rr.separator()) {
                        SlotMetadata brk = sepBreaksByRowKey.getOrDefault(rr.rowKey(), Map.of()).get(rd.dayId());
                        if (brk != null) {
                            String bt = fmtTime(brk.startTime()) + "–" + fmtTime(brk.endTime());
                            cells.add(new ReportCell(CellState.BREAK, rd.dayId(), brk.slotId(), brk.label(), bt,
                                    brk.label(), bt, null, null, cm.displayName(), null, false, false, 0, false, null, bt));
                        } else {
                            cells.add(emptyCell(CellState.NON_EXISTENT, rd.dayId(), null, "No break", cm.displayName(), null));
                        }
                        continue;
                    }
                    SlotMetadata sm = slotByDaySeq.get(rd.dayId() + ":" + rr.teachingSequenceNo());
                    if (sm == null) {
                        cells.add(emptyCell(CellState.NON_EXISTENT, rd.dayId(), null, "—", cm.displayName(), null));
                        continue;
                    }
                    String slotTimeRange = fmtTime(sm.startTime()) + "–" + fmtTime(sm.endTime());
                    SlotOccupancy occ = classOcc.get(cm.classSectionId() + ":" + sm.slotId());
                    if (occ != null) {
                        ScheduledLesson l = occ.lesson();
                        SubjectMetadata sub = subjectById.get(l.subjectId());
                        TeacherMetadata tch = teacherById.get(l.teacherId());
                        String subName = sub != null ? sub.name() : "Subject";
                        String subCode = sub != null ? sub.code() : "SUB";
                        String tchName = tch != null ? tch.displayName() : "Teacher";
                        String tchCode = tch != null ? tch.teacherCode() : "T";
                        String color = ReportSanitizers.safeHexColor(sub != null ? sub.colorHex() : null, "#2563EB");
                        occCount++;
                        dailyOcc.merge(rd.dayOfWeek(), 1, Integer::sum);
                        if (l.locked()) lockedCount++;
                        if (l.durationPeriods() == 2 && !occ.secondPart()) doubleCount++;
                        String note = buildLessonNote(l.locked(), l.durationPeriods(), occ.secondPart());
                        cells.add(new ReportCell(CellState.OCCUPIED, rd.dayId(), sm.slotId(),
                                subName, tchName,
                                subCode, tchCode,
                                subCode, tchCode, cm.displayName(), color,
                                l.locked(), l.durationPeriods() == 2, l.durationPeriods(), occ.secondPart(), note, slotTimeRange));
                    } else if (unavailSet.contains(sm.slotId())) {
                        unavailCount++;
                        cells.add(emptyCell(CellState.UNAVAILABLE, rd.dayId(), sm.slotId(), "Unavailable", cm.displayName(), slotTimeRange));
                    } else {
                        unusedCount++;
                        cells.add(emptyCell(CellState.UNUSED_CLASS_PERIOD, rd.dayId(), sm.slotId(), "Unused", cm.displayName(), slotTimeRange));
                    }
                }
                rows.add(cells);
            }
            totalClassCapacity += cm.effectiveAvailablePeriods();
            totalUnusedClass += unusedCount;
            classTables.add(new ClassScheduleTable(
                    cm.classSectionId(), cm.standardId(), cm.standardName(), cm.divisionLabel(), cm.displayName(),
                    cm.effectiveAvailablePeriods(), reqByClass.getOrDefault(cm.classSectionId(), 0),
                    occCount, unusedCount, unavailCount, lockedCount, doubleCount, dailyOcc, rows
            ));
        }

        // Build per-teacher schedules
        List<TeacherScheduleTable> teacherTables = new ArrayList<>();
        int activeTeachers = 0;
        int totalFreeTeacher = 0;
        int totalUnavailTeacher = 0;
        boolean principalTeachingEnabled = false;
        int principalWeekly = 0;
        int principalMaxWeekly = 0;

        for (TeacherMetadata tm : sortedTeachers) {
            Set<UUID> blocked = new HashSet<>(tm.hardBlockedSlotIds());
            blocked.addAll(tm.adminFreeSlotIds());
            Map<Integer, Integer> dailyOcc = new LinkedHashMap<>();
            Map<Integer, Integer> dailyFree = new LinkedHashMap<>();
            Map<Integer, Integer> dailyUnavail = new LinkedHashMap<>();
            for (ReportDay d : workingDays) {
                dailyOcc.put(d.dayOfWeek(), 0);
                dailyFree.put(d.dayOfWeek(), 0);
                dailyUnavail.put(d.dayOfWeek(), 0);
            }
            int occCount = 0;
            int freeCount = 0;
            int unavailCount = 0;
            int availCount = 0;
            int lockedCount = 0;
            int doubleCount = 0;

            List<List<ReportCell>> rows = new ArrayList<>();
            for (ReportRow rr : unifiedRows) {
                List<ReportCell> cells = new ArrayList<>();
                for (ReportDay rd : workingDays) {
                    if (rr.separator()) {
                        SlotMetadata brk = sepBreaksByRowKey.getOrDefault(rr.rowKey(), Map.of()).get(rd.dayId());
                        if (brk != null) {
                            String bt = fmtTime(brk.startTime()) + "–" + fmtTime(brk.endTime());
                            cells.add(new ReportCell(CellState.BREAK, rd.dayId(), brk.slotId(), brk.label(), bt,
                                    brk.label(), bt, null, tm.teacherCode(), null, null, false, false, 0, false, null, bt));
                        } else {
                            cells.add(emptyCell(CellState.NON_EXISTENT, rd.dayId(), null, "No break", null, null));
                        }
                        continue;
                    }
                    SlotMetadata sm = slotByDaySeq.get(rd.dayId() + ":" + rr.teachingSequenceNo());
                    if (sm == null) {
                        cells.add(emptyCell(CellState.NON_EXISTENT, rd.dayId(), null, "—", null, null));
                        continue;
                    }
                    String slotTimeRange = fmtTime(sm.startTime()) + "–" + fmtTime(sm.endTime());
                    SlotOccupancy occ = teacherOcc.get(tm.teacherId() + ":" + sm.slotId());
                    if (occ != null) {
                        ScheduledLesson l = occ.lesson();
                        SubjectMetadata sub = subjectById.get(l.subjectId());
                        ClassMetadata cls = classById.get(l.classSectionId());
                        String subName = sub != null ? sub.name() : "Subject";
                        String subCode = sub != null ? sub.code() : "SUB";
                        String clsName = cls != null ? cls.displayName() : "Class";
                        String color = ReportSanitizers.safeHexColor(sub != null ? sub.colorHex() : null, "#2563EB");
                        occCount++;
                        availCount++;
                        dailyOcc.merge(rd.dayOfWeek(), 1, Integer::sum);
                        if (l.locked()) lockedCount++;
                        if (l.durationPeriods() == 2 && !occ.secondPart()) doubleCount++;
                        String note = buildLessonNote(l.locked(), l.durationPeriods(), occ.secondPart());
                        cells.add(new ReportCell(CellState.OCCUPIED, rd.dayId(), sm.slotId(),
                                clsName, subName,
                                clsName, subCode,
                                subCode, tm.teacherCode(), clsName, color,
                                l.locked(), l.durationPeriods() == 2, l.durationPeriods(), occ.secondPart(), note, slotTimeRange));
                    } else if (blocked.contains(sm.slotId())) {
                        unavailCount++;
                        dailyUnavail.merge(rd.dayOfWeek(), 1, Integer::sum);
                        cells.add(emptyCell(CellState.UNAVAILABLE, rd.dayId(), sm.slotId(), "Unavailable", null, slotTimeRange));
                    } else {
                        availCount++;
                        freeCount++;
                        dailyFree.merge(rd.dayOfWeek(), 1, Integer::sum);
                        cells.add(emptyCell(CellState.FREE, rd.dayId(), sm.slotId(), "Free", null, slotTimeRange));
                    }
                }
                rows.add(cells);
            }
            if (occCount > 0) activeTeachers++;
            totalFreeTeacher += freeCount;
            totalUnavailTeacher += unavailCount;
            if (tm.principalProfile()) {
                principalTeachingEnabled = tm.maxWeeklyPeriods() > 0 || occCount > 0;
                principalWeekly = occCount;
                principalMaxWeekly = tm.maxWeeklyPeriods();
            }
            teacherTables.add(new TeacherScheduleTable(
                    tm.teacherId(), tm.teacherCode(), tm.displayName(), tm.principalProfile(),
                    tm.maxDailyPeriods(), tm.maxWeeklyPeriods(), availCount,
                    occCount, freeCount, unavailCount, lockedCount, doubleCount,
                    dailyOcc, dailyFree, dailyUnavail, rows
            ));
        }

        // Subject allocation summary
        List<SubjectAllocationRow> subjectRows = meta.subjects().stream()
                .map(s -> new SubjectAllocationRow(
                        s.subjectId(), s.code(), s.name(), s.category(),
                        ReportSanitizers.safeHexColor(s.colorHex(), "#2563EB"),
                        classesBySubject.getOrDefault(s.subjectId(), Set.of()).size(),
                        teachersBySubject.getOrDefault(s.subjectId(), Set.of()).size(),
                        reqBySubject.getOrDefault(s.subjectId(), 0),
                        occBySubject.getOrDefault(s.subjectId(), 0),
                        lockedBySubject.getOrDefault(s.subjectId(), 0),
                        doubleBySubject.getOrDefault(s.subjectId(), 0)
                ))
                .sorted(Comparator.comparingInt(SubjectAllocationRow::scheduledPeriods).reversed()
                        .thenComparing(SubjectAllocationRow::code))
                .toList();

        List<QualityPenaltyRow> qRows = source.qualityBreakdown() == null ? List.of()
                : source.qualityBreakdown().stream()
                        .map(TimetableReportBuilder::toQualityRow)
                        .toList();

        List<SubjectLegendItem> subLegend = meta.subjects().stream()
                .sorted(Comparator.comparing(SubjectMetadata::code))
                .map(s -> new SubjectLegendItem(s.code(), s.name(), s.category(),
                        ReportSanitizers.safeHexColor(s.colorHex(), "#2563EB")))
                .toList();

        List<TeacherLegendItem> tchLegend = teacherTables.stream()
                .map(t -> new TeacherLegendItem(t.teacherCode(), t.displayName(), t.principalProfile(),
                        t.occupiedPeriods(), t.maxWeeklyPeriods()))
                .toList();

        ReportSummaryStats stats = new ReportSummaryStats(
                classTables.size(),
                teacherTables.size(),
                activeTeachers,
                meta.subjects().size(),
                meta.assignments().size(),
                totalClassCapacity,
                totalRequired,
                totalOccupied,
                totalUnusedClass,
                totalFreeTeacher,
                totalUnavailTeacher,
                totalLockedPeriods,
                totalDoubleBlocks,
                totalDoubleBlocks * 2,
                principalTeachingEnabled,
                principalWeekly,
                principalMaxWeekly,
                hardCollisions
        );

        return new TimetableReportModel(
                header, stats, workingDays, unifiedRows,
                classTables, teacherTables, subjectRows, qRows, subLegend, tchLegend, bellSchedule
        );
    }

    private record BuiltUnifiedRows(List<ReportRow> rows, Map<String, Map<UUID, SlotMetadata>> sepBreaksByRowKey) {}

    private static BuiltUnifiedRows buildUnifiedRows(List<DayMetadata> workingDays, int maxTeachingSeq) {
        List<ReportRow> rows = new ArrayList<>();
        Map<String, Map<UUID, SlotMetadata>> sepBreaks = new HashMap<>();

        // Pre-teaching separators (e.g., Assembly) indexed per day so days without assembly never show one!
        Map<Integer, Map<UUID, SlotMetadata>> preBySeq = new java.util.TreeMap<>();
        for (DayMetadata d : workingDays) {
            for (SlotMetadata s : d.slots()) {
                if ("TEACHING".equals(s.slotType())) break;
                preBySeq.computeIfAbsent(s.sequenceNo(), k -> new LinkedHashMap<>()).put(d.dayId(), s);
            }
        }
        for (var e : preBySeq.entrySet()) {
            String rowKey = "sep-pre-" + e.getKey();
            Map<UUID, SlotMetadata> byDay = e.getValue();
            sepBreaks.put(rowKey, byDay);
            Set<String> distinctTimes = new HashSet<>();
            Map<UUID, String> dayTimes = new LinkedHashMap<>();
            String label = "";
            for (var de : byDay.entrySet()) {
                SlotMetadata s = de.getValue();
                if (label.isEmpty()) label = s.label();
                String tr = fmtTime(s.startTime()) + "–" + fmtTime(s.endTime());
                distinctTimes.add(tr);
                dayTimes.put(de.getKey(), tr);
            }
            boolean varies = distinctTimes.size() > 1 || byDay.size() < workingDays.size();
            String displayRange = distinctTimes.size() == 1 ? distinctTimes.iterator().next() : "Varies by day";
            rows.add(new ReportRow(rowKey, true, e.getKey(), null, label, displayRange, varies, dayTimes));
        }

        // Teaching rows keyed strictly by teachingSequenceNo, tracking EXACT per-day times & per-day breaks!
        for (int tSeq = 1; tSeq <= maxTeachingSeq; tSeq++) {
            String label = "P" + tSeq;
            Set<String> distinctTimes = new HashSet<>();
            Map<UUID, String> dayTimes = new LinkedHashMap<>();
            Map<UUID, SlotMetadata> afterBreakByDay = new LinkedHashMap<>();
            for (DayMetadata d : workingDays) {
                List<SlotMetadata> slots = d.slots();
                for (int i = 0; i < slots.size(); i++) {
                    SlotMetadata s = slots.get(i);
                    if ("TEACHING".equals(s.slotType()) && s.teachingSequenceNo() != null && s.teachingSequenceNo() == tSeq) {
                        if (s.label() != null && !s.label().isBlank() && label.equals("P" + tSeq)) {
                            label = s.label();
                        }
                        String tr = fmtTime(s.startTime()) + "–" + fmtTime(s.endTime());
                        distinctTimes.add(tr);
                        dayTimes.put(d.dayId(), tr);
                        if (i + 1 < slots.size() && !"TEACHING".equals(slots.get(i + 1).slotType())) {
                            afterBreakByDay.put(d.dayId(), slots.get(i + 1));
                        }
                    }
                }
            }
            boolean varies = distinctTimes.size() > 1;
            String displayRange = distinctTimes.size() == 1
                    ? distinctTimes.iterator().next()
                    : (distinctTimes.isEmpty() ? "" : "Varies by day");
            rows.add(new ReportRow("seq-" + tSeq, false, tSeq, tSeq, label, displayRange, varies, dayTimes));

            if (!afterBreakByDay.isEmpty()) {
                String bKey = "sep-after-" + tSeq;
                sepBreaks.put(bKey, afterBreakByDay);
                Set<String> distinctBreakTimes = new HashSet<>();
                Map<UUID, String> breakDayTimes = new LinkedHashMap<>();
                String bLabel = "";
                for (var be : afterBreakByDay.entrySet()) {
                    SlotMetadata bs = be.getValue();
                    if (bLabel.isEmpty()) bLabel = bs.label();
                    String tr = fmtTime(bs.startTime()) + "–" + fmtTime(bs.endTime());
                    distinctBreakTimes.add(tr);
                    breakDayTimes.put(be.getKey(), tr);
                }
                boolean bVaries = distinctBreakTimes.size() > 1 || afterBreakByDay.size() < workingDays.size();
                String bRange = distinctBreakTimes.size() == 1 ? distinctBreakTimes.iterator().next() : "Varies by day";
                rows.add(new ReportRow(bKey, true, tSeq, null, bLabel, bRange, bVaries, breakDayTimes));
            }
        }
        return new BuiltUnifiedRows(rows, sepBreaks);
    }

    private static List<BellScheduleDay> buildBellSchedule(List<DayMetadata> allDays) {
        Map<Integer, DayMetadata> byDow = new HashMap<>();
        for (DayMetadata d : allDays) byDow.put(d.dayOfWeek(), d);
        List<BellScheduleDay> out = new ArrayList<>(7);
        for (int dow = 1; dow <= 7; dow++) {
            String dName = DAY_NAMES[dow];
            String dShort = DAY_SHORT[dow];
            DayMetadata dm = byDow.get(dow);
            if (dm == null || !dm.workingDay() || dm.slots().isEmpty()) {
                out.add(new BellScheduleDay(dow, dName, dShort, false, 0, "Closed", List.of()));
                continue;
            }
            List<SlotMetadata> sorted = dm.slots().stream()
                    .sorted(Comparator.comparingInt(SlotMetadata::sequenceNo))
                    .toList();
            List<BellScheduleSlot> bSlots = new ArrayList<>(sorted.size());
            int tCount = 0;
            for (SlotMetadata s : sorted) {
                if ("TEACHING".equals(s.slotType())) tCount++;
                String st = fmtTime(s.startTime());
                String en = fmtTime(s.endTime());
                bSlots.add(new BellScheduleSlot(
                        s.sequenceNo(), s.teachingSequenceNo(), s.slotType(), s.label(), st, en, durationMin(st, en)));
            }
            String first = fmtTime(sorted.get(0).startTime());
            String last = fmtTime(sorted.get(sorted.size() - 1).endTime());
            out.add(new BellScheduleDay(dow, dName, dShort, true, tCount, first + "–" + last, bSlots));
        }
        return out;
    }

    private static String fmtTime(String raw) {
        if (raw == null || raw.isBlank()) return "";
        String t = raw.trim();
        return t.length() >= 5 ? t.substring(0, 5) : t;
    }

    private static int durationMin(String start, String end) {
        try {
            String[] s = start.split(":");
            String[] e = end.split(":");
            return (Integer.parseInt(e[0]) * 60 + Integer.parseInt(e[1]))
                    - (Integer.parseInt(s[0]) * 60 + Integer.parseInt(s[1]));
        } catch (RuntimeException ex) {
            return 0;
        }
    }

    private static ReportCell emptyCell(CellState state, UUID dayId, UUID slotId, String label, String classLabel, String timeRange) {
        return new ReportCell(state, dayId, slotId, label, "", label, "", null, null, classLabel, null, false, false, 0, false, null, timeRange);
    }

    private static String buildLessonNote(boolean locked, int duration, boolean secondPart) {
        List<String> parts = new ArrayList<>();
        if (locked) parts.add("Locked");
        if (duration == 2) parts.add(secondPart ? "2P (cont.)" : "Double (2P)");
        return parts.isEmpty() ? null : String.join(" · ", parts);
    }

    private static QualityPenaltyRow toQualityRow(SoftPenaltyItem item) {
        if (item.constraintId() == null) {
            return new QualityPenaltyRow("Soft rule", "Scheduling preference",
                    (int) Math.min(Integer.MAX_VALUE, item.rawPenalty()), item.weight(), item.weightedPenalty());
        }
        String label = item.constraintId().label();
        String explanation = switch (item.constraintId()) {
            case CON_S01 -> "Difference between each teacher's busiest and lightest working day";
            case CON_S02 -> "Idle teaching periods strictly between a teacher's first and last class of the day";
            case CON_S03 -> "Extra blocks of the same subject placed on the same day for a class";
            case CON_S04 -> "Subject periods placed outside their preferred morning/slot windows";
            case CON_S05 -> "Subject periods placed inside discouraged or late slot windows";
            case CON_S06 -> "Missed teacher preferred periods and deviation from target weekly load";
            case CON_S07 -> "Uneven distribution of teacher free periods across working days";
            case CON_S09 -> "Unrequested back-to-back single periods of the same subject in one class";
        };
        return new QualityPenaltyRow(label, explanation,
                (int) Math.min(Integer.MAX_VALUE, item.rawPenalty()), item.weight(), item.weightedPenalty());
    }

    private record SlotOccupancy(ScheduledLesson lesson, boolean secondPart) {
    }
}
