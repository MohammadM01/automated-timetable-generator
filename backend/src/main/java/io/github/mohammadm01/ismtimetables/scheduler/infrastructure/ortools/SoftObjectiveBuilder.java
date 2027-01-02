package io.github.mohammadm01.ismtimetables.scheduler.infrastructure.ortools;

import com.google.ortools.sat.BoolVar;
import com.google.ortools.sat.CpModel;
import com.google.ortools.sat.IntVar;
import com.google.ortools.sat.LinearArgument;
import com.google.ortools.sat.LinearExpr;
import com.google.ortools.sat.LinearExprBuilder;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CancellationToken;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CandidateDomain;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CandidatePlacement;
import io.github.mohammadm01.ismtimetables.scheduler.domain.IndependentPenaltyEvaluator;
import io.github.mohammadm01.ismtimetables.scheduler.domain.IndexedSchedulingProblem;
import io.github.mohammadm01.ismtimetables.scheduler.domain.RoomSoftPenaltyEvaluator;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduledLesson;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.AssignmentSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.ClassSectionSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.LockedPlacementSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.RoomSoftWeights;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.RoomSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.SoftRuleWeights;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.SubjectSlotPref;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.SubjectSlotPrefSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TeacherSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TimeSlotSpec;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Builds the exact weighted integer minimization objective over all 8 active V1.0 soft constraints
 * ({@code CON-S01}–{@code S07}, {@code CON-S09}) using bidirectional channeling and exact bounded
 * equalities so CP-SAT's objective matches {@link IndependentPenaltyEvaluator} on BOTH optimal
 * proofs and non-optimal feasible incumbents.
 * <p>
 * Deferred outside V1.0: {@code CON-S08} (minimal change) and {@code CON-S10} (room utilization).
 */
final class SoftObjectiveBuilder {

    private SoftObjectiveBuilder() {
    }

    static ObjectiveBuildResult applyObjectiveAndHints(
            CpModel model,
            IndexedSchedulingProblem indexed,
            DecisionVariableRegistry reg,
            List<ScheduledLesson> stage1Incumbent,
            Long safeUpperBound,
            CancellationToken cancel
    ) {
        SoftRuleWeights weights = indexed.problem().softWeights();
        long worstCaseBound = IndependentPenaltyEvaluator.computeSafeWeightedUpperBound(indexed.problem());

        CandidateDomain domain = reg.domain();
        List<CandidatePlacement> allCands = domain.allCandidates();
        LinearExprBuilder objective = LinearExpr.newBuilder();
        long constantOffset = 0L;

        int wS01 = weights.balancedDailyLoad();
        int wS02 = weights.minimizeTeacherGaps();
        int wS03 = weights.subjectDistribution();
        int wS04 = weights.preferredMorningSubjects();
        int wS05 = weights.avoidLateSubjects();
        int wS06 = weights.preferredTeacherPeriods();
        int wS07 = weights.balancedFreeSpread();
        int wS09 = weights.avoidAdjacentSingles();

        // Track assigned weekly periods per teacher (for S06 constant target deviation & skipping zero-load teachers)
        long[] assignedWeeklyByTeacher = new long[indexed.numTeachers()];
        for (int a = 0; a < indexed.numAssignments(); a++) {
            int tIdx = indexed.assignmentTeacherIndex(a);
            assignedWeeklyByTeacher[tIdx] += indexed.assignment(a).requiredWeeklyPeriods();
        }

        // Precompute class+subject preference sets
        Map<Long, Set<Integer>> preferredSlotsByClassSubj = new HashMap<>();
        Map<Long, Set<Integer>> avoidedSlotsByClassSubj = new HashMap<>();
        if (wS04 > 0 || wS05 > 0) {
            for (SubjectSlotPrefSpec sp : indexed.problem().subjectSlotPreferences()) {
                int cIdx = indexed.classIndex(sp.classSectionId());
                int subIdx = indexed.subjectIndex(sp.subjectId());
                int sIdx = indexed.slotIndex(sp.timeSlotId());
                long csKey = (((long) cIdx) << 20) | ((long) subIdx);
                if (sp.preference() == SubjectSlotPref.PREFERRED) {
                    preferredSlotsByClassSubj.computeIfAbsent(csKey, k -> new HashSet<>()).add(sIdx);
                } else if (sp.preference() == SubjectSlotPref.AVOIDED) {
                    avoidedSlotsByClassSubj.computeIfAbsent(csKey, k -> new HashSet<>()).add(sIdx);
                }
            }
        }

        // 1. CON-S01 (balanced daily workload), CON-S02 (internal idle gaps), CON-S07 (balanced free spread)
        if (wS01 > 0 || wS02 > 0 || wS07 > 0) {
            for (int t = 0; t < indexed.numTeachers(); t++) {
                if (cancel.isCancelled()) return ObjectiveBuildResult.cancelledResult();
                TeacherSpec ts = indexed.teacher(t);
                List<IntVar> loadExprs = new ArrayList<>();
                List<IntVar> freeExprs = new ArrayList<>();
                List<Integer> eligDayCounts = new ArrayList<>();
                List<Integer> fixedDayLoads = new ArrayList<>();

                boolean needBalance = (wS01 > 0 || wS07 > 0);
                boolean needGaps = (wS02 > 0 && assignedWeeklyByTeacher[t] >= 2 && ts.maxDailyPeriods() >= 2);

                for (int d = 0; d < indexed.numDays(); d++) {
                    int[] daySlots = indexed.daySlotIndices(d);
                    int eligOnDay = 0;
                    int lockedOnDay = 0;
                    int varCandCount = 0;
                    for (int s : daySlots) {
                        if (!indexed.isTeacherHardBlocked(t, s)) eligOnDay++;
                        if (indexed.isTeacherLocked(t, s)) lockedOnDay++;
                        varCandCount += domain.candidatesForTeacherSlot(t, s).length;
                    }

                    if (needBalance && eligOnDay > 0) {
                        eligDayCounts.add(eligOnDay);
                        if (varCandCount == 0) {
                            fixedDayLoads.add(lockedOnDay);
                            loadExprs.add(null);
                            freeExprs.add(null);
                        } else {
                            int upper = Math.min(ts.maxDailyPeriods(), eligOnDay);
                            IntVar dayLoad = reg.newAuxiliaryInt(model, lockedOnDay, Math.max(lockedOnDay, upper),
                                    "dl_t" + t + "_d" + d);
                            LinearExprBuilder lb = LinearExpr.newBuilder();
                            lb.add(lockedOnDay);
                            for (int s : daySlots) {
                                for (int ci : domain.candidatesForTeacherSlot(t, s)) {
                                    lb.add(reg.var(ci));
                                }
                            }
                            model.addEquality(dayLoad, lb.build());
                            reg.recordConstraint();
                            fixedDayLoads.add(-1);
                            loadExprs.add(dayLoad);
                            if (wS07 > 0) {
                                IntVar dayFree = reg.newAuxiliaryInt(model, 0, eligOnDay, "df_t" + t + "_d" + d);
                                model.addEquality(dayFree, LinearExpr.newBuilder().add(eligOnDay).addTerm(dayLoad, -1).build());
                                reg.recordConstraint();
                                freeExprs.add(dayFree);
                            }
                        }
                    }

                    // CON-S02: Exact linear prefix/suffix gap indicator (only eligible non-blocked internal slots!)
                    if (needGaps && daySlots.length >= 3 && eligOnDay >= 1) {
                        constantOffset = Math.addExact(constantOffset,
                                addTeacherDayGaps(model, indexed, domain, reg, t, d, daySlots, wS02, objective));
                    }
                }

                // Finish CON-S01 spread = max(L) - min(L)
                if (wS01 > 0 && eligDayCounts.size() >= 2) {
                    constantOffset = Math.addExact(constantOffset,
                            addMinMaxSpread(model, reg, "s01_t" + t, loadExprs, fixedDayLoads,
                                    null, ts.maxDailyPeriods(), wS01, objective));
                }
                // Finish CON-S07 freeSpread = max(F) - min(F)
                if (wS07 > 0 && eligDayCounts.size() >= 2) {
                    int maxElig = eligDayCounts.stream().mapToInt(Integer::intValue).max().orElse(0);
                    List<Integer> fixedFrees = new ArrayList<>(eligDayCounts.size());
                    for (int i = 0; i < eligDayCounts.size(); i++) {
                        int fl = fixedDayLoads.get(i);
                        fixedFrees.add(fl < 0 ? -1 : Math.max(0, eligDayCounts.get(i) - fl));
                    }
                    constantOffset = Math.addExact(constantOffset,
                            addMinMaxSpread(model, reg, "s07_t" + t, freeExprs, fixedFrees,
                                    null, maxElig, wS07, objective));
                }
            }
        }

        // 2. CON-S03: Excess same-day lesson blocks (1 block per single OR mandatory double!)
        if (wS03 > 0) {
            Map<String, Integer> lockedBlocksByAssignDay = new HashMap<>();
            for (var lp : indexed.problem().lockedPlacements()) {
                int aIdx = indexed.assignmentIndex(lp.assignmentId());
                int dIdx = indexed.slotDayIndex(indexed.slotIndex(lp.occupiedSlotIds().get(0)));
                lockedBlocksByAssignDay.merge(aIdx + ":" + dIdx, 1, Integer::sum);
            }
            for (int a = 0; a < indexed.numAssignments(); a++) {
                if (cancel.isCancelled()) return ObjectiveBuildResult.cancelledResult();
                AssignmentSpec as = indexed.assignment(a);
                int totalBlocks = as.requiredSingles() + as.requiredDoubles();
                if (totalBlocks <= 1) continue;
                List<List<Integer>> candsByDay = new ArrayList<>(indexed.numDays());
                for (int d = 0; d < indexed.numDays(); d++) candsByDay.add(new ArrayList<>());
                for (int ci : domain.candidatesForAssignment(a)) {
                    candsByDay.get(allCands.get(ci).dayIndex()).add(ci);
                }
                for (int d = 0; d < indexed.numDays(); d++) {
                    int lockedB = lockedBlocksByAssignDay.getOrDefault(a + ":" + d, 0);
                    List<Integer> dayCands = candsByDay.get(d);
                    int maxPossible = lockedB + dayCands.size();
                    if (maxPossible <= 1) continue;
                    if (dayCands.isEmpty()) {
                        constantOffset = Math.addExact(constantOffset, Math.multiplyExact(lockedB - 1L, wS03));
                    } else {
                        LinearExprBuilder blockMinusOne = LinearExpr.newBuilder();
                        blockMinusOne.add(lockedB - 1L);
                        for (int ci : dayCands) blockMinusOne.add(reg.var(ci));
                        IntVar excess = reg.newAuxiliaryInt(model, 0, Math.min(totalBlocks, maxPossible) - 1L,
                                "s03_a" + a + "_d" + d);
                        model.addMaxEquality(excess, new LinearArgument[]{LinearExpr.constant(0), blockMinusOne.build()});
                        reg.recordConstraint();
                        objective.addTerm(excess, wS03);
                    }
                }
            }
        }

        // 3. CON-S04 (missed PREFERRED subject slots) & CON-S05 (AVOIDED subject slots)
        if (wS04 > 0 || wS05 > 0) {
            for (var lp : indexed.problem().lockedPlacements()) {
                int aIdx = indexed.assignmentIndex(lp.assignmentId());
                long csKey = (((long) indexed.assignmentClassIndex(aIdx)) << 20) | ((long) indexed.assignmentSubjectIndex(aIdx));
                Set<Integer> prefSet = preferredSlotsByClassSubj.get(csKey);
                Set<Integer> avoidSet = avoidedSlotsByClassSubj.get(csKey);
                for (UUID sid : lp.occupiedSlotIds()) {
                    int sIdx = indexed.slotIndex(sid);
                    if (wS04 > 0 && prefSet != null && !prefSet.isEmpty() && !prefSet.contains(sIdx)) {
                        constantOffset = Math.addExact(constantOffset, wS04);
                    }
                    if (wS05 > 0 && avoidSet != null && avoidSet.contains(sIdx)) {
                        constantOffset = Math.addExact(constantOffset, wS05);
                    }
                }
            }
            for (int ci = 0; ci < allCands.size(); ci++) {
                CandidatePlacement cp = allCands.get(ci);
                int aIdx = cp.assignmentIndex();
                long csKey = (((long) indexed.assignmentClassIndex(aIdx)) << 20) | ((long) indexed.assignmentSubjectIndex(aIdx));
                Set<Integer> prefSet = preferredSlotsByClassSubj.get(csKey);
                Set<Integer> avoidSet = avoidedSlotsByClassSubj.get(csKey);
                long coeff = 0L;
                for (int sIdx : cp.occupiedSlotIndices()) {
                    if (wS04 > 0 && prefSet != null && !prefSet.isEmpty() && !prefSet.contains(sIdx)) {
                        coeff = Math.addExact(coeff, wS04);
                    }
                    if (wS05 > 0 && avoidSet != null && avoidSet.contains(sIdx)) {
                        coeff = Math.addExact(coeff, wS05);
                    }
                }
                if (coeff > 0L) {
                    objective.addTerm(reg.var(ci), coeff);
                }
            }
        }

        // 4. CON-S06: Teacher preferred slots (variable) + preferredWeeklyTarget L1 (constant offset for exact parity!)
        if (wS06 > 0) {
            for (int t = 0; t < indexed.numTeachers(); t++) {
                TeacherSpec ts = indexed.teacher(t);
                if (ts.preferredWeeklyTarget() != null) {
                    long dev = Math.abs(assignedWeeklyByTeacher[t] - ts.preferredWeeklyTarget());
                    constantOffset = Math.addExact(constantOffset, Math.multiplyExact(dev, wS06));
                }
            }
            for (var lp : indexed.problem().lockedPlacements()) {
                int tIdx = indexed.teacherIndex(lp.teacherId());
                TeacherSpec ts = indexed.teacher(tIdx);
                if (ts.preferredSlotIds().isEmpty()) continue;
                for (UUID sid : lp.occupiedSlotIds()) {
                    if (!indexed.isTeacherPreferred(tIdx, indexed.slotIndex(sid))) {
                        constantOffset = Math.addExact(constantOffset, wS06);
                    }
                }
            }
            for (int ci = 0; ci < allCands.size(); ci++) {
                CandidatePlacement cp = allCands.get(ci);
                int tIdx = indexed.assignmentTeacherIndex(cp.assignmentIndex());
                if (indexed.teacher(tIdx).preferredSlotIds().isEmpty()) continue;
                long missed = 0L;
                for (int sIdx : cp.occupiedSlotIndices()) {
                    if (!indexed.isTeacherPreferred(tIdx, sIdx)) {
                        missed++;
                    }
                }
                if (missed > 0L) {
                    objective.addTerm(reg.var(ci), Math.multiplyExact(missed, wS06));
                }
            }
        }

        // 5. CON-S09: Avoid unrequested adjacent same-assignment SINGLE repeats (doubles NOT penalized!)
        if (wS09 > 0) {
            Map<Long, Integer> lockedSingleByAssignSlot = new HashMap<>();
            for (var lp : indexed.problem().lockedPlacements()) {
                if (lp.durationPeriods() == 1) {
                    int aIdx = indexed.assignmentIndex(lp.assignmentId());
                    int sIdx = indexed.slotIndex(lp.occupiedSlotIds().get(0));
                    lockedSingleByAssignSlot.put((((long) aIdx) << 20) | sIdx, 1);
                }
            }
            for (int a = 0; a < indexed.numAssignments(); a++) {
                if (cancel.isCancelled()) return ObjectiveBuildResult.cancelledResult();
                if (indexed.assignment(a).requiredSingles() < 2) continue;
                Map<Integer, Integer> singleCandAtSlot = new HashMap<>();
                for (int ci : domain.candidatesForAssignment(a)) {
                    CandidatePlacement cp = allCands.get(ci);
                    if (cp.durationPeriods() == 1) {
                        singleCandAtSlot.put(cp.startSlotIndex(), ci);
                    }
                }
                for (int s1 = 0; s1 < indexed.numSlots(); s1++) {
                    int s2 = indexed.nextAdjacentTeachingSlot(s1);
                    if (s2 < 0) continue;
                    boolean l1 = lockedSingleByAssignSlot.containsKey((((long) a) << 20) | s1);
                    boolean l2 = lockedSingleByAssignSlot.containsKey((((long) a) << 20) | s2);
                    Integer c1 = singleCandAtSlot.get(s1);
                    Integer c2 = singleCandAtSlot.get(s2);
                    if (l1 && l2) {
                        constantOffset = Math.addExact(constantOffset, wS09);
                    } else if (l1 && c2 != null) {
                        objective.addTerm(reg.var(c2), wS09);
                    } else if (l2 && c1 != null) {
                        objective.addTerm(reg.var(c1), wS09);
                    } else if (c1 != null && c2 != null) {
                        BoolVar v1 = reg.var(c1);
                        BoolVar v2 = reg.var(c2);
                        BoolVar rep = reg.newAuxiliaryBool(model, "s09_a" + a + "_s" + s1);
                        // Exact bidirectional Boolean AND channeling: rep == (v1 && v2)
                        model.addBoolAnd(new com.google.ortools.sat.Literal[]{v1, v2}).onlyEnforceIf(rep);
                        model.addBoolOr(new com.google.ortools.sat.Literal[]{v1.not(), v2.not(), rep});
                        reg.recordConstraints(2);
                        objective.addTerm(rep, wS09);
                    }
                }
            }
        }

        // Phase F13 optional linear room soft penalties (exact parity with RoomSoftPenaltyEvaluator)
        if (indexed.problem().roomSchedulingEnabled()) {
            RoomSoftWeights rw = indexed.problem().roomSoftWeights();
            for (LockedPlacementSpec lp : indexed.problem().lockedPlacements()) {
                int rIdx = indexed.roomIndexOrMinusOne(lp.lockedRoomId());
                if (rIdx < 0) continue;
                int aIdx = indexed.assignmentIndex(lp.assignmentId());
                ClassSectionSpec cs = indexed.classSection(indexed.assignmentClassIndex(aIdx));
                int hIdx = indexed.roomIndexOrMinusOne(cs.homeRoomId());
                RoomSpec home = hIdx >= 0 ? indexed.room(hIdx) : null;
                long lpPen = RoomSoftPenaltyEvaluator.placementPenalty(
                        rw, cs, indexed.assignment(aIdx), indexed.room(rIdx), home);
                if (lpPen > 0L) {
                    constantOffset = Math.addExact(constantOffset, lpPen);
                }
            }
            for (int ci = 0; ci < allCands.size(); ci++) {
                CandidatePlacement cp = allCands.get(ci);
                if (cp.roomIndex() < 0) continue;
                ClassSectionSpec cs = indexed.classSection(cp.classIndex());
                int hIdx = indexed.roomIndexOrMinusOne(cs.homeRoomId());
                RoomSpec home = hIdx >= 0 ? indexed.room(hIdx) : null;
                long pen = RoomSoftPenaltyEvaluator.placementPenalty(
                        rw, cs, indexed.assignment(cp.assignmentIndex()), indexed.room(cp.roomIndex()), home);
                if (pen > 0L) {
                    objective.addTerm(reg.var(ci), pen);
                }
            }
        }

        if (constantOffset > 0L) {
            objective.add(constantOffset);
        }
        LinearExpr totalExpr = objective.build();
        model.minimize(totalExpr);

        // Optional safe objective upper bound from independently verified Stage 1 incumbent
        if (safeUpperBound != null) {
            model.addLessOrEqual(totalExpr, safeUpperBound);
            reg.recordConstraint();
        }

        // Map Stage 1 hints strictly by STABLE IDENTITY (assignmentId:duration:startSlotId[:roomId])!
        if (stage1Incumbent != null && !stage1Incumbent.isEmpty()) {
            boolean roomsOn = indexed.problem().roomSchedulingEnabled();
            Set<String> chosenKeys = new HashSet<>(stage1Incumbent.size() * 2);
            for (ScheduledLesson l : stage1Incumbent) {
                if (!l.locked()) {
                    chosenKeys.add(placementKey(l.assignmentId(), l.durationPeriods(), l.startSlotId(),
                            roomsOn ? l.roomId() : null));
                }
            }
            for (int ci = 0; ci < allCands.size(); ci++) {
                CandidatePlacement cp = allCands.get(ci);
                UUID aId = indexed.assignment(cp.assignmentIndex()).assignmentId();
                UUID sId = indexed.slot(cp.startSlotIndex()).slotId();
                UUID rId = (roomsOn && cp.roomIndex() >= 0) ? indexed.room(cp.roomIndex()).roomId() : null;
                model.addHint(reg.var(ci), chosenKeys.contains(placementKey(aId, cp.durationPeriods(), sId, rId)));
            }
        }

        return new ObjectiveBuildResult(worstCaseBound, constantOffset, totalExpr, false);
    }

    private static String placementKey(UUID assignmentId, int duration, UUID startSlotId, UUID roomId) {
        return assignmentId + ":" + duration + ":" + startSlotId + (roomId != null ? ":" + roomId : "");
    }

    private static long addTeacherDayGaps(
            CpModel model,
            IndexedSchedulingProblem indexed,
            CandidateDomain domain,
            DecisionVariableRegistry reg,
            int t,
            int d,
            int[] daySlots,
            int weight,
            LinearExprBuilder objective
    ) {
        int m = daySlots.length;
        // Build busy indicators: null = constant 0, Boolean.TRUE sentinel via byte[] state
        byte[] busyConst = new byte[m]; // 0=var, 1=const0, 2=const1
        BoolVar[] busyVar = new BoolVar[m];
        for (int i = 0; i < m; i++) {
            int s = daySlots[i];
            if (indexed.isTeacherLocked(t, s)) {
                busyConst[i] = 2;
            } else {
                int[] cands = domain.candidatesForTeacherSlot(t, s);
                if (cands.length == 0) {
                    busyConst[i] = 1;
                } else if (cands.length == 1) {
                    busyVar[i] = reg.var(cands[0]);
                } else {
                    BoolVar b = reg.newAuxiliaryBool(model, "busy_t" + t + "_d" + d + "_i" + i);
                    LinearExprBuilder sum = LinearExpr.newBuilder();
                    for (int ci : cands) sum.add(reg.var(ci));
                    model.addEquality(b, sum.build());
                    reg.recordConstraint();
                    busyVar[i] = b;
                }
            }
        }

        // Prefix taught strictly before i: exact tight linear convex hull of p[i] = max(p[i-1], b[i-1])
        byte[] prefConst = new byte[m]; // 0=var, 1=const0, 2=const1
        BoolVar[] prefVar = new BoolVar[m];
        prefConst[0] = 1;
        for (int i = 1; i < m; i++) {
            byte pc = prefConst[i - 1];
            byte bc = busyConst[i - 1];
            if (pc == 2 || bc == 2) {
                prefConst[i] = 2;
            } else if (pc == 1 && bc == 1) {
                prefConst[i] = 1;
            } else if (pc == 1) {
                prefVar[i] = busyVar[i - 1];
            } else if (bc == 1) {
                prefVar[i] = prefVar[i - 1];
            } else {
                BoolVar p = reg.newAuxiliaryBool(model, "pref_t" + t + "_d" + d + "_i" + i);
                model.addGreaterOrEqual(p, prefVar[i - 1]);
                model.addGreaterOrEqual(p, busyVar[i - 1]);
                model.addLessOrEqual(p, LinearExpr.newBuilder().add(prefVar[i - 1]).add(busyVar[i - 1]).build());
                reg.recordConstraints(3);
                prefVar[i] = p;
            }
        }

        // Suffix taught strictly after i: exact tight linear convex hull of q[i] = max(q[i+1], b[i+1])
        byte[] suffConst = new byte[m];
        BoolVar[] suffVar = new BoolVar[m];
        suffConst[m - 1] = 1;
        for (int i = m - 2; i >= 0; i--) {
            byte sc = suffConst[i + 1];
            byte bc = busyConst[i + 1];
            if (sc == 2 || bc == 2) {
                suffConst[i] = 2;
            } else if (sc == 1 && bc == 1) {
                suffConst[i] = 1;
            } else if (sc == 1) {
                suffVar[i] = busyVar[i + 1];
            } else if (bc == 1) {
                suffVar[i] = suffVar[i + 1];
            } else {
                BoolVar q = reg.newAuxiliaryBool(model, "suff_t" + t + "_d" + d + "_i" + i);
                model.addGreaterOrEqual(q, suffVar[i + 1]);
                model.addGreaterOrEqual(q, busyVar[i + 1]);
                model.addLessOrEqual(q, LinearExpr.newBuilder().add(suffVar[i + 1]).add(busyVar[i + 1]).build());
                reg.recordConstraints(3);
                suffVar[i] = q;
            }
        }

        long constAdded = 0L;
        for (int i = 1; i < m - 1; i++) {
            int s = daySlots[i];
            // Hard-blocked or admin-free slots are NOT eligible idle teaching gaps!
            if (indexed.isTeacherHardBlocked(t, s)) continue;
            byte pc = prefConst[i], sc = suffConst[i], bc = busyConst[i];
            if (pc == 1 || sc == 1 || bc == 2) continue;
            if (pc == 2 && sc == 2 && bc == 1) {
                constAdded = Math.addExact(constAdded, weight);
            } else if (pc == 2 && sc == 2) {
                objective.add(weight);
                objective.addTerm(busyVar[i], -weight);
            } else {
                // Exact tight linear McCormick convex hull of g == (p && q && !b):
                // Identical truth table on {0,1}^3 with dramatically stronger LP relaxation!
                BoolVar g = reg.newAuxiliaryBool(model, "gap_t" + t + "_d" + d + "_i" + i);
                LinearExprBuilder lb = LinearExpr.newBuilder();
                int rhsOffset = -1;
                int linCount = 0;
                if (pc != 2) {
                    lb.add(prefVar[i]);
                    model.addLessOrEqual(g, prefVar[i]);
                    linCount++;
                } else {
                    rhsOffset += 1;
                }
                if (sc != 2) {
                    lb.add(suffVar[i]);
                    model.addLessOrEqual(g, suffVar[i]);
                    linCount++;
                } else {
                    rhsOffset += 1;
                }
                if (bc != 1) {
                    lb.addTerm(busyVar[i], -1);
                    model.addLessOrEqual(LinearExpr.newBuilder().add(g).add(busyVar[i]).build(), 1);
                    linCount++;
                }
                lb.add(rhsOffset);
                model.addGreaterOrEqual(g, lb.build());
                reg.recordConstraints(linCount + 1);
                objective.addTerm(g, weight);
            }
        }
        return constAdded;
    }

    private static long addMinMaxSpread(
            CpModel model,
            DecisionVariableRegistry reg,
            String prefix,
            List<IntVar> vars,
            List<Integer> fixedVals,
            Object unused,
            int maxPossible,
            int weight,
            LinearExprBuilder objective
    ) {
        int n = vars.size();
        boolean anyVar = false;
        LinearArgument[] args = new LinearArgument[n];
        int minFixed = Integer.MAX_VALUE;
        int maxFixed = Integer.MIN_VALUE;
        for (int i = 0; i < n; i++) {
            IntVar v = vars.get(i);
            if (v != null) {
                args[i] = v;
                anyVar = true;
            } else {
                int fv = fixedVals.get(i);
                args[i] = LinearExpr.constant(fv);
                minFixed = Math.min(minFixed, fv);
                maxFixed = Math.max(maxFixed, fv);
            }
        }
        if (!anyVar) {
            return Math.multiplyExact((long) (maxFixed - minFixed), weight);
        }
        IntVar maxV = reg.newAuxiliaryInt(model, 0, maxPossible, prefix + "_max");
        IntVar minV = reg.newAuxiliaryInt(model, 0, maxPossible, prefix + "_min");
        model.addMaxEquality(maxV, args);
        model.addMinEquality(minV, args);
        reg.recordConstraints(2);
        objective.addTerm(maxV, weight);
        objective.addTerm(minV, -weight);
        return 0L;
    }

    record ObjectiveBuildResult(long worstCaseUpperBound, long constantOffset, LinearExpr objectiveExpr, boolean cancelled) {
        static ObjectiveBuildResult cancelledResult() {
            return new ObjectiveBuildResult(0L, 0L, null, true);
        }
    }
}
