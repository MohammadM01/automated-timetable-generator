package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AvailabilityState;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.PreferenceType;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeacherCapacityCalculator;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeacherCapacityCalculator.CapacityResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeacherCapacityCalculator.DayInput;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeacherCapacityCalculator.PolicyInput;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeacherCapacityCalculator.SlotInput;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Translates persisted calendar layouts and sparse teacher preferences into inputs
 * for the pure {@link TeacherCapacityCalculator}.
 */
final class TeacherCapacityAssembler {

    private TeacherCapacityAssembler() {
    }

    static CapacityResult evaluate(
            List<WorkingDayLayoutEntity> days,
            List<TimeSlotEntity> slots,
            List<TeacherSlotPreferenceEntity> prefs,
            PolicyInput policy,
            boolean breakResetsConsecutive
    ) {
        Map<UUID, PreferenceType> dayPrefMap = new HashMap<>();
        Map<UUID, PreferenceType> slotPrefMap = new HashMap<>();
        for (TeacherSlotPreferenceEntity p : prefs) {
            if (p.getWorkingDayLayoutId() != null) {
                dayPrefMap.put(p.getWorkingDayLayoutId(), p.getPreferenceType());
            } else if (p.getTimeSlotId() != null) {
                slotPrefMap.put(p.getTimeSlotId(), p.getPreferenceType());
            }
        }

        Map<UUID, List<TimeSlotEntity>> slotsByDay = slots.stream()
                .collect(Collectors.groupingBy(TimeSlotEntity::getWorkingDayLayoutId));

        List<DayInput> dayInputs = new ArrayList<>(days.size());
        for (WorkingDayLayoutEntity day : days) {
            List<SlotInput> slotInputs = slotsByDay.getOrDefault(day.getId(), List.of()).stream()
                    .sorted(Comparator.comparingInt(TimeSlotEntity::getSequenceNo))
                    .map(s -> {
                        AvailabilityState state = TeacherCapacityCalculator.resolveFromMaps(
                                day.getId(), s.getId(), dayPrefMap, slotPrefMap);
                        return new SlotInput(s.getSequenceNo(), s.getSlotType(), state);
                    })
                    .toList();
            dayInputs.add(new DayInput(day.getDayOfWeek(), day.isWorkingDay(), slotInputs));
        }

        return TeacherCapacityCalculator.calculate(dayInputs, policy, breakResetsConsecutive);
    }

    static PolicyInput toPolicyInput(TeacherWorkloadPolicyEntity entity) {
        return toPolicyInput(entity, null);
    }

    static PolicyInput toPolicyInput(TeacherWorkloadPolicyEntity entity, Integer schoolDefaultMaxConsecutive) {
        Integer effectiveMaxConsec = entity.getMaxConsecutivePeriods() != null
                ? entity.getMaxConsecutivePeriods()
                : schoolDefaultMaxConsecutive;
        return new PolicyInput(
                entity.isTeachingEnabled(),
                entity.getMaxDailyPeriods(),
                entity.getMaxWeeklyPeriods(),
                entity.getExactWeeklyTarget(),
                entity.getPreferredWeeklyTarget(),
                entity.getMinFreePeriodsPerDay(),
                entity.getMinFreePeriodsPerWeek(),
                effectiveMaxConsec
        );
    }
}
