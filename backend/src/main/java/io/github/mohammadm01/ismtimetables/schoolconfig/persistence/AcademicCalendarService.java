package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import io.github.mohammadm01.ismtimetables.audit.application.AuditCommand;
import io.github.mohammadm01.ismtimetables.audit.application.AuditService;
import io.github.mohammadm01.ismtimetables.audit.domain.AuditOutcome;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.AcademicTermResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.AcademicYearResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.CalendarResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.CalendarTimeSlotDto;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.CreateAcademicTermRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.CreateAcademicYearRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.ReplaceCalendarRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.UpdateAcademicTermRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.UpdateAcademicYearRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.VersionedResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.WorkingDayLayoutDto;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.AcademicCalendarOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AcademicYearStatus;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SlotType;
import io.github.mohammadm01.ismtimetables.schoolconfig.persistence.CalendarValidator.ValidatedDay;
import io.github.mohammadm01.ismtimetables.schoolconfig.persistence.CalendarValidator.ValidatedSlot;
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
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manages academic years, academic terms, and atomic swap-safe dynamic weekly calendars.
 * <p>
 * Global lock order: {@code schools} → {@code academic_years} → child rows.
 * Swap-safe updates defer PostgreSQL {@code uq_ts_day_sequence} and {@code ex_time_slots_no_overlap}
 * strictly within the replacement transaction (never disabling constraints globally).
 */
@Service
class AcademicCalendarService implements AcademicCalendarOperations {

    private final SchoolRepository schoolRepository;
    private final AcademicYearRepository yearRepository;
    private final AcademicTermRepository termRepository;
    private final WorkingDayLayoutRepository dayLayoutRepository;
    private final TimeSlotRepository timeSlotRepository;
    private final TeacherSlotPreferenceRepository teacherPreferenceRepository;
    private final ClassSlotUnavailabilityRepository classUnavailabilityRepository;
    private final SubjectSlotPreferenceRepository subjectPreferenceRepository;
    private final LockedLessonSlotRepository lockedLessonSlotRepository;
    private final AuditService auditService;
    private final EntityManager entityManager;
    private final Clock clock;
    private final String deferCalendarConstraintsSql;
    private final String immediateCalendarConstraintsSql;

    AcademicCalendarService(
            SchoolRepository schoolRepository,
            AcademicYearRepository yearRepository,
            AcademicTermRepository termRepository,
            WorkingDayLayoutRepository dayLayoutRepository,
            TimeSlotRepository timeSlotRepository,
            TeacherSlotPreferenceRepository teacherPreferenceRepository,
            ClassSlotUnavailabilityRepository classUnavailabilityRepository,
            SubjectSlotPreferenceRepository subjectPreferenceRepository,
            LockedLessonSlotRepository lockedLessonSlotRepository,
            AuditService auditService,
            EntityManager entityManager,
            Clock clock,
            @Value("${ism.app.database-schema:ism_app}") String schema
    ) {
        if (schema == null || !schema.matches("^[a-z_][a-z0-9_]{0,62}$")) {
            throw new IllegalArgumentException("Invalid database schema identifier");
        }
        this.schoolRepository = schoolRepository;
        this.yearRepository = yearRepository;
        this.termRepository = termRepository;
        this.dayLayoutRepository = dayLayoutRepository;
        this.timeSlotRepository = timeSlotRepository;
        this.teacherPreferenceRepository = teacherPreferenceRepository;
        this.classUnavailabilityRepository = classUnavailabilityRepository;
        this.subjectPreferenceRepository = subjectPreferenceRepository;
        this.lockedLessonSlotRepository = lockedLessonSlotRepository;
        this.auditService = auditService;
        this.entityManager = entityManager;
        this.clock = clock;
        // Always schema-qualify constraint names so SET CONSTRAINTS never depends on
        // PostgreSQL search_path (e.g., Neon PostgreSQL or pooled connections).
        this.deferCalendarConstraintsSql = "SET CONSTRAINTS \"" + schema + "\".\"uq_ts_day_sequence\", \""
                + schema + "\".\"ex_time_slots_no_overlap\" DEFERRED";
        this.immediateCalendarConstraintsSql = "SET CONSTRAINTS \"" + schema + "\".\"uq_ts_day_sequence\", \""
                + schema + "\".\"ex_time_slots_no_overlap\" IMMEDIATE";
    }

    @Override
    @Transactional(readOnly = true)
    public List<AcademicYearResponse> listAcademicYears(AuthorizedSchool auth) {
        List<AcademicYearEntity> years = yearRepository.findBySchoolIdOrderByStartDateDescLabelAsc(auth.schoolId());
        Map<UUID, List<AcademicTermResponse>> termsByYear = termRepository
                .findBySchoolIdOrderByStartDateAscNameAsc(auth.schoolId())
                .stream()
                .collect(Collectors.groupingBy(
                        AcademicTermEntity::getAcademicYearId,
                        Collectors.mapping(AcademicCalendarService::toTermResponse, Collectors.toList())
                ));

        return years.stream()
                .map(y -> toYearResponse(y, termsByYear.getOrDefault(y.getId(), List.of())))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public VersionedResult<AcademicYearResponse> getAcademicYear(AuthorizedSchool auth, UUID yearId) {
        AcademicYearEntity year = yearRepository.findBySchoolIdAndId(auth.schoolId(), yearId)
                .orElseThrow(AcademicCalendarService::notFound);
        List<AcademicTermResponse> terms = termRepository
                .findBySchoolIdAndAcademicYearIdOrderByStartDateAscNameAsc(auth.schoolId(), yearId)
                .stream()
                .map(AcademicCalendarService::toTermResponse)
                .toList();
        return new VersionedResult<>(toYearResponse(year, terms), IfMatchValidator.academicYearEtag(year.getVersionLock()));
    }

    @Override
    @Transactional
    public VersionedResult<AcademicYearResponse> createAcademicYear(
            AuthorizedSchool auth,
            CreateAcademicYearRequest request
    ) {
        String label = request.label().trim();
        if (!request.startDate().isBefore(request.endDate())) {
            throw validationError("endDate", "INVALID_DATE_RANGE", "endDate must be after startDate.");
        }
        if (yearRepository.existsBySchoolIdAndLabel(auth.schoolId(), label)) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "DUPLICATE_RESOURCE",
                    "An academic year with this label already exists."
            );
        }

        Instant now = Instant.now(clock);
        AcademicYearEntity year;
        try {
            year = yearRepository.saveAndFlush(new AcademicYearEntity(
                    auth.schoolId(), label, request.startDate(), request.endDate(), now));
        } catch (DataIntegrityViolationException ex) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "DUPLICATE_RESOURCE",
                    "An academic year with this label already exists."
            );
        }

        auditService.record(new AuditCommand(
                auth.schoolId(),
                auth.userId(),
                "ACADEMIC_YEAR_CREATED",
                "academic_year",
                year.getId(),
                AuditOutcome.SUCCESS,
                Map.of("label", year.getLabel(), "status", year.getStatus().name())
        ));

        return new VersionedResult<>(
                toYearResponse(year, List.of()),
                IfMatchValidator.academicYearEtag(year.getVersionLock())
        );
    }

    @Override
    @Transactional
    public VersionedResult<AcademicYearResponse> updateAcademicYear(
            AuthorizedSchool auth,
            UUID yearId,
            String ifMatch,
            UpdateAcademicYearRequest request
    ) {
        // Global lock order: schools -> academic_years
        SchoolEntity school = schoolRepository.findByIdForUpdate(auth.schoolId())
                .orElseThrow(AcademicCalendarService::notFound);
        AcademicYearEntity year = yearRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), yearId)
                .orElseThrow(AcademicCalendarService::notFound);

        IfMatchValidator.requireMatches(ifMatch, IfMatchValidator.academicYearEtag(year.getVersionLock()));

        if (year.getStatus() == AcademicYearStatus.ARCHIVED) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "ARCHIVED_ACADEMIC_YEAR",
                    "Archived academic years cannot be modified."
            );
        }

        Instant now = Instant.now(clock);
        boolean changed = false;

        if (request.label() != null) {
            String newLabel = request.label().trim();
            if (newLabel.length() < 4) {
                throw validationError("label", "INVALID_LABEL", "label must be at least 4 characters.");
            }
            if (!Objects.equals(year.getLabel(), newLabel)) {
                if (yearRepository.existsBySchoolIdAndLabelAndIdNot(auth.schoolId(), newLabel, year.getId())) {
                    throw new ApiException(
                            HttpStatus.CONFLICT,
                            "DUPLICATE_RESOURCE",
                            "An academic year with this label already exists."
                    );
                }
                year.updateLabel(newLabel, now);
                changed = true;
            }
        }

        AcademicYearStatus targetStatus = request.status();
        if (targetStatus != null && targetStatus != year.getStatus()) {
            validateStatusTransition(year.getStatus(), targetStatus);

            if (targetStatus == AcademicYearStatus.ACTIVE) {
                // Atomically archive any previously active academic year?
                // No — preserve previous year explicitly as ARCHIVED only if owner archives,
                // OR reject concurrent second ACTIVE cleanly?
                // Here we demote the prior ACTIVE year cleanly to DRAFT? Wait — better:
                // deactivate prior ACTIVE to ARCHIVED so history stays preserved and unique index holds!
                final UUID currentYearId = year.getId();
                yearRepository.findBySchoolIdAndActiveTrue(auth.schoolId()).ifPresent(prev -> {
                    if (!prev.getId().equals(currentYearId)) {
                        prev.transitionTo(AcademicYearStatus.ARCHIVED, now);
                        yearRepository.saveAndFlush(prev);
                        auditService.record(new AuditCommand(
                                auth.schoolId(),
                                auth.userId(),
                                "ACADEMIC_YEAR_ARCHIVED",
                                "academic_year",
                                prev.getId(),
                                AuditOutcome.SUCCESS,
                                Map.of("reason", "replaced_by_activation")
                        ));
                    }
                });
                year.transitionTo(AcademicYearStatus.ACTIVE, now);
                school.bumpSchedulingConfigRevision(now);
                schoolRepository.saveAndFlush(school);
                auditService.record(new AuditCommand(
                        auth.schoolId(),
                        auth.userId(),
                        "ACADEMIC_YEAR_ACTIVATED",
                        "academic_year",
                        year.getId(),
                        AuditOutcome.SUCCESS,
                        Map.of("label", year.getLabel())
                ));
            } else if (targetStatus == AcademicYearStatus.ARCHIVED) {
                year.transitionTo(AcademicYearStatus.ARCHIVED, now);
                school.bumpSchedulingConfigRevision(now);
                schoolRepository.saveAndFlush(school);
                auditService.record(new AuditCommand(
                        auth.schoolId(),
                        auth.userId(),
                        "ACADEMIC_YEAR_ARCHIVED",
                        "academic_year",
                        year.getId(),
                        AuditOutcome.SUCCESS,
                        Map.of("label", year.getLabel())
                ));
            }
            changed = true;
        }

        if (changed) {
            year = yearRepository.saveAndFlush(year);
        }

        List<AcademicTermResponse> terms = termRepository
                .findBySchoolIdAndAcademicYearIdOrderByStartDateAscNameAsc(auth.schoolId(), year.getId())
                .stream()
                .map(AcademicCalendarService::toTermResponse)
                .toList();

        return new VersionedResult<>(
                toYearResponse(year, terms),
                IfMatchValidator.academicYearEtag(year.getVersionLock())
        );
    }

    @Override
    @Transactional
    public AcademicTermResponse createAcademicTerm(
            AuthorizedSchool auth,
            UUID yearId,
            CreateAcademicTermRequest request
    ) {
        AcademicYearEntity year = yearRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), yearId)
                .orElseThrow(AcademicCalendarService::notFound);

        if (year.getStatus() == AcademicYearStatus.ARCHIVED) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "ARCHIVED_ACADEMIC_YEAR",
                    "Cannot add terms to an archived academic year."
            );
        }
        String name = request.name().trim();
        if (!request.startDate().isBefore(request.endDate())) {
            throw validationError("endDate", "INVALID_DATE_RANGE", "Term endDate must be after startDate.");
        }
        if (request.startDate().isBefore(year.getStartDate()) || request.endDate().isAfter(year.getEndDate())) {
            throw validationError("startDate", "TERM_OUTSIDE_ACADEMIC_YEAR",
                    "Term dates must fall within the academic year range.");
        }
        if (termRepository.existsBySchoolIdAndAcademicYearIdAndName(auth.schoolId(), yearId, name)) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "DUPLICATE_RESOURCE",
                    "A term with this name already exists for the academic year."
            );
        }

        int existingCount = termRepository
                .findBySchoolIdAndAcademicYearIdOrderByStartDateAscNameAsc(auth.schoolId(), yearId)
                .size();
        AcademicTermEntity term = termRepository.saveAndFlush(new AcademicTermEntity(
                auth.schoolId(),
                year.getId(),
                name,
                request.startDate(),
                request.endDate(),
                (short) (existingCount + 1),
                Instant.now(clock)
        ));

        auditService.record(new AuditCommand(
                auth.schoolId(),
                auth.userId(),
                "ACADEMIC_TERM_CREATED",
                "academic_term",
                term.getId(),
                AuditOutcome.SUCCESS,
                Map.of("academicYearId", year.getId().toString(), "name", term.getName())
        ));

        return toTermResponse(term);
    }

    @Override
    @Transactional
    public AcademicTermResponse updateAcademicTerm(
            AuthorizedSchool auth,
            UUID yearId,
            UUID termId,
            UpdateAcademicTermRequest request
    ) {
        AcademicYearEntity year = yearRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), yearId)
                .orElseThrow(AcademicCalendarService::notFound);

        if (year.getStatus() == AcademicYearStatus.ARCHIVED) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "ARCHIVED_ACADEMIC_YEAR",
                    "Cannot edit terms in an archived academic year."
            );
        }
        AcademicTermEntity term = termRepository.findBySchoolIdAndAcademicYearIdAndId(auth.schoolId(), yearId, termId)
                .orElseThrow(AcademicCalendarService::notFound);

        String name = request.name().trim();
        if (!request.startDate().isBefore(request.endDate())) {
            throw validationError("endDate", "INVALID_DATE_RANGE", "Term endDate must be after startDate.");
        }
        if (request.startDate().isBefore(year.getStartDate()) || request.endDate().isAfter(year.getEndDate())) {
            throw validationError("startDate", "TERM_OUTSIDE_ACADEMIC_YEAR",
                    "Term dates must fall within the academic year range.");
        }
        if (termRepository.existsBySchoolIdAndAcademicYearIdAndNameAndIdNot(auth.schoolId(), yearId, name, termId)) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "DUPLICATE_RESOURCE",
                    "A term with this name already exists for the academic year."
            );
        }

        term.update(name, request.startDate(), request.endDate(), Instant.now(clock));
        term = termRepository.saveAndFlush(term);

        auditService.record(new AuditCommand(
                auth.schoolId(),
                auth.userId(),
                "ACADEMIC_TERM_UPDATED",
                "academic_term",
                term.getId(),
                AuditOutcome.SUCCESS,
                Map.of("academicYearId", year.getId().toString(), "name", term.getName())
        ));

        return toTermResponse(term);
    }

    @Override
    @Transactional
    public void deleteAcademicTerm(AuthorizedSchool auth, UUID yearId, UUID termId) {
        AcademicYearEntity year = yearRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), yearId)
                .orElseThrow(AcademicCalendarService::notFound);

        if (year.getStatus() == AcademicYearStatus.ARCHIVED) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "ARCHIVED_ACADEMIC_YEAR",
                    "Cannot delete terms from an archived academic year."
            );
        }
        AcademicTermEntity term = termRepository.findBySchoolIdAndAcademicYearIdAndId(auth.schoolId(), yearId, termId)
                .orElseThrow(AcademicCalendarService::notFound);

        termRepository.delete(term);
        termRepository.flush();

        auditService.record(new AuditCommand(
                auth.schoolId(),
                auth.userId(),
                "ACADEMIC_TERM_DELETED",
                "academic_term",
                term.getId(),
                AuditOutcome.SUCCESS,
                Map.of("academicYearId", year.getId().toString(), "name", term.getName())
        ));
    }

    @Override
    @Transactional(readOnly = true)
    public VersionedResult<CalendarResponse> getCalendar(AuthorizedSchool auth, UUID yearId) {
        SchoolEntity school = schoolRepository.findById(auth.schoolId())
                .orElseThrow(AcademicCalendarService::notFound);
        AcademicYearEntity year = yearRepository.findBySchoolIdAndId(auth.schoolId(), yearId)
                .orElseThrow(AcademicCalendarService::notFound);
        return buildCalendarResult(school, year);
    }

    @Override
    @Transactional
    public VersionedResult<CalendarResponse> replaceCalendar(
            AuthorizedSchool auth,
            UUID yearId,
            String ifMatch,
            ReplaceCalendarRequest request
    ) {
        // Global lock order: schools -> academic_years
        SchoolEntity school = schoolRepository.findByIdForUpdate(auth.schoolId())
                .orElseThrow(AcademicCalendarService::notFound);
        AcademicYearEntity year = yearRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), yearId)
                .orElseThrow(AcademicCalendarService::notFound);

        IfMatchValidator.requireMatches(ifMatch, IfMatchValidator.calendarEtag(year.getCalendarRevision()));

        if (year.getStatus() == AcademicYearStatus.ARCHIVED) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "ARCHIVED_ACADEMIC_YEAR",
                    "Cannot modify the calendar of an archived academic year."
            );
        }

        // Pure domain validation & server-side sequence/break-group derivation (before any DB writes!)
        List<ValidatedDay> incomingDays = CalendarValidator.validateAndDerive(request);

        List<WorkingDayLayoutEntity> existingDays =
                dayLayoutRepository.findBySchoolIdAndAcademicYearIdOrderByDayOfWeekAsc(auth.schoolId(), yearId);
        List<TimeSlotEntity> existingSlots =
                timeSlotRepository.findBySchoolIdAndAcademicYearIdOrderByWorkingDayLayoutIdAscSequenceNoAsc(
                        auth.schoolId(), yearId);

        Map<Integer, WorkingDayLayoutEntity> existingDayByDow = existingDays.stream()
                .collect(Collectors.toMap(WorkingDayLayoutEntity::getDayOfWeek, d -> d));
        Map<UUID, TimeSlotEntity> existingSlotById = existingSlots.stream()
                .collect(Collectors.toMap(TimeSlotEntity::getId, s -> s));

        // Verify every supplied slot UUID belongs to this EXACT (school, academicYear) and stays on its own day
        Set<UUID> incomingSlotIds = new HashSet<>();
        for (ValidatedDay vDay : incomingDays) {
            WorkingDayLayoutEntity existingDay = existingDayByDow.get(vDay.dayOfWeek());
            for (ValidatedSlot vSlot : vDay.slots()) {
                if (vSlot.id() != null) {
                    TimeSlotEntity owned = existingSlotById.get(vSlot.id());
                    if (owned == null) {
                        throw new ApiException(
                                HttpStatus.NOT_FOUND,
                                "RESOURCE_NOT_FOUND",
                                "The requested resource was not found."
                        );
                    }
                    if (existingDay == null || !owned.getWorkingDayLayoutId().equals(existingDay.getId())) {
                        throw validationError("days[" + vDay.dayOfWeek() + "].slots", "INVALID_PARENT_DAY",
                                "An existing slot ID cannot be moved across different days of the week.");
                    }
                    incomingSlotIds.add(vSlot.id());
                }
            }
        }

        // Protect teacher availability references against destructive deletion, re-typing, or day disabling
        List<UUID> removedOrRetypedSlotIds = new ArrayList<>();
        for (TimeSlotEntity exSlot : existingSlots) {
            if (!incomingSlotIds.contains(exSlot.getId())) {
                removedOrRetypedSlotIds.add(exSlot.getId());
            }
        }
        for (ValidatedDay vDay : incomingDays) {
            for (ValidatedSlot vSlot : vDay.slots()) {
                if (vSlot.id() != null) {
                    TimeSlotEntity ex = existingSlotById.get(vSlot.id());
                    if (ex.getSlotType() == SlotType.TEACHING && vSlot.slotType() != SlotType.TEACHING) {
                        removedOrRetypedSlotIds.add(ex.getId());
                    }
                }
            }
        }
        if (!removedOrRetypedSlotIds.isEmpty()
                && teacherPreferenceRepository.existsBySchoolIdAndAcademicYearIdAndTimeSlotIdIn(
                        auth.schoolId(), yearId, removedOrRetypedSlotIds)) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "DEPENDENT_RESOURCE_CONFLICT",
                    "Cannot remove or change a teaching slot referenced by teacher availability. Clear those preferences first."
            );
        }
        if (!removedOrRetypedSlotIds.isEmpty()
                && classUnavailabilityRepository.existsBySchoolIdAndAcademicYearIdAndTimeSlotIdIn(
                        auth.schoolId(), yearId, removedOrRetypedSlotIds)) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "DEPENDENT_RESOURCE_CONFLICT",
                    "Cannot remove or change a teaching slot referenced by class unavailability. Clear those restrictions first."
            );
        }
        if (!removedOrRetypedSlotIds.isEmpty()
                && subjectPreferenceRepository.existsBySchoolIdAndAcademicYearIdAndTimeSlotIdIn(
                        auth.schoolId(), yearId, removedOrRetypedSlotIds)) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "DEPENDENT_RESOURCE_CONFLICT",
                    "Cannot remove or change a teaching slot referenced by subject slot preferences. Clear those preferences first."
            );
        }
        if (!removedOrRetypedSlotIds.isEmpty()
                && lockedLessonSlotRepository.existsBySchoolIdAndAcademicYearIdAndTimeSlotIdIn(
                        auth.schoolId(), yearId, removedOrRetypedSlotIds)) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "DEPENDENT_RESOURCE_CONFLICT",
                    "Cannot remove or change a teaching slot occupied by a locked lesson. Unlock those lessons first."
            );
        }

        // Prevent calendar edits from splitting an existing locked double block across a newly inserted
        // break, non-teaching slot, or clock-time gap!
        List<LockedLessonSlotEntity> existingLockSlots =
                lockedLessonSlotRepository.findBySchoolIdAndAcademicYearId(auth.schoolId(), yearId);
        if (!existingLockSlots.isEmpty()) {
            Map<UUID, ValidatedSlot> incomingSlotById = new HashMap<>();
            Map<UUID, Integer> incomingDayDowBySlotId = new HashMap<>();
            for (ValidatedDay vDay : incomingDays) {
                if (!vDay.workingDay()) {
                    continue;
                }
                for (ValidatedSlot vSlot : vDay.slots()) {
                    if (vSlot.id() != null) {
                        incomingSlotById.put(vSlot.id(), vSlot);
                        incomingDayDowBySlotId.put(vSlot.id(), vDay.dayOfWeek());
                    }
                }
            }
            Map<UUID, List<LockedLessonSlotEntity>> byLock = existingLockSlots.stream()
                    .collect(Collectors.groupingBy(LockedLessonSlotEntity::getLockedLessonId));
            for (List<LockedLessonSlotEntity> occ : byLock.values()) {
                if (occ.size() == 2) {
                    occ.sort(Comparator.comparingInt(LockedLessonSlotEntity::getSlotOffset));
                    UUID id0 = occ.get(0).getTimeSlotId();
                    UUID id1 = occ.get(1).getTimeSlotId();
                    ValidatedSlot s0 = incomingSlotById.get(id0);
                    ValidatedSlot s1 = incomingSlotById.get(id1);
                    Integer d0 = incomingDayDowBySlotId.get(id0);
                    Integer d1 = incomingDayDowBySlotId.get(id1);
                    boolean stillContiguous = s0 != null && s1 != null
                            && Objects.equals(d0, d1)
                            && s0.slotType() == SlotType.TEACHING
                            && s1.slotType() == SlotType.TEACHING
                            && s0.breakGroupNo() == s1.breakGroupNo()
                            && s1.sequenceNo() == s0.sequenceNo() + 1;
                    if (!stillContiguous) {
                        throw new ApiException(
                                HttpStatus.CONFLICT,
                                "DEPENDENT_RESOURCE_CONFLICT",
                                "Cannot modify calendar in a way that splits an existing locked double lesson across a break or gap."
                        );
                    }
                }
            }
        }

        Map<Integer, ValidatedDay> incomingByDow = incomingDays.stream()
                .collect(Collectors.toMap(ValidatedDay::dayOfWeek, d -> d));
        List<UUID> removedOrNonWorkingDayIds = new ArrayList<>();
        for (WorkingDayLayoutEntity exDay : existingDays) {
            ValidatedDay in = incomingByDow.get(exDay.getDayOfWeek());
            if (in == null || (exDay.isWorkingDay() && !in.workingDay())) {
                removedOrNonWorkingDayIds.add(exDay.getId());
            }
        }
        if (!removedOrNonWorkingDayIds.isEmpty()
                && teacherPreferenceRepository.existsBySchoolIdAndAcademicYearIdAndWorkingDayLayoutIdIn(
                        auth.schoolId(), yearId, removedOrNonWorkingDayIds)) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "DEPENDENT_RESOURCE_CONFLICT",
                    "Cannot remove a working day referenced by teacher whole-day availability. Clear those preferences first."
            );
        }
        if (!removedOrNonWorkingDayIds.isEmpty()
                && classUnavailabilityRepository.existsBySchoolIdAndAcademicYearIdAndWorkingDayLayoutIdIn(
                        auth.schoolId(), yearId, removedOrNonWorkingDayIds)) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "DEPENDENT_RESOURCE_CONFLICT",
                    "Cannot remove a working day referenced by class whole-day unavailability. Clear those restrictions first."
            );
        }

        // Skip revision bump when canonical content is strictly identical (no-op idempotent PUT)
        if (isCalendarIdentical(existingDays, existingSlots, incomingDays)) {
            return buildCalendarResult(school, year);
        }

        boolean hadExistingCalendar = !existingDays.isEmpty();
        Instant now = Instant.now(clock);

        // Defer sequence unique + overlap exclusion strictly inside THIS transaction
        // so valid slot swaps preserve stable UUIDs without disabling constraints!
        entityManager.createNativeQuery(deferCalendarConstraintsSql).executeUpdate();

        // 1. Delete removed slots
        List<TimeSlotEntity> slotsToRemove = existingSlots.stream()
                .filter(s -> !incomingSlotIds.contains(s.getId()))
                .toList();
        if (!slotsToRemove.isEmpty()) {
            timeSlotRepository.deleteAll(slotsToRemove);
        }

        // 2. Delete removed working days
        Set<Integer> incomingDows = incomingDays.stream()
                .map(ValidatedDay::dayOfWeek)
                .collect(Collectors.toSet());
        List<WorkingDayLayoutEntity> daysToRemove = existingDays.stream()
                .filter(d -> !incomingDows.contains(d.getDayOfWeek()))
                .toList();
        if (!daysToRemove.isEmpty()) {
            dayLayoutRepository.deleteAll(daysToRemove);
        }
        entityManager.flush();

        // 3. Upsert working days and slots (preserving existing slot UUIDs!)
        for (ValidatedDay vDay : incomingDays) {
            WorkingDayLayoutEntity dayEntity = existingDayByDow.get(vDay.dayOfWeek());
            if (dayEntity == null) {
                dayEntity = dayLayoutRepository.saveAndFlush(new WorkingDayLayoutEntity(
                        auth.schoolId(), year.getId(), vDay.dayOfWeek(), vDay.workingDay(),
                        vDay.teachingPeriodCount(), now
                ));
            } else {
                dayEntity.update(vDay.workingDay(), vDay.teachingPeriodCount(), now);
                dayEntity = dayLayoutRepository.saveAndFlush(dayEntity);
            }

            for (ValidatedSlot vSlot : vDay.slots()) {
                if (vSlot.id() != null) {
                    TimeSlotEntity existing = existingSlotById.get(vSlot.id());
                    existing.update(
                            vSlot.sequenceNo(), vSlot.teachingSequenceNo(), vSlot.breakGroupNo(),
                            vSlot.slotType(), vSlot.label(), vSlot.startTime(), vSlot.endTime(), now
                    );
                    timeSlotRepository.save(existing);
                } else {
                    timeSlotRepository.save(new TimeSlotEntity(
                            auth.schoolId(), year.getId(), dayEntity.getId(),
                            vSlot.sequenceNo(), vSlot.teachingSequenceNo(), vSlot.breakGroupNo(),
                            vSlot.slotType(), vSlot.label(), vSlot.startTime(), vSlot.endTime(), now
                    ));
                }
            }
        }
        entityManager.flush();

        // Force deferred constraint check immediately inside the transaction before audit/commit
        entityManager.createNativeQuery(immediateCalendarConstraintsSql).executeUpdate();

        // Single logical increment for BOTH calendar_revision (ETag) and scheduling_config_revision
        year.bumpCalendarRevision(now);
        school.bumpSchedulingConfigRevision(now);
        year = yearRepository.saveAndFlush(year);
        school = schoolRepository.saveAndFlush(school);

        int weeklyCapacity = incomingDays.stream()
                .filter(ValidatedDay::workingDay)
                .mapToInt(ValidatedDay::teachingPeriodCount)
                .sum();

        auditService.record(new AuditCommand(
                auth.schoolId(),
                auth.userId(),
                hadExistingCalendar ? "CALENDAR_REPLACED" : "CALENDAR_CONFIGURED",
                "academic_year",
                year.getId(),
                AuditOutcome.SUCCESS,
                Map.of(
                        "weeklyTeachingCapacity", weeklyCapacity,
                        "calendarRevision", year.getCalendarRevision(),
                        "schedulingConfigRevision", school.getSchedulingConfigRevision()
                )
        ));

        return buildCalendarResult(school, year);
    }

    private boolean isCalendarIdentical(
            List<WorkingDayLayoutEntity> existingDays,
            List<TimeSlotEntity> existingSlots,
            List<ValidatedDay> incomingDays
    ) {
        if (existingDays.size() != incomingDays.size()) {
            return false;
        }
        Map<UUID, List<TimeSlotEntity>> slotsByDay = existingSlots.stream()
                .collect(Collectors.groupingBy(TimeSlotEntity::getWorkingDayLayoutId));
        Map<Integer, WorkingDayLayoutEntity> dayByDow = new HashMap<>();
        for (WorkingDayLayoutEntity d : existingDays) {
            dayByDow.put(d.getDayOfWeek(), d);
        }

        for (ValidatedDay inDay : incomingDays) {
            WorkingDayLayoutEntity exDay = dayByDow.get(inDay.dayOfWeek());
            if (exDay == null || exDay.isWorkingDay() != inDay.workingDay()) {
                return false;
            }
            List<TimeSlotEntity> exSlots = new ArrayList<>(
                    slotsByDay.getOrDefault(exDay.getId(), List.of()));
            exSlots.sort(Comparator.comparingInt(TimeSlotEntity::getSequenceNo));
            if (exSlots.size() != inDay.slots().size()) {
                return false;
            }
            for (int i = 0; i < exSlots.size(); i++) {
                TimeSlotEntity ex = exSlots.get(i);
                ValidatedSlot in = inDay.slots().get(i);
                if (!Objects.equals(ex.getId(), in.id())
                        || ex.getSequenceNo() != in.sequenceNo()
                        || !Objects.equals(ex.getTeachingSequenceNo(), in.teachingSequenceNo())
                        || ex.getBreakGroupNo() != in.breakGroupNo()
                        || ex.getSlotType() != in.slotType()
                        || !ex.getLabel().equals(in.label())
                        || !ex.getStartTime().equals(in.startTime())
                        || !ex.getEndTime().equals(in.endTime())) {
                    return false;
                }
            }
        }
        return true;
    }

    private VersionedResult<CalendarResponse> buildCalendarResult(SchoolEntity school, AcademicYearEntity year) {
        List<WorkingDayLayoutEntity> days =
                dayLayoutRepository.findBySchoolIdAndAcademicYearIdOrderByDayOfWeekAsc(
                        school.getId(), year.getId());
        List<TimeSlotEntity> slots =
                timeSlotRepository.findBySchoolIdAndAcademicYearIdOrderByWorkingDayLayoutIdAscSequenceNoAsc(
                        school.getId(), year.getId());
        Map<UUID, List<TimeSlotEntity>> slotsByDay = slots.stream()
                .collect(Collectors.groupingBy(TimeSlotEntity::getWorkingDayLayoutId));

        List<WorkingDayLayoutDto> dayDtos = new ArrayList<>(days.size());
        int weeklyCapacity = 0;
        for (WorkingDayLayoutEntity d : days) {
            List<CalendarTimeSlotDto> slotDtos = slotsByDay.getOrDefault(d.getId(), List.of()).stream()
                    .sorted(Comparator.comparingInt(TimeSlotEntity::getSequenceNo))
                    .map(s -> new CalendarTimeSlotDto(
                            s.getId(),
                            s.getSequenceNo(),
                            s.getTeachingSequenceNo(),
                            s.getBreakGroupNo(),
                            s.getSlotType(),
                            s.getLabel(),
                            CalendarValidator.formatTime(s.getStartTime()),
                            CalendarValidator.formatTime(s.getEndTime())
                    ))
                    .toList();
            if (d.isWorkingDay()) {
                weeklyCapacity += d.getTeachingPeriodCount();
            }
            dayDtos.add(new WorkingDayLayoutDto(
                    d.getDayOfWeek(),
                    d.isWorkingDay(),
                    d.getTeachingPeriodCount(),
                    slotDtos
            ));
        }

        return new VersionedResult<>(
                new CalendarResponse(
                        year.getId(),
                        year.getCalendarRevision(),
                        school.getSchedulingConfigRevision(),
                        weeklyCapacity,
                        dayDtos
                ),
                IfMatchValidator.calendarEtag(year.getCalendarRevision())
        );
    }

    private static void validateStatusTransition(AcademicYearStatus current, AcademicYearStatus target) {
        boolean allowed = switch (current) {
            case DRAFT -> target == AcademicYearStatus.ACTIVE || target == AcademicYearStatus.ARCHIVED;
            case ACTIVE -> target == AcademicYearStatus.ARCHIVED;
            case ARCHIVED -> false;
        };
        if (!allowed) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "INVALID_YEAR_TRANSITION",
                    "Academic year cannot transition from " + current + " to " + target + "."
            );
        }
    }

    private static AcademicYearResponse toYearResponse(AcademicYearEntity y, List<AcademicTermResponse> terms) {
        return new AcademicYearResponse(
                y.getId(),
                y.getLabel(),
                y.getStartDate(),
                y.getEndDate(),
                y.getStatus(),
                terms,
                y.getCalendarRevision(),
                y.getVersionLock()
        );
    }

    private static AcademicTermResponse toTermResponse(AcademicTermEntity t) {
        return new AcademicTermResponse(
                t.getId(),
                t.getName(),
                t.getStartDate(),
                t.getEndDate(),
                t.getSortOrder()
        );
    }

    private static ApiException validationError(String field, String code, String message) {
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
