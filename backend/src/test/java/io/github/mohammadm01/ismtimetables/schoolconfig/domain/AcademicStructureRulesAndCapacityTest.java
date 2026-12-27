package io.github.mohammadm01.ismtimetables.schoolconfig.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.mohammadm01.ismtimetables.schoolconfig.domain.ClassCapacityCalculator.CapacityResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.ClassCapacityCalculator.DayInput;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.ClassCapacityCalculator.SlotInput;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class AcademicStructureRulesAndCapacityTest {

    @Test
    void normalizationAndUnicodeWorkCleanly() {
        assertThat(AcademicStructureRules.normalizeDisplayText("  Grade   5  ")).isEqualTo("Grade 5");
        assertThat(AcademicStructureRules.normalizeDisplayText("  कक्षा   ५ ")).isEqualTo("कक्षा ५");
        assertThat(AcademicStructureRules.normalizeCode("  jr  kg ")).isEqualTo("JR KG");
        assertThat(AcademicStructureRules.formatClassDisplayLabel("  V ", " G1 ")).isEqualTo("V G1");
        assertThat(AcademicStructureRules.formatClassDisplayLabel("Grade 5", "Blue")).isEqualTo("Grade 5 Blue");
    }

    @Test
    void bulkNumberedGenerationAndValidationEnforceBoundsSafely() {
        assertThat(AcademicStructureRules.generateNumberedLabels("G", 1, 4))
                .containsExactly("G1", "G2", "G3", "G4");
        assertThat(AcademicStructureRules.generateNumberedLabels("Sec-", 10, 2))
                .containsExactly("Sec-10", "Sec-11");

        // Zero, negative, excessive count
        assertThatThrownBy(() -> AcademicStructureRules.generateNumberedLabels("G", 1, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AcademicStructureRules.generateNumberedLabels("G", 1, -3))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AcademicStructureRules.generateNumberedLabels("G", 1, 51))
                .isInstanceOf(IllegalArgumentException.class);
        // Unsafe prefix / template injection attempt
        assertThatThrownBy(() -> AcademicStructureRules.generateNumberedLabels("${1+1}", 1, 2))
                .isInstanceOf(IllegalArgumentException.class);
        // Integer overflow
        assertThatThrownBy(() -> AcademicStructureRules.generateNumberedLabels("G", Integer.MAX_VALUE, 2))
                .isInstanceOf(IllegalArgumentException.class);
        // Generated label > 20 chars
        assertThatThrownBy(() -> AcademicStructureRules.generateNumberedLabels("ABCDEFGHIJKLMNOP", 10000, 1))
                .isInstanceOf(IllegalArgumentException.class);

        // Explicit labels
        assertThat(AcademicStructureRules.validateExplicitLabels(List.of(" A ", "B", "  Blue ")))
                .containsExactly("A", "B", "Blue");
        assertThatThrownBy(() -> AcademicStructureRules.validateExplicitLabels(List.of("A", " a ")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AcademicStructureRules.validateExplicitLabels(List.of("A", "   ")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AcademicStructureRules.validateExplicitLabels(List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void classCapacityCasesAMatchExpected50PeriodCalendar() {
        // Mon-Thu=9, Fri=5, Sat=9, Sun=0 => 50 teaching slots
        assertThat(ClassCapacityCalculator.calculate(build50PeriodWeek(false, 0)).effectiveAvailablePeriods())
                .isEqualTo(50); // Case A

        // Case B: two individual unavailable teaching slots
        CapacityResult caseB = ClassCapacityCalculator.calculate(build50PeriodWeek(false, 2));
        assertThat(caseB.totalTeachingPeriods()).isEqualTo(50);
        assertThat(caseB.totalUnavailablePeriods()).isEqualTo(2);
        assertThat(caseB.effectiveAvailablePeriods()).isEqualTo(48);

        // Case C: Saturday unavailable (9 slots)
        CapacityResult caseC = ClassCapacityCalculator.calculate(build50PeriodWeek(true, 0));
        assertThat(caseC.totalUnavailablePeriods()).isEqualTo(9);
        assertThat(caseC.effectiveAvailablePeriods()).isEqualTo(41);

        // Case D: Saturday unavailable + Monday P1 unavailable
        CapacityResult caseD = ClassCapacityCalculator.calculate(build50PeriodWeek(true, 1));
        assertThat(caseD.totalUnavailablePeriods()).isEqualTo(10);
        assertThat(caseD.effectiveAvailablePeriods()).isEqualTo(40);

        // Case E: all teaching slots unavailable -> 0
        List<DayInput> allBlocked = build50PeriodWeek(false, 0).stream()
                .map(d -> new DayInput(d.dayOfWeek(), d.workingDay(),
                        d.slots().stream()
                                .map(s -> new SlotInput(s.sequenceNo(), s.breakGroupNo(), s.slotType(),
                                        s.slotType() == SlotType.TEACHING))
                                .toList()))
                .toList();
        CapacityResult caseE = ClassCapacityCalculator.calculate(allBlocked);
        assertThat(caseE.effectiveAvailablePeriods()).isEqualTo(0);
        assertThat(caseE.maxConsecutiveBlockLength()).isEqualTo(0);
        assertThat(caseE.totalAdjacentTeachingPairs()).isEqualTo(0);
        assertThat(caseE.totalMaxDisjointDoubleBlocks()).isEqualTo(0);
    }

    @Test
    void adjacentPairsAndDisjointDoubleBlocksRespectBreaksAndGaps() {
        // 3 contiguous slots (bg=1) -> 2 adjacent pairs, 1 disjoint double block!
        // Followed by recess (bg break) and 2 contiguous slots (bg=2) -> 1 adjacent pair, 1 disjoint double block!
        // Unsorted input order verifies calculator sorts by sequenceNo safely.
        List<SlotInput> slots = List.of(
                new SlotInput(6, 2, SlotType.TEACHING, false),
                new SlotInput(1, 1, SlotType.TEACHING, false),
                new SlotInput(4, 1, SlotType.RECESS, false),
                new SlotInput(3, 1, SlotType.TEACHING, false),
                new SlotInput(5, 2, SlotType.TEACHING, false),
                new SlotInput(2, 1, SlotType.TEACHING, false),
                // Simulated clock-time gap splits bg=2 from bg=3!
                new SlotInput(7, 3, SlotType.TEACHING, false)
        );
        CapacityResult res = ClassCapacityCalculator.calculate(List.of(new DayInput(1, true, slots)));
        assertThat(res.effectiveAvailablePeriods()).isEqualTo(6);
        assertThat(res.maxConsecutiveBlockLength()).isEqualTo(3);
        assertThat(res.totalAdjacentTeachingPairs()).isEqualTo(2 + 1); // 3 overlapping pairs
        assertThat(res.totalMaxDisjointDoubleBlocks()).isEqualTo(1 + 1); // 2 disjoint double blocks
    }

    private static List<DayInput> build50PeriodWeek(boolean blockSaturday, int blockFirstMonCount) {
        List<DayInput> days = new ArrayList<>();
        int[] counts = {9, 9, 9, 9, 5, 9, 0};
        for (int i = 0; i < 7; i++) {
            int dow = i + 1;
            int n = counts[i];
            if (n == 0) {
                days.add(new DayInput(dow, false, List.of()));
                continue;
            }
            List<SlotInput> slots = new ArrayList<>();
            int seq = 1;
            int bg = 1;
            slots.add(new SlotInput(seq++, bg, SlotType.ASSEMBLY, false));
            for (int p = 1; p <= n; p++) {
                boolean unavail = (blockSaturday && dow == 6) || (dow == 1 && p <= blockFirstMonCount);
                slots.add(new SlotInput(seq++, bg, SlotType.TEACHING, unavail));
                if (p == 3 && n > 3) {
                    slots.add(new SlotInput(seq++, bg, SlotType.RECESS, false));
                    bg++;
                }
            }
            days.add(new DayInput(dow, true, slots));
        }
        return days;
    }
}
