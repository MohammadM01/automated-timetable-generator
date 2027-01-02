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
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.ClassCapacityCalculator;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.EffectiveCurriculumResolver;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.EffectiveCurriculumResolver.EffectiveRequirement;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.EffectiveCurriculumResolver.RequirementInput;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.EffectiveCurriculumResolver.ResolvedClassCurriculum;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.EffectiveCurriculumResolver.SubjectInfo;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.RequirementScope;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeacherCapacityCalculator.CapacityResult;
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
    private final TimeSlotRepository timeSlotRepository;
    private final TeacherRepository teacherRepository;
    private final TeacherWorkloadPolicyRepository policyRepository;
    private final TeacherSlotPreferenceRepository preferenceRepository;
    private final StandardRepository standardRepository;
    private final ClassSectionRepository classSectionRepository;
    private final ClassSlotUnavailabilityRepository classUnavailabilityRepository;
    private final SubjectRepository subjectRepository;
    private final SubjectRequirementRepository subjectRequirementRepository;
    private final TeacherSubjectEligibilityRepository eligibilityRepository;
    private final TeachingAssignmentRepository assignmentRepository;
    private final SchedulingRuleProfileRepository ruleProfileRepository;
    private final LockedLessonRepository lockedLessonRepository;
    private final AuditService auditService;
    private final Clock clock;

    SchoolConfigService(
            SchoolRepository schoolRepository,
            SchoolSettingsRepository settingsRepository,
            AcademicYearRepository yearRepository,
            WorkingDayLayoutRepository dayLayoutRepository,
            TimeSlotRepository timeSlotRepository,
            TeacherRepository teacherRepository,
            TeacherWorkloadPolicyRepository policyRepository,
            TeacherSlotPreferenceRepository preferenceRepository,
            StandardRepository standardRepository,
            ClassSectionRepository classSectionRepository,
            ClassSlotUnavailabilityRepository classUnavailabilityRepository,
            SubjectRepository subjectRepository,
            SubjectRequirementRepository subjectRequirementRepository,
            TeacherSubjectEligibilityRepository eligibilityRepository,
            TeachingAssignmentRepository assignmentRepository,
            SchedulingRuleProfileRepository ruleProfileRepository,
            LockedLessonRepository lockedLessonRepository,
            AuditService auditService,
            Clock clock
    ) {
        this.schoolRepository = schoolRepository;
        this.settingsRepository = settingsRepository;
        this.yearRepository = yearRepository;
        this.dayLayoutRepository = dayLayoutRepository;
        this.timeSlotRepository = timeSlotRepository;
        this.teacherRepository = teacherRepository;
        this.policyRepository = policyRepository;
        this.preferenceRepository = preferenceRepository;
        this.standardRepository = standardRepository;
        this.classSectionRepository = classSectionRepository;
        this.classUnavailabilityRepository = classUnavailabilityRepository;
        this.subjectRepository = subjectRepository;
        this.subjectRequirementRepository = subjectRequirementRepository;
        this.eligibilityRepository = eligibilityRepository;
        this.assignmentRepository = assignmentRepository;
        this.ruleProfileRepository = ruleProfileRepository;
        this.lockedLessonRepository = lockedLessonRepository;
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
        List<WorkingDayLayoutEntity> calDays = List.of();
        List<TimeSlotEntity> calSlots = List.of();
        List<TeacherWorkloadPolicyEntity> yearPolicies = List.of();
        List<StandardEntity> allStandards = List.of();
        List<StandardEntity> activeStandards = List.of();
        List<ClassSectionEntity> allSections = List.of();
        List<ClassSectionEntity> activeSections = List.of();
        List<ClassSlotUnavailabilityEntity> allClassUnavails = List.of();
        Map<UUID, List<ClassSlotUnavailabilityEntity>> unavailByClass = Map.of();

        if (targetYear.isPresent()) {
            UUID yId = targetYear.get().getId();
            calDays = dayLayoutRepository.findBySchoolIdAndAcademicYearIdOrderByDayOfWeekAsc(auth.schoolId(), yId);
            weeklyCapacity = calDays.stream()
                    .filter(WorkingDayLayoutEntity::isWorkingDay)
                    .mapToInt(WorkingDayLayoutEntity::getTeachingPeriodCount)
                    .sum();
            hasCalendar = weeklyCapacity > 0;
            if (hasCalendar) {
                calSlots = timeSlotRepository.findBySchoolIdAndAcademicYearIdOrderByWorkingDayLayoutIdAscSequenceNoAsc(
                        auth.schoolId(), yId);
                allClassUnavails = classUnavailabilityRepository.findBySchoolIdAndAcademicYearId(auth.schoolId(), yId);
                unavailByClass = allClassUnavails.stream()
                        .collect(java.util.stream.Collectors.groupingBy(
                                ClassSlotUnavailabilityEntity::getClassSectionId));
            }
            yearPolicies = policyRepository.findBySchoolIdAndAcademicYearId(auth.schoolId(), yId);
            allStandards = standardRepository.findBySchoolIdAndAcademicYearIdOrderBySortOrderAscIdAsc(auth.schoolId(), yId);
            activeStandards = allStandards.stream().filter(StandardEntity::isActive).toList();
            allSections = classSectionRepository.findBySchoolIdAndAcademicYearIdOrderByStandardIdAscSortOrderAscIdAsc(
                    auth.schoolId(), yId);
            activeSections = allSections.stream().filter(ClassSectionEntity::isActive).toList();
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

        // Evaluate implemented Phase 11 teacher & principal readiness (reusing hoisted policy map!)
        SchoolSettingsEntity settings = settingsRepository.findById(auth.schoolId())
                .orElseThrow(SchoolConfigService::schoolNotFound);
        List<TeacherEntity> allTeachers = teacherRepository.findBySchoolIdOrderByDisplayNameAscIdAsc(auth.schoolId());
        List<TeacherEntity> activeTeachers = allTeachers.stream().filter(TeacherEntity::isActive).toList();
        Optional<TeacherEntity> principalTeacher = allTeachers.stream().filter(TeacherEntity::isPrincipalProfile).findFirst();

        Map<UUID, TeacherWorkloadPolicyEntity> policyByTeacher = new java.util.HashMap<>();
        for (TeacherWorkloadPolicyEntity p : yearPolicies) {
            policyByTeacher.put(p.getTeacherId(), p);
        }

        if (targetYear.isPresent() && principalTeacher.isPresent()) {
            TeacherWorkloadPolicyEntity pPolicy = policyByTeacher.get(principalTeacher.get().getId());
            if (pPolicy != null) {
                String msg = pPolicy.isTeachingEnabled()
                        ? "Principal teaching enabled with configured workload policy."
                        : "Principal teaching intentionally disabled (0 periods).";
                items.add(new DiagnosticItem("PRINCIPAL_WORKLOAD", "COMPLETE", msg, false));
            } else {
                items.add(new DiagnosticItem("PRINCIPAL_WORKLOAD", "MISSING",
                        "Configure principal teaching decision for the selected academic year.", true));
                missingSteps.add("PRINCIPAL_WORKLOAD");
                blockingIssues.add("Principal teaching configuration not completed for selected year.");
            }
        } else {
            items.add(new DiagnosticItem("PRINCIPAL_WORKLOAD", "MISSING",
                    "Configure principal teaching decision (enable or explicitly disable teaching).", true));
            missingSteps.add("PRINCIPAL_WORKLOAD");
            blockingIssues.add("Principal teaching decision not configured.");
        }

        if (!activeTeachers.isEmpty()) {
            items.add(new DiagnosticItem("TEACHERS", "COMPLETE",
                    activeTeachers.size() + " active teacher profile(s) configured.", false));
        } else {
            items.add(new DiagnosticItem("TEACHERS", "MISSING",
                    "Add at least one active teacher profile.", true));
            missingSteps.add("TEACHERS");
            blockingIssues.add("No active teachers configured.");
        }

        List<TeacherSlotPreferenceEntity> allPrefs = List.of();
        if (targetYear.isPresent() && hasCalendar && !activeTeachers.isEmpty()) {
            UUID yId = targetYear.get().getId();
            allPrefs = preferenceRepository.findBySchoolIdAndAcademicYearId(auth.schoolId(), yId);
            Map<UUID, List<TeacherSlotPreferenceEntity>> prefsByTeacher = allPrefs.stream()
                    .collect(java.util.stream.Collectors.groupingBy(TeacherSlotPreferenceEntity::getTeacherId));

            int missingPolicies = 0;
            int impossibleTargets = 0;
            for (TeacherEntity t : activeTeachers) {
                TeacherWorkloadPolicyEntity p = policyByTeacher.get(t.getId());
                if (p == null) {
                    missingPolicies++;
                    continue;
                }
                CapacityResult cap = TeacherCapacityAssembler.evaluate(
                        calDays, calSlots, prefsByTeacher.getOrDefault(t.getId(), List.of()),
                        TeacherCapacityAssembler.toPolicyInput(p), settings.isBreakResetsConsecutive()
                );
                if (p.getExactWeeklyTarget() != null && p.getExactWeeklyTarget() > cap.effectiveWeeklyUpperBound()) {
                    impossibleTargets++;
                }
            }
            if (missingPolicies > 0) {
                items.add(new DiagnosticItem("TEACHER_WORKLOAD_POLICIES", "MISSING",
                        missingPolicies + " active teacher(s) lack a workload policy for this year.", true));
                missingSteps.add("TEACHER_WORKLOAD_POLICIES");
                blockingIssues.add(missingPolicies + " active teacher(s) lack a workload policy.");
            } else {
                items.add(new DiagnosticItem("TEACHER_WORKLOAD_POLICIES", "COMPLETE",
                        "All active teachers have workload policies configured.", false));
            }
            if (impossibleTargets > 0) {
                items.add(new DiagnosticItem("WORKLOAD_FEASIBILITY", "INVALID",
                        impossibleTargets + " teacher(s) have an exact weekly target exceeding achievable calendar capacity.", true));
                blockingIssues.add(impossibleTargets + " teacher exact target(s) exceed achievable capacity.");
            }
        }

        // Precompute class capacities ONCE for both Phase 12 & Phase 13 checks!
        Map<UUID, ClassCapacityCalculator.CapacityResult> capByClass = new java.util.HashMap<>();
        if (hasCalendar && !activeSections.isEmpty()) {
            for (ClassSectionEntity cs : activeSections) {
                capByClass.put(cs.getId(), ClassCapacityAssembler.evaluate(
                        calDays, calSlots, unavailByClass.getOrDefault(cs.getId(), List.of())));
            }
        }

        // Evaluate implemented Phase 12 academic structure readiness (zero duplicate queries!)
        if (targetYear.isPresent()) {
            if (activeStandards.isEmpty()) {
                items.add(new DiagnosticItem("STANDARDS_AND_DIVISIONS", "MISSING",
                        "Create at least one active standard for the selected academic year.", true));
                missingSteps.add("STANDARDS_AND_DIVISIONS");
                blockingIssues.add("No active standards configured.");
            } else if (activeSections.isEmpty()) {
                items.add(new DiagnosticItem("STANDARDS_AND_DIVISIONS", "MISSING",
                        "Create at least one active class section (division).", true));
                missingSteps.add("STANDARDS_AND_DIVISIONS");
                blockingIssues.add("No active class sections configured.");
            } else {
                Map<UUID, Long> activePerStd = activeSections.stream()
                        .collect(java.util.stream.Collectors.groupingBy(
                                ClassSectionEntity::getStandardId, java.util.stream.Collectors.counting()));
                long emptyStandards = activeStandards.stream()
                        .filter(s -> activePerStd.getOrDefault(s.getId(), 0L) == 0L)
                        .count();
                if (emptyStandards > 0) {
                    items.add(new DiagnosticItem("STANDARDS_AND_DIVISIONS", "WARNING",
                            emptyStandards + " active standard(s) have no active class sections.", false));
                } else {
                    items.add(new DiagnosticItem("STANDARDS_AND_DIVISIONS", "COMPLETE",
                            activeStandards.size() + " active standard(s) and " + activeSections.size()
                                    + " active class section(s) configured.", false));
                }

                long inactiveStandards = allStandards.size() - activeStandards.size();
                long inactiveSections = allSections.size() - activeSections.size();
                if (inactiveStandards > 0 || inactiveSections > 0) {
                    items.add(new DiagnosticItem("INACTIVE_ACADEMIC_STRUCTURE", "WARNING",
                            inactiveStandards + " inactive standard(s) and " + inactiveSections
                                    + " inactive class section(s) exist (excluded from scheduling).", false));
                }

                if (hasCalendar) {
                    long zeroCapacityClasses = activeSections.stream()
                            .filter(cs -> capByClass.get(cs.getId()).effectiveAvailablePeriods() == 0)
                            .count();
                    if (zeroCapacityClasses > 0) {
                        items.add(new DiagnosticItem("CLASS_CAPACITY", "INVALID",
                                zeroCapacityClasses + " active class section(s) have zero available teaching slots.", true));
                        blockingIssues.add(zeroCapacityClasses + " active class section(s) have zero available teaching slots.");
                    }
                }
            }
        } else {
            items.add(new DiagnosticItem("STANDARDS_AND_DIVISIONS", "MISSING",
                    "Activate an academic year before configuring standards and class sections.", true));
            missingSteps.add("STANDARDS_AND_DIVISIONS");
        }

        // Evaluate implemented Phase 13 subjects, curriculum, overrides & teacher eligibilities (reusing hoisted loads!)
        List<SubjectEntity> allSubjects = subjectRepository.findBySchoolIdOrderByNameAscIdAsc(auth.schoolId());
        long activeSubjectCount = allSubjects.stream().filter(SubjectEntity::isActive).count();
        if (activeSubjectCount == 0) {
            items.add(new DiagnosticItem("SUBJECTS", "MISSING",
                    "Create at least one active subject in the catalogue.", true));
            missingSteps.add("SUBJECTS");
            blockingIssues.add("No active subjects configured.");
        } else {
            items.add(new DiagnosticItem("SUBJECTS", "COMPLETE",
                    activeSubjectCount + " active subject(s) configured.", false));
        }

        if (targetYear.isPresent() && activeSubjectCount > 0) {
            UUID yId = targetYear.get().getId();
            List<SubjectRequirementEntity> allReqs =
                    subjectRequirementRepository.findBySchoolIdAndAcademicYearId(auth.schoolId(), yId);
            Map<UUID, SubjectInfo> subjectMap = new java.util.HashMap<>();
            for (SubjectEntity s : allSubjects) {
                subjectMap.put(s.getId(), CurriculumService.toSubjectInfo(s));
            }

            List<RequirementInput> stdInputs = CurriculumService.toInputs(allReqs, RequirementScope.STANDARD);
            List<RequirementInput> ovInputs = CurriculumService.toInputs(allReqs, RequirementScope.CLASS_OVERRIDE);

            // Eligible active teaching-enabled teachers (excluding disabled principal!)
            Map<UUID, Boolean> teachingEnabledByTeacher = new java.util.HashMap<>();
            for (TeacherWorkloadPolicyEntity p : yearPolicies) {
                teachingEnabledByTeacher.put(p.getTeacherId(), p.isTeachingEnabled());
            }
            java.util.Set<UUID> eligibleActiveTeacherIds = new java.util.HashSet<>();
            for (TeacherEntity t : activeTeachers) {
                Boolean enabled = teachingEnabledByTeacher.get(t.getId());
                if (enabled == null || Boolean.TRUE.equals(enabled)) {
                    eligibleActiveTeacherIds.add(t.getId());
                }
            }
            List<TeacherSubjectEligibilityEntity> allEligs = eligibilityRepository.findBySchoolId(auth.schoolId());

            long stdsWithoutReqs = activeStandards.stream()
                    .filter(st -> stdInputs.stream().noneMatch(r -> r.active() && r.standardId().equals(st.getId())))
                    .count();
            long classesWithoutCurr = 0;
            long overloadedClasses = 0;
            long doubleBlockDeficitClasses = 0;
            long unallocatedClasses = 0;
            java.util.Set<String> uncoveredPairs = new java.util.HashSet<>();

            for (ClassSectionEntity cs : activeSections) {
                ClassCapacityCalculator.CapacityResult cap = capByClass.get(cs.getId());
                ResolvedClassCurriculum resolved = EffectiveCurriculumResolver.resolve(
                        cs.getId(), cs.getStandardId(), stdInputs, ovInputs, subjectMap, cap);
                if (resolved.requirements().isEmpty()) {
                    classesWithoutCurr++;
                }
                if (resolved.excessDemandPeriods() > 0) {
                    overloadedClasses++;
                }
                if (resolved.remainingUnallocatedPeriods() > 0 && resolved.totalRequiredPeriods() > 0) {
                    unallocatedClasses++;
                }
                if (resolved.diagnostics().stream().anyMatch(d ->
                        "DOUBLE_BLOCK_CAPACITY_EXCEEDED".equals(d.code())
                                || "NO_ADJACENT_SLOTS_FOR_DOUBLE_BLOCK".equals(d.code()))) {
                    doubleBlockDeficitClasses++;
                }
                for (EffectiveRequirement er : resolved.requirements()) {
                    if (er.weeklyPeriods() == 0) {
                        continue;
                    }
                    boolean hasTeacher = allEligs.stream().anyMatch(el ->
                            eligibleActiveTeacherIds.contains(el.getTeacherId())
                                    && el.getSubjectId().equals(er.subjectId())
                                    && (el.getStandardId() == null
                                    || (yId.equals(el.getAcademicYearId()) && er.standardId().equals(el.getStandardId()))));
                    if (!hasTeacher) {
                        uncoveredPairs.add(er.standardId() + ":" + er.subjectId());
                    }
                }
            }

            if (overloadedClasses > 0 || doubleBlockDeficitClasses > 0) {
                items.add(new DiagnosticItem("CURRICULUM_REQUIREMENTS", "INVALID",
                        overloadedClasses + " class(es) exceed slot capacity; "
                                + doubleBlockDeficitClasses + " class(es) exceed double-block capacity.", true));
                blockingIssues.add("One or more classes have infeasible curriculum or double-block demand.");
            } else if (stdsWithoutReqs > 0 || classesWithoutCurr > 0) {
                items.add(new DiagnosticItem("CURRICULUM_REQUIREMENTS", "MISSING",
                        stdsWithoutReqs + " active standard(s) and " + classesWithoutCurr
                                + " class section(s) lack curriculum requirements.", true));
                missingSteps.add("CURRICULUM_REQUIREMENTS");
                blockingIssues.add("Incomplete curriculum requirements.");
            } else {
                items.add(new DiagnosticItem("CURRICULUM_REQUIREMENTS", "COMPLETE",
                        "All active classes have valid effective curriculum requirements.", false));
            }
            if (unallocatedClasses > 0) {
                items.add(new DiagnosticItem("UNALLOCATED_CLASS_CAPACITY", "WARNING",
                        unallocatedClasses + " active class section(s) have unused teaching slots.", false));
            }
            if (!uncoveredPairs.isEmpty()) {
                items.add(new DiagnosticItem("TEACHER_ELIGIBILITIES", "MISSING",
                        uncoveredPairs.size() + " required standard-subject pair(s) have no eligible active teacher.", true));
                missingSteps.add("TEACHER_ELIGIBILITIES");
                blockingIssues.add(uncoveredPairs.size() + " required standard-subject pair(s) lack an eligible active teacher.");
            } else if (!activeSections.isEmpty()) {
                items.add(new DiagnosticItem("TEACHER_ELIGIBILITIES", "COMPLETE",
                        "Every required standard-subject has at least one eligible active teacher.", false));
            }
            // Evaluate Phase 14 teaching assignments & workload reconciliation using already-hoisted data!
            List<TeachingAssignmentEntity> activeAssignments =
                    assignmentRepository.findBySchoolIdAndAcademicYearIdAndActiveTrue(auth.schoolId(), yId);
            var ctx = TeachingAssignmentBatchLoader.buildContext(
                    yId, settings.isBreakResetsConsecutive(), settings.getDefaultMaxConsecutivePeriods(), calDays, calSlots,
                    allStandards, allSections, allClassUnavails, allSubjects, allReqs,
                    allTeachers, yearPolicies, allPrefs, allEligs, activeAssignments
            );
            var cov = ctx.coverage();
            if (cov.totalRequiredPeriods() == 0) {
                items.add(new DiagnosticItem("TEACHING_ASSIGNMENTS", "MISSING",
                        "Configure curriculum requirements before assigning teachers.", true));
                missingSteps.add("TEACHING_ASSIGNMENTS");
            } else if (cov.invalidAssignmentCount() > 0 || cov.overloadedTeacherCount() > 0) {
                items.add(new DiagnosticItem("TEACHING_ASSIGNMENTS", "INVALID",
                        cov.invalidAssignmentCount() + " invalid assignment(s); "
                                + cov.overloadedTeacherCount() + " overloaded teacher(s); "
                                + cov.totalUnassignedPeriods() + " unassigned period(s).", true));
                blockingIssues.add("One or more teaching assignments are invalid or overload a teacher.");
            } else if (cov.totalUnassignedPeriods() > 0) {
                items.add(new DiagnosticItem("TEACHING_ASSIGNMENTS", "MISSING",
                        cov.totalUnassignedPeriods() + " required period(s) remain unassigned across "
                                + (cov.partiallyCoveredClasses() + cov.unassignedClasses()) + " class(es).", true));
                missingSteps.add("TEACHING_ASSIGNMENTS");
                blockingIssues.add(cov.totalUnassignedPeriods() + " required period(s) remain unassigned.");
            } else if (cov.teachersBelowExactTargetCount() > 0) {
                items.add(new DiagnosticItem("TEACHING_ASSIGNMENTS", "MISSING",
                        cov.teachersBelowExactTargetCount() + " teacher(s) are below their configured exact weekly target.", true));
                missingSteps.add("TEACHING_ASSIGNMENTS");
                blockingIssues.add(cov.teachersBelowExactTargetCount() + " teacher(s) remain below exact target.");
            } else {
                items.add(new DiagnosticItem("TEACHING_ASSIGNMENTS", "COMPLETE",
                        "All " + cov.totalRequiredPeriods() + " required period(s) are validly covered.", false));
            }
        } else {
            items.add(new DiagnosticItem("TEACHING_ASSIGNMENTS", "MISSING",
                    "Activate an academic year and configure subjects before assigning teachers.", true));
            missingSteps.add("TEACHING_ASSIGNMENTS");
        }

        // Evaluate Phase 14.1 scheduling rules & locked lessons (default profile is sufficient; 0 locks is valid!)
        if (targetYear.isPresent()) {
            UUID yId = targetYear.get().getId();
            Optional<SchedulingRuleProfileEntity> defProf =
                    ruleProfileRepository.findBySchoolIdAndAcademicYearIdAndIsDefaultTrue(auth.schoolId(), yId);
            String profMsg = defProf.isPresent()
                    ? "Active rule profile '" + defProf.get().getName() + "' (v" + defProf.get().getProfileVersion() + ")."
                    : "Using default 'Balanced Default' rule profile (custom profile optional).";
            items.add(new DiagnosticItem("SCHEDULING_RULES", "COMPLETE", profMsg, false));

            long lockCount = lockedLessonRepository.findBySchoolIdAndAcademicYearId(auth.schoolId(), yId).size();
            items.add(new DiagnosticItem("LOCKED_LESSONS", "COMPLETE",
                    lockCount == 0
                            ? "0 locked lessons configured (optional)."
                            : lockCount + " locked lesson(s) configured and DB-constraint protected.",
                    false));
        } else {
            items.add(new DiagnosticItem("SCHEDULING_RULES", "MISSING",
                    "Activate an academic year to review scheduling rules.", true));
            missingSteps.add("SCHEDULING_RULES");
        }

        // Non-blocking warning for obvious placeholder teacher names (e.g., NEW-1, NEW-2, TBD, Teacher 1)
        List<String> placeholderTeachers = activeTeachers.stream()
                .map(TeacherEntity::getDisplayName)
                .filter(SchoolConfigService::isObviousPlaceholderTeacherName)
                .toList();
        if (!placeholderTeachers.isEmpty()) {
            String samples = placeholderTeachers.stream().limit(5).reduce((a, b) -> a + ", " + b).orElse("");
            String suffix = placeholderTeachers.size() > 5 ? " (+" + (placeholderTeachers.size() - 5) + " more)" : "";
            items.add(new DiagnosticItem("PLACEHOLDER_TEACHER_NAMES", "WARNING",
                    placeholderTeachers.size() + " active teacher(s) appear to have placeholder names: "
                            + samples + suffix + ". Update them on the Teachers page before publishing.",
                    false));
        }

        // Phase 15.5 asynchronous CP-SAT scheduling engine and independent validator are live.
        items.add(new DiagnosticItem("SCHEDULING_ENGINE", "COMPLETE",
                "Asynchronous CP-SAT scheduling engine and independent validator are ready.", false));

        String nextAction;
        if (targetYear.isEmpty()) {
            nextAction = "Create and activate an academic year.";
        } else if (!hasCalendar) {
            nextAction = "Configure the weekly academic calendar.";
        } else if (principalTeacher.isEmpty()) {
            nextAction = "Configure principal teaching profile.";
        } else if (activeTeachers.isEmpty()) {
            nextAction = "Create teacher profiles and workload policies.";
        } else if (missingSteps.contains("STANDARDS_AND_DIVISIONS")) {
            nextAction = "Configure active standards and class sections.";
        } else if (missingSteps.contains("SUBJECTS")) {
            nextAction = "Create subjects in the catalogue.";
        } else if (missingSteps.contains("CURRICULUM_REQUIREMENTS")) {
            nextAction = "Configure standard subject requirements.";
        } else if (missingSteps.contains("TEACHER_ELIGIBILITIES")) {
            nextAction = "Assign eligible subjects to active teachers.";
        } else if (missingSteps.contains("TEACHING_ASSIGNMENTS")) {
            nextAction = "Complete valid teaching assignments for all required subjects.";
        } else {
            nextAction = "Ready to generate timetables.";
        }

        boolean readyForGeneration = targetYear.isPresent()
                && missingSteps.isEmpty()
                && blockingIssues.isEmpty();

        return new ConfigCompletenessResponse(
                school.getSchedulingConfigRevision(),
                readyForGeneration,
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

    private static final java.util.regex.Pattern PLACEHOLDER_TEACHER_NAME = java.util.regex.Pattern.compile(
            "^(?i)(new[-_ ]?\\d+|teacher[-_ ]?\\d+|temp[-_ ]?\\d+|staff[-_ ]?\\d+|t[-_ ]?\\d+|tbd|n/?a|placeholder.*|unnamed.*)$"
    );

    static boolean isObviousPlaceholderTeacherName(String displayName) {
        if (displayName == null) return false;
        String trimmed = displayName.trim();
        return !trimmed.isEmpty() && PLACEHOLDER_TEACHER_NAME.matcher(trimmed).matches();
    }

    private static ApiException schoolNotFound() {
        return new ApiException(
                HttpStatus.NOT_FOUND,
                "RESOURCE_NOT_FOUND",
                "The requested resource was not found."
        );
    }
}
