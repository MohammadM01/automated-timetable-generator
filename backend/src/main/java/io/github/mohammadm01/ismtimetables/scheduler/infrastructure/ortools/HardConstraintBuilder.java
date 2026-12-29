package io.github.mohammadm01.ismtimetables.scheduler.infrastructure.ortools;

import com.google.ortools.sat.BoolVar;
import com.google.ortools.sat.CpModel;
import com.google.ortools.sat.LinearExpr;
import com.google.ortools.sat.LinearExprBuilder;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CancellationToken;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CandidateDomain;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CandidateDomainDiagnostic;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CandidatePlacement;
import io.github.mohammadm01.ismtimetables.scheduler.domain.IndexedSchedulingProblem;
import io.github.mohammadm01.ismtimetables.scheduler.domain.LessonDemand;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.AssignmentSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TeacherSpec;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Applies all 18 active V1.0 hard constraints ({@code CON-H01}, {@code H02}, {@code H04}–{@code H19})
 * directly onto a fresh {@link CpModel} using sparse indexed lookups and exact fixed locked occupancy.
 * <p>
 * Deferred scope: {@code CON-H03}/{@code CON-H20} (rooms/labs), co-teaching, triple blocks.
 */
final class HardConstraintBuilder {

    private HardConstraintBuilder() {
    }

    /**
     * Checks assignment-level weekly workload and exact-target invariants that are completely
     * determined before placement (since every active assignment's exact weekly demand must be placed).
     */
    static List<CandidateDomainDiagnostic> validatePreSolveWorkload(IndexedSchedulingProblem indexed) {
        List<CandidateDomainDiagnostic> issues = new ArrayList<>();
        int[] assignedByTeacher = new int[indexed.numTeachers()];
        for (int a = 0; a < indexed.numAssignments(); a++) {
            AssignmentSpec as = indexed.assignment(a);
            int tIdx = indexed.assignmentTeacherIndex(a);
            assignedByTeacher[tIdx] += as.requiredWeeklyPeriods();
        }
        for (int t = 0; t < indexed.numTeachers(); t++) {
            TeacherSpec ts = indexed.teacher(t);
            int total = assignedByTeacher[t];
            if (total > ts.maxWeeklyPeriods()) {
                issues.add(new CandidateDomainDiagnostic(
                        "TEACHER_WEEKLY_CAP_EXCEEDED", "CON-H06", null, null, null, ts.teacherId(),
                        List.of(), true,
                        "Assigned weekly periods (" + total + ") exceed maxWeeklyPeriods (" + ts.maxWeeklyPeriods() + ")."));
            }
            if (ts.exactWeeklyTarget() != null && total != ts.exactWeeklyTarget()) {
                issues.add(new CandidateDomainDiagnostic(
                        "TEACHER_EXACT_TARGET_MISMATCH", "CON-H06", null, null, null, ts.teacherId(),
                        List.of(), true,
                        "Assigned weekly periods (" + total + ") do not equal exactWeeklyTarget (" + ts.exactWeeklyTarget() + ")."));
            }
            int eligibleWeek = 0;
            for (int s = 0; s < indexed.numSlots(); s++) {
                if (!indexed.isTeacherHardBlocked(t, s)) {
                    eligibleWeek++;
                }
            }
            int minFreeW = ts.minFreePeriodsPerWeek() != null ? ts.minFreePeriodsPerWeek() : 0;
            if (total > Math.max(0, eligibleWeek - minFreeW)) {
                issues.add(new CandidateDomainDiagnostic(
                        "TEACHER_WEEKLY_FREE_VIOLATED", "CON-H11", null, null, null, ts.teacherId(),
                        List.of(), true,
                        "Assigned weekly periods (" + total + ") violate minFreePeriodsPerWeek=" + minFreeW + "."));
            }
        }
        return issues;
    }

    static boolean applyAll(
            CpModel model,
            IndexedSchedulingProblem indexed,
            List<LessonDemand> demands,
            DecisionVariableRegistry reg,
            CancellationToken cancel
    ) {
        CandidateDomain domain = reg.domain();
        List<CandidatePlacement> allCands = domain.allCandidates();

        // 1. CON-H04 & CON-H13: Exact remaining demand per (assignment, duration)
        //    (Single and mandatory double demands are strictly separate; locked demand already subtracted!)
        for (LessonDemand demand : demands) {
            if (cancel.isCancelled()) return false;
            if (demand.remainingCount() == 0) continue;
            int[] cands = domain.candidatesForDemand(demand.demandIndex());
            BoolVar[] vars = toVars(reg, cands);
            model.addEquality(LinearExpr.sum(vars), demand.remainingCount());
            reg.recordConstraint();
        }

        // 2. CON-H01 (& CON-H09, H11 admin-free, H17 locked): Teacher collision prevention
        //    (Candidates already exclude teacher hard-blocked, admin-free, and locked slots!)
        for (int t = 0; t < indexed.numTeachers(); t++) {
            if (cancel.isCancelled()) return false;
            for (int s = 0; s < indexed.numSlots(); s++) {
                int[] cands = domain.candidatesForTeacherSlot(t, s);
                if (cands.length >= 2) {
                    model.addAtMostOne(toVars(reg, cands));
                    reg.recordConstraint();
                }
            }
        }

        // 3. CON-H02 (& CON-H10, H17 locked): Class collision prevention
        //    (Candidates already exclude class-unavailable and locked slots!)
        for (int c = 0; c < indexed.numClasses(); c++) {
            if (cancel.isCancelled()) return false;
            for (int s = 0; s < indexed.numSlots(); s++) {
                int[] cands = domain.candidatesForClassSlot(c, s);
                if (cands.length >= 2) {
                    model.addAtMostOne(toVars(reg, cands));
                    reg.recordConstraint();
                }
            }
        }

        // 3b. CON-H21 (Phase F13 optional): Room collision prevention (no simultaneous room double-booking).
        //     Double blocks appear in BOTH occupied slots' room reverse index, guaranteeing same-room continuity!
        if (indexed.problem().roomSchedulingEnabled()) {
            for (int r = 0; r < indexed.numRooms(); r++) {
                if (cancel.isCancelled()) return false;
                for (int s = 0; s < indexed.numSlots(); s++) {
                    int[] cands = domain.candidatesForRoomSlot(r, s);
                    if (cands.length >= 2) {
                        model.addAtMostOne(toVars(reg, cands));
                        reg.recordConstraint();
                    }
                }
            }
        }

        // Precompute teacher-day & teacher-slot occupancy helpers once for daily/free/consecutive rules
        boolean breakResets = indexed.problem().breakResetsConsecutive();
        for (int t = 0; t < indexed.numTeachers(); t++) {
            if (cancel.isCancelled()) return false;
            TeacherSpec ts = indexed.teacher(t);
            int minFreeDay = ts.minFreePeriodsPerDay() != null ? ts.minFreePeriodsPerDay() : 0;

            for (int d = 0; d < indexed.numDays(); d++) {
                int[] daySlots = indexed.daySlotIndices(d);
                int lockedOnDay = 0;
                int eligibleOnDay = 0;
                LinearExprBuilder dayLoad = LinearExpr.newBuilder();

                for (int s : daySlots) {
                    boolean isLocked = indexed.isTeacherLocked(t, s);
                    if (isLocked) lockedOnDay++;
                    if (!indexed.isTeacherHardBlocked(t, s)) eligibleOnDay++;
                    for (int ci : domain.candidatesForTeacherSlot(t, s)) {
                        // Each occupied slot contributes +1 (so a double occupying 2 slots adds +2 total!)
                        dayLoad.add(reg.var(ci));
                    }
                }

                // 4. CON-H05, CON-H07, CON-H11: Daily cap AND minFreePeriodsPerDay (unified for principal!)
                int dailyCap = Math.min(ts.maxDailyPeriods(), Math.max(0, eligibleOnDay - minFreeDay));
                int remainingDailyCap = dailyCap - lockedOnDay;
                if (remainingDailyCap < 0) {
                    // Impossible even before adding any generated lesson (force infeasible safely)
                    model.addEquality(LinearExpr.constant(0), 1);
                    reg.recordConstraint();
                    continue;
                }
                model.addLessOrEqual(dayLoad.build(), remainingDailyCap);
                reg.recordConstraint();

                // 5. CON-H12: Sliding-window maxConsecutivePeriods (respecting breakResetsConsecutive & clock gaps!)
                Integer maxConsec = ts.maxConsecutivePeriods();
                if (maxConsec != null && maxConsec > 0) {
                    List<List<Integer>> segments = buildConsecutiveSegments(indexed, daySlots, breakResets);
                    int winSize = maxConsec + 1;
                    for (List<Integer> seg : segments) {
                        if (seg.size() < winSize) continue;
                        for (int start = 0; start + winSize <= seg.size(); start++) {
                            int lockedInWin = 0;
                            LinearExprBuilder winExpr = LinearExpr.newBuilder();
                            boolean hasVar = false;
                            for (int k = 0; k < winSize; k++) {
                                int s = seg.get(start + k);
                                if (indexed.isTeacherLocked(t, s)) {
                                    lockedInWin++;
                                } else {
                                    for (int ci : domain.candidatesForTeacherSlot(t, s)) {
                                        winExpr.add(reg.var(ci));
                                        hasVar = true;
                                    }
                                }
                            }
                            if (lockedInWin > maxConsec) {
                                model.addEquality(LinearExpr.constant(0), 1);
                                reg.recordConstraint();
                            } else if (hasVar) {
                                model.addLessOrEqual(winExpr.build(), maxConsec - lockedInWin);
                                reg.recordConstraint();
                            }
                        }
                    }
                }
            }
        }

        // 6. Subject-specific hard constraints: dailyMaxPeriods & minDistinctDays (exact bidirectional channeling!)
        Map<String, List<Integer>> lockedByClassSubjDay = new HashMap<>();
        for (var lp : indexed.problem().lockedPlacements()) {
            int aIdx = indexed.assignmentIndex(lp.assignmentId());
            int cIdx = indexed.assignmentClassIndex(aIdx);
            int subIdx = indexed.assignmentSubjectIndex(aIdx);
            int s0 = indexed.slotIndex(lp.occupiedSlotIds().get(0));
            int dIdx = indexed.slotDayIndex(s0);
            String key = cIdx + ":" + subIdx + ":" + dIdx;
            lockedByClassSubjDay.computeIfAbsent(key, k -> new ArrayList<>()).add(lp.durationPeriods());
        }

        for (int a = 0; a < indexed.numAssignments(); a++) {
            if (cancel.isCancelled()) return false;
            AssignmentSpec as = indexed.assignment(a);
            if (as.dailyMaxPeriods() == null && (as.minDistinctDays() == null || as.minDistinctDays() <= 0)) {
                continue;
            }
            int cIdx = indexed.assignmentClassIndex(a);
            int subIdx = indexed.assignmentSubjectIndex(a);

            // Group assignment candidates by working day
            List<List<Integer>> candsByDay = new ArrayList<>(indexed.numDays());
            for (int d = 0; d < indexed.numDays(); d++) candsByDay.add(new ArrayList<>());
            for (int ci : domain.candidatesForAssignment(a)) {
                candsByDay.get(allCands.get(ci).dayIndex()).add(ci);
            }

            if (as.dailyMaxPeriods() != null) {
                int dailyMax = as.dailyMaxPeriods();
                for (int d = 0; d < indexed.numDays(); d++) {
                    int lockedPeriods = sumList(lockedByClassSubjDay.get(cIdx + ":" + subIdx + ":" + d));
                    List<Integer> dayCands = candsByDay.get(d);
                    if (lockedPeriods > dailyMax) {
                        model.addEquality(LinearExpr.constant(0), 1);
                        reg.recordConstraint();
                    } else if (!dayCands.isEmpty()) {
                        LinearExprBuilder expr = LinearExpr.newBuilder();
                        for (int ci : dayCands) {
                            // Double block counts as 2 periods toward dailyMaxPeriods!
                            expr.addTerm(reg.var(ci), allCands.get(ci).durationPeriods());
                        }
                        model.addLessOrEqual(expr.build(), dailyMax - lockedPeriods);
                        reg.recordConstraint();
                    }
                }
            }

            if (as.minDistinctDays() != null && as.minDistinctDays() > 0) {
                int minDays = as.minDistinctDays();
                LinearExprBuilder usedDaysSum = LinearExpr.newBuilder();
                int fixedLockedDays = 0;
                for (int d = 0; d < indexed.numDays(); d++) {
                    int lockedPeriods = sumList(lockedByClassSubjDay.get(cIdx + ":" + subIdx + ":" + d));
                    if (lockedPeriods > 0) {
                        // Day is already used by a locked lesson (double counts as ONE distinct day!)
                        fixedLockedDays++;
                        continue;
                    }
                    List<Integer> dayCands = candsByDay.get(d);
                    if (dayCands.isEmpty()) {
                        continue;
                    }
                    BoolVar dayUsed = reg.newAuxiliaryBool(model, "dayUsed_a" + a + "_d" + d);
                    BoolVar[] vars = toVars(reg, dayCands);
                    // Bidirectional exact channeling:
                    //   dayUsed == 1  <=>  sum(vars) >= 1
                    model.addLessOrEqual(dayUsed, LinearExpr.sum(vars));
                    reg.recordConstraint();
                    for (BoolVar v : vars) {
                        model.addLessOrEqual(v, dayUsed);
                        reg.recordConstraint();
                    }
                    usedDaysSum.add(dayUsed);
                }
                if (fixedLockedDays < minDays) {
                    model.addGreaterOrEqual(usedDaysSum.build(), minDays - fixedLockedDays);
                    reg.recordConstraint();
                }
            }
        }
        return true;
    }

    private static List<List<Integer>> buildConsecutiveSegments(
            IndexedSchedulingProblem indexed,
            int[] daySlots,
            boolean breakResetsConsecutive
    ) {
        if (!breakResetsConsecutive) {
            List<Integer> all = new ArrayList<>(daySlots.length);
            for (int s : daySlots) all.add(s);
            return List.of(all);
        }
        List<List<Integer>> segments = new ArrayList<>();
        List<Integer> current = new ArrayList<>();
        Integer prevBg = null;
        for (int s : daySlots) {
            int bg = indexed.slot(s).breakGroupNo();
            if (prevBg != null && prevBg != bg) {
                if (!current.isEmpty()) segments.add(current);
                current = new ArrayList<>();
            }
            current.add(s);
            prevBg = bg;
        }
        if (!current.isEmpty()) segments.add(current);
        return segments;
    }

    private static BoolVar[] toVars(DecisionVariableRegistry reg, int[] candIndices) {
        BoolVar[] vars = new BoolVar[candIndices.length];
        for (int i = 0; i < candIndices.length; i++) {
            vars[i] = reg.var(candIndices[i]);
        }
        return vars;
    }

    private static BoolVar[] toVars(DecisionVariableRegistry reg, List<Integer> candIndices) {
        BoolVar[] vars = new BoolVar[candIndices.size()];
        for (int i = 0; i < candIndices.size(); i++) {
            vars[i] = reg.var(candIndices.get(i));
        }
        return vars;
    }

    private static int sumList(List<Integer> vals) {
        if (vals == null) return 0;
        int sum = 0;
        for (int v : vals) sum += v;
        return sum;
    }
}
