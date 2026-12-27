# Reporting & Export Module LLD — iSM Timetables

**Document Status:** `PROPOSED` (Phase 4 Design — Illustrative Java Signatures Only)  
**Module:** `reporting` | **Owned Tables:** None (strictly **read-only** consumer of `timetable` and `schoolconfig` ports!)

---

## 1. Core Classes & Interfaces

```java
public interface ReportExporter {
    ExportFormat format(); // XLSX, PDF (PRINT handled by frontend HTML/CSS)
    ExportArtifact export(ExportPayload payload, OutputStream out);
}

public class ReportDataAssembler {
    // Uses historical frozen labels (BR-021) when version is PUBLISHED/SUPERSEDED/ARCHIVED!
    public MasterTimetableView assembleMaster(TenantContext ctx, TimetableVersionId versionId);
    public ClassTimetableView assembleClass(TenantContext ctx, TimetableVersionId versionId, ClassSectionId classId);
    public TeacherTimetableView assembleTeacher(TenantContext ctx, TimetableVersionId versionId, TeacherId teacherId);
    public TeacherWorkloadReport assembleWorkload(TenantContext ctx, TimetableVersionId versionId);
    public FreePeriodReport assembleFreePeriods(TenantContext ctx, TimetableVersionId versionId);
}

public class ExcelReportExporter implements ReportExporter {
    // Apache POI SXSSFWorkbook (streaming window, disposes temp files in finally!)
    // Applies FormulaInjectionSanitizer on every plain-text cell (BR-017)
    // Sanitizes/deduplicates Excel sheet names (<= 31 chars, no []:*?/\ chars)
}

public interface PdfReportExporter extends ReportExporter {
    // Library behind port until OQ-019 review completes (io.github.openhtmltopdf fork vs alternatives)
}

public final class FormulaInjectionSanitizer {
    // Prefixes leading '=', '+', '-', '@', '\t', '\r' with single quote '\'' for text cells
    public static String sanitizeTextCell(String raw);
}
```

---

## 2. Export Quality & Safety Rules
1. **Tenant Authorization:** Every download checks `SchoolAuthorizationService.requirePrincipal(ctx, version.schoolId())` **before** assembling rows.
2. **Historical Label Consistency:** For `PUBLISHED`/`SUPERSEDED` versions, `ReportDataAssembler` reads `historical_teacher_name`, `historical_subject_name`, `historical_class_name`, and `historical_labels_jsonb` — **never** joining live renamed catalog strings (`BR-021`).
3. **Excel Worksheet Name Safety:** Truncate to `<= 31` chars, strip invalid characters (`\`, `/`, `?`, `*`, `[`, `]`, `:`), and append numeric suffixes (`_2`, `_3`) when two teachers share identical display names (`A. Sharma`, `BR-004`!) so POI never throws duplicate-sheet exceptions!
4. **Formula Injection (`BR-017`):** Every user-supplied text value runs through `FormulaInjectionSanitizer.sanitizeTextCell(...)` (`AC-018`).
5. **Streaming & Resource Cleanup:** Use `SXSSFWorkbook` inside `try-with-resources` + `workbook.dispose()` to delete temporary XML files; enforce bounded row/tab limits and deterministic sorting (days → period sequence → class/teacher ID).
6. **Print Layouts (V1.0):** Frontend renders print-optimized HTML/CSS (`@media print`, A3/A4 landscape, clean page breaks per class/teacher) from `ReportDataAssembler` JSON DTOs (`FR-063`).
7. **Deferred Bulk Imports (`FR-058`, `FR-059`, V1.3):** Keep future import port boundary documented separately (`ExcelImportParser` w/ decompression-ratio zip-bomb guard `EC-010` and row-level atomic error reports) — **NOT promoted into V1.0 implementation scope!**

---

## Related Documentation
- [Requirements — Exports & Print](../01-requirements.md#19-excel-imports-exports-pdf--printing)
- [Open Question `OQ-019` (PDF Library)](../01-requirements.md#8-product-decision-register-oq-001oq-020)
