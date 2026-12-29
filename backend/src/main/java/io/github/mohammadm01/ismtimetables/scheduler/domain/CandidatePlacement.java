package io.github.mohammadm01.ismtimetables.scheduler.domain;

import java.util.Arrays;

/**
 * Sparse immutable candidate start placement for a single {@link LessonDemand}.
 * {@code roomIndex == -1} when room scheduling is disabled or the lesson is room-free.
 */
public record CandidatePlacement(
        int candidateIndex,
        int demandIndex,
        int assignmentIndex,
        int classIndex,
        int subjectIndex,
        int teacherIndex,
        int dayIndex,
        int durationPeriods,
        int startSlotIndex,
        int[] occupiedSlotIndices,
        int roomIndex
) {
    /** Backward-compatible 10-arg constructor without room index. */
    public CandidatePlacement(
            int candidateIndex,
            int demandIndex,
            int assignmentIndex,
            int classIndex,
            int subjectIndex,
            int teacherIndex,
            int dayIndex,
            int durationPeriods,
            int startSlotIndex,
            int[] occupiedSlotIndices
    ) {
        this(candidateIndex, demandIndex, assignmentIndex, classIndex, subjectIndex,
                teacherIndex, dayIndex, durationPeriods, startSlotIndex, occupiedSlotIndices, -1);
    }

    public CandidatePlacement {
        if (durationPeriods != 1 && durationPeriods != 2) {
            throw new IllegalArgumentException("CandidatePlacement durationPeriods must be 1 or 2.");
        }
        occupiedSlotIndices = occupiedSlotIndices.clone();
        if (occupiedSlotIndices.length != durationPeriods) {
            throw new IllegalArgumentException("occupiedSlotIndices length must equal durationPeriods.");
        }
    }

    @Override
    public int[] occupiedSlotIndices() {
        return occupiedSlotIndices.clone();
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (!(obj instanceof CandidatePlacement other)) return false;
        return candidateIndex == other.candidateIndex
                && demandIndex == other.demandIndex
                && assignmentIndex == other.assignmentIndex
                && classIndex == other.classIndex
                && subjectIndex == other.subjectIndex
                && teacherIndex == other.teacherIndex
                && dayIndex == other.dayIndex
                && durationPeriods == other.durationPeriods
                && startSlotIndex == other.startSlotIndex
                && roomIndex == other.roomIndex
                && Arrays.equals(occupiedSlotIndices, other.occupiedSlotIndices);
    }

    @Override
    public int hashCode() {
        int result = Integer.hashCode(candidateIndex);
        result = 31 * result + Integer.hashCode(demandIndex);
        result = 31 * result + Integer.hashCode(startSlotIndex);
        result = 31 * result + Integer.hashCode(roomIndex);
        result = 31 * result + Arrays.hashCode(occupiedSlotIndices);
        return result;
    }
}
