package io.github.mohammadm01.ismtimetables.reporting.infrastructure;

import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.BellScheduleDay;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.BellScheduleSlot;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.CellState;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.ClassScheduleTable;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.ColorMode;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.ExportScope;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.PageSize;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.QualityPenaltyRow;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.ReportCell;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.ReportDay;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.ReportRow;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.SubjectAllocationRow;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.TeacherScheduleTable;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.TimetableReportModel;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportSanitizers;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import javax.xml.XMLConstants;
import javax.xml.transform.Result;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.sax.SAXResult;
import javax.xml.transform.stream.StreamSource;
import org.apache.fop.apps.FOUserAgent;
import org.apache.fop.apps.Fop;
import org.apache.fop.apps.FopFactory;
import org.apache.fop.apps.FopFactoryBuilder;
import org.apache.fop.apps.MimeConstants;
import org.apache.xmlgraphics.io.Resource;
import org.apache.xmlgraphics.io.ResourceResolver;
import org.springframework.stereotype.Component;

/**
 * Production Apache FOP 2.11 PDF renderer (Apache 2.0) with embedded SIL OFL 1.1
 * {@code NotoSans} and {@code NotoSansDevanagari} static TrueType fonts.
 * <p>
 * Explicitly routes Devanagari codepoint runs to {@code NotoSansDevanagari} with
 * {@code language="hi"} so FOP's built-in {@code DevanagariScriptProcessor} performs
 * OpenType GSUB/GPOS complex-script shaping (matras, conjuncts, reordering) without
 * any native binary dependency.
 */
@Component
public class PdfReportRenderer {

    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
            .withZone(ZoneId.of("Asia/Kolkata"));

    private static final String[] BUNDLED_FONTS = {
            "NotoSans-Regular.ttf",
            "NotoSans-Bold.ttf",
            "NotoSansDevanagari-Regular.ttf",
            "NotoSansDevanagari-Bold.ttf"
    };

    private volatile FopFactory fopFactory;

    private FopFactory getFopFactory() {
        FopFactory local = fopFactory;
        if (local == null) {
            synchronized (this) {
                local = fopFactory;
                if (local == null) {
                    local = buildFopFactory();
                    fopFactory = local;
                }
            }
        }
        return local;
    }

    private static FopFactory buildFopFactory() {
        try {
            java.nio.file.Path fontDir = java.nio.file.Files.createTempDirectory("ism-fop-fonts-");
            fontDir.toFile().deleteOnExit();
            for (String name : BUNDLED_FONTS) {
                java.nio.file.Path target = fontDir.resolve(name);
                try (InputStream is = PdfReportRenderer.class.getResourceAsStream("/fonts/" + name)) {
                    if (is == null) throw new IOException("Bundled font missing: /fonts/" + name);
                    java.nio.file.Files.copy(is, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
                target.toFile().deleteOnExit();
            }
            String configXml = """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <fop version="1.0">
                      <strict-configuration>false</strict-configuration>
                      <strict-validation>false</strict-validation>
                      <use-cache>false</use-cache>
                      <complex-scripts disabled="false"/>
                      <renderers>
                        <renderer mime="application/pdf">
                          <fonts>
                            <font embed-url="%s" embedding-mode="subset">
                              <font-triplet name="NotoSans" style="normal" weight="normal"/>
                            </font>
                            <font embed-url="%s" embedding-mode="subset">
                              <font-triplet name="NotoSans" style="normal" weight="bold"/>
                            </font>
                            <font embed-url="%s" embedding-mode="subset">
                              <font-triplet name="NotoSansDevanagari" style="normal" weight="normal"/>
                            </font>
                            <font embed-url="%s" embedding-mode="subset">
                              <font-triplet name="NotoSansDevanagari" style="normal" weight="bold"/>
                            </font>
                          </fonts>
                        </renderer>
                      </renderers>
                    </fop>
                    """.formatted(
                    fontDir.resolve("NotoSans-Regular.ttf").toUri().toString(),
                    fontDir.resolve("NotoSans-Bold.ttf").toUri().toString(),
                    fontDir.resolve("NotoSansDevanagari-Regular.ttf").toUri().toString(),
                    fontDir.resolve("NotoSansDevanagari-Bold.ttf").toUri().toString()
            );
            FopFactoryBuilder builder = new org.apache.fop.apps.FopConfParser(
                    new ByteArrayInputStream(configXml.getBytes(StandardCharsets.UTF_8)),
                    fontDir.toUri()
            ).getFopFactoryBuilder();
            builder.setComplexScriptFeatures(true);
            return builder.build();
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to initialize Apache FOP PDF engine.", ex);
        }
    }

    public byte[] render(
            TimetableReportModel model,
            ExportScope scope,
            PageSize pageSize,
            ColorMode colorMode,
            Set<UUID> selectedIds
    ) throws IOException {
        boolean mono = colorMode == ColorMode.MONOCHROME;
        String fo = buildXslFo(model, scope, pageSize, mono, selectedIds);
        try (ByteArrayOutputStream out = new ByteArrayOutputStream(65_536)) {
            FopFactory factory = getFopFactory();
            FOUserAgent agent = factory.newFOUserAgent();
            agent.setProducer("iSM Timetables (Apache FOP 2.11)");
            agent.setTitle(model.header().schoolName() + " — " + model.header().timetableName());
            agent.setAuthor("iSM Timetables");

            Fop fop = factory.newFop(MimeConstants.MIME_PDF, agent, out);
            TransformerFactory tf = TransformerFactory.newInstance();
            tf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            tf.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            tf.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
            Transformer transformer = tf.newTransformer();
            Result res = new SAXResult(fop.getDefaultHandler());
            transformer.transform(
                    new StreamSource(new ByteArrayInputStream(fo.getBytes(StandardCharsets.UTF_8))),
                    res
            );
            return out.toByteArray();
        } catch (Exception ex) {
            throw new IOException("PDF generation failed: " + ex.getMessage(), ex);
        }
    }

    private String buildXslFo(
            TimetableReportModel m,
            ExportScope scope,
            PageSize pageSize,
            boolean mono,
            Set<UUID> selectedIds
    ) {
        StringBuilder sb = new StringBuilder(65_536);
        Theme th = new Theme(mono);

        String portW = pageSize == PageSize.A3 ? "297mm" : "210mm";
        String portH = pageSize == PageSize.A3 ? "420mm" : "297mm";
        String landW = pageSize == PageSize.A3 ? "420mm" : "297mm";
        String landH = pageSize == PageSize.A3 ? "297mm" : "210mm";

        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<fo:root xmlns:fo=\"http://www.w3.org/1999/XSL/Format\" font-family=\"NotoSans\">\n");
        sb.append("<fo:layout-master-set>\n");
        sb.append(pageMaster("portrait", portW, portH, "12mm", "12mm", "11mm", "11mm"));
        sb.append(pageMaster("landscape", landW, landH, "11mm", "11mm", "10mm", "10mm"));
        sb.append("</fo:layout-master-set>\n");

        List<ClassScheduleTable> classes = filterClasses(m.classes(), scope, selectedIds);
        List<TeacherScheduleTable> teachers = filterTeachers(m.teachers(), scope, selectedIds);
        int daysPerChunk = 2;

        switch (scope) {
            case CLASS_SINGLE, STANDARD, ALL_CLASSES -> {
                for (ClassScheduleTable c : classes) appendClassPage(sb, m, c, th, "landscape");
            }
            case TEACHER_SINGLE, TEACHERS_MULTIPLE, ALL_TEACHERS -> {
                for (TeacherScheduleTable t : teachers) appendTeacherPage(sb, m, t, th, "landscape");
            }
            case CONSOLIDATED_CLASSES -> appendConsolidatedClassPages(sb, m, m.classes(), th, pageSize, daysPerChunk);
            case CONSOLIDATED_TEACHERS -> appendConsolidatedTeacherPages(sb, m, m.teachers(), th, pageSize, daysPerChunk);
            case WORKLOAD_REPORT -> appendAnalyticsPages(sb, m, th, "portrait");
            case COMPLETE_PACKAGE -> {
                appendCoverPage(sb, m, th, "portrait");
                if (!m.bellSchedule().isEmpty()) {
                    appendBellSchedulePage(sb, m, th, "landscape");
                }
                appendConsolidatedClassPages(sb, m, m.classes(), th, pageSize, daysPerChunk);
                appendConsolidatedTeacherPages(sb, m, m.teachers(), th, pageSize, daysPerChunk);
                for (ClassScheduleTable c : m.classes()) appendClassPage(sb, m, c, th, "landscape");
                for (TeacherScheduleTable t : m.teachers()) appendTeacherPage(sb, m, t, th, "landscape");
                appendAnalyticsPages(sb, m, th, "portrait");
            }
        }

        // Ensure page-count marker exists exactly once on the final page sequence
        int lastFlow = sb.lastIndexOf("</fo:flow>");
        if (lastFlow >= 0) {
            sb.insert(lastFlow, "<fo:block id=\"last-page-marker\"/>");
        }
        sb.append("</fo:root>\n");
        return sb.toString();
    }

    private static String pageMaster(String name, String w, String h, String mt, String mb, String ml, String mr) {
        return "<fo:simple-page-master master-name=\"" + name + "\" page-width=\"" + w + "\" page-height=\"" + h
                + "\" margin-top=\"" + mt + "\" margin-bottom=\"" + mb + "\" margin-left=\"" + ml + "\" margin-right=\"" + mr + "\">"
                + "<fo:region-body margin-top=\"2mm\" margin-bottom=\"9mm\"/>"
                + "<fo:region-after extent=\"7mm\"/>"
                + "</fo:simple-page-master>\n";
    }

    private void appendFooter(StringBuilder sb, TimetableReportModel m, Theme th) {
        sb.append("<fo:static-content flow-name=\"xsl-region-after\">");
        sb.append("<fo:table table-layout=\"fixed\" width=\"100%\" border-top=\"0.5pt solid ").append(th.border).append("\">");
        sb.append("<fo:table-column column-width=\"45%\"/>");
        sb.append("<fo:table-column column-width=\"30%\"/>");
        sb.append("<fo:table-column column-width=\"25%\"/>");
        sb.append("<fo:table-body><fo:table-row>");
        sb.append("<fo:table-cell padding-top=\"1.5mm\"><fo:block font-size=\"6.8pt\" color=\"").append(th.muted).append("\">")
                .append(foText(m.header().schoolName() + " · AY " + m.header().academicYearLabel()))
                .append("</fo:block></fo:table-cell>");
        sb.append("<fo:table-cell padding-top=\"1.5mm\" text-align=\"center\"><fo:block font-size=\"6.8pt\" color=\"").append(th.muted).append("\">")
                .append(foText(m.header().status() + (m.header().versionNumber() != null ? " v" + m.header().versionNumber() : "") + " · iSM Timetables"))
                .append("</fo:block></fo:table-cell>");
        sb.append("<fo:table-cell padding-top=\"1.5mm\" text-align=\"right\"><fo:block font-size=\"6.8pt\" color=\"").append(th.muted).append("\">")
                .append("Page <fo:page-number/> of <fo:page-number-citation ref-id=\"last-page-marker\"/>")
                .append("</fo:block></fo:table-cell>");
        sb.append("</fo:table-row></fo:table-body></fo:table></fo:static-content>\n");
    }

    private void appendCoverPage(StringBuilder sb, TimetableReportModel m, Theme th, String master) {
        sb.append("<fo:page-sequence master-reference=\"").append(master).append("\">\n");
        appendFooter(sb, m, th);
        sb.append("<fo:flow flow-name=\"xsl-region-body\">\n");

        sb.append("<fo:block background-color=\"").append(th.primary).append("\" color=\"#FFFFFF\" padding=\"8mm 7mm\" margin-bottom=\"6mm\">");
        sb.append("<fo:block font-size=\"18pt\" font-weight=\"bold\">").append(foText(m.header().schoolName())).append("</fo:block>");
        sb.append("<fo:block font-size=\"11pt\" margin-top=\"2mm\">").append(foText("Complete School Timetable Package — Academic Year " + m.header().academicYearLabel())).append("</fo:block>");
        if (m.header().schoolAddress() != null && !m.header().schoolAddress().isBlank()) {
            sb.append("<fo:block font-size=\"8.5pt\" margin-top=\"1.5mm\">").append(foText(m.header().schoolAddress())).append("</fo:block>");
        }
        sb.append("</fo:block>\n");

        sb.append("<fo:table table-layout=\"fixed\" width=\"100%\" border-collapse=\"collapse\" margin-bottom=\"6mm\">");
        sb.append("<fo:table-column column-width=\"30%\"/><fo:table-column column-width=\"70%\"/>");
        sb.append("<fo:table-body>");
        kvRow(sb, th, "Timetable Version", (m.header().versionNumber() != null ? "v" + m.header().versionNumber() + " · " : "") + m.header().timetableName());
        kvRow(sb, th, "Status", m.header().status() + (m.header().stale() ? " (Configuration updated since snapshot)" : ""));
        kvRow(sb, th, "Rule Profile", m.header().ruleProfileName() + " (v" + m.header().ruleProfileVersion() + ")");
        kvRow(sb, th, "Configuration Revision", "Snapshot r" + m.header().snapshotConfigRevision() + " / Current r" + m.header().currentConfigRevision());
        kvRow(sb, th, "Exported At (IST)", TS_FMT.format(m.header().exportedAt()));
        kvRow(sb, th, "Published By", m.header().publishedByName() != null ? m.header().publishedByName() : "Not published yet");
        sb.append("</fo:table-body></fo:table>\n");

        sb.append("<fo:block font-size=\"11pt\" font-weight=\"bold\" color=\"").append(th.text).append("\" margin-bottom=\"2.5mm\">Scheduling Overview</fo:block>");
        sb.append("<fo:table table-layout=\"fixed\" width=\"100%\" border-collapse=\"collapse\" margin-bottom=\"8mm\">");
        sb.append("<fo:table-column column-width=\"25%\"/><fo:table-column column-width=\"25%\"/><fo:table-column column-width=\"25%\"/><fo:table-column column-width=\"25%\"/>");
        sb.append("<fo:table-body>");
        kpiRow(sb, th, "Classes", String.valueOf(m.stats().classCount()), "Teachers", m.stats().activeTeachingTeacherCount() + " / " + m.stats().teacherCount());
        kpiRow(sb, th, "Required Periods", String.valueOf(m.stats().totalRequiredPeriods()), "Occupied Periods", String.valueOf(m.stats().totalOccupiedPeriods()));
        kpiRow(sb, th, "Locked Periods", String.valueOf(m.stats().totalLockedPeriods()), "Double Blocks", m.stats().totalDoubleBlocks() + " (" + m.stats().totalDoublePeriods() + "P)");
        kpiRow(sb, th, "Teacher Free Slots", String.valueOf(m.stats().totalTeacherFreePeriods()), "Quality Penalty", m.header().qualityScore() != null ? String.valueOf(m.header().qualityScore()) : "—");
        kpiRow(sb, th, "Hard Violations", String.valueOf(m.stats().hardViolationCount()), "Principal Load",
                m.stats().principalTeachingEnabled() ? m.stats().principalWeeklyPeriods() + "/" + m.stats().principalMaxWeeklyPeriods() + " P" : "Disabled");
        sb.append("</fo:table-body></fo:table>\n");

        sb.append("<fo:block font-size=\"9pt\" color=\"").append(th.muted).append("\" margin-top=\"18mm\">");
        sb.append("Verified independent of solver internals. Original snapshot and metadata preserved immutably.");
        sb.append("</fo:block>");
        sb.append("<fo:table table-layout=\"fixed\" width=\"100%\" margin-top=\"18mm\">");
        sb.append("<fo:table-column column-width=\"50%\"/><fo:table-column column-width=\"50%\"/>");
        sb.append("<fo:table-body><fo:table-row>");
        sb.append("<fo:table-cell><fo:block font-size=\"9pt\" border-top=\"0.6pt solid ").append(th.text).append("\" padding-top=\"2mm\" margin-right=\"15mm\">Principal Signature</fo:block></fo:table-cell>");
        sb.append("<fo:table-cell><fo:block font-size=\"9pt\" border-top=\"0.6pt solid ").append(th.text).append("\" padding-top=\"2mm\" margin-left=\"15mm\">Date &amp; School Seal</fo:block></fo:table-cell>");
        sb.append("</fo:table-row></fo:table-body></fo:table>");
        sb.append("</fo:flow></fo:page-sequence>\n");
    }

    private void appendClassPage(StringBuilder sb, TimetableReportModel m, ClassScheduleTable c, Theme th, String master) {
        sb.append("<fo:page-sequence master-reference=\"").append(master).append("\">\n");
        appendFooter(sb, m, th);
        sb.append("<fo:flow flow-name=\"xsl-region-body\">\n");
        appendSheetBanner(sb, m, th,
                "Class Timetable — " + c.displayName(),
                "Periods: " + c.occupiedPeriods() + "/" + c.requiredPeriods()
                        + " (Cap " + c.weeklyCapacity() + ", Unused " + c.unusedPeriods()
                        + ", Locked " + c.lockedPeriods() + ", Doubles " + c.doubleBlocks() + ")");

        int nDays = m.workingDays().size();
        double timeW = 13.0;
        double dayW = (100.0 - timeW) / Math.max(1, nDays);

        sb.append("<fo:table table-layout=\"fixed\" width=\"100%\" border-collapse=\"collapse\">");
        sb.append("<fo:table-column column-width=\"").append(timeW).append("%\"/>");
        for (int i = 0; i < nDays; i++) sb.append("<fo:table-column column-width=\"").append(String.format("%.2f", dayW)).append("%\"/>");

        sb.append("<fo:table-header><fo:table-row>");
        thCell(sb, th, "Period / Time");
        for (ReportDay d : m.workingDays()) {
            String win = dayWindow(m, d.dayOfWeek());
            thCell(sb, th, d.dayName() + " (" + c.dailyOccupied().getOrDefault(d.dayOfWeek(), 0) + "P)"
                    + (win.isEmpty() ? "" : "\n" + win));
        }
        sb.append("</fo:table-row></fo:table-header>");

        sb.append("<fo:table-body>");
        for (int ri = 0; ri < m.unifiedRows().size(); ri++) {
            ReportRow rr = m.unifiedRows().get(ri);
            List<ReportCell> cells = c.rows().get(ri);
            if (rr.separator()) {
                renderSeparatorRow(sb, th, rr, cells, nDays);
                continue;
            }
            sb.append("<fo:table-row keep-together.within-page=\"always\" height=\"12.5mm\">");
            sb.append("<fo:table-cell background-color=\"").append(th.periodBg).append("\" border=\"0.5pt solid ").append(th.border)
                    .append("\" padding=\"1.2mm\" display-align=\"center\" text-align=\"center\">");
            sb.append("<fo:block font-size=\"7.5pt\" font-weight=\"bold\">").append(foText(rr.label())).append("</fo:block>");
            sb.append("<fo:block font-size=\"5.8pt\" color=\"").append(th.muted).append("\">")
                    .append(foText(rr.variesByDay() ? "By day" : rr.timeRange())).append("</fo:block>");
            sb.append("</fo:table-cell>");

            for (ReportCell rc : cells) {
                renderDetailCell(sb, th, rc, rr.variesByDay());
            }
            sb.append("</fo:table-row>\n");
        }
        sb.append("</fo:table-body></fo:table>\n");

        appendSignatureStrip(sb, th, m.header().status());
        sb.append("</fo:flow></fo:page-sequence>\n");
    }

    private void appendTeacherPage(StringBuilder sb, TimetableReportModel m, TeacherScheduleTable t, Theme th, String master) {
        sb.append("<fo:page-sequence master-reference=\"").append(master).append("\">\n");
        appendFooter(sb, m, th);
        sb.append("<fo:flow flow-name=\"xsl-region-body\">\n");
        appendSheetBanner(sb, m, th,
                t.displayName() + " (" + t.teacherCode() + ")" + (t.principalProfile() ? " — Principal" : ""),
                "Weekly: " + t.occupiedPeriods() + "/" + t.maxWeeklyPeriods() + "P · Free: " + t.freePeriods()
                        + " · Unavailable: " + t.unavailablePeriods() + " · Max/day: " + t.maxDailyPeriods());

        int nDays = m.workingDays().size();
        double timeW = 13.0;
        double dayW = (100.0 - timeW) / Math.max(1, nDays);

        sb.append("<fo:table table-layout=\"fixed\" width=\"100%\" border-collapse=\"collapse\">");
        sb.append("<fo:table-column column-width=\"").append(timeW).append("%\"/>");
        for (int i = 0; i < nDays; i++) sb.append("<fo:table-column column-width=\"").append(String.format("%.2f", dayW)).append("%\"/>");

        sb.append("<fo:table-header><fo:table-row>");
        thCell(sb, th, "Period / Time");
        for (ReportDay d : m.workingDays()) {
            String win = dayWindow(m, d.dayOfWeek());
            thCell(sb, th, d.dayName() + " (" + t.dailyOccupied().getOrDefault(d.dayOfWeek(), 0) + "T / "
                    + t.dailyFree().getOrDefault(d.dayOfWeek(), 0) + "F)" + (win.isEmpty() ? "" : "\n" + win));
        }
        sb.append("</fo:table-row></fo:table-header>");

        sb.append("<fo:table-body>");
        for (int ri = 0; ri < m.unifiedRows().size(); ri++) {
            ReportRow rr = m.unifiedRows().get(ri);
            List<ReportCell> cells = t.rows().get(ri);
            if (rr.separator()) {
                renderSeparatorRow(sb, th, rr, cells, nDays);
                continue;
            }
            sb.append("<fo:table-row keep-together.within-page=\"always\" height=\"12.5mm\">");
            sb.append("<fo:table-cell background-color=\"").append(th.periodBg).append("\" border=\"0.5pt solid ").append(th.border)
                    .append("\" padding=\"1.2mm\" display-align=\"center\" text-align=\"center\">");
            sb.append("<fo:block font-size=\"7.5pt\" font-weight=\"bold\">").append(foText(rr.label())).append("</fo:block>");
            sb.append("<fo:block font-size=\"5.8pt\" color=\"").append(th.muted).append("\">")
                    .append(foText(rr.variesByDay() ? "By day" : rr.timeRange())).append("</fo:block>");
            sb.append("</fo:table-cell>");

            for (ReportCell rc : cells) {
                renderDetailCell(sb, th, rc, rr.variesByDay());
            }
            sb.append("</fo:table-row>\n");
        }
        sb.append("</fo:table-body></fo:table>\n");
        appendSignatureStrip(sb, th, m.header().status());
        sb.append("</fo:flow></fo:page-sequence>\n");
    }

    private void appendConsolidatedClassPages(
            StringBuilder sb, TimetableReportModel m, List<ClassScheduleTable> classes, Theme th, PageSize pageSize, int daysPerChunk
    ) {
        boolean isA3 = pageSize == PageSize.A3;
        int rowsPerPage = isA3 ? 22 : 22;
        String idFont = isA3 ? "8.2pt" : "6.4pt";
        String hdrFont = isA3 ? "8.5pt" : "7.0pt";
        String subHdrFont = isA3 ? "7.4pt" : "6.0pt";
        String cellLine1 = isA3 ? "7.8pt" : "5.4pt";
        String cellLine2 = isA3 ? "6.8pt" : "4.7pt";
        String rowHeight = isA3 ? "7.4mm" : "6.0mm";

        for (int start = 0; start < m.workingDays().size(); start += daysPerChunk) {
            int end = Math.min(m.workingDays().size(), start + daysPerChunk);
            List<ReportDay> chunkDays = m.workingDays().subList(start, end);
            List<int[]> cols = new ArrayList<>();
            java.util.Set<Integer> dayBreakCol = new java.util.HashSet<>();
            for (int di = start; di < end; di++) {
                if (di > start) dayBreakCol.add(cols.size());
                ReportDay d = m.workingDays().get(di);
                for (int ri = 0; ri < m.unifiedRows().size(); ri++) {
                    ReportRow rr = m.unifiedRows().get(ri);
                    if (!rr.separator() && rr.teachingSequenceNo() != null && rr.teachingSequenceNo() <= d.teachingPeriodCount()) {
                        cols.add(new int[]{di, ri});
                    }
                }
            }
            for (int rStart = 0; rStart < classes.size(); rStart += rowsPerPage) {
                int rEnd = Math.min(classes.size(), rStart + rowsPerPage);
                List<ClassScheduleTable> pageClasses = classes.subList(rStart, rEnd);
                sb.append("<fo:page-sequence master-reference=\"landscape\">\n");
                appendFooter(sb, m, th);
                sb.append("<fo:flow flow-name=\"xsl-region-body\">\n");
                String range = chunkDays.get(0).dayName() + (chunkDays.size() > 1 ? " – " + chunkDays.get(chunkDays.size() - 1).dayName() : "");
                appendSheetBanner(sb, m, th, "Consolidated Class Timetable (" + range + ")",
                        classes.size() + " classes · Total occupied: " + m.stats().totalOccupiedPeriods() + " periods"
                                + (classes.size() > rowsPerPage ? " · Rows " + (rStart + 1) + "–" + rEnd : ""));

                double idW = isA3 ? 7.5 : 8.5;
                double pW = (100.0 - idW) / Math.max(1, cols.size());
                sb.append("<fo:table table-layout=\"fixed\" width=\"100%\" border-collapse=\"collapse\">");
                sb.append("<fo:table-column column-width=\"").append(idW).append("%\"/>");
                for (int i = 0; i < cols.size(); i++) sb.append("<fo:table-column column-width=\"").append(String.format("%.2f", pW)).append("%\"/>");

                sb.append("<fo:table-header><fo:table-row>");
                sb.append("<fo:table-cell number-rows-spanned=\"2\" background-color=\"").append(th.primary).append("\" color=\"#FFFFFF\" border=\"0.6pt solid ").append(th.border).append("\" display-align=\"center\" text-align=\"center\"><fo:block font-size=\"").append(hdrFont).append("\" font-weight=\"bold\">Class</fo:block></fo:table-cell>");
                for (int cd = 0; cd < chunkDays.size(); cd++) {
                    ReportDay d = chunkDays.get(cd);
                    String win = dayWindow(m, d.dayOfWeek());
                    String label = d.dayName() + (win.isEmpty() ? "" : " (" + win + ")");
                    sb.append("<fo:table-cell number-columns-spanned=\"").append(d.teachingPeriodCount()).append("\" background-color=\"").append(th.primary).append("\" color=\"#FFFFFF\" border=\"0.6pt solid ").append(th.border).append(cd > 0 ? "\" border-left=\"1.5pt solid #FFFFFF" : "").append("\" padding=\"1.1mm\" text-align=\"center\"><fo:block font-size=\"").append(hdrFont).append("\" font-weight=\"bold\">").append(foText(label)).append("</fo:block></fo:table-cell>");
                }
                sb.append("</fo:table-row><fo:table-row>");
                for (int k = 0; k < cols.size(); k++) {
                    ReportRow rr = m.unifiedRows().get(cols.get(k)[1]);
                    sb.append("<fo:table-cell background-color=\"").append(th.subHeaderBg).append("\" border=\"0.4pt solid ").append(th.border).append(dayBreakCol.contains(k) ? "\" border-left=\"1.4pt solid " + th.primary : "").append("\" padding=\"0.8mm\" text-align=\"center\"><fo:block font-size=\"").append(subHdrFont).append("\" font-weight=\"bold\">").append(foText(rr.label())).append("</fo:block></fo:table-cell>");
                }
                sb.append("</fo:table-row></fo:table-header><fo:table-body>");

                for (int ri = 0; ri < pageClasses.size(); ri++) {
                    ClassScheduleTable c = pageClasses.get(ri);
                    boolean alt = ri % 2 == 1;
                    sb.append("<fo:table-row keep-together.within-page=\"always\" height=\"").append(rowHeight).append("\">");
                    sb.append("<fo:table-cell background-color=\"").append(alt ? "#E2E8F0" : th.periodBg).append("\" border=\"0.45pt solid ").append(th.border).append("\" padding=\"0.9mm\" display-align=\"center\"><fo:block font-size=\"").append(idFont).append("\" font-weight=\"bold\">").append(foText(c.displayName())).append("</fo:block></fo:table-cell>");
                    for (int k = 0; k < cols.size(); k++) {
                        int[] dr = cols.get(k);
                        ReportCell rc = c.rows().get(dr[1]).get(dr[0]);
                        renderCompactCell(sb, th, rc, cellLine1, cellLine2, dayBreakCol.contains(k), alt);
                    }
                    sb.append("</fo:table-row>");
                }
                sb.append("</fo:table-body></fo:table>");
                appendCompactLegend(sb, th, "Unused = Open class slot   ·   N/A = Unavailable   ·   Bold bar = Locked / Double (2P)   ·   P1–P5 on Friday (short day)");
                sb.append("</fo:flow></fo:page-sequence>\n");
            }
        }
    }

    private void appendConsolidatedTeacherPages(
            StringBuilder sb, TimetableReportModel m, List<TeacherScheduleTable> teachers, Theme th, PageSize pageSize, int daysPerChunk
    ) {
        boolean isA3 = pageSize == PageSize.A3;
        int rowsPerPage = isA3 ? 22 : 22;
        String idFont = isA3 ? "7.8pt" : "6.0pt";
        String hdrFont = isA3 ? "8.5pt" : "7.0pt";
        String subHdrFont = isA3 ? "7.2pt" : "5.8pt";
        String cellLine1 = isA3 ? "7.6pt" : "5.3pt";
        String cellLine2 = isA3 ? "6.6pt" : "4.6pt";
        String rowHeight = isA3 ? "7.4mm" : "6.0mm";

        for (int start = 0; start < m.workingDays().size(); start += daysPerChunk) {
            int end = Math.min(m.workingDays().size(), start + daysPerChunk);
            List<ReportDay> chunkDays = m.workingDays().subList(start, end);
            List<int[]> cols = new ArrayList<>();
            java.util.Set<Integer> dayBreakCol = new java.util.HashSet<>();
            for (int di = start; di < end; di++) {
                if (di > start) dayBreakCol.add(cols.size());
                ReportDay d = m.workingDays().get(di);
                for (int ri = 0; ri < m.unifiedRows().size(); ri++) {
                    ReportRow rr = m.unifiedRows().get(ri);
                    if (!rr.separator() && rr.teachingSequenceNo() != null && rr.teachingSequenceNo() <= d.teachingPeriodCount()) {
                        cols.add(new int[]{di, ri});
                    }
                }
            }
            for (int rStart = 0; rStart < teachers.size(); rStart += rowsPerPage) {
                int rEnd = Math.min(teachers.size(), rStart + rowsPerPage);
                List<TeacherScheduleTable> pageTeachers = teachers.subList(rStart, rEnd);
                sb.append("<fo:page-sequence master-reference=\"landscape\">\n");
                appendFooter(sb, m, th);
                sb.append("<fo:flow flow-name=\"xsl-region-body\">\n");
                String range = chunkDays.get(0).dayName() + (chunkDays.size() > 1 ? " – " + chunkDays.get(chunkDays.size() - 1).dayName() : "");
                appendSheetBanner(sb, m, th, "Consolidated Teacher Timetable (" + range + ")",
                        teachers.size() + " teachers · Total occupied: " + m.stats().totalOccupiedPeriods() + " periods"
                                + " · Teachers " + (rStart + 1) + "–" + rEnd);

                double idW = isA3 ? 11.5 : 12.5;
                double loadW = isA3 ? 3.5 : 4.0;
                double pW = (100.0 - idW - loadW) / Math.max(1, cols.size());
                sb.append("<fo:table table-layout=\"fixed\" width=\"100%\" border-collapse=\"collapse\">");
                sb.append("<fo:table-column column-width=\"").append(idW).append("%\"/>");
                for (int i = 0; i < cols.size(); i++) sb.append("<fo:table-column column-width=\"").append(String.format("%.2f", pW)).append("%\"/>");
                sb.append("<fo:table-column column-width=\"").append(loadW).append("%\"/>");

                sb.append("<fo:table-header><fo:table-row>");
                sb.append("<fo:table-cell number-rows-spanned=\"2\" background-color=\"").append(th.primary).append("\" color=\"#FFFFFF\" border=\"0.6pt solid ").append(th.border).append("\" display-align=\"center\" text-align=\"center\"><fo:block font-size=\"").append(hdrFont).append("\" font-weight=\"bold\">Teacher</fo:block></fo:table-cell>");
                for (int cd = 0; cd < chunkDays.size(); cd++) {
                    ReportDay d = chunkDays.get(cd);
                    String win = dayWindow(m, d.dayOfWeek());
                    String label = d.dayName() + (win.isEmpty() ? "" : " (" + win + ")");
                    sb.append("<fo:table-cell number-columns-spanned=\"").append(d.teachingPeriodCount()).append("\" background-color=\"").append(th.primary).append("\" color=\"#FFFFFF\" border=\"0.6pt solid ").append(th.border).append(cd > 0 ? "\" border-left=\"1.5pt solid #FFFFFF" : "").append("\" padding=\"1.1mm\" text-align=\"center\"><fo:block font-size=\"").append(hdrFont).append("\" font-weight=\"bold\">").append(foText(label)).append("</fo:block></fo:table-cell>");
                }
                sb.append("<fo:table-cell number-rows-spanned=\"2\" background-color=\"").append(th.primary).append("\" color=\"#FFFFFF\" border=\"0.6pt solid ").append(th.border).append("\" display-align=\"center\" text-align=\"center\"><fo:block font-size=\"").append(subHdrFont).append("\" font-weight=\"bold\">Wk</fo:block></fo:table-cell>");
                sb.append("</fo:table-row><fo:table-row>");
                for (int k = 0; k < cols.size(); k++) {
                    ReportRow rr = m.unifiedRows().get(cols.get(k)[1]);
                    sb.append("<fo:table-cell background-color=\"").append(th.subHeaderBg).append("\" border=\"0.4pt solid ").append(th.border).append(dayBreakCol.contains(k) ? "\" border-left=\"1.4pt solid " + th.primary : "").append("\" padding=\"0.8mm\" text-align=\"center\"><fo:block font-size=\"").append(subHdrFont).append("\" font-weight=\"bold\">").append(foText(rr.label())).append("</fo:block></fo:table-cell>");
                }
                sb.append("</fo:table-row></fo:table-header><fo:table-body>");

                for (int ri = 0; ri < pageTeachers.size(); ri++) {
                    TeacherScheduleTable t = pageTeachers.get(ri);
                    boolean alt = ri % 2 == 1;
                    sb.append("<fo:table-row keep-together.within-page=\"always\" height=\"").append(rowHeight).append("\">");
                    sb.append("<fo:table-cell background-color=\"").append(alt ? "#E2E8F0" : th.periodBg).append("\" border=\"0.45pt solid ").append(th.border).append("\" padding=\"0.7mm\" display-align=\"center\"><fo:block font-size=\"").append(idFont).append("\" font-weight=\"bold\">").append(foText(t.displayName() + (t.principalProfile() ? " [Principal]" : ""))).append("</fo:block></fo:table-cell>");
                    for (int k = 0; k < cols.size(); k++) {
                        int[] dr = cols.get(k);
                        ReportCell rc = t.rows().get(dr[1]).get(dr[0]);
                        renderCompactCell(sb, th, rc, cellLine1, cellLine2, dayBreakCol.contains(k), alt);
                    }
                    sb.append("<fo:table-cell border=\"0.45pt solid ").append(th.border).append("\" background-color=\"").append(alt ? "#F8FAFC" : "#FFFFFF").append("\" display-align=\"center\" text-align=\"center\"><fo:block font-size=\"").append(idFont).append("\" font-weight=\"bold\">").append(t.occupiedPeriods()).append("</fo:block></fo:table-cell>");
                    sb.append("</fo:table-row>");
                }
                sb.append("</fo:table-body></fo:table>");
                appendCompactLegend(sb, th, "Free = Open period   ·   N/A = Unavailable   ·   [P] = Teaching Principal   ·   Wk = Weekly taught periods");
                sb.append("</fo:flow></fo:page-sequence>\n");
            }
        }
    }

    private void appendAnalyticsPages(StringBuilder sb, TimetableReportModel m, Theme th, String master) {
        sb.append("<fo:page-sequence master-reference=\"").append(master).append("\">\n");
        appendFooter(sb, m, th);
        sb.append("<fo:flow flow-name=\"xsl-region-body\">\n");
        appendSheetBanner(sb, m, th, "Teacher Workload & Analytical Summary",
                "Required: " + m.stats().totalRequiredPeriods() + "P · Scheduled: " + m.stats().totalOccupiedPeriods()
                        + "P · Free: " + m.stats().totalTeacherFreePeriods() + " · Locked: " + m.stats().totalLockedPeriods());

        sb.append("<fo:table table-layout=\"fixed\" width=\"100%\" border-collapse=\"collapse\" margin-bottom=\"5mm\">");
        sb.append("<fo:table-column column-width=\"11%\"/><fo:table-column column-width=\"33%\"/><fo:table-column column-width=\"14%\"/><fo:table-column column-width=\"11%\"/><fo:table-column column-width=\"11%\"/><fo:table-column column-width=\"10%\"/><fo:table-column column-width=\"10%\"/>");
        sb.append("<fo:table-header><fo:table-row>");
        for (String h : new String[]{"Code", "Teacher", "Role", "Taught", "Max", "Free", "Unavail"}) thCell(sb, th, h);
        sb.append("</fo:table-row></fo:table-header><fo:table-body>");
        for (TeacherScheduleTable t : m.teachers()) {
            sb.append("<fo:table-row keep-together.within-page=\"always\">");
            tdCell(sb, th, t.teacherCode(), true, "center");
            tdCell(sb, th, t.displayName(), false, "left");
            tdCell(sb, th, t.principalProfile() ? "Principal" : "Teacher", false, "center");
            tdCell(sb, th, String.valueOf(t.occupiedPeriods()), true, "center");
            tdCell(sb, th, String.valueOf(t.maxWeeklyPeriods()), false, "center");
            tdCell(sb, th, String.valueOf(t.freePeriods()), false, "center");
            tdCell(sb, th, String.valueOf(t.unavailablePeriods()), false, "center");
            sb.append("</fo:table-row>");
        }
        sb.append("</fo:table-body></fo:table>\n");

        sb.append("<fo:block font-size=\"9.5pt\" font-weight=\"bold\" margin-top=\"3mm\" margin-bottom=\"2mm\">Subject Allocation</fo:block>");
        sb.append("<fo:table table-layout=\"fixed\" width=\"100%\" border-collapse=\"collapse\" margin-bottom=\"5mm\">");
        sb.append("<fo:table-column column-width=\"12%\"/><fo:table-column column-width=\"34%\"/><fo:table-column column-width=\"16%\"/><fo:table-column column-width=\"12%\"/><fo:table-column column-width=\"13%\"/><fo:table-column column-width=\"13%\"/>");
        sb.append("<fo:table-header><fo:table-row>");
        for (String h : new String[]{"Code", "Subject", "Category", "Classes", "Required", "Scheduled"}) thCell(sb, th, h);
        sb.append("</fo:table-row></fo:table-header><fo:table-body>");
        for (SubjectAllocationRow sr : m.subjectAllocations()) {
            sb.append("<fo:table-row keep-together.within-page=\"always\">");
            tdCell(sb, th, sr.code(), true, "center");
            tdCell(sb, th, sr.name(), false, "left");
            tdCell(sb, th, sr.category(), false, "center");
            tdCell(sb, th, String.valueOf(sr.classCount()), false, "center");
            tdCell(sb, th, String.valueOf(sr.requiredPeriods()), false, "center");
            tdCell(sb, th, String.valueOf(sr.scheduledPeriods()), true, "center");
            sb.append("</fo:table-row>");
        }
        sb.append("</fo:table-body></fo:table>\n");

        if (!m.qualityBreakdown().isEmpty()) {
            sb.append("<fo:block font-size=\"9.5pt\" font-weight=\"bold\" margin-top=\"3mm\" margin-bottom=\"2mm\">Timetable Quality Breakdown (lower penalty is better)</fo:block>");
            sb.append("<fo:table table-layout=\"fixed\" width=\"100%\" border-collapse=\"collapse\">");
            sb.append("<fo:table-column column-width=\"30%\"/><fo:table-column column-width=\"38%\"/><fo:table-column column-width=\"11%\"/><fo:table-column column-width=\"10%\"/><fo:table-column column-width=\"11%\"/>");
            sb.append("<fo:table-header><fo:table-row>");
            for (String h : new String[]{"Scheduling Rule", "What It Measures", "Units", "Weight", "Penalty"}) thCell(sb, th, h);
            sb.append("</fo:table-row></fo:table-header><fo:table-body>");
            long totalPen = 0L;
            for (QualityPenaltyRow q : m.qualityBreakdown()) {
                sb.append("<fo:table-row keep-together.within-page=\"always\">");
                tdCell(sb, th, q.constraintCode(), true, "left");
                tdCell(sb, th, q.description(), false, "left");
                tdCell(sb, th, String.valueOf(q.violations()), false, "center");
                tdCell(sb, th, String.valueOf(q.weight()), false, "center");
                tdCell(sb, th, String.valueOf(q.penalty()), true, "center");
                sb.append("</fo:table-row>");
                totalPen += q.penalty();
            }
            sb.append("<fo:table-row keep-together.within-page=\"always\">");
            tdCell(sb, th, "Total Quality Penalty", true, "left");
            tdCell(sb, th, "Combined weighted penalty across all soft scheduling rules", false, "left");
            tdCell(sb, th, "—", false, "center");
            tdCell(sb, th, "—", false, "center");
            tdCell(sb, th, String.valueOf(totalPen), true, "center");
            sb.append("</fo:table-row>");
            sb.append("</fo:table-body></fo:table>\n");
        }
        sb.append("</fo:flow></fo:page-sequence>\n");
    }

    private void renderSeparatorRow(StringBuilder sb, Theme th, ReportRow rr, List<ReportCell> cells, int nDays) {
        boolean allSameBreak = !cells.isEmpty() && cells.stream().allMatch(rc ->
                rc.state() == CellState.BREAK
                        && rc.primaryText().equals(cells.get(0).primaryText())
                        && java.util.Objects.equals(rc.timeRange(), cells.get(0).timeRange()));
        sb.append("<fo:table-row keep-together.within-page=\"always\">");
        if (allSameBreak) {
            sb.append("<fo:table-cell number-columns-spanned=\"").append(1 + nDays).append("\" background-color=\"").append(th.breakBg)
                    .append("\" border=\"0.5pt solid ").append(th.border).append("\" padding=\"1.1mm\" text-align=\"center\">");
            sb.append("<fo:block font-size=\"6.8pt\" font-weight=\"bold\" color=\"").append(th.breakFg).append("\">")
                    .append(foText(rr.label() + " · " + rr.timeRange())).append("</fo:block></fo:table-cell>");
        } else {
            sb.append("<fo:table-cell background-color=\"").append(th.periodBg).append("\" border=\"0.5pt solid ").append(th.border)
                    .append("\" padding=\"1.0mm\" display-align=\"center\" text-align=\"center\"><fo:block font-size=\"6.2pt\" font-weight=\"bold\" color=\"")
                    .append(th.muted).append("\">").append(foText(rr.label())).append("</fo:block></fo:table-cell>");
            for (ReportCell rc : cells) {
                if (rc.state() == CellState.BREAK) {
                    sb.append("<fo:table-cell background-color=\"").append(th.breakBg).append("\" border=\"0.5pt solid ").append(th.border)
                            .append("\" padding=\"0.9mm\" display-align=\"center\" text-align=\"center\"><fo:block font-size=\"6.0pt\" font-weight=\"bold\" color=\"")
                            .append(th.breakFg).append("\">").append(foText(rc.primaryText())).append("</fo:block><fo:block font-size=\"5.3pt\" color=\"")
                            .append(th.breakFg).append("\">").append(foText(rc.secondaryText())).append("</fo:block></fo:table-cell>");
                } else {
                    sb.append("<fo:table-cell background-color=\"").append(th.periodBg).append("\" border=\"0.5pt solid ").append(th.border)
                            .append("\" padding=\"0.9mm\" display-align=\"center\" text-align=\"center\"><fo:block font-size=\"5.8pt\" color=\"")
                            .append(th.muted).append("\">No break</fo:block></fo:table-cell>");
                }
            }
        }
        sb.append("</fo:table-row>\n");
    }

    private void renderDetailCell(StringBuilder sb, Theme th, ReportCell rc, boolean showTime) {
        String timeTag = (showTime && rc.timeRange() != null && !rc.timeRange().isEmpty()) ? rc.timeRange() : null;
        if (rc.state() == CellState.OCCUPIED) {
            String bg = th.mono ? ReportSanitizers.grayscaleTint(rc.colorHex()) : ReportSanitizers.pastelHex(rc.colorHex(), 0.85);
            String leftBorder = th.mono ? "1.6pt solid #111827" : "1.8pt solid " + ReportSanitizers.safeHexColor(rc.colorHex(), "#2563EB");
            sb.append("<fo:table-cell background-color=\"").append(bg)
                    .append("\" border=\"0.4pt solid ").append(th.border)
                    .append("\" border-left=\"").append(rc.locked() ? leftBorder : "0.6pt solid " + th.border)
                    .append("\" padding=\"1.0mm\" display-align=\"center\" text-align=\"center\">");
            if (timeTag != null) {
                sb.append("<fo:block font-size=\"5.2pt\" color=\"").append(th.muted).append("\">").append(foText(timeTag)).append("</fo:block>");
            }
            sb.append("<fo:block font-size=\"7.6pt\" font-weight=\"bold\" color=\"").append(th.text).append("\">").append(foText(rc.primaryText())).append("</fo:block>");
            sb.append("<fo:block font-size=\"6.4pt\" color=\"").append(th.secondary).append("\">").append(foText(rc.secondaryText())).append("</fo:block>");
            if (rc.note() != null) {
                sb.append("<fo:block font-size=\"5.5pt\" color=\"").append(th.muted).append("\">").append(foText(rc.note())).append("</fo:block>");
            }
            sb.append("</fo:table-cell>");
        } else if (rc.state() == CellState.UNAVAILABLE) {
            sb.append("<fo:table-cell background-color=\"").append(th.unavailBg).append("\" border=\"0.4pt solid ").append(th.border)
                    .append("\" padding=\"1.0mm\" display-align=\"center\" text-align=\"center\">");
            if (timeTag != null) sb.append("<fo:block font-size=\"5.2pt\" color=\"").append(th.muted).append("\">").append(foText(timeTag)).append("</fo:block>");
            sb.append("<fo:block font-size=\"6.4pt\" color=\"").append(th.unavailFg).append("\">Unavailable</fo:block></fo:table-cell>");
        } else if (rc.state() == CellState.FREE || rc.state() == CellState.UNUSED_CLASS_PERIOD) {
            sb.append("<fo:table-cell background-color=\"#FFFFFF\" border=\"0.4pt solid ").append(th.border)
                    .append("\" padding=\"1.0mm\" display-align=\"center\" text-align=\"center\">");
            if (timeTag != null) sb.append("<fo:block font-size=\"5.2pt\" color=\"").append(th.muted).append("\">").append(foText(timeTag)).append("</fo:block>");
            sb.append("<fo:block font-size=\"6.4pt\" color=\"").append(th.muted).append("\">")
                    .append(rc.state() == CellState.FREE ? "Free" : "Unused").append("</fo:block></fo:table-cell>");
        } else {
            sb.append("<fo:table-cell background-color=\"").append(th.periodBg).append("\" border=\"0.4pt solid ").append(th.border)
                    .append("\" padding=\"1.0mm\" display-align=\"center\" text-align=\"center\"><fo:block font-size=\"6.8pt\" color=\"").append(th.muted).append("\">—</fo:block></fo:table-cell>");
        }
    }

    private void renderCompactCell(StringBuilder sb, Theme th, ReportCell rc, String font1, String font2, boolean dayStart, boolean altRow) {
        String leftB = dayStart ? "\" border-left=\"1.4pt solid " + th.primary : "";
        if (rc.state() == CellState.OCCUPIED) {
            String bg = th.mono ? ReportSanitizers.grayscaleTint(rc.colorHex()) : ReportSanitizers.pastelHex(rc.colorHex(), 0.85);
            sb.append("<fo:table-cell background-color=\"").append(bg).append("\" border=\"0.35pt solid ").append(th.border).append(leftB)
                    .append("\" padding=\"0.6mm\" display-align=\"center\" text-align=\"center\">");
            sb.append("<fo:block font-size=\"").append(font1).append("\" font-weight=\"bold\" color=\"").append(th.text).append("\">").append(foText(rc.primaryText())).append("</fo:block>");
            sb.append("<fo:block font-size=\"").append(font2).append("\" color=\"").append(th.secondary).append("\">").append(foText(rc.secondaryText())).append("</fo:block>");
            sb.append("</fo:table-cell>");
        } else if (rc.state() == CellState.UNAVAILABLE) {
            sb.append("<fo:table-cell background-color=\"").append(th.unavailBg).append("\" border=\"0.35pt solid ").append(th.border).append(leftB)
                    .append("\" display-align=\"center\" text-align=\"center\"><fo:block font-size=\"").append(font2).append("\" font-weight=\"bold\" color=\"").append(th.unavailFg).append("\">N/A</fo:block></fo:table-cell>");
        } else {
            String label = rc.state() == CellState.FREE ? "Free" : (rc.state() == CellState.UNUSED_CLASS_PERIOD ? "Unused" : "—");
            sb.append("<fo:table-cell background-color=\"").append(altRow ? "#F8FAFC" : "#FFFFFF").append("\" border=\"0.35pt solid ").append(th.border).append(leftB)
                    .append("\" display-align=\"center\" text-align=\"center\"><fo:block font-size=\"").append(font2).append("\" color=\"").append(th.muted).append("\">").append(label).append("</fo:block></fo:table-cell>");
        }
    }

    private void appendCompactLegend(StringBuilder sb, Theme th, String text) {
        sb.append("<fo:block margin-top=\"2.5mm\" font-size=\"6.8pt\" color=\"").append(th.muted).append("\">")
                .append(foText(text)).append("</fo:block>\n");
    }

    private void appendSheetBanner(StringBuilder sb, TimetableReportModel m, Theme th, String title, String subtitle) {
        sb.append("<fo:block background-color=\"").append(th.primary).append("\" color=\"#FFFFFF\" padding=\"2.5mm 3.5mm\" margin-bottom=\"1mm\">");
        sb.append("<fo:table table-layout=\"fixed\" width=\"100%\"><fo:table-column column-width=\"74%\"/><fo:table-column column-width=\"26%\"/>");
        sb.append("<fo:table-body><fo:table-row>");
        sb.append("<fo:table-cell><fo:block font-size=\"10.5pt\" font-weight=\"bold\">").append(foText(m.header().schoolName() + " — " + title)).append("</fo:block></fo:table-cell>");
        sb.append("<fo:table-cell text-align=\"right\" display-align=\"center\"><fo:block font-size=\"7.5pt\" font-weight=\"bold\">")
                .append(foText(m.header().status() + (m.header().versionNumber() != null ? " v" + m.header().versionNumber() : "")))
                .append("</fo:block></fo:table-cell>");
        sb.append("</fo:table-row></fo:table-body></fo:table></fo:block>");
        sb.append("<fo:block font-size=\"7.0pt\" color=\"").append(th.secondary).append("\" margin-bottom=\"2.5mm\">")
                .append(foText("Academic Year " + m.header().academicYearLabel() + "  ·  " + subtitle))
                .append("</fo:block>\n");
    }

    private static String dayWindow(TimetableReportModel m, int dow) {
        for (BellScheduleDay d : m.bellSchedule()) {
            if (d.dayOfWeek() == dow && d.workingDay()) return d.windowSummary();
        }
        return "";
    }

    private void appendBellSchedulePage(StringBuilder sb, TimetableReportModel m, Theme th, String master) {
        sb.append("<fo:page-sequence master-reference=\"").append(master).append("\">\n");
        appendFooter(sb, m, th);
        sb.append("<fo:flow flow-name=\"xsl-region-body\">\n");
        appendSheetBanner(sb, m, th, "Weekly Bell Schedule",
                "Exact weekday-specific timings derived from the immutable timetable snapshot.");
        sb.append("<fo:table table-layout=\"fixed\" width=\"100%\" border-collapse=\"collapse\">");
        sb.append("<fo:table-column column-width=\"13%\"/>");
        sb.append("<fo:table-column column-width=\"14%\"/>");
        sb.append("<fo:table-column column-width=\"8%\"/>");
        sb.append("<fo:table-column column-width=\"65%\"/>");
        sb.append("<fo:table-header><fo:table-row>");
        for (String h : new String[]{"Day", "Window", "Periods", "Exact Period & Break Timings"}) thCell(sb, th, h);
        sb.append("</fo:table-row></fo:table-header><fo:table-body>");
        for (BellScheduleDay d : m.bellSchedule()) {
            sb.append("<fo:table-row keep-together.within-page=\"always\">");
            tdCell(sb, th, d.dayName(), true, "left");
            tdCell(sb, th, d.workingDay() ? d.windowSummary() : "Closed", false, "center");
            tdCell(sb, th, d.workingDay() ? String.valueOf(d.teachingPeriodCount()) : "0", false, "center");
            if (!d.workingDay() || d.slots().isEmpty()) {
                tdCell(sb, th, "School closed — no teaching periods scheduled.", false, "left");
            } else {
                StringBuilder line = new StringBuilder();
                for (int i = 0; i < d.slots().size(); i++) {
                    BellScheduleSlot sl = d.slots().get(i);
                    if (i > 0) line.append("  ·  ");
                    line.append(sl.label()).append(" ").append(sl.startTime()).append("–").append(sl.endTime());
                    if (!"TEACHING".equals(sl.slotType())) line.append(" [").append(sl.slotType()).append("]");
                }
                tdCell(sb, th, line.toString(), false, "left");
            }
            sb.append("</fo:table-row>");
        }
        sb.append("</fo:table-body></fo:table>\n");
        sb.append("</fo:flow></fo:page-sequence>\n");
    }

    private void appendSignatureStrip(StringBuilder sb, Theme th, String status) {
        sb.append("<fo:block margin-top=\"5mm\" font-size=\"7.0pt\" color=\"").append(th.muted).append("\">");
        sb.append("Status: ").append(foText(status)).append("   |   Principal Signature: ________________________   |   Generated by iSM Timetables");
        sb.append("</fo:block>\n");
    }

    private static void thCell(StringBuilder sb, Theme th, String text) {
        sb.append("<fo:table-cell background-color=\"").append(th.primary).append("\" color=\"#FFFFFF\" border=\"0.4pt solid ").append(th.border)
                .append("\" padding=\"1.3mm\" display-align=\"center\" text-align=\"center\"><fo:block font-size=\"6.8pt\" font-weight=\"bold\">")
                .append(foText(text)).append("</fo:block></fo:table-cell>");
    }

    private static void tdCell(StringBuilder sb, Theme th, String text, boolean bold, String align) {
        sb.append("<fo:table-cell border=\"0.4pt solid ").append(th.border).append("\" padding=\"1.1mm\" text-align=\"").append(align)
                .append("\"><fo:block font-size=\"6.8pt\"").append(bold ? " font-weight=\"bold\"" : "").append(">")
                .append(foText(text)).append("</fo:block></fo:table-cell>");
    }

    private static void kvRow(StringBuilder sb, Theme th, String key, String value) {
        sb.append("<fo:table-row>");
        sb.append("<fo:table-cell background-color=\"").append(th.periodBg).append("\" border=\"0.4pt solid ").append(th.border).append("\" padding=\"1.8mm\"><fo:block font-size=\"8.5pt\" font-weight=\"bold\">").append(foText(key)).append("</fo:block></fo:table-cell>");
        sb.append("<fo:table-cell border=\"0.4pt solid ").append(th.border).append("\" padding=\"1.8mm\"><fo:block font-size=\"8.5pt\">").append(foText(value)).append("</fo:block></fo:table-cell>");
        sb.append("</fo:table-row>");
    }

    private static void kpiRow(StringBuilder sb, Theme th, String k1, String v1, String k2, String v2) {
        sb.append("<fo:table-row>");
        sb.append("<fo:table-cell background-color=\"").append(th.periodBg).append("\" border=\"0.4pt solid ").append(th.border).append("\" padding=\"1.8mm\"><fo:block font-size=\"8pt\">").append(foText(k1)).append("</fo:block></fo:table-cell>");
        sb.append("<fo:table-cell border=\"0.4pt solid ").append(th.border).append("\" padding=\"1.8mm\" text-align=\"center\"><fo:block font-size=\"9pt\" font-weight=\"bold\">").append(foText(v1)).append("</fo:block></fo:table-cell>");
        sb.append("<fo:table-cell background-color=\"").append(th.periodBg).append("\" border=\"0.4pt solid ").append(th.border).append("\" padding=\"1.8mm\"><fo:block font-size=\"8pt\">").append(foText(k2)).append("</fo:block></fo:table-cell>");
        sb.append("<fo:table-cell border=\"0.4pt solid ").append(th.border).append("\" padding=\"1.8mm\" text-align=\"center\"><fo:block font-size=\"9pt\" font-weight=\"bold\">").append(foText(v2)).append("</fo:block></fo:table-cell>");
        sb.append("</fo:table-row>");
    }

    /**
     * Escapes XML and explicitly routes Devanagari Unicode runs (Hindi/Marathi/Sanskrit)
     * to embedded {@code NotoSansDevanagari} with {@code language="hi"} for true
     * OpenType GSUB/GPOS complex-script shaping (matras, conjuncts, reordering).
     */
    static String foText(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        StringBuilder out = new StringBuilder(raw.length() + 32);
        StringBuilder run = new StringBuilder();
        boolean currentDeva = isDevanagari(raw.charAt(0));
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            boolean deva = isDevanagari(c) || (currentDeva && (c == '\u200C' || c == '\u200D' || c == '\u0964' || c == '\u0965'));
            if (deva != currentDeva) {
                flushRun(out, run.toString(), currentDeva);
                run.setLength(0);
                currentDeva = deva;
            }
            run.append(c);
        }
        flushRun(out, run.toString(), currentDeva);
        return out.toString();
    }

    private static boolean isDevanagari(char c) {
        return (c >= '\u0900' && c <= '\u097F') || (c >= '\uA8E0' && c <= '\uA8FF');
    }

    private static void flushRun(StringBuilder out, String text, boolean deva) {
        if (text.isEmpty()) return;
        String escaped = ReportSanitizers.escapeXml(text);
        if (deva) {
            out.append("<fo:inline font-family=\"NotoSansDevanagari\" language=\"hi\">").append(escaped).append("</fo:inline>");
        } else {
            out.append(escaped);
        }
    }

    private static List<ClassScheduleTable> filterClasses(List<ClassScheduleTable> all, ExportScope scope, Set<UUID> ids) {
        if (ids == null || ids.isEmpty()) return all;
        if (scope == ExportScope.STANDARD) return all.stream().filter(c -> ids.contains(c.standardId())).toList();
        return all.stream().filter(c -> ids.contains(c.classSectionId())).toList();
    }

    private static List<TeacherScheduleTable> filterTeachers(List<TeacherScheduleTable> all, ExportScope scope, Set<UUID> ids) {
        if (ids == null || ids.isEmpty()) return all;
        return all.stream().filter(t -> ids.contains(t.teacherId())).toList();
    }

    private static final class Theme {
        final boolean mono;
        final String primary;
        final String subHeaderBg;
        final String periodBg;
        final String border;
        final String text;
        final String secondary;
        final String muted;
        final String breakBg;
        final String breakFg;
        final String unavailBg;
        final String unavailFg;

        Theme(boolean mono) {
            this.mono = mono;
            this.primary = mono ? "#1F2937" : "#0F294A";
            this.subHeaderBg = mono ? "#E5E7EB" : "#CCFBF1";
            this.periodBg = mono ? "#F3F4F6" : "#F1F5F9";
            this.border = mono ? "#9CA3AF" : "#CBD5E1";
            this.text = "#0F172A";
            this.secondary = "#334155";
            this.muted = "#64748B";
            this.breakBg = mono ? "#E5E7EB" : "#FEF3C7";
            this.breakFg = mono ? "#1F2937" : "#92400E";
            this.unavailBg = mono ? "#E5E7EB" : "#FEE2E2";
            this.unavailFg = mono ? "#1F2937" : "#991B1B";
        }
    }
}
