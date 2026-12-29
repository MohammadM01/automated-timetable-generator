package io.github.mohammadm01.ismtimetables.scheduler.domain;

import java.util.List;

/**
 * Immutable sparse candidate placement domain plus deterministic reverse indexes for
 * efficient CP-SAT constraint construction.
 * <p>
 * Complexity: {@code O(P)} storage where {@code P} is total valid candidate placements
 * (each double block appears in reverse indexes of <em>both</em> occupied slots).
 * {@code byRoomSlot} is empty when room scheduling is disabled.
 */
public final class CandidateDomain {

    private static final int[] EMPTY = new int[0];

    private final List<CandidatePlacement> allCandidates;
    private final int numSlots;
    private final int[][] byDemand;
    private final int[][] byAssignment;
    private final int[][] byTeacherSlot; // index = teacherIdx * numSlots + slotIdx
    private final int[][] byClassSlot;   // index = classIdx * numSlots + slotIdx
    private final int[][] byRoomSlot;    // index = roomIdx * numSlots + slotIdx (empty when rooms disabled)
    private final int[][] byDay;
    private final int singleCandidateCount;
    private final int doubleCandidateCount;

    CandidateDomain(
            List<CandidatePlacement> allCandidates,
            int numSlots,
            int[][] byDemand,
            int[][] byAssignment,
            int[][] byTeacherSlot,
            int[][] byClassSlot,
            int[][] byRoomSlot,
            int[][] byDay,
            int singleCandidateCount,
            int doubleCandidateCount
    ) {
        this.allCandidates = List.copyOf(allCandidates);
        this.numSlots = numSlots;
        this.byDemand = byDemand;
        this.byAssignment = byAssignment;
        this.byTeacherSlot = byTeacherSlot;
        this.byClassSlot = byClassSlot;
        this.byRoomSlot = byRoomSlot == null ? new int[0][] : byRoomSlot;
        this.byDay = byDay;
        this.singleCandidateCount = singleCandidateCount;
        this.doubleCandidateCount = doubleCandidateCount;
    }

    public List<CandidatePlacement> allCandidates() { return allCandidates; }
    public int totalCandidates() { return allCandidates.size(); }
    public int singleCandidateCount() { return singleCandidateCount; }
    public int doubleCandidateCount() { return doubleCandidateCount; }

    public int[] candidatesForDemand(int demandIdx) {
        return byDemand[demandIdx].clone();
    }

    public int[] candidatesForAssignment(int assignmentIdx) {
        return byAssignment[assignmentIdx].clone();
    }

    public int[] candidatesForTeacherSlot(int teacherIdx, int slotIdx) {
        return byTeacherSlot[teacherIdx * numSlots + slotIdx].clone();
    }

    public int[] candidatesForClassSlot(int classIdx, int slotIdx) {
        return byClassSlot[classIdx * numSlots + slotIdx].clone();
    }

    public int[] candidatesForRoomSlot(int roomIdx, int slotIdx) {
        if (byRoomSlot.length == 0) return EMPTY;
        int idx = roomIdx * numSlots + slotIdx;
        if (idx < 0 || idx >= byRoomSlot.length) return EMPTY;
        return byRoomSlot[idx].clone();
    }

    public int[] candidatesForDay(int dayIdx) {
        return byDay[dayIdx].clone();
    }
}
