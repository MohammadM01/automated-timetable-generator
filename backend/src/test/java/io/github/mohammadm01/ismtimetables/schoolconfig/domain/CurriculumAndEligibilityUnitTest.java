package io.github.mohammadm01.ismtimetables.schoolconfig.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mohammadm01.ismtimetables.schoolconfig.domain.ClassCapacityCalculator.CapacityResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.EffectiveCurriculumResolver.RequirementInput;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.EffectiveCurriculumResolver.ResolvedClassCurriculum;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.EffectiveCurriculumResolver.SubjectInfo;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.LessonBlockRules.BlockBreakdown;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.LessonBlockRules.BlockSpec;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CurriculumAndEligibilityUnitTest {

    @Test
    void br005LessonBlockValidationAcceptsValidAndRejectsInvalidDecompositions() {
        assertThat(LessonBlockRules.validateAndNormalize(6, List.of(new BlockSpec(1, 6)), false))
                .isEqualTo(new BlockBreakdown(6, 6, 0));
        assertThat(LessonBlockRules.validateAndNormalize(7, List.of(new BlockSpec(1, 5), new BlockSpec(2, 1)), false))
                .isEqualTo(new BlockBreakdown(7, 5, 1));
        assertThat(LessonBlockRules.validateAndNormalize(7, List.of(new BlockSpec(1, 3), new BlockSpec(2, 2)), false))
                .isEqualTo(new BlockBreakdown(7, 3, 2));
        assertThat(LessonBlockRules.validateAndNormalize(2, List.of(new BlockSpec(2, 1)), false))
                .isEqualTo(new BlockBreakdown(2, 0, 1));
        // Zero opt-out allowed ONLY when allowZeroWeekly=true (CLASS_OVERRIDE, EC-007)
        assertThat(LessonBlockRules.validateAndNormalize(0, List.of(), true))
                .isEqualTo(new BlockBreakdown(0, 0, 0));
        assertThatThrownBy(() -> LessonBlockRules.validateAndNormalize(0, List.of(), false))
                .isInstanceOf(IllegalArgumentException.class);
        // Invalid sums, negatives, triples, duplicates, overflow
        assertThatThrownBy(() -> LessonBlockRules.validateAndNormalize(7, List.of(new BlockSpec(2, 3)), false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> LessonBlockRules.validateAndNormalize(1, List.of(new BlockSpec(2, 1)), false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> LessonBlockRules.validateAndNormalize(4, List.of(new BlockSpec(1, -2), new BlockSpec(2, 3)), false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> LessonBlockRules.validateAndNormalize(6, List.of(new BlockSpec(3, 2)), false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> LessonBlockRules.validateAndNormalize(2, List.of(new BlockSpec(1, 1), new BlockSpec(1, 1)), false))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> LessonBlockRules.validateAndNormalize(10, List.of(new BlockSpec(2, Integer.MAX_VALUE)), false))
                .isInstanceOf(IllegalArgumentException.class);
        // Color hex normalization
        assertThat(LessonBlockRules.normalizeColorHex(" #3b82f6 ")).isEqualTo("#3B82F6");
        assertThatThrownBy(() -> LessonBlockRules.normalizeColorHex("red"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void effectiveCurriculumResolverAppliesCompleteOverrideAndDetectsCapacityCases() {
        UUID stdV = UUID.randomUUID();
        UUID g1 = UUID.randomUUID();
        UUID g2 = UUID.randomUUID();
        UUID eng = UUID.randomUUID();
        UUID math = UUID.randomUUID();
        UUID sci = UUID.randomUUID();
        UUID art = UUID.randomUUID();

        Map<UUID, SubjectInfo> subjects = Map.of(
                eng, new SubjectInfo(eng, "ENG", "English", "#2563EB", SubjectCategory.CORE, true),
                math, new SubjectInfo(math, "MATH", "Mathematics", "#DC2626", SubjectCategory.CORE, true),
                sci, new SubjectInfo(sci, "SCI", "Science", "#16A34A", SubjectCategory.PRACTICAL, true),
                art, new SubjectInfo(art, "ART", "Art", "#D97706", SubjectCategory.CO_CURRICULAR, false)
        );

        List<RequirementInput> stdReqs = List.of(
                new RequirementInput(UUID.randomUUID(), RequirementScope.STANDARD, stdV, null, eng, 6, 6, 0, 2, 5, true, 0),
                new RequirementInput(UUID.randomUUID(), RequirementScope.STANDARD, stdV, null, sci, 7, 3, 2, 2, 4, true, 0)
        );
        // G2 overrides Science completely (6 = 4+1*2) and adds Math without a base standard requirement
        List<RequirementInput> overrides = List.of(
                new RequirementInput(UUID.randomUUID(), RequirementScope.CLASS_OVERRIDE, stdV, g2, sci, 6, 4, 1, 2, 3, true, 0),
                new RequirementInput(UUID.randomUUID(), RequirementScope.CLASS_OVERRIDE, stdV, g2, math, 7, 5, 1, null, null, true, 0)
        );

        CapacityResult cap50 = new CapacityResult(50, 0, 50, 3, 33, 17, List.of());
        ResolvedClassCurriculum r1 = EffectiveCurriculumResolver.resolve(g1, stdV, stdReqs, overrides, subjects, cap50);
        assertThat(r1.totalRequiredPeriods()).isEqualTo(13);
        assertThat(r1.remainingUnallocatedPeriods()).isEqualTo(37);
        assertThat(r1.requirements()).extracting(EffectiveCurriculumResolver.EffectiveRequirement::subjectName)
                .containsExactly("English", "Science");
        assertThat(r1.requirements()).allMatch(EffectiveCurriculumResolver.EffectiveRequirement::inherited);

        ResolvedClassCurriculum r2 = EffectiveCurriculumResolver.resolve(g2, stdV, stdReqs, overrides, subjects, cap50);
        assertThat(r2.totalRequiredPeriods()).isEqualTo(19);
        assertThat(r2.totalDoubleBlocks()).isEqualTo(2);
        assertThat(r2.requirements()).extracting(EffectiveCurriculumResolver.EffectiveRequirement::subjectName)
                .containsExactly("English", "Mathematics", "Science");
        assertThat(r2.requirements().get(2).source()).isEqualTo(RequirementScope.CLASS_OVERRIDE);
        assertThat(r2.requirements().get(2).singlePeriods()).isEqualTo(4);
        assertThat(r2.requirements().get(2).doubleBlocks()).isEqualTo(1);
        assertThat(r2.requirements().get(1).baseRequirementId()).isNull();

        // Case C: overload (13 required vs 10 available -> excess 3, blocking!)
        CapacityResult cap10 = new CapacityResult(10, 0, 10, 2, 5, 5, List.of());
        ResolvedClassCurriculum overload = EffectiveCurriculumResolver.resolve(g1, stdV, stdReqs, List.of(), subjects, cap10);
        assertThat(overload.excessDemandPeriods()).isEqualTo(3);
        assertThat(overload.diagnostics()).anyMatch(d -> "CURRICULUM_EXCEEDS_CAPACITY".equals(d.code()) && d.blocking());

        // Case E: double blocks exceed disjoint double block capacity (2 > 1 -> blocking!)
        CapacityResult cap1Double = new CapacityResult(20, 0, 20, 3, 2, 1, List.of());
        ResolvedClassCurriculum dblOver = EffectiveCurriculumResolver.resolve(g1, stdV, stdReqs, List.of(), subjects, cap1Double);
        assertThat(dblOver.diagnostics()).anyMatch(d -> "DOUBLE_BLOCK_CAPACITY_EXCEEDED".equals(d.code()) && d.blocking());

        // Case F: zero adjacent slots when mandatory double block required -> blocking!
        CapacityResult capNoAdj = new CapacityResult(20, 0, 20, 1, 0, 0, List.of());
        ResolvedClassCurriculum noAdj = EffectiveCurriculumResolver.resolve(g1, stdV, stdReqs, List.of(), subjects, capNoAdj);
        assertThat(noAdj.diagnostics()).anyMatch(d -> "NO_ADJACENT_SLOTS_FOR_DOUBLE_BLOCK".equals(d.code()) && d.blocking());

        // Inactive subject in curriculum flagged blocking
        List<RequirementInput> inactiveReq = List.of(
                new RequirementInput(UUID.randomUUID(), RequirementScope.STANDARD, stdV, null, art, 2, 2, 0, null, null, true, 0));
        ResolvedClassCurriculum inactiveRes = EffectiveCurriculumResolver.resolve(g1, stdV, inactiveReq, List.of(), subjects, cap50);
        assertThat(inactiveRes.diagnostics()).anyMatch(d -> "INACTIVE_SUBJECT_IN_CURRICULUM".equals(d.code()) && d.blocking());
    }
}
