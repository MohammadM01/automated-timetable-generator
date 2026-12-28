package io.github.mohammadm01.ismtimetables.scheduler.infrastructure.ortools;

import com.google.ortools.sat.BoolVar;
import com.google.ortools.sat.CpModel;
import com.google.ortools.sat.IntVar;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CandidateDomain;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CandidatePlacement;
import java.util.List;

/**
 * Sparse registry mapping each legal {@link CandidatePlacement} index to exactly one
 * CP-SAT Boolean decision variable {@code x[candIdx]}.
 * <p>
 * Double-period blocks share a SINGLE decision variable across both occupied slots —
 * never split into two independent half-lesson variables.
 * Locked lessons have zero unrestricted decision variables (modeled as fixed occupancy).
 */
final class DecisionVariableRegistry {

    private final BoolVar[] candidateVars;
    private final CandidateDomain domain;
    private int auxiliaryVars = 0;
    private int constraintCount = 0;

    DecisionVariableRegistry(CpModel model, CandidateDomain domain) {
        this.domain = domain;
        List<CandidatePlacement> all = domain.allCandidates();
        this.candidateVars = new BoolVar[all.size()];
        for (int i = 0; i < all.size(); i++) {
            CandidatePlacement cp = all.get(i);
            this.candidateVars[i] = model.newBoolVar(
                    "x_d" + cp.demandIndex() + "_s" + cp.startSlotIndex());
        }
    }

    BoolVar var(int candidateIdx) {
        return candidateVars[candidateIdx];
    }

    BoolVar[] allVars() {
        return candidateVars;
    }

    CandidateDomain domain() {
        return domain;
    }

    BoolVar newAuxiliaryBool(CpModel model, String name) {
        auxiliaryVars++;
        return model.newBoolVar(name);
    }

    IntVar newAuxiliaryInt(CpModel model, long lb, long ub, String name) {
        auxiliaryVars++;
        return model.newIntVar(lb, ub, name);
    }

    void recordConstraint() {
        constraintCount++;
    }

    void recordConstraints(int count) {
        constraintCount += count;
    }

    SolverModelStatistics statistics() {
        return new SolverModelStatistics(candidateVars.length, auxiliaryVars, constraintCount);
    }
}
