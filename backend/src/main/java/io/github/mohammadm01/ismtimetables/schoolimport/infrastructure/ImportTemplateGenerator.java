package io.github.mohammadm01.ismtimetables.schoolimport.infrastructure;

import io.github.mohammadm01.ismtimetables.reporting.domain.ReportSanitizers;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportColumnAliases;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.ColumnFieldSpec;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.ImportIssue;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.ImportSheetType;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.DataValidation;
import org.apache.poi.ss.usermodel.DataValidationConstraint;
import org.apache.poi.ss.usermodel.DataValidationHelper;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.util.CellRangeAddressList;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;

/**
 * Generates professionally styled Apache POI XLSX master templates (blank and
 * Canonical Fixture A synthetic sample) and validation error workbooks.
 */
@Component
public class ImportTemplateGenerator {

    private static final byte[] NAVY = {(byte) 0x0B, (byte) 0x12, (byte) 0x20};
    private static final byte[] DESC_BG = {(byte) 0xEE, (byte) 0xF2, (byte) 0xFF};
    private static final byte[] ERR_BG = {(byte) 0xFE, (byte) 0xF3, (byte) 0xF2};

    private static final String[] STD_CODES = {"V", "VI", "VII", "VIII", "IX", "X"};
    private static final int[] DIV_COUNTS = {3, 4, 4, 4, 4, 3};
    private static final String[] SUBJ_CODES = {"ENG", "HIN", "MAR", "MATH", "SCI", "HIST", "GEOG", "COMP", "PE", "ART", "MUS", "LIB", "LAB"};
    private static final String[] SUBJ_NAMES = {"English", "Hindi", "Marathi", "Mathematics", "Science", "History", "Geography", "Computer Science", "Physical Education", "Visual Arts", "Music", "Library", "Science Lab"};
    private static final String[] SUBJ_CATS = {"CORE", "CORE", "CORE", "CORE", "CORE", "CORE", "CORE", "PRACTICAL", "CO_CURRICULAR", "CO_CURRICULAR", "CO_CURRICULAR", "CO_CURRICULAR", "PRACTICAL"};
    private static final String[] SUBJ_COLORS = {"#2563EB", "#0891B2", "#0D9488", "#7C3AED", "#059669", "#D97706", "#B45309", "#4F46E5", "#16A34A", "#DB2777", "#9333EA", "#475569", "#DC2626"};
    private static final int[][] REQS = {
            {7, 6, 5, 8, 7, 4, 4, 3, 2, 2, 1, 1, 0},
            {7, 6, 5, 8, 7, 4, 4, 3, 2, 2, 1, 1, 0},
            {7, 6, 5, 8, 7, 4, 4, 3, 2, 2, 1, 1, 0},
            {7, 6, 5, 8, 7, 4, 4, 2, 2, 2, 1, 1, 0},
            {7, 5, 5, 8, 7, 4, 4, 3, 2, 1, 0, 1, 3},
            {7, 5, 5, 8, 7, 4, 4, 3, 2, 1, 0, 1, 3}
    };

    public byte[] generateModuleTemplate(io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.ImportScope scope, boolean includeSample) throws IOException {
        if (scope == io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.ImportScope.FULL_SCHOOL) {
            return generateTemplate(includeSample);
        }
        ImportSheetType targetType = null;
        for (ImportSheetType t : ImportSheetType.values()) {
            if (t.scope() == scope) {
                targetType = t;
                break;
            }
        }
        if (targetType == null) {
            return generateTemplate(includeSample);
        }
        try (XSSFWorkbook wb = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream(32_768)) {
            Styles s = new Styles(wb);
            Sheet sheet = wb.createSheet(targetType.displayName());
            List<ColumnFieldSpec> specs = ImportColumnAliases.specsFor(targetType);
            writeHeaderAndDesc(sheet, specs, s);
            addDropdowns(sheet, targetType);
            if (includeSample) {
                populateSampleRows(sheet, targetType);
            }
            sheet.setAutoFilter(new org.apache.poi.ss.util.CellRangeAddress(0, 0, 0, specs.size() - 1));
            autoSize(sheet, specs.size());

            Sheet info = wb.createSheet("Instructions");
            info.setColumnWidth(0, 26 * 256);
            info.setColumnWidth(1, 68 * 256);
            Row tr = info.createRow(0);
            tr.setHeightInPoints(26);
            Cell tc = tr.createCell(0);
            tc.setCellValue("iSM Timetables — " + targetType.displayName() + (includeSample ? " (Sample)" : " (Template)"));
            tc.setCellStyle(s.header);
            Cell tc2 = tr.createCell(1);
            tc2.setCellValue("Upload on the " + targetType.displayName() + " page or in /app/import");
            tc2.setCellStyle(s.header);
            String[][] notes = {
                    {"Sheet name", "Keep the data sheet named '" + targetType.displayName() + "' (or map columns during upload)."},
                    {"Row 1 & Row 2", "Keep Row 1 headers. Row 2 ([DESC]) is skipped automatically. Enter your records starting on Row 3."},
                    {"Import modes", "Choose Add new only (default), Update matching only, or Add new & update existing during import."},
                    {"No formulas", "Paste plain values only. Macros, external links, and encrypted files are blocked for security."},
                    {"Safety", "Existing school accounts and login credentials are never modified or created by spreadsheet imports."}
            };
            for (int i = 0; i < notes.length; i++) {
                Row r = info.createRow(i + 2);
                Cell a = r.createCell(0);
                a.setCellValue(notes[i][0]);
                a.setCellStyle(s.desc);
                Cell b = r.createCell(1);
                b.setCellValue(notes[i][1]);
                b.setCellStyle(s.body);
            }
            wb.write(out);
            return out.toByteArray();
        }
    }

    public byte[] generateTemplate(boolean includeSampleFixtureA) throws IOException {
        try (XSSFWorkbook wb = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream(65_536)) {
            Styles s = new Styles(wb);
            buildInstructionsSheet(wb, s, includeSampleFixtureA);

            for (ImportSheetType type : ImportSheetType.values()) {
                Sheet sheet = wb.createSheet(type.displayName());
                writeHeaderAndDesc(sheet, ImportColumnAliases.specsFor(type), s);
                addDropdowns(sheet, type);
                if (includeSampleFixtureA) {
                    populateSampleRows(sheet, type);
                }
                autoSize(sheet, ImportColumnAliases.specsFor(type).size());
            }
            wb.write(out);
            return out.toByteArray();
        }
    }

    public byte[] generateErrorWorkbook(String fileName, List<ImportIssue> issues) throws IOException {
        try (XSSFWorkbook wb = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream(16_384)) {
            Styles s = new Styles(wb);
            Sheet sheet = wb.createSheet("Validation Errors");
            String[] headers = {"Sheet", "Row", "Column", "Rejected Value", "Severity", "Code", "Explanation", "Suggested Correction"};
            Row hr = sheet.createRow(0);
            hr.setHeightInPoints(22);
            for (int i = 0; i < headers.length; i++) {
                Cell c = hr.createCell(i);
                c.setCellValue(headers[i]);
                c.setCellStyle(s.header);
            }
            sheet.createFreezePane(0, 1);
            int r = 1;
            for (ImportIssue issue : issues) {
                Row row = sheet.createRow(r++);
                CellStyle st = issue.severity().name().equals("ERROR") ? s.errCell : s.body;
                String[] vals = {
                        ReportSanitizers.safeExcelText(issue.sheet()),
                        String.valueOf(issue.rowNumber()),
                        ReportSanitizers.safeExcelText(issue.column()),
                        ReportSanitizers.safeExcelText(issue.rejectedValue()),
                        issue.severity().name(),
                        issue.code(),
                        ReportSanitizers.safeExcelText(issue.message()),
                        ReportSanitizers.safeExcelText(issue.suggestedFix())
                };
                for (int i = 0; i < vals.length; i++) {
                    Cell c = row.createCell(i);
                    c.setCellValue(vals[i]);
                    c.setCellStyle(st);
                }
            }
            autoSize(sheet, headers.length);
            wb.write(out);
            return out.toByteArray();
        }
    }

    private void buildInstructionsSheet(XSSFWorkbook wb, Styles s, boolean sample) {
        Sheet sh = wb.createSheet("Instructions");
        sh.setColumnWidth(0, 28 * 256);
        sh.setColumnWidth(1, 72 * 256);
        Row title = sh.createRow(0);
        title.setHeightInPoints(28);
        Cell tc = title.createCell(0);
        tc.setCellValue(sample
                ? "iSM Timetables — Synthetic Sample School Workbook (Canonical Fixture A)"
                : "iSM Timetables — Master School Import Template");
        tc.setCellStyle(s.header);
        Cell tc1 = title.createCell(1);
        tc1.setCellValue("Ready for /app/import");
        tc1.setCellStyle(s.header);

        String[][] lines = {
                {"How to use", "Fill the sheets you need using plain values (no formulas). Upload this .xlsx in /app/import."},
                {"Required markers", "Columns ending with * are required. Do NOT delete row 1 (headers). Row 2 ([DESC]) is skipped automatically."},
                {"Stable codes", "Use consistent codes (e.g., T1, MATH, V, G1) across sheets so references link unambiguously."},
                {"Import modes", "Default mode is Create-only. Enable Create & Update only when you explicitly want to update existing records."},
                {"Principal account", "Teacher code PRINCIPAL updates only the principal's teaching profile; login credentials are never modified."},
                {"Sample contents", sample ? "44 teachers (incl. principal), 22 classes (V–X), 13 subjects, 264 assignments, 1,096 weekly periods, 7 double blocks, 8 locked periods." : "Blank template — add your school's data starting on row 3 of each sheet."}
        };
        for (int i = 0; i < lines.length; i++) {
            Row r = sh.createRow(i + 2);
            Cell a = r.createCell(0);
            a.setCellValue(lines[i][0]);
            a.setCellStyle(s.desc);
            Cell b = r.createCell(1);
            b.setCellValue(lines[i][1]);
            b.setCellStyle(s.body);
        }
    }

    private void writeHeaderAndDesc(Sheet sheet, List<ColumnFieldSpec> specs, Styles s) {
        Row hr = sheet.createRow(0);
        hr.setHeightInPoints(22);
        Row dr = sheet.createRow(1);
        dr.setHeightInPoints(28);
        for (int i = 0; i < specs.size(); i++) {
            ColumnFieldSpec spec = specs.get(i);
            Cell hc = hr.createCell(i);
            hc.setCellValue(spec.header());
            hc.setCellStyle(s.header);
            Cell dc = dr.createCell(i);
            dc.setCellValue((i == 0 ? "[DESC] " : "") + spec.description()
                    + (spec.example().isEmpty() ? "" : " (e.g., " + spec.example() + ")"));
            dc.setCellStyle(s.desc);
        }
        sheet.createFreezePane(0, 2);
    }

    private void addDropdowns(Sheet sheet, ImportSheetType type) {
        DataValidationHelper h = sheet.getDataValidationHelper();
        switch (type) {
            case CALENDAR -> {
                addList(sheet, h, 1, new String[]{"TRUE", "FALSE"});
                addList(sheet, h, 3, new String[]{"TEACHING", "ASSEMBLY", "RECESS", "LUNCH", "BLOCKED"});
            }
            case SUBJECTS -> addList(sheet, h, 2, new String[]{"CORE", "ELECTIVE", "PRACTICAL", "CO_CURRICULAR"});
            case TEACHERS -> {
                addList(sheet, h, 2, new String[]{"FULL_TIME", "PART_TIME", "VISITING"});
                addList(sheet, h, 3, new String[]{"TRUE", "FALSE"});
                addList(sheet, h, 4, new String[]{"ACTIVE", "INACTIVE"});
            }
            case WORKLOAD -> addList(sheet, h, 1, new String[]{"TRUE", "FALSE"});
            case AVAILABILITY -> addList(sheet, h, 3, new String[]{"UNAVAILABLE", "PREFERRED", "AVOID", "ADMIN_FREE"});
            default -> {
            }
        }
    }

    private static void addList(Sheet sheet, DataValidationHelper h, int colIdx, String[] values) {
        DataValidationConstraint c = h.createExplicitListConstraint(values);
        CellRangeAddressList range = new CellRangeAddressList(2, 500, colIdx, colIdx);
        DataValidation dv = h.createValidation(c, range);
        dv.setShowErrorBox(true);
        sheet.addValidationData(dv);
    }

    private void populateSampleRows(Sheet sh, ImportSheetType type) {
        int r = 2;
        switch (type) {
            case CALENDAR -> {
                for (int dow = 1; dow <= 6; dow++) {
                    int periods = dow == 5 ? 5 : 9;
                    boolean asm = dow != 5;
                    int seq = 1;
                    int min = 8 * 60;
                    if (asm) {
                        writeRow(sh, r++, dow, "TRUE", seq++, "ASSEMBLY", "Assembly", fmt(min), fmt(min + 15));
                        min += 15;
                    }
                    for (int p = 1; p <= periods; p++) {
                        writeRow(sh, r++, dow, "TRUE", seq++, "TEACHING", "P" + p, fmt(min), fmt(min + 40));
                        min += 40;
                        if (p == 3) {
                            writeRow(sh, r++, dow, "TRUE", seq++, "RECESS", "Short Recess", fmt(min), fmt(min + 15));
                            min += 15;
                        }
                    }
                }
                writeRow(sh, r, 7, "FALSE", 1, "BLOCKED", "Sunday", "08:00", "08:40");
            }
            case STANDARDS -> {
                for (int i = 0; i < STD_CODES.length; i++) writeRow(sh, r++, STD_CODES[i], STD_CODES[i], i + 1);
            }
            case DIVISIONS -> {
                for (int i = 0; i < STD_CODES.length; i++) {
                    for (int d = 1; d <= DIV_COUNTS[i]; d++) writeRow(sh, r++, STD_CODES[i], "G" + d, "G" + d);
                }
            }
            case SUBJECTS -> {
                for (int j = 0; j < SUBJ_CODES.length; j++) writeRow(sh, r++, SUBJ_CODES[j], SUBJ_NAMES[j], SUBJ_CATS[j], SUBJ_COLORS[j]);
            }
            case TEACHERS -> {
                writeRow(sh, r++, "PRINCIPAL", "Dr. Meera Kulkarni", "FULL_TIME", "TRUE", "ACTIVE");
                for (int t = 1; t < 44; t++) writeRow(sh, r++, "T" + t, "Faculty T" + t, "FULL_TIME", "FALSE", "ACTIVE");
            }
            case WORKLOAD -> {
                writeRow(sh, r++, "PRINCIPAL", "TRUE", 2, 7, 0, 2, "");
                for (int t = 1; t < 44; t++) writeRow(sh, r++, "T" + t, "TRUE", 6, 33, 0, 4, "");
            }
            case CURRICULUM -> {
                for (int i = 0; i < STD_CODES.length; i++) {
                    for (int j = 0; j < SUBJ_CODES.length; j++) {
                        int w = REQS[i][j];
                        if (w == 0) continue;
                        int dbl = (j == 12) ? 1 : 0;
                        int sgl = w - 2 * dbl;
                        writeRow(sh, r++, STD_CODES[i], "", SUBJ_CODES[j], w, sgl, dbl, 2, 1);
                    }
                }
            }
            case ELIGIBILITY -> {
                for (int j = 0; j < SUBJ_CODES.length; j++) {
                    writeRow(sh, r++, "PRINCIPAL", SUBJ_CODES[j], "");
                }
                for (int t = 1; t < 44; t++) {
                    for (int j = 0; j < SUBJ_CODES.length; j++) {
                        writeRow(sh, r++, "T" + t, SUBJ_CODES[j], "");
                    }
                }
            }
            case ASSIGNMENTS -> {
                int[] rem = new int[44];
                rem[0] = 7;
                for (int k = 1; k < 44; k++) rem[k] = 30;
                for (int i = 0; i < STD_CODES.length; i++) {
                    for (int d = 1; d <= DIV_COUNTS[i]; d++) {
                        for (int j = 0; j < SUBJ_CODES.length; j++) {
                            int w = REQS[i][j];
                            if (w == 0) continue;
                            int chosen = -1;
                            int best = -1;
                            for (int k = 0; k < 44; k++) {
                                if (rem[k] >= w && rem[k] > best) {
                                    best = rem[k];
                                    chosen = k;
                                }
                            }
                            rem[chosen] -= w;
                            String tc = chosen == 0 ? "PRINCIPAL" : "T" + chosen;
                            writeRow(sh, r++, STD_CODES[i], "G" + d, SUBJ_CODES[j], tc);
                        }
                    }
                }
            }
            case LOCKED_LESSONS -> {
                // Compute identical greedy allocation to lock 4 singles + 2 doubles = 8 periods safely
                int[] rem = new int[44];
                rem[0] = 7;
                for (int k = 1; k < 44; k++) rem[k] = 30;
                java.util.Set<String> usedCls = new java.util.HashSet<>();
                java.util.Set<String> usedTch = new java.util.HashSet<>();
                int ls = 0;
                int ld = 0;
                for (int i = 0; i < STD_CODES.length; i++) {
                    for (int d = 1; d <= DIV_COUNTS[i]; d++) {
                        String cls = STD_CODES[i] + ":G" + d;
                        for (int j = 0; j < SUBJ_CODES.length; j++) {
                            int w = REQS[i][j];
                            if (w == 0) continue;
                            int chosen = -1;
                            int best = -1;
                            for (int k = 0; k < 44; k++) {
                                if (rem[k] >= w && rem[k] > best) {
                                    best = rem[k];
                                    chosen = k;
                                }
                            }
                            rem[chosen] -= w;
                            String tc = chosen == 0 ? "PRINCIPAL" : "T" + chosen;
                            if (j == 0 && ls < 4 && !usedCls.contains(cls) && !usedTch.contains(tc)) {
                                writeRow(sh, r++, STD_CODES[i], "G" + d, SUBJ_CODES[j], tc, ls + 1, 1, 1, "Fixed single " + (ls + 1));
                                usedCls.add(cls);
                                usedTch.add(tc);
                                ls++;
                            } else if (j == 12 && ld < 2 && !usedCls.contains(cls) && !usedTch.contains(tc)) {
                                writeRow(sh, r++, STD_CODES[i], "G" + d, SUBJ_CODES[j], tc, ld + 1, 4, 2, "Fixed lab double " + (ld + 1));
                                usedCls.add(cls);
                                usedTch.add(tc);
                                ld++;
                            }
                        }
                    }
                }
            }
            case AVAILABILITY -> {
                // Intentionally empty in Canonical Fixture A
            }
        }
    }

    private static void writeRow(Sheet sh, int rowIdx, Object... vals) {
        Row row = sh.createRow(rowIdx);
        for (int i = 0; i < vals.length; i++) {
            row.createCell(i).setCellValue(vals[i] == null ? "" : String.valueOf(vals[i]));
        }
    }

    private static String fmt(int mins) {
        return String.format("%02d:%02d", mins / 60, mins % 60);
    }

    private static void autoSize(Sheet sh, int cols) {
        for (int i = 0; i < cols; i++) {
            sh.setColumnWidth(i, Math.min(38, Math.max(16, 20)) * 256);
        }
    }

    private static final class Styles {
        final CellStyle header;
        final CellStyle desc;
        final CellStyle body;
        final CellStyle errCell;

        Styles(XSSFWorkbook wb) {
            Font hf = wb.createFont();
            hf.setBold(true);
            hf.setColor(IndexedColors.WHITE.getIndex());
            hf.setFontHeightInPoints((short) 10);
            header = wb.createCellStyle();
            header.setFont(hf);
            header.setFillForegroundColor(new XSSFColor(NAVY, null));
            header.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            header.setAlignment(HorizontalAlignment.LEFT);
            header.setVerticalAlignment(VerticalAlignment.CENTER);
            header.setBorderBottom(BorderStyle.THIN);

            Font df = wb.createFont();
            df.setItalic(true);
            df.setFontHeightInPoints((short) 9);
            desc = wb.createCellStyle();
            desc.setFont(df);
            desc.setFillForegroundColor(new XSSFColor(DESC_BG, null));
            desc.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            desc.setWrapText(true);
            desc.setVerticalAlignment(VerticalAlignment.CENTER);

            body = wb.createCellStyle();
            body.setWrapText(true);
            body.setVerticalAlignment(VerticalAlignment.TOP);

            errCell = wb.createCellStyle();
            errCell.setFillForegroundColor(new XSSFColor(ERR_BG, null));
            errCell.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            errCell.setWrapText(true);
            errCell.setVerticalAlignment(VerticalAlignment.TOP);
        }
    }
}
