package io.github.mohammadm01.ismtimetables.substitution;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.AffectedLessonGroup;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.CandidateTeacherState;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.EligibilityMode;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.SolvedGroupAssignment;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.SubstitutionPolicy;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.SubstitutionSolveResult;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionPolicyEvaluator;
import io.github.mohammadm01.ismtimetables.substitution.infrastructure.ortools.CpSatSubstitutionSolver;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SubstitutionUnitTest {

    private final CpSatSubstitutionSolver solver = new CpSatSubstitutionSolver();

    @Test
    void globalOptimizationCoversMoreLessonsThanGreedyAllocation() {
        // Slot P1 has two affected lessons: Lesson A (Math) and Lesson B (Science).
        // Teacher S1 (familiar w/ A's class -> higher greedy score for A) can cover Math OR Science.
        // Teacher S2 can ONLY cover Math.
        // Greedy assigns S1 to A (higher score), leaving B uncovered (1/2).
        // Global CP-SAT assigns S2 -> A and S1 -> B (2/2!).
        UUID s1 = UUID.randomUUID();
        UUID s2 = UUID.randomUUID();
        UUID absT1 = UUID.randomUUID();
        UUID absT2 = UUID.randomUUID();
        UUID math = UUID.randomUUID();
        UUID sci = UUID.randomUUID();
        UUID std = UUID.randomUUID();
        UUID clsA = UUID.randomUUID();
        UUID clsB = UUID.randomUUID();
        UUID slot1 = UUID.randomUUID();
        UUID grpA = UUID.randomUUID();
        UUID grpB = UUID.randomUUID();

        SubstitutionPolicy policy = new SubstitutionPolicy(
                null, UUID.randomUUID(), UUID.randomUUID(),
                EligibilityMode.SAME_SUBJECT, false, true, 2, 6,
                40, 30, 25, 15, 15, 10, 0L
        );

        AffectedLessonGroup a = new AffectedLessonGroup(grpA, clsA, "V G1", std, math, "MATH", "Math",
                absT1, "A1", "Absent 1", List.of(slot1), List.of(1), List.of("P1"), 1, false, null);
        AffectedLessonGroup b = new AffectedLessonGroup(grpB, clsB, "V G2", std, sci, "SCI", "Science",
                absT2, "A2", "Absent 2", List.of(slot1), List.of(1), List.of("P1"), 1, false, null);

        CandidateTeacherState t1 = new CandidateTeacherState(s1, "S1", "Flex Sub", true, true, false,
                6, 4, 0, 1, 0, 0, Set.of(), Set.of(), Set.of(), Set.of(),
                Set.of(math, sci), Map.of(math, Set.of(std), sci, Set.of(std)), Set.of(clsA), 8);
        CandidateTeacherState t2 = new CandidateTeacherState(s2, "S2", "Math Only", true, true, false,
                6, 4, 0, 1, 0, 0, Set.of(), Set.of(), Set.of(), Set.of(),
                Set.of(math), Map.of(math, Set.of(std)), Set.of(), 8);

        SubstitutionSolveResult res = solver.solve(List.of(a, b), List.of(t1, t2), policy, Map.of(1, slot1), 5);
        assertThat(res.independentlyValid()).isTrue();
        assertThat(res.coveredPeriods()).isEqualTo(2);
        assertThat(res.uncoveredPeriods()).isZero();
        Map<UUID, UUID> map = new java.util.HashMap<>();
        for (SolvedGroupAssignment x : res.assignments()) map.put(x.blockGroupId(), x.substituteTeacherId());
        assertThat(map.get(grpA)).isEqualTo(s2);
        assertThat(map.get(grpB)).isEqualTo(s1);
    }

    @Test
    void enforcesPrincipalRestrictionsDoublePeriodsAbsentSubsAndWorkloadLimits() {
        UUID std = UUID.randomUUID();
        UUID lab = UUID.randomUUID();
        UUID slot1 = UUID.randomUUID();
        UUID slot2 = UUID.randomUUID();
        UUID absT = UUID.randomUUID();
        UUID prinId = UUID.randomUUID();
        UUID absSubId = UUID.randomUUID();
        UUID overloadedId = UUID.randomUUID();
        UUID validId = UUID.randomUUID();
        UUID grp = UUID.randomUUID();

        SubstitutionPolicy strict = new SubstitutionPolicy(
                null, UUID.randomUUID(), UUID.randomUUID(),
                EligibilityMode.SAME_SUBJECT, false, true, 2, 6,
                40, 20, 25, 15, 15, 10, 0L
        );
        AffectedLessonGroup dbl = new AffectedLessonGroup(grp, UUID.randomUUID(), "IX G1", std, lab, "LAB", "Lab",
                absT, "A1", "Absent", List.of(slot1, slot2), List.of(1, 2), List.of("P1", "P2"), 2, false, null);

        CandidateTeacherState prin = new CandidateTeacherState(prinId, "PRINCIPAL", "Principal", true, true, true,
                2, 2, 0, 0, 0, 0, Set.of(), Set.of(), Set.of(), Set.of(),
                Set.of(lab), Map.of(lab, Set.of(std)), Set.of(), 8);
        CandidateTeacherState absSub = new CandidateTeacherState(absSubId, "ABS", "Absent Sub", true, true, false,
                6, 4, 0, 0, 0, 0, Set.of(), Set.of(), Set.of(slot2), Set.of(),
                Set.of(lab), Map.of(lab, Set.of(std)), Set.of(), 8);
        CandidateTeacherState overloaded = new CandidateTeacherState(overloadedId, "OVR", "Overloaded", true, true, false,
                5, 4, 0, 4, 0, 0, Set.of(), Set.of(), Set.of(), Set.of(),
                Set.of(lab), Map.of(lab, Set.of(std)), Set.of(), 8);
        CandidateTeacherState valid = new CandidateTeacherState(validId, "OK", "Valid Sub", true, true, false,
                6, 4, 0, 2, 0, 0, Set.of(), Set.of(), Set.of(), Set.of(),
                Set.of(lab), Map.of(lab, Set.of(std)), Set.of(), 8);

        Map<Integer, UUID> slotMap = Map.of(1, slot1, 2, slot2);
        assertThat(SubstitutionPolicyEvaluator.isHardEligible(dbl, prin, strict, slotMap)).isFalse();
        assertThat(SubstitutionPolicyEvaluator.isHardEligible(dbl, absSub, strict, slotMap)).isFalse();
        assertThat(SubstitutionPolicyEvaluator.isHardEligible(dbl, overloaded, strict, slotMap)).isFalse();
        assertThat(SubstitutionPolicyEvaluator.isHardEligible(dbl, valid, strict, slotMap)).isTrue();

        // Only valid teacher covers the cohesive 2-period block
        SubstitutionSolveResult res = solver.solve(List.of(dbl), List.of(prin, absSub, overloaded, valid), strict, slotMap, 5);
        assertThat(res.independentlyValid()).isTrue();
        assertThat(res.coveredPeriods()).isEqualTo(2);
        assertThat(res.assignments().get(0).substituteTeacherId()).isEqualTo(validId);

        // With nobody valid -> honestly reports 0 covered / 2 uncovered
        SubstitutionSolveResult none = solver.solve(List.of(dbl), List.of(prin, absSub, overloaded), strict, slotMap, 5);
        assertThat(none.independentlyValid()).isTrue();
        assertThat(none.coveredPeriods()).isZero();
        assertThat(none.uncoveredPeriods()).isEqualTo(2);
    }
}
