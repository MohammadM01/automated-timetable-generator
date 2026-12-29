package io.github.mohammadm01.ismtimetables.schoolimport;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mohammadm01.ismtimetables.schoolimport.application.ImportValidator;
import io.github.mohammadm01.ismtimetables.schoolimport.application.ImportValidator.ExistingSnapshot;
import io.github.mohammadm01.ismtimetables.schoolimport.application.ImportValidator.ValidationResult;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportColumnAliases;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.ConflictMode;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.ImportIssue;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.ImportSheetType;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.IssueSeverity;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.RawRow;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.RawSheetData;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.SheetMappingProposal;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportSecurityLimits;
import io.github.mohammadm01.ismtimetables.schoolimport.infrastructure.ImportTemplateGenerator;
import io.github.mohammadm01.ismtimetables.schoolimport.infrastructure.SecureXlsxParser;
import io.github.mohammadm01.ismtimetables.schoolimport.infrastructure.SecureXlsxParser.SecureParseResult;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

class SchoolImportUnitTest {

    private final ImportSecurityLimits limits = new ImportSecurityLimits(5 * 1024 * 1024L, 25 * 1024 * 1024L, 20, 5000, 64, 15_000L, 60);
    private final SecureXlsxParser parser = new SecureXlsxParser(limits);
    private final ImportTemplateGenerator generator = new ImportTemplateGenerator();
    private final ImportValidator validator = new ImportValidator();

    private static ExistingSnapshot emptyDb() {
        return new ExistingSnapshot(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), 0);
    }

    @Test
    void parserRejectsEmptyCorruptEncryptedMacroExternalLinksAndFormulas() throws Exception {
        assertThat(parser.parse(new byte[0]).securityIssues())
                .extracting(ImportIssue::code).containsExactly("EMPTY_FILE");

        assertThat(parser.parse("not-a-zip".getBytes(StandardCharsets.UTF_8)).securityIssues())
                .extracting(ImportIssue::code).containsExactly("INVALID_XLSX_FORMAT");

        byte[] ole = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, 0, 0, 0, 0};
        assertThat(parser.parse(ole).securityIssues())
                .extracting(ImportIssue::code).containsExactly("ENCRYPTED_OR_LEGACY_XLS");

        // Macro ZIP
        byte[] macroZip = zipWithEntries(Map.of(
                "xl/workbook.xml", "<workbook/>",
                "xl/vbaProject.bin", "macro"
        ));
        assertThat(parser.parse(macroZip).securityIssues())
                .extracting(ImportIssue::code).containsExactly("MACROS_NOT_ALLOWED");

        // External link ZIP
        byte[] extZip = zipWithEntries(Map.of(
                "xl/workbook.xml", "<workbook/>",
                "xl/externalLinks/externalLink1.xml", "<link/>"
        ));
        assertThat(parser.parse(extZip).securityIssues())
                .extracting(ImportIssue::code).containsExactly("EXTERNAL_LINKS_NOT_ALLOWED");

        // Formula cell
        byte[] formulaBytes;
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sh = wb.createSheet("Subjects");
            sh.createRow(0).createCell(0).setCellValue("Subject Code*");
            sh.getRow(0).createCell(1).setCellValue("Subject Name*");
            Row r = sh.createRow(1);
            r.createCell(0).setCellValue("MATH");
            r.createCell(1).setCellFormula("1+1");
            wb.write(out);
            formulaBytes = out.toByteArray();
        }
        assertThat(parser.parse(formulaBytes).securityIssues())
                .extracting(ImportIssue::code).contains("FORMULA_NOT_ALLOWED");
    }

    @Test
    void columnAliasesFlagAmbiguityAndNeverSilentlyGuess() {
        SheetMappingProposal amb = ImportColumnAliases.proposeMapping(
                ImportSheetType.TEACHERS,
                "Staff",
                List.of("Staff Code", "Employee ID", "Full Name", "Employment Type"),
                Map.of()
        );
        assertThat(amb.needsConfirmation()).isTrue();
        assertThat(amb.ambiguousCandidates()).containsKey("teacherCode");
        assertThat(amb.ambiguousCandidates().get("teacherCode")).containsExactlyInAnyOrder("Staff Code", "Employee ID");
        assertThat(amb.mappedFields()).doesNotContainKey("teacherCode");
    }

    @Test
    void blankAndCanonicalFixtureATemplatesParseWithExactCountsAndZeroErrors() throws Exception {
        byte[] blank = generator.generateTemplate(false);
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(blank))) {
            assertThat(wb.getNumberOfSheets()).isEqualTo(12);
        }
        SecureParseResult blankRes = parser.parse(blank);
        assertThat(blankRes.securityIssues()).isEmpty();
        assertThat(blankRes.sheets()).hasSize(11);

        byte[] sample = generator.generateTemplate(true);
        SecureParseResult sampleRes = parser.parse(sample);
        assertThat(sampleRes.securityIssues()).isEmpty();

        Map<ImportSheetType, RawSheetData> typed = new EnumMap<>(ImportSheetType.class);
        Map<String, Map<String, String>> mapping = new LinkedHashMap<>();
        for (RawSheetData raw : sampleRes.sheets().values()) {
            ImportSheetType st = ImportColumnAliases.detectSheetType(raw.sheetName());
            assertThat(st).isNotNull();
            SheetMappingProposal prop = ImportColumnAliases.proposeMapping(st, raw.sheetName(), raw.headers(), Map.of());
            assertThat(prop.needsConfirmation()).as("Sheet %s mapping", st).isFalse();
            typed.put(st, raw);
            mapping.put(st.name(), prop.mappedFields());
        }

        ValidationResult vr = validator.parseAndValidate(typed, mapping, ConflictMode.CREATE_ONLY, emptyDb());
        assertThat(vr.issues().stream().filter(i -> i.severity() == IssueSeverity.ERROR).toList()).isEmpty();
        assertThat(vr.payload().teachers()).hasSize(44);
        assertThat(vr.payload().standards()).hasSize(6);
        assertThat(vr.payload().divisions()).hasSize(22);
        assertThat(vr.payload().subjects()).hasSize(13);
        assertThat(vr.payload().assignments()).hasSize(264);
        assertThat(vr.payload().lockedLessons()).hasSize(6); // 4 singles + 2 doubles = 8 periods
        assertThat(vr.payload().lockedLessons().stream().mapToInt(l -> l.durationPeriods()).sum()).isEqualTo(8);
    }

    @Test
    void validatorCatchesArithmeticCalendarDuplicateWorkloadAndLockErrors() {
        Map<ImportSheetType, RawSheetData> sheets = new EnumMap<>(ImportSheetType.class);
        Map<String, Map<String, String>> mapping = new LinkedHashMap<>();

        sheets.put(ImportSheetType.CALENDAR, new RawSheetData("Academic Calendar",
                List.of("Day (1-7)*", "Working Day*", "Slot #*", "Slot Type*", "Label*", "Start Time*", "End Time*"),
                List.of(
                        new RawRow(3, List.of("1", "TRUE", "1", "TEACHING", "P1", "08:00", "08:45")),
                        new RawRow(4, List.of("1", "TRUE", "2", "TEACHING", "P2", "08:30", "09:15")) // overlap!
                )));
        sheets.put(ImportSheetType.STANDARDS, new RawSheetData("Standards",
                List.of("Standard Code*", "Standard Name*", "Sort Order"),
                List.of(
                        new RawRow(3, List.of("V", "V", "1")),
                        new RawRow(4, List.of("V", "V dup", "2")) // dup code!
                )));
        sheets.put(ImportSheetType.DIVISIONS, new RawSheetData("Class Divisions",
                List.of("Standard Code*", "Division Code*", "Division Name"),
                List.of(new RawRow(3, List.of("V", "G1", "G1")))));
        sheets.put(ImportSheetType.SUBJECTS, new RawSheetData("Subjects",
                List.of("Subject Code*", "Subject Name*", "Category*", "Color Hex"),
                List.of(new RawRow(3, List.of("SCI", "Science", "CORE", "#059669")))));
        sheets.put(ImportSheetType.TEACHERS, new RawSheetData("Teachers",
                List.of("Teacher Code*", "Teacher Name*", "Employment Type*", "Is Principal"),
                List.of(new RawRow(3, List.of("T1", "Alice", "FULL_TIME", "FALSE")))));
        sheets.put(ImportSheetType.WORKLOAD, new RawSheetData("Teacher Workload",
                List.of("Teacher Code*", "Teaching Enabled*", "Max Daily*", "Max Weekly*", "Min Free / Day", "Max Consecutive", "Target Weekly"),
                List.of(new RawRow(3, List.of("T1", "TRUE", "4", "4", "0", "4", "")))));
        sheets.put(ImportSheetType.CURRICULUM, new RawSheetData("Curriculum",
                List.of("Standard Code*", "Division Code", "Subject Code*", "Weekly Periods*", "Single Periods*", "Double Blocks*", "Daily Max", "Min Days"),
                List.of(new RawRow(3, List.of("V", "", "SCI", "5", "2", "1", "2", "1"))))); // 2 + 2*1 = 4 != 5!
        sheets.put(ImportSheetType.ELIGIBILITY, new RawSheetData("Teacher Eligibility",
                List.of("Teacher Code*", "Subject Code*", "Standard Code"),
                List.of(new RawRow(3, List.of("T1", "SCI", "")))));
        sheets.put(ImportSheetType.ASSIGNMENTS, new RawSheetData("Teaching Assignments",
                List.of("Standard Code*", "Division Code*", "Subject Code*", "Teacher Code*"),
                List.of(new RawRow(3, List.of("V", "G1", "SCI", "T1"))))); // 5 > cap 4!
        sheets.put(ImportSheetType.LOCKED_LESSONS, new RawSheetData("Locked Lessons",
                List.of("Standard Code*", "Division Code*", "Subject Code*", "Teacher Code*", "Day (1-7)*", "Teaching Period #*", "Duration (1 or 2)*", "Reason"),
                List.of(
                        new RawRow(3, List.of("V", "G1", "SCI", "T1", "1", "1", "1", "a")),
                        new RawRow(4, List.of("V", "G1", "SCI", "T1", "1", "1", "1", "b")) // clash!
                )));

        for (var e : sheets.entrySet()) {
            mapping.put(e.getKey().name(),
                    ImportColumnAliases.proposeMapping(e.getKey(), e.getValue().sheetName(), e.getValue().headers(), Map.of()).mappedFields());
        }
        ValidationResult vr = validator.parseAndValidate(sheets, mapping, ConflictMode.CREATE_ONLY, emptyDb());
        assertThat(vr.issues()).extracting(ImportIssue::code).contains(
                "CALENDAR_OVERLAP",
                "DUPLICATE_STANDARD_CODE",
                "LESSON_BLOCK_MISMATCH",
                "LOCKED_CLASS_CLASH"
        );
    }

    @Test
    void errorWorkbookSanitizesFormulaInjectionValues() throws Exception {
        byte[] errWb = generator.generateErrorWorkbook("bad.xlsx", List.of(
                new ImportIssue("Teachers", 3, "Teacher Name", "=cmd|' /C calc'!A0", IssueSeverity.ERROR,
                        "INVALID_TEACHER_ROW", "Bad row", "Fix name")
        ));
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(errWb))) {
            String cellVal = wb.getSheetAt(0).getRow(1).getCell(3).getStringCellValue();
            assertThat(cellVal).startsWith("'");
        }
    }

    private static byte[] zipWithEntries(Map<String, String> entries) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(out)) {
            for (var e : entries.entrySet()) {
                zos.putNextEntry(new ZipEntry(e.getKey()));
                zos.write(e.getValue().getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }
        }
        return out.toByteArray();
    }
}
