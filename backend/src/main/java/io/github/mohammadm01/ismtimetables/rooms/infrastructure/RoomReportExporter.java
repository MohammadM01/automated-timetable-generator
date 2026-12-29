package io.github.mohammadm01.ismtimetables.rooms.infrastructure;

import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.AvailableRoomView;
import io.github.mohammadm01.ismtimetables.rooms.domain.RoomModels.RoomUtilizationRow;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import javax.xml.transform.Result;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.sax.SAXResult;
import javax.xml.transform.stream.StreamSource;
import org.apache.fop.apps.Fop;
import org.apache.fop.apps.FopConfParser;
import org.apache.fop.apps.FopFactory;
import org.apache.fop.apps.MimeConstants;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;

/**
 * Apache POI (XLSX) and Apache FOP (PDF) exporter for Phase F13 room timetables,
 * consolidated all-room schedules, utilization analytics, and available-room reports.
 */
@Component
public class RoomReportExporter {

    private static volatile FopFactory fopFactory;

    public record RoomScheduleCell(
            String roomCode,
            String roomName,
            String dayLabel,
            int dayOfWeek,
            String slotLabel,
            int sequenceNo,
            String classLabel,
            String subjectCode,
            String teacherName
    ) {
    }

    public byte[] exportRoomXlsx(
            String schoolName,
            String versionLabel,
            List<RoomUtilizationRow> utilization,
            List<RoomScheduleCell> cells,
            List<AvailableRoomView> availableNow
    ) throws IOException {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream(32_768)) {
            CellStyle hdr = headerStyle(wb);
            CellStyle body = wb.createCellStyle();
            body.setWrapText(true);

            // 1. Room Utilization Summary
            Sheet util = wb.createSheet("Room Utilization");
            writeHeader(util, hdr, new String[]{"Room Code", "Room Name", "Category", "Building", "Capacity", "Occupied", "Available", "Utilization %"});
            int r = 1;
            for (RoomUtilizationRow u : utilization) {
                writeRow(util, body, r++,
                        u.roomCode(), u.displayName(), u.category().name(), u.building(),
                        String.valueOf(u.capacity()), String.valueOf(u.occupiedPeriods()),
                        String.valueOf(u.availablePeriods()), u.utilizationPercent() + "%");
            }
            sizeCols(util, 8);

            // 2. Consolidated All-Rooms Schedule
            Sheet all = wb.createSheet("All Rooms Timetable");
            writeHeader(all, hdr, new String[]{"Room", "Day", "Period", "Class", "Subject", "Teacher"});
            r = 1;
            for (RoomScheduleCell c : cells) {
                writeRow(all, body, r++, c.roomCode(), c.dayLabel(), c.slotLabel(), c.classLabel(), c.subjectCode(), c.teacherName());
            }
            sizeCols(all, 6);

            // 3. Individual Room Worksheets (capped at 60 rooms to keep workbook fast)
            Map<String, List<RoomScheduleCell>> byRoom = new java.util.TreeMap<>();
            for (RoomScheduleCell c : cells) {
                byRoom.computeIfAbsent(c.roomCode(), k -> new java.util.ArrayList<>()).add(c);
            }
            int roomSheetCount = 0;
            for (Map.Entry<String, List<RoomScheduleCell>> e : byRoom.entrySet()) {
                if (roomSheetCount++ >= 60) break;
                String safeName = sanitizeSheetName("Room " + e.getKey());
                Sheet rs = wb.createSheet(safeName);
                writeHeader(rs, hdr, new String[]{"Day", "Period", "Class", "Subject", "Teacher"});
                int rr = 1;
                for (RoomScheduleCell c : e.getValue()) {
                    writeRow(rs, body, rr++, c.dayLabel(), c.slotLabel(), c.classLabel(), c.subjectCode(), c.teacherName());
                }
                sizeCols(rs, 5);
            }

            // 4. Available Rooms Snapshot
            Sheet avail = wb.createSheet("Available Rooms");
            writeHeader(avail, hdr, new String[]{"Room Code", "Room Name", "Category", "Building", "Floor", "Capacity", "Equipment"});
            r = 1;
            for (AvailableRoomView a : availableNow) {
                writeRow(avail, body, r++,
                        a.roomCode(), a.displayName(), a.category().name(),
                        a.building(), a.floorLabel(), String.valueOf(a.capacity()),
                        String.join(", ", a.equipmentTags()));
            }
            sizeCols(avail, 7);

            wb.write(out);
            return out.toByteArray();
        }
    }

    public byte[] exportRoomPdf(
            String schoolName,
            String versionLabel,
            List<RoomUtilizationRow> utilization,
            List<RoomScheduleCell> cells
    ) {
        StringBuilder rows = new StringBuilder();
        for (RoomUtilizationRow u : utilization) {
            rows.append("<fo:table-row>")
                    .append(foCell(u.roomCode())).append(foCell(u.displayName()))
                    .append(foCell(u.category().name())).append(foCell(u.building()))
                    .append(foCell(String.valueOf(u.capacity())))
                    .append(foCell(u.occupiedPeriods() + "/" + u.availablePeriods()))
                    .append(foCell(u.utilizationPercent() + "%"))
                    .append("</fo:table-row>");
        }
        StringBuilder schedRows = new StringBuilder();
        int limit = Math.min(cells.size(), 180);
        for (int i = 0; i < limit; i++) {
            RoomScheduleCell c = cells.get(i);
            schedRows.append("<fo:table-row>")
                    .append(foCell(c.roomCode())).append(foCell(c.dayLabel()))
                    .append(foCell(c.slotLabel())).append(foCell(c.classLabel()))
                    .append(foCell(c.subjectCode())).append(foCell(c.teacherName()))
                    .append("</fo:table-row>");
        }
        String fo = """
                <?xml version="1.0" encoding="UTF-8"?>
                <fo:root xmlns:fo="http://www.w3.org/1999/XSL/Format" font-family="NotoSans">
                  <fo:layout-master-set>
                    <fo:simple-page-master master-name="A4L" page-width="297mm" page-height="210mm" margin="12mm">
                      <fo:region-body/>
                    </fo:simple-page-master>
                  </fo:layout-master-set>
                  <fo:page-sequence master-reference="A4L">
                    <fo:flow flow-name="xsl-region-body" font-size="8.5pt">
                      <fo:block font-size="14pt" font-weight="bold" space-after="2mm">%s</fo:block>
                      <fo:block font-size="9pt" color="#475569" space-after="5mm">Rooms &amp; Facilities Report · %s</fo:block>
                      <fo:block font-size="10pt" font-weight="bold" space-after="2mm">Utilization Summary</fo:block>
                      <fo:table table-layout="fixed" width="100%%" border="0.5pt solid #cbd5e1" space-after="6mm">
                        <fo:table-column column-width="24mm"/><fo:table-column column-width="58mm"/>
                        <fo:table-column column-width="40mm"/><fo:table-column column-width="38mm"/>
                        <fo:table-column column-width="22mm"/><fo:table-column column-width="30mm"/>
                        <fo:table-column column-width="26mm"/>
                        <fo:table-header background-color="#1e293b" color="#ffffff" font-weight="bold">
                          <fo:table-row>
                            %s%s%s%s%s%s%s
                          </fo:table-row>
                        </fo:table-header>
                        <fo:table-body>%s</fo:table-body>
                      </fo:table>
                      <fo:block font-size="10pt" font-weight="bold" space-after="2mm">Consolidated Room Schedule</fo:block>
                      <fo:table table-layout="fixed" width="100%%" border="0.5pt solid #cbd5e1">
                        <fo:table-column column-width="26mm"/><fo:table-column column-width="28mm"/>
                        <fo:table-column column-width="30mm"/><fo:table-column column-width="36mm"/>
                        <fo:table-column column-width="30mm"/><fo:table-column column-width="88mm"/>
                        <fo:table-header background-color="#1e293b" color="#ffffff" font-weight="bold">
                          <fo:table-row>%s%s%s%s%s%s</fo:table-row>
                        </fo:table-header>
                        <fo:table-body>%s</fo:table-body>
                      </fo:table>
                    </fo:flow>
                  </fo:page-sequence>
                </fo:root>
                """.formatted(
                esc(schoolName), esc(versionLabel),
                foCell("Code"), foCell("Name"), foCell("Category"), foCell("Building"),
                foCell("Cap"), foCell("Occ/Avail"), foCell("Util %"),
                rows,
                foCell("Room"), foCell("Day"), foCell("Period"), foCell("Class"), foCell("Subject"), foCell("Teacher"),
                schedRows
        );
        try (ByteArrayOutputStream out = new ByteArrayOutputStream(32_768)) {
            Fop fop = getFopFactory().newFop(MimeConstants.MIME_PDF, out);
            Transformer transformer = TransformerFactory.newInstance().newTransformer();
            Result res = new SAXResult(fop.getDefaultHandler());
            transformer.transform(new StreamSource(new StringReader(fo)), res);
            return out.toByteArray();
        } catch (Exception ex) {
            throw new IllegalStateException("Room PDF export failed", ex);
        }
    }

    private static FopFactory getFopFactory() {
        FopFactory local = fopFactory;
        if (local == null) {
            synchronized (RoomReportExporter.class) {
                local = fopFactory;
                if (local == null) {
                    try {
                        Path fontDir = Files.createTempDirectory("ism-room-fop-fonts-");
                        for (String name : new String[]{"NotoSans-Regular.ttf", "NotoSans-Bold.ttf"}) {
                            try (InputStream is = RoomReportExporter.class.getResourceAsStream("/fonts/" + name)) {
                                if (is == null) throw new IllegalStateException("Missing font resource: " + name);
                                Files.copy(is, fontDir.resolve(name));
                            }
                        }
                        String cfg = """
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
                        local = new FopConfParser(
                                new java.io.ByteArrayInputStream(cfg.getBytes(StandardCharsets.UTF_8)),
                                fontDir.toUri()
                        ).getFopFactoryBuilder().build();
                        fopFactory = local;
                    } catch (Exception ex) {
                        throw new IllegalStateException("Could not initialize Apache FOP for room reports", ex);
                    }
                }
            }
        }
        return local;
    }

    private static String foCell(String val) {
        return "<fo:table-cell padding=\"1.5mm\" border=\"0.4pt solid #cbd5e1\"><fo:block>" + esc(val) + "</fo:block></fo:table-cell>";
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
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

    private static void writeHeader(Sheet sh, CellStyle st, String[] cols) {
        Row row = sh.createRow(0);
        for (int i = 0; i < cols.length; i++) {
            Cell c = row.createCell(i);
            c.setCellValue(cols[i]);
            c.setCellStyle(st);
        }
    }

    private static void writeRow(Sheet sh, CellStyle st, int r, String... vals) {
        Row row = sh.createRow(r);
        for (int i = 0; i < vals.length; i++) {
            Cell c = row.createCell(i);
            c.setCellValue(safeFormulaEscape(vals[i]));
            c.setCellStyle(st);
        }
    }

    private static String safeFormulaEscape(String v) {
        if (v == null) return "";
        if (!v.isEmpty() && (v.charAt(0) == '=' || v.charAt(0) == '+' || v.charAt(0) == '-' || v.charAt(0) == '@')) {
            return "'" + v;
        }
        return v;
    }

    private static String sanitizeSheetName(String raw) {
        String s = raw.replaceAll("[\\\\/?*\\[\\]:]", "_").trim();
        return s.length() > 31 ? s.substring(0, 31) : s;
    }

    private static void sizeCols(Sheet sh, int count) {
        for (int i = 0; i < count; i++) {
            sh.setColumnWidth(i, 4800);
        }
    }
}
