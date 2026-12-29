package io.github.mohammadm01.ismtimetables.scheduler.domain;

import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.AssignmentSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.ClassSectionSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.LockedPlacementSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.RoomSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.SubjectSlotPref;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.SubjectSlotPrefSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TeacherSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TimeSlotSpec;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Deterministic dense integer indexing ({@code 0..N-1}) over a {@link SchedulingProblem}.
 * <p>
 * External identity stays strictly {@link UUID}; dense integer indices enable compact
 * array and {@link BitSet} lookups inside candidate generation and future CP-SAT modeling.
 * {@link UUID#hashCode()} is never used as an identity key.
 * <p>
 * Complexity: {@code O(N log N)} build time from deterministic sorts; {@code O(T*S + C*S)}
 * memory for compact hard-unavailability and locked-occupancy bitsets.
 */
public final class IndexedSchedulingProblem {

    private final SchedulingProblem problem;

    private final List<Integer> dayValues;
    private final Map<Integer, Integer> dayValueToIndex;
    private final Map<UUID, Integer> dayIdToIndex;

    private final List<TimeSlotSpec> slots;
    private final Map<UUID, Integer> slotIdToIndex;
    private final int[] slotDayIndex;
    private final int[][] daySlotIndices;
    private final int[] nextAdjacentTeachingSlot; // -1 if none / break / gap / day end

    private final List<TeacherSpec> teachers;
    private final Map<UUID, Integer> teacherIdToIndex;

    private final List<ClassSectionSpec> classes;
    private final Map<UUID, Integer> classIdToIndex;

    private final List<UUID> subjects;
    private final Map<UUID, Integer> subjectIdToIndex;

    private final List<AssignmentSpec> assignments;
    private final Map<UUID, Integer> assignmentIdToIndex;
    private final int[] assignmentClassIndex;
    private final int[] assignmentSubjectIndex;
    private final int[] assignmentTeacherIndex;

    // Compact bitsets indexed directly by dense integers
    private final BitSet[] teacherHardBlocked; // [teacherIdx] -> slotIdx
    private final BitSet[] teacherAdminFree;   // [teacherIdx] -> slotIdx
    private final BitSet[] teacherPreferred;   // [teacherIdx] -> slotIdx
    private final BitSet[] teacherLocked;      // [teacherIdx] -> slotIdx

    private final BitSet[] classUnavailable;   // [classIdx] -> slotIdx
    private final BitSet[] classLocked;        // [classIdx] -> slotIdx

    private final List<RoomSpec> rooms;
    private final Map<UUID, Integer> roomIdToIndex;
    private final BitSet[] roomUnavailable;    // [roomIdx] -> slotIdx
    private final BitSet[] roomLocked;         // [roomIdx] -> slotIdx

    // Subject slot prohibitions/preferences keyed by dense (classIdx, subjectIdx, slotIdx)
    private final Map<Long, SubjectSlotPref> subjectSlotPrefs;

    private IndexedSchedulingProblem(SchedulingProblem problem) {
        this.problem = Objects.requireNonNull(problem, "problem must not be null");

        // 1. Days sorted deterministically by ISO dayOfWeek
        TreeSet<Integer> sortedDays = new TreeSet<>(problem.workingDaysOfWeek());
        this.dayValues = List.copyOf(sortedDays);
        this.dayValueToIndex = new HashMap<>(dayValues.size() * 2 + 1);
        for (int i = 0; i < dayValues.size(); i++) {
            dayValueToIndex.put(dayValues.get(i), i);
        }

        // 2. Teaching slots sorted deterministically by (dayOfWeek, sequenceNo, slotId)
        List<TimeSlotSpec> sortedSlots = new ArrayList<>(problem.teachingSlots());
        sortedSlots.sort(Comparator.comparingInt(TimeSlotSpec::dayOfWeek)
                .thenComparingInt(TimeSlotSpec::sequenceNo)
                .thenComparing(TimeSlotSpec::slotId));
        this.slots = List.copyOf(sortedSlots);
        this.slotIdToIndex = new HashMap<>(slots.size() * 2 + 1);
        this.dayIdToIndex = new HashMap<>();
        this.slotDayIndex = new int[slots.size()];
        List<List<Integer>> byDay = new ArrayList<>(dayValues.size());
        for (int d = 0; d < dayValues.size(); d++) {
            byDay.add(new ArrayList<>());
        }
        for (int s = 0; s < slots.size(); s++) {
            TimeSlotSpec ts = slots.get(s);
            if (slotIdToIndex.put(ts.slotId(), s) != null) {
                throw new IllegalArgumentException("Duplicate teaching slotId: " + ts.slotId());
            }
            Integer dIdx = dayValueToIndex.get(ts.dayOfWeek());
            if (dIdx == null) {
                throw new IllegalArgumentException(
                        "Teaching slot " + ts.slotId() + " references non-working dayOfWeek=" + ts.dayOfWeek());
            }
            Integer prevDayIdx = dayIdToIndex.putIfAbsent(ts.dayId(), dIdx);
            if (prevDayIdx != null && prevDayIdx != dIdx) {
                throw new IllegalArgumentException("Day UUID " + ts.dayId() + " maps to multiple dayOfWeek values.");
            }
            slotDayIndex[s] = dIdx;
            byDay.get(dIdx).add(s);
        }
        this.daySlotIndices = new int[dayValues.size()][];
        this.nextAdjacentTeachingSlot = new int[slots.size()];
        java.util.Arrays.fill(nextAdjacentTeachingSlot, -1);
        for (int d = 0; d < dayValues.size(); d++) {
            List<Integer> ds = byDay.get(d);
            daySlotIndices[d] = ds.stream().mapToInt(Integer::intValue).toArray();
            for (int i = 0; i + 1 < ds.size(); i++) {
                int cur = ds.get(i);
                int nxt = ds.get(i + 1);
                TimeSlotSpec sc = slots.get(cur);
                TimeSlotSpec sn = slots.get(nxt);
                // Strictly require server-derived adjacency flag, identical dayId, and identical breakGroupNo!
                if (sc.adjacentToNextTeachingSlot()
                        && sc.dayId().equals(sn.dayId())
                        && sc.breakGroupNo() == sn.breakGroupNo()) {
                    nextAdjacentTeachingSlot[cur] = nxt;
                }
            }
        }

        // 3. Teachers sorted deterministically by UUID
        List<TeacherSpec> sortedTeachers = new ArrayList<>(problem.teachers());
        sortedTeachers.sort(Comparator.comparing(TeacherSpec::teacherId));
        this.teachers = List.copyOf(sortedTeachers);
        this.teacherIdToIndex = new HashMap<>(teachers.size() * 2 + 1);
        this.teacherHardBlocked = new BitSet[teachers.size()];
        this.teacherAdminFree = new BitSet[teachers.size()];
        this.teacherPreferred = new BitSet[teachers.size()];
        this.teacherLocked = new BitSet[teachers.size()];
        for (int t = 0; t < teachers.size(); t++) {
            TeacherSpec ts = teachers.get(t);
            if (teacherIdToIndex.put(ts.teacherId(), t) != null) {
                throw new IllegalArgumentException("Duplicate teacherId: " + ts.teacherId());
            }
            teacherHardBlocked[t] = toBitSet(ts.hardBlockedSlotIds(), "teacher.hardBlockedSlotIds");
            teacherAdminFree[t] = toBitSet(ts.adminFreeSlotIds(), "teacher.adminFreeSlotIds");
            teacherPreferred[t] = toBitSet(ts.preferredSlotIds(), "teacher.preferredSlotIds");
            // Admin-free slots are always hard-blocked too
            teacherHardBlocked[t].or(teacherAdminFree[t]);
            teacherLocked[t] = new BitSet(slots.size());
        }

        // 4. Classes sorted deterministically by UUID
        List<ClassSectionSpec> sortedClasses = new ArrayList<>(problem.classes());
        sortedClasses.sort(Comparator.comparing(ClassSectionSpec::classSectionId));
        this.classes = List.copyOf(sortedClasses);
        this.classIdToIndex = new HashMap<>(classes.size() * 2 + 1);
        this.classUnavailable = new BitSet[classes.size()];
        this.classLocked = new BitSet[classes.size()];
        for (int c = 0; c < classes.size(); c++) {
            ClassSectionSpec cs = classes.get(c);
            if (classIdToIndex.put(cs.classSectionId(), c) != null) {
                throw new IllegalArgumentException("Duplicate classSectionId: " + cs.classSectionId());
            }
            classUnavailable[c] = toBitSet(cs.unavailableSlotIds(), "class.unavailableSlotIds");
            classLocked[c] = new BitSet(slots.size());
        }

        // 5. Assignments & derived Subjects sorted deterministically by UUID
        List<AssignmentSpec> sortedAssigns = new ArrayList<>(problem.assignments());
        sortedAssigns.sort(Comparator.comparing(AssignmentSpec::assignmentId));
        this.assignments = List.copyOf(sortedAssigns);

        TreeSet<UUID> sortedSubj = new TreeSet<>();
        for (AssignmentSpec a : assignments) {
            sortedSubj.add(a.subjectId());
        }
        for (SubjectSlotPrefSpec sp : problem.subjectSlotPreferences()) {
            sortedSubj.add(sp.subjectId());
        }
        this.subjects = List.copyOf(sortedSubj);
        this.subjectIdToIndex = new HashMap<>(subjects.size() * 2 + 1);
        for (int i = 0; i < subjects.size(); i++) {
            subjectIdToIndex.put(subjects.get(i), i);
        }

        this.assignmentIdToIndex = new HashMap<>(assignments.size() * 2 + 1);
        this.assignmentClassIndex = new int[assignments.size()];
        this.assignmentSubjectIndex = new int[assignments.size()];
        this.assignmentTeacherIndex = new int[assignments.size()];
        for (int a = 0; a < assignments.size(); a++) {
            AssignmentSpec as = assignments.get(a);
            if (assignmentIdToIndex.put(as.assignmentId(), a) != null) {
                throw new IllegalArgumentException("Duplicate assignmentId: " + as.assignmentId());
            }
            assignmentClassIndex[a] = requireIndex(classIdToIndex, as.classSectionId(), "classSectionId");
            assignmentSubjectIndex[a] = requireIndex(subjectIdToIndex, as.subjectId(), "subjectId");
            assignmentTeacherIndex[a] = requireIndex(teacherIdToIndex, as.teacherId(), "teacherId");
        }

        // 5b. Rooms sorted deterministically by UUID (empty when roomSchedulingEnabled is false)
        List<RoomSpec> sortedRooms = new ArrayList<>(problem.roomSchedulingEnabled() ? problem.rooms() : List.of());
        sortedRooms.sort(Comparator.comparing(RoomSpec::roomId));
        this.rooms = List.copyOf(sortedRooms);
        this.roomIdToIndex = new HashMap<>(rooms.size() * 2 + 1);
        this.roomUnavailable = new BitSet[rooms.size()];
        this.roomLocked = new BitSet[rooms.size()];
        for (int r = 0; r < rooms.size(); r++) {
            RoomSpec rs = rooms.get(r);
            if (roomIdToIndex.put(rs.roomId(), r) != null) {
                throw new IllegalArgumentException("Duplicate roomId: " + rs.roomId());
            }
            roomUnavailable[r] = toBitSet(rs.unavailableSlotIds(), "room.unavailableSlotIds");
            roomLocked[r] = new BitSet(slots.size());
        }

        // 6. Locked placements populate teacherLocked, classLocked, and optional roomLocked bitsets
        for (LockedPlacementSpec lp : problem.lockedPlacements()) {
            int tIdx = requireIndex(teacherIdToIndex, lp.teacherId(), "locked.teacherId");
            int cIdx = requireIndex(classIdToIndex, lp.classSectionId(), "locked.classSectionId");
            requireIndex(assignmentIdToIndex, lp.assignmentId(), "locked.assignmentId");
            Integer rIdx = (problem.roomSchedulingEnabled() && lp.lockedRoomId() != null)
                    ? roomIdToIndex.get(lp.lockedRoomId()) : null;
            for (UUID sid : lp.occupiedSlotIds()) {
                int sIdx = requireIndex(slotIdToIndex, sid, "locked.occupiedSlotId");
                teacherLocked[tIdx].set(sIdx);
                classLocked[cIdx].set(sIdx);
                if (rIdx != null) {
                    roomLocked[rIdx].set(sIdx);
                }
            }
        }

        // 7. Effective subject slot preferences
        this.subjectSlotPrefs = new HashMap<>(problem.subjectSlotPreferences().size() * 2 + 1);
        for (SubjectSlotPrefSpec sp : problem.subjectSlotPreferences()) {
            int cIdx = requireIndex(classIdToIndex, sp.classSectionId(), "subjectPref.classSectionId");
            int subIdx = requireIndex(subjectIdToIndex, sp.subjectId(), "subjectPref.subjectId");
            int sIdx = requireIndex(slotIdToIndex, sp.timeSlotId(), "subjectPref.timeSlotId");
            subjectSlotPrefs.put(prefKey(cIdx, subIdx, sIdx), sp.preference());
        }
    }

    public static IndexedSchedulingProblem index(SchedulingProblem problem) {
        return new IndexedSchedulingProblem(problem);
    }

    public SchedulingProblem problem() { return problem; }
    public int numDays() { return dayValues.size(); }
    public int numSlots() { return slots.size(); }
    public int numTeachers() { return teachers.size(); }
    public int numClasses() { return classes.size(); }
    public int numSubjects() { return subjects.size(); }
    public int numAssignments() { return assignments.size(); }

    public int dayOfWeek(int dayIdx) { return dayValues.get(dayIdx); }
    public int dayIndex(UUID dayId) { return requireIndex(dayIdToIndex, dayId, "dayId"); }
    public TimeSlotSpec slot(int slotIdx) { return slots.get(slotIdx); }
    public int slotIndex(UUID slotId) { return requireIndex(slotIdToIndex, slotId, "slotId"); }
    public int slotDayIndex(int slotIdx) { return slotDayIndex[slotIdx]; }
    public int[] daySlotIndices(int dayIdx) { return daySlotIndices[dayIdx].clone(); }
    public int nextAdjacentTeachingSlot(int slotIdx) { return nextAdjacentTeachingSlot[slotIdx]; }

    public TeacherSpec teacher(int teacherIdx) { return teachers.get(teacherIdx); }
    public int teacherIndex(UUID teacherId) { return requireIndex(teacherIdToIndex, teacherId, "teacherId"); }

    public ClassSectionSpec classSection(int classIdx) { return classes.get(classIdx); }
    public int classIndex(UUID classId) { return requireIndex(classIdToIndex, classId, "classSectionId"); }

    public UUID subjectId(int subjectIdx) { return subjects.get(subjectIdx); }
    public int subjectIndex(UUID subjectId) { return requireIndex(subjectIdToIndex, subjectId, "subjectId"); }

    public AssignmentSpec assignment(int assignmentIdx) { return assignments.get(assignmentIdx); }
    public int assignmentIndex(UUID assignmentId) { return requireIndex(assignmentIdToIndex, assignmentId, "assignmentId"); }
    public int assignmentClassIndex(int assignmentIdx) { return assignmentClassIndex[assignmentIdx]; }
    public int assignmentSubjectIndex(int assignmentIdx) { return assignmentSubjectIndex[assignmentIdx]; }
    public int assignmentTeacherIndex(int assignmentIdx) { return assignmentTeacherIndex[assignmentIdx]; }

    public boolean isTeacherHardBlocked(int tIdx, int sIdx) { return teacherHardBlocked[tIdx].get(sIdx); }
    public boolean isTeacherAdminFree(int tIdx, int sIdx) { return teacherAdminFree[tIdx].get(sIdx); }
    public boolean isTeacherPreferred(int tIdx, int sIdx) { return teacherPreferred[tIdx].get(sIdx); }
    public boolean isTeacherLocked(int tIdx, int sIdx) { return teacherLocked[tIdx].get(sIdx); }

    public boolean isClassUnavailable(int cIdx, int sIdx) { return classUnavailable[cIdx].get(sIdx); }
    public boolean isClassLocked(int cIdx, int sIdx) { return classLocked[cIdx].get(sIdx); }

    public int numRooms() { return rooms.size(); }
    public RoomSpec room(int roomIdx) { return rooms.get(roomIdx); }
    public int roomIndexOrMinusOne(UUID roomId) {
        if (roomId == null) return -1;
        Integer idx = roomIdToIndex.get(roomId);
        return idx == null ? -1 : idx;
    }
    public boolean isRoomUnavailable(int rIdx, int sIdx) { return roomUnavailable[rIdx].get(sIdx); }
    public boolean isRoomLocked(int rIdx, int sIdx) { return roomLocked[rIdx].get(sIdx); }

    public SubjectSlotPref subjectSlotPref(int cIdx, int subIdx, int sIdx) {
        return subjectSlotPrefs.get(prefKey(cIdx, subIdx, sIdx));
    }

    public boolean isSubjectProhibited(int cIdx, int subIdx, int sIdx) {
        return subjectSlotPref(cIdx, subIdx, sIdx) == SubjectSlotPref.PROHIBITED;
    }

    public static final int MAX_PACKED_INDEX = (1 << 20) - 1; // 1,048,575 (20 bits each -> 60 bits total in signed long)

    /**
     * Collision-free packed 64-bit key for {@code (classIdx, subjectIdx, slotIdx)}
     * supporting dense indices in {@code [0, 1_048_575]} with zero overlap or silent truncation.
     */
    public static long prefKey(int cIdx, int subIdx, int sIdx) {
        requirePackedRange(cIdx, "classIndex");
        requirePackedRange(subIdx, "subjectIndex");
        requirePackedRange(sIdx, "slotIndex");
        return (((long) cIdx) << 40) | (((long) subIdx) << 20) | ((long) sIdx);
    }

    public static int unpackClassIndex(long key) {
        return (int) ((key >>> 40) & MAX_PACKED_INDEX);
    }

    public static int unpackSubjectIndex(long key) {
        return (int) ((key >>> 20) & MAX_PACKED_INDEX);
    }

    public static int unpackSlotIndex(long key) {
        return (int) (key & MAX_PACKED_INDEX);
    }

    private static void requirePackedRange(int idx, String label) {
        if (idx < 0 || idx > MAX_PACKED_INDEX) {
            throw new IllegalArgumentException(
                    label + " (" + idx + ") is outside valid packed range [0, " + MAX_PACKED_INDEX + "].");
        }
    }

    private BitSet toBitSet(java.util.Set<UUID> slotIds, String field) {
        BitSet bs = new BitSet(slots.size());
        for (UUID sid : slotIds) {
            Integer idx = slotIdToIndex.get(sid);
            if (idx == null) {
                throw new IllegalArgumentException(field + " references unknown teaching slotId: " + sid);
            }
            bs.set(idx);
        }
        return bs;
    }

    private static <K> int requireIndex(Map<K, Integer> map, K key, String label) {
        Integer idx = map.get(key);
        if (idx == null) {
            throw new IllegalArgumentException("Unknown reference for " + label + ": " + key);
        }
        return idx;
    }
}
