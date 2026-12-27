package io.github.mohammadm01.ismtimetables.schoolconfig.domain;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Pure, framework-independent subject normalization and BR-005 lesson block decomposition validator.
 * <p>
 * V1.0 supports single (1) and double (2) period blocks strictly:
 * {@code weeklyPeriods == singlePeriods + 2 * doubleBlocks}.
 * Triple/longer blocks ({@code FR-027}) remain deferred to V1.1+.
 * <p>
 * Complexity: {@code O(B)} where {@code B <= 2} (constant time and space).
 */
public final class LessonBlockRules {

    public static final int MAX_SUBJECT_CODE_LENGTH = 24;
    public static final int MAX_SUBJECT_NAME_LENGTH = 100;
    public static final int MAX_WEEKLY_PERIODS = 168;

    private static final Pattern HEX_COLOR = Pattern.compile("^#[0-9A-Fa-f]{6}$");

    private LessonBlockRules() {
    }

    public static String normalizeColorHex(String raw) {
        if (raw == null) {
            throw new IllegalArgumentException("colorHex is required.");
        }
        String trimmed = raw.trim();
        if (!HEX_COLOR.matcher(trimmed).matches()) {
            throw new IllegalArgumentException("colorHex must be a valid 6-digit hex color (e.g. #3B82F6).");
        }
        return trimmed.toUpperCase(java.util.Locale.ROOT);
    }

    /**
     * Validates and normalizes a V1.0 lesson block list against {@code weeklyPeriods}.
     * Rejects negative/zero counts, duplicate durations, durations outside {@code [1, 2]},
     * integer overflow, and any weighted sum mismatch (never auto-rounds or drops odd periods).
     */
    public static BlockBreakdown validateAndNormalize(
            int weeklyPeriods,
            List<BlockSpec> blocks,
            boolean allowZeroWeekly
    ) {
        if (weeklyPeriods < 0 || weeklyPeriods > MAX_WEEKLY_PERIODS) {
            throw new IllegalArgumentException(
                    "weeklyPeriods must be between 0 and " + MAX_WEEKLY_PERIODS + ".");
        }
        if (weeklyPeriods == 0 && !allowZeroWeekly) {
            throw new IllegalArgumentException(
                    "Standard-level weeklyPeriods must be at least 1 (zero is allowed only on a division override).");
        }
        if (blocks == null) {
            throw new IllegalArgumentException("blocks must not be null.");
        }

        if (weeklyPeriods == 0) {
            if (!blocks.isEmpty()) {
                throw new IllegalArgumentException(
                        "blocks must be empty when weeklyPeriods is 0.");
            }
            return new BlockBreakdown(0, 0, 0);
        }

        if (blocks.isEmpty()) {
            throw new IllegalArgumentException(
                    "blocks must explicitly decompose weeklyPeriods (" + weeklyPeriods + ").");
        }

        boolean sawSingle = false;
        boolean sawDouble = false;
        long singlePeriods = 0L;
        long doubleBlocks = 0L;

        for (BlockSpec b : blocks) {
            if (b == null) {
                throw new IllegalArgumentException("Block entry must not be null.");
            }
            if (b.durationPeriods() != 1 && b.durationPeriods() != 2) {
                throw new IllegalArgumentException(
                        "V1.0 supports only durationPeriods 1 (single) or 2 (double); got "
                                + b.durationPeriods() + ".");
            }
            if (b.count() <= 0) {
                throw new IllegalArgumentException(
                        "Block count must be strictly positive; got " + b.count() + ".");
            }
            if (b.durationPeriods() == 1) {
                if (sawSingle) {
                    throw new IllegalArgumentException("Duplicate block entry for durationPeriods=1.");
                }
                sawSingle = true;
                singlePeriods = b.count();
            } else {
                if (sawDouble) {
                    throw new IllegalArgumentException("Duplicate block entry for durationPeriods=2.");
                }
                sawDouble = true;
                doubleBlocks = b.count();
            }
        }

        // Guard overflow using exact long arithmetic before comparing to int weeklyPeriods
        long weightedSum;
        try {
            weightedSum = Math.addExact(singlePeriods, Math.multiplyExact(2L, doubleBlocks));
        } catch (ArithmeticException ex) {
            throw new IllegalArgumentException("Lesson block total overflows numeric bounds.");
        }

        if (weightedSum != weeklyPeriods) {
            throw new IllegalArgumentException(
                    "Sum of blocks (" + weightedSum + ") must exactly equal weeklyPeriods ("
                            + weeklyPeriods + "). Odd periods are never dropped or rounded.");
        }

        return new BlockBreakdown(weeklyPeriods, (int) singlePeriods, (int) doubleBlocks);
    }

    public record BlockSpec(int durationPeriods, int count) {
    }

    public record BlockBreakdown(int weeklyPeriods, int singlePeriods, int doubleBlocks) {
        public List<BlockSpec> toBlockSpecs() {
            if (weeklyPeriods == 0) {
                return List.of();
            }
            if (singlePeriods > 0 && doubleBlocks > 0) {
                return List.of(new BlockSpec(2, doubleBlocks), new BlockSpec(1, singlePeriods));
            }
            if (doubleBlocks > 0) {
                return List.of(new BlockSpec(2, doubleBlocks));
            }
            return List.of(new BlockSpec(1, singlePeriods));
        }
    }
}
