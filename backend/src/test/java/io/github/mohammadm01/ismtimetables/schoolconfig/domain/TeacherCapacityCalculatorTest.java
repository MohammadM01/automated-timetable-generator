package io.github.mohammadm01.ismtimetables.schoolconfig.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeacherCapacityCalculator.CapacityResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeacherCapacityCalculator.DayInput;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeacherCapacityCalculator.PolicyInput;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeacherCapacityCalculator.SlotInput;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * Pure unit tests for {@link TeacherCapacityCalculator}, including exhaustive
 * brute-force subset verification of the bounded DP consecutive-limit algorithm.
 */
class TeacherCapacityCalculatorTest {

    @Test
    void computesFiveDayAndSixDayEffectiveUpperBoundsForMax33Daily6() {
        List<DayInput> fiveDays = List.of(
                day(1, 9), day(2, 9), day(3, 9), day(4, 9), day(5, 5)
        );
        PolicyInput policy33 = new PolicyInput(true, 6, 33, null, null, 0, null, null);

        CapacityResult res5 = TeacherCapacityCalculator.calculate(fiveDays, policy33, true);
        // 4 days capped at 6 + Fri capped at 5 = 29 (NOT 30 because Friday only has 5 periods!)
        assertThat(res5.effectiveWeeklyUpperBound()).isEqualTo(29);
        assertThat(res5.diagnostics()).anyMatch(d -> d.code().equals("TEACHER_CAPACITY_REDUCED"));

        // Uniform 5 days x 9 periods capped at 6/day = 30
        List<DayInput> uniformFive = List.of(day(1, 9), day(2, 9), day(3, 9), day(4, 9), day(5, 9));
        assertThat(TeacherCapacityCalculator.calculate(uniformFive, policy33, true).effectiveWeeklyUpperBound())
                .isEqualTo(30);

        // Uniform 6 days x 9 periods capped at 6/day with weekly max 33 = 33
        List<DayInput> uniformSix = List.of(day(1, 9), day(2, 9), day(3, 9), day(4, 9), day(5, 9), day(6, 9));
        assertThat(TeacherCapacityCalculator.calculate(uniformSix, policy33, true).effectiveWeeklyUpperBound())
                .isEqualTo(33);
    }

    @Test
    void handlesBreakResetTrueVsFalseWithConsecutiveLimit() {
        // P1, P2, RECESS, P3, P4 (maxConsecutive = 2)
        List<SlotInput> slots = List.of(
                new SlotInput(1, SlotType.TEACHING, AvailabilityState.AVAILABLE),
                new SlotInput(2, SlotType.TEACHING, AvailabilityState.AVAILABLE),
                new SlotInput(3, SlotType.RECESS, AvailabilityState.UNAVAILABLE),
                new SlotInput(4, SlotType.TEACHING, AvailabilityState.AVAILABLE),
                new SlotInput(5, SlotType.TEACHING, AvailabilityState.AVAILABLE)
        );
        // Break resets streak -> can teach all 4!
        assertThat(TeacherCapacityCalculator.maxAssignableWithConsecutiveLimit(slots, 2, true)).isEqualTo(4);
        // Break does NOT reset streak -> max streak is 2 across whole sequence -> max assignable is 3 (e.g. P1,P2,P4)
        assertThat(TeacherCapacityCalculator.maxAssignableWithConsecutiveLimit(slots, 2, false)).isEqualTo(3);
    }

    @Test
    void handlesPrincipalAdminBlocksAndMinFreeUnsatisfiableWithoutNegativeCapacity() {
        List<SlotInput> principalDay = List.of(
                new SlotInput(1, SlotType.TEACHING, AvailabilityState.ADMIN_FREE_REQUIRED),
                new SlotInput(2, SlotType.TEACHING, AvailabilityState.ADMIN_FREE_REQUIRED),
                new SlotInput(3, SlotType.TEACHING, AvailabilityState.ADMIN_FREE_REQUIRED),
                new SlotInput(4, SlotType.TEACHING, AvailabilityState.PREFERRED),
                new SlotInput(5, SlotType.TEACHING, AvailabilityState.PREFERRED),
                new SlotInput(6, SlotType.TEACHING, AvailabilityState.PREFERRED)
        );
        PolicyInput principalPolicy = new PolicyInput(true, 2, 7, null, null, 0, null, 1);
        CapacityResult res = TeacherCapacityCalculator.calculate(
                List.of(new DayInput(1, true, principalDay)), principalPolicy, true);
        assertThat(res.totalAdminBlockedPeriods()).isEqualTo(3);
        assertThat(res.totalEligibleTeachingPeriods()).isEqualTo(3);
        // With 3 eligible slots (P4, P5, P6) and maxConsecutive=1 -> can teach P4 & P6 = 2!
        assertThat(res.effectiveWeeklyUpperBound()).isEqualTo(2);

        // minFreePerDay exceeding eligible slots clamps to 0 and emits diagnostic
        PolicyInput impossibleFree = new PolicyInput(true, 5, 5, null, null, 5, null, null);
        CapacityResult freeRes = TeacherCapacityCalculator.calculate(
                List.of(new DayInput(1, true, principalDay)), impossibleFree, true);
        assertThat(freeRes.effectiveWeeklyUpperBound()).isZero();
        assertThat(freeRes.diagnostics()).anyMatch(d -> d.code().equals("MINIMUM_FREE_PERIODS_UNSATISFIABLE"));
    }

    @Test
    void handlesFullyUnavailableTeacherAndDisabledTeaching() {
        List<SlotInput> allUnavail = List.of(
                new SlotInput(1, SlotType.TEACHING, AvailabilityState.UNAVAILABLE),
                new SlotInput(2, SlotType.TEACHING, AvailabilityState.UNAVAILABLE)
        );
        CapacityResult res = TeacherCapacityCalculator.calculate(
                List.of(new DayInput(1, true, allUnavail)),
                new PolicyInput(true, 4, 10, null, null, 1, null, null),
                true
        );
        assertThat(res.effectiveWeeklyUpperBound()).isZero();
        assertThat(res.diagnostics()).anyMatch(d -> d.code().equals("INSUFFICIENT_ELIGIBLE_SLOTS"));
        // Non-working teacher day must NOT fire MINIMUM_FREE_PERIODS_UNSATISFIABLE
        assertThat(res.diagnostics()).noneMatch(d -> d.code().equals("MINIMUM_FREE_PERIODS_UNSATISFIABLE"));
    }

    @Test
    void dpMatchesIndependentBruteForceEnumerationAcross200Patterns() {
        Random rng = new Random(20261227L);
        for (int trial = 0; trial < 200; trial++) {
            int n = 4 + rng.nextInt(5); // 4..8 slots
            List<SlotInput> slots = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                int roll = rng.nextInt(10);
                if (roll < 2) {
                    slots.add(new SlotInput(i + 1, SlotType.RECESS, AvailabilityState.UNAVAILABLE));
                } else if (roll < 4) {
                    slots.add(new SlotInput(i + 1, SlotType.TEACHING, AvailabilityState.UNAVAILABLE));
                } else if (roll < 5) {
                    slots.add(new SlotInput(i + 1, SlotType.TEACHING, AvailabilityState.ADMIN_FREE_REQUIRED));
                } else {
                    AvailabilityState state = roll == 9 ? AvailabilityState.PREFERRED : AvailabilityState.AVAILABLE;
                    slots.add(new SlotInput(i + 1, SlotType.TEACHING, state));
                }
            }
            int maxConsec = 1 + rng.nextInt(4);
            boolean breakResets = rng.nextBoolean();

            int dpResult = TeacherCapacityCalculator.maxAssignableWithConsecutiveLimit(slots, maxConsec, breakResets);
            int bruteResult = bruteForceMax(slots, maxConsec, breakResets);
            assertThat(dpResult)
                    .as("Mismatch on trial %d (maxConsec=%d, breakResets=%s, slots=%s)",
                            trial, maxConsec, breakResets, slots)
                    .isEqualTo(bruteResult);
        }
    }

    private static int bruteForceMax(List<SlotInput> slots, int maxConsec, boolean breakResets) {
        int n = slots.size();
        int best = 0;
        int totalMasks = 1 << n;
        for (int mask = 0; mask < totalMasks; mask++) {
            int streak = 0;
            int count = 0;
            boolean valid = true;
            for (int i = 0; i < n; i++) {
                SlotInput s = slots.get(i);
                boolean chosen = (mask & (1 << i)) != 0;
                if (s.slotType() == SlotType.TEACHING) {
                    boolean eligible = s.state() == AvailabilityState.AVAILABLE
                            || s.state() == AvailabilityState.PREFERRED;
                    if (chosen && !eligible) {
                        valid = false;
                        break;
                    }
                    if (chosen) {
                        streak++;
                        count++;
                        if (streak > maxConsec) {
                            valid = false;
                            break;
                        }
                    } else {
                        streak = 0;
                    }
                } else {
                    if (chosen) {
                        valid = false;
                        break;
                    }
                    if (breakResets) {
                        streak = 0;
                    }
                }
            }
            if (valid && count > best) {
                best = count;
            }
        }
        return best;
    }

    private static DayInput day(int dow, int teachingPeriods) {
        List<SlotInput> slots = new ArrayList<>(teachingPeriods);
        for (int i = 1; i <= teachingPeriods; i++) {
            slots.add(new SlotInput(i, SlotType.TEACHING, AvailabilityState.AVAILABLE));
        }
        return new DayInput(dow, true, slots);
    }
}
