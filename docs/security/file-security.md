# File Upload & Export Security — iSM Timetables

**Document Status:** `PROPOSED` (Phase 5 Design)

---

## 1. School Logo Upload (`PUT /api/v1/school/logo` — V1.0)
- **Allowed Formats:** **PNG** (`image/png`) and **JPEG** (`image/jpeg`) **only** — **SVG explicitly rejected** (prevents stored XSS scripts inside SVG!).
- **Validation:** Extension check + declared MIME check + **binary magic-byte signature verification** (`89 50 4E 47` / `FF D8 FF`) + image decode dimension check (blocks decompression bombs, e.g., max `2048×2048`).
- **Size Cap:** Proposed default **`2 MB`** (rejects larger payloads w/ **`413 FILE_TOO_LARGE`**).
- **Storage Hygiene:** Never store under executable web root or using client-supplied filename! Generate opaque UUID storage key (or PostgreSQL `bytea` for small logos initially), serve strictly with `Content-Type` matching verified format + `X-Content-Type-Options: nosniff` + `Content-Disposition: inline` (safe raster image) and tenant check.

---

## 2. Generated Excel Exports (`GET .../exports/excel` — V1.0)
- **Formula-Injection Neutralization (`FR-060`, `BR-017`):** Every plain-text cell starting with `=`, `+`, `-`, `@`, `\t`, or `\r` is prefixed safely (e.g., leading `'`) via `FormulaInjectionSanitizer` before writing via Apache POI.
- **Streaming & Memory Cap:** Use `SXSSFWorkbook` (flushing row window to disk temp buffer) **outside** any DB transaction, disposing temp files strictly in a `finally` block (`workbook.dispose()`).
- **Safe Headers:** `Content-Disposition: attachment; filename="ism-timetable-<sanitized>.xlsx"`, `Cache-Control: no-store`, `X-Content-Type-Options: nosniff`.
- **No Permanent Public URLs:** Every export enforces live session auth + tenant verification.
- **Client Cancellation / Network Abort:** Catch broken-pipe `IOException` quietly (INFO/DEBUG) and clean temp files cleanly.

---

## 3. Server-Side PDF Rendering (`OQ-019` — Conditional V1.0)
- **Untrusted HTML & SSRF Guard:** Escape all school/teacher/subject labels before template rendering; configure PDF engine to **disable external network URI, remote font, remote image, and `file://` fetches** (`THR-16`).
- **Resource Limits:** Cap concurrent PDF renders + wall-time limit; return **`503 EXPORT_PDF_UNAVAILABLE`** if disabled pending library review (`OQ-019`).

---

## 4. Future Excel Bulk Imports (V1.3 Deferred — Controls Reserved)
- Size cap (e.g., `5 MB`), `.xlsx` only (reject legacy `.xls`/`.xlsm` macros), Apache POI `ZipSecureFile.setMinInflateRatio(...)` & max entry count/size (blocks **zip bombs**, `EC-010`), XXE disabled on XML parsers, formula evaluation **disabled** (read raw values safely), row-count cap, atomic validation before DB commit (`BR-016`), temp file deletion in `finally`.
- **Planned Tests:** `SEC-IT-019`–`021`.
