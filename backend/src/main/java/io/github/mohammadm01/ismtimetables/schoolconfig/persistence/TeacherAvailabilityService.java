package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import io.github.mohammadm01.ismtimetables.audit.application.AuditCommand;
import io.github.mohammadm01.ismtimetables.audit.application.AuditService;
import io.github.mohammadm01.ismtimetables.audit.domain.AuditOutcome;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.VersionedResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.AvailabilityGridDayDto;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.AvailabilityGridSlotDto;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.DayUnavailabilityDto;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.ReplaceTeacherAvailabilityRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.TeacherAvailabilityResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.TeacherSlotPreferenceDto;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.TeacherOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AcademicYearStatus;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AvailabilityState;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.PreferenceType;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SlotType;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeacherCapacityCalculator;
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
 * Manages sparse slot-level preferences and durable whole-day hard unavailability/blocks.
 * <p>
 * Global lock order: {@code schools} → {@code academic_years} → {@code teachers}.
 * Uses composite ETag {@code "avail-r{availRev}-c{calRev}"} so stale availability edits
 * against an outdated calendar are rejected with {@code 412 PRECONDITION_FAILED}.
 */
@Service
class TeacherAvailabilityService implements TeacherOperations.Availability {

    private final SchoolRepository schoolRepository;
    private final AcademicYearRepository yearRepository;
    private final TeacherRepository teacherRepository;
    private final WorkingDayLayoutRepository dayLayoutRepository;
    private final TimeSlotRepository timeSlotRepository;
    private final TeacherSlotPreferenceRepository preferenceRepository;
    private final AuditService auditService;
    private final EntityManager entityManager;
    private final Clock clock;

    TeacherAvailabilityService(
            SchoolRepository schoolRepository,
            AcademicYearRepository yearRepository,
            TeacherRepository teacherRepository,
            WorkingDayLayoutRepository dayLayoutRepository,
            TimeSlotRepository timeSlotRepository,
            TeacherSlotPreferenceRepository preferenceRepository,
            AuditService auditService,
            EntityManager entityManager,
            Clock clock
    ) {
        this.schoolRepository = schoolRepository;
        this.yearRepository = yearRepository;
        this.teacherRepository = teacherRepository;
        this.dayLayoutRepository = dayLayoutRepository;
        this.timeSlotRepository = timeSlotRepository;
        this.preferenceRepository = preferenceRepository;
        this.auditService = auditService;
        this.entityManager = entityManager;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public VersionedResult<TeacherAvailabilityResponse> getAvailability(
            AuthorizedSchool auth,
            UUID yearId,
            UUID teacherId
    ) {
        SchoolEntity school = schoolRepository.findById(auth.schoolId()).orElseThrow(TeacherAvailabilityService::notFound);
        AcademicYearEntity year = yearRepository.findBySchoolIdAndId(auth.schoolId(), yearId)
                .orElseThrow(TeacherAvailabilityService::notFound);
        TeacherEntity teacher = teacherRepository.findBySchoolIdAndId(auth.schoolId(), teacherId)
                .orElseThrow(TeacherAvailabilityService::notFound);
        return buildResult(school, year, teacher);
    }

    @Override
    @Transactional
    public VersionedResult<TeacherAvailabilityResponse> replaceAvailability(
            AuthorizedSchool auth,
            UUID yearId,
            UUID teacherId,
            String ifMatch,
            ReplaceTeacherAvailabilityRequest request
    ) {
        SchoolEntity school = schoolRepository.findByIdForUpdate(auth.schoolId())
                .orElseThrow(TeacherAvailabilityService::notFound);
        AcademicYearEntity year = yearRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), yearId)
                .orElseThrow(TeacherAvailabilityService::notFound);
        TeacherEntity teacher = teacherRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), teacherId)
                .orElseThrow(TeacherAvailabilityService::notFound);

        IfMatchValidator.requireMatches(
                ifMatch,
                IfMatchValidator.availabilityEtag(teacher.getAvailabilityRevision(), year.getCalendarRevision())
        );

        if (year.getStatus() == AcademicYearStatus.ARCHIVED) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "ARCHIVED_ACADEMIC_YEAR",
                    "Cannot modify teacher availability for an archived academic year."
            );
        }

        boolean changed = applyAvailabilityInternal(school, year, teacher,
                request.unavailableDays(), request.preferences(), true);

        if (changed) {
            auditService.record(new AuditCommand(
                    auth.schoolId(),
                    auth.userId(),
                    "TEACHER_AVAILABILITY_UPDATED",
                    "teacher",
                    teacher.getId(),
                    AuditOutcome.SUCCESS,
                    Map.of(
                            "academicYearId", year.getId().toString(),
                            "availabilityRevision", teacher.getAvailabilityRevision(),
                            "schedulingConfigRevision", school.getSchedulingConfigRevision()
                    )
            ));
        }

        return buildResult(school, year, teacher);
    }

    /**
     * Reusable transactional helper invoked by both {@link #replaceAvailability} and
     * {@code TeacherWorkloadService.upsertPrincipalProfile} (caller holds locks).
     */
    boolean applyAvailabilityInternal(
            SchoolEntity school,
            AcademicYearEntity year,
            TeacherEntity teacher,
            List<DayUnavailabilityDto> rawDayPrefs,
            List<TeacherSlotPreferenceDto> rawSlotPrefs,
            boolean bumpSchoolRevision
    ) {
        List<WorkingDayLayoutEntity> days =
                dayLayoutRepository.findBySchoolIdAndAcademicYearIdOrderByDayOfWeekAsc(school.getId(), year.getId());
        List<TimeSlotEntity> slots =
                timeSlotRepository.findBySchoolIdAndAcademicYearIdOrderByWorkingDayLayoutIdAscSequenceNoAsc(
                        school.getId(), year.getId());

        Map<Integer, WorkingDayLayoutEntity> dayByDow = days.stream()
                .collect(Collectors.toMap(WorkingDayLayoutEntity::getDayOfWeek, d -> d));
        Map<UUID, TimeSlotEntity> slotById = slots.stream()
                .collect(Collectors.toMap(TimeSlotEntity::getId, s -> s));

        List<DayUnavailabilityDto> dayPrefs = rawDayPrefs == null ? List.of() : rawDayPrefs;
        List<TeacherSlotPreferenceDto> slotPrefs = rawSlotPrefs == null ? List.of() : rawSlotPrefs;

        // Validate whole-day blocks
        Map<UUID, DayUnavailabilityDto> desiredDays = new HashMap<>();
        Set<Integer> seenDows = new HashSet<>();
        for (DayUnavailabilityDto dp : dayPrefs) {
            if (!seenDows.add(dp.dayOfWeek())) {
                throw validation("unavailableDays", "DUPLICATE_DAY_PREFERENCE",
                        "Duplicate whole-day preference supplied for dayOfWeek=" + dp.dayOfWeek() + ".");
            }
            if (dp.preferenceType() != PreferenceType.UNAVAILABLE
                    && dp.preferenceType() != PreferenceType.ADMIN_FREE_REQUIRED) {
                throw validation("unavailableDays", "INVALID_DAY_PREFERENCE_TYPE",
                        "Whole-day preferences support only UNAVAILABLE or ADMIN_FREE_REQUIRED.");
            }
            WorkingDayLayoutEntity day = dayByDow.get(dp.dayOfWeek());
            if (day == null) {
                throw validation("unavailableDays", "UNKNOWN_CALENDAR_DAY",
                        "dayOfWeek=" + dp.dayOfWeek() + " is not configured on this academic year's calendar.");
            }
            desiredDays.put(day.getId(), dp);
        }

        // Validate slot-level preferences
        Map<UUID, TeacherSlotPreferenceDto> desiredSlots = new HashMap<>();
        for (TeacherSlotPreferenceDto sp : slotPrefs) {
            if (desiredSlots.containsKey(sp.timeSlotId())) {
                throw validation("preferences", "DUPLICATE_SLOT_PREFERENCE",
                        "Duplicate or contradictory preference supplied for timeSlotId=" + sp.timeSlotId() + ".");
            }
            TimeSlotEntity slot = slotById.get(sp.timeSlotId());
            if (slot == null) {
                // Reject foreign-school, cross-year, or unknown slot UUIDs cleanly without leaking existence.
                throw new ApiException(
                        HttpStatus.NOT_FOUND,
                        "RESOURCE_NOT_FOUND",
                        "The requested resource was not found."
                );
            }
            if (slot.getSlotType() != SlotType.TEACHING) {
                throw validation("preferences", "NON_TEACHING_SLOT_PREFERENCE",
                        "Availability preferences can only target TEACHING slots (not " + slot.getSlotType() + ").");
            }
            if (sp.preferenceType() == PreferenceType.PREFERRED && desiredDays.containsKey(slot.getWorkingDayLayoutId())) {
                throw validation("preferences", "CONTRADICTORY_PREFERENCE",
                        "Cannot mark a slot PREFERRED on a day marked wholly unavailable or admin-blocked.");
            }
            desiredSlots.put(sp.timeSlotId(), sp);
        }

        List<TeacherSlotPreferenceEntity> existing =
                preferenceRepository.findBySchoolIdAndAcademicYearIdAndTeacherId(
                        school.getId(), year.getId(), teacher.getId());

        Map<UUID, TeacherSlotPreferenceEntity> existingByDay = new HashMap<>();
        Map<UUID, TeacherSlotPreferenceEntity> existingBySlot = new HashMap<>();
        for (TeacherSlotPreferenceEntity e : existing) {
            if (e.getWorkingDayLayoutId() != null) {
                existingByDay.put(e.getWorkingDayLayoutId(), e);
            } else if (e.getTimeSlotId() != null) {
                existingBySlot.put(e.getTimeSlotId(), e);
            }
        }

        if (isAvailabilityIdentical(existingByDay, existingBySlot, desiredDays, desiredSlots)) {
            return false;
        }

        Instant now = Instant.now(clock);

        // Remove cleared day/slot preferences
        List<TeacherSlotPreferenceEntity> toDelete = new ArrayList<>();
        for (Map.Entry<UUID, TeacherSlotPreferenceEntity> e : existingByDay.entrySet()) {
            if (!desiredDays.containsKey(e.getKey())) {
                toDelete.add(e.getValue());
            }
        }
        for (Map.Entry<UUID, TeacherSlotPreferenceEntity> e : existingBySlot.entrySet()) {
            if (!desiredSlots.containsKey(e.getKey())) {
                toDelete.add(e.getValue());
            }
        }
        if (!toDelete.isEmpty()) {
            preferenceRepository.deleteAll(toDelete);
            entityManager.flush();
        }

        // Upsert day preferences (preserving unchanged row IDs)
        for (Map.Entry<UUID, DayUnavailabilityDto> e : desiredDays.entrySet()) {
            String reason = blankToNull(e.getValue().reason());
            TeacherSlotPreferenceEntity cur = existingByDay.get(e.getKey());
            if (cur == null) {
                preferenceRepository.save(new TeacherSlotPreferenceEntity(
                        school.getId(), year.getId(), teacher.getId(),
                        null, e.getKey(), e.getValue().preferenceType(), reason, now
                ));
            } else {
                cur.update(e.getValue().preferenceType(), reason);
                preferenceRepository.save(cur);
            }
        }

        // Upsert slot preferences (preserving unchanged row IDs)
        for (Map.Entry<UUID, TeacherSlotPreferenceDto> e : desiredSlots.entrySet()) {
            String reason = blankToNull(e.getValue().reason());
            TeacherSlotPreferenceEntity cur = existingBySlot.get(e.getKey());
            if (cur == null) {
                preferenceRepository.save(new TeacherSlotPreferenceEntity(
                        school.getId(), year.getId(), teacher.getId(),
                        e.getKey(), null, e.getValue().preferenceType(), reason, now
                ));
            } else {
                cur.update(e.getValue().preferenceType(), reason);
                preferenceRepository.save(cur);
            }
        }
        entityManager.flush();

        teacher.bumpAvailabilityRevision(now);
        teacherRepository.saveAndFlush(teacher);

        if (bumpSchoolRevision) {
            school.bumpSchedulingConfigRevision(now);
            schoolRepository.saveAndFlush(school);
        }
        return true;
    }

    VersionedResult<TeacherAvailabilityResponse> buildResult(
            SchoolEntity school,
            AcademicYearEntity year,
            TeacherEntity teacher
    ) {
        List<WorkingDayLayoutEntity> days =
                dayLayoutRepository.findBySchoolIdAndAcademicYearIdOrderByDayOfWeekAsc(school.getId(), year.getId());
        List<TimeSlotEntity> slots =
                timeSlotRepository.findBySchoolIdAndAcademicYearIdOrderByWorkingDayLayoutIdAscSequenceNoAsc(
                        school.getId(), year.getId());
        List<TeacherSlotPreferenceEntity> prefs =
                preferenceRepository.findBySchoolIdAndAcademicYearIdAndTeacherId(
                        school.getId(), year.getId(), teacher.getId());

        Map<UUID, WorkingDayLayoutEntity> dayById = days.stream()
                .collect(Collectors.toMap(WorkingDayLayoutEntity::getId, d -> d));
        Map<UUID, PreferenceType> dayPrefTypes = new HashMap<>();
        Map<UUID, String> dayPrefReasons = new HashMap<>();
        Map<UUID, PreferenceType> slotPrefTypes = new HashMap<>();
        Map<UUID, String> slotPrefReasons = new HashMap<>();

        List<DayUnavailabilityDto> dayDtos = new ArrayList<>();
        List<TeacherSlotPreferenceDto> slotDtos = new ArrayList<>();

        for (TeacherSlotPreferenceEntity p : prefs) {
            if (p.getWorkingDayLayoutId() != null) {
                dayPrefTypes.put(p.getWorkingDayLayoutId(), p.getPreferenceType());
                dayPrefReasons.put(p.getWorkingDayLayoutId(), p.getReason());
                WorkingDayLayoutEntity d = dayById.get(p.getWorkingDayLayoutId());
                if (d != null) {
                    dayDtos.add(new DayUnavailabilityDto(d.getDayOfWeek(), p.getPreferenceType(), p.getReason()));
                }
            } else if (p.getTimeSlotId() != null) {
                slotPrefTypes.put(p.getTimeSlotId(), p.getPreferenceType());
                slotPrefReasons.put(p.getTimeSlotId(), p.getReason());
                slotDtos.add(new TeacherSlotPreferenceDto(p.getTimeSlotId(), p.getPreferenceType(), p.getReason()));
            }
        }
        dayDtos.sort(Comparator.comparingInt(DayUnavailabilityDto::dayOfWeek));
        slotDtos.sort(Comparator.comparing(s -> s.timeSlotId().toString()));

        Map<UUID, List<TimeSlotEntity>> slotsByDay = slots.stream()
                .collect(Collectors.groupingBy(TimeSlotEntity::getWorkingDayLayoutId));

        List<AvailabilityGridDayDto> grid = new ArrayList<>(days.size());
        for (WorkingDayLayoutEntity day : days) {
            PreferenceType wholeDayPref = dayPrefTypes.get(day.getId());
            List<AvailabilityGridSlotDto> gridSlots = slotsByDay.getOrDefault(day.getId(), List.of()).stream()
                    .sorted(Comparator.comparingInt(TimeSlotEntity::getSequenceNo))
                    .map(s -> {
                        AvailabilityState eff = s.getSlotType() == SlotType.TEACHING
                                ? TeacherCapacityCalculator.resolveEffectiveState(wholeDayPref, slotPrefTypes.get(s.getId()))
                                : AvailabilityState.UNAVAILABLE;
                        String reason = slotPrefReasons.getOrDefault(s.getId(), dayPrefReasons.get(day.getId()));
                        return new AvailabilityGridSlotDto(
                                s.getId(), s.getSequenceNo(), s.getTeachingSequenceNo(),
                                s.getSlotType(), s.getLabel(),
                                CalendarValidator.formatTime(s.getStartTime()),
                                CalendarValidator.formatTime(s.getEndTime()),
                                eff, reason
                        );
                    })
                    .toList();
            grid.add(new AvailabilityGridDayDto(day.getDayOfWeek(), day.isWorkingDay(), wholeDayPref, gridSlots));
        }

        return new VersionedResult<>(
                new TeacherAvailabilityResponse(
                        teacher.getId(),
                        year.getId(),
                        year.getCalendarRevision(),
                        teacher.getAvailabilityRevision(),
                        school.getSchedulingConfigRevision(),
                        dayDtos,
                        slotDtos,
                        grid
                ),
                IfMatchValidator.availabilityEtag(teacher.getAvailabilityRevision(), year.getCalendarRevision())
        );
    }

    private static boolean isAvailabilityIdentical(
            Map<UUID, TeacherSlotPreferenceEntity> exDay,
            Map<UUID, TeacherSlotPreferenceEntity> exSlot,
            Map<UUID, DayUnavailabilityDto> inDay,
            Map<UUID, TeacherSlotPreferenceDto> inSlot
    ) {
        if (exDay.size() != inDay.size() || exSlot.size() != inSlot.size()) {
            return false;
        }
        for (Map.Entry<UUID, DayUnavailabilityDto> e : inDay.entrySet()) {
            TeacherSlotPreferenceEntity cur = exDay.get(e.getKey());
            if (cur == null
                    || cur.getPreferenceType() != e.getValue().preferenceType()
                    || !Objects.equals(cur.getReason(), blankToNull(e.getValue().reason()))) {
                return false;
            }
        }
        for (Map.Entry<UUID, TeacherSlotPreferenceDto> e : inSlot.entrySet()) {
            TeacherSlotPreferenceEntity cur = exSlot.get(e.getKey());
            if (cur == null
                    || cur.getPreferenceType() != e.getValue().preferenceType()
                    || !Objects.equals(cur.getReason(), blankToNull(e.getValue().reason()))) {
                return false;
            }
        }
        return true;
    }

    private static String blankToNull(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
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
