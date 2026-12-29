package io.github.mohammadm01.ismtimetables.scheduler.domain;

import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.AssignmentSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.SoftRuleWeights;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.SubjectSlotPref;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.SubjectSlotPrefSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TeacherSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TimeSlotSpec;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Pure Java, framework-free, OR-Tools-free independent soft penalty evaluator.
 * <p>
 * Evaluates all 8 active V1.0 soft constraints ({@code CON-S01}–{@code S07}, {@code CON-S09})
 * directly from the immutable {@link SchedulingProblem} and decoded {@link ScheduledLesson}
 * records using original UUID identities — never reusing solver decision variables, auxiliary
 * variables, or solver-reported objective values.
 * <p>
 * All arithmetic uses {@link Math#addExact} and {@link Math#multiplyExact} so silent integer
 * overflow is structurally impossible.
 */
public final class IndependentPenaltyEvaluator {

    public static final int MAX_WEIGHT = 1000;
    public static final long MAX_EXACT_DOUBLE_INTEGER = (1L << 53) - 1L;

    private IndependentPenaltyEvaluator() {
    }

    /**
     * Validates that all configured soft rule weights are within {@code [0, 1000]}.
     */
    public static void validateWeights(SoftRuleWeights weights) {
        Objects.requireNonNull(weights, "softWeights must not be null");
        for (SoftConstraintId id : SoftConstraintId.values()) {
            int w = id.weightFrom(weights);
            if (w < 0 || w > MAX_WEIGHT) {
                throw new IllegalArgumentException(
                        id.code() + " weight (" + w + ") must be between 0 and " + MAX_WEIGHT + ".");
            }
        }
    }

    /**
     * Computes a safe exact upper bound on the weighted soft objective for overflow protection
     * prior to native CP-SAT model construction.
     */
    public static long computeSafeWeightedUpperBound(SchedulingProblem problem) {
        Objects.requireNonNull(problem, "problem must not be null");
        SoftRuleWeights weights = problem.softWeights();
        validateWeights(weights);

        Map<UUID, List<TimeSlotSpec>> slotsByDay = groupSlotsByDay(problem.teachingSlots());
        long s01Bound = 0L;
        long s02Bound = 0L;
        long s06Bound = 0L;
        long s07Bound = 0L;

        Map<UUID, Long> assignedWeeklyByTeacher = new HashMap<>();
        for (AssignmentSpec a : problem.assignments()) {
            assignedWeeklyByTeacher.merge(a.teacherId(), (long) a.requiredWeeklyPeriods(), Math::addExact);
        }

        for (TeacherSpec t : problem.teachers()) {
            Set<UUID> blocked = new HashSet<>(t.hardBlockedSlotIds());
            blocked.addAll(t.adminFreeSlotIds());
            int eligibleDays = 0;
            int maxEligibleOnDay = 0;
            for (List<TimeSlotSpec> ds : slotsByDay.values()) {
                int elig = 0;
                for (TimeSlotSpec s : ds) {
                    if (!blocked.contains(s.slotId())) elig++;
                }
                if (elig > 0) {
                    eligibleDays++;
                    maxEligibleOnDay = Math.max(maxEligibleOnDay, elig);
                    s02Bound = Math.addExact(s02Bound, Math.max(0, elig - 2));
                }
            }
            if (eligibleDays >= 2) {
                s01Bound = Math.addExact(s01Bound, Math.max(0, t.maxDailyPeriods()));
                s07Bound = Math.addExact(s07Bound, maxEligibleOnDay);
            }
            long assigned = assignedWeeklyByTeacher.getOrDefault(t.teacherId(), 0L);
            if (!t.preferredSlotIds().isEmpty()) {
                s06Bound = Math.addExact(s06Bound, assigned);
            }
            if (t.preferredWeeklyTarget() != null) {
                s06Bound = Math.addExact(s06Bound, Math.abs(assigned - t.preferredWeeklyTarget()));
            }
        }

        long s03Bound = 0L;
        long s04Bound = 0L;
        long s05Bound = 0L;
        long s09Bound = 0L;

        Set<String> classSubjWithPreferred = new HashSet<>();
        Set<String> classSubjWithAvoided = new HashSet<>();
        for (SubjectSlotPrefSpec sp : problem.subjectSlotPreferences()) {
            String key = sp.classSectionId() + ":" + sp.subjectId();
            if (sp.preference() == SubjectSlotPref.PREFERRED) classSubjWithPreferred.add(key);
            else if (sp.preference() == SubjectSlotPref.AVOIDED) classSubjWithAvoided.add(key);
        }

        for (AssignmentSpec a : problem.assignments()) {
            int blocks = Math.addExact(a.requiredSingles(), a.requiredDoubles());
            s03Bound = Math.addExact(s03Bound, Math.max(0, blocks - 1));
            s09Bound = Math.addExact(s09Bound, Math.max(0, a.requiredSingles() - 1));
            String key = a.classSectionId() + ":" + a.subjectId();
            if (classSubjWithPreferred.contains(key)) {
                s04Bound = Math.addExact(s04Bound, a.requiredWeeklyPeriods());
            }
            if (classSubjWithAvoided.contains(key)) {
                s05Bound = Math.addExact(s05Bound, a.requiredWeeklyPeriods());
            }
        }

        long total = 0L;
        total = Math.addExact(total, Math.multiplyExact(s01Bound, weights.balancedDailyLoad()));
        total = Math.addExact(total, Math.multiplyExact(s02Bound, weights.minimizeTeacherGaps()));
        total = Math.addExact(total, Math.multiplyExact(s03Bound, weights.subjectDistribution()));
        total = Math.addExact(total, Math.multiplyExact(s04Bound, weights.preferredMorningSubjects()));
        total = Math.addExact(total, Math.multiplyExact(s05Bound, weights.avoidLateSubjects()));
        total = Math.addExact(total, Math.multiplyExact(s06Bound, weights.preferredTeacherPeriods()));
        total = Math.addExact(total, Math.multiplyExact(s07Bound, weights.balancedFreeSpread()));
        total = Math.addExact(total, Math.multiplyExact(s09Bound, weights.avoidAdjacentSingles()));

        if (problem.roomSchedulingEnabled()) {
            long totalBlocks = 0L;
            for (AssignmentSpec a : problem.assignments()) {
                totalBlocks = Math.addExact(totalBlocks, Math.addExact(a.requiredSingles(), a.requiredDoubles()));
            }
            SchedulingProblem.RoomSoftWeights rw = problem.roomSoftWeights();
            long perBlockMax = (long) rw.homeRoomBonus()
                    + rw.minimizeRoomChanges()
                    + rw.minimizeBuildingChanges()
                    + rw.preferredSubjectRoom()
                    + rw.avoidUnnecessaryLab();
            total = Math.addExact(total, Math.multiplyExact(totalBlocks, perBlockMax));
        }

        if (total > MAX_EXACT_DOUBLE_INTEGER) {
            throw new ArithmeticException(
                    "Worst-case weighted objective bound (" + total + ") exceeds exact IEEE-754 double integer limit.");
        }
        return total;
    }

    public static PenaltyEvaluation evaluate(SchedulingProblem problem, List<ScheduledLesson> lessons) {
        Objects.requireNonNull(problem, "problem must not be null");
        Objects.requireNonNull(lessons, "lessons must not be null");
        SoftRuleWeights weights = problem.softWeights();
        validateWeights(weights);

        Map<UUID, TimeSlotSpec> slotById = new HashMap<>();
        Map<UUID, List<TimeSlotSpec>> slotsByDay = groupSlotsByDay(problem.teachingSlots());
        for (TimeSlotSpec s : problem.teachingSlots()) {
            slotById.put(s.slotId(), s);
        }

        Map<UUID, TeacherSpec> teacherById = new TreeMap<>();
        for (TeacherSpec t : problem.teachers()) {
            teacherById.put(t.teacherId(), t);
        }
        Map<UUID, AssignmentSpec> assignById = new TreeMap<>();
        for (AssignmentSpec a : problem.assignments()) {
            assignById.put(a.assignmentId(), a);
        }

        // Index subject slot preferences by (classId, subjectId)
        Map<String, Set<UUID>> preferredByClassSubj = new HashMap<>();
        Map<String, Set<UUID>> avoidedByClassSubj = new HashMap<>();
        for (SubjectSlotPrefSpec sp : problem.subjectSlotPreferences()) {
            String key = sp.classSectionId() + ":" + sp.subjectId();
            if (sp.preference() == SubjectSlotPref.PREFERRED) {
                preferredByClassSubj.computeIfAbsent(key, k -> new HashSet<>()).add(sp.timeSlotId());
            } else if (sp.preference() == SubjectSlotPref.AVOIDED) {
                avoidedByClassSubj.computeIfAbsent(key, k -> new HashSet<>()).add(sp.timeSlotId());
            }
        }

        // Build occupancy projections independently from decoded lessons
        Map<UUID, Set<UUID>> teacherBusySlots = new HashMap<>();
        Map<UUID, Map<UUID, Integer>> teacherDayLoad = new HashMap<>();
        Map<UUID, Map<UUID, Integer>> assignDayBlocks = new HashMap<>();
        Map<UUID, Set<UUID>> assignSingleSlots = new HashMap<>();
        Map<UUID, Long> teacherWeeklyLoad = new HashMap<>();

        long s04Raw = 0L;
        int s04Entities = 0;
        Set<String> s04Seen = new HashSet<>();
        long s05Raw = 0L;
        int s05Entities = 0;
        Set<String> s05Seen = new HashSet<>();
        long s06MissedSlotsRaw = 0L;

        for (ScheduledLesson l : lessons) {
            TimeSlotSpec startSlot = slotById.get(l.startSlotId());
            if (startSlot == null) {
                throw new IllegalArgumentException("Lesson references unknown startSlotId: " + l.startSlotId());
            }
            teacherDayLoad.computeIfAbsent(l.teacherId(), k -> new HashMap<>())
                    .merge(startSlot.dayId(), l.durationPeriods(), Integer::sum);
            teacherWeeklyLoad.merge(l.teacherId(), (long) l.durationPeriods(), Math::addExact);
            assignDayBlocks.computeIfAbsent(l.assignmentId(), k -> new HashMap<>())
                    .merge(startSlot.dayId(), 1, Integer::sum);

            if (l.durationPeriods() == 1) {
                assignSingleSlots.computeIfAbsent(l.assignmentId(), k -> new HashSet<>()).add(l.startSlotId());
            }

            TeacherSpec teacher = teacherById.get(l.teacherId());
            String csKey = l.classSectionId() + ":" + l.subjectId();
            Set<UUID> prefSlots = preferredByClassSubj.get(csKey);
            Set<UUID> avoidSlots = avoidedByClassSubj.get(csKey);
            if (prefSlots != null && !prefSlots.isEmpty() && s04Seen.add(csKey)) {
                s04Entities++;
            }
            if (avoidSlots != null && !avoidSlots.isEmpty() && s05Seen.add(csKey)) {
                s05Entities++;
            }

            for (UUID sid : l.occupiedSlotIds()) {
                teacherBusySlots.computeIfAbsent(l.teacherId(), k -> new HashSet<>()).add(sid);
                if (prefSlots != null && !prefSlots.isEmpty() && !prefSlots.contains(sid)) {
                    s04Raw = Math.addExact(s04Raw, 1L);
                }
                if (avoidSlots != null && avoidSlots.contains(sid)) {
                    s05Raw = Math.addExact(s05Raw, 1L);
                }
                if (teacher != null && !teacher.preferredSlotIds().isEmpty()
                        && !teacher.preferredSlotIds().contains(sid)) {
                    s06MissedSlotsRaw = Math.addExact(s06MissedSlotsRaw, 1L);
                }
            }
        }

        // CON-S01, CON-S02, CON-S06 constant weekly target, CON-S07
        long s01Raw = 0L;
        int s01Entities = 0;
        long s02Raw = 0L;
        int s02Entities = 0;
        long s06ConstRaw = 0L;
        int s06Entities = 0;
        long s07Raw = 0L;
        int s07Entities = 0;
        Map<UUID, Integer> gapsByTeacher = new TreeMap<>();

        for (TeacherSpec t : teacherById.values()) {
            Set<UUID> blocked = new HashSet<>(t.hardBlockedSlotIds());
            blocked.addAll(t.adminFreeSlotIds());
            Set<UUID> busy = teacherBusySlots.getOrDefault(t.teacherId(), Set.of());
            Map<UUID, Integer> loads = teacherDayLoad.getOrDefault(t.teacherId(), Map.of());

            List<Integer> eligibleLoads = new ArrayList<>();
            List<Integer> eligibleFrees = new ArrayList<>();
            int teacherGaps = 0;

            for (Map.Entry<UUID, List<TimeSlotSpec>> entry : slotsByDay.entrySet()) {
                UUID dayId = entry.getKey();
                List<TimeSlotSpec> ds = entry.getValue();
                int elig = 0;
                for (TimeSlotSpec s : ds) {
                    if (!blocked.contains(s.slotId())) elig++;
                }
                if (elig > 0) {
                    int load = loads.getOrDefault(dayId, 0);
                    eligibleLoads.add(load);
                    eligibleFrees.add(Math.max(0, elig - load));
                }

                // CON-S02 exact internal gap count (only non-blocked teaching slots strictly between taught slots)
                int firstTaught = -1;
                int lastTaught = -1;
                for (int i = 0; i < ds.size(); i++) {
                    if (busy.contains(ds.get(i).slotId())) {
                        if (firstTaught == -1) firstTaught = i;
                        lastTaught = i;
                    }
                }
                if (firstTaught >= 0 && lastTaught > firstTaught + 1) {
                    for (int i = firstTaught + 1; i < lastTaught; i++) {
                        UUID sid = ds.get(i).slotId();
                        if (!blocked.contains(sid) && !busy.contains(sid)) {
                            teacherGaps++;
                        }
                    }
                }
            }

            if (eligibleLoads.size() >= 2) {
                s01Entities++;
                int minL = eligibleLoads.stream().mapToInt(Integer::intValue).min().orElse(0);
                int maxL = eligibleLoads.stream().mapToInt(Integer::intValue).max().orElse(0);
                s01Raw = Math.addExact(s01Raw, maxL - minL);

                s07Entities++;
                int minF = eligibleFrees.stream().mapToInt(Integer::intValue).min().orElse(0);
                int maxF = eligibleFrees.stream().mapToInt(Integer::intValue).max().orElse(0);
                s07Raw = Math.addExact(s07Raw, maxF - minF);
            }

            if (!busy.isEmpty()) {
                s02Entities++;
            }
            gapsByTeacher.put(t.teacherId(), teacherGaps);
            s02Raw = Math.addExact(s02Raw, teacherGaps);

            boolean hasPrefSlots = !t.preferredSlotIds().isEmpty();
            boolean hasPrefTarget = t.preferredWeeklyTarget() != null;
            if (hasPrefSlots || hasPrefTarget) {
                s06Entities++;
            }
            if (hasPrefTarget) {
                long wk = teacherWeeklyLoad.getOrDefault(t.teacherId(), 0L);
                s06ConstRaw = Math.addExact(s06ConstRaw, Math.abs(wk - t.preferredWeeklyTarget()));
            }
        }

        // CON-S03: excess same-day lesson blocks (each double counts as 1 block, NOT 2!)
        long s03Raw = 0L;
        int s03Entities = 0;
        for (AssignmentSpec a : assignById.values()) {
            int blocks = a.requiredSingles() + a.requiredDoubles();
            if (blocks > 1) s03Entities++;
            Map<UUID, Integer> dayBlocks = assignDayBlocks.getOrDefault(a.assignmentId(), Map.of());
            for (int k : dayBlocks.values()) {
                if (k > 1) {
                    s03Raw = Math.addExact(s03Raw, k - 1L);
                }
            }
        }

        // CON-S09: back-to-back unrequested single repeats (same day, same breakGroupNo, adjacent!)
        long s09Raw = 0L;
        int s09Entities = 0;
        for (AssignmentSpec a : assignById.values()) {
            if (a.requiredSingles() < 2) continue;
            s09Entities++;
            Set<UUID> singleSlots = assignSingleSlots.getOrDefault(a.assignmentId(), Set.of());
            if (singleSlots.size() < 2) continue;
            for (List<TimeSlotSpec> ds : slotsByDay.values()) {
                for (int i = 0; i + 1 < ds.size(); i++) {
                    TimeSlotSpec cur = ds.get(i);
                    TimeSlotSpec nxt = ds.get(i + 1);
                    if (cur.adjacentToNextTeachingSlot()
                            && cur.dayId().equals(nxt.dayId())
                            && cur.breakGroupNo() == nxt.breakGroupNo()
                            && singleSlots.contains(cur.slotId())
                            && singleSlots.contains(nxt.slotId())) {
                        s09Raw = Math.addExact(s09Raw, 1L);
                    }
                }
            }
        }

        List<SoftPenaltyItem> breakdown = List.of(
                item(SoftConstraintId.CON_S01, s01Raw, 0L, weights.balancedDailyLoad(), s01Entities),
                item(SoftConstraintId.CON_S02, s02Raw, 0L, weights.minimizeTeacherGaps(), s02Entities),
                item(SoftConstraintId.CON_S03, s03Raw, 0L, weights.subjectDistribution(), s03Entities),
                item(SoftConstraintId.CON_S04, s04Raw, 0L, weights.preferredMorningSubjects(), s04Entities),
                item(SoftConstraintId.CON_S05, s05Raw, 0L, weights.avoidLateSubjects(), s05Entities),
                item(SoftConstraintId.CON_S06, s06MissedSlotsRaw, s06ConstRaw, weights.preferredTeacherPeriods(), s06Entities),
                item(SoftConstraintId.CON_S07, s07Raw, 0L, weights.balancedFreeSpread(), s07Entities),
                item(SoftConstraintId.CON_S09, s09Raw, 0L, weights.avoidAdjacentSingles(), s09Entities)
        );

        long totalWeighted = 0L;
        long variableWeighted = 0L;
        long constantWeighted = 0L;
        for (SoftPenaltyItem it : breakdown) {
            totalWeighted = Math.addExact(totalWeighted, it.weightedPenalty());
            variableWeighted = Math.addExact(variableWeighted, Math.multiplyExact(it.variableRawPenalty(), (long) it.weight()));
            constantWeighted = Math.addExact(constantWeighted, Math.multiplyExact(it.constantRawPenalty(), (long) it.weight()));
        }

        // Phase F13 optional room soft penalty parity (strictly zero when roomSchedulingEnabled is false)
        if (problem.roomSchedulingEnabled()) {
            RoomSoftPenaltyEvaluator.RoomPenaltyBreakdown roomPen =
                    RoomSoftPenaltyEvaluator.evaluate(problem, lessons);
            totalWeighted = Math.addExact(totalWeighted, roomPen.totalWeightedPenalty());
            variableWeighted = Math.addExact(variableWeighted, roomPen.totalWeightedPenalty());
        }

        return new PenaltyEvaluation(
                totalWeighted,
                variableWeighted,
                constantWeighted,
                breakdown,
                Map.copyOf(gapsByTeacher)
        );
    }

    private static SoftPenaltyItem item(SoftConstraintId id, long varRaw, long constRaw, int weight, int entities) {
        long raw = Math.addExact(varRaw, constRaw);
        long weighted = Math.multiplyExact(raw, (long) weight);
        return new SoftPenaltyItem(id, varRaw, constRaw, raw, weight, weighted, entities);
    }

    private static Map<UUID, List<TimeSlotSpec>> groupSlotsByDay(List<TimeSlotSpec> slots) {
        Map<UUID, List<TimeSlotSpec>> byDay = new TreeMap<>();
        for (TimeSlotSpec s : slots) {
            byDay.computeIfAbsent(s.dayId(), k -> new ArrayList<>()).add(s);
        }
        for (List<TimeSlotSpec> ds : byDay.values()) {
            ds.sort(Comparator.comparingInt(TimeSlotSpec::sequenceNo).thenComparing(TimeSlotSpec::slotId));
        }
        return byDay;
    }

    public record PenaltyEvaluation(
            long totalWeightedPenalty,
            long variableWeightedPenalty,
            long constantWeightedPenalty,
            List<SoftPenaltyItem> breakdown,
            Map<UUID, Integer> internalGapsByTeacher
    ) {
        public PenaltyEvaluation {
            breakdown = List.copyOf(breakdown);
            internalGapsByTeacher = Map.copyOf(internalGapsByTeacher);
        }

        public long rawPenaltyOf(SoftConstraintId id) {
            for (SoftPenaltyItem item : breakdown) {
                if (item.constraintId() == id) return item.rawPenalty();
            }
            return 0L;
        }
    }
}
