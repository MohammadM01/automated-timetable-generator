package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import io.github.mohammadm01.ismtimetables.audit.application.AuditCommand;
import io.github.mohammadm01.ismtimetables.audit.application.AuditService;
import io.github.mohammadm01.ismtimetables.audit.domain.AuditOutcome;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.ClassAvailabilityGridDayDto;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.ClassAvailabilityGridSlotDto;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.ClassCapacityResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.ClassUnavailabilityResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.ClassUnavailableDayDto;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.ClassUnavailableSlotDto;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.ReplaceClassUnavailabilityRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.VersionedResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.AcademicStructureOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AcademicStructureRules;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AcademicYearStatus;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.ClassCapacityCalculator.CapacityResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SlotType;
import io.github.mohammadm01.ismtimetables.shared.error.ApiException;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manages sparse slot-level and durable whole-day class unavailability restrictions
 * plus pure linear capacity calculation.
 * <p>
 * Redundant slot restrictions inside an already blocked whole day are rejected cleanly
 * with {@code 422 REDUNDANT_SLOT_UNAVAILABLE} for unambiguous state.
 * <p>
 * Global lock order: {@code schools} → {@code academic_years} → {@code standards} → {@code class_sections}.
 */
@Service
class ClassAvailabilityService implements AcademicStructureOperations.ClassAvailability {

    private final SchoolRepository schoolRepository;
    private final AcademicYearRepository yearRepository;
    private final StandardRepository standardRepository;
    private final ClassSectionRepository classSectionRepository;
    private final WorkingDayLayoutRepository dayLayoutRepository;
    private final TimeSlotRepository timeSlotRepository;
    private final ClassSlotUnavailabilityRepository unavailabilityRepository;
    private final AuditService auditService;
    private final EntityManager entityManager;
    private final Clock clock;

    ClassAvailabilityService(
            SchoolRepository schoolRepository,
            AcademicYearRepository yearRepository,
            StandardRepository standardRepository,
            ClassSectionRepository classSectionRepository,
            WorkingDayLayoutRepository dayLayoutRepository,
            TimeSlotRepository timeSlotRepository,
            ClassSlotUnavailabilityRepository unavailabilityRepository,
            AuditService auditService,
            EntityManager entityManager,
            Clock clock
    ) {
        this.schoolRepository = schoolRepository;
        this.yearRepository = yearRepository;
        this.standardRepository = standardRepository;
        this.classSectionRepository = classSectionRepository;
        this.dayLayoutRepository = dayLayoutRepository;
        this.timeSlotRepository = timeSlotRepository;
        this.unavailabilityRepository = unavailabilityRepository;
        this.auditService = auditService;
        this.entityManager = entityManager;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public VersionedResult<ClassUnavailabilityResponse> getUnavailability(
            AuthorizedSchool auth,
            UUID yearId,
            UUID classSectionId
    ) {
        SchoolEntity school = schoolRepository.findById(auth.schoolId()).orElseThrow(ClassAvailabilityService::notFound);
        AcademicYearEntity year = yearRepository.findBySchoolIdAndId(auth.schoolId(), yearId)
                .orElseThrow(ClassAvailabilityService::notFound);
        ClassSectionEntity section = classSectionRepository.findBySchoolIdAndAcademicYearIdAndId(
                        auth.schoolId(), yearId, classSectionId)
                .orElseThrow(ClassAvailabilityService::notFound);
        return buildResult(school, year, section);
    }

    @Override
    @Transactional
    public VersionedResult<ClassUnavailabilityResponse> replaceUnavailability(
            AuthorizedSchool auth,
            UUID yearId,
            UUID classSectionId,
            String ifMatch,
            ReplaceClassUnavailabilityRequest request
    ) {
        SchoolEntity school = schoolRepository.findByIdForUpdate(auth.schoolId())
                .orElseThrow(ClassAvailabilityService::notFound);
        AcademicYearEntity year = yearRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), yearId)
                .orElseThrow(ClassAvailabilityService::notFound);
        ClassSectionEntity probe = classSectionRepository.findBySchoolIdAndAcademicYearIdAndId(
                        auth.schoolId(), yearId, classSectionId)
                .orElseThrow(ClassAvailabilityService::notFound);
        standardRepository.findBySchoolIdAndAcademicYearIdAndIdForUpdate(
                        auth.schoolId(), yearId, probe.getStandardId())
                .orElseThrow(ClassAvailabilityService::notFound);
        ClassSectionEntity section = classSectionRepository.findBySchoolIdAndAcademicYearIdAndIdForUpdate(
                        auth.schoolId(), yearId, classSectionId)
                .orElseThrow(ClassAvailabilityService::notFound);

        IfMatchValidator.requireMatches(
                ifMatch,
                IfMatchValidator.classAvailabilityEtag(section.getAvailabilityRevision(), year.getCalendarRevision())
        );

        if (year.getStatus() == AcademicYearStatus.ARCHIVED) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "ARCHIVED_ACADEMIC_YEAR",
                    "Cannot modify class availability for an archived academic year."
            );
        }

        List<WorkingDayLayoutEntity> days =
                dayLayoutRepository.findBySchoolIdAndAcademicYearIdOrderByDayOfWeekAsc(auth.schoolId(), yearId);
        List<TimeSlotEntity> slots =
                timeSlotRepository.findBySchoolIdAndAcademicYearIdOrderByWorkingDayLayoutIdAscSequenceNoAsc(
                        auth.schoolId(), yearId);

        Map<Integer, WorkingDayLayoutEntity> dayByDow = days.stream()
                .collect(Collectors.toMap(WorkingDayLayoutEntity::getDayOfWeek, d -> d));
        Map<UUID, TimeSlotEntity> slotById = slots.stream()
                .collect(Collectors.toMap(TimeSlotEntity::getId, s -> s));

        List<ClassUnavailableDayDto> dayDtos = request.unavailableDays() == null ? List.of() : request.unavailableDays();
        List<ClassUnavailableSlotDto> slotDtos = request.unavailableSlots() == null ? List.of() : request.unavailableSlots();

        // Validate whole-day restrictions
        Map<UUID, String> desiredDays = new HashMap<>();
        Set<Integer> seenDows = new HashSet<>();
        for (ClassUnavailableDayDto dd : dayDtos) {
            if (!seenDows.add(dd.dayOfWeek())) {
                throw validation("unavailableDays", "DUPLICATE_DAY_RESTRICTION",
                        "Duplicate whole-day restriction supplied for dayOfWeek=" + dd.dayOfWeek() + ".");
            }
            WorkingDayLayoutEntity day = dayByDow.get(dd.dayOfWeek());
            if (day == null) {
                throw validation("unavailableDays", "UNKNOWN_CALENDAR_DAY",
                        "dayOfWeek=" + dd.dayOfWeek() + " is not configured on this academic year's calendar.");
            }
            if (!day.isWorkingDay()) {
                throw validation("unavailableDays", "CLOSED_WORKING_DAY",
                        "dayOfWeek=" + dd.dayOfWeek() + " is already marked non-working on the school calendar.");
            }
            desiredDays.put(day.getId(), blankToNull(dd.reason()));
        }

        // Validate slot-level restrictions
        Map<UUID, String> desiredSlots = new HashMap<>();
        for (ClassUnavailableSlotDto sd : slotDtos) {
            if (desiredSlots.containsKey(sd.timeSlotId())) {
                throw validation("unavailableSlots", "DUPLICATE_SLOT_RESTRICTION",
                        "Duplicate restriction supplied for timeSlotId=" + sd.timeSlotId() + ".");
            }
            TimeSlotEntity slot = slotById.get(sd.timeSlotId());
            if (slot == null) {
                throw notFound();
            }
            if (slot.getSlotType() != SlotType.TEACHING) {
                throw validation("unavailableSlots", "NON_TEACHING_SLOT_RESTRICTION",
                        "Class restrictions can only target TEACHING slots (not " + slot.getSlotType() + ").");
            }
            if (desiredDays.containsKey(slot.getWorkingDayLayoutId())) {
                throw validation("unavailableSlots", "REDUNDANT_SLOT_UNAVAILABLE",
                        "Slot restriction is redundant because its entire day is already marked unavailable.");
            }
            desiredSlots.put(sd.timeSlotId(), blankToNull(sd.reason()));
        }

        List<ClassSlotUnavailabilityEntity> existing =
                unavailabilityRepository.findBySchoolIdAndAcademicYearIdAndClassSectionId(
                        auth.schoolId(), yearId, section.getId());

        Map<UUID, ClassSlotUnavailabilityEntity> exByDay = new HashMap<>();
        Map<UUID, ClassSlotUnavailabilityEntity> exBySlot = new HashMap<>();
        for (ClassSlotUnavailabilityEntity e : existing) {
            if (e.getWorkingDayLayoutId() != null) {
                exByDay.put(e.getWorkingDayLayoutId(), e);
            } else if (e.getTimeSlotId() != null) {
                exBySlot.put(e.getTimeSlotId(), e);
            }
        }

        if (isIdentical(exByDay, exBySlot, desiredDays, desiredSlots)) {
            return buildResult(school, year, section);
        }

        Instant now = Instant.now(clock);

        // Delete cleared rows
        List<ClassSlotUnavailabilityEntity> toDelete = new ArrayList<>();
        for (Map.Entry<UUID, ClassSlotUnavailabilityEntity> e : exByDay.entrySet()) {
            if (!desiredDays.containsKey(e.getKey())) {
                toDelete.add(e.getValue());
            }
        }
        for (Map.Entry<UUID, ClassSlotUnavailabilityEntity> e : exBySlot.entrySet()) {
            if (!desiredSlots.containsKey(e.getKey())) {
                toDelete.add(e.getValue());
            }
        }
        if (!toDelete.isEmpty()) {
            unavailabilityRepository.deleteAll(toDelete);
            entityManager.flush();
        }

        // Upsert whole-day restrictions
        for (Map.Entry<UUID, String> e : desiredDays.entrySet()) {
            ClassSlotUnavailabilityEntity cur = exByDay.get(e.getKey());
            if (cur == null) {
                unavailabilityRepository.save(new ClassSlotUnavailabilityEntity(
                        auth.schoolId(), yearId, section.getId(), null, e.getKey(), e.getValue(), now));
            } else {
                cur.updateReason(e.getValue());
                unavailabilityRepository.save(cur);
            }
        }

        // Upsert slot restrictions
        for (Map.Entry<UUID, String> e : desiredSlots.entrySet()) {
            ClassSlotUnavailabilityEntity cur = exBySlot.get(e.getKey());
            if (cur == null) {
                unavailabilityRepository.save(new ClassSlotUnavailabilityEntity(
                        auth.schoolId(), yearId, section.getId(), e.getKey(), null, e.getValue(), now));
            } else {
                cur.updateReason(e.getValue());
                unavailabilityRepository.save(cur);
            }
        }
        entityManager.flush();

        section.bumpAvailabilityRevision(now);
        section = classSectionRepository.saveAndFlush(section);
        school.bumpSchedulingConfigRevision(now);
        school = schoolRepository.saveAndFlush(school);

        auditService.record(new AuditCommand(
                auth.schoolId(),
                auth.userId(),
                "CLASS_AVAILABILITY_UPDATED",
                "class_section",
                section.getId(),
                AuditOutcome.SUCCESS,
                Map.of(
                        "academicYearId", yearId.toString(),
                        "availabilityRevision", section.getAvailabilityRevision(),
                        "schedulingConfigRevision", school.getSchedulingConfigRevision(),
                        "blockedDays", desiredDays.size(),
                        "blockedSlots", desiredSlots.size()
                )
        ));

        return buildResult(school, year, section);
    }

    @Override
    @Transactional(readOnly = true)
    public ClassCapacityResponse getCapacity(AuthorizedSchool auth, UUID yearId, UUID classSectionId) {
        AcademicYearEntity year = yearRepository.findBySchoolIdAndId(auth.schoolId(), yearId)
                .orElseThrow(ClassAvailabilityService::notFound);
        ClassSectionEntity section = classSectionRepository.findBySchoolIdAndAcademicYearIdAndId(
                        auth.schoolId(), yearId, classSectionId)
                .orElseThrow(ClassAvailabilityService::notFound);
        StandardEntity standard = standardRepository.findBySchoolIdAndAcademicYearIdAndId(
                        auth.schoolId(), yearId, section.getStandardId())
                .orElseThrow(ClassAvailabilityService::notFound);

        List<WorkingDayLayoutEntity> days =
                dayLayoutRepository.findBySchoolIdAndAcademicYearIdOrderByDayOfWeekAsc(auth.schoolId(), yearId);
        List<TimeSlotEntity> slots =
                timeSlotRepository.findBySchoolIdAndAcademicYearIdOrderByWorkingDayLayoutIdAscSequenceNoAsc(
                        auth.schoolId(), yearId);
        List<ClassSlotUnavailabilityEntity> unavails =
                unavailabilityRepository.findBySchoolIdAndAcademicYearIdAndClassSectionId(
                        auth.schoolId(), yearId, classSectionId);

        CapacityResult cap = ClassCapacityAssembler.evaluate(days, slots, unavails);
        return new ClassCapacityResponse(
                section.getId(),
                AcademicStructureRules.formatClassDisplayLabel(standard.getName(), section.getDivisionLabel()),
                year.getId(),
                year.getCalendarRevision(),
                section.getAvailabilityRevision(),
                cap.totalTeachingPeriods(),
                cap.totalUnavailablePeriods(),
                cap.effectiveAvailablePeriods(),
                cap.maxConsecutiveBlockLength(),
                cap.totalAdjacentTeachingPairs(),
                cap.totalMaxDisjointDoubleBlocks(),
                "MODULE_NOT_IMPLEMENTED",
                cap.dailyBreakdowns()
        );
    }

    private VersionedResult<ClassUnavailabilityResponse> buildResult(
            SchoolEntity school,
            AcademicYearEntity year,
            ClassSectionEntity section
    ) {
        List<WorkingDayLayoutEntity> days =
                dayLayoutRepository.findBySchoolIdAndAcademicYearIdOrderByDayOfWeekAsc(school.getId(), year.getId());
        List<TimeSlotEntity> slots =
                timeSlotRepository.findBySchoolIdAndAcademicYearIdOrderByWorkingDayLayoutIdAscSequenceNoAsc(
                        school.getId(), year.getId());
        List<ClassSlotUnavailabilityEntity> rows =
                unavailabilityRepository.findBySchoolIdAndAcademicYearIdAndClassSectionId(
                        school.getId(), year.getId(), section.getId());

        Map<UUID, WorkingDayLayoutEntity> dayById = days.stream()
                .collect(Collectors.toMap(WorkingDayLayoutEntity::getId, d -> d));
        Map<UUID, String> dayReasons = new HashMap<>();
        Map<UUID, String> slotReasons = new HashMap<>();
        Set<UUID> blockedDayIds = new HashSet<>();
        Set<UUID> blockedSlotIds = new HashSet<>();
        List<ClassUnavailableDayDto> dayDtos = new ArrayList<>();
        List<ClassUnavailableSlotDto> slotDtos = new ArrayList<>();

        for (ClassSlotUnavailabilityEntity r : rows) {
            if (r.getWorkingDayLayoutId() != null) {
                blockedDayIds.add(r.getWorkingDayLayoutId());
                dayReasons.put(r.getWorkingDayLayoutId(), r.getReason());
                WorkingDayLayoutEntity d = dayById.get(r.getWorkingDayLayoutId());
                if (d != null) {
                    dayDtos.add(new ClassUnavailableDayDto(d.getDayOfWeek(), r.getReason()));
                }
            } else if (r.getTimeSlotId() != null) {
                blockedSlotIds.add(r.getTimeSlotId());
                slotReasons.put(r.getTimeSlotId(), r.getReason());
                slotDtos.add(new ClassUnavailableSlotDto(r.getTimeSlotId(), r.getReason()));
            }
        }
        dayDtos.sort(Comparator.comparingInt(ClassUnavailableDayDto::dayOfWeek));
        slotDtos.sort(Comparator.comparing(s -> s.timeSlotId().toString()));

        Map<UUID, List<TimeSlotEntity>> slotsByDay = slots.stream()
                .collect(Collectors.groupingBy(TimeSlotEntity::getWorkingDayLayoutId));

        List<ClassAvailabilityGridDayDto> grid = new ArrayList<>(days.size());
        for (WorkingDayLayoutEntity day : days) {
            boolean dayBlocked = blockedDayIds.contains(day.getId());
            String dayReason = dayReasons.get(day.getId());
            List<ClassAvailabilityGridSlotDto> gridSlots = slotsByDay.getOrDefault(day.getId(), List.of()).stream()
                    .sorted(Comparator.comparingInt(TimeSlotEntity::getSequenceNo))
                    .map(s -> {
                        boolean unavail = s.getSlotType() != SlotType.TEACHING
                                || dayBlocked
                                || blockedSlotIds.contains(s.getId());
                        String reason = blockedSlotIds.contains(s.getId()) ? slotReasons.get(s.getId())
                                : (dayBlocked ? dayReason : null);
                        return new ClassAvailabilityGridSlotDto(
                                s.getId(), s.getSequenceNo(), s.getTeachingSequenceNo(), s.getBreakGroupNo(),
                                s.getSlotType(), s.getLabel(),
                                CalendarValidator.formatTime(s.getStartTime()),
                                CalendarValidator.formatTime(s.getEndTime()),
                                unavail, reason
                        );
                    })
                    .toList();
            grid.add(new ClassAvailabilityGridDayDto(
                    day.getDayOfWeek(), day.isWorkingDay(), dayBlocked, dayReason, gridSlots));
        }

        return new VersionedResult<>(
                new ClassUnavailabilityResponse(
                        section.getId(),
                        year.getId(),
                        year.getCalendarRevision(),
                        section.getAvailabilityRevision(),
                        school.getSchedulingConfigRevision(),
                        dayDtos,
                        slotDtos,
                        grid
                ),
                IfMatchValidator.classAvailabilityEtag(section.getAvailabilityRevision(), year.getCalendarRevision())
        );
    }

    private static boolean isIdentical(
            Map<UUID, ClassSlotUnavailabilityEntity> exDay,
            Map<UUID, ClassSlotUnavailabilityEntity> exSlot,
            Map<UUID, String> inDay,
            Map<UUID, String> inSlot
    ) {
        if (exDay.size() != inDay.size() || exSlot.size() != inSlot.size()) {
            return false;
        }
        for (Map.Entry<UUID, String> e : inDay.entrySet()) {
            ClassSlotUnavailabilityEntity cur = exDay.get(e.getKey());
            if (cur == null || !Objects.equals(cur.getReason(), e.getValue())) {
                return false;
            }
        }
        for (Map.Entry<UUID, String> e : inSlot.entrySet()) {
            ClassSlotUnavailabilityEntity cur = exSlot.get(e.getKey());
            if (cur == null || !Objects.equals(cur.getReason(), e.getValue())) {
                return false;
            }
        }
        return true;
    }

    private static String blankToNull(String raw) {
        if (raw == null) {
            return null;
        }
        String t = raw.trim();
        return t.isEmpty() ? null : t;
    }

    private static ApiException validation(String field, String code, String message) {
        return new ApiException(
                HttpStatus.UNPROCESSABLE_ENTITY,
                "VALIDATION_FAILED",
                message,
                List.of(new ApiException.FieldViolation(field, code, message))
        );
    }

    private static ApiException notFound() {
        return new ApiException(
                HttpStatus.NOT_FOUND,
                "RESOURCE_NOT_FOUND",
                "The requested resource was not found."
        );
    }
}
