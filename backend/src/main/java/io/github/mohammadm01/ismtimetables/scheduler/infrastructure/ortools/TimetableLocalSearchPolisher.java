package io.github.mohammadm01.ismtimetables.scheduler.infrastructure.ortools;

import io.github.mohammadm01.ismtimetables.scheduler.domain.CancellationToken;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ExecutionDeadline;
import io.github.mohammadm01.ismtimetables.scheduler.domain.IndependentPenaltyEvaluator;
import io.github.mohammadm01.ismtimetables.scheduler.domain.IndependentPenaltyEvaluator.PenaltyEvaluation;
import io.github.mohammadm01.ismtimetables.scheduler.domain.IndependentScheduleValidator;
import io.github.mohammadm01.ismtimetables.scheduler.domain.IndexedSchedulingProblem;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduledLesson;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduleValidationResult;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.AssignmentSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.SoftRuleWeights;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.SubjectSlotPref;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.SubjectSlotPrefSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TeacherSpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * Fast, deterministic, pure-Java hard-feasible simulated annealing + greedy descent polisher
 * executed on an independently validated Stage 1 incumbent prior to CP-SAT Stage 2.
 * <p>
 * Evaluates the exact same weighted soft objective as {@link IndependentPenaltyEvaluator}
 * (zero weight manipulation, zero metric changes) and preserves every hard constraint.
 * The final polished schedule is re-verified with {@link IndependentScheduleValidator} before
 * being handed to CP-SAT Stage 2 as a warm-start hint and tighter upper bound.
 */
final class TimetableLocalSearchPolisher {

    private TimetableLocalSearchPolisher() {
    }

    static PolishResult polish(
            SchedulingProblem problem,
            IndexedSchedulingProblem indexed,
            List<ScheduledLesson> initialLessons,
            PenaltyEvaluation initialEval,
            long seed,
            long budgetNanos,
            ExecutionDeadline deadline,
            CancellationToken cancel
    ) {
        if (problem.roomSchedulingEnabled() || budgetNanos < 50_000_000L || initialLessons.isEmpty()) {
            return new PolishResult(initialLessons, initialEval, false, 0L, 0L);
        }
        long startNanos = System.nanoTime();
        long hardStopNanos = startNanos + Math.min(budgetNanos, Math.max(0L, deadline.remainingNanos() - 100_000_000L));
        if (hardStopNanos <= startNanos) {
            return new PolishResult(initialLessons, initialEval, false, 0L, 0L);
        }

        State st = new State(problem, indexed, initialLessons);
        long curScore = st.exactWeightedObjective();
        if (curScore != initialEval.totalWeightedPenalty()) {
            // Defensive parity guard: never polish with an unverified objective model
            return new PolishResult(initialLessons, initialEval, false, 0L, Math.max(0L, System.nanoTime() - startNanos));
        }

        long bestScore = curScore;
        int[] bestPos = st.lessonStartPos.clone();
        Random rng = new Random(seed ^ 0x5DEECE66DL);
        long iters = 0L;
        int numMutable = st.mutableIndices.length;
        if (numMutable == 0) {
            return new PolishResult(initialLessons, initialEval, false, 0L, Math.max(0L, System.nanoTime() - startNanos));
        }

        double tStart = Math.max(20.0, indexed.problem().softWeights().minimizeTeacherGaps() * 4.5);
        double tEnd = 0.8;

        // Phase 1: Simulated Annealing (75% of slice) — escapes local minima by trading small penalties to collapse gaps!
        long saEndNanos = startNanos + (long) ((hardStopNanos - startNanos) * 0.78);
        double totalSa = Math.max(1.0, saEndNanos - startNanos);

        while (true) {
            if ((iters & 1023L) == 0L) {
                long now = System.nanoTime();
                if (now >= saEndNanos || cancel.isCancelled()) break;
            }
            iters++;
            double progress = Math.min(1.0, (System.nanoTime() - startNanos) / totalSa);
            double temp = tStart * Math.pow(tEnd / tStart, progress);

            int roll = rng.nextInt(100);
            if (roll < 55) {
                // Single-class 2-lesson swap (unlocked singles within same class)
                int c = rng.nextInt(st.numClasses);
                int[] clsSingles = st.classMutableSingles[c];
                if (clsSingles.length < 2) continue;
                int li = clsSingles[rng.nextInt(clsSingles.length)];
                int lj = clsSingles[rng.nextInt(clsSingles.length)];
                if (li == lj || st.lAssign[li] == st.lAssign[lj]) continue;
                int pi = st.lessonStartPos[li];
                int pj = st.lessonStartPos[lj];
                if (pi == pj) continue;
                if (!st.canSwapSingles(li, lj)) continue;
                long delta = st.deltaSwapSingles(li, lj);
                if (delta <= 0 || rng.nextDouble() < Math.exp(-delta / temp)) {
                    st.applySwapSingles(li, lj);
                    curScore += delta;
                    if (curScore < bestScore) {
                        bestScore = curScore;
                        System.arraycopy(st.lessonStartPos, 0, bestPos, 0, bestPos.length);
                    }
                }
            } else if (roll < 80) {
                // Gap-targeted move/swap: pick a mutable lesson of a teacher who currently has an internal gap
                int li = st.mutableIndices[rng.nextInt(numMutable)];
                if (st.lDur[li] == 1) {
                    int t = st.lTeacher[li];
                    int d = st.slotDay[st.lessonStartPos[li]];
                    if (st.teacherDayGapCount(t, d) == 0 && rng.nextInt(4) != 0) continue;
                    // Try moving into an empty slot of the same class OR swapping with a same-class single
                    int c = st.lClass[li];
                    int target = st.randomClassSlot(c, rng);
                    if (target < 0 || target == st.lessonStartPos[li]) continue;
                    int occ = st.classSlotLesson[c][target];
                    if (occ < 0) {
                        if (!st.canMoveSingleToEmpty(li, target)) continue;
                        long delta = st.deltaMoveSingleToEmpty(li, target);
                        if (delta <= 0 || rng.nextDouble() < Math.exp(-delta / temp)) {
                            st.applyMoveSingleToEmpty(li, target);
                            curScore += delta;
                            if (curScore < bestScore) {
                                bestScore = curScore;
                                System.arraycopy(st.lessonStartPos, 0, bestPos, 0, bestPos.length);
                            }
                        }
                    } else if (st.lMutable[occ] && st.lDur[occ] == 1 && st.lAssign[occ] != st.lAssign[li]) {
                        if (!st.canSwapSingles(li, occ)) continue;
                        long delta = st.deltaSwapSingles(li, occ);
                        if (delta <= 0 || rng.nextDouble() < Math.exp(-delta / temp)) {
                            st.applySwapSingles(li, occ);
                            curScore += delta;
                            if (curScore < bestScore) {
                                bestScore = curScore;
                                System.arraycopy(st.lessonStartPos, 0, bestPos, 0, bestPos.length);
                            }
                        }
                    }
                } else {
                    // Double-block move to a valid adjacent empty pair (or swap with two adjacent singles? Keep empty pair!)
                    int c = st.lClass[li];
                    int[] pairTargets = st.classDoublePairs[c];
                    if (pairTargets.length == 0) continue;
                    int target = pairTargets[rng.nextInt(pairTargets.length)];
                    if (target == st.lessonStartPos[li]) continue;
                    if (!st.canMoveDoubleToEmpty(li, target)) continue;
                    long delta = st.deltaMoveDoubleToEmpty(li, target);
                    if (delta <= 0 || rng.nextDouble() < Math.exp(-delta / temp)) {
                        st.applyMoveDoubleToEmpty(li, target);
                        curScore += delta;
                        if (curScore < bestScore) {
                            bestScore = curScore;
                            System.arraycopy(st.lessonStartPos, 0, bestPos, 0, bestPos.length);
                        }
                    }
                }
            } else {
                // Single-lesson move to an empty slot of the same class
                int li = st.mutableIndices[rng.nextInt(numMutable)];
                if (st.lDur[li] != 1) continue;
                int c = st.lClass[li];
                int[] emptyCheck = st.classAllSlots[c];
                int target = emptyCheck[rng.nextInt(emptyCheck.length)];
                if (target == st.lessonStartPos[li] || st.classSlotLesson[c][target] >= 0) continue;
                if (!st.canMoveSingleToEmpty(li, target)) continue;
                long delta = st.deltaMoveSingleToEmpty(li, target);
                if (delta <= 0 || rng.nextDouble() < Math.exp(-delta / temp)) {
                    st.applyMoveSingleToEmpty(li, target);
                    curScore += delta;
                    if (curScore < bestScore) {
                        bestScore = curScore;
                        System.arraycopy(st.lessonStartPos, 0, bestPos, 0, bestPos.length);
                    }
                }
            }
        }

        // Phase 2: Steepest-accept / zero-temperature greedy descent from best solution
        st.restore(bestPos);
        curScore = bestScore;
        while (System.nanoTime() < hardStopNanos && !cancel.isCancelled()) {
            boolean improved = false;
            for (int c = 0; c < st.numClasses && System.nanoTime() < hardStopNanos && !cancel.isCancelled(); c++) {
                int[] clsSingles = st.classMutableSingles[c];
                for (int a = 0; a < clsSingles.length; a++) {
                    int li = clsSingles[a];
                    for (int b = a + 1; b < clsSingles.length; b++) {
                        int lj = clsSingles[b];
                        if (st.lAssign[li] == st.lAssign[lj]) continue;
                        if (!st.canSwapSingles(li, lj)) continue;
                        iters++;
                        long delta = st.deltaSwapSingles(li, lj);
                        if (delta < 0) {
                            st.applySwapSingles(li, lj);
                            curScore += delta;
                            improved = true;
                        }
                    }
                }
            }
            if (!improved) break;
        }
        if (curScore < bestScore) {
            bestScore = curScore;
            System.arraycopy(st.lessonStartPos, 0, bestPos, 0, bestPos.length);
        }

        long elapsed = Math.max(0L, System.nanoTime() - startNanos);
        if (bestScore >= initialEval.totalWeightedPenalty()) {
            return new PolishResult(initialLessons, initialEval, false, iters, elapsed);
        }

        st.restore(bestPos);
        List<ScheduledLesson> candidate = st.toScheduledLessons();
        ScheduleValidationResult val = IndependentScheduleValidator.validate(problem, candidate);
        if (!val.valid() || val.penaltyEvaluation().totalWeightedPenalty() >= initialEval.totalWeightedPenalty()) {
            return new PolishResult(initialLessons, initialEval, false, iters, elapsed);
        }
        return new PolishResult(candidate, val.penaltyEvaluation(), true, iters, elapsed);
    }

    record PolishResult(
            List<ScheduledLesson> lessons,
            PenaltyEvaluation eval,
            boolean improved,
            long iterations,
            long elapsedNanos
    ) {}

    /** Compact mutable integer-indexed schedule state supporting exact O(1)/O(dayLen) deltas. */
    private static final class State {
        final IndexedSchedulingProblem indexed;
        final List<ScheduledLesson> origLessons;
        final int numDays, numSlots, numTeachers, numClasses, numAssignments, numLessons;
        final int wS01, wS02, wS03, wS04, wS05, wS06, wS07, wS09;
        final boolean breakResets;
        final long s06ConstPenalty;

        final int[] slotDay;
        final int[] slotBreakGroup;
        final int[] nextAdjSlot;
        final int[] prevAdjSlot;
        final int[][] daySlots;
        final boolean[][] teacherBlocked;
        final boolean[][] teacherPref;
        final boolean[][] classUnavail;
        final boolean[] teacherHasPref;
        final int[] teacherMaxDaily;
        final int[] teacherMaxConsec;
        final int[] teacherEligDayCount;
        final int[][] teacherEligSlotsOnDay; // eligible slot count per (t, d)

        final Integer[] assignDailyMax;
        final Integer[] assignMinDays;
        final boolean[] assignHasS04;
        final boolean[] assignHasS05;
        final boolean[][] assignPrefSlot;
        final boolean[][] assignAvoidSlot;
        final int[] assignTotalBlocks;

        final int[] lClass, lTeacher, lAssign, lDur;
        final boolean[] lMutable;
        final int[] lessonStartPos;
        final int[] mutableIndices;
        final int[][] classMutableSingles;
        final int[][] classAllSlots;
        final int[][] classDoublePairs;

        final int[][] classSlotLesson;   // [c][s] -> lessonIdx or -1
        final int[][] teacherSlotLesson; // [t][s] -> lessonIdx or -1
        final int[][] teacherDayLoad;    // [t][d]
        final int[][] assignDayPeriods;  // [a][d]
        final int[][] assignDayBlocks;   // [a][d]
        final int[] assignDistinctDays;  // [a]

        State(SchedulingProblem problem, IndexedSchedulingProblem indexed, List<ScheduledLesson> lessons) {
            this.indexed = indexed;
            this.origLessons = lessons;
            SoftRuleWeights w = problem.softWeights();
            this.wS01 = w.balancedDailyLoad();
            this.wS02 = w.minimizeTeacherGaps();
            this.wS03 = w.subjectDistribution();
            this.wS04 = w.preferredMorningSubjects();
            this.wS05 = w.avoidLateSubjects();
            this.wS06 = w.preferredTeacherPeriods();
            this.wS07 = w.balancedFreeSpread();
            this.wS09 = w.avoidAdjacentSingles();
            this.breakResets = problem.breakResetsConsecutive();

            this.numDays = indexed.numDays();
            this.numSlots = indexed.numSlots();
            this.numTeachers = indexed.numTeachers();
            this.numClasses = indexed.numClasses();
            this.numAssignments = indexed.numAssignments();
            this.numLessons = lessons.size();

            this.slotDay = new int[numSlots];
            this.slotBreakGroup = new int[numSlots];
            this.nextAdjSlot = new int[numSlots];
            this.prevAdjSlot = new int[numSlots];
            Arrays.fill(nextAdjSlot, -1);
            Arrays.fill(prevAdjSlot, -1);
            this.daySlots = new int[numDays][];
            for (int d = 0; d < numDays; d++) {
                daySlots[d] = indexed.daySlotIndices(d);
            }
            for (int s = 0; s < numSlots; s++) {
                slotDay[s] = indexed.slotDayIndex(s);
                slotBreakGroup[s] = indexed.slot(s).breakGroupNo();
                int nxt = indexed.nextAdjacentTeachingSlot(s);
                nextAdjSlot[s] = nxt;
                if (nxt >= 0) prevAdjSlot[nxt] = s;
            }

            this.teacherBlocked = new boolean[numTeachers][numSlots];
            this.teacherPref = new boolean[numTeachers][numSlots];
            this.teacherHasPref = new boolean[numTeachers];
            this.teacherMaxDaily = new int[numTeachers];
            this.teacherMaxConsec = new int[numTeachers];
            this.teacherEligDayCount = new int[numTeachers];
            this.teacherEligSlotsOnDay = new int[numTeachers][numDays];
            long[] assignedWeeklyByT = new long[numTeachers];
            for (int a = 0; a < numAssignments; a++) {
                assignedWeeklyByT[indexed.assignmentTeacherIndex(a)] += indexed.assignment(a).requiredWeeklyPeriods();
            }
            long constS06 = 0L;
            for (int t = 0; t < numTeachers; t++) {
                TeacherSpec ts = indexed.teacher(t);
                teacherMaxDaily[t] = ts.maxDailyPeriods();
                teacherMaxConsec[t] = ts.maxConsecutivePeriods() == null ? Integer.MAX_VALUE : ts.maxConsecutivePeriods();
                teacherHasPref[t] = !ts.preferredSlotIds().isEmpty();
                if (wS06 > 0 && ts.preferredWeeklyTarget() != null) {
                    constS06 += Math.abs(assignedWeeklyByT[t] - ts.preferredWeeklyTarget()) * (long) wS06;
                }
                for (int d = 0; d < numDays; d++) {
                    int elig = 0;
                    for (int s : daySlots[d]) {
                        boolean blk = indexed.isTeacherHardBlocked(t, s);
                        teacherBlocked[t][s] = blk;
                        teacherPref[t][s] = indexed.isTeacherPreferred(t, s);
                        if (!blk) elig++;
                    }
                    teacherEligSlotsOnDay[t][d] = elig;
                    if (elig > 0) teacherEligDayCount[t]++;
                }
            }
            this.s06ConstPenalty = constS06;

            this.classUnavail = new boolean[numClasses][numSlots];
            this.classAllSlots = new int[numClasses][];
            this.classDoublePairs = new int[numClasses][];
            for (int c = 0; c < numClasses; c++) {
                List<Integer> avail = new ArrayList<>();
                List<Integer> pairs = new ArrayList<>();
                for (int s = 0; s < numSlots; s++) {
                    boolean u = indexed.isClassUnavailable(c, s);
                    classUnavail[c][s] = u;
                    if (!u) avail.add(s);
                    int s2 = nextAdjSlot[s];
                    if (!u && s2 >= 0 && !indexed.isClassUnavailable(c, s2)) pairs.add(s);
                }
                classAllSlots[c] = avail.stream().mapToInt(Integer::intValue).toArray();
                classDoublePairs[c] = pairs.stream().mapToInt(Integer::intValue).toArray();
            }

            this.assignDailyMax = new Integer[numAssignments];
            this.assignMinDays = new Integer[numAssignments];
            this.assignHasS04 = new boolean[numAssignments];
            this.assignHasS05 = new boolean[numAssignments];
            this.assignPrefSlot = new boolean[numAssignments][numSlots];
            this.assignAvoidSlot = new boolean[numAssignments][numSlots];
            this.assignTotalBlocks = new int[numAssignments];
            Map<Long, Set<Integer>> pMap = new HashMap<>();
            Map<Long, Set<Integer>> aMap = new HashMap<>();
            for (SubjectSlotPrefSpec sp : problem.subjectSlotPreferences()) {
                int ci = indexed.classIndex(sp.classSectionId());
                int si = indexed.subjectIndex(sp.subjectId());
                int sl = indexed.slotIndex(sp.timeSlotId());
                long k = (((long) ci) << 20) | si;
                if (sp.preference() == SubjectSlotPref.PREFERRED) pMap.computeIfAbsent(k, x -> new HashSet<>()).add(sl);
                else if (sp.preference() == SubjectSlotPref.AVOIDED) aMap.computeIfAbsent(k, x -> new HashSet<>()).add(sl);
            }
            for (int a = 0; a < numAssignments; a++) {
                AssignmentSpec as = indexed.assignment(a);
                assignDailyMax[a] = as.dailyMaxPeriods();
                assignMinDays[a] = as.minDistinctDays();
                assignTotalBlocks[a] = as.requiredSingles() + as.requiredDoubles();
                long k = (((long) indexed.assignmentClassIndex(a)) << 20) | indexed.assignmentSubjectIndex(a);
                Set<Integer> ps = pMap.get(k);
                Set<Integer> av = aMap.get(k);
                if (ps != null && !ps.isEmpty()) {
                    assignHasS04[a] = true;
                    for (int s : ps) assignPrefSlot[a][s] = true;
                }
                if (av != null && !av.isEmpty()) {
                    assignHasS05[a] = true;
                    for (int s : av) assignAvoidSlot[a][s] = true;
                }
            }

            this.lClass = new int[numLessons];
            this.lTeacher = new int[numLessons];
            this.lAssign = new int[numLessons];
            this.lDur = new int[numLessons];
            this.lMutable = new boolean[numLessons];
            this.lessonStartPos = new int[numLessons];
            this.classSlotLesson = new int[numClasses][numSlots];
            this.teacherSlotLesson = new int[numTeachers][numSlots];
            for (int c = 0; c < numClasses; c++) Arrays.fill(classSlotLesson[c], -1);
            for (int t = 0; t < numTeachers; t++) Arrays.fill(teacherSlotLesson[t], -1);
            this.teacherDayLoad = new int[numTeachers][numDays];
            this.assignDayPeriods = new int[numAssignments][numDays];
            this.assignDayBlocks = new int[numAssignments][numDays];
            this.assignDistinctDays = new int[numAssignments];

            List<Integer> mutList = new ArrayList<>();
            List<List<Integer>> clsMutSingles = new ArrayList<>(numClasses);
            for (int c = 0; c < numClasses; c++) clsMutSingles.add(new ArrayList<>());

            for (int i = 0; i < numLessons; i++) {
                ScheduledLesson sl = lessons.get(i);
                int a = indexed.assignmentIndex(sl.assignmentId());
                int c = indexed.classIndex(sl.classSectionId());
                int t = indexed.teacherIndex(sl.teacherId());
                int s1 = indexed.slotIndex(sl.startSlotId());
                int dur = sl.durationPeriods();
                lAssign[i] = a;
                lClass[i] = c;
                lTeacher[i] = t;
                lDur[i] = dur;
                lMutable[i] = !sl.locked();
                lessonStartPos[i] = s1;
                if (!sl.locked()) {
                    mutList.add(i);
                    if (dur == 1) clsMutSingles.get(c).add(i);
                }
                place(i, s1);
            }
            this.mutableIndices = mutList.stream().mapToInt(Integer::intValue).toArray();
            this.classMutableSingles = new int[numClasses][];
            for (int c = 0; c < numClasses; c++) {
                classMutableSingles[c] = clsMutSingles.get(c).stream().mapToInt(Integer::intValue).toArray();
            }
        }

        private void place(int li, int s1) {
            int c = lClass[li], t = lTeacher[li], a = lAssign[li], dur = lDur[li], d = slotDay[s1];
            lessonStartPos[li] = s1;
            classSlotLesson[c][s1] = li;
            teacherSlotLesson[t][s1] = li;
            if (dur == 2) {
                int s2 = nextAdjSlot[s1];
                classSlotLesson[c][s2] = li;
                teacherSlotLesson[t][s2] = li;
            }
            teacherDayLoad[t][d] += dur;
            if (assignDayPeriods[a][d] == 0) assignDistinctDays[a]++;
            assignDayPeriods[a][d] += dur;
            assignDayBlocks[a][d]++;
        }

        private void unplace(int li) {
            int c = lClass[li], t = lTeacher[li], a = lAssign[li], dur = lDur[li], s1 = lessonStartPos[li], d = slotDay[s1];
            classSlotLesson[c][s1] = -1;
            teacherSlotLesson[t][s1] = -1;
            if (dur == 2) {
                int s2 = nextAdjSlot[s1];
                classSlotLesson[c][s2] = -1;
                teacherSlotLesson[t][s2] = -1;
            }
            teacherDayLoad[t][d] -= dur;
            assignDayPeriods[a][d] -= dur;
            if (assignDayPeriods[a][d] == 0) assignDistinctDays[a]--;
            assignDayBlocks[a][d]--;
        }

        void restore(int[] pos) {
            for (int i = 0; i < numLessons; i++) unplace(i);
            for (int i = 0; i < numLessons; i++) place(i, pos[i]);
        }

        int randomClassSlot(int c, Random rng) {
            int[] arr = classAllSlots[c];
            return arr.length == 0 ? -1 : arr[rng.nextInt(arr.length)];
        }

        boolean canSwapSingles(int li, int lj) {
            int si = lessonStartPos[li], sj = lessonStartPos[lj];
            int ti = lTeacher[li], tj = lTeacher[lj];
            if (teacherBlocked[ti][sj] || teacherBlocked[tj][si]) return false;
            if (ti != tj && (teacherSlotLesson[ti][sj] >= 0 || teacherSlotLesson[tj][si] >= 0)) return false;
            int di = slotDay[si], dj = slotDay[sj];
            if (di != dj) {
                int ai = lAssign[li], aj = lAssign[lj];
                if (ti != tj) {
                    if (teacherDayLoad[ti][dj] + 1 > teacherMaxDaily[ti]) return false;
                    if (teacherDayLoad[tj][di] + 1 > teacherMaxDaily[tj]) return false;
                }
                if (assignDailyMax[ai] != null && assignDayPeriods[ai][dj] + 1 > assignDailyMax[ai]) return false;
                if (assignDailyMax[aj] != null && assignDayPeriods[aj][di] + 1 > assignDailyMax[aj]) return false;
                if (assignMinDays[ai] != null) {
                    int dd = assignDistinctDays[ai] - (assignDayPeriods[ai][di] == 1 ? 1 : 0) + (assignDayPeriods[ai][dj] == 0 ? 1 : 0);
                    if (dd < assignMinDays[ai]) return false;
                }
                if (assignMinDays[aj] != null) {
                    int dd = assignDistinctDays[aj] - (assignDayPeriods[aj][dj] == 1 ? 1 : 0) + (assignDayPeriods[aj][di] == 0 ? 1 : 0);
                    if (dd < assignMinDays[aj]) return false;
                }
            }
            // Check consecutive cap transiently
            unplace(li); unplace(lj);
            place(li, sj); place(lj, si);
            boolean ok = checkTeacherDayConsec(ti, dj) && checkTeacherDayConsec(tj, di);
            unplace(li); unplace(lj);
            place(li, si); place(lj, sj);
            return ok;
        }

        boolean canMoveSingleToEmpty(int li, int target) {
            if (classUnavail[lClass[li]][target] || classSlotLesson[lClass[li]][target] >= 0) return false;
            int t = lTeacher[li];
            if (teacherBlocked[t][target] || teacherSlotLesson[t][target] >= 0) return false;
            int sOld = lessonStartPos[li], dOld = slotDay[sOld], dNew = slotDay[target];
            if (dOld != dNew) {
                if (teacherDayLoad[t][dNew] + 1 > teacherMaxDaily[t]) return false;
                int a = lAssign[li];
                if (assignDailyMax[a] != null && assignDayPeriods[a][dNew] + 1 > assignDailyMax[a]) return false;
                if (assignMinDays[a] != null) {
                    int dd = assignDistinctDays[a] - (assignDayPeriods[a][dOld] == 1 ? 1 : 0) + (assignDayPeriods[a][dNew] == 0 ? 1 : 0);
                    if (dd < assignMinDays[a]) return false;
                }
            }
            unplace(li); place(li, target);
            boolean ok = checkTeacherDayConsec(t, dNew);
            unplace(li); place(li, sOld);
            return ok;
        }

        boolean canMoveDoubleToEmpty(int li, int target1) {
            int target2 = nextAdjSlot[target1];
            if (target2 < 0) return false;
            int c = lClass[li], t = lTeacher[li];
            int sOld1 = lessonStartPos[li], sOld2 = nextAdjSlot[sOld1];
            int occ1 = classSlotLesson[c][target1], occ2 = classSlotLesson[c][target2];
            if ((occ1 >= 0 && occ1 != li) || (occ2 >= 0 && occ2 != li)) return false;
            if (classUnavail[c][target1] || classUnavail[c][target2]) return false;
            if (teacherBlocked[t][target1] || teacherBlocked[t][target2]) return false;
            int tocc1 = teacherSlotLesson[t][target1], tocc2 = teacherSlotLesson[t][target2];
            if ((tocc1 >= 0 && tocc1 != li) || (tocc2 >= 0 && tocc2 != li)) return false;
            int dOld = slotDay[sOld1], dNew = slotDay[target1];
            if (dOld != dNew) {
                if (teacherDayLoad[t][dNew] + 2 > teacherMaxDaily[t]) return false;
                int a = lAssign[li];
                if (assignDailyMax[a] != null && assignDayPeriods[a][dNew] + 2 > assignDailyMax[a]) return false;
                if (assignMinDays[a] != null) {
                    int dd = assignDistinctDays[a] - (assignDayPeriods[a][dOld] == 2 ? 1 : 0) + (assignDayPeriods[a][dNew] == 0 ? 1 : 0);
                    if (dd < assignMinDays[a]) return false;
                }
            }
            unplace(li); place(li, target1);
            boolean ok = checkTeacherDayConsec(t, dNew);
            unplace(li); place(li, sOld1);
            return ok;
        }

        private boolean checkTeacherDayConsec(int t, int d) {
            int maxC = teacherMaxConsec[t];
            if (maxC == Integer.MAX_VALUE) return true;
            int[] ds = daySlots[d];
            int run = 0;
            int prevBg = -1;
            for (int s : ds) {
                if (breakResets && prevBg >= 0 && slotBreakGroup[s] != prevBg) run = 0;
                if (teacherSlotLesson[t][s] >= 0) {
                    run++;
                    if (run > maxC) return false;
                } else {
                    run = 0;
                }
                prevBg = slotBreakGroup[s];
            }
            return true;
        }

        int teacherDayGapCount(int t, int d) {
            int[] ds = daySlots[d];
            int first = -1, last = -1;
            for (int i = 0; i < ds.length; i++) {
                if (teacherSlotLesson[t][ds[i]] >= 0) {
                    if (first == -1) first = i;
                    last = i;
                }
            }
            if (first < 0 || last <= first + 1) return 0;
            int gaps = 0;
            for (int i = first + 1; i < last; i++) {
                int s = ds[i];
                if (!teacherBlocked[t][s] && teacherSlotLesson[t][s] < 0) gaps++;
            }
            return gaps;
        }

        private long teacherPenalty(int t) {
            long pen = 0L;
            if (wS02 > 0) {
                int g = 0;
                for (int d = 0; d < numDays; d++) g += teacherDayGapCount(t, d);
                pen += g * (long) wS02;
            }
            if ((wS01 > 0 || wS07 > 0) && teacherEligDayCount[t] >= 2) {
                int minL = Integer.MAX_VALUE, maxL = Integer.MIN_VALUE;
                int minF = Integer.MAX_VALUE, maxF = Integer.MIN_VALUE;
                for (int d = 0; d < numDays; d++) {
                    int elig = teacherEligSlotsOnDay[t][d];
                    if (elig > 0) {
                        int load = teacherDayLoad[t][d];
                        int free = Math.max(0, elig - load);
                        if (load < minL) minL = load;
                        if (load > maxL) maxL = load;
                        if (free < minF) minF = free;
                        if (free > maxF) maxF = free;
                    }
                }
                if (wS01 > 0) pen += (maxL - minL) * (long) wS01;
                if (wS07 > 0) pen += (maxF - minF) * (long) wS07;
            }
            return pen;
        }

        private long assignDayS03Penalty(int a, int d) {
            int k = assignDayBlocks[a][d];
            return (wS03 > 0 && k > 1) ? (k - 1L) * wS03 : 0L;
        }

        private long lessonSlotPenalty(int li, int s1) {
            int a = lAssign[li], t = lTeacher[li], dur = lDur[li];
            long p = 0L;
            for (int k = 0; k < dur; k++) {
                int s = (k == 0) ? s1 : nextAdjSlot[s1];
                if (wS04 > 0 && assignHasS04[a] && !assignPrefSlot[a][s]) p += wS04;
                if (wS05 > 0 && assignHasS05[a] && assignAvoidSlot[a][s]) p += wS05;
                if (wS06 > 0 && teacherHasPref[t] && !teacherPref[t][s]) p += wS06;
            }
            return p;
        }

        private long classSingleAdjS09(int c, int a, int s) {
            if (wS09 == 0) return 0L;
            int cnt = 0;
            int prv = prevAdjSlot[s];
            if (prv >= 0) {
                int pl = classSlotLesson[c][prv];
                if (pl >= 0 && lDur[pl] == 1 && lAssign[pl] == a) cnt++;
            }
            int nxt = nextAdjSlot[s];
            if (nxt >= 0) {
                int nl = classSlotLesson[c][nxt];
                if (nl >= 0 && lDur[nl] == 1 && lAssign[nl] == a) cnt++;
            }
            return cnt * (long) wS09;
        }

        private long deltaSwapSingles(int li, int lj) {
            int si = lessonStartPos[li], sj = lessonStartPos[lj];
            int ti = lTeacher[li], tj = lTeacher[lj];
            int ai = lAssign[li], aj = lAssign[lj];
            int di = slotDay[si], dj = slotDay[sj];
            int c = lClass[li];

            long before = teacherPenalty(ti) + (tj != ti ? teacherPenalty(tj) : 0L)
                    + (di != dj ? assignDayS03Penalty(ai, di) + assignDayS03Penalty(ai, dj)
                    + assignDayS03Penalty(aj, di) + assignDayS03Penalty(aj, dj) : 0L)
                    + lessonSlotPenalty(li, si) + lessonSlotPenalty(lj, sj)
                    + classSingleAdjS09(c, ai, si) + classSingleAdjS09(c, aj, sj);

            unplace(li); unplace(lj);
            place(li, sj); place(lj, si);

            long after = teacherPenalty(ti) + (tj != ti ? teacherPenalty(tj) : 0L)
                    + (di != dj ? assignDayS03Penalty(ai, di) + assignDayS03Penalty(ai, dj)
                    + assignDayS03Penalty(aj, di) + assignDayS03Penalty(aj, dj) : 0L)
                    + lessonSlotPenalty(li, sj) + lessonSlotPenalty(lj, si)
                    + classSingleAdjS09(c, ai, sj) + classSingleAdjS09(c, aj, si);

            unplace(li); unplace(lj);
            place(li, si); place(lj, sj);
            return after - before;
        }

        void applySwapSingles(int li, int lj) {
            int si = lessonStartPos[li], sj = lessonStartPos[lj];
            unplace(li); unplace(lj);
            place(li, sj); place(lj, si);
        }

        private long deltaMoveSingleToEmpty(int li, int target) {
            int sOld = lessonStartPos[li], t = lTeacher[li], a = lAssign[li], c = lClass[li];
            int dOld = slotDay[sOld], dNew = slotDay[target];
            long before = teacherPenalty(t)
                    + (dOld != dNew ? assignDayS03Penalty(a, dOld) + assignDayS03Penalty(a, dNew) : 0L)
                    + lessonSlotPenalty(li, sOld) + classSingleAdjS09(c, a, sOld);
            unplace(li); place(li, target);
            long after = teacherPenalty(t)
                    + (dOld != dNew ? assignDayS03Penalty(a, dOld) + assignDayS03Penalty(a, dNew) : 0L)
                    + lessonSlotPenalty(li, target) + classSingleAdjS09(c, a, target);
            unplace(li); place(li, sOld);
            return after - before;
        }

        void applyMoveSingleToEmpty(int li, int target) {
            unplace(li); place(li, target);
        }

        private long deltaMoveDoubleToEmpty(int li, int target1) {
            int sOld1 = lessonStartPos[li], t = lTeacher[li], a = lAssign[li];
            int dOld = slotDay[sOld1], dNew = slotDay[target1];
            long before = teacherPenalty(t)
                    + (dOld != dNew ? assignDayS03Penalty(a, dOld) + assignDayS03Penalty(a, dNew) : 0L)
                    + lessonSlotPenalty(li, sOld1);
            unplace(li); place(li, target1);
            long after = teacherPenalty(t)
                    + (dOld != dNew ? assignDayS03Penalty(a, dOld) + assignDayS03Penalty(a, dNew) : 0L)
                    + lessonSlotPenalty(li, target1);
            unplace(li); place(li, sOld1);
            return after - before;
        }

        void applyMoveDoubleToEmpty(int li, int target1) {
            unplace(li); place(li, target1);
        }

        long exactWeightedObjective() {
            long total = s06ConstPenalty;
            for (int t = 0; t < numTeachers; t++) total += teacherPenalty(t);
            for (int a = 0; a < numAssignments; a++) {
                if (assignTotalBlocks[a] <= 1) continue;
                for (int d = 0; d < numDays; d++) total += assignDayS03Penalty(a, d);
            }
            for (int i = 0; i < numLessons; i++) {
                total += lessonSlotPenalty(i, lessonStartPos[i]);
            }
            if (wS09 > 0) {
                for (int c = 0; c < numClasses; c++) {
                    for (int s = 0; s < numSlots; s++) {
                        int nxt = nextAdjSlot[s];
                        if (nxt < 0) continue;
                        int l1 = classSlotLesson[c][s], l2 = classSlotLesson[c][nxt];
                        if (l1 >= 0 && l2 >= 0 && lDur[l1] == 1 && lDur[l2] == 1 && lAssign[l1] == lAssign[l2]) {
                            total += wS09;
                        }
                    }
                }
            }
            return total;
        }

        List<ScheduledLesson> toScheduledLessons() {
            List<ScheduledLesson> out = new ArrayList<>(numLessons);
            for (int i = 0; i < numLessons; i++) {
                ScheduledLesson o = origLessons.get(i);
                int s1 = lessonStartPos[i];
                UUID startId = indexed.slot(s1).slotId();
                UUID dayId = indexed.slot(s1).dayId();
                List<UUID> occ = lDur[i] == 2
                        ? List.of(startId, indexed.slot(nextAdjSlot[s1]).slotId())
                        : List.of(startId);
                out.add(new ScheduledLesson(
                        o.assignmentId(), o.classSectionId(), o.subjectId(), o.teacherId(),
                        dayId, startId, lDur[i], occ, o.locked(), o.roomId()
                ));
            }
            return out;
        }
    }
}
