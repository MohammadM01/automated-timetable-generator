package io.github.mohammadm01.ismtimetables.schoolconfig.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Pure, framework-independent intersection feasibility calculator for a single
 * {@code (teacher, classSection)} pair against the school's dynamic weekly calendar.
 * <p>
 * Computes <em>necessary</em> assignment-level conditions only (common usable teaching slots,
 * disjoint double-block opportunities, and teacher daily/consecutive limits inside the common
 * slot mask). Does <strong>not</strong> prove full school-wide timetable feasibility — a dedicated
 * CP-SAT solver performs global placement in a later phase.
 * <p>
 * Complexity: {@code O(D * S * K)} time where {@code D} = working days, {@code S} = slots per day,
 * {@code K} = {@code maxConsecutivePeriods} (or {@code O(S log S)} when uncapped); {@code O(K)} space.
 */
public final class AssignmentFeasibilityCalculator {

    private AssignmentFeasibilityCalculator() {
    }

    public static IntersectionResult computeIntersection(
            List<DayMaskInput> days,
            TeacherCapacityCalculator.PolicyInput teacherPolicy,
            boolean breakResetsConsecutive
    ) {
        if (!teacherPolicy.teachingEnabled()) {
            return new IntersectionResult(0, 0, 0, 0, List.of());
        }

        List<DayMaskInput> orderedDays = new ArrayList<>(days);
        orderedDays.sort(Comparator.comparingInt(DayMaskInput::dayOfWeek));

        int commonSlots = 0;
        int commonAdjacentPairs = 0;
        int commonDisjointDoubles = 0;
        int maxAssignableWeekly = 0;

        Integer maxConsecutive = teacherPolicy.maxConsecutivePeriods();
        int minFreePerDay = teacherPolicy.minFreePeriodsPerDay() != null ? teacherPolicy.minFreePeriodsPerDay() : 0;

        for (DayMaskInput day : orderedDays) {
            if (!day.workingDay()) {
                continue;
            }
            List<SlotMaskInput> slots = new ArrayList<>(day.slots());
            slots.sort(Comparator.comparingInt(SlotMaskInput::sequenceNo));

            int dayCommon = 0;
            int dayTeacherEligible = 0;
            int dayAdj = 0;
            int dayDisjoint = 0;
            int currentRun = 0;
            Integer prevBreakGroup = null;

            List<TeacherCapacityCalculator.SlotInput> dpSlots = new ArrayList<>(slots.size());
            for (SlotMaskInput s : slots) {
                if (s.slotType() != SlotType.TEACHING) {
                    dayAdj += Math.max(0, currentRun - 1);
                    dayDisjoint += currentRun / 2;
                    currentRun = 0;
                    prevBreakGroup = null;
                    dpSlots.add(new TeacherCapacityCalculator.SlotInput(
                            s.sequenceNo(), s.slotType(), AvailabilityState.UNAVAILABLE));
                    continue;
                }
                boolean teacherOk = s.teacherState() == AvailabilityState.AVAILABLE
                        || s.teacherState() == AvailabilityState.PREFERRED;
                if (teacherOk) {
                    dayTeacherEligible++;
                }
                boolean usable = teacherOk && !s.classUnavailable();
                if (usable) {
                    dayCommon++;
                    if (prevBreakGroup != null && prevBreakGroup == s.breakGroupNo()) {
                        currentRun++;
                    } else {
                        dayAdj += Math.max(0, currentRun - 1);
                        dayDisjoint += currentRun / 2;
                        currentRun = 1;
                    }
                    prevBreakGroup = s.breakGroupNo();
                    dpSlots.add(new TeacherCapacityCalculator.SlotInput(
                            s.sequenceNo(), SlotType.TEACHING, AvailabilityState.AVAILABLE));
                } else {
                    dayAdj += Math.max(0, currentRun - 1);
                    dayDisjoint += currentRun / 2;
                    currentRun = 0;
                    prevBreakGroup = null;
                    dpSlots.add(new TeacherCapacityCalculator.SlotInput(
                            s.sequenceNo(), SlotType.TEACHING, AvailabilityState.UNAVAILABLE));
                }
            }
            dayAdj += Math.max(0, currentRun - 1);
            dayDisjoint += currentRun / 2;

            commonSlots += dayCommon;
            commonAdjacentPairs += dayAdj;
            commonDisjointDoubles += dayDisjoint;

            if (dayCommon > 0) {
                // On this day, the teacher can still teach at most (dayTeacherEligible - minFreePerDay)
                // across ALL classes — so this single assignment cannot exceed that ceiling either.
                int teacherFreeCap = minFreePerDay > dayTeacherEligible
                        ? 0
                        : (dayTeacherEligible - minFreePerDay);
                int consecutiveCap = maxConsecutive == null
                        ? dayCommon
                        : TeacherCapacityCalculator.maxAssignableWithConsecutiveLimit(
                                dpSlots, maxConsecutive, breakResetsConsecutive);
                int dayMax = Math.max(0, Math.min(
                        Math.min(dayCommon, teacherPolicy.maxDailyPeriods()),
                        Math.min(teacherFreeCap, consecutiveCap)));
                maxAssignableWeekly += dayMax;
            }
        }

        maxAssignableWeekly = Math.min(maxAssignableWeekly, teacherPolicy.maxWeeklyPeriods());
        return new IntersectionResult(
                commonSlots,
                commonAdjacentPairs,
                commonDisjointDoubles,
                Math.max(0, maxAssignableWeekly),
                List.of()
        );
    }

    /**
     * Checks necessary assignment-level feasibility for an effective curriculum requirement
     * against a precomputed teacher-class {@link IntersectionResult}.
     */
    public static List<FeasibilityDiagnostic> checkRequirement(
            IntersectionResult intersection,
            int requiredWeeklyPeriods,
            int requiredDoubleBlocks,
            Integer maxConsecutivePeriods
    ) {
        List<FeasibilityDiagnostic> diags = new ArrayList<>();
        if (requiredWeeklyPeriods <= 0) {
            return diags;
        }
        if (intersection.commonAvailableSlots() == 0) {
            diags.add(new FeasibilityDiagnostic(
                    "NO_COMMON_SLOTS",
                    "Teacher and class section share zero common available teaching slots.",
                    true
            ));
            return diags;
        }
        if (requiredWeeklyPeriods > intersection.commonAvailableSlots()) {
            diags.add(new FeasibilityDiagnostic(
                    "INSUFFICIENT_COMMON_SLOTS",
                    "Required weekly periods (" + requiredWeeklyPeriods
                            + ") exceed common available teaching slots ("
                            + intersection.commonAvailableSlots() + ").",
                    true
            ));
        } else if (requiredWeeklyPeriods > intersection.maxAssignableInCommonSlots()) {
            diags.add(new FeasibilityDiagnostic(
                    "COMMON_CAPACITY_EXCEEDED",
                    "Required weekly periods (" + requiredWeeklyPeriods
                            + ") exceed maximum assignable periods (" + intersection.maxAssignableInCommonSlots()
                            + ") inside common slots under teacher daily/free/consecutive limits.",
                    true
            ));
        }
        if (requiredDoubleBlocks > 0) {
            if (maxConsecutivePeriods != null && maxConsecutivePeriods < 2) {
                diags.add(new FeasibilityDiagnostic(
                        "DOUBLE_BLOCK_EXCEEDS_MAX_CONSECUTIVE",
                        "Subject requires " + requiredDoubleBlocks
                                + " mandatory double block(s), but teacher maxConsecutivePeriods is "
                                + maxConsecutivePeriods + ".",
                        true
                ));
            } else if (requiredDoubleBlocks > intersection.commonMaxDisjointDoubleBlocks()) {
                diags.add(new FeasibilityDiagnostic(
                        "INSUFFICIENT_COMMON_DOUBLE_BLOCKS",
                        "Subject requires " + requiredDoubleBlocks
                                + " mandatory double block(s), exceeding common disjoint adjacent pair capacity ("
                                + intersection.commonMaxDisjointDoubleBlocks() + ").",
                        true
                ));
            }
        }
        return diags;
    }

    /**
     * Convenience helper building {@link DayMaskInput}s from shared pre-loaded calendar/mask maps.
     */
    public static List<DayMaskInput> buildDayMasks(
            List<CalendarDayInput> days,
            Map<UUID, PreferenceType> teacherDayPrefs,
            Map<UUID, PreferenceType> teacherSlotPrefs,
            Map<UUID, String> classDayReasons,
            Map<UUID, String> classSlotReasons
    ) {
        List<DayMaskInput> out = new ArrayList<>(days.size());
        for (CalendarDayInput d : days) {
            List<SlotMaskInput> slots = new ArrayList<>(d.slots().size());
            for (CalendarSlotInput s : d.slots()) {
                AvailabilityState tState = TeacherCapacityCalculator.resolveFromMaps(
                        d.dayId(), s.slotId(), teacherDayPrefs, teacherSlotPrefs);
                boolean cUnavail = ClassCapacityCalculator.isEffectivelyUnavailable(
                        d.dayId(), s.slotId(), classDayReasons, classSlotReasons);
                slots.add(new SlotMaskInput(s.sequenceNo(), s.breakGroupNo(), s.slotType(), tState, cUnavail));
            }
            out.add(new DayMaskInput(d.dayOfWeek(), d.workingDay(), slots));
        }
        return out;
    }

    public record CalendarSlotInput(UUID slotId, int sequenceNo, int breakGroupNo, SlotType slotType) {
    }

    public record CalendarDayInput(UUID dayId, int dayOfWeek, boolean workingDay, List<CalendarSlotInput> slots) {
    }

    public record SlotMaskInput(
            int sequenceNo,
            int breakGroupNo,
            SlotType slotType,
            AvailabilityState teacherState,
            boolean classUnavailable
    ) {
    }

    public record DayMaskInput(int dayOfWeek, boolean workingDay, List<SlotMaskInput> slots) {
    }

    public record FeasibilityDiagnostic(String code, String message, boolean blocking) {
    }

    public record IntersectionResult(
            int commonAvailableSlots,
            int commonAdjacentPairs,
            int commonMaxDisjointDoubleBlocks,
            int maxAssignableInCommonSlots,
            List<FeasibilityDiagnostic> diagnostics
    ) {
    }
}
