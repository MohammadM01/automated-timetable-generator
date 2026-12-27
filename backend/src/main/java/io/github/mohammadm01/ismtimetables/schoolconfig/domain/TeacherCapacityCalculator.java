package io.github.mohammadm01.ismtimetables.schoolconfig.domain;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Pure, framework-independent effective teaching capacity calculator using bounded
 * dynamic programming ({@code O(slots * maxConsecutive)}) per working day.
 * <p>
 * Note: Computes an INDIVIDUAL teacher's upper bound only — never proves school-wide
 * timetable feasibility (subject/class conflicts may lower actual assignable load).
 */
public final class TeacherCapacityCalculator {

    private TeacherCapacityCalculator() {
    }

    public static CapacityResult calculate(
            List<DayInput> days,
            PolicyInput policy,
            boolean breakResetsConsecutive
    ) {
        if (!policy.teachingEnabled()) {
            List<DailyBreakdown> zeroDays = days.stream()
                    .sorted(Comparator.comparingInt(DayInput::dayOfWeek))
                    .map(d -> new DailyBreakdown(
                            d.dayOfWeek(), d.workingDay(),
                            countTeaching(d.slots()), 0, countState(d.slots(), AvailabilityState.UNAVAILABLE),
                            countState(d.slots(), AvailabilityState.ADMIN_FREE_REQUIRED),
                            0, 0, 0, 0))
                    .toList();
            List<CapacityDiagnostic> diags = new ArrayList<>();
            if (policy.exactWeeklyTarget() != null && policy.exactWeeklyTarget() > 0) {
                diags.add(new CapacityDiagnostic("EXACT_TARGET_EXCEEDS_CAPACITY",
                        "Exact weekly target cannot exceed 0 when teaching is disabled.", true));
            }
            return new CapacityResult(0, 0, 0, 0, zeroDays, diags);
        }

        List<DayInput> orderedDays = new ArrayList<>(days);
        orderedDays.sort(Comparator.comparingInt(DayInput::dayOfWeek));

        List<DailyBreakdown> breakdowns = new ArrayList<>(orderedDays.size());
        List<CapacityDiagnostic> diagnostics = new ArrayList<>();

        int totalTeachingSlots = 0;
        int totalEligibleSlots = 0;
        int totalAdminBlocked = 0;
        int sumDailyBounds = 0;

        int minFreePerDay = policy.minFreePeriodsPerDay() != null ? policy.minFreePeriodsPerDay() : 0;
        Integer maxConsecutive = policy.maxConsecutivePeriods();

        for (DayInput day : orderedDays) {
            List<SlotInput> orderedSlots = day.slots().stream()
                    .sorted(Comparator.comparingInt(SlotInput::sequenceNo))
                    .toList();

            int teachingSlots = countTeaching(orderedSlots);
            int unavailable = countState(orderedSlots, AvailabilityState.UNAVAILABLE);
            int adminBlocked = countState(orderedSlots, AvailabilityState.ADMIN_FREE_REQUIRED);
            int eligible = (int) orderedSlots.stream()
                    .filter(TeacherCapacityCalculator::isEligibleTeachingSlot)
                    .count();

            totalTeachingSlots += teachingSlots;
            totalEligibleSlots += eligible;
            totalAdminBlocked += adminBlocked;

            if (!day.workingDay() || eligible == 0) {
                // Non-working teacher days ignore daily guaranteed free-period requirements.
                breakdowns.add(new DailyBreakdown(
                        day.dayOfWeek(), day.workingDay(), teachingSlots, eligible,
                        unavailable, adminBlocked, minFreePerDay, 0, 0, 0));
                continue;
            }

            int freeAllowedCap;
            if (minFreePerDay > eligible) {
                freeAllowedCap = 0;
                diagnostics.add(new CapacityDiagnostic(
                        "MINIMUM_FREE_PERIODS_UNSATISFIABLE",
                        "Day " + day.dayOfWeek() + " has only " + eligible
                                + " eligible teaching slot(s), fewer than minFreePeriodsPerDay=" + minFreePerDay + ".",
                        true
                ));
            } else {
                freeAllowedCap = eligible - minFreePerDay;
            }

            int consecutiveCap = maxConsecutive == null
                    ? eligible
                    : maxAssignableWithConsecutiveLimit(orderedSlots, maxConsecutive, breakResetsConsecutive);

            int dailyBound = Math.max(0, Math.min(policy.maxDailyPeriods(), Math.min(freeAllowedCap, consecutiveCap)));
            sumDailyBounds += dailyBound;

            breakdowns.add(new DailyBreakdown(
                    day.dayOfWeek(),
                    true,
                    teachingSlots,
                    eligible,
                    unavailable,
                    adminBlocked,
                    minFreePerDay,
                    freeAllowedCap,
                    consecutiveCap,
                    dailyBound
            ));
        }

        int weeklyUpper = Math.min(policy.maxWeeklyPeriods(), sumDailyBounds);
        if (policy.minFreePeriodsPerWeek() != null) {
            if (policy.minFreePeriodsPerWeek() > totalEligibleSlots) {
                diagnostics.add(new CapacityDiagnostic(
                        "MINIMUM_FREE_PERIODS_UNSATISFIABLE",
                        "Total eligible teaching slots (" + totalEligibleSlots
                                + ") are fewer than minFreePeriodsPerWeek=" + policy.minFreePeriodsPerWeek() + ".",
                        true
                ));
                weeklyUpper = 0;
            } else {
                weeklyUpper = Math.min(weeklyUpper, totalEligibleSlots - policy.minFreePeriodsPerWeek());
            }
        }
        weeklyUpper = Math.max(0, weeklyUpper);

        if (totalEligibleSlots == 0 && policy.maxWeeklyPeriods() > 0) {
            diagnostics.add(new CapacityDiagnostic(
                    "INSUFFICIENT_ELIGIBLE_SLOTS",
                    "Teacher has zero eligible teaching slots on the configured calendar.",
                    false
            ));
        }

        if (weeklyUpper < policy.maxWeeklyPeriods()) {
            diagnostics.add(new CapacityDiagnostic(
                    "TEACHER_CAPACITY_REDUCED",
                    "Effective weekly upper bound (" + weeklyUpper
                            + ") is below nominal maxWeeklyPeriods (" + policy.maxWeeklyPeriods() + ").",
                    false
            ));
        }

        if (policy.exactWeeklyTarget() != null && policy.exactWeeklyTarget() > weeklyUpper) {
            diagnostics.add(new CapacityDiagnostic(
                    "EXACT_TARGET_EXCEEDS_CAPACITY",
                    "Exact weekly target (" + policy.exactWeeklyTarget()
                            + ") exceeds effective weekly upper bound (" + weeklyUpper + ").",
                    true
            ));
        }

        if (policy.preferredWeeklyTarget() != null && policy.preferredWeeklyTarget() > weeklyUpper) {
            diagnostics.add(new CapacityDiagnostic(
                    "PREFERRED_TARGET_EXCEEDS_CAPACITY",
                    "Preferred weekly target (" + policy.preferredWeeklyTarget()
                            + ") exceeds effective weekly upper bound (" + weeklyUpper + ").",
                    false
            ));
        }

        return new CapacityResult(totalTeachingSlots, totalEligibleSlots, totalAdminBlocked, weeklyUpper, breakdowns, diagnostics);
    }

    /**
     * Exact bounded DP returning the maximum number of eligible teaching slots that can
     * be assigned without exceeding {@code maxConsecutive} consecutive teaching periods.
     * <p>
     * State {@code dp[run]} = max teaching periods assigned so far ending with an active
     * consecutive teaching run of length {@code run} ({@code 0 <= run <= maxConsecutive}).
     * Non-eligible teaching slots (unavailable / admin free) always reset {@code run = 0}.
     * Non-teaching slots (breaks/lunch/assembly/blocked) reset {@code run = 0} iff
     * {@code breakResetsConsecutive == true}.
     */
    public static int maxAssignableWithConsecutiveLimit(
            List<SlotInput> orderedSlots,
            int maxConsecutive,
            boolean breakResetsConsecutive
    ) {
        if (maxConsecutive <= 0 || orderedSlots.isEmpty()) {
            return 0;
        }
        int negInf = -1_000_000;
        int[] dp = new int[maxConsecutive + 1];
        Arrays.fill(dp, negInf);
        dp[0] = 0;

        for (SlotInput slot : orderedSlots) {
            int[] next = new int[maxConsecutive + 1];
            Arrays.fill(next, negInf);
            int bestOverall = maxValue(dp);

            if (slot.slotType() == SlotType.TEACHING) {
                if (isEligibleTeachingSlot(slot)) {
                    // Leave free: resets consecutive streak to 0
                    next[0] = bestOverall;
                    // Teach this slot: extend every run < maxConsecutive
                    for (int r = 0; r < maxConsecutive; r++) {
                        if (dp[r] >= 0) {
                            next[r + 1] = Math.max(next[r + 1], dp[r] + 1);
                        }
                    }
                } else {
                    // UNAVAILABLE or ADMIN_FREE_REQUIRED teaching slot: forced free period resets streak
                    next[0] = bestOverall;
                }
            } else {
                // Non-TEACHING slot (RECESS, LUNCH, ASSEMBLY, BLOCKED)
                if (breakResetsConsecutive) {
                    next[0] = bestOverall;
                } else {
                    System.arraycopy(dp, 0, next, 0, dp.length);
                }
            }
            dp = next;
        }
        return Math.max(0, maxValue(dp));
    }

    /**
     * Resolves effective slot availability given optional whole-day and slot-level sparse preferences.
     * Precedence: hard day/slot blocks ({@code UNAVAILABLE} / {@code ADMIN_FREE_REQUIRED}) always
     * override soft {@code PREFERRED}.
     */
    public static AvailabilityState resolveEffectiveState(
            PreferenceType wholeDayPreference,
            PreferenceType slotPreference
    ) {
        if (wholeDayPreference == PreferenceType.UNAVAILABLE
                || wholeDayPreference == PreferenceType.ADMIN_FREE_REQUIRED) {
            return AvailabilityState.valueOf(wholeDayPreference.name());
        }
        if (slotPreference == null) {
            return AvailabilityState.AVAILABLE;
        }
        return AvailabilityState.valueOf(slotPreference.name());
    }

    public static AvailabilityState resolveFromMaps(
            UUID dayId,
            UUID slotId,
            Map<UUID, PreferenceType> dayPreferences,
            Map<UUID, PreferenceType> slotPreferences
    ) {
        return resolveEffectiveState(dayPreferences.get(dayId), slotPreferences.get(slotId));
    }

    private static boolean isEligibleTeachingSlot(SlotInput slot) {
        return slot.slotType() == SlotType.TEACHING
                && (slot.state() == AvailabilityState.AVAILABLE || slot.state() == AvailabilityState.PREFERRED);
    }

    private static int countTeaching(List<SlotInput> slots) {
        return (int) slots.stream().filter(s -> s.slotType() == SlotType.TEACHING).count();
    }

    private static int countState(List<SlotInput> slots, AvailabilityState target) {
        return (int) slots.stream().filter(s -> s.slotType() == SlotType.TEACHING && s.state() == target).count();
    }

    private static int maxValue(int[] arr) {
        int best = arr[0];
        for (int v : arr) {
            if (v > best) {
                best = v;
            }
        }
        return best;
    }

    public record SlotInput(int sequenceNo, SlotType slotType, AvailabilityState state) {
    }

    public record DayInput(int dayOfWeek, boolean workingDay, List<SlotInput> slots) {
    }

    public record PolicyInput(
            boolean teachingEnabled,
            int maxDailyPeriods,
            int maxWeeklyPeriods,
            Integer exactWeeklyTarget,
            Integer preferredWeeklyTarget,
            Integer minFreePeriodsPerDay,
            Integer minFreePeriodsPerWeek,
            Integer maxConsecutivePeriods
    ) {
    }

    public record DailyBreakdown(
            int dayOfWeek,
            boolean workingDay,
            int teachingPeriods,
            int eligibleTeachingPeriods,
            int unavailableTeachingPeriods,
            int adminBlockedPeriods,
            int minFreePeriodsPerDay,
            int freePeriodCap,
            int consecutiveCap,
            int effectiveDailyUpperBound
    ) {
    }

    public record CapacityDiagnostic(String code, String message, boolean blocking) {
    }

    public record CapacityResult(
            int totalTeachingPeriods,
            int totalEligibleTeachingPeriods,
            int totalAdminBlockedPeriods,
            int effectiveWeeklyUpperBound,
            List<DailyBreakdown> dailyBreakdowns,
            List<CapacityDiagnostic> diagnostics
    ) {
    }
}
