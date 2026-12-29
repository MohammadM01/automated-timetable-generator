package io.github.mohammadm01.ismtimetables;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mohammadm01.ismtimetables.reporting.domain.ReportSanitizers;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CancellationToken;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ExecutionMode;
import io.github.mohammadm01.ismtimetables.scheduler.domain.IndependentPenaltyEvaluator;
import io.github.mohammadm01.ismtimetables.scheduler.domain.IndependentScheduleValidator;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingOptions;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.AssignmentSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.ClassSectionSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.SoftRuleWeights;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TeacherSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TimeSlotSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingResult;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingStatus;
import io.github.mohammadm01.ismtimetables.scheduler.infrastructure.ortools.CpSatSchedulingEngine;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Phase F8 deterministic verification:
 * 1) Natural academic standard & numeric sorting (Roman, numeric, custom, T1..T43).
 * 2) 25 randomized Stage 2 objective parity checks (non-optimal FEASIBLE + OPTIMAL, w=2, all 8 soft rules).
 * 3) Scale benchmarks: Small (10T/5C) & Large (80T/40C) with exact independent validation.
 * 4) Principal teaching disabled verification.
 */
class PhaseF8ScaleAndParityTest {

    @Test
    void naturalAcademicSortingHandlesRomanNumericCustomAndTeachers() {
        List<String> stds = new ArrayList<>(List.of("X", "IX", "VII", "V", "VIII", "VI"));
        stds.sort((a, b) -> Integer.compare(ReportSanitizers.standardSortRank(a), ReportSanitizers.standardSortRank(b)));
        assertThat(stds).containsExactly("V", "VI", "VII", "VIII", "IX", "X");

        List<String> custom = new ArrayList<>(List.of("Grade 10", "Grade 2", "Nursery", "Prep", "KG"));
        custom.sort((a, b) -> {
            int r = Integer.compare(ReportSanitizers.standardSortRank(a), ReportSanitizers.standardSortRank(b));
            return r != 0 ? r : ReportSanitizers.naturalCompare(a, b);
        });
        assertThat(custom).containsExactly("Nursery", "KG", "Grade 2", "Grade 10", "Prep");

        List<String> teachers = new ArrayList<>(List.of("T10", "T2", "T1", "T43", "T11", "T3"));
        teachers.sort(ReportSanitizers::naturalCompare);
        assertThat(teachers).containsExactly("T1", "T2", "T3", "T10", "T11", "T43");
    }

    @Test
    void twentyFiveRandomizedStage2ParityRunsAgreeExactly() {
        CpSatSchedulingEngine engine = new CpSatSchedulingEngine();
        Random rng = new Random(20261229L);
        int checked = 0;

        for (int trial = 0; trial < 25; trial++) {
            SchedulingProblem p = buildSyntheticSchool(
                    6, 3, 5, 6, 4, rng, false,
                    new SoftRuleWeights(
                            1 + rng.nextInt(15),
                            1 + rng.nextInt(20),
                            1 + rng.nextInt(15),
                            rng.nextInt(10),
                            rng.nextInt(10),
                            rng.nextInt(8),
                            1 + rng.nextInt(12),
                            1 + rng.nextInt(15)
                    )
            );
            SchedulingResult r = engine.solve(
                    p,
                    new SchedulingOptions(1000L + trial, 2, Duration.ofSeconds(3), 0.4,
                            ExecutionMode.TWO_STAGE_FEASIBILITY_THEN_OPTIMIZE, 1),
                    CancellationToken.none()
            );
            assertThat(r.status()).isIn(
                    SchedulingStatus.OPTIMAL_PROVEN,
                    SchedulingStatus.FEASIBLE,
                    SchedulingStatus.TIMED_OUT_WITH_INCUMBENT
            );
            assertThat(IndependentScheduleValidator.validate(p, r.lessons()).valid()).isTrue();
            var qr = r.qualityReport();
            assertThat(qr).isNotNull();
            assertThat(qr.objectiveParityMatched())
                    .as("trial=%d status=%s solver=%s diag=%s", trial, r.status(), r.objectiveValue(), r.diagnostics().summary())
                    .isTrue();
            long ind = IndependentPenaltyEvaluator.evaluate(p, r.lessons()).totalWeightedPenalty();
            assertThat(r.objectiveValue()).isEqualTo(ind);
            checked++;
        }
        assertThat(checked).isEqualTo(25);
    }

    @Test
    void smallAndLargeScaleFixturesSolveValidlyWithinBoundedBudgets() {
        CpSatSchedulingEngine engine = new CpSatSchedulingEngine();
        Random rng = new Random(777L);

        // Small: 10 teachers, 5 classes, principal teaching DISABLED
        SchedulingProblem small = buildSyntheticSchool(10, 5, 5, 6, 5, rng, true,
                new SoftRuleWeights(10, 15, 10, 5, 5, 5, 5, 8));
        long s0 = System.nanoTime();
        SchedulingResult smallRes = engine.solve(small,
                new SchedulingOptions(11L, 2, Duration.ofSeconds(10), 0.4,
                        ExecutionMode.TWO_STAGE_FEASIBILITY_THEN_OPTIMIZE, 1),
                CancellationToken.none());
        long smallMs = (System.nanoTime() - s0) / 1_000_000L;
        assertThat(smallRes.status()).isIn(SchedulingStatus.OPTIMAL_PROVEN, SchedulingStatus.FEASIBLE, SchedulingStatus.TIMED_OUT_WITH_INCUMBENT);
        assertThat(IndependentScheduleValidator.validate(small, smallRes.lessons()).valid()).isTrue();
        assertThat(smallRes.qualityReport().objectiveParityMatched()).isTrue();

        // Larger: 80 teachers, 40 classes, 5 days x 8 periods = 1,600 class-periods (bounded 25s feasibility!)
        SchedulingProblem large = buildSyntheticSchool(80, 40, 8, 5, 8, rng, true,
                new SoftRuleWeights(0, 0, 0, 0, 0, 0, 0, 0));
        long l0 = System.nanoTime();
        SchedulingResult largeRes = engine.solve(large,
                new SchedulingOptions(22L, 2, Duration.ofSeconds(25), 0.4,
                        ExecutionMode.FEASIBILITY_ONLY, 1),
                CancellationToken.none());
        long largeMs = (System.nanoTime() - l0) / 1_000_000L;
        assertThat(largeRes.status()).isIn(
                SchedulingStatus.OPTIMAL_PROVEN,
                SchedulingStatus.OPTIMAL_FEASIBILITY_ONLY,
                SchedulingStatus.FEASIBLE
        );
        assertThat(IndependentScheduleValidator.validate(large, largeRes.lessons()).valid()).isTrue();
        int largePeriods = largeRes.lessons().stream().mapToInt(l -> l.durationPeriods()).sum();
        assertThat(largePeriods).isEqualTo(40 * 5 * 8);

        System.out.printf("F8_SCALE small_10T_5C_ms=%d small_status=%s large_80T_40C_ms=%d large_periods=%d large_status=%s%n",
                smallMs, smallRes.status(), largeMs, largePeriods, largeRes.status());
    }

    private static SchedulingProblem buildSyntheticSchool(
            int numTeachers, int numClasses, int numSubjects, int numDays, int periodsPerDay,
            Random rng, boolean principalDisabled, SoftRuleWeights weights
    ) {
        UUID yearId = UUID.randomUUID();
        UUID stdId = UUID.randomUUID();
        List<Integer> workingDays = new ArrayList<>();
        List<TimeSlotSpec> slots = new ArrayList<>();
        for (int d = 1; d <= numDays; d++) {
            workingDays.add(d);
            UUID dayId = UUID.randomUUID();
            int min = 8 * 60;
            for (int p = 1; p <= periodsPerDay; p++) {
                String st = String.format("%02d:%02d", min / 60, min % 60);
                String en = String.format("%02d:%02d", (min + 40) / 60, (min + 40) % 60);
                slots.add(new TimeSlotSpec(UUID.randomUUID(), dayId, d, p, p, 1, st, en, p < periodsPerDay));
                min += 40;
            }
        }
        int totalClassPeriods = numClasses * numDays * periodsPerDay;
        int activeTeachers = principalDisabled ? numTeachers - 1 : numTeachers;
        int avgCap = (int) Math.ceil((double) totalClassPeriods / Math.max(1, activeTeachers)) + 6;
        List<TeacherSpec> teachers = new ArrayList<>();
        int[] remCap = new int[numTeachers];
        for (int t = 0; t < numTeachers; t++) {
            boolean isPrin = (t == 0);
            boolean disabled = isPrin && principalDisabled;
            int maxWk = disabled ? 0 : Math.min(numDays * periodsPerDay, avgCap);
            int maxDay = disabled ? 0 : Math.min(periodsPerDay, (int) Math.ceil((double) maxWk / numDays) + 2);
            teachers.add(new TeacherSpec(
                    UUID.randomUUID(), isPrin, maxDay, maxWk,
                    null, null, 0, null, Math.max(1, maxDay),
                    Set.of(), Set.of(), Set.of()
            ));
            remCap[t] = maxWk;
        }
        List<ClassSectionSpec> classes = new ArrayList<>();
        for (int c = 0; c < numClasses; c++) {
            classes.add(new ClassSectionSpec(UUID.randomUUID(), stdId, "C" + (c + 1), Set.of()));
        }
        List<UUID> subjectIds = new ArrayList<>();
        for (int s = 0; s < numSubjects; s++) {
            subjectIds.add(UUID.randomUUID());
        }

        List<AssignmentSpec> assigns = new ArrayList<>();
        int slotsPerClass = numDays * periodsPerDay;
        for (int c = 0; c < numClasses; c++) {
            int left = slotsPerClass;
            for (int s = 0; s < numSubjects; s++) {
                int w = (s == numSubjects - 1) ? left : Math.max(1, left / (numSubjects - s));
                if (w <= 0) continue;
                int chosen = -1;
                int best = -1;
                for (int t = 0; t < numTeachers; t++) {
                    if (remCap[t] >= w && remCap[t] > best) {
                        best = remCap[t];
                        chosen = t;
                    }
                }
                if (chosen < 0) throw new IllegalStateException("Synthetic capacity exhausted");
                remCap[chosen] -= w;
                left -= w;
                int dbl = (s == 0 && w >= 4 && periodsPerDay >= 2 && rng.nextBoolean()) ? 1 : 0;
                int sng = w - 2 * dbl;
                assigns.add(new AssignmentSpec(
                        UUID.randomUUID(), classes.get(c).classSectionId(), stdId,
                        subjectIds.get(s), teachers.get(chosen).teacherId(),
                        sng, dbl, 0, 0, sng, dbl, null, null
                ));
            }
        }
        return new SchedulingProblem(
                UUID.randomUUID(), yearId, 1, 1, true, weights,
                workingDays, slots, teachers, classes, assigns, List.of(), List.of()
        );
    }
}
