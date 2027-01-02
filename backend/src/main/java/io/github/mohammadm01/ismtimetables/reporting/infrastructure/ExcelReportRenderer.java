package io.github.mohammadm01.ismtimetables.reporting.infrastructure;

import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.BellScheduleDay;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.BellScheduleSlot;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.CellState;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.ClassScheduleTable;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.ColorMode;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.ExportScope;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.QualityPenaltyRow;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.ReportCell;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.ReportDay;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.ReportRow;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.SubjectAllocationRow;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.SubjectLegendItem;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.TeacherLegendItem;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.TeacherScheduleTable;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.TimetableReportModel;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportSanitizers;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.apache.poi.common.usermodel.HyperlinkType;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Footer;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.Hyperlink;
import org.apache.poi.ss.usermodel.PageMargin;
import org.apache.poi.ss.usermodel.PrintSetup;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.apache.poi.xssf.usermodel.XSSFFont;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;

/**
 * Production Apache POI XLSX generator supporting all 7 Phase F7 workbook modes,
 * including the flagship 11-section Complete School Workbook with internal worksheet
 * hyperlinks, frozen headers, print areas, repeating headings, landscape scaling,
 * page numbering, reusable styles, safe 31-char sheet names, and CWE-1236 defense.
 */
@Component
public class ExcelReportRenderer {

    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
            .withZone(ZoneId.of("Asia/Kolkata"));
    private static final String FONT_NAME = "Calibri";

    public byte[] render(
            TimetableReportModel model,
            ExportScope scope,
            ColorMode colorMode,
            Set<UUID> selectedIds,
            boolean includeAllWhenEmpty
    ) throws IOException {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream(65_536)) {
            ensureDefaultWorkbookStyleAndMetadata(wb, model);
            StylePalette styles = new StylePalette(wb, colorMode);
            Set<String> usedNames = ReportSanitizers.newSheetNameRegistry();

            List<ClassScheduleTable> targetClasses = filterClasses(model.classes(), scope, selectedIds, includeAllWhenEmpty);
            List<TeacherScheduleTable> targetTeachers = filterTeachers(model.teachers(), scope, selectedIds, includeAllWhenEmpty);

            switch (scope) {
                case CLASS_SINGLE -> {
                    for (ClassScheduleTable c : targetClasses) {
                        writeClassSheet(wb, styles, usedNames, model, c);
                    }
                }
                case STANDARD, ALL_CLASSES -> {
                    for (ClassScheduleTable c : targetClasses) {
                        writeClassSheet(wb, styles, usedNames, model, c);
                    }
                }
                case CONSOLIDATED_CLASSES -> writeConsolidatedClassesSheet(wb, styles, usedNames, model, model.classes());
                case TEACHER_SINGLE, TEACHERS_MULTIPLE, ALL_TEACHERS -> {
                    for (TeacherScheduleTable t : targetTeachers) {
                        writeTeacherSheet(wb, styles, usedNames, model, t);
                    }
                }
                case CONSOLIDATED_TEACHERS -> writeConsolidatedTeachersSheet(wb, styles, usedNames, model, model.teachers());
                case WORKLOAD_REPORT -> {
                    writeTeacherWorkloadSheet(wb, styles, usedNames, model);
                    writeClassCoverageSheet(wb, styles, usedNames, model);
                    writeSubjectAllocationSheet(wb, styles, usedNames, model);
                    writeTeacherFreePeriodSheet(wb, styles, usedNames, model);
                }
                case COMPLETE_PACKAGE -> writeCompleteSchoolWorkbook(wb, styles, usedNames, model);
            }

            wb.write(out);
            return injectDefaultNormalCellStyle(out.toByteArray());
        }
    }

    private void writeCompleteSchoolWorkbook(
            XSSFWorkbook wb,
            StylePalette styles,
            Set<String> usedNames,
            TimetableReportModel model
    ) {
        // Reserve cover + index first so they appear as tabs 1 and 2
        String coverName = ReportSanitizers.uniqueSheetName("Cover & Summary", usedNames);
        String indexName = ReportSanitizers.uniqueSheetName("Index", usedNames);
        Sheet cover = wb.createSheet(coverName);
        Sheet index = wb.createSheet(indexName);

        List<IndexEntry> entries = new ArrayList<>();
        String masterClassName = writeConsolidatedClassesSheet(wb, styles, usedNames, model, model.classes());
        entries.add(new IndexEntry("Master Schedules", "Consolidated Class Timetable", masterClassName, model.classes().size() + " classes"));
        String masterTeacherName = writeConsolidatedTeachersSheet(wb, styles, usedNames, model, model.teachers());
        entries.add(new IndexEntry("Master Schedules", "Consolidated Teacher Timetable", masterTeacherName, model.teachers().size() + " teachers"));

        for (ClassScheduleTable c : model.classes()) {
            String sn = writeClassSheet(wb, styles, usedNames, model, c);
            entries.add(new IndexEntry("Class Timetables", c.displayName(), sn, c.occupiedPeriods() + " periods"));
        }
        for (TeacherScheduleTable t : model.teachers()) {
            String sn = writeTeacherSheet(wb, styles, usedNames, model, t);
            entries.add(new IndexEntry("Teacher Timetables", t.displayName() + (t.principalProfile() ? " (Principal)" : ""), sn,
                    t.occupiedPeriods() + "/" + t.maxWeeklyPeriods() + " periods"));
        }

        String wlName = writeTeacherWorkloadSheet(wb, styles, usedNames, model);
        entries.add(new IndexEntry("Analytical Reports", "Teacher Workload Report", wlName, model.teachers().size() + " teachers"));
        String covName = writeClassCoverageSheet(wb, styles, usedNames, model);
        entries.add(new IndexEntry("Analytical Reports", "Class Coverage Report", covName, model.classes().size() + " classes"));
        String subName = writeSubjectAllocationSheet(wb, styles, usedNames, model);
        entries.add(new IndexEntry("Analytical Reports", "Subject Allocation Report", subName, model.subjectAllocations().size() + " subjects"));
        String freeName = writeTeacherFreePeriodSheet(wb, styles, usedNames, model);
        entries.add(new IndexEntry("Analytical Reports", "Teacher Free-Period Report", freeName, model.stats().totalTeacherFreePeriods() + " free slots"));
        String legName = writeLegendSheet(wb, styles, usedNames, model);
        entries.add(new IndexEntry("Reference", "Subject & Teacher Code Legend", legName, model.subjectLegend().size() + " subjects, " + model.teacherLegend().size() + " teachers"));
        if (!model.bellSchedule().isEmpty()) {
            String bellName = writeBellScheduleSheet(wb, styles, usedNames, model);
            entries.add(new IndexEntry("Reference", "Weekly Bell Schedule", bellName, model.workingDays().size() + " working day(s)"));
        }

        populateCoverSheet(cover, styles, model, entries.size() + 2);
        populateIndexSheet(wb, index, styles, model, entries);
    }

    private void populateCoverSheet(Sheet s, StylePalette st, TimetableReportModel m, int sheetCount) {
        s.setDisplayGridlines(false);
        s.setColumnWidth(0, 34 * 256);
        s.setColumnWidth(1, 36 * 256);
        s.setColumnWidth(2, 26 * 256);
        s.setColumnWidth(3, 26 * 256);

        int r = 0;
        r = writeMergedBanner(s, st, r, 0, 3, ReportSanitizers.safeExcelText(m.header().schoolName()), st.titleBanner, 32);
        String subTitle = "Academic Year " + m.header().academicYearLabel()
                + (m.header().schoolAddress() != null && !m.header().schoolAddress().isBlank() ? "  ·  " + m.header().schoolAddress() : "");
        r = writeMergedBanner(s, st, r, 0, 3, ReportSanitizers.safeExcelText(subTitle), st.subBanner, 22);
        r++;

        String verLabel = (m.header().versionNumber() != null ? "v" + m.header().versionNumber() + " · " : "") + m.header().timetableName();
        Row statusRow = s.createRow(r++);
        statusRow.setHeightInPoints(24);
        writeCell(statusRow, 0, "Report Status", st.tableHeader);
        writeCell(statusRow, 1, ReportSanitizers.safeExcelText(m.header().status() + (m.header().stale() ? " (STALE CONFIG)" : "")),
                "PUBLISHED".equals(m.header().status()) ? st.statusPublished : st.statusWarn);
        writeCell(statusRow, 2, "Version", st.tableHeader);
        writeCell(statusRow, 3, ReportSanitizers.safeExcelText(verLabel), st.cellLeft);

        r++;
        String[][] metaRows = {
                {"Rule Profile", m.header().ruleProfileName() + " (v" + m.header().ruleProfileVersion() + ")",
                        "Exported At (IST)", TS_FMT.format(m.header().exportedAt())},
                {"Config Revision", "Snapshot r" + m.header().snapshotConfigRevision() + " / Current r" + m.header().currentConfigRevision(),
                        "Calendar Revision", "r" + m.header().snapshotCalendarRevision()},
                {"Quality Penalty", m.header().qualityScore() != null ? String.valueOf(m.header().qualityScore()) : "—",
                        "Hard Violations", String.valueOf(m.stats().hardViolationCount())},
                {"Created By", m.header().createdByName() != null ? m.header().createdByName() : "—",
                        "Published By", m.header().publishedByName() != null ? m.header().publishedByName() : "—"},
                {"Workbook Sheets", String.valueOf(sheetCount),
                        "Principal Load", m.stats().principalTeachingEnabled()
                                ? m.stats().principalWeeklyPeriods() + " / " + m.stats().principalMaxWeeklyPeriods() + " periods"
                                : "Teaching disabled"},
        };
        for (String[] pair : metaRows) {
            Row row = s.createRow(r++);
            row.setHeightInPoints(20);
            writeCell(row, 0, pair[0], st.metricLabel);
            writeCell(row, 1, ReportSanitizers.safeExcelText(pair[1]), st.cellLeft);
            writeCell(row, 2, pair[2], st.metricLabel);
            writeCell(row, 3, ReportSanitizers.safeExcelText(pair[3]), st.cellLeft);
        }

        r++;
        r = writeMergedBanner(s, st, r, 0, 3, "School Scheduling Summary", st.sectionHeader, 22);
        Object[][] kpis = {
                {"Classes", m.stats().classCount(), "Teachers (Active)", m.stats().activeTeachingTeacherCount() + " / " + m.stats().teacherCount()},
                {"Subjects", m.stats().subjectCount(), "Teaching Assignments", m.stats().assignmentCount()},
                {"Required Weekly Periods", m.stats().totalRequiredPeriods(), "Occupied Teaching Periods", m.stats().totalOccupiedPeriods()},
                {"Total Class Capacity", m.stats().totalClassCapacity(), "Unused Class Periods", m.stats().totalUnusedClassPeriods()},
                {"Teacher Free Periods", m.stats().totalTeacherFreePeriods(), "Teacher Unavailable Periods", m.stats().totalTeacherUnavailablePeriods()},
                {"Locked Teaching Periods", m.stats().totalLockedPeriods(), "Double Blocks (Periods)", m.stats().totalDoubleBlocks() + " (" + m.stats().totalDoublePeriods() + "P)"},
        };
        for (Object[] k : kpis) {
            Row row = s.createRow(r++);
            row.setHeightInPoints(20);
            writeCell(row, 0, String.valueOf(k[0]), st.metricLabel);
            writeAny(row, 1, k[1], st.cellCenterBold);
            writeCell(row, 2, String.valueOf(k[2]), st.metricLabel);
            writeAny(row, 3, k[3], st.cellCenterBold);
        }

        if (!m.qualityBreakdown().isEmpty()) {
            r++;
            r = writeMergedBanner(s, st, r, 0, 3, "Timetable Quality Breakdown (lower penalty is better)", st.sectionHeader, 20);
            Row h = s.createRow(r++);
            writeCell(h, 0, "Scheduling Rule", st.tableHeader);
            writeCell(h, 1, "Penalty Units", st.tableHeader);
            writeCell(h, 2, "Weight", st.tableHeader);
            writeCell(h, 3, "Weighted Penalty", st.tableHeader);
            long totalPen = 0;
            for (QualityPenaltyRow q : m.qualityBreakdown()) {
                Row qr = s.createRow(r++);
                writeCell(qr, 0, ReportSanitizers.safeExcelText(q.constraintCode()), st.cellLeft);
                writeNum(qr, 1, q.violations(), st.cellCenter);
                writeNum(qr, 2, q.weight(), st.cellCenter);
                writeNum(qr, 3, q.penalty(), st.cellCenterBold);
                totalPen += q.penalty();
            }
            Row tot = s.createRow(r++);
            writeCell(tot, 0, "Total Quality Penalty", st.metricLabel);
            writeCell(tot, 1, "—", st.cellCenter);
            writeCell(tot, 2, "—", st.cellCenter);
            writeNum(tot, 3, totalPen, st.cellCenterBold);
        }

        r += 2;
        Row sig = s.createRow(r);
        sig.setHeightInPoints(22);
        writeCell(sig, 0, "Principal Signature: ______________________", st.cellLeft);
        writeCell(sig, 2, "Date: __________________", st.cellLeft);
        configurePrint(s, true, 1, 0, 0, 0, r + 1, 3, "iSM Timetables · Cover");
    }

    private void populateIndexSheet(
            XSSFWorkbook wb,
            Sheet s,
            StylePalette st,
            TimetableReportModel m,
            List<IndexEntry> entries
    ) {
        s.setColumnWidth(0, 22 * 256);
        s.setColumnWidth(1, 38 * 256);
        s.setColumnWidth(2, 26 * 256);
        s.setColumnWidth(3, 22 * 256);

        int r = 0;
        r = writeMergedBanner(s, st, r, 0, 3,
                ReportSanitizers.safeExcelText(m.header().schoolName() + " — Workbook Index"), st.titleBanner, 28);
        Row hdr = s.createRow(r++);
        hdr.setHeightInPoints(22);
        writeCell(hdr, 0, "Section", st.tableHeader);
        writeCell(hdr, 1, "Worksheet Description", st.tableHeader);
        writeCell(hdr, 2, "Go To Sheet (Click)", st.tableHeader);
        writeCell(hdr, 3, "Details", st.tableHeader);

        for (IndexEntry e : entries) {
            Row row = s.createRow(r++);
            row.setHeightInPoints(19);
            writeCell(row, 0, ReportSanitizers.safeExcelText(e.section()), st.cellLeft);
            writeCell(row, 1, ReportSanitizers.safeExcelText(e.title()), st.cellLeft);
            Cell linkCell = row.createCell(2);
            linkCell.setCellValue(ReportSanitizers.safeExcelText(e.sheetName()));
            linkCell.setCellStyle(st.linkStyle);
            Hyperlink link = wb.getCreationHelper().createHyperlink(HyperlinkType.DOCUMENT);
            String quoted = e.sheetName().replace("'", "''");
            link.setAddress("'" + quoted + "'!A1");
            linkCell.setHyperlink(link);
            writeCell(row, 3, ReportSanitizers.safeExcelText(e.note()), st.cellCenter);
        }
        s.createFreezePane(0, 2);
        configurePrint(s, true, 1, 0, 0, 0, r, 3, "iSM Timetables · Index");
    }

    private String writeClassSheet(
            XSSFWorkbook wb,
            StylePalette st,
            Set<String> usedNames,
            TimetableReportModel m,
            ClassScheduleTable c
    ) {
        String sheetName = ReportSanitizers.uniqueSheetName(c.displayName(), usedNames);
        Sheet s = wb.createSheet(sheetName);
        int colCount = 1 + m.workingDays().size();
        s.setColumnWidth(0, 16 * 256);
        for (int i = 1; i < colCount; i++) s.setColumnWidth(i, 21 * 256);

        int r = 0;
        r = writeMergedBanner(s, st, r, 0, colCount - 1,
                ReportSanitizers.safeExcelText(m.header().schoolName() + " — Class " + c.displayName()), st.titleBanner, 26);
        String sub = "AY " + m.header().academicYearLabel() + "  ·  " + m.header().status()
                + (m.header().versionNumber() != null ? " v" + m.header().versionNumber() : "")
                + "  ·  Periods: " + c.occupiedPeriods() + "/" + c.requiredPeriods()
                + " (Cap " + c.weeklyCapacity() + ", Unused " + c.unusedPeriods() + ", Locked " + c.lockedPeriods() + ", Doubles " + c.doubleBlocks() + ")";
        r = writeMergedBanner(s, st, r, 0, colCount - 1, ReportSanitizers.safeExcelText(sub), st.subBanner, 18);

        Row hdr = s.createRow(r++);
        hdr.setHeightInPoints(30);
        writeCell(hdr, 0, "Period / Time", st.tableHeader);
        for (int i = 0; i < m.workingDays().size(); i++) {
            ReportDay d = m.workingDays().get(i);
            String win = dayWindow(m, d.dayOfWeek());
            String dHdr = d.dayName() + " (" + c.dailyOccupied().getOrDefault(d.dayOfWeek(), 0) + "P)"
                    + (win.isEmpty() ? "" : "\n" + win);
            writeCell(hdr, i + 1, dHdr, st.tableHeader);
        }

        for (int ri = 0; ri < m.unifiedRows().size(); ri++) {
            ReportRow rr = m.unifiedRows().get(ri);
            List<ReportCell> cells = c.rows().get(ri);
            Row row = s.createRow(r++);
            if (rr.separator()) {
                row.setHeightInPoints(24);
                boolean allSameBreak = cells.stream().allMatch(rc ->
                        rc.state() == CellState.BREAK
                                && rc.primaryText().equals(cells.get(0).primaryText())
                                && java.util.Objects.equals(rc.timeRange(), cells.get(0).timeRange()));
                writeCell(row, 0, rr.label(), st.breakStyle);
                if (allSameBreak) {
                    Cell firstBreak = row.createCell(1);
                    firstBreak.setCellValue(ReportSanitizers.safeExcelText(rr.label() + " · " + rr.timeRange()));
                    firstBreak.setCellStyle(st.breakStyle);
                    for (int ci = 2; ci < colCount; ci++) {
                        row.createCell(ci).setCellStyle(st.breakStyle);
                    }
                    if (colCount > 2) {
                        s.addMergedRegion(new CellRangeAddress(row.getRowNum(), row.getRowNum(), 1, colCount - 1));
                    }
                } else {
                    for (int ci = 0; ci < cells.size(); ci++) {
                        ReportCell rc = cells.get(ci);
                        Cell cell = row.createCell(ci + 1);
                        if (rc.state() == CellState.BREAK) {
                            cell.setCellValue(ReportSanitizers.safeExcelText(rc.primaryText() + "\n" + rc.secondaryText()));
                            cell.setCellStyle(st.breakStyle);
                        } else {
                            cell.setCellValue("No break");
                            cell.setCellStyle(st.nonExistentStyle);
                        }
                    }
                }
                continue;
            }
            boolean varies = rr.variesByDay();
            int maxLines = varies ? 4 : 3;
            String pTime = varies ? "By day" : rr.timeRange();
            writeCell(row, 0, ReportSanitizers.safeExcelText(rr.label() + "\n" + pTime), st.periodLabel);
            for (int ci = 0; ci < cells.size(); ci++) {
                ReportCell rc = cells.get(ci);
                Cell cell = row.createCell(ci + 1);
                if (rc.state() == CellState.OCCUPIED) {
                    String prefix = (varies && rc.timeRange() != null && !rc.timeRange().isEmpty())
                            ? rc.timeRange() + "\n" : "";
                    String text = prefix + rc.primaryText() + "\n" + rc.secondaryText()
                            + (rc.note() != null ? "\n[" + rc.note() + "]" : "");
                    maxLines = Math.max(maxLines, wrappedLineCount(rc.secondaryText(), 19) + (varies ? 3 : 2));
                    cell.setCellValue(ReportSanitizers.safeExcelText(text));
                    cell.setCellStyle(st.subjectStyle(rc.colorHex(), rc.locked()));
                } else if (rc.state() == CellState.UNAVAILABLE) {
                    cell.setCellValue(varies && rc.timeRange() != null ? rc.timeRange() + "\nUnavailable" : "Unavailable");
                    cell.setCellStyle(st.unavailableStyle);
                } else if (rc.state() == CellState.UNUSED_CLASS_PERIOD) {
                    cell.setCellValue(varies && rc.timeRange() != null ? rc.timeRange() + "\nUnused" : "Unused");
                    cell.setCellStyle(st.freeStyle);
                } else {
                    cell.setCellValue("—");
                    cell.setCellStyle(st.nonExistentStyle);
                }
            }
            row.setHeightInPoints(Math.max(varies ? 48f : 38f, maxLines * 12.5f + 6f));
        }

        s.createFreezePane(1, 3);
        configurePrint(s, true, 1, 1, 0, 2, r, colCount - 1, c.displayName());
        return sheetName;
    }

    private String writeTeacherSheet(
            XSSFWorkbook wb,
            StylePalette st,
            Set<String> usedNames,
            TimetableReportModel m,
            TeacherScheduleTable t
    ) {
        String pref = t.teacherCode() + " - " + t.displayName();
        String sheetName = ReportSanitizers.uniqueSheetName(pref, usedNames);
        Sheet s = wb.createSheet(sheetName);
        int colCount = 1 + m.workingDays().size();
        s.setColumnWidth(0, 16 * 256);
        for (int i = 1; i < colCount; i++) s.setColumnWidth(i, 21 * 256);

        int r = 0;
        String heading = m.header().schoolName() + " — " + t.displayName() + " (" + t.teacherCode() + ")"
                + (t.principalProfile() ? " [Principal]" : "");
        r = writeMergedBanner(s, st, r, 0, colCount - 1, ReportSanitizers.safeExcelText(heading), st.titleBanner, 26);
        String sub = "AY " + m.header().academicYearLabel() + "  ·  " + m.header().status()
                + "  ·  Weekly: " + t.occupiedPeriods() + " / " + t.maxWeeklyPeriods()
                + "  ·  Free: " + t.freePeriods() + "  ·  Unavailable: " + t.unavailablePeriods()
                + "  ·  Max/day: " + t.maxDailyPeriods();
        r = writeMergedBanner(s, st, r, 0, colCount - 1, ReportSanitizers.safeExcelText(sub), st.subBanner, 18);

        Row hdr = s.createRow(r++);
        hdr.setHeightInPoints(30);
        writeCell(hdr, 0, "Period / Time", st.tableHeader);
        for (int i = 0; i < m.workingDays().size(); i++) {
            ReportDay d = m.workingDays().get(i);
            String win = dayWindow(m, d.dayOfWeek());
            writeCell(hdr, i + 1, d.dayName() + (win.isEmpty() ? "" : "\n" + win), st.tableHeader);
        }

        for (int ri = 0; ri < m.unifiedRows().size(); ri++) {
            ReportRow rr = m.unifiedRows().get(ri);
            List<ReportCell> cells = t.rows().get(ri);
            Row row = s.createRow(r++);
            if (rr.separator()) {
                row.setHeightInPoints(24);
                boolean allSameBreak = cells.stream().allMatch(rc ->
                        rc.state() == CellState.BREAK
                                && rc.primaryText().equals(cells.get(0).primaryText())
                                && java.util.Objects.equals(rc.timeRange(), cells.get(0).timeRange()));
                writeCell(row, 0, rr.label(), st.breakStyle);
                if (allSameBreak) {
                    Cell firstBreak = row.createCell(1);
                    firstBreak.setCellValue(ReportSanitizers.safeExcelText(rr.label() + " · " + rr.timeRange()));
                    firstBreak.setCellStyle(st.breakStyle);
                    for (int ci = 2; ci < colCount; ci++) row.createCell(ci).setCellStyle(st.breakStyle);
                    if (colCount > 2) {
                        s.addMergedRegion(new CellRangeAddress(row.getRowNum(), row.getRowNum(), 1, colCount - 1));
                    }
                } else {
                    for (int ci = 0; ci < cells.size(); ci++) {
                        ReportCell rc = cells.get(ci);
                        Cell cell = row.createCell(ci + 1);
                        if (rc.state() == CellState.BREAK) {
                            cell.setCellValue(ReportSanitizers.safeExcelText(rc.primaryText() + "\n" + rc.secondaryText()));
                            cell.setCellStyle(st.breakStyle);
                        } else {
                            cell.setCellValue("No break");
                            cell.setCellStyle(st.nonExistentStyle);
                        }
                    }
                }
                continue;
            }
            boolean varies = rr.variesByDay();
            int maxLines = varies ? 4 : 3;
            String pTime = varies ? "By day" : rr.timeRange();
            writeCell(row, 0, ReportSanitizers.safeExcelText(rr.label() + "\n" + pTime), st.periodLabel);
            for (int ci = 0; ci < cells.size(); ci++) {
                ReportCell rc = cells.get(ci);
                Cell cell = row.createCell(ci + 1);
                if (rc.state() == CellState.OCCUPIED) {
                    String prefix = (varies && rc.timeRange() != null && !rc.timeRange().isEmpty())
                            ? rc.timeRange() + "\n" : "";
                    String text = prefix + rc.primaryText() + "\n" + rc.secondaryText()
                            + (rc.note() != null ? "\n[" + rc.note() + "]" : "");
                    maxLines = Math.max(maxLines, wrappedLineCount(rc.secondaryText(), 19) + (varies ? 3 : 2));
                    cell.setCellValue(ReportSanitizers.safeExcelText(text));
                    cell.setCellStyle(st.subjectStyle(rc.colorHex(), rc.locked()));
                } else if (rc.state() == CellState.UNAVAILABLE) {
                    cell.setCellValue(varies && rc.timeRange() != null ? rc.timeRange() + "\nUnavailable" : "Unavailable");
                    cell.setCellStyle(st.unavailableStyle);
                } else if (rc.state() == CellState.FREE) {
                    cell.setCellValue(varies && rc.timeRange() != null ? rc.timeRange() + "\nFree" : "Free");
                    cell.setCellStyle(st.freeStyle);
                } else {
                    cell.setCellValue("—");
                    cell.setCellStyle(st.nonExistentStyle);
                }
            }
            row.setHeightInPoints(Math.max(varies ? 48f : 38f, maxLines * 12.5f + 6f));
        }

        // Daily workload footer row
        Row totalRow = s.createRow(r++);
        totalRow.setHeightInPoints(22);
        writeCell(totalRow, 0, "Daily Teaching", st.metricLabel);
        for (int i = 0; i < m.workingDays().size(); i++) {
            ReportDay d = m.workingDays().get(i);
            writeCell(totalRow, i + 1,
                    t.dailyOccupied().getOrDefault(d.dayOfWeek(), 0) + " taught / "
                            + t.dailyFree().getOrDefault(d.dayOfWeek(), 0) + " free",
                    st.cellCenterBold);
        }

        s.createFreezePane(1, 3);
        configurePrint(s, true, 1, 1, 0, 2, r, colCount - 1, t.displayName());
        return sheetName;
    }

    private String writeConsolidatedClassesSheet(
            XSSFWorkbook wb,
            StylePalette st,
            Set<String> usedNames,
            TimetableReportModel m,
            List<ClassScheduleTable> classes
    ) {
        String sheetName = ReportSanitizers.uniqueSheetName("All Classes", usedNames);
        Sheet s = wb.createSheet(sheetName);
        List<MasterCol> cols = buildMasterColumns(m);
        int totalCols = 1 + cols.size() + 1;
        int maxClassLabel = classes.stream().mapToInt(c -> c.displayName().length()).max().orElse(12);
        s.setColumnWidth(0, Math.min(26, Math.max(14, maxClassLabel + 3)) * 256);
        int[] colMaxLen = new int[cols.size()];
        for (int k = 0; k < cols.size(); k++) colMaxLen[k] = 14;
        for (ClassScheduleTable c : classes) {
            for (int k = 0; k < cols.size(); k++) {
                MasterCol mc = cols.get(k);
                ReportCell rc = c.rows().get(mc.rowIdx()).get(mc.dayIdx());
                if (rc.state() == CellState.OCCUPIED) {
                    int len = Math.max(rc.primaryText().length(), rc.secondaryText().length());
                    // Aim for 2 wrapped lines on long names without making columns impossibly wide
                    int desired = len > 18 ? Math.min(24, (int) Math.ceil(len / 2.0) + 4) : Math.max(14, len + 2);
                    colMaxLen[k] = Math.max(colMaxLen[k], desired);
                }
            }
        }
        for (int i = 0; i < cols.size(); i++) s.setColumnWidth(i + 1, colMaxLen[i] * 256);
        s.setColumnWidth(totalCols - 1, 10 * 256);

        int r = 0;
        r = writeMergedBanner(s, st, r, 0, totalCols - 1,
                ReportSanitizers.safeExcelText(m.header().schoolName() + " — Consolidated Class Timetable"), st.titleBanner, 26);
        r = writeMergedBanner(s, st, r, 0, totalCols - 1,
                ReportSanitizers.safeExcelText("AY " + m.header().academicYearLabel() + " · " + m.header().status()
                        + " · " + classes.size() + " classes · " + m.stats().totalOccupiedPeriods() + " occupied periods"),
                st.subBanner, 18);

        Row dayHdr = s.createRow(r++);
        Row perHdr = s.createRow(r++);
        dayHdr.setHeightInPoints(20);
        perHdr.setHeightInPoints(18);
        writeCell(dayHdr, 0, "Class", st.tableHeader);
        writeCell(perHdr, 0, "Section", st.tableHeader);
        s.addMergedRegion(new CellRangeAddress(dayHdr.getRowNum(), perHdr.getRowNum(), 0, 0));

        int ci = 1;
        for (ReportDay d : m.workingDays()) {
            int start = ci;
            for (MasterCol mc : cols) {
                if (mc.day().dayId().equals(d.dayId())) {
                    writeCell(perHdr, ci, mc.row().label(), st.subHeader);
                    writeCell(dayHdr, ci, d.dayName(), st.tableHeader);
                    ci++;
                }
            }
            if (ci - 1 > start) {
                s.addMergedRegion(new CellRangeAddress(dayHdr.getRowNum(), dayHdr.getRowNum(), start, ci - 1));
            }
        }
        writeCell(dayHdr, totalCols - 1, "Total", st.tableHeader);
        writeCell(perHdr, totalCols - 1, "Periods", st.subHeader);

        for (ClassScheduleTable c : classes) {
            Row row = s.createRow(r++);
            int maxLines = 2;
            writeCell(row, 0, ReportSanitizers.safeExcelText(c.displayName()), st.metricLabel);
            for (int k = 0; k < cols.size(); k++) {
                MasterCol mc = cols.get(k);
                ReportCell rc = c.rows().get(mc.rowIdx()).get(mc.dayIdx());
                Cell cell = row.createCell(k + 1);
                if (rc.state() == CellState.OCCUPIED) {
                    int cw = Math.max(10, colMaxLen[k] - 2);
                    int lines = wrappedLineCount(rc.primaryText(), cw) + wrappedLineCount(rc.secondaryText(), cw);
                    if (lines > maxLines) maxLines = lines;
                    cell.setCellValue(ReportSanitizers.safeExcelText(rc.primaryText() + "\n" + rc.secondaryText()));
                    cell.setCellStyle(st.compactSubjectStyle(rc.colorHex(), rc.locked()));
                } else if (rc.state() == CellState.UNAVAILABLE) {
                    cell.setCellValue("N/A");
                    cell.setCellStyle(st.compactUnavailableStyle);
                } else if (rc.state() == CellState.UNUSED_CLASS_PERIOD) {
                    cell.setCellValue("—");
                    cell.setCellStyle(st.compactFreeStyle);
                } else {
                    cell.setCellValue("·");
                    cell.setCellStyle(st.nonExistentStyle);
                }
            }
            row.setHeightInPoints(Math.max(36f, maxLines * 13f + 8f));
            writeNum(row, totalCols - 1, c.occupiedPeriods(), st.cellCenterBold);
        }

        s.createFreezePane(1, 4);
        configurePrint(s, true, 1, 0, 0, 3, r, totalCols - 1, "Consolidated Classes");
        return sheetName;
    }

    private String writeConsolidatedTeachersSheet(
            XSSFWorkbook wb,
            StylePalette st,
            Set<String> usedNames,
            TimetableReportModel m,
            List<TeacherScheduleTable> teachers
    ) {
        String sheetName = ReportSanitizers.uniqueSheetName("All Teachers", usedNames);
        Sheet s = wb.createSheet(sheetName);
        List<MasterCol> cols = buildMasterColumns(m);
        int totalCols = 2 + cols.size() + 2;
        int maxTeacherLen = teachers.stream().mapToInt(t -> t.displayName().length()).max().orElse(20);
        int nameColW = Math.min(34, Math.max(22, maxTeacherLen + 3));
        s.setColumnWidth(0, 9 * 256);
        s.setColumnWidth(1, nameColW * 256);
        for (int i = 0; i < cols.size(); i++) s.setColumnWidth(i + 2, 16 * 256);
        s.setColumnWidth(totalCols - 2, 9 * 256);
        s.setColumnWidth(totalCols - 1, 9 * 256);

        int r = 0;
        r = writeMergedBanner(s, st, r, 0, totalCols - 1,
                ReportSanitizers.safeExcelText(m.header().schoolName() + " — Consolidated Teacher Timetable"), st.titleBanner, 26);
        r = writeMergedBanner(s, st, r, 0, totalCols - 1,
                ReportSanitizers.safeExcelText("AY " + m.header().academicYearLabel() + " · " + m.header().status()
                        + " · " + teachers.size() + " teachers · " + m.stats().totalOccupiedPeriods() + " occupied periods"),
                st.subBanner, 18);

        Row dayHdr = s.createRow(r++);
        Row perHdr = s.createRow(r++);
        dayHdr.setHeightInPoints(20);
        perHdr.setHeightInPoints(18);
        writeCell(dayHdr, 0, "Code", st.tableHeader);
        writeCell(perHdr, 0, "Code", st.subHeader);
        writeCell(dayHdr, 1, "Teacher", st.tableHeader);
        writeCell(perHdr, 1, "Name", st.subHeader);

        int ci = 2;
        for (ReportDay d : m.workingDays()) {
            int start = ci;
            for (MasterCol mc : cols) {
                if (mc.day().dayId().equals(d.dayId())) {
                    writeCell(perHdr, ci, mc.row().label(), st.subHeader);
                    writeCell(dayHdr, ci, d.dayName(), st.tableHeader);
                    ci++;
                }
            }
            if (ci - 1 > start) {
                s.addMergedRegion(new CellRangeAddress(dayHdr.getRowNum(), dayHdr.getRowNum(), start, ci - 1));
            }
        }
        writeCell(dayHdr, totalCols - 2, "Load", st.tableHeader);
        writeCell(perHdr, totalCols - 2, "Taught", st.subHeader);
        writeCell(dayHdr, totalCols - 1, "Free", st.tableHeader);
        writeCell(perHdr, totalCols - 1, "Slots", st.subHeader);

        for (TeacherScheduleTable t : teachers) {
            Row row = s.createRow(r++);
            int maxLines = Math.max(2, wrappedLineCount(t.displayName(), nameColW - 2));
            writeCell(row, 0, ReportSanitizers.safeExcelText(t.teacherCode()), st.cellCenterBold);
            writeCell(row, 1, ReportSanitizers.safeExcelText(t.displayName() + (t.principalProfile() ? " ★" : "")), st.cellLeft);
            for (int k = 0; k < cols.size(); k++) {
                MasterCol mc = cols.get(k);
                ReportCell rc = t.rows().get(mc.rowIdx()).get(mc.dayIdx());
                Cell cell = row.createCell(k + 2);
                if (rc.state() == CellState.OCCUPIED) {
                    int lines = wrappedLineCount(rc.primaryText(), 14) + wrappedLineCount(rc.secondaryText(), 14);
                    if (lines > maxLines) maxLines = lines;
                    cell.setCellValue(ReportSanitizers.safeExcelText(rc.primaryText() + "\n" + rc.secondaryText()));
                    cell.setCellStyle(st.compactSubjectStyle(rc.colorHex(), rc.locked()));
                } else if (rc.state() == CellState.UNAVAILABLE) {
                    cell.setCellValue("UNAV");
                    cell.setCellStyle(st.compactUnavailableStyle);
                } else if (rc.state() == CellState.FREE) {
                    cell.setCellValue("Free");
                    cell.setCellStyle(st.compactFreeStyle);
                } else {
                    cell.setCellValue("·");
                    cell.setCellStyle(st.nonExistentStyle);
                }
            }
            row.setHeightInPoints(Math.max(38f, maxLines * 13f + 8f));
            writeNum(row, totalCols - 2, t.occupiedPeriods(), st.cellCenterBold);
            writeNum(row, totalCols - 1, t.freePeriods(), st.cellCenter);
        }

        s.createFreezePane(2, 4);
        configurePrint(s, true, 1, 0, 0, 3, r, totalCols - 1, "Consolidated Teachers");
        return sheetName;
    }

    private String writeTeacherWorkloadSheet(XSSFWorkbook wb, StylePalette st, Set<String> used, TimetableReportModel m) {
        String name = ReportSanitizers.uniqueSheetName("Teacher Workload", used);
        Sheet s = wb.createSheet(name);
        int colCount = 7 + m.workingDays().size();
        int r = 0;
        r = writeMergedBanner(s, st, r, 0, colCount - 1,
                ReportSanitizers.safeExcelText(m.header().schoolName() + " — Teacher Workload Report"), st.titleBanner, 24);
        Row hdr = s.createRow(r++);
        hdr.setHeightInPoints(22);
        String[] base = {"Code", "Teacher", "Role", "Taught", "Max/Wk", "Free", "Unavail"};
        for (int i = 0; i < base.length; i++) writeCell(hdr, i, base[i], st.tableHeader);
        for (int i = 0; i < m.workingDays().size(); i++) {
            writeCell(hdr, base.length + i, m.workingDays().get(i).dayShort(), st.tableHeader);
        }

        for (TeacherScheduleTable t : m.teachers()) {
            Row row = s.createRow(r++);
            writeCell(row, 0, ReportSanitizers.safeExcelText(t.teacherCode()), st.cellCenterBold);
            writeCell(row, 1, ReportSanitizers.safeExcelText(t.displayName()), st.cellLeft);
            writeCell(row, 2, t.principalProfile() ? "Principal" : "Teacher", st.cellCenter);
            writeNum(row, 3, t.occupiedPeriods(), st.cellCenterBold);
            writeNum(row, 4, t.maxWeeklyPeriods(), st.cellCenter);
            writeNum(row, 5, t.freePeriods(), st.cellCenter);
            writeNum(row, 6, t.unavailablePeriods(), st.cellCenter);
            for (int i = 0; i < m.workingDays().size(); i++) {
                writeNum(row, base.length + i, t.dailyOccupied().getOrDefault(m.workingDays().get(i).dayOfWeek(), 0), st.cellCenter);
            }
        }
        autoSizeFixed(s, new int[]{9, 26, 12, 9, 9, 9, 9}, colCount, 8);
        s.createFreezePane(2, 2);
        configurePrint(s, true, 1, 0, 0, 1, r, colCount - 1, "Teacher Workload");
        return name;
    }

    private String writeClassCoverageSheet(XSSFWorkbook wb, StylePalette st, Set<String> used, TimetableReportModel m) {
        String name = ReportSanitizers.uniqueSheetName("Class Coverage", used);
        Sheet s = wb.createSheet(name);
        int r = 0;
        r = writeMergedBanner(s, st, r, 0, 7,
                ReportSanitizers.safeExcelText(m.header().schoolName() + " — Class Coverage Report"), st.titleBanner, 24);
        Row hdr = s.createRow(r++);
        String[] h = {"Class", "Standard", "Capacity", "Required", "Scheduled", "Unused", "Locked", "Doubles"};
        for (int i = 0; i < h.length; i++) writeCell(hdr, i, h[i], st.tableHeader);
        for (ClassScheduleTable c : m.classes()) {
            Row row = s.createRow(r++);
            writeCell(row, 0, ReportSanitizers.safeExcelText(c.displayName()), st.cellCenterBold);
            writeCell(row, 1, ReportSanitizers.safeExcelText(c.standardName()), st.cellCenter);
            writeNum(row, 2, c.weeklyCapacity(), st.cellCenter);
            writeNum(row, 3, c.requiredPeriods(), st.cellCenter);
            writeNum(row, 4, c.occupiedPeriods(), st.cellCenterBold);
            writeNum(row, 5, c.unusedPeriods(), st.cellCenter);
            writeNum(row, 6, c.lockedPeriods(), st.cellCenter);
            writeNum(row, 7, c.doubleBlocks(), st.cellCenter);
        }
        autoSizeFixed(s, new int[]{14, 12, 11, 11, 11, 10, 10, 10}, 8, 12);
        s.createFreezePane(1, 2);
        configurePrint(s, true, 1, 0, 0, 1, r, 7, "Class Coverage");
        return name;
    }

    private String writeSubjectAllocationSheet(XSSFWorkbook wb, StylePalette st, Set<String> used, TimetableReportModel m) {
        String name = ReportSanitizers.uniqueSheetName("Subject Allocation", used);
        Sheet s = wb.createSheet(name);
        int r = 0;
        r = writeMergedBanner(s, st, r, 0, 7,
                ReportSanitizers.safeExcelText(m.header().schoolName() + " — Subject Allocation Report"), st.titleBanner, 24);
        Row hdr = s.createRow(r++);
        String[] h = {"Code", "Subject", "Category", "Classes", "Teachers", "Required", "Scheduled", "Doubles"};
        for (int i = 0; i < h.length; i++) writeCell(hdr, i, h[i], st.tableHeader);
        for (SubjectAllocationRow sr : m.subjectAllocations()) {
            Row row = s.createRow(r++);
            writeCell(row, 0, ReportSanitizers.safeExcelText(sr.code()), st.cellCenterBold);
            writeCell(row, 1, ReportSanitizers.safeExcelText(sr.name()), st.cellLeft);
            writeCell(row, 2, ReportSanitizers.safeExcelText(sr.category()), st.cellCenter);
            writeNum(row, 3, sr.classCount(), st.cellCenter);
            writeNum(row, 4, sr.teacherCount(), st.cellCenter);
            writeNum(row, 5, sr.requiredPeriods(), st.cellCenter);
            writeNum(row, 6, sr.scheduledPeriods(), st.cellCenterBold);
            writeNum(row, 7, sr.doubleBlocks(), st.cellCenter);
        }
        autoSizeFixed(s, new int[]{10, 26, 14, 10, 10, 10, 11, 10}, 8, 12);
        s.createFreezePane(2, 2);
        configurePrint(s, true, 1, 0, 0, 1, r, 7, "Subject Allocation");
        return name;
    }

    private String writeTeacherFreePeriodSheet(XSSFWorkbook wb, StylePalette st, Set<String> used, TimetableReportModel m) {
        String name = ReportSanitizers.uniqueSheetName("Teacher Free Periods", used);
        Sheet s = wb.createSheet(name);
        int colCount = 4 + m.workingDays().size();
        int r = 0;
        r = writeMergedBanner(s, st, r, 0, colCount - 1,
                ReportSanitizers.safeExcelText(m.header().schoolName() + " — Teacher Free-Period Report"), st.titleBanner, 24);
        Row hdr = s.createRow(r++);
        writeCell(hdr, 0, "Code", st.tableHeader);
        writeCell(hdr, 1, "Teacher", st.tableHeader);
        writeCell(hdr, 2, "Total Free", st.tableHeader);
        writeCell(hdr, 3, "Unavailable", st.tableHeader);
        for (int i = 0; i < m.workingDays().size(); i++) {
            writeCell(hdr, 4 + i, m.workingDays().get(i).dayShort() + " Free", st.tableHeader);
        }
        for (TeacherScheduleTable t : m.teachers()) {
            Row row = s.createRow(r++);
            writeCell(row, 0, ReportSanitizers.safeExcelText(t.teacherCode()), st.cellCenterBold);
            writeCell(row, 1, ReportSanitizers.safeExcelText(t.displayName()), st.cellLeft);
            writeNum(row, 2, t.freePeriods(), st.cellCenterBold);
            writeNum(row, 3, t.unavailablePeriods(), st.cellCenter);
            for (int i = 0; i < m.workingDays().size(); i++) {
                writeNum(row, 4 + i, t.dailyFree().getOrDefault(m.workingDays().get(i).dayOfWeek(), 0), st.cellCenter);
            }
        }
        autoSizeFixed(s, new int[]{10, 26, 12, 12}, colCount, 10);
        s.createFreezePane(2, 2);
        configurePrint(s, true, 1, 0, 0, 1, r, colCount - 1, "Teacher Free Periods");
        return name;
    }

    private String writeLegendSheet(XSSFWorkbook wb, StylePalette st, Set<String> used, TimetableReportModel m) {
        String name = ReportSanitizers.uniqueSheetName("Legend", used);
        Sheet s = wb.createSheet(name);
        int r = 0;
        r = writeMergedBanner(s, st, r, 0, 4,
                ReportSanitizers.safeExcelText(m.header().schoolName() + " — Subject & Teacher Code Legend"), st.titleBanner, 24);
        Row sh = s.createRow(r++);
        writeCell(sh, 0, "Subject Code", st.tableHeader);
        writeCell(sh, 1, "Subject Name", st.tableHeader);
        writeCell(sh, 2, "Category", st.tableHeader);
        writeCell(sh, 3, "Color Swatch", st.tableHeader);
        writeCell(sh, 4, "Hex", st.tableHeader);
        for (SubjectLegendItem item : m.subjectLegend()) {
            Row row = s.createRow(r++);
            writeCell(row, 0, ReportSanitizers.safeExcelText(item.code()), st.cellCenterBold);
            writeCell(row, 1, ReportSanitizers.safeExcelText(item.name()), st.cellLeft);
            writeCell(row, 2, ReportSanitizers.safeExcelText(item.category()), st.cellCenter);
            writeCell(row, 3, "Sample", st.subjectStyle(item.colorHex(), false));
            writeCell(row, 4, item.colorHex(), st.cellCenter);
        }
        r++;
        Row th = s.createRow(r++);
        writeCell(th, 0, "Teacher Code", st.tableHeader);
        writeCell(th, 1, "Teacher Name", st.tableHeader);
        writeCell(th, 2, "Role", st.tableHeader);
        writeCell(th, 3, "Weekly Load", st.tableHeader);
        writeCell(th, 4, "Max Load", st.tableHeader);
        for (TeacherLegendItem item : m.teacherLegend()) {
            Row row = s.createRow(r++);
            writeCell(row, 0, ReportSanitizers.safeExcelText(item.code()), st.cellCenterBold);
            writeCell(row, 1, ReportSanitizers.safeExcelText(item.displayName()), st.cellLeft);
            writeCell(row, 2, item.principalProfile() ? "Principal" : "Teacher", st.cellCenter);
            writeNum(row, 3, item.weeklyPeriods(), st.cellCenter);
            writeNum(row, 4, item.maxWeeklyPeriods(), st.cellCenter);
        }
        autoSizeFixed(s, new int[]{14, 28, 14, 14, 12}, 5, 14);
        configurePrint(s, false, 1, 0, 0, 1, r, 4, "Legend");
        return name;
    }

    private static List<MasterCol> buildMasterColumns(TimetableReportModel m) {
        List<MasterCol> cols = new ArrayList<>();
        for (int di = 0; di < m.workingDays().size(); di++) {
            ReportDay d = m.workingDays().get(di);
            for (int ri = 0; ri < m.unifiedRows().size(); ri++) {
                ReportRow rr = m.unifiedRows().get(ri);
                if (!rr.separator() && rr.teachingSequenceNo() != null && rr.teachingSequenceNo() <= d.teachingPeriodCount()) {
                    cols.add(new MasterCol(di, ri, d, rr));
                }
            }
        }
        return cols;
    }

    private static List<ClassScheduleTable> filterClasses(
            List<ClassScheduleTable> all, ExportScope scope, Set<UUID> ids, boolean fallbackAll
    ) {
        if (ids == null || ids.isEmpty()) return fallbackAll ? all : all;
        if (scope == ExportScope.STANDARD) {
            return all.stream().filter(c -> ids.contains(c.standardId())).toList();
        }
        return all.stream().filter(c -> ids.contains(c.classSectionId())).toList();
    }

    private static List<TeacherScheduleTable> filterTeachers(
            List<TeacherScheduleTable> all, ExportScope scope, Set<UUID> ids, boolean fallbackAll
    ) {
        if (ids == null || ids.isEmpty()) return fallbackAll ? all : all;
        return all.stream().filter(t -> ids.contains(t.teacherId())).toList();
    }

    private static int writeMergedBanner(Sheet s, StylePalette st, int rowIdx, int c0, int c1, String text, CellStyle style, float height) {
        Row row = s.createRow(rowIdx);
        row.setHeightInPoints(height);
        Cell first = row.createCell(c0);
        first.setCellValue(text);
        first.setCellStyle(style);
        for (int i = c0 + 1; i <= c1; i++) {
            row.createCell(i).setCellStyle(style);
        }
        if (c1 > c0) {
            s.addMergedRegion(new CellRangeAddress(rowIdx, rowIdx, c0, c1));
        }
        return rowIdx + 1;
    }

    private static void writeCell(Row row, int col, String value, CellStyle style) {
        Cell cell = row.createCell(col);
        cell.setCellValue(value);
        cell.setCellStyle(style);
    }

    private static void writeNum(Row row, int col, double value, CellStyle style) {
        Cell cell = row.createCell(col);
        cell.setCellValue(value);
        cell.setCellStyle(style);
    }

    private static String dayWindow(TimetableReportModel m, int dow) {
        for (BellScheduleDay d : m.bellSchedule()) {
            if (d.dayOfWeek() == dow && d.workingDay()) return d.windowSummary();
        }
        return "";
    }

    private String writeBellScheduleSheet(
            XSSFWorkbook wb,
            StylePalette st,
            Set<String> used,
            TimetableReportModel m
    ) {
        String name = ReportSanitizers.uniqueSheetName("Bell Schedule", used);
        Sheet s = wb.createSheet(name);
        s.setColumnWidth(0, 14 * 256);
        s.setColumnWidth(1, 16 * 256);
        s.setColumnWidth(2, 10 * 256);
        s.setColumnWidth(3, 14 * 256);
        s.setColumnWidth(4, 18 * 256);
        s.setColumnWidth(5, 13 * 256);
        s.setColumnWidth(6, 13 * 256);
        s.setColumnWidth(7, 13 * 256);

        int r = 0;
        r = writeMergedBanner(s, st, r, 0, 7,
                ReportSanitizers.safeExcelText(m.header().schoolName() + " — Weekly Bell Schedule"), st.titleBanner, 26);
        r = writeMergedBanner(s, st, r, 0, 7,
                ReportSanitizers.safeExcelText("AY " + m.header().academicYearLabel()
                        + "  ·  Exact day-by-day timings from the immutable timetable snapshot"), st.subBanner, 18);

        Row hdr = s.createRow(r++);
        hdr.setHeightInPoints(22);
        String[] cols = {"Day", "Window", "Seq #", "Type", "Label", "Start", "End", "Minutes"};
        for (int i = 0; i < cols.length; i++) writeCell(hdr, i, cols[i], st.tableHeader);

        for (BellScheduleDay d : m.bellSchedule()) {
            if (!d.workingDay() || d.slots().isEmpty()) {
                Row row = s.createRow(r++);
                row.setHeightInPoints(19);
                writeCell(row, 0, d.dayName(), st.cellLeft);
                writeCell(row, 1, "Closed", st.nonExistentStyle);
                writeCell(row, 2, "—", st.nonExistentStyle);
                writeCell(row, 3, "CLOSED", st.nonExistentStyle);
                writeCell(row, 4, "School Closed", st.nonExistentStyle);
                writeCell(row, 5, "—", st.nonExistentStyle);
                writeCell(row, 6, "—", st.nonExistentStyle);
                writeNum(row, 7, 0, st.nonExistentStyle);
                continue;
            }
            for (BellScheduleSlot sl : d.slots()) {
                Row row = s.createRow(r++);
                row.setHeightInPoints(19);
                CellStyle base = "TEACHING".equals(sl.slotType()) ? st.cellCenter : st.breakStyle;
                writeCell(row, 0, d.dayName(), st.cellLeft);
                writeCell(row, 1, d.windowSummary(), st.cellCenter);
                writeNum(row, 2, sl.sequenceNo(), base);
                writeCell(row, 3, sl.slotType(), base);
                writeCell(row, 4, ReportSanitizers.safeExcelText(sl.label()), base);
                writeCell(row, 5, sl.startTime(), base);
                writeCell(row, 6, sl.endTime(), base);
                writeNum(row, 7, sl.durationMinutes(), base);
            }
        }
        s.createFreezePane(0, 3);
        configurePrint(s, true, 1, 0, 0, 2, r, 7, "Bell Schedule");
        return name;
    }

    private static void writeAny(Row row, int col, Object value, CellStyle style) {
        if (value instanceof Number n) writeNum(row, col, n.doubleValue(), style);
        else writeCell(row, col, ReportSanitizers.safeExcelText(String.valueOf(value)), style);
    }

    private static int wrappedLineCount(String text, int charsPerLine) {
        if (text == null || text.isEmpty()) return 0;
        int cpl = Math.max(8, charsPerLine);
        int lines = 0;
        for (String part : text.split("\\n")) {
            lines += Math.max(1, (int) Math.ceil((double) part.length() / cpl));
        }
        return lines;
    }

    private static void autoSizeFixed(Sheet s, int[] widths, int totalCols, int def) {
        for (int i = 0; i < totalCols; i++) {
            int w = i < widths.length ? widths[i] : def;
            s.setColumnWidth(i, w * 256);
        }
    }

    private static void ensureDefaultWorkbookStyleAndMetadata(XSSFWorkbook wb, TimetableReportModel m) {
        var core = wb.getProperties().getCoreProperties();
        core.setTitle(m.header().schoolName() + " — " + m.header().timetableName());
        core.setCreator("iSM Timetables");
        core.setSubjectProperty("Academic Year " + m.header().academicYearLabel() + " Timetable Export (" + m.header().status() + ")");
        core.setDescription("Generated from immutable scheduling snapshot revision " + m.header().snapshotConfigRevision() + ".");
    }

    /**
     * Inserts the OOXML built-in {@code Normal} cellStyle into {@code xl/styles.xml}
     * without requiring the heavy {@code poi-ooxml-full} jar. Eliminates openpyxl's
     * "Workbook contains no default style" warning and improves LibreOffice/Excel fidelity.
     */
    private static byte[] injectDefaultNormalCellStyle(byte[] xlsxBytes) throws IOException {
        try (var zin = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(xlsxBytes));
             var out = new ByteArrayOutputStream(xlsxBytes.length + 256);
             var zout = new java.util.zip.ZipOutputStream(out)) {
            java.util.zip.ZipEntry entry;
            while ((entry = zin.getNextEntry()) != null) {
                byte[] data = zin.readAllBytes();
                if ("xl/styles.xml".equals(entry.getName())) {
                    String xml = new String(data, java.nio.charset.StandardCharsets.UTF_8);
                    if (!xml.contains("<cellStyles")) {
                        String normal = "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles>";
                        xml = xml.replace("</cellXfs>", "</cellXfs>" + normal);
                        data = xml.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    }
                }
                java.util.zip.ZipEntry copy = new java.util.zip.ZipEntry(entry.getName());
                zout.putNextEntry(copy);
                zout.write(data);
                zout.closeEntry();
                zin.closeEntry();
            }
            zout.finish();
            return out.toByteArray();
        }
    }

    private static void configurePrint(
            Sheet s, boolean landscape, int fitWidth, int fitHeight,
            int repeatRowStart, int repeatRowEnd, int lastRow, int lastCol, String title
    ) {
        s.setFitToPage(true);
        s.setAutobreaks(true);
        var ps = s.getPrintSetup();
        ps.setLandscape(landscape);
        ps.setPaperSize(PrintSetup.A4_PAPERSIZE);
        ps.setFitWidth((short) fitWidth);
        ps.setFitHeight((short) fitHeight);
        s.setMargin(PageMargin.LEFT, 0.35);
        s.setMargin(PageMargin.RIGHT, 0.35);
        s.setMargin(PageMargin.TOP, 0.45);
        s.setMargin(PageMargin.BOTTOM, 0.45);
        if (repeatRowEnd >= repeatRowStart) {
            s.setRepeatingRows(new CellRangeAddress(repeatRowStart, repeatRowEnd, -1, -1));
        }
        Footer footer = s.getFooter();
        footer.setLeft(title);
        footer.setCenter("iSM Timetables");
        footer.setRight("Page &P of &N");
        s.getWorkbook().setPrintArea(
                s.getWorkbook().getSheetIndex(s),
                0, Math.max(0, lastCol), 0, Math.max(0, lastRow - 1)
        );
    }

    private record MasterCol(int dayIdx, int rowIdx, ReportDay day, ReportRow row) {
    }

    private record IndexEntry(String section, String title, String sheetName, String note) {
    }

    /**
     * Bounded style cache preventing Excel's 64,000-style limit and ensuring crisp typography.
     */
    private static final class StylePalette {
        private final XSSFWorkbook wb;
        private final ColorMode colorMode;
        private final Map<String, XSSFCellStyle> subjectCache = new HashMap<>();
        private final Map<String, XSSFCellStyle> compactSubjectCache = new HashMap<>();

        final XSSFCellStyle titleBanner;
        final XSSFCellStyle subBanner;
        final XSSFCellStyle sectionHeader;
        final XSSFCellStyle tableHeader;
        final XSSFCellStyle subHeader;
        final XSSFCellStyle metricLabel;
        final XSSFCellStyle periodLabel;
        final XSSFCellStyle cellLeft;
        final XSSFCellStyle cellCenter;
        final XSSFCellStyle cellCenterBold;
        final XSSFCellStyle breakStyle;
        final XSSFCellStyle freeStyle;
        final XSSFCellStyle unavailableStyle;
        final XSSFCellStyle nonExistentStyle;
        final XSSFCellStyle compactFreeStyle;
        final XSSFCellStyle compactUnavailableStyle;
        final XSSFCellStyle statusPublished;
        final XSSFCellStyle statusWarn;
        final XSSFCellStyle linkStyle;

        StylePalette(XSSFWorkbook wb, ColorMode colorMode) {
            this.wb = wb;
            this.colorMode = colorMode;
            boolean mono = colorMode == ColorMode.MONOCHROME;

            this.titleBanner = banner(mono ? "#1F2937" : "#0F294A", "#FFFFFF", 13, HorizontalAlignment.LEFT);
            this.subBanner = banner(mono ? "#F3F4F6" : "#EEF2FF", mono ? "#111827" : "#1E3A8A", 9.5, HorizontalAlignment.LEFT);
            this.sectionHeader = banner(mono ? "#E5E7EB" : "#DBEAFE", "#111827", 10, HorizontalAlignment.LEFT);
            this.tableHeader = banner(mono ? "#374151" : "#1E40AF", "#FFFFFF", 9.5, HorizontalAlignment.CENTER);
            this.subHeader = banner(mono ? "#E5E7EB" : "#E0E7FF", "#111827", 8.5, HorizontalAlignment.CENTER);

            this.metricLabel = base("#F8FAFC", "#111827", 9.5, true, HorizontalAlignment.LEFT, false);
            this.periodLabel = base("#F1F5F9", "#0F172A", 8.5, true, HorizontalAlignment.CENTER, true);
            this.cellLeft = base("#FFFFFF", "#0F172A", 9.5, false, HorizontalAlignment.LEFT, true);
            this.cellCenter = base("#FFFFFF", "#0F172A", 9.5, false, HorizontalAlignment.CENTER, false);
            this.cellCenterBold = base("#FFFFFF", "#0F172A", 9.5, true, HorizontalAlignment.CENTER, false);

            this.breakStyle = base(mono ? "#F3F4F6" : "#FEF3C7", mono ? "#374151" : "#92400E", 8.5, true, HorizontalAlignment.CENTER, false);
            this.freeStyle = base("#FFFFFF", "#64748B", 8.5, false, HorizontalAlignment.CENTER, false);
            this.unavailableStyle = base(mono ? "#E5E7EB" : "#FEE2E2", mono ? "#1F2937" : "#991B1B", 8.5, false, HorizontalAlignment.CENTER, false);
            this.nonExistentStyle = base("#F1F5F9", "#94A3B8", 8.0, false, HorizontalAlignment.CENTER, false);
            this.compactFreeStyle = base("#FFFFFF", "#94A3B8", 7.0, false, HorizontalAlignment.CENTER, true);
            this.compactUnavailableStyle = base(mono ? "#E5E7EB" : "#FEE2E2", mono ? "#1F2937" : "#991B1B", 7.0, true, HorizontalAlignment.CENTER, true);

            this.statusPublished = base(mono ? "#E5E7EB" : "#DCFCE7", mono ? "#111827" : "#166534", 9.5, true, HorizontalAlignment.CENTER, false);
            this.statusWarn = base(mono ? "#F3F4F6" : "#FEF3C7", mono ? "#111827" : "#92400E", 9.5, true, HorizontalAlignment.CENTER, false);

            this.linkStyle = base("#FFFFFF", mono ? "#111827" : "#1D4ED8", 9.5, true, HorizontalAlignment.LEFT, false);
            XSSFFont lf = font(mono ? "#111827" : "#1D4ED8", 9.5, true);
            lf.setUnderline(XSSFFont.U_SINGLE);
            this.linkStyle.setFont(lf);
        }

        XSSFCellStyle subjectStyle(String hex, boolean locked) {
            String key = ReportSanitizers.safeHexColor(hex, "#2563EB") + "|" + locked;
            return subjectCache.computeIfAbsent(key, k -> {
                String fill = colorMode == ColorMode.MONOCHROME
                        ? ReportSanitizers.grayscaleTint(hex)
                        : ReportSanitizers.pastelHex(hex, 0.84);
                XSSFCellStyle s = base(fill, "#0F172A", 8.5, locked, HorizontalAlignment.CENTER, true);
                if (locked) {
                    s.setBorderLeft(BorderStyle.MEDIUM);
                    s.setLeftBorderColor(rgb(colorMode == ColorMode.MONOCHROME ? "#111827" : hex));
                }
                return s;
            });
        }

        XSSFCellStyle compactSubjectStyle(String hex, boolean locked) {
            String key = ReportSanitizers.safeHexColor(hex, "#2563EB") + "|" + locked;
            return compactSubjectCache.computeIfAbsent(key, k -> {
                String fill = colorMode == ColorMode.MONOCHROME
                        ? ReportSanitizers.grayscaleTint(hex)
                        : ReportSanitizers.pastelHex(hex, 0.84);
                return base(fill, "#0F172A", 7.0, locked, HorizontalAlignment.CENTER, true);
            });
        }

        private XSSFCellStyle banner(String bgHex, String fgHex, double pt, HorizontalAlignment align) {
            XSSFCellStyle s = wb.createCellStyle();
            s.setFillForegroundColor(rgb(bgHex));
            s.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            s.setFont(font(fgHex, pt, true));
            s.setAlignment(align);
            s.setVerticalAlignment(VerticalAlignment.CENTER);
            s.setWrapText(true);
            borders(s, BorderStyle.THIN, "#CBD5E1");
            return s;
        }

        private XSSFCellStyle base(String bgHex, String fgHex, double pt, boolean bold, HorizontalAlignment align, boolean wrap) {
            XSSFCellStyle s = wb.createCellStyle();
            s.setFillForegroundColor(rgb(bgHex));
            s.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            s.setFont(font(fgHex, pt, bold));
            s.setAlignment(align);
            s.setVerticalAlignment(VerticalAlignment.CENTER);
            s.setWrapText(wrap);
            borders(s, BorderStyle.THIN, "#CBD5E1");
            return s;
        }

        private XSSFFont font(String fgHex, double pt, boolean bold) {
            XSSFFont f = wb.createFont();
            f.setFontName(FONT_NAME);
            f.setFontHeightInPoints((short) Math.round(pt));
            f.setBold(bold);
            f.setColor(rgb(fgHex));
            return f;
        }

        private static void borders(XSSFCellStyle s, BorderStyle style, String hex) {
            XSSFColor c = rgb(hex);
            s.setBorderTop(style);
            s.setBorderBottom(style);
            s.setBorderLeft(style);
            s.setBorderRight(style);
            s.setTopBorderColor(c);
            s.setBottomBorderColor(c);
            s.setLeftBorderColor(c);
            s.setRightBorderColor(c);
        }

        private static XSSFColor rgb(String hex) {
            String safe = ReportSanitizers.safeHexColor(hex, "#2563EB");
            byte[] bytes = new byte[]{
                    (byte) Integer.parseInt(safe.substring(1, 3), 16),
                    (byte) Integer.parseInt(safe.substring(3, 5), 16),
                    (byte) Integer.parseInt(safe.substring(5, 7), 16)
            };
            return new XSSFColor(bytes, null);
        }
    }
}
