package io.github.mohammadm01.ismtimetables.scheduler.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Permutation-invariant canonical timetable representation and diversity calculator.
 * <p>
 * Two timetables that merely reorder lesson list entries or permute equivalent identical
 * lesson instances of the same assignment produce the exact same canonical SHA-256 hash
 * and zero diversity distance.
 */
public final class CanonicalTimetableFingerprint {

    private final String sha256Hex;
    private final Set<String> mutablePlacements;

    private CanonicalTimetableFingerprint(String sha256Hex, Set<String> mutablePlacements) {
        this.sha256Hex = sha256Hex;
        this.mutablePlacements = Set.copyOf(mutablePlacements);
    }

    public static CanonicalTimetableFingerprint of(List<ScheduledLesson> lessons) {
        Objects.requireNonNull(lessons, "lessons must not be null");
        List<String> canonicalAll = new ArrayList<>(lessons.size());
        Set<String> mutable = new HashSet<>();

        for (ScheduledLesson l : lessons) {
            List<UUID> sortedSlots = new ArrayList<>(l.occupiedSlotIds());
            sortedSlots.sort(UUID::compareTo);
            StringBuilder key = new StringBuilder(128);
            key.append(l.assignmentId())
                    .append('|')
                    .append(l.durationPeriods())
                    .append('|')
                    .append(l.locked() ? 'L' : 'G')
                    .append('|');
            for (int i = 0; i < sortedSlots.size(); i++) {
                if (i > 0) key.append(',');
                key.append(sortedSlots.get(i));
            }
            if (l.roomId() != null) {
                key.append("|R:").append(l.roomId());
            }
            String line = key.toString();
            canonicalAll.add(line);
            if (!l.locked()) {
                mutable.add(line);
            }
        }
        Collections.sort(canonicalAll);
        return new CanonicalTimetableFingerprint(sha256(canonicalAll), mutable);
    }

    public String sha256Hex() {
        return sha256Hex;
    }

    public Set<String> mutablePlacements() {
        return mutablePlacements;
    }

    public int mutableCount() {
        return mutablePlacements.size();
    }

    /**
     * Exact number of mutable lesson placements present in {@code this} that differ from {@code other}.
     * Excludes immutable locked placements.
     */
    public int changedMutablePlacementsComparedTo(CanonicalTimetableFingerprint other) {
        Objects.requireNonNull(other, "other must not be null");
        int changed = 0;
        for (String key : mutablePlacements) {
            if (!other.mutablePlacements.contains(key)) {
                changed++;
            }
        }
        return changed;
    }

    public double diversityPercentComparedTo(CanonicalTimetableFingerprint other) {
        int denom = Math.max(this.mutablePlacements.size(), other.mutablePlacements.size());
        if (denom == 0) return 0.0;
        return (changedMutablePlacementsComparedTo(other) * 100.0) / denom;
    }

    private static String sha256(List<String> sortedLines) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            for (String line : sortedLines) {
                md.update(line.getBytes(StandardCharsets.UTF_8));
                md.update((byte) '\n');
            }
            byte[] digest = md.digest();
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(Character.forDigit((b >>> 4) & 0x0F, 16));
                hex.append(Character.forDigit(b & 0x0F, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 MessageDigest unavailable.", ex);
        }
    }
}
