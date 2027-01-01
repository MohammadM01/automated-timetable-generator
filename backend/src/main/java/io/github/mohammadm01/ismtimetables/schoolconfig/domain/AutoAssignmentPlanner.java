package io.github.mohammadm01.ismtimetables.schoolconfig.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Pure, deterministic, OR-Tools-free global assignment planner for Auto Assign Teachers.
 * <p>
 * Uses Minimum Remaining Values (MRV: unassigned pairs with fewest feasible teachers first,
 * breaking ties by largest weekly demand) plus bounded backtracking search with balanced-load
 * ordering so early choices never steal a bottleneck class's only eligible teacher.
 * Never invents eligibility and never modifies existing valid assignments.
 */
public final class AutoAssignmentPlanner {

    private static final int MAX_BACKTRACK_NODES = 15_000;

    private AutoAssignmentPlanner() {
    }

    public record RequirementDemand(
            UUID classSectionId,
            String classDisplayName,
            UUID standardId,
            UUID subjectId,
            String subjectCode,
            String subjectName,
            int weeklyPeriods,
            int doubleBlocks
    ) {
    }

    public record TeacherCapacity(
            UUID teacherId,
            String teacherCode,
            String displayName,
            boolean principalProfile,
            int currentAssigned,
            int effectiveUpperBound
    ) {
        public int remaining() {
            return Math.max(0, effectiveUpperBound - currentAssigned);
        }
    }

    public record AssignmentProposal(
            UUID classSectionId,
            String classDisplayName,
            UUID subjectId,
            String subjectCode,
            String subjectName,
            int requiredPeriods,
            UUID teacherId,
            String teacherCode,
            String teacherName,
            int currentWorkload,
            int proposedWorkload,
            int remainingCapacity
    ) {
    }

    public record UnresolvedDemand(
            UUID classSectionId,
            String classDisplayName,
            UUID subjectId,
            String subjectCode,
            String subjectName,
            int requiredPeriods,
            String reason
    ) {
    }

    public record TeacherLoadProjection(
            UUID teacherId,
            String teacherCode,
            String displayName,
            boolean principalProfile,
            int currentWorkload,
            int proposedWorkload,
            int effectiveUpperBound,
            int remainingCapacity
    ) {
    }

    public record PlanResult(
            List<AssignmentProposal> proposals,
            List<UnresolvedDemand> unresolved,
            List<TeacherLoadProjection> teacherLoads,
            int assignedCount,
            int assignedPeriods,
            int unresolvedCount,
            int unresolvedPeriods
    ) {
    }

    /**
     * Plans feasible assignments for {@code demands} given {@code feasibleTeachersByDemandIndex}.
     * Respects cumulative teacher capacities strictly without exceeding {@code effectiveUpperBound}.
     */
    public static PlanResult plan(
            List<RequirementDemand> demands,
            List<TeacherCapacity> teachers,
            Map<Integer, List<UUID>> feasibleTeachersByDemandIndex
    ) {
        Map<UUID, TeacherCapacity> teacherById = new HashMap<>();
        Map<UUID, Integer> rem = new HashMap<>();
        for (TeacherCapacity t : teachers) {
            teacherById.put(t.teacherId(), t);
            rem.put(t.teacherId(), t.remaining());
        }

        // Partition immediately unresolvable demands (0 feasible teachers before search)
        List<Integer> solvableIndices = new ArrayList<>();
        List<UnresolvedDemand> unresolved = new ArrayList<>();
        for (int i = 0; i < demands.size(); i++) {
            RequirementDemand d = demands.get(i);
            List<UUID> cands = feasibleTeachersByDemandIndex.getOrDefault(i, List.of());
            if (cands.isEmpty()) {
                unresolved.add(new UnresolvedDemand(
                        d.classSectionId(), d.classDisplayName(),
                        d.subjectId(), d.subjectCode(), d.subjectName(),
                        d.weeklyPeriods(),
                        "No eligible teacher has available workload capacity or matching time slots."
                ));
            } else {
                solvableIndices.add(i);
            }
        }

        // Phase 1: Deterministic MRV + bounded backtracking to maximize covered count (avoiding greedy traps!)
        Map<Integer, UUID> bestAssignment = new HashMap<>();
        SearchState state = new SearchState(MAX_BACKTRACK_NODES);
        search(solvableIndices, demands, feasibleTeachersByDemandIndex, rem, new HashMap<>(), bestAssignment, state);

        // Phase 2: If bounded backtracking left any solvable demand unassigned, try greedy pass on remaining capacities
        Map<UUID, Integer> finalRem = new HashMap<>(rem);
        for (var e : bestAssignment.entrySet()) {
            RequirementDemand d = demands.get(e.getKey());
            finalRem.computeIfPresent(e.getValue(), (k, v) -> v - d.weeklyPeriods());
        }
        for (int idx : solvableIndices) {
            if (bestAssignment.containsKey(idx)) continue;
            RequirementDemand d = demands.get(idx);
            UUID chosen = feasibleTeachersByDemandIndex.getOrDefault(idx, List.of()).stream()
                    .filter(tid -> finalRem.getOrDefault(tid, 0) >= d.weeklyPeriods())
                    .max(Comparator.comparingInt(tid -> finalRem.getOrDefault(tid, 0)))
                    .orElse(null);
            if (chosen != null) {
                bestAssignment.put(idx, chosen);
                finalRem.put(chosen, finalRem.get(chosen) - d.weeklyPeriods());
            } else {
                unresolved.add(new UnresolvedDemand(
                        d.classSectionId(), d.classDisplayName(),
                        d.subjectId(), d.subjectCode(), d.subjectName(),
                        d.weeklyPeriods(),
                        "All eligible teachers would exceed their weekly workload limit after other assignments."
                ));
            }
        }

        // Build proposals with accurate cumulative before/after workloads
        Map<UUID, Integer> runningAdded = new HashMap<>();
        List<AssignmentProposal> proposals = new ArrayList<>();
        List<Integer> assignedOrder = bestAssignment.keySet().stream()
                .sorted(Comparator.comparing((Integer idx) -> demands.get(idx).classDisplayName(), String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(idx -> demands.get(idx).subjectName(), String.CASE_INSENSITIVE_ORDER))
                .toList();

        int assignedPeriods = 0;
        for (int idx : assignedOrder) {
            RequirementDemand d = demands.get(idx);
            UUID tid = bestAssignment.get(idx);
            TeacherCapacity t = teacherById.get(tid);
            int before = t.currentAssigned() + runningAdded.getOrDefault(tid, 0);
            int after = before + d.weeklyPeriods();
            runningAdded.put(tid, runningAdded.getOrDefault(tid, 0) + d.weeklyPeriods());
            assignedPeriods += d.weeklyPeriods();
            proposals.add(new AssignmentProposal(
                    d.classSectionId(), d.classDisplayName(),
                    d.subjectId(), d.subjectCode(), d.subjectName(),
                    d.weeklyPeriods(),
                    tid, t.teacherCode(), t.displayName(),
                    before, after, Math.max(0, t.effectiveUpperBound() - after)
            ));
        }

        List<TeacherLoadProjection> loads = teachers.stream()
                .sorted(Comparator.comparing(TeacherCapacity::displayName, String.CASE_INSENSITIVE_ORDER))
                .map(t -> {
                    int proposed = t.currentAssigned() + runningAdded.getOrDefault(t.teacherId(), 0);
                    return new TeacherLoadProjection(
                            t.teacherId(), t.teacherCode(), t.displayName(), t.principalProfile(),
                            t.currentAssigned(), proposed, t.effectiveUpperBound(),
                            Math.max(0, t.effectiveUpperBound() - proposed)
                    );
                })
                .toList();

        int unresolvedPeriods = unresolved.stream().mapToInt(UnresolvedDemand::requiredPeriods).sum();
        return new PlanResult(proposals, unresolved, loads, proposals.size(), assignedPeriods, unresolved.size(), unresolvedPeriods);
    }

    private static final class SearchState {
        int remainingNodes;
        boolean foundComplete;

        SearchState(int limit) {
            this.remainingNodes = limit;
        }
    }

    private static void search(
            List<Integer> unassigned,
            List<RequirementDemand> demands,
            Map<Integer, List<UUID>> candsByIdx,
            Map<UUID, Integer> rem,
            Map<Integer, UUID> current,
            Map<Integer, UUID> best,
            SearchState state
    ) {
        if (current.size() > best.size()) {
            best.clear();
            best.putAll(current);
        }
        if (unassigned.isEmpty()) {
            state.foundComplete = true;
            return;
        }
        if (state.foundComplete || state.remainingNodes <= 0) {
            return;
        }
        state.remainingNodes--;

        // MRV: pick unassigned requirement with fewest currently fitting teachers; tie-break by largest weeklyPeriods
        int chosenPos = -1;
        int chosenIdx = -1;
        List<UUID> bestFitting = null;
        int minFit = Integer.MAX_VALUE;
        int maxDemand = -1;

        for (int pos = 0; pos < unassigned.size(); pos++) {
            int idx = unassigned.get(pos);
            RequirementDemand d = demands.get(idx);
            List<UUID> fitting = new ArrayList<>();
            for (UUID tid : candsByIdx.getOrDefault(idx, List.of())) {
                if (rem.getOrDefault(tid, 0) >= d.weeklyPeriods()) {
                    fitting.add(tid);
                }
            }
            if (fitting.isEmpty()) {
                // Dead-end on this branch — prune immediately!
                return;
            }
            if (fitting.size() < minFit || (fitting.size() == minFit && d.weeklyPeriods() > maxDemand)) {
                minFit = fitting.size();
                maxDemand = d.weeklyPeriods();
                chosenPos = pos;
                chosenIdx = idx;
                bestFitting = fitting;
            }
        }

        RequirementDemand d = demands.get(chosenIdx);
        // Balanced-load heuristic: prefer eligible teacher with MOST remaining capacity
        bestFitting.sort(Comparator.<UUID>comparingInt(tid -> rem.getOrDefault(tid, 0)).reversed()
                .thenComparing(UUID::toString));

        List<Integer> nextRemaining = new ArrayList<>(unassigned.size() - 1);
        for (int i = 0; i < unassigned.size(); i++) {
            if (i != chosenPos) nextRemaining.add(unassigned.get(i));
        }

        // Branch on top few candidates to stay fast and avoid combinatorial blowup
        int branchLimit = Math.min(bestFitting.size(), minFit <= 2 ? bestFitting.size() : 3);
        for (int b = 0; b < branchLimit; b++) {
            UUID tid = bestFitting.get(b);
            rem.put(tid, rem.get(tid) - d.weeklyPeriods());
            current.put(chosenIdx, tid);

            search(nextRemaining, demands, candsByIdx, rem, current, best, state);

            current.remove(chosenIdx);
            rem.put(tid, rem.get(tid) + d.weeklyPeriods());
            if (state.foundComplete || state.remainingNodes <= 0) {
                return;
            }
        }
    }
}
