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

    /**
     * Computes a numeric academic sort rank for standard labels supporting Roman numerals
     * (I..XX -> 1..20), numeric grades (1..20), pre-primary labels, and graceful fallback
     * for custom school names (999 -> natural alphabetical tie-breaker).
     */
    public static int standardSortRank(String label) {
        if (label == null || label.isBlank()) return 999;
        String norm = label.trim().toUpperCase(Locale.ROOT)
                .replaceAll("^(STANDARD|STD|GRADE|CLASS)\\s+", "")
                .trim();
        if (norm.equals("NURSERY") || norm.equals("NUR")) return -3;
        if (norm.equals("LKG") || norm.equals("JR KG") || norm.equals("JKG")) return -2;
        if (norm.equals("UKG") || norm.equals("SR KG") || norm.equals("SKG") || norm.equals("KG")) return -1;
        if (norm.matches("^\\d+$")) {
            try { return Integer.parseInt(norm); } catch (NumberFormatException ignored) { return 999; }
        }
        int roman = parseRoman(norm);
        if (roman > 0) return roman;
        return 999;
    }

    private static int parseRoman(String s) {
        if (!s.matches("^[IVX]+$")) return -1;
        int total = 0;
        int prev = 0;
        for (int i = s.length() - 1; i >= 0; i--) {
            int val = switch (s.charAt(i)) {
                case 'I' -> 1;
                case 'V' -> 5;
                case 'X' -> 10;
                default -> 0;
            };
            if (val < prev) total -= val;
            else {
                total += val;
                prev = val;
            }
        }
        return total > 0 && total <= 30 ? total : -1;
    }

    /**
     * Natural numeric-aware comparator (e.g., T1, T2, ..., T10, T11 and G1, G2, ..., G10).
     */
    public static int naturalCompare(String a, String b) {
        String s1 = a == null ? "" : a;
        String s2 = b == null ? "" : b;
        int i = 0, j = 0;
        int n1 = s1.length(), n2 = s2.length();
        while (i < n1 && j < n2) {
            char c1 = s1.charAt(i);
            char c2 = s2.charAt(j);
            if (Character.isDigit(c1) && Character.isDigit(c2)) {
                int s1Start = i, s2Start = j;
                while (i < n1 && Character.isDigit(s1.charAt(i))) i++;
                while (j < n2 && Character.isDigit(s2.charAt(j))) j++;
                String num1 = s1.substring(s1Start, i).replaceFirst("^0+(?!$)", "");
                String num2 = s2.substring(s2Start, j).replaceFirst("^0+(?!$)", "");
                if (num1.length() != num2.length()) return Integer.compare(num1.length(), num2.length());
                int cmp = num1.compareTo(num2);
                if (cmp != 0) return cmp;
            } else {
                int cmp = Character.compare(Character.toLowerCase(c1), Character.toLowerCase(c2));
                if (cmp != 0) return cmp;
                i++;
                j++;
            }
        }
        return Integer.compare(n1 - i, n2 - j);
    }
}
