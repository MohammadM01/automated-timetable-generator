package io.github.mohammadm01.ismtimetables.reporting.domain;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Security and format sanitization utilities shared across XLSX, PDF, and HTTP download headers.
 * Prevents spreadsheet formula injection, invalid/duplicate/long Excel sheet names,
 * XML/XSL-FO injection, and HTTP header / path-traversal attacks.
 */
public final class ReportSanitizers {

    private static final Pattern INVALID_SHEET_CHARS = Pattern.compile("[\\\\/?*\\[\\]:]");
    private static final Pattern UNSAFE_FILENAME_CHARS = Pattern.compile("[^A-Za-z0-9._-]+");
    private static final int MAX_SHEET_NAME_LEN = 31;

    private ReportSanitizers() {
    }

    /**
     * Neutralizes spreadsheet formula injection (CWE-1236) while keeping literal text readable.
     */
    public static String safeExcelText(String raw) {
        if (raw == null) return "";
        if (raw.isEmpty()) return "";
        char first = raw.charAt(0);
        if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r') {
            return "'" + raw;
        }
        return raw;
    }

    /**
     * Sanitizes a single Excel sheet name and enforces uniqueness within the 31-character limit.
     */
    public static String uniqueSheetName(String preferred, Set<String> usedLowercase) {
        String cleaned = preferred == null ? "Sheet" : INVALID_SHEET_CHARS.matcher(preferred).replaceAll(" ");
        cleaned = cleaned.replaceAll("\\s+", " ").trim();
        while (cleaned.startsWith("'")) cleaned = cleaned.substring(1).trim();
        while (cleaned.endsWith("'")) cleaned = cleaned.substring(0, cleaned.length() - 1).trim();
        if (cleaned.isEmpty()) cleaned = "Sheet";

        String base = cleaned.length() > MAX_SHEET_NAME_LEN ? cleaned.substring(0, MAX_SHEET_NAME_LEN).trim() : cleaned;
        if (base.isEmpty()) base = "Sheet";

        if (usedLowercase.add(base.toLowerCase(Locale.ROOT))) {
            return base;
        }
        for (int n = 2; n < 10_000; n++) {
            String suffix = " (" + n + ")";
            int maxBase = MAX_SHEET_NAME_LEN - suffix.length();
            String truncated = base.length() > maxBase ? base.substring(0, maxBase).trim() : base;
            while (truncated.endsWith("'")) truncated = truncated.substring(0, truncated.length() - 1).trim();
            if (truncated.isEmpty()) truncated = "S";
            String candidate = truncated + suffix;
            if (usedLowercase.add(candidate.toLowerCase(Locale.ROOT))) {
                return candidate;
            }
        }
        throw new IllegalStateException("Could not allocate unique Excel sheet name for: " + preferred);
    }

    public static Set<String> newSheetNameRegistry() {
        return new HashSet<>();
    }

    /**
     * Builds a safe RFC-6266 download filename free of path traversal, quotes, and CRLF.
     */
    public static String safeDownloadFilename(String rawBase, String extension) {
        String base = rawBase == null ? "ism-report" : rawBase.replaceAll("[\\r\\n\"\\\\/]+", "-");
        base = UNSAFE_FILENAME_CHARS.matcher(base).replaceAll("-").replaceAll("-{2,}", "-");
        base = base.replaceAll("^[-.]+|[-.]+$", "");
        if (base.isEmpty()) base = "ism-report";
        if (base.length() > 80) base = base.substring(0, 80).replaceAll("[-.]+$", "");
        String ext = extension.startsWith(".") ? extension : "." + extension;
        return base + ext;
    }

    /**
     * Escapes XML 1.0 text & attributes and strips illegal XML 1.0 control characters.
     */
    public static String escapeXml(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(raw.length() + 16);
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c < 0x20 && c != '\t' && c != '\n' && c != '\r') continue;
            switch (c) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '"' -> sb.append("&quot;");
                case '\'' -> sb.append("&#39;");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }

    /**
     * Normalizes a 6-digit hex color or falls back safely to brand slate/blue.
     */
    public static String safeHexColor(String hex, String fallback) {
        if (hex != null && hex.matches("^#[0-9A-Fa-f]{6}$")) {
            return hex.toUpperCase(Locale.ROOT);
        }
        return fallback;
    }

    /**
     * Blends a hex color with white for readable cell backgrounds.
     */
    public static String pastelHex(String hex, double whiteMix) {
        String safe = safeHexColor(hex, "#2563EB");
        int r = Integer.parseInt(safe.substring(1, 3), 16);
        int g = Integer.parseInt(safe.substring(3, 5), 16);
        int b = Integer.parseInt(safe.substring(5, 7), 16);
        int mr = Math.min(255, (int) Math.round(r * (1.0 - whiteMix) + 255 * whiteMix));
        int mg = Math.min(255, (int) Math.round(g * (1.0 - whiteMix) + 255 * whiteMix));
        int mb = Math.min(255, (int) Math.round(b * (1.0 - whiteMix) + 255 * whiteMix));
        return String.format(Locale.ROOT, "#%02X%02X%02X", mr, mg, mb);
    }

    /**
     * Converts a hex color to an equivalent ink-saving light grayscale tint.
     */
    public static String grayscaleTint(String hex) {
        String safe = safeHexColor(hex, "#64748B");
        int r = Integer.parseInt(safe.substring(1, 3), 16);
        int g = Integer.parseInt(safe.substring(3, 5), 16);
        int b = Integer.parseInt(safe.substring(5, 7), 16);
        int lum = (int) Math.round(0.299 * r + 0.587 * g + 0.114 * b);
        int light = Math.min(250, Math.max(226, (int) Math.round(lum * 0.12 + 225)));
        return String.format(Locale.ROOT, "#%02X%02X%02X", light, light, light);
    }
}
