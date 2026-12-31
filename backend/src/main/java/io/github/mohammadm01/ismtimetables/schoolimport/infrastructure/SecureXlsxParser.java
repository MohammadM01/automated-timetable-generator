package io.github.mohammadm01.ismtimetables.schoolimport.infrastructure;

import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.ImportIssue;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.IssueSeverity;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.RawRow;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportModels.RawSheetData;
import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportSecurityLimits;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Component;

/**
 * Security-hardened Apache POI XLSX parser.
 * <ul>
 *   <li>Accepts valid OOXML XLSX magic bytes only (rejects encrypted OLE, legacy XLS, CSV, arbitrary ZIPs).</li>
 *   <li>Rejects macros ({@code vbaProject.bin}), external workbook links ({@code externalLinks/}), and zip bombs.</li>
 *   <li>Never evaluates spreadsheet formulas; rejects formula cells explicitly as blocking errors.</li>
 *   <li>Enforces bounded sheet, row, column, decompressed size, and elapsed-time limits.</li>
 *   <li>Never logs raw cell values or private school spreadsheet contents.</li>
 * </ul>
 */
@Component
public class SecureXlsxParser {

    private static final byte[] ZIP_MAGIC = {0x50, 0x4B, 0x03, 0x04};
    private static final byte[] OLE_MAGIC = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0};

    private final ImportSecurityLimits limits;

    public SecureXlsxParser(ImportSecurityLimits limits) {
        this.limits = limits;
        ZipSecureFile.setMinInflateRatio(0.01d);
        ZipSecureFile.setMaxEntrySize(limits.maxDecompressedBytes());
    }

    public record SecureParseResult(
            String sha256,
            Map<String, RawSheetData> sheets,
            List<ImportIssue> securityIssues
    ) {
    }

    public SecureParseResult parse(byte[] bytes) {
        return parse(bytes, 1);
    }

    public SecureParseResult parse(byte[] bytes, int headerRowOneBased) {
        int safeHeaderIdx = Math.max(0, Math.min(headerRowOneBased - 1, 20));
        long deadline = System.currentTimeMillis() + limits.maxProcessingMs();
        List<ImportIssue> issues = new ArrayList<>();

        if (bytes == null || bytes.length == 0) {
            issues.add(block("Workbook", 0, "File", "", "EMPTY_FILE",
                    "Uploaded file is empty.", "Download the template and populate at least one sheet."));
            return new SecureParseResult("", Map.of(), issues);
        }
        if (bytes.length > limits.maxFileBytes()) {
            issues.add(block("Workbook", 0, "File", (bytes.length / 1024) + " KB", "FILE_TOO_LARGE",
                    "File exceeds maximum allowed size of " + (limits.maxFileBytes() / (1024 * 1024)) + " MB.",
                    "Split the workbook into smaller module imports."));
            return new SecureParseResult(sha256(bytes), Map.of(), issues);
        }
        if (startsWith(bytes, OLE_MAGIC)) {
            issues.add(block("Workbook", 0, "File", "OLE/Encrypted", "ENCRYPTED_OR_LEGACY_XLS",
                    "Encrypted workbooks and legacy .xls files are not supported.",
                    "Save as an unencrypted .xlsx workbook and re-upload."));
            return new SecureParseResult(sha256(bytes), Map.of(), issues);
        }
        if (!startsWith(bytes, ZIP_MAGIC)) {
            issues.add(block("Workbook", 0, "File", "Unsupported format", "INVALID_XLSX_FORMAT",
                    "Only standard .xlsx Excel workbooks are accepted.",
                    "Upload a valid .xlsx file downloaded from Excel or our template."));
            return new SecureParseResult(sha256(bytes), Map.of(), issues);
        }

        // Pre-scan ZIP entries BEFORE opening with Apache POI (blocks macros, external refs, zip bombs)
        preScanZip(bytes, issues, deadline);
        if (!issues.isEmpty()) {
            return new SecureParseResult(sha256(bytes), Map.of(), issues);
        }

        Map<String, RawSheetData> parsedSheets = new LinkedHashMap<>();
        DataFormatter formatter = new DataFormatter(Locale.ROOT);
        try (InputStream is = new ByteArrayInputStream(bytes);
             Workbook wb = new XSSFWorkbook(is)) {
            if (wb.getNumberOfSheets() > limits.maxSheets()) {
                issues.add(block("Workbook", 0, "Sheets", String.valueOf(wb.getNumberOfSheets()), "TOO_MANY_SHEETS",
                        "Workbook has more than " + limits.maxSheets() + " sheets.",
                        "Remove extra sheets and re-upload."));
                return new SecureParseResult(sha256(bytes), Map.of(), issues);
            }

            for (int si = 0; si < wb.getNumberOfSheets(); si++) {
                checkDeadline(deadline);
                Sheet sheet = wb.getSheetAt(si);
                String sheetName = sheet.getSheetName() == null ? "Sheet" + (si + 1) : sheet.getSheetName().trim();
                if (sheetName.equalsIgnoreCase("Instructions")) continue;

                int lastRow = sheet.getLastRowNum();
                if (lastRow > limits.maxRowsPerSheet() + 5) {
                    issues.add(block(sheetName, 0, "Rows", String.valueOf(lastRow), "TOO_MANY_ROWS",
                            "Sheet exceeds maximum row limit (" + limits.maxRowsPerSheet() + ").",
                            "Reduce rows or split into separate module imports."));
                    continue;
                }

                Row headerRow = sheet.getRow(safeHeaderIdx);
                if (headerRow == null) continue;
                int lastCol = Math.min(headerRow.getLastCellNum(), limits.maxColsPerSheet());
                if (headerRow.getLastCellNum() > limits.maxColsPerSheet()) {
                    issues.add(block(sheetName, safeHeaderIdx + 1, "Columns", String.valueOf(headerRow.getLastCellNum()), "TOO_MANY_COLUMNS",
                            "Sheet exceeds maximum column limit (" + limits.maxColsPerSheet() + ").",
                            "Remove unused columns and re-upload."));
                    continue;
                }
                List<String> headers = new ArrayList<>();
                for (int c = 0; c < lastCol; c++) {
                    Cell hc = headerRow.getCell(c);
                    headers.add(hc == null ? "" : readSafeString(hc, formatter, sheetName, safeHeaderIdx + 1, "Header", issues));
                }

                // Skip optional description row generated by our master template if marker present
                int dataStart = safeHeaderIdx + 1;
                Row rowAfterHeader = sheet.getRow(dataStart);
                if (isDescriptionRow(rowAfterHeader, formatter)) {
                    dataStart = safeHeaderIdx + 2;
                }

                List<RawRow> rows = new ArrayList<>();
                for (int ri = dataStart; ri <= lastRow; ri++) {
                    checkDeadline(deadline);
                    Row row = sheet.getRow(ri);
                    if (row == null) continue;
                    List<String> vals = new ArrayList<>(lastCol);
                    boolean anyNonEmpty = false;
                    for (int c = 0; c < lastCol; c++) {
                        Cell cell = row.getCell(c);
                        String colName = c < headers.size() && !headers.get(c).isBlank() ? headers.get(c) : "Col " + (c + 1);
                        String v = cell == null ? "" : readSafeString(cell, formatter, sheetName, ri + 1, colName, issues);
                        if (!v.isEmpty()) anyNonEmpty = true;
                        vals.add(v);
                    }
                    if (anyNonEmpty) {
                        rows.add(new RawRow(ri + 1, vals));
                    }
                }
                parsedSheets.put(sheetName, new RawSheetData(sheetName, headers, rows));
            }
        } catch (IllegalStateException timeout) {
            issues.add(block("Workbook", 0, "File", "", "PARSE_TIMEOUT",
                    "Workbook took too long to process.", "Upload a smaller or simpler workbook."));
        } catch (Exception ex) {
            issues.add(block("Workbook", 0, "File", "", "CORRUPT_XLSX",
                    "Could not read XLSX structure safely.", "Re-save the file as standard .xlsx and retry."));
        }
        return new SecureParseResult(sha256(bytes), parsedSheets, issues);
    }

    private void preScanZip(byte[] bytes, List<ImportIssue> issues, long deadline) {
        long totalUncompressed = 0L;
        int entries = 0;
        boolean hasWorkbookXml = false;
        byte[] buf = new byte[8192];
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                checkDeadline(deadline);
                entries += 1;
                if (entries > 512) {
                    issues.add(block("Workbook", 0, "ZIP", String.valueOf(entries), "ZIP_TOO_MANY_ENTRIES",
                            "Workbook archive contains too many internal entries.", "Upload a clean .xlsx file."));
                    return;
                }
                String name = entry.getName().toLowerCase(Locale.ROOT);
                if (name.contains("vbaproject.bin") || name.endsWith(".bin") && name.contains("vba")) {
                    issues.add(block("Workbook", 0, "Security", "Macro", "MACROS_NOT_ALLOWED",
                            "Macro-enabled workbooks are blocked for security.", "Save as plain .xlsx without macros."));
                    return;
                }
                if (name.contains("externallinks/")) {
                    issues.add(block("Workbook", 0, "Security", "External link", "EXTERNAL_LINKS_NOT_ALLOWED",
                            "External workbook links are not allowed.", "Copy values only into the template."));
                    return;
                }
                if (name.equals("xl/workbook.xml")) hasWorkbookXml = true;
                int n;
                while ((n = zis.read(buf)) > 0) {
                    totalUncompressed += n;
                    if (totalUncompressed > limits.maxDecompressedBytes()) {
                        issues.add(block("Workbook", 0, "Size", "Exceeded", "DECOMPRESSED_LIMIT_EXCEEDED",
                                "Decompressed workbook content exceeds the "
                                        + (limits.maxDecompressedBytes() / (1024 * 1024)) + " MB safety cap.",
                                "Remove embedded images or extra formatting and re-upload."));
                        return;
                    }
                }
            }
        } catch (IllegalStateException timeout) {
            issues.add(block("Workbook", 0, "File", "", "PARSE_TIMEOUT",
                    "Workbook scan timed out.", "Upload a smaller workbook."));
            return;
        } catch (IOException ex) {
            issues.add(block("Workbook", 0, "File", "", "INVALID_ZIP",
                    "File archive is unreadable or corrupted.", "Re-save as a clean .xlsx workbook."));
            return;
        }
        if (!hasWorkbookXml) {
            issues.add(block("Workbook", 0, "File", "", "NOT_AN_XLSX_WORKBOOK",
                    "Archive does not contain a valid Excel workbook structure.", "Use the downloadable .xlsx template."));
        }
    }

    private static String readSafeString(
            Cell cell,
            DataFormatter formatter,
            String sheet,
            int rowNum,
            String col,
            List<ImportIssue> issues
    ) {
        if (cell.getCellType() == CellType.FORMULA) {
            issues.add(block(sheet, rowNum, col, "=<formula>", "FORMULA_NOT_ALLOWED",
                    "Formula cells are rejected for security and accuracy.",
                    "Paste plain values only (Ctrl+Shift+V) and re-upload."));
            return "";
        }
        String raw = formatter.formatCellValue(cell);
        return raw == null ? "" : raw.trim();
    }

    private static boolean isDescriptionRow(Row row1, DataFormatter formatter) {
        if (row1 == null) return false;
        Cell first = row1.getCell(0);
        if (first == null) return false;
        String val = formatter.formatCellValue(first);
        return val != null && val.trim().startsWith("[DESC]");
    }

    private static void checkDeadline(long deadline) {
        if (System.currentTimeMillis() > deadline) {
            throw new IllegalStateException("timeout");
        }
    }

    private static boolean startsWith(byte[] data, byte[] magic) {
        if (data.length < magic.length) return false;
        for (int i = 0; i < magic.length; i++) {
            if (data[i] != magic[i]) return false;
        }
        return true;
    }

    private static ImportIssue block(
            String sheet, int row, String col, String val, String code, String msg, String fix
    ) {
        return new ImportIssue(sheet, row, col, val, IssueSeverity.ERROR, code, msg, fix);
    }

    public static String sha256(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
