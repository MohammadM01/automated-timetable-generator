package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.CalendarTimeSlotDto;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.ReplaceCalendarRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.WorkingDayLayoutDto;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SlotType;
import io.github.mohammadm01.ismtimetables.shared.error.ApiException;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;

/**
 * Pure deterministic validator and metadata deriver for flexible weekly school calendars.
 * <p>
 * Derives {@code teachingSequenceNo} and {@code breakGroupNo} strictly on the server:
 * <ul>
 *   <li>Every non-{@code TEACHING} slot ({@code RECESS}, {@code LUNCH}, {@code ASSEMBLY}, {@code BLOCKED})
 *       forces a break-group increment before the next teaching slot.</li>
 *   <li>Any unmodeled clock-time gap between adjacent slots ({@code curr.startTime != prev.endTime})
 *       ALSO forces a break-group increment so separated teaching periods are never treated as contiguous.</li>
 *   <li>Accepts {@code HH:mm} or {@code HH:mm:ss} strictly (zero silent truncation).</li>
 * </ul>
 */
final class CalendarValidator {

    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter HH_MM_SS = DateTimeFormatter.ofPattern("HH:mm:ss");

    private CalendarValidator() {
    }

    static List<ValidatedDay> validateAndDerive(ReplaceCalendarRequest request) {
        if (request == null || request.days() == null) {
            throw invalidCalendar("days", "INVALID_CALENDAR", "Calendar days are required.");
        }

        Set<Integer> seenDays = new HashSet<>();
        Set<UUID> seenSlotIds = new HashSet<>();
        List<ValidatedDay> result = new ArrayList<>();

        for (WorkingDayLayoutDto day : request.days()) {
            int dow = day.dayOfWeek();
            if (!seenDays.add(dow)) {
                throw invalidCalendar("days", "DUPLICATE_WEEKDAY",
                        "Duplicate configuration supplied for dayOfWeek=" + dow + ".");
            }

            boolean working = Boolean.TRUE.equals(day.isWorkingDay());
            List<CalendarTimeSlotDto> rawSlots = day.slots() == null ? List.of() : day.slots();

            if (!working && !rawSlots.isEmpty()) {
                throw invalidCalendar("days[" + dow + "].slots", "NON_WORKING_DAY_HAS_SLOTS",
                        "Non-working day " + dow + " must not contain time slots.");
            }

            if (!working) {
                result.add(new ValidatedDay(dow, false, 0, List.of()));
                continue;
            }

            List<ParsedSlot> parsed = parseAndCheckDay(dow, rawSlots, seenSlotIds);
            List<ValidatedSlot> derived = deriveSequencesAndBreakGroups(parsed);
            int teachingCount = (int) derived.stream().filter(s -> s.slotType() == SlotType.TEACHING).count();
            result.add(new ValidatedDay(dow, true, teachingCount, derived));
        }

        result.sort(Comparator.comparingInt(ValidatedDay::dayOfWeek));
        return result;
    }

    private static List<ParsedSlot> parseAndCheckDay(
            int dow,
            List<CalendarTimeSlotDto> rawSlots,
            Set<UUID> seenSlotIds
    ) {
        Set<Integer> seenSeq = new HashSet<>();
        List<ParsedSlot> parsed = new ArrayList<>(rawSlots.size());

        for (int i = 0; i < rawSlots.size(); i++) {
            CalendarTimeSlotDto s = rawSlots.get(i);
            String field = "days[" + dow + "].slots[" + i + "]";

            if (s.id() != null && !seenSlotIds.add(s.id())) {
                throw invalidCalendar(field + ".id", "DUPLICATE_SLOT_ID",
                        "Duplicate slot identifier supplied in calendar payload.");
            }
            if (!seenSeq.add(s.sequenceNo())) {
                throw invalidCalendar(field + ".sequenceNo", "DUPLICATE_SEQUENCE",
                        "Duplicate sequenceNo " + s.sequenceNo() + " on dayOfWeek=" + dow + ".");
            }

            LocalTime start = parseStrictTime(s.startTime(), field + ".startTime");
            LocalTime end = parseStrictTime(s.endTime(), field + ".endTime");
            if (!start.isBefore(end)) {
                throw invalidCalendar(field, "INVALID_PERIOD_DURATION",
                        "startTime must precede endTime (no zero/negative duration or midnight crossing).");
            }

            String label = s.label() == null ? "" : s.label().trim();
            if (label.isEmpty()) {
                throw invalidCalendar(field + ".label", "INVALID_LABEL", "Slot label must not be blank.");
            }

            parsed.add(new ParsedSlot(s.id(), s.sequenceNo(), s.slotType(), label, start, end));
        }

        // Verify chronological ordering matches sequenceNo AND check half-open [start, end) overlaps
        parsed.sort(Comparator.comparingInt(ParsedSlot::sequenceNo));
        List<ParsedSlot> byTime = new ArrayList<>(parsed);
        byTime.sort(Comparator.comparing(ParsedSlot::startTime).thenComparing(ParsedSlot::endTime));

        for (int i = 1; i < byTime.size(); i++) {
            ParsedSlot prev = byTime.get(i - 1);
            ParsedSlot curr = byTime.get(i);
            if (curr.startTime().isBefore(prev.endTime())) {
                throw invalidCalendar(
                        "days[" + dow + "].slots",
                        "OVERLAPPING_TIME_SLOTS",
                        "Time slots '" + prev.label() + "' and '" + curr.label()
                                + "' overlap on dayOfWeek=" + dow + "."
                );
            }
        }

        for (int i = 0; i < parsed.size(); i++) {
            if (!parsed.get(i).startTime().equals(byTime.get(i).startTime())) {
                throw invalidCalendar(
                        "days[" + dow + "].slots",
                        "SLOT_ORDER_MISMATCH",
                        "Slot sequenceNo ordering must match chronological time ordering on dayOfWeek=" + dow + "."
                );
            }
        }

        return parsed;
    }

    private static List<ValidatedSlot> deriveSequencesAndBreakGroups(List<ParsedSlot> orderedSlots) {
        List<ValidatedSlot> out = new ArrayList<>(orderedSlots.size());
        int teachingSeq = 0;
        int breakGroup = 1;
        boolean sawBreakSinceTeaching = false;
        LocalTime prevEndTime = null;
        boolean prevWasTeaching = false;

        for (ParsedSlot s : orderedSlots) {
            boolean hasGap = prevEndTime != null && !s.startTime().equals(prevEndTime);

            if (s.slotType() == SlotType.TEACHING) {
                teachingSeq++;
                if (prevWasTeaching && (hasGap || sawBreakSinceTeaching)) {
                    breakGroup++;
                } else if (!prevWasTeaching && sawBreakSinceTeaching && teachingSeq > 1) {
                    breakGroup++;
                }
                out.add(new ValidatedSlot(
                        s.id(), s.sequenceNo(), teachingSeq, breakGroup,
                        s.slotType(), s.label(), s.startTime(), s.endTime()
                ));
                sawBreakSinceTeaching = false;
                prevWasTeaching = true;
            } else {
                sawBreakSinceTeaching = true;
                prevWasTeaching = false;
                out.add(new ValidatedSlot(
                        s.id(), s.sequenceNo(), null, breakGroup,
                        s.slotType(), s.label(), s.startTime(), s.endTime()
                ));
            }
            prevEndTime = s.endTime();
        }
        return out;
    }

    static LocalTime parseStrictTime(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            throw invalidCalendar(field, "INVALID_TIME", "Time value is required (HH:mm or HH:mm:ss).");
        }
        String trimmed = raw.trim();
        try {
            if (trimmed.matches("^\\d{2}:\\d{2}$")) {
                return LocalTime.parse(trimmed, HH_MM);
            }
            if (trimmed.matches("^\\d{2}:\\d{2}:\\d{2}$")) {
                return LocalTime.parse(trimmed, HH_MM_SS);
            }
        } catch (DateTimeParseException ignored) {
            // Fall through to structured 422 error below
        }
        throw invalidCalendar(field, "INVALID_TIME", "Time must use strict 24-hour HH:mm or HH:mm:ss format.");
    }

    static String formatTime(LocalTime time) {
        return time.getSecond() == 0 ? time.format(HH_MM) : time.format(HH_MM_SS);
    }

    private static ApiException invalidCalendar(String field, String code, String message) {
        return new ApiException(
                HttpStatus.UNPROCESSABLE_ENTITY,
                "VALIDATION_FAILED",
                message,
                List.of(new ApiException.FieldViolation(field, code, message))
        );
    }

    private record ParsedSlot(
            UUID id,
            int sequenceNo,
            SlotType slotType,
            String label,
            LocalTime startTime,
            LocalTime endTime
    ) {
    }

    record ValidatedSlot(
            UUID id,
            int sequenceNo,
            Integer teachingSequenceNo,
            int breakGroupNo,
            SlotType slotType,
            String label,
            LocalTime startTime,
            LocalTime endTime
    ) {
    }

    record ValidatedDay(
            int dayOfWeek,
            boolean workingDay,
            int teachingPeriodCount,
            List<ValidatedSlot> slots
    ) {
    }
}
