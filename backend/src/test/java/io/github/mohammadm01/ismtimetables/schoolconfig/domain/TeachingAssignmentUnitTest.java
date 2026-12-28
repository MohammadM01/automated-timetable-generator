package io.github.mohammadm01.ismtimetables.schoolconfig.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AssignmentFeasibilityCalculator.DayMaskInput;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AssignmentFeasibilityCalculator.FeasibilityDiagnostic;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AssignmentFeasibilityCalculator.IntersectionResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AssignmentFeasibilityCalculator.SlotMaskInput;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.EffectiveCurriculumResolver.EffectiveRequirement;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.EffectiveCurriculumResolver.ResolvedClassCurriculum;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeacherCapacityCalculator.PolicyInput;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeachingCoverageResolver.AssignmentInput;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeachingCoverageResolver.ClassInput;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeachingCoverageResolver.EligibilityInput;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeachingCoverageResolver.SchoolCoverageResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeachingCoverageResolver.TeacherInput;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeachingCoverageResolver.TeacherWorkloadReconciliation;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TeachingAssignmentUnitTest {

    @Test
    void intersectionDetectsZeroCommonSlotsAndRespectsBreakAndConsecutiveLimits() {
        // Teacher available Mon (1) & Tue (2); Class available Wed (3) & Thu (4) => 0 common slots!
        List<DayMaskInput> disjoint = List.of(
                day(1, AvailabilityState.AVAILABLE, true),
                day(2, AvailabilityState.AVAILABLE, true),
                day(3, AvailabilityState.UNAVAILABLE, false),
                day(4, AvailabilityState.UNAVAILABLE, false)
        );
        PolicyInput policy = new PolicyInput(true, 6, 33, null, null, 0, null, null);
        IntersectionResult zero = AssignmentFeasibilityCalculator.computeIntersection(disjoint, policy, true);
        assertThat(zero.commonAvailableSlots()).isZero();
        assertThat(zero.commonMaxDisjointDoubleBlocks()).isZero();
        assertThat(AssignmentFeasibilityCalculator.checkRequirement(zero, 4, 0, null))
                .extracting(FeasibilityDiagnostic::code)
                .containsExactly("NO_COMMON_SLOTS");

        // Single day: P1, P2, RECESS, P3, P4, P5 (class blocks P4) => common runs [P1,P2] & [P3], [P5]
        // Adjacent pairs = 1 (P1-P2), disjoint double blocks = 1 (P1-P2)!
        DayMaskInput breakDay = new DayMaskInput(1, true, List.of(
                new SlotMaskInput(1, 0, SlotType.TEACHING, AvailabilityState.AVAILABLE, false),
                new SlotMaskInput(2, 0, SlotType.TEACHING, AvailabilityState.AVAILABLE, false),
                new SlotMaskInput(3, 1, SlotType.RECESS, AvailabilityState.AVAILABLE, false),
                new SlotMaskInput(4, 2, SlotType.TEACHING, AvailabilityState.AVAILABLE, false),
                new SlotMaskInput(5, 2, SlotType.TEACHING, AvailabilityState.AVAILABLE, true),
                new SlotMaskInput(6, 2, SlotType.TEACHING, AvailabilityState.AVAILABLE, false)
        ));
        IntersectionResult br = AssignmentFeasibilityCalculator.computeIntersection(List.of(breakDay), policy, true);
        assertThat(br.commonAvailableSlots()).isEqualTo(4);
        assertThat(br.commonAdjacentPairs()).isEqualTo(1);
        assertThat(br.commonMaxDisjointDoubleBlocks()).isEqualTo(1);

        // Requesting 2 double blocks fails INSUFFICIENT_COMMON_DOUBLE_BLOCKS
        assertThat(AssignmentFeasibilityCalculator.checkRequirement(br, 4, 2, null))
                .extracting(FeasibilityDiagnostic::code)
                .containsExactly("INSUFFICIENT_COMMON_DOUBLE_BLOCKS");

        // maxConsecutive = 1 blocks any mandatory double block
        assertThat(AssignmentFeasibilityCalculator.checkRequirement(br, 2, 1, 1))
                .extracting(FeasibilityDiagnostic::code)
                .containsExactly("DOUBLE_BLOCK_EXCEEDS_MAX_CONSECUTIVE");
    }

    @Test
    void intersectionHonorsDailyFreePeriodAndDisabledPrincipal() {
        DayMaskInput fullDay = new DayMaskInput(1, true, List.of(
                new SlotMaskInput(1, 0, SlotType.TEACHING, AvailabilityState.AVAILABLE, false),
                new SlotMaskInput(2, 0, SlotType.TEACHING, AvailabilityState.AVAILABLE, false),
                new SlotMaskInput(3, 0, SlotType.TEACHING, AvailabilityState.AVAILABLE, false),
                new SlotMaskInput(4, 0, SlotType.TEACHING, AvailabilityState.AVAILABLE, false)
        ));
        // maxDaily=4, minFreePerDay=1 => maxAssignableInCommonSlots = 3 (even though common=4)
        PolicyInput freeLimited = new PolicyInput(true, 4, 20, null, null, 1, null, null);
        IntersectionResult r = AssignmentFeasibilityCalculator.computeIntersection(List.of(fullDay), freeLimited, true);
        assertThat(r.commonAvailableSlots()).isEqualTo(4);
        assertThat(r.maxAssignableInCommonSlots()).isEqualTo(3);
        assertThat(AssignmentFeasibilityCalculator.checkRequirement(r, 4, 0, null))
                .extracting(FeasibilityDiagnostic::code)
                .containsExactly("COMMON_CAPACITY_EXCEEDED");

        PolicyInput disabled = new PolicyInput(false, 0, 0, null, null, null, null, null);
        assertThat(AssignmentFeasibilityCalculator.computeIntersection(List.of(fullDay), disabled, true)
                .commonAvailableSlots()).isZero();
    }

    @Test
    void coverageReconcilesWorkloadExamplesZeroOptOutsAndInvalidAssignments() {
        UUID year = UUID.randomUUID();
        UUID stdV = UUID.randomUUID();
        UUID c1 = UUID.randomUUID();
        UUID eng = UUID.randomUUID();
        UUID sci = UUID.randomUUID();
        UUID opt = UUID.randomUUID();
        UUID orphanSubj = UUID.randomUUID();

        UUID tA = UUID.randomUUID(); // Example A: max=33, eff=33, assigned=28 -> rem=5
        UUID tC = UUID.randomUUID(); // Example C: exact=25, assigned=20 -> remToExact=5, exactUnmet=true
        UUID tD = UUID.randomUUID(); // Example D: pref=25, max=33, assigned=27 -> soft warning, NOT overloaded
        UUID tBad = UUID.randomUUID(); // Inactive teacher -> invalid assignment NOT counted in valid coverage!

        ClassInput cls1 = new ClassInput(c1, "V G1", stdV, "V", true);
        ResolvedClassCurriculum curr = new ResolvedClassCurriculum(
                c1, stdV,
                List.of(
                        eff(stdV, c1, eng, "ENG", "English", 20, 0),
                        eff(stdV, c1, sci, "SCI", "Science", 27, 0),
                        eff(stdV, c1, opt, "OPT", "Opt Out", 0, 0)
                ),
                47, 47, 0, 50, 3, 0, 0, 0, List.of()
        );

        List<TeacherInput> teachers = List.of(
                new TeacherInput(tA, "Teacher A", "A", false, true, true, true, 33, 6, null, null, null, 33),
                new TeacherInput(tC, "Teacher C", "C", false, true, true, true, 33, 6, 25, null, null, 33),
                new TeacherInput(tD, "Teacher D", "D", false, true, true, true, 33, 6, null, 25, null, 33),
                new TeacherInput(tBad, "Inactive T", "I", false, false, true, true, 33, 6, null, null, null, 33)
        );
        List<EligibilityInput> eligs = List.of(
                new EligibilityInput(tC, eng, null, null),
                new EligibilityInput(tD, sci, null, null),
                new EligibilityInput(tBad, eng, null, null)
        );
        List<AssignmentInput> assigns = List.of(
                new AssignmentInput(UUID.randomUUID(), c1, eng, tC, 0),   // 20 valid (below exact 25)
                new AssignmentInput(UUID.randomUUID(), c1, sci, tD, 0),   // 27 valid (above pref 25, NOT overloaded)
                new AssignmentInput(UUID.randomUUID(), c1, orphanSubj, tA, 0) // orphan missing req -> INVALID
        );

        SchoolCoverageResult cov = TeachingCoverageResolver.reconcile(
                year, List.of(cls1), Map.of(c1, curr), teachers, eligs, assigns,
                (tid, cid) -> new IntersectionResult(40, 20, 10, 40, List.of())
        );

        // Zero-period opt-out excluded from required coverage (20 + 27 = 47)
        assertThat(cov.totalRequiredPeriods()).isEqualTo(47);
        assertThat(cov.totalValidAssignedPeriods()).isEqualTo(47);
        assertThat(cov.totalUnassignedPeriods()).isZero();
        assertThat(cov.invalidAssignmentCount()).isEqualTo(1);
        assertThat(cov.classSummaries().get(0).coverageStatus()).isEqualTo("INVALID");
        assertThat(cov.teachersBelowExactTargetCount()).isEqualTo(1);
        assertThat(cov.overloadedTeacherCount()).isZero();

        TeacherWorkloadReconciliation recC = cov.teacherReconciliations().stream()
                .filter(t -> t.teacherId().equals(tC)).findFirst().orElseThrow();
        assertThat(recC.assignedWeeklyPeriods()).isEqualTo(20);
        assertThat(recC.remainingToExactTarget()).isEqualTo(5);
        assertThat(recC.exactTargetUnmet()).isTrue();
        assertThat(recC.overloaded()).isFalse();

        TeacherWorkloadReconciliation recD = cov.teacherReconciliations().stream()
                .filter(t -> t.teacherId().equals(tD)).findFirst().orElseThrow();
        assertThat(recD.assignedWeeklyPeriods()).isEqualTo(27);
        assertThat(recD.overloaded()).isFalse();
        assertThat(recD.diagnostics()).containsExactly("ABOVE_PREFERRED_TARGET");
    }

    private static DayMaskInput day(int dow, AvailabilityState tState, boolean classUnavail) {
        return new DayMaskInput(dow, true, List.of(
                new SlotMaskInput(1, 0, SlotType.TEACHING, tState, classUnavail),
                new SlotMaskInput(2, 0, SlotType.TEACHING, tState, classUnavail)
        ));
    }

    private static EffectiveRequirement eff(
            UUID stdId, UUID clsId, UUID subjId, String code, String name, int weekly, int doubles
    ) {
        return new EffectiveRequirement(
                UUID.randomUUID(), RequirementScope.STANDARD, true, UUID.randomUUID(),
                stdId, clsId, subjId, code, name, "#000000", SubjectCategory.CORE,
                weekly, weekly - (2 * doubles), doubles, null, null, 0
        );
    }
}
