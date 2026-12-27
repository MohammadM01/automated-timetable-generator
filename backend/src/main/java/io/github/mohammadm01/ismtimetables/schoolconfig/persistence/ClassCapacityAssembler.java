package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import io.github.mohammadm01.ismtimetables.schoolconfig.domain.ClassCapacityCalculator;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.ClassCapacityCalculator.CapacityResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.ClassCapacityCalculator.DayInput;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.ClassCapacityCalculator.SlotInput;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Translates persisted calendar layouts, slots, and sparse class unavailability rows
 * into pure {@link ClassCapacityCalculator} inputs.
 */
final class ClassCapacityAssembler {

    private ClassCapacityAssembler() {
    }

    static CapacityResult evaluate(
            List<WorkingDayLayoutEntity> days,
            List<TimeSlotEntity> slots,
            List<ClassSlotUnavailabilityEntity> unavailabilities
    ) {
        Map<UUID, String> dayReasons = new HashMap<>();
        Map<UUID, String> slotReasons = new HashMap<>();
        for (ClassSlotUnavailabilityEntity u : unavailabilities) {
            if (u.getWorkingDayLayoutId() != null) {
                dayReasons.put(u.getWorkingDayLayoutId(), u.getReason() != null ? u.getReason() : "");
            } else if (u.getTimeSlotId() != null) {
                slotReasons.put(u.getTimeSlotId(), u.getReason() != null ? u.getReason() : "");
            }
        }

        Map<UUID, List<TimeSlotEntity>> slotsByDay = slots.stream()
                .collect(Collectors.groupingBy(TimeSlotEntity::getWorkingDayLayoutId));

        List<DayInput> dayInputs = new ArrayList<>(days.size());
        for (WorkingDayLayoutEntity d : days) {
            List<SlotInput> slotInputs = slotsByDay.getOrDefault(d.getId(), List.of()).stream()
                    .sorted(Comparator.comparingInt(TimeSlotEntity::getSequenceNo))
                    .map(s -> new SlotInput(
                            s.getSequenceNo(),
                            s.getBreakGroupNo(),
                            s.getSlotType(),
                            ClassCapacityCalculator.isEffectivelyUnavailable(
                                    d.getId(), s.getId(), dayReasons, slotReasons)
                    ))
                    .toList();
            dayInputs.add(new DayInput(d.getDayOfWeek(), d.isWorkingDay(), slotInputs));
        }

        return ClassCapacityCalculator.calculate(dayInputs);
    }
}
