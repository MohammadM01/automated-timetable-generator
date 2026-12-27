package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import io.github.mohammadm01.ismtimetables.audit.application.AuditCommand;
import io.github.mohammadm01.ismtimetables.audit.application.AuditService;
import io.github.mohammadm01.ismtimetables.audit.domain.AuditOutcome;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.ConfigCompletenessResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.DiagnosticItem;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.SchoolProfileResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.SchoolSettingsResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.UpdateSchoolProfileRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.UpdateSchoolSettingsRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.VersionedResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.SchoolConfigOperations;
import io.github.mohammadm01.ismtimetables.shared.error.ApiException;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manages school profile, school-level scheduling policies, configuration revision
 * bumping, and honest onboarding completeness reporting.
 */
@Service
class SchoolConfigService implements SchoolConfigOperations {

    private final SchoolRepository schoolRepository;
    private final SchoolSettingsRepository settingsRepository;
    private final AcademicYearRepository yearRepository;
    private final WorkingDayLayoutRepository dayLayoutRepository;
    private final AuditService auditService;
    private final Clock clock;

    SchoolConfigService(
            SchoolRepository schoolRepository,
            SchoolSettingsRepository settingsRepository,
            AcademicYearRepository yearRepository,
            WorkingDayLayoutRepository dayLayoutRepository,
            AuditService auditService,
            Clock clock
    ) {
        this.schoolRepository = schoolRepository;
        this.settingsRepository = settingsRepository;
        this.yearRepository = yearRepository;
        this.dayLayoutRepository = dayLayoutRepository;
        this.auditService = auditService;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public VersionedResult<SchoolProfileResponse> getSchoolProfile(AuthorizedSchool auth) {
        SchoolEntity school = schoolRepository.findById(auth.schoolId())
                .orElseThrow(SchoolConfigService::schoolNotFound);
        return toProfileResult(school);
    }

    @Override
    @Transactional
    public VersionedResult<SchoolProfileResponse> updateSchoolProfile(
            AuthorizedSchool auth,
            String ifMatch,
            UpdateSchoolProfileRequest request
    ) {
        SchoolEntity school = schoolRepository.findByIdForUpdate(auth.schoolId())
                .orElseThrow(SchoolConfigService::schoolNotFound);

        IfMatchValidator.requireMatches(ifMatch, IfMatchValidator.schoolEtag(school.getVersionLock()));

        String newName = request.name() != null ? request.name().trim() : school.getName();
        if (newName.length() < 2) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "VALIDATION_FAILED",
                    "School name must be at least 2 characters.",
                    List.of(new ApiException.FieldViolation("name", "INVALID_NAME", "School name must be at least 2 characters."))
            );
        }
        String newAddress = request.address() != null ? blankToNull(request.address()) : school.getAddress();
        String newEmail = request.contactEmail() != null ? blankToNull(request.contactEmail()) : school.getContactEmail();
        String newPhone = request.contactPhone() != null ? blankToNull(request.contactPhone()) : school.getContactPhone();
        String newTimezone = request.timezone() != null ? validateTimezone(request.timezone()) : school.getTimezone();

        boolean timezoneChanged = !Objects.equals(school.getTimezone(), newTimezone);
        boolean anyChanged = timezoneChanged
                || !Objects.equals(school.getName(), newName)
                || !Objects.equals(school.getAddress(), newAddress)
                || !Objects.equals(school.getContactEmail(), newEmail)
                || !Objects.equals(school.getContactPhone(), newPhone);

        if (anyChanged) {
            Instant now = Instant.now(clock);
            school.updateProfile(newName, newAddress, newEmail, newPhone, newTimezone, now);
            // Cosmetic profile changes do NOT bump scheduling_config_revision;
            // timezone affects calendar/publication date boundaries, so it DOES bump it.
            if (timezoneChanged) {
                school.bumpSchedulingConfigRevision(now);
            }
            school = schoolRepository.saveAndFlush(school);

            auditService.record(new AuditCommand(
                    auth.schoolId(),
                    auth.userId(),
                    "SCHOOL_PROFILE_UPDATED",
                    "school",
                    school.getId(),
                    AuditOutcome.SUCCESS,
                    Map.of("timezoneChanged", timezoneChanged)
            ));
        }

        return toProfileResult(school);
    }

    @Override
    @Transactional(readOnly = true)
    public VersionedResult<SchoolSettingsResponse> getSchoolSettings(AuthorizedSchool auth) {
        SchoolEntity school = schoolRepository.findById(auth.schoolId())
                .orElseThrow(SchoolConfigService::schoolNotFound);
        SchoolSettingsEntity settings = settingsRepository.findById(auth.schoolId())
                .orElseThrow(SchoolConfigService::schoolNotFound);
        return toSettingsResult(school, settings);
    }

    @Override
    @Transactional
    public VersionedResult<SchoolSettingsResponse> updateSchoolSettings(
            AuthorizedSchool auth,
            String ifMatch,
            UpdateSchoolSettingsRequest request
    ) {
        // Global lock order: schools first, then school_settings
        SchoolEntity school = schoolRepository.findByIdForUpdate(auth.schoolId())
                .orElseThrow(SchoolConfigService::schoolNotFound);
        SchoolSettingsEntity settings = settingsRepository.findById(auth.schoolId())
                .orElseThrow(SchoolConfigService::schoolNotFound);

        IfMatchValidator.requireMatches(ifMatch, IfMatchValidator.settingsEtag(settings.getVersionLock()));

        Instant now = Instant.now(clock);
        boolean changed = settings.updatePolicies(
                request.unusedSlotPolicy(),
                request.breakResetsConsecutive(),
                request.defaultMaxConsecutivePeriods(),
                now
        );

        if (changed) {
            school.bumpSchedulingConfigRevision(now);
            settings = settingsRepository.saveAndFlush(settings);
            school = schoolRepository.saveAndFlush(school);

            auditService.record(new AuditCommand(
                    auth.schoolId(),
                    auth.userId(),
                    "SCHOOL_SETTINGS_UPDATED",
                    "school_settings",
                    school.getId(),
                    AuditOutcome.SUCCESS,
                    Map.of(
                            "unusedSlotPolicy", settings.getUnusedSlotPolicy().name(),
                            "breakResetsConsecutive", settings.isBreakResetsConsecutive(),
                            "defaultMaxConsecutivePeriods", settings.getDefaultMaxConsecutivePeriods(),
                            "schedulingConfigRevision", school.getSchedulingConfigRevision()
                    )
            ));
        }

        return toSettingsResult(school, settings);
    }

    @Override
    @Transactional(readOnly = true)
    public ConfigCompletenessResponse getConfigCompleteness(AuthorizedSchool auth, UUID academicYearId) {
        SchoolEntity school = schoolRepository.findById(auth.schoolId())
                .orElseThrow(SchoolConfigService::schoolNotFound);

        Optional<AcademicYearEntity> targetYear;
        if (academicYearId != null) {
            targetYear = yearRepository.findBySchoolIdAndId(auth.schoolId(), academicYearId);
            if (targetYear.isEmpty()) {
                throw new ApiException(
                        HttpStatus.NOT_FOUND,
                        "RESOURCE_NOT_FOUND",
                        "The requested resource was not found."
                );
            }
        } else {
            targetYear = yearRepository.findBySchoolIdAndActiveTrue(auth.schoolId());
        }

        int weeklyCapacity = 0;
        boolean hasCalendar = false;
        if (targetYear.isPresent()) {
            List<WorkingDayLayoutEntity> days =
                    dayLayoutRepository.findBySchoolIdAndAcademicYearIdOrderByDayOfWeekAsc(
                            auth.schoolId(), targetYear.get().getId());
            weeklyCapacity = days.stream()
                    .filter(WorkingDayLayoutEntity::isWorkingDay)
                    .mapToInt(WorkingDayLayoutEntity::getTeachingPeriodCount)
                    .sum();
            hasCalendar = weeklyCapacity > 0;
        }

        List<DiagnosticItem> items = new ArrayList<>();
        List<String> missingSteps = new ArrayList<>();
        List<String> blockingIssues = new ArrayList<>();

        items.add(new DiagnosticItem("SCHOOL_PROFILE", "COMPLETE", "School profile configured.", false));
        items.add(new DiagnosticItem("SCHOOL_SETTINGS", "COMPLETE", "School scheduling policies configured.", false));

        if (targetYear.isPresent()) {
            items.add(new DiagnosticItem("ACADEMIC_YEAR", "COMPLETE",
                    "Academic year '" + targetYear.get().getLabel() + "' is selected.", false));
        } else {
            items.add(new DiagnosticItem("ACADEMIC_YEAR", "MISSING",
                    "Create and activate an academic year.", true));
            missingSteps.add("ACADEMIC_YEAR");
            blockingIssues.add("No active academic year configured.");
        }

        if (hasCalendar) {
            items.add(new DiagnosticItem("ACADEMIC_CALENDAR", "COMPLETE",
                    "Weekly teaching capacity is " + weeklyCapacity + " periods.", false));
        } else {
            items.add(new DiagnosticItem("ACADEMIC_CALENDAR", "MISSING",
                    "Configure working days and teaching periods for the active academic year.", true));
            missingSteps.add("ACADEMIC_CALENDAR");
            blockingIssues.add("No weekly teaching slots configured.");
        }

        // Future modules — explicitly reported honestly as NOT_IMPLEMENTED (blocking generation!)
        String[] deferredCategories = {
                "PRINCIPAL_WORKLOAD",
                "TEACHERS",
                "STANDARDS_AND_DIVISIONS",
                "SUBJECTS",
                "TEACHING_ASSIGNMENTS",
                "SCHEDULING_RULES"
        };
        for (String cat : deferredCategories) {
            items.add(new DiagnosticItem(cat, "NOT_IMPLEMENTED",
                    "This configuration module is not implemented yet.", true));
            missingSteps.add(cat);
        }
        blockingIssues.add("Teachers, academic structure, subjects, assignments, and scheduling engine modules are not implemented yet.");

        String nextAction;
        if (targetYear.isEmpty()) {
            nextAction = "Create and activate an academic year.";
        } else if (!hasCalendar) {
            nextAction = "Configure the weekly academic calendar.";
        } else {
            nextAction = "Await implementation of standards, subjects, teachers, and assignments modules.";
        }

        return new ConfigCompletenessResponse(
                school.getSchedulingConfigRevision(),
                false,
                targetYear.map(AcademicYearEntity::getId).orElse(null),
                weeklyCapacity,
                missingSteps,
                blockingIssues,
                nextAction,
                items
        );
    }

    private static VersionedResult<SchoolProfileResponse> toProfileResult(SchoolEntity school) {
        return new VersionedResult<>(
                new SchoolProfileResponse(
                        school.getId(),
                        school.getName(),
                        school.getAddress(),
                        school.getContactEmail(),
                        school.getContactPhone(),
                        school.getTimezone(),
                        null,
                        school.getSchedulingConfigRevision(),
                        school.getVersionLock()
                ),
                IfMatchValidator.schoolEtag(school.getVersionLock())
        );
    }

    private static VersionedResult<SchoolSettingsResponse> toSettingsResult(
            SchoolEntity school,
            SchoolSettingsEntity settings
    ) {
        return new VersionedResult<>(
                new SchoolSettingsResponse(
                        settings.getUnusedSlotPolicy(),
                        settings.isBreakResetsConsecutive(),
                        settings.getDefaultMaxConsecutivePeriods(),
                        school.getSchedulingConfigRevision(),
                        settings.getVersionLock()
                ),
                IfMatchValidator.settingsEtag(settings.getVersionLock())
        );
    }

    private static String blankToNull(String value) {
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String validateTimezone(String raw) {
        String trimmed = raw.trim();
        try {
            return ZoneId.of(trimmed).getId();
        } catch (DateTimeException ex) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "VALIDATION_FAILED",
                    "One or more fields are invalid.",
                    List.of(new ApiException.FieldViolation("timezone", "INVALID_TIMEZONE", "Unknown IANA timezone identifier."))
            );
        }
    }

    private static ApiException schoolNotFound() {
        return new ApiException(
                HttpStatus.NOT_FOUND,
                "RESOURCE_NOT_FOUND",
                "The requested resource was not found."
        );
    }
}
