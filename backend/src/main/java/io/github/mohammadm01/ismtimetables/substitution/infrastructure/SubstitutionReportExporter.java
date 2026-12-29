package io.github.mohammadm01.ismtimetables.substitution.infrastructure;

import io.github.mohammadm01.ismtimetables.reporting.domain.ReportSanitizers;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.MonthlyWorkloadRow;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.SubstitutionAssignmentView;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.SubstitutionPlanView;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.StringReader;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import javax.xml.transform.Result;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.sax.SAXResult;
import javax.xml.transform.stream.StreamSource;
import org.apache.fop.apps.Fop;
import org.apache.fop.apps.FopFactory;
import org.apache.fop.apps.MimeConstants;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * Generates distributed substitution Excel (Apache POI) and PDF (Apache FOP) reports.
 * Private absence notes and absence categories are STRICTLY EXCLUDED from all outputs.
 */
@Component
public class SubstitutionReportExporter {

    private static final byte[] NAVY = {(byte) 0x0B, (byte) 0x12, (byte) 0x20};
    private volatile FopFactory fopFactory;

    private FopFactory fopFactory() {
        FopFactory local = fopFactory;
        if (local == null) {
            synchronized (this) {
                local = fopFactory;
                if (local == null) {
                    try {
                        java.nio.file.Path fontDir = java.nio.file.Files.createTempDirectory("ism-sub-fop-");
                        fontDir.toFile().deleteOnExit();
                        for (String name : new String[]{"NotoSans-Regular.ttf", "NotoSans-Bold.ttf"}) {
                            java.nio.file.Path target = fontDir.resolve(name);
                            try (java.io.InputStream is = SubstitutionReportExporter.class.getResourceAsStream("/fonts/" + name)) {
                                if (is == null) throw new IOException("Missing font: " + name);
                                java.nio.file.Files.copy(is, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                            }
                            target.toFile().deleteOnExit();
                        }
                        String cfg = """
                                <?xml version="1.0" encoding="UTF-8"?>
                                <fop version="1.0">
                                  <use-cache>false</use-cache>
                                  <renderers>
                                    <renderer mime="application/pdf">
                                      <fonts>
                                        <font embed-url="%s" embedding-mode="subset">
                                          <font-triplet name="NotoSans" style="normal" weight="normal"/>
                                        </font>
                                        <font embed-url="%s" embedding-mode="subset">
                                          <font-triplet name="NotoSans" style="normal" weight="bold"/>
                                        </font>
                                      </fonts>
                                    </renderer>
                                  </renderers>
                                </fop>
                                """.formatted(
                                fontDir.resolve("NotoSans-Regular.ttf").toUri(),
                                fontDir.resolve("NotoSans-Bold.ttf").toUri()
                        );
                        local = new org.apache.fop.apps.FopConfParser(
                                new java.io.ByteArrayInputStream(cfg.getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                                fontDir.toUri()
                        ).getFopFactoryBuilder().build();
                        fopFactory = local;
                    } catch (Exception ex) {
                        throw new IllegalStateException("Could not initialize Apache FOP for substitution reports", ex);
                    }
                }
            }
        }
        return local;
    }

    public byte[] exportDailyXlsx(String schoolName, SubstitutionPlanView plan, List<MonthlyWorkloadRow> monthly) throws IOException {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream(32_768)) {
            CellStyle hdr = headerStyle(wb);
            CellStyle body = wb.createCellStyle();
            body.setWrapText(true);

            // 1. Daily Substitution Register
            Sheet reg = wb.createSheet("Daily Register");
            writeHeader(reg, hdr, new String[]{"Period", "Class", "Subject", "Original Teacher", "Substitute Teacher", "Status", "Source", "Reason"});
            int r = 1;
            for (SubstitutionAssignmentView a : plan.assignments()) {
                writeRow(reg, body, r++,
                        a.slotLabel(),
                        a.classLabel(),
                        a.subjectCode() + " - " + a.subjectName(),
                        a.originalTeacherName(),
                        a.substituteTeacherName() == null ? "UNCOVERED" : a.substituteTeacherName(),
                        a.status().name(),
                        a.source().name(),
                        a.explanation());
            }
            sizeCols(reg, 8);

            // 2. Uncovered Lessons
            Sheet unc = wb.createSheet("Uncovered Lessons");
            writeHeader(unc, hdr, new String[]{"Period", "Class", "Subject", "Original Teacher", "Explanation"});
            r = 1;
            for (SubstitutionAssignmentView a : plan.assignments()) {
                if (a.substituteTeacherName() == null) {
                    writeRow(unc, body, r++, a.slotLabel(), a.classLabel(), a.subjectCode(), a.originalTeacherName(), a.explanation());
                }
            }
            sizeCols(unc, 5);

            // 3. Substitute Teacher Schedule (grouped)
            Sheet subSh = wb.createSheet("Substitute Schedules");
            writeHeader(subSh, hdr, new String[]{"Substitute Teacher", "Period", "Class", "Subject", "Covering For"});
            Map<String, List<SubstitutionAssignmentView>> bySub = plan.assignments().stream()
                    .filter(a -> a.substituteTeacherName() != null)
                    .collect(Collectors.groupingBy(SubstitutionAssignmentView::substituteTeacherName, TreeMap::new, Collectors.toList()));
            r = 1;
            for (var e : bySub.entrySet()) {
                e.getValue().sort(Comparator.comparingInt(SubstitutionAssignmentView::teachingSequenceNo));
                for (SubstitutionAssignmentView a : e.getValue()) {
                    writeRow(subSh, body, r++, e.getKey(), a.slotLabel(), a.classLabel(), a.subjectCode(), a.originalTeacherName());
                }
            }
            sizeCols(subSh, 5);

            // 4. Affected Class Schedule
            Sheet clsSh = wb.createSheet("Affected Classes");
            writeHeader(clsSh, hdr, new String[]{"Class", "Period", "Subject", "Original Teacher", "Substitute Teacher"});
            Map<String, List<SubstitutionAssignmentView>> byCls = plan.assignments().stream()
                    .collect(Collectors.groupingBy(SubstitutionAssignmentView::classLabel, TreeMap::new, Collectors.toList()));
            r = 1;
            for (var e : byCls.entrySet()) {
                e.getValue().sort(Comparator.comparingInt(SubstitutionAssignmentView::teachingSequenceNo));
                for (SubstitutionAssignmentView a : e.getValue()) {
                    writeRow(clsSh, body, r++, e.getKey(), a.slotLabel(), a.subjectCode(), a.originalTeacherName(),
                            a.substituteTeacherName() == null ? "UNCOVERED" : a.substituteTeacherName());
                }
            }
            sizeCols(clsSh, 5);

            // 5. Monthly Substitution Workload
            Sheet mSh = wb.createSheet("Monthly Workload");
            writeHeader(mSh, hdr, new String[]{"Teacher Code", "Teacher Name", "Confirmed Periods", "Days Covered"});
            r = 1;
            for (MonthlyWorkloadRow mw : monthly) {
                writeRow(mSh, body, r++, mw.teacherCode() == null ? "" : mw.teacherCode(), mw.teacherName(),
                        String.valueOf(mw.confirmedPeriods()), String.valueOf(mw.totalDaysCovered()));
            }
            sizeCols(mSh, 4);

            wb.write(out);
            return out.toByteArray();
        }
    }

    public byte[] exportDailyPdf(String schoolName, SubstitutionPlanView plan) {
        StringBuilder fo = new StringBuilder(8192);
        fo.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>")
                .append("<fo:root xmlns:fo=\"http://www.w3.org/1999/XSL/Format\">")
                .append("<fo:layout-master-set>")
                .append("<fo:simple-page-master master-name=\"a4\" page-width=\"297mm\" page-height=\"210mm\" margin=\"12mm\">")
                .append("<fo:region-body margin-top=\"14mm\" margin-bottom=\"10mm\"/>")
                .append("<fo:region-before extent=\"12mm\"/>")
                .append("</fo:simple-page-master></fo:layout-master-set>")
                .append("<fo:page-sequence master-reference=\"a4\" font-family=\"NotoSans\">")
                .append("<fo:static-content flow-name=\"xsl-region-before\">")
                .append("<fo:block font-size=\"11pt\" font-weight=\"bold\" color=\"#0B1220\">")
                .append(esc(schoolName)).append(" — Daily Substitution Register (").append(plan.planDate()).append(")")
                .append("</fo:block>")
                .append("<fo:block font-size=\"8pt\" color=\"#475569\">")
                .append("Status: ").append(plan.status()).append(" · Affected: ").append(plan.totalAffectedPeriods())
                .append(" · Covered: ").append(plan.coveredPeriods()).append(" · Uncovered: ").append(plan.uncoveredPeriods())
                .append(" · Private absence details omitted.")
                .append("</fo:block></fo:static-content>")
                .append("<fo:flow flow-name=\"xsl-region-body\">")
                .append("<fo:table table-layout=\"fixed\" width=\"100%\" border=\"0.5pt solid #CBD5E1\" font-size=\"8pt\">")
                .append("<fo:table-column column-width=\"16mm\"/>")
                .append("<fo:table-column column-width=\"20mm\"/>")
                .append("<fo:table-column column-width=\"28mm\"/>")
                .append("<fo:table-column column-width=\"46mm\"/>")
                .append("<fo:table-column column-width=\"46mm\"/>")
                .append("<fo:table-column column-width=\"24mm\"/>")
                .append("<fo:table-column column-width=\"93mm\"/>")
                .append("<fo:table-header><fo:table-row background-color=\"#0B1220\" color=\"#FFFFFF\" font-weight=\"bold\">");
        for (String h : new String[]{"Period", "Class", "Subject", "Original Teacher", "Substitute Teacher", "Status", "Notes"}) {
            fo.append("<fo:table-cell padding=\"2mm\"><fo:block>").append(h).append("</fo:block></fo:table-cell>");
        }
        fo.append("</fo:table-row></fo:table-header><fo:table-body>");
        for (SubstitutionAssignmentView a : plan.assignments()) {
            fo.append("<fo:table-row border-bottom=\"0.4pt solid #E2E8F0\">");
            String sub = a.substituteTeacherName() == null ? "UNCOVERED" : a.substituteTeacherName();
            String[] cols = {a.slotLabel(), a.classLabel(), a.subjectCode(), a.originalTeacherName(), sub, a.status().name(), a.explanation()};
            for (String c : cols) {
                fo.append("<fo:table-cell padding=\"1.8mm\"><fo:block>").append(esc(c)).append("</fo:block></fo:table-cell>");
            }
            fo.append("</fo:table-row>");
        }
        fo.append("</fo:table-body></fo:table></fo:flow></fo:page-sequence></fo:root>");

        try (ByteArrayOutputStream out = new ByteArrayOutputStream(32_768)) {
            Fop fop = fopFactory().newFop(MimeConstants.MIME_PDF, out);
            Transformer t = TransformerFactory.newInstance().newTransformer();
            Result res = new SAXResult(fop.getDefaultHandler());
            t.transform(new StreamSource(new StringReader(fo.toString())), res);
            return out.toByteArray();
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to render substitution PDF", ex);
        }
    }

    private static CellStyle headerStyle(XSSFWorkbook wb) {
        Font f = wb.createFont();
        f.setBold(true);
        f.setColor(IndexedColors.WHITE.getIndex());
        CellStyle st = wb.createCellStyle();
        st.setFont(f);
        st.setFillForegroundColor(new XSSFColor(NAVY, null));
        st.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        st.setBorderBottom(BorderStyle.THIN);
        return st;
    }

    private static void writeHeader(Sheet sh, CellStyle st, String[] headers) {
        Row row = sh.createRow(0);
        for (int i = 0; i < headers.length; i++) {
            Cell c = row.createCell(i);
            c.setCellValue(headers[i]);
            c.setCellStyle(st);
        }
        sh.createFreezePane(0, 1);
    }

    private static void writeRow(Sheet sh, CellStyle st, int rIdx, String... vals) {
        Row row = sh.createRow(rIdx);
        for (int i = 0; i < vals.length; i++) {
            Cell c = row.createCell(i);
            c.setCellValue(ReportSanitizers.safeExcelText(vals[i]));
            c.setCellStyle(st);
        }
    }

    private static void sizeCols(Sheet sh, int cols) {
        for (int i = 0; i < cols; i++) {
            sh.setColumnWidth(i, (i == cols - 1 ? 36 : 20) * 256);
        }
    }

    private static String esc(String raw) {
        return ReportSanitizers.escapeXml(raw == null ? "" : raw);
    }
}
