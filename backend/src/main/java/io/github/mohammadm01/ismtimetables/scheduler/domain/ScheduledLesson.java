package io.github.mohammadm01.ismtimetables.scheduler.domain;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable decoded placement of a single lesson block (duration 1 or 2) produced by a solver run.
 * Preserves stable original UUID identities, working day, start slot, ordered occupied slots,
 * duration, locked/generated origin, and optional Phase F13 {@code roomId}.
 */
public record ScheduledLesson(
        UUID assignmentId,
        UUID classSectionId,
        UUID subjectId,
        UUID teacherId,
        UUID dayId,
        UUID startSlotId,
        int durationPeriods,
        List<UUID> occupiedSlotIds,
        boolean locked,
        UUID roomId
) {
    /** Backward-compatible 9-arg constructor without room allocation. */
    public ScheduledLesson(
            UUID assignmentId,
            UUID classSectionId,
            UUID subjectId,
            UUID teacherId,
            UUID dayId,
            UUID startSlotId,
            int durationPeriods,
            List<UUID> occupiedSlotIds,
            boolean locked
    ) {
        this(assignmentId, classSectionId, subjectId, teacherId, dayId, startSlotId,
                durationPeriods, occupiedSlotIds, locked, null);
    }

    public ScheduledLesson {
        Objects.requireNonNull(assignmentId, "assignmentId must not be null");
        Objects.requireNonNull(classSectionId, "classSectionId must not be null");
        Objects.requireNonNull(subjectId, "subjectId must not be null");
        Objects.requireNonNull(teacherId, "teacherId must not be null");
        Objects.requireNonNull(dayId, "dayId must not be null");
        Objects.requireNonNull(startSlotId, "startSlotId must not be null");
        occupiedSlotIds = List.copyOf(occupiedSlotIds);
        if (occupiedSlotIds.size() != durationPeriods) {
            throw new IllegalArgumentException(
                    "occupiedSlotIds size (" + occupiedSlotIds.size() + ") must equal durationPeriods (" + durationPeriods + ").");
        }
        if (!occupiedSlotIds.get(0).equals(startSlotId)) {
            throw new IllegalArgumentException("startSlotId must match occupiedSlotIds.get(0).");
        }
    }
}
