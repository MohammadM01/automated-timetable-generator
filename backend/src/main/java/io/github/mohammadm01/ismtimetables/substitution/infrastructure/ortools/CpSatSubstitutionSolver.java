package io.github.mohammadm01.ismtimetables.substitution.infrastructure.ortools;

import com.google.ortools.Loader;
import com.google.ortools.sat.CpModel;
import com.google.ortools.sat.CpSolver;
import com.google.ortools.sat.CpSolverStatus;
import com.google.ortools.sat.LinearExpr;
import com.google.ortools.sat.LinearExprBuilder;
import com.google.ortools.sat.Literal;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.AffectedLessonGroup;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.CandidateScore;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.CandidateTeacherState;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.EligibilityMode;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.SolvedGroupAssignment;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.SubstitutionPolicy;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.SubstitutionSolveResult;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionPolicyEvaluator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Global two-stage lexicographic Google OR-Tools CP-SAT substitution optimizer.
 * <p>
 * Stage 1 maximizes total covered periods across ALL affected lessons simultaneously
 * (strictly outperforming greedy first-available when scarce specialists overlap).
 * Stage 2 fixes optimal coverage and maximizes total fairness/expertise quality score.
 */
@Component
public class CpSatSubstitutionSolver {

    private static volatile boolean nativesLoaded = false;

    private static void ensureNatives() {
        if (!nativesLoaded) {
            synchronized (CpSatSubstitutionSolver.class) {
                if (!nativesLoaded) {
                    Loader.loadNativeLibraries();
                    nativesLoaded = true;
                }
            }
        }
    }

    public SubstitutionSolveResult solve(
            List<AffectedLessonGroup> groups,
            List<CandidateTeacherState> candidates,
            SubstitutionPolicy policy,
            Map<Integer, UUID> slotIdByTeachingSeq,
            int maxSeconds
    ) {
        long startNs = System.nanoTime();
        ensureNatives();

        int totalAffectedPeriods = groups.stream().mapToInt(AffectedLessonGroup::durationPeriods).sum();
        Map<UUID, CandidateTeacherState> teacherById = new HashMap<>();
        for (CandidateTeacherState t : candidates) teacherById.put(t.teacherId(), t);

        if (groups.isEmpty()) {
            return new SubstitutionSolveResult(List.of(), 0, 0, 0, 0L, "OPTIMAL_EMPTY", true, List.of());
        }

        // Precompute ranked eligible candidate scores per affected group
        Map<UUID, List<CandidateScore>> rankedByGroup = new HashMap<>();
        for (AffectedLessonGroup g : groups) {
            if (g.locked()) {
                if (g.lockedSubstituteTeacherId() != null && teacherById.containsKey(g.lockedSubstituteTeacherId())) {
                    CandidateTeacherState lt = teacherById.get(g.lockedSubstituteTeacherId());
                    rankedByGroup.put(g.blockGroupId(), List.of(
                            SubstitutionPolicyEvaluator.scoreCandidate(g, lt, policy, slotIdByTeachingSeq)));
                } else {
                    rankedByGroup.put(g.blockGroupId(), List.of());
                }
                continue;
            }
            List<CandidateScore> eligible = new ArrayList<>();
            for (CandidateTeacherState t : candidates) {
                if (SubstitutionPolicyEvaluator.isHardEligible(g, t, policy, slotIdByTeachingSeq)) {
                    eligible.add(SubstitutionPolicyEvaluator.scoreCandidate(g, t, policy, slotIdByTeachingSeq));
                }
            }
            eligible.sort(Comparator.comparingInt(CandidateScore::score).reversed()
                    .thenComparing(CandidateScore::teacherCode));
            rankedByGroup.put(g.blockGroupId(), eligible);
        }

        // Build CP-SAT model
        CpModel model = new CpModel();
        Map<String, Literal> xVars = new HashMap<>();
        Map<UUID, List<Literal>> varsByGroup = new HashMap<>();
        Map<String, List<Literal>> varsByTeacherSlot = new HashMap<>();
        Map<UUID, List<WeightedLit>> varsByTeacher = new HashMap<>();
        Map<UUID, Map<Integer, List<Literal>>> varsByTeacherSeq = new HashMap<>();

        LinearExprBuilder coverageObj = LinearExpr.newBuilder();
        LinearExprBuilder qualityObj = LinearExpr.newBuilder();

        for (AffectedLessonGroup g : groups) {
            List<CandidateScore> opts = rankedByGroup.getOrDefault(g.blockGroupId(), List.of());
            List<Literal> gLits = new ArrayList<>();
            for (CandidateScore cs : opts) {
                Literal lit = model.newBoolVar("x_" + g.blockGroupId() + "_" + cs.teacherId());
                xVars.put(g.blockGroupId() + ":" + cs.teacherId(), lit);
                gLits.add(lit);

                // Fixed locked assignments are forced == 1
                if (g.locked() && cs.teacherId().equals(g.lockedSubstituteTeacherId())) {
                    model.addEquality(lit, 1);
                }
                for (UUID slotId : g.timeSlotIds()) {
                    varsByTeacherSlot.computeIfAbsent(cs.teacherId() + ":" + slotId, k -> new ArrayList<>()).add(lit);
                }
                for (Integer seq : g.teachingSequenceNos()) {
                    varsByTeacherSeq.computeIfAbsent(cs.teacherId(), k -> new HashMap<>())
                            .computeIfAbsent(seq, k -> new ArrayList<>()).add(lit);
                }
                varsByTeacher.computeIfAbsent(cs.teacherId(), k -> new ArrayList<>()).add(new WeightedLit(lit, g.durationPeriods()));
                coverageObj.addTerm(lit, g.durationPeriods());
                qualityObj.addTerm(lit, cs.score());
            }
            varsByGroup.put(g.blockGroupId(), gLits);
            if (!gLits.isEmpty()) {
                model.addAtMostOne(gLits);
            }
        }

        // No double-booking on any (teacher, slot)
        for (List<Literal> slotLits : varsByTeacherSlot.values()) {
            if (slotLits.size() > 1) {
                model.addAtMostOne(slotLits);
            }
        }

        // Aggregate daily substitution cap, weekly sub cap, max daily periods, protected free periods & max consecutive
        List<Integer> allSeqs = new ArrayList<>(slotIdByTeachingSeq.keySet());
        allSeqs.sort(Integer::compareTo);

        for (CandidateTeacherState t : candidates) {
            List<WeightedLit> tLits = varsByTeacher.get(t.teacherId());
            if (tLits == null || tLits.isEmpty()) continue;

            int capDaySub = policy.maxSubstitutionsPerDay();
            int capWeekSub = Math.max(0, policy.maxSubstitutionsPerWeek() - t.recentSubCountWeek());
            int capDailyTotal = t.maxDailyPeriods() > 0 ? Math.max(0, t.maxDailyPeriods() - t.regularDailyPeriods()) : Integer.MAX_VALUE;
            int capFree = (policy.respectProtectedFreePeriods() && t.minFreePeriodsPerDay() > 0)
                    ? Math.max(0, t.totalTeachingSlotsInDay() - t.regularDailyPeriods() - t.minFreePeriodsPerDay())
                    : Integer.MAX_VALUE;
            int effectiveMaxAdded = Math.min(Math.min(capDaySub, capWeekSub), Math.min(capDailyTotal, capFree));

            LinearExprBuilder sumAdded = LinearExpr.newBuilder();
            for (WeightedLit wl : tLits) sumAdded.addTerm(wl.lit(), wl.weight());
            model.addLessOrEqual(sumAdded, effectiveMaxAdded);

            // Sliding-window consecutive teaching constraint across all teaching slots of the day
            if (t.maxConsecutivePeriods() > 0 && allSeqs.size() > t.maxConsecutivePeriods()) {
                int window = t.maxConsecutivePeriods() + 1;
                Set<Integer> baseBusy = SubstitutionPolicyEvaluator.busySeqsFor(t, slotIdByTeachingSeq);
                Map<Integer, List<Literal>> tSeqMap = varsByTeacherSeq.getOrDefault(t.teacherId(), Map.of());
                for (int i = 0; i <= allSeqs.size() - window; i++) {
                    // Verify window sequences are truly contiguous teaching slots
                    boolean contiguous = true;
                    for (int k = 1; k < window; k++) {
                        if (allSeqs.get(i + k) != allSeqs.get(i + k - 1) + 1) {
                            contiguous = false;
                            break;
                        }
                    }
                    if (!contiguous) continue;
                    int fixedCount = 0;
                    LinearExprBuilder winExpr = LinearExpr.newBuilder();
                    boolean hasVar = false;
                    for (int k = 0; k < window; k++) {
                        int seq = allSeqs.get(i + k);
                        if (baseBusy.contains(seq)) {
                            fixedCount++;
                        } else {
                            List<Literal> sl = tSeqMap.get(seq);
                            if (sl != null) {
                                for (Literal l : sl) {
                                    winExpr.add(l);
                                    hasVar = true;
                                }
                            }
                        }
                    }
                    if (hasVar) {
                        model.addLessOrEqual(winExpr, Math.max(0, t.maxConsecutivePeriods() - fixedCount));
                    }
                }
            }
        }

        // Stage 1: Maximize covered periods
        model.maximize(coverageObj);
        CpSolver s1 = new CpSolver();
        double halfBudget = Math.max(1.0, Math.min(maxSeconds, 10) * 0.5);
        s1.getParameters().setMaxTimeInSeconds(halfBudget);
        s1.getParameters().setNumSearchWorkers(2);
        CpSolverStatus st1 = s1.solve(model);

        if (st1 != CpSolverStatus.OPTIMAL && st1 != CpSolverStatus.FEASIBLE) {
            List<SolvedGroupAssignment> none = groups.stream()
                    .map(g -> new SolvedGroupAssignment(g.blockGroupId(), null, EligibilityMode.GENERAL_SUPERVISION,
                            0, "No eligible substitute satisfies mandatory school constraints.", List.of()))
                    .toList();
            long ms = (System.nanoTime() - startNs) / 1_000_000L;
            return new SubstitutionSolveResult(none, totalAffectedPeriods, 0, totalAffectedPeriods, ms, st1.name(), true, List.of());
        }

        long optimalCovered = Math.round(s1.objectiveValue());

        // Stage 2: Lock covered periods == stage1 optimal, maximize quality & fairness
        model.addEquality(coverageObj, optimalCovered);
        model.maximize(qualityObj);
        CpSolver s2 = new CpSolver();
        s2.getParameters().setMaxTimeInSeconds(halfBudget);
        s2.getParameters().setNumSearchWorkers(2);
        CpSolverStatus st2 = s2.solve(model);

        CpSolver chosenSolver = (st2 == CpSolverStatus.OPTIMAL || st2 == CpSolverStatus.FEASIBLE) ? s2 : s1;
        String finalStatus = (st2 == CpSolverStatus.OPTIMAL || st2 == CpSolverStatus.FEASIBLE) ? st2.name() : st1.name();

        List<SolvedGroupAssignment> results = new ArrayList<>();
        int covered = 0;
        for (AffectedLessonGroup g : groups) {
            List<CandidateScore> opts = rankedByGroup.getOrDefault(g.blockGroupId(), List.of());
            CandidateScore picked = null;
            for (CandidateScore cs : opts) {
                Literal lit = xVars.get(g.blockGroupId() + ":" + cs.teacherId());
                if (lit != null && chosenSolver.booleanValue(lit)) {
                    picked = cs;
                    break;
                }
            }
            if (picked != null) {
                covered += g.durationPeriods();
                String exp = g.locked() ? "Locked manual assignment preserved" : picked.explanation();
                results.add(new SolvedGroupAssignment(
                        g.blockGroupId(),
                        picked.teacherId(),
                        picked.eligibilityTier(),
                        picked.score(),
                        exp,
                        opts.size() > 5 ? opts.subList(0, 5) : opts
                ));
            } else {
                results.add(new SolvedGroupAssignment(
                        g.blockGroupId(),
                        null,
                        null,
                        0,
                        opts.isEmpty()
                                ? "No eligible free substitute satisfies school policy."
                                : "All eligible substitutes were needed for higher-coverage periods.",
                        opts.size() > 5 ? opts.subList(0, 5) : opts
                ));
            }
        }

        List<String> validationErrors = SubstitutionPolicyEvaluator.validatePlan(
                groups, teacherById, results, policy, slotIdByTeachingSeq);
        long ms = (System.nanoTime() - startNs) / 1_000_000L;
        return new SubstitutionSolveResult(
                results,
                totalAffectedPeriods,
                covered,
                totalAffectedPeriods - covered,
                ms,
                finalStatus,
                validationErrors.isEmpty(),
                validationErrors
        );
    }

    private record WeightedLit(Literal lit, int weight) {
    }
}
