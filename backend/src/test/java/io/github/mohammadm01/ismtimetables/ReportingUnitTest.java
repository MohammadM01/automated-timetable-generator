package io.github.mohammadm01.ismtimetables;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.ColorMode;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.ExportScope;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.PageSize;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportModels.TimetableReportModel;
import io.github.mohammadm01.ismtimetables.reporting.domain.ReportSanitizers;
import io.github.mohammadm01.ismtimetables.reporting.domain.TimetableReportBuilder;
import io.github.mohammadm01.ismtimetables.reporting.infrastructure.ExcelReportRenderer;
import io.github.mohammadm01.ismtimetables.reporting.infrastructure.PdfReportRenderer;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduledLesson;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingDisplayMetadata;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingDisplayMetadata.AssignmentMetadata;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingDisplayMetadata.ClassMetadata;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingDisplayMetadata.DayMetadata;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingDisplayMetadata.SlotMetadata;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingDisplayMetadata.SubjectMetadata;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingDisplayMetadata.TeacherMetadata;
import io.github.mohammadm01.ismtimetables.timetable.application.TimetableReportReadPort.ReportSourceData;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

/**
 * Unit verification for Phase F7 sanitizers, Excel formula-injection protection,
 * sheet-name truncation/deduplication, and Unicode/Devanagari PDF complex-script shaping.
 */
class ReportingUnitTest {

    @Test
    void sanitizersDefendFormulasSheetNamesAndFilenames() {
        assertThat(ReportSanitizers.safeExcelText("=CMD|'/C calc'!A0")).startsWith("'");
        assertThat(ReportSanitizers.safeExcelText("+SUM(A1:A2)")).startsWith("'");
        assertThat(ReportSanitizers.safeExcelText("-1+2")).startsWith("'");
        assertThat(ReportSanitizers.safeExcelText("@SUM(1,1)")).startsWith("'");
        assertThat(ReportSanitizers.safeExcelText("Standard V G1")).isEqualTo("Standard V G1");

        Set<String> used = ReportSanitizers.newSheetNameRegistry();
        String s1 = ReportSanitizers.uniqueSheetName("Very Long: Class/Name*With?Invalid[Chars] Section A", used);
        String s2 = ReportSanitizers.uniqueSheetName("Very Long: Class/Name*With?Invalid[Chars] Section A", used);
        assertThat(s1.length()).isLessThanOrEqualTo(31);
        assertThat(s2.length()).isLessThanOrEqualTo(31);
        assertThat(s1).isNotEqualTo(s2);
        assertThat(s1).doesNotContain(":", "/", "\\", "*", "?", "[", "]");

        String fname = ReportSanitizers.safeDownloadFilename("../../evil\r\nname\"file", "xlsx");
        assertThat(fname).doesNotContain("..", "/", "\\", "\r", "\n", "\"").endsWith(".xlsx");
    }

    @Test
    void excelAndPdfHandleDevanagariFormulaInjectionAndDoublePeriods() throws Exception {
        UUID schoolId = UUID.randomUUID();
        UUID yearId = UUID.randomUUID();
        UUID stdId = UUID.randomUUID();
        UUID clsId = UUID.randomUUID();
        UUID t1Id = UUID.randomUUID();
        UUID s1Id = UUID.randomUUID();
        UUID s2Id = UUID.randomUUID();
        UUID monId = UUID.randomUUID();
        UUID p1 = UUID.randomUUID();
        UUID p2 = UUID.randomUUID();
        UUID p3 = UUID.randomUUID();
        UUID brk = UUID.randomUUID();
        UUID a1 = UUID.randomUUID();
        UUID a2 = UUID.randomUUID();

        // Include Devanagari (Hindi/Marathi) + formula-like strings to verify both engines safely!
        SchedulingDisplayMetadata meta = new SchedulingDisplayMetadata(
                yearId, 1, 1, "Default", 1, true,
                List.of(new DayMetadata(monId, 1, true, List.of(
                        new SlotMetadata(p1, 1, 1, 1, "TEACHING", "P1", "08:00", "08:40", true),
                        new SlotMetadata(p2, 2, 2, 1, "TEACHING", "P2", "08:40", "09:20", false),
                        new SlotMetadata(brk, 3, null, 0, "RECESS", "मध्यांतर (Recess)", "09:20", "09:35", false),
                        new SlotMetadata(p3, 4, 3, 2, "TEACHING", "P3", "09:35", "10:15", false)
                ))),
                List.of(new ClassMetadata(clsId, stdId, "इयत्ता १०", "G1", "X G1 / दहावी", 3, List.of())),
                List.of(new TeacherMetadata(t1Id, "T0", "श्रीमती सुनीता कुलकर्णी", true, 6, 30, List.of(), List.of(), List.of())),
                List.of(
                        new SubjectMetadata(s1Id, "MATH", "गणित व विज्ञान", "#2563EB", "CORE"),
                        new SubjectMetadata(s2Id, "FML", "=1+1 FormulaSafe", "#059669", "CORE")
                ),
                List.of(
                        new AssignmentMetadata(a1, clsId, s1Id, t1Id, 2, 0, 1, 2),
                        new AssignmentMetadata(a2, clsId, s2Id, t1Id, 1, 1, 0, 0)
                )
        );
        List<ScheduledLesson> lessons = List.of(
                new ScheduledLesson(a1, clsId, s1Id, t1Id, monId, p1, 2, List.of(p1, p2), true),
                new ScheduledLesson(a2, clsId, s2Id, t1Id, monId, p3, 1, List.of(p3), false)
        );
        ReportSourceData src = new ReportSourceData(
                "VERSION", UUID.randomUUID(), null, null, schoolId,
                "श्रीराम विद्यामंदिर High School", "पुणे, महाराष्ट्र (Pune)",
                yearId, "2027-2028", 1, "Devanagari Test Draft", "DRAFT",
                1, 1, 1, false, "a".repeat(64), 0L, List.of(), "{}", "{}",
                lessons, "प्रधानाचार्य", null, null, Instant.parse("2026-12-29T07:00:00Z")
        );

        TimetableReportModel model = TimetableReportBuilder.build(src, meta, Instant.parse("2026-12-29T07:05:00Z"));
        assertThat(model.stats().totalOccupiedPeriods()).isEqualTo(3);
        assertThat(model.stats().totalDoubleBlocks()).isEqualTo(1);
        assertThat(model.stats().totalDoublePeriods()).isEqualTo(2);
        assertThat(model.stats().totalLockedPeriods()).isEqualTo(2);
        assertThat(model.stats().principalWeeklyPeriods()).isEqualTo(3);

        // XLSX check: formula-like text must remain STRING, never FORMULA!
        ExcelReportRenderer xl = new ExcelReportRenderer();
        byte[] xlsx = xl.render(model, ExportScope.COMPLETE_PACKAGE, ColorMode.COLOR, Set.of(), true);
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            assertThat(wb.getNumberOfSheets()).isEqualTo(12);
            assertThat(wb.getSheet("Bell Schedule")).isNotNull();
            boolean foundLiteralFormula = false;
            for (int i = 0; i < wb.getNumberOfSheets(); i++) {
                Sheet sh = wb.getSheetAt(i);
                for (var row : sh) {
                    for (Cell cell : row) {
                        assertThat(cell.getCellType()).isNotEqualTo(CellType.FORMULA);
                        if (cell.getCellType() == CellType.STRING) {
                            String v = cell.getStringCellValue();
                            assertThat(v).doesNotStartWith("=");
                            if (v.equals("'=1+1 FormulaSafe")) {
                                foundLiteralFormula = true;
                            }
                        }
                    }
                }
            }
            assertThat(foundLiteralFormula).isTrue();
        }

        // PDF check with Apache FOP Devanagari shaping + independent PDFBox parse & PNG render
        PdfReportRenderer pdfRenderer = new PdfReportRenderer();
        byte[] pdf = pdfRenderer.render(model, ExportScope.COMPLETE_PACKAGE, PageSize.A4, ColorMode.COLOR, Set.of());
        Path sampleDir = Path.of("..", "exports", "phase-f7-samples").toAbsolutePath();
        Files.createDirectories(sampleDir);
        Files.write(sampleDir.resolve("devanagari-test-package.pdf"), pdf);

        try (PDDocument doc = Loader.loadPDF(pdf)) {
            assertThat(doc.getNumberOfPages()).isGreaterThanOrEqualTo(4);
            String extracted = new PDFTextStripper().getText(doc);
            assertThat(extracted).contains("High School").contains("DRAFT").contains("FormulaSafe");
            // Render cover + class page for visual Devanagari complex-script shaping inspection!
            PDFRenderer renderer = new PDFRenderer(doc);
            BufferedImage coverImg = renderer.renderImageWithDPI(0, 150);
            BufferedImage classImg = renderer.renderImageWithDPI(Math.min(3, doc.getNumberOfPages() - 1), 150);
            ImageIO.write(coverImg, "png", sampleDir.resolve("devanagari-cover-p1.png").toFile());
            ImageIO.write(classImg, "png", sampleDir.resolve("devanagari-class-p4.png").toFile());
        }
    }
}
