package io.github.mohammadm01.ismtimetables.schoolconfig.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Pure, framework-independent class section teaching capacity calculator.
 * <p>
 * Complexity: {@code O(S log S)} worst-case if slots are unsorted, {@code O(S)} when already ordered
 * by {@code sequenceNo}; {@code O(D)} space for per-day breakdowns. A simple linear scan suffices
 * (no dynamic programming needed) because class blocks have no per-teacher consecutive cap.
 * <p>
 * Distinguishes overlapping adjacent teaching pairs ({@code L - 1} for a contiguous run of length
 * {@code L}) from maximum disjoint double blocks ({@code floor(L / 2)}).
 * <p>
 * Note: Computes an INDIVIDUAL class section's available slot capacity only — never proves
 * school-wide timetable feasibility.
 */
public final class ClassCapacityCalculator {

    private ClassCapacityCalculator() {
    }

    public static CapacityResult calculate(List<DayInput> days) {
        List<DayInput> orderedDays = new ArrayList<>(days);
        orderedDays.sort(Comparator.comparingInt(DayInput::dayOfWeek));

        int totalTeaching = 0;
        int totalUnavailable = 0;
        int totalAvailable = 0;
        int maxConsecutive = 0;
        int totalAdjacentPairs = 0;
        int totalMaxDisjointDoubleBlocks = 0;
        List<DailyBreakdown> breakdowns = new ArrayList<>(orderedDays.size());

        for (DayInput day : orderedDays) {
            List<SlotInput> slots = new ArrayList<>(day.slots());
            slots.sort(Comparator.comparingInt(SlotInput::sequenceNo));

            int dayTeaching = 0;
            int dayUnavailable = 0;
            int dayAvailable = 0;
            int dayMaxRun = 0;
            int dayAdjacentPairs = 0;
            int dayDisjointDoubles = 0;

            if (day.workingDay()) {
                int currentRun = 0;
                Integer prevBreakGroup = null;

                for (SlotInput slot : slots) {
                    if (slot.slotType() != SlotType.TEACHING) {
                        dayMaxRun = Math.max(dayMaxRun, currentRun);
                        dayAdjacentPairs += Math.max(0, currentRun - 1);
                        dayDisjointDoubles += currentRun / 2;
                        currentRun = 0;
                        prevBreakGroup = null;
                        continue;
                    }

                    dayTeaching++;
                    if (slot.unavailable()) {
                        dayUnavailable++;
                        dayMaxRun = Math.max(dayMaxRun, currentRun);
                        dayAdjacentPairs += Math.max(0, currentRun - 1);
                        dayDisjointDoubles += currentRun / 2;
                        currentRun = 0;
                        prevBreakGroup = null;
                        continue;
                    }

                    dayAvailable++;
                    // Adjacent slots must share the exact same server-derived breakGroupNo
                    // (which already accounts for RECESS, LUNCH, ASSEMBLY, BLOCKED, and clock-time gaps!).
                    if (prevBreakGroup != null && prevBreakGroup == slot.breakGroupNo()) {
                        currentRun++;
                    } else {
                        dayMaxRun = Math.max(dayMaxRun, currentRun);
                        dayAdjacentPairs += Math.max(0, currentRun - 1);
                        dayDisjointDoubles += currentRun / 2;
                        currentRun = 1;
                    }
                    prevBreakGroup = slot.breakGroupNo();
                }

                dayMaxRun = Math.max(dayMaxRun, currentRun);
                dayAdjacentPairs += Math.max(0, currentRun - 1);
                dayDisjointDoubles += currentRun / 2;
            }

            totalTeaching += dayTeaching;
            totalUnavailable += dayUnavailable;
            totalAvailable += dayAvailable;
            maxConsecutive = Math.max(maxConsecutive, dayMaxRun);
            totalAdjacentPairs += dayAdjacentPairs;
            totalMaxDisjointDoubleBlocks += dayDisjointDoubles;

            breakdowns.add(new DailyBreakdown(
                    day.dayOfWeek(),
                    day.workingDay(),
                    dayTeaching,
                    dayUnavailable,
                    dayAvailable,
                    dayMaxRun,
                    dayAdjacentPairs,
                    dayDisjointDoubles
            ));
        }

        return new CapacityResult(
                totalTeaching,
                totalUnavailable,
                totalAvailable,
                maxConsecutive,
                totalAdjacentPairs,
                totalMaxDisjointDoubleBlocks,
                breakdowns
        );
    }

    public static boolean isEffectivelyUnavailable(
            UUID dayId,
            UUID slotId,
            Map<UUID, String> dayReasons,
            Map<UUID, String> slotReasons
    ) {
        return dayReasons.containsKey(dayId) || slotReasons.containsKey(slotId);
    }

    public record SlotInput(int sequenceNo, int breakGroupNo, SlotType slotType, boolean unavailable) {
    }

    public record DayInput(int dayOfWeek, boolean workingDay, List<SlotInput> slots) {
    }

    public record DailyBreakdown(
            int dayOfWeek,
            boolean workingDay,
            int teachingPeriods,
            int unavailablePeriods,
            int availablePeriods,
            int maxConsecutiveBlockLength,
            int adjacentTeachingPairs,
            int maxDisjointDoubleBlocks
    ) {
    }

    public record CapacityResult(
            int totalTeachingPeriods,
            int totalUnavailablePeriods,
            int effectiveAvailablePeriods,
            int maxConsecutiveBlockLength,
            int totalAdjacentTeachingPairs,
            int totalMaxDisjointDoubleBlocks,
            List<DailyBreakdown> dailyBreakdowns
    ) {
    }
}
