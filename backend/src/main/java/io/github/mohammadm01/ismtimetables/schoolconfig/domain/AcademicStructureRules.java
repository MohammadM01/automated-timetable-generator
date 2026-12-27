package io.github.mohammadm01.ismtimetables.schoolconfig.domain;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Pure, safe, non-executable normalization and bulk division-label generation utilities.
 */
public final class AcademicStructureRules {

    public static final int MAX_STANDARD_CODE_LENGTH = 20;
    public static final int MAX_STANDARD_NAME_LENGTH = 60;
    public static final int MAX_DIVISION_LABEL_LENGTH = 20;
    public static final int MAX_BULK_DIVISION_COUNT = 50;

    private static final Pattern WHITESPACE_RUN = Pattern.compile("\\s+");
    private static final Pattern SAFE_PREFIX = Pattern.compile("^[\\p{L}\\p{N} _\\-/]{1,16}$");

    private AcademicStructureRules() {
    }

    /**
     * Trims and collapses internal whitespace runs while preserving Unicode letters.
     */
    public static String normalizeDisplayText(String raw) {
        if (raw == null) {
            return "";
        }
        return WHITESPACE_RUN.matcher(raw.trim()).replaceAll(" ");
    }

    public static String normalizeCode(String raw) {
        return normalizeDisplayText(raw).toUpperCase(Locale.ROOT);
    }

    public static String normalizedKey(String raw) {
        return normalizeDisplayText(raw).toLowerCase(Locale.ROOT);
    }

    public static String formatClassDisplayLabel(String standardName, String divisionLabel) {
        return normalizeDisplayText(standardName) + " " + normalizeDisplayText(divisionLabel);
    }

    public static List<String> generateNumberedLabels(String rawPrefix, int startNumber, int count) {
        String prefix = normalizeDisplayText(rawPrefix);
        if (prefix.isEmpty() || !SAFE_PREFIX.matcher(prefix).matches()) {
            throw new IllegalArgumentException(
                    "prefix must be 1-16 characters containing only letters, digits, spaces, '-', '_', or '/'.");
        }
        if (startNumber < 0) {
            throw new IllegalArgumentException("startNumber must be non-negative.");
        }
        if (count < 1 || count > MAX_BULK_DIVISION_COUNT) {
            throw new IllegalArgumentException(
                    "count must be between 1 and " + MAX_BULK_DIVISION_COUNT + ".");
        }
        // Guard integer overflow explicitly (startNumber + count - 1)
        if ((long) startNumber + (long) count - 1L > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Generated division numbers exceed the supported integer range.");
        }

        List<String> labels = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            String candidate = prefix + (startNumber + i);
            if (candidate.length() > MAX_DIVISION_LABEL_LENGTH) {
                throw new IllegalArgumentException(
                        "Generated division label '" + candidate + "' exceeds maximum length of "
                                + MAX_DIVISION_LABEL_LENGTH + ".");
            }
            labels.add(candidate);
        }
        return labels;
    }

    public static List<String> validateExplicitLabels(List<String> rawLabels) {
        if (rawLabels == null || rawLabels.isEmpty()) {
            throw new IllegalArgumentException("At least one division label is required.");
        }
        if (rawLabels.size() > MAX_BULK_DIVISION_COUNT) {
            throw new IllegalArgumentException(
                    "At most " + MAX_BULK_DIVISION_COUNT + " divisions may be created in one bulk request.");
        }

        List<String> normalized = new ArrayList<>(rawLabels.size());
        Set<String> seenKeys = new HashSet<>();
        for (String raw : rawLabels) {
            String label = normalizeDisplayText(raw);
            if (label.isEmpty()) {
                throw new IllegalArgumentException("Division labels must not be blank.");
            }
            if (label.length() > MAX_DIVISION_LABEL_LENGTH) {
                throw new IllegalArgumentException(
                        "Division label '" + label + "' exceeds maximum length of " + MAX_DIVISION_LABEL_LENGTH + ".");
            }
            if (!seenKeys.add(label.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException(
                        "Duplicate division label '" + label + "' in bulk request (case-insensitive).");
            }
            normalized.add(label);
        }
        return normalized;
    }
}
