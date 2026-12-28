package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import io.github.mohammadm01.ismtimetables.audit.application.AuditCommand;
import io.github.mohammadm01.ismtimetables.audit.application.AuditService;
import io.github.mohammadm01.ismtimetables.audit.domain.AuditOutcome;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchedulingConfigDtos.CreateLockedLessonRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchedulingConfigDtos.CreateRuleProfileRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchedulingConfigDtos.EffectiveSubjectSlotPrefDto;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchedulingConfigDtos.LockedLessonListResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchedulingConfigDtos.LockedLessonResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchedulingConfigDtos.MoveLockedLessonRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchedulingConfigDtos.ReplaceSubjectSlotPrefsRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchedulingConfigDtos.RuleProfileListResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchedulingConfigDtos.RuleProfileResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchedulingConfigDtos.SoftWeightsDto;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchedulingConfigDtos.SubjectSlotPrefItemDto;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchedulingConfigDtos.SubjectSlotPrefsResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchedulingConfigDtos.UpdateRuleProfileRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.VersionedResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.SchedulingConfigOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AcademicYearStatus;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AvailabilityState;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.ClassCapacityCalculator;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.EffectiveCurriculumResolver.EffectiveRequirement;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.EffectiveCurriculumResolver.ResolvedClassCurriculum;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.EffectiveCurriculumResolver.SubjectInfo;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.LockedLessonValidator;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.LockedLessonValidator.AssignmentDemandBalance;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.LockedLessonValidator.AssignmentMeta;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.LockedLessonValidator.CalendarDaySlots;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.LockedLessonValidator.EvaluatedLock;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.LockedLessonValidator.LockInput;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.LockedLessonValidator.LockReconciliationResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.LockedLessonValidator.ResidualIntersectionResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.LockedLessonValidator.SlotRef;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.LockedLessonValidator.TeacherMeta;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.PreferenceType;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.RequirementScope;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingDisplayMetadata;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingInputSnapshot;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingInputSnapshot.AssignmentSnapshot;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingInputSnapshot.ClassSnapshot;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingInputSnapshot.LockedLessonSnapshot;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingInputSnapshot.SlotSnapshot;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingInputSnapshot.SubjectSlotPrefSnapshot;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingInputSnapshot.TeacherSnapshot;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingRulesPolicy;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingRulesPolicy.SoftWeights;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SlotType;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SubjectSlotPreferenceType;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeacherCapacityCalculator;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeacherCapacityCalculator.PolicyInput;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeacherCapacityCalculator.ResidualCapacityResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeacherCapacityCalculator.ResidualDayInput;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeacherCapacityCalculator.ResidualSlotInput;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeachingCoverageResolver.EvaluatedAssignment;
import io.github.mohammadm01.ismtimetables.schoolconfig.persistence.TeachingAssignmentBatchLoader.YearContext;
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
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manages Phase 14.1 Scheduling Rule Profiles, Subject Slot Preferences (FR-028),
 * Pre-Placed Locked Lessons (CON-H17) with DB-backed multi-slot occupancy,
 * and consistent immutable solver-independent {@link SchedulingInputSnapshot} assembly.
 * <p>
 * Participates in the established application lock hierarchy under PostgreSQL READ COMMITTED:
 * {@code schools} → {@code academic_years} → {@code standards} → {@code class_sections} →
 * {@code subjects} → {@code teachers} → {@code teaching_assignments} →
 * {@code scheduling_rule_profiles} / {@code locked_lessons}.
 */
@Service
class SchedulingConfigService implements
        SchedulingConfigOperations.RuleProfiles,
        SchedulingConfigOperations.SubjectPreferences,
        SchedulingConfigOperations.LockedLessons,
        SchedulingConfigOperations.SchedulingInputs {

    private static final List<String> DEFERRED_SOFT_CONSTRAINTS = List.of("CON-S08", "CON-S10");

    private final SchoolRepository schoolRepository;
    private final SchoolSettingsRepository settingsRepository;
    private final AcademicYearRepository yearRepository;
    private final WorkingDayLayoutRepository dayLayoutRepository;
    private final TimeSlotRepository timeSlotRepository;
    private final StandardRepository standardRepository;
    private final ClassSectionRepository classSectionRepository;
    private final ClassSlotUnavailabilityRepository classUnavailabilityRepository;
    private final SubjectRepository subjectRepository;
    private final TeacherRepository teacherRepository;
    private final TeacherWorkloadPolicyRepository policyRepository;
    private final TeacherSlotPreferenceRepository teacherPrefRepository;
    private final TeachingAssignmentRepository assignmentRepository;
    private final SchedulingRuleProfileRepository profileRepository;
    private final SubjectSlotPreferenceRepository subjectPrefRepository;
    private final LockedLessonRepository lockRepository;
    private final LockedLessonSlotRepository lockSlotRepository;
    private final TeachingAssignmentBatchLoader batchLoader;
    private final AuditService auditService;
    private final EntityManager entityManager;
    private final Clock clock;

    SchedulingConfigService(
            SchoolRepository schoolRepository,
            SchoolSettingsRepository settingsRepository,
            AcademicYearRepository yearRepository,
            WorkingDayLayoutRepository dayLayoutRepository,
            TimeSlotRepository timeSlotRepository,
            StandardRepository standardRepository,
            ClassSectionRepository classSectionRepository,
            ClassSlotUnavailabilityRepository classUnavailabilityRepository,
            SubjectRepository subjectRepository,
            TeacherRepository teacherRepository,
            TeacherWorkloadPolicyRepository policyRepository,
            TeacherSlotPreferenceRepository teacherPrefRepository,
            TeachingAssignmentRepository assignmentRepository,
            SchedulingRuleProfileRepository profileRepository,
            SubjectSlotPreferenceRepository subjectPrefRepository,
            LockedLessonRepository lockRepository,
            LockedLessonSlotRepository lockSlotRepository,
            TeachingAssignmentBatchLoader batchLoader,
            AuditService auditService,
            EntityManager entityManager,
            Clock clock
    ) {
        this.schoolRepository = schoolRepository;
        this.settingsRepository = settingsRepository;
        this.yearRepository = yearRepository;
        this.dayLayoutRepository = dayLayoutRepository;
        this.timeSlotRepository = timeSlotRepository;
        this.standardRepository = standardRepository;
        this.classSectionRepository = classSectionRepository;
        this.classUnavailabilityRepository = classUnavailabilityRepository;
        this.subjectRepository = subjectRepository;
        this.teacherRepository = teacherRepository;
        this.policyRepository = policyRepository;
        this.teacherPrefRepository = teacherPrefRepository;
        this.assignmentRepository = assignmentRepository;
        this.profileRepository = profileRepository;
        this.subjectPrefRepository = subjectPrefRepository;
        this.lockRepository = lockRepository;
        this.lockSlotRepository = lockSlotRepository;
        this.batchLoader = batchLoader;
        this.auditService = auditService;
        this.entityManager = entityManager;
        this.clock = clock;
    }

    // =========================================================================
    // Rule Profiles
    // =========================================================================

    @Override
    @Transactional(readOnly = true)
    public RuleProfileListResponse listProfiles(AuthorizedSchool auth, UUID yearId) {
        SchoolEntity school = schoolRepository.findById(auth.schoolId()).orElseThrow(SchedulingConfigService::notFound);
        yearRepository.findBySchoolIdAndId(auth.schoolId(), yearId).orElseThrow(SchedulingConfigService::notFound);
        List<RuleProfileResponse> items = profileRepository
                .findBySchoolIdAndAcademicYearIdOrderByIsDefaultDescNameAscIdAsc(auth.schoolId(), yearId)
                .stream()
                .map(p -> toProfileResponse(p, school.getSchedulingConfigRevision()))
                .toList();
        return new RuleProfileListResponse(items);
    }

    @Override
    @Transactional(readOnly = true)
    public VersionedResult<RuleProfileResponse> getEffectiveProfile(AuthorizedSchool auth, UUID yearId) {
        SchoolEntity school = schoolRepository.findById(auth.schoolId()).orElseThrow(SchedulingConfigService::notFound);
        yearRepository.findBySchoolIdAndId(auth.schoolId(), yearId).orElseThrow(SchedulingConfigService::notFound);
        Optional<SchedulingRuleProfileEntity> def =
                profileRepository.findBySchoolIdAndAcademicYearIdAndIsDefaultTrue(auth.schoolId(), yearId);
        if (def.isEmpty()) {
            return new VersionedResult<>(
                    new RuleProfileResponse(
                            null, yearId, SchedulingRulesPolicy.DEFAULT_PROFILE_NAME, true, false,
                            SoftWeightsDto.fromDomain(SchedulingRulesPolicy.DEFAULT_WEIGHTS),
                            SchedulingRulesPolicy.IMMUTABLE_HARD_CONSTRAINTS,
                            DEFERRED_SOFT_CONSTRAINTS, 1, school.getSchedulingConfigRevision(), -1L
                    ),
                    "\"rp-default\""
            );
        }
        SchedulingRuleProfileEntity p = def.get();
        return new VersionedResult<>(
                toProfileResponse(p, school.getSchedulingConfigRevision()),
                IfMatchValidator.ruleProfileEtag(p.getId(), p.getVersionLock())
        );
    }

    @Override
    @Transactional
    public VersionedResult<RuleProfileResponse> createProfile(
            AuthorizedSchool auth,
            UUID yearId,
            CreateRuleProfileRequest request
    ) {
        SchoolEntity school = schoolRepository.findByIdForUpdate(auth.schoolId())
                .orElseThrow(SchedulingConfigService::notFound);
        AcademicYearEntity year = yearRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), yearId)
                .orElseThrow(SchedulingConfigService::notFound);
        if (year.getStatus() == AcademicYearStatus.ARCHIVED) {
            throw archivedYear();
        }
        String name = request.name().trim();
        validateWeights(request.weights());

        boolean hasDefault = profileRepository.findBySchoolIdAndAcademicYearIdAndIsDefaultTrue(auth.schoolId(), yearId).isPresent();
        boolean makeDefault = !hasDefault || Boolean.TRUE.equals(request.activateAsDefault());
        Instant now = Instant.now(clock);

        if (makeDefault && hasDefault) {
            demoteCurrentDefault(auth.schoolId(), yearId, now);
        }
        SoftWeights w = request.weights().toDomain();
        SchedulingRuleProfileEntity saved;
        try {
            saved = profileRepository.saveAndFlush(new SchedulingRuleProfileEntity(
                    auth.schoolId(), yearId, name, makeDefault,
                    w.balancedDailyLoad(), w.minimizeTeacherGaps(), w.subjectDistribution(),
                    w.preferredMorningSubjects(), w.avoidLateSubjects(), w.preferredTeacherPeriods(),
                    w.balancedFreeSpread(), w.avoidAdjacentSingles(), now
            ));
        } catch (DataIntegrityViolationException ex) {
            throw new ApiException(HttpStatus.CONFLICT, "DUPLICATE_RESOURCE",
                    "A scheduling rule profile with this name already exists for this academic year.");
        }

        if (makeDefault) {
            school.bumpSchedulingConfigRevision(now);
            schoolRepository.saveAndFlush(school);
        }
        auditService.record(new AuditCommand(
                auth.schoolId(), auth.userId(), "RULE_PROFILE_CREATED", "scheduling_rule_profile",
                saved.getId(), AuditOutcome.SUCCESS,
                Map.of("academicYearId", yearId.toString(), "isDefault", makeDefault,
                        "schedulingConfigRevision", school.getSchedulingConfigRevision())
        ));
        return new VersionedResult<>(
                toProfileResponse(saved, school.getSchedulingConfigRevision()),
                IfMatchValidator.ruleProfileEtag(saved.getId(), saved.getVersionLock())
        );
    }

    @Override
    @Transactional
    public VersionedResult<RuleProfileResponse> updateProfile(
            AuthorizedSchool auth,
            UUID yearId,
            UUID profileId,
            String ifMatch,
            UpdateRuleProfileRequest request
    ) {
        SchoolEntity school = schoolRepository.findByIdForUpdate(auth.schoolId())
                .orElseThrow(SchedulingConfigService::notFound);
        AcademicYearEntity year = yearRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), yearId)
                .orElseThrow(SchedulingConfigService::notFound);
        if (year.getStatus() == AcademicYearStatus.ARCHIVED) {
            throw archivedYear();
        }
        SchedulingRuleProfileEntity profile = profileRepository
                .findBySchoolIdAndAcademicYearIdAndIdForUpdate(auth.schoolId(), yearId, profileId)
                .orElseThrow(SchedulingConfigService::notFound);
        IfMatchValidator.requireMatches(ifMatch, IfMatchValidator.ruleProfileEtag(profile.getId(), profile.getVersionLock()));
        validateWeights(request.weights());

        Instant now = Instant.now(clock);
        SoftWeights w = request.weights().toDomain();
        boolean changed;
        try {
            changed = profile.updateWeights(
                    request.name().trim(),
                    w.balancedDailyLoad(), w.minimizeTeacherGaps(), w.subjectDistribution(),
                    w.preferredMorningSubjects(), w.avoidLateSubjects(), w.preferredTeacherPeriods(),
                    w.balancedFreeSpread(), w.avoidAdjacentSingles(), now
            );
            if (changed) {
                profile = profileRepository.saveAndFlush(profile);
            }
        } catch (DataIntegrityViolationException ex) {
            throw new ApiException(HttpStatus.CONFLICT, "DUPLICATE_RESOURCE",
                    "A scheduling rule profile with this name already exists for this academic year.");
        }

        if (changed) {
            if (profile.isDefault()) {
                school.bumpSchedulingConfigRevision(now);
                schoolRepository.saveAndFlush(school);
            }
            auditService.record(new AuditCommand(
                    auth.schoolId(), auth.userId(), "RULE_PROFILE_UPDATED", "scheduling_rule_profile",
                    profile.getId(), AuditOutcome.SUCCESS,
                    Map.of("academicYearId", yearId.toString(), "profileVersion", profile.getProfileVersion(),
                            "schedulingConfigRevision", school.getSchedulingConfigRevision())
            ));
        }
        return new VersionedResult<>(
                toProfileResponse(profile, school.getSchedulingConfigRevision()),
                IfMatchValidator.ruleProfileEtag(profile.getId(), profile.getVersionLock())
        );
    }

    @Override
    @Transactional
    public VersionedResult<RuleProfileResponse> resetDefaults(
            AuthorizedSchool auth,
            UUID yearId,
            UUID profileId,
            String ifMatch
    ) {
        SchedulingRuleProfileEntity current = profileRepository
                .findBySchoolIdAndAcademicYearIdAndId(auth.schoolId(), yearId, profileId)
                .orElseThrow(SchedulingConfigService::notFound);
        return updateProfile(auth, yearId, profileId, ifMatch, new UpdateRuleProfileRequest(
                current.getName(), SoftWeightsDto.fromDomain(SchedulingRulesPolicy.DEFAULT_WEIGHTS)));
    }

    @Override
    @Transactional
    public VersionedResult<RuleProfileResponse> activateProfile(
            AuthorizedSchool auth,
            UUID yearId,
            UUID profileId,
            String ifMatch
    ) {
        SchoolEntity school = schoolRepository.findByIdForUpdate(auth.schoolId())
                .orElseThrow(SchedulingConfigService::notFound);
        AcademicYearEntity year = yearRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), yearId)
                .orElseThrow(SchedulingConfigService::notFound);
        if (year.getStatus() == AcademicYearStatus.ARCHIVED) {
            throw archivedYear();
        }
        SchedulingRuleProfileEntity target = profileRepository
                .findBySchoolIdAndAcademicYearIdAndIdForUpdate(auth.schoolId(), yearId, profileId)
                .orElseThrow(SchedulingConfigService::notFound);
        IfMatchValidator.requireMatches(ifMatch, IfMatchValidator.ruleProfileEtag(target.getId(), target.getVersionLock()));
        if (target.isDefault()) {
            return new VersionedResult<>(
                    toProfileResponse(target, school.getSchedulingConfigRevision()),
                    IfMatchValidator.ruleProfileEtag(target.getId(), target.getVersionLock())
            );
        }
        Instant now = Instant.now(clock);
        demoteCurrentDefault(auth.schoolId(), yearId, now);
        // Set default via JPQL/entity replacement cleanly
        entityManager.createQuery("UPDATE SchedulingRuleProfileEntity p SET p.isDefault = true, p.updatedAt = :now "
                        + "WHERE p.id = :id")
                .setParameter("now", now)
                .setParameter("id", target.getId())
                .executeUpdate();
        entityManager.flush();
        entityManager.refresh(target);
        school.bumpSchedulingConfigRevision(now);
        schoolRepository.saveAndFlush(school);
        auditService.record(new AuditCommand(
                auth.schoolId(), auth.userId(), "RULE_PROFILE_ACTIVATED", "scheduling_rule_profile",
                target.getId(), AuditOutcome.SUCCESS,
                Map.of("academicYearId", yearId.toString(), "schedulingConfigRevision", school.getSchedulingConfigRevision())
        ));
        return new VersionedResult<>(
                toProfileResponse(target, school.getSchedulingConfigRevision()),
                IfMatchValidator.ruleProfileEtag(target.getId(), target.getVersionLock())
        );
    }

    private void demoteCurrentDefault(UUID schoolId, UUID yearId, Instant now) {
        entityManager.createQuery("UPDATE SchedulingRuleProfileEntity p SET p.isDefault = false, p.updatedAt = :now "
                        + "WHERE p.schoolId = :sid AND p.academicYearId = :yid AND p.isDefault = true")
                .setParameter("now", now)
                .setParameter("sid", schoolId)
                .setParameter("yid", yearId)
                .executeUpdate();
        entityManager.flush();
    }

    // =========================================================================
    // Subject Slot Preferences (FR-028)
    // =========================================================================

    @Override
    @Transactional(readOnly = true)
    public VersionedResult<SubjectSlotPrefsResponse> getStandardPrefs(
            AuthorizedSchool auth,
            UUID yearId,
            UUID standardId,
            UUID subjectId
    ) {
        SchoolEntity school = schoolRepository.findById(auth.schoolId()).orElseThrow(SchedulingConfigService::notFound);
        AcademicYearEntity year = yearRepository.findBySchoolIdAndId(auth.schoolId(), yearId)
                .orElseThrow(SchedulingConfigService::notFound);
        StandardEntity std = standardRepository.findBySchoolIdAndAcademicYearIdAndId(auth.schoolId(), yearId, standardId)
                .orElseThrow(SchedulingConfigService::notFound);
        subjectRepository.findBySchoolIdAndId(auth.schoolId(), subjectId).orElseThrow(SchedulingConfigService::notFound);

        Map<UUID, SlotRef> slotMap = loadSlotRefMap(auth.schoolId(), yearId);
        List<SubjectSlotPreferenceEntity> direct = subjectPrefRepository
                .findBySchoolIdAndAcademicYearIdAndScopeTypeAndStandardIdAndSubjectId(
                        auth.schoolId(), yearId, RequirementScope.STANDARD, standardId, subjectId);

        List<SubjectSlotPrefItemDto> directDtos = toPrefDtos(direct);
        List<EffectiveSubjectSlotPrefDto> effDtos = direct.stream()
                .map(p -> toEffectiveDto(p, slotMap.get(p.getTimeSlotId()), "STANDARD", false))
                .sorted(Comparator.comparingInt(EffectiveSubjectSlotPrefDto::dayOfWeek)
                        .thenComparingInt(EffectiveSubjectSlotPrefDto::sequenceNo))
                .toList();
        return new VersionedResult<>(
                new SubjectSlotPrefsResponse(yearId, "STANDARD", standardId, null, subjectId,
                        std.getSubjectPrefRevision(), year.getCalendarRevision(),
                        school.getSchedulingConfigRevision(), directDtos, effDtos),
                IfMatchValidator.subjectPrefStdEtag(std.getSubjectPrefRevision(), year.getCalendarRevision())
        );
    }

    @Override
    @Transactional
    public VersionedResult<SubjectSlotPrefsResponse> replaceStandardPrefs(
            AuthorizedSchool auth,
            UUID yearId,
            UUID standardId,
            UUID subjectId,
            String ifMatch,
            ReplaceSubjectSlotPrefsRequest request
    ) {
        SchoolEntity school = schoolRepository.findByIdForUpdate(auth.schoolId())
                .orElseThrow(SchedulingConfigService::notFound);
        AcademicYearEntity year = yearRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), yearId)
                .orElseThrow(SchedulingConfigService::notFound);
        StandardEntity std = standardRepository.findBySchoolIdAndAcademicYearIdAndIdForUpdate(
                        auth.schoolId(), yearId, standardId)
                .orElseThrow(SchedulingConfigService::notFound);
        SubjectEntity subj = subjectRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), subjectId)
                .orElseThrow(SchedulingConfigService::notFound);
        if (year.getStatus() == AcademicYearStatus.ARCHIVED) {
            throw archivedYear();
        }
        if (!std.isActive() || !subj.isActive()) {
            throw conflict("Cannot configure slot preferences for an inactive standard or subject.");
        }
        IfMatchValidator.requireMatches(ifMatch,
                IfMatchValidator.subjectPrefStdEtag(std.getSubjectPrefRevision(), year.getCalendarRevision()));

        Map<UUID, SlotRef> slotMap = loadSlotRefMap(auth.schoolId(), yearId);
        validatePrefItems(request.preferences(), slotMap);

        List<SubjectSlotPreferenceEntity> existing = subjectPrefRepository
                .findBySchoolIdAndAcademicYearIdAndScopeTypeAndStandardIdAndSubjectId(
                        auth.schoolId(), yearId, RequirementScope.STANDARD, standardId, subjectId);
        if (!prefsEqual(existing, request.preferences())) {
            Instant now = Instant.now(clock);
            subjectPrefRepository.deleteAll(existing);
            entityManager.flush();
            List<SubjectSlotPreferenceEntity> inserted = request.preferences().stream()
                    .map(i -> new SubjectSlotPreferenceEntity(
                            auth.schoolId(), yearId, RequirementScope.STANDARD, standardId, null, subjectId,
                            i.timeSlotId(), i.preferenceType(), blankToNull(i.reason()), now))
                    .toList();
            if (!inserted.isEmpty()) {
                subjectPrefRepository.saveAllAndFlush(inserted);
            }
            std.bumpSubjectPrefRevision(now);
            standardRepository.saveAndFlush(std);
            school.bumpSchedulingConfigRevision(now);
            schoolRepository.saveAndFlush(school);
            auditService.record(new AuditCommand(
                    auth.schoolId(), auth.userId(), "SUBJECT_PREFERENCES_REPLACED", "standard",
                    standardId, AuditOutcome.SUCCESS,
                    Map.of("academicYearId", yearId.toString(), "subjectId", subjectId.toString(),
                            "count", inserted.size(), "schedulingConfigRevision", school.getSchedulingConfigRevision())
            ));
        }
        return getStandardPrefs(auth, yearId, standardId, subjectId);
    }

    @Override
    @Transactional
    public void clearStandardPrefs(
            AuthorizedSchool auth,
            UUID yearId,
            UUID standardId,
            UUID subjectId,
            String ifMatch
    ) {
        replaceStandardPrefs(auth, yearId, standardId, subjectId, ifMatch, new ReplaceSubjectSlotPrefsRequest(List.of()));
    }

    @Override
    @Transactional(readOnly = true)
    public VersionedResult<SubjectSlotPrefsResponse> getClassPrefs(
            AuthorizedSchool auth,
            UUID yearId,
            UUID classSectionId,
            UUID subjectId
    ) {
        SchoolEntity school = schoolRepository.findById(auth.schoolId()).orElseThrow(SchedulingConfigService::notFound);
        AcademicYearEntity year = yearRepository.findBySchoolIdAndId(auth.schoolId(), yearId)
                .orElseThrow(SchedulingConfigService::notFound);
        ClassSectionEntity section = classSectionRepository.findBySchoolIdAndAcademicYearIdAndId(
                        auth.schoolId(), yearId, classSectionId)
                .orElseThrow(SchedulingConfigService::notFound);
        subjectRepository.findBySchoolIdAndId(auth.schoolId(), subjectId).orElseThrow(SchedulingConfigService::notFound);

        Map<UUID, SlotRef> slotMap = loadSlotRefMap(auth.schoolId(), yearId);
        List<SubjectSlotPreferenceEntity> stdPrefs = subjectPrefRepository
                .findBySchoolIdAndAcademicYearIdAndScopeTypeAndStandardIdAndSubjectId(
                        auth.schoolId(), yearId, RequirementScope.STANDARD, section.getStandardId(), subjectId);
        List<SubjectSlotPreferenceEntity> clsPrefs = subjectPrefRepository
                .findBySchoolIdAndAcademicYearIdAndScopeTypeAndClassSectionIdAndSubjectId(
                        auth.schoolId(), yearId, RequirementScope.CLASS_OVERRIDE, classSectionId, subjectId);

        // Deterministic precedence: CLASS_OVERRIDE wins over STANDARD per time_slot_id
        Map<UUID, EffectiveSubjectSlotPrefDto> merged = new HashMap<>();
        for (SubjectSlotPreferenceEntity sp : stdPrefs) {
            merged.put(sp.getTimeSlotId(), toEffectiveDto(sp, slotMap.get(sp.getTimeSlotId()), "STANDARD", true));
        }
        for (SubjectSlotPreferenceEntity cp : clsPrefs) {
            merged.put(cp.getTimeSlotId(), toEffectiveDto(cp, slotMap.get(cp.getTimeSlotId()), "CLASS_OVERRIDE", false));
        }
        List<EffectiveSubjectSlotPrefDto> effDtos = merged.values().stream()
                .sorted(Comparator.comparingInt(EffectiveSubjectSlotPrefDto::dayOfWeek)
                        .thenComparingInt(EffectiveSubjectSlotPrefDto::sequenceNo))
                .toList();

        return new VersionedResult<>(
                new SubjectSlotPrefsResponse(yearId, "CLASS_OVERRIDE", section.getStandardId(), classSectionId,
                        subjectId, section.getSubjectPrefRevision(), year.getCalendarRevision(),
                        school.getSchedulingConfigRevision(), toPrefDtos(clsPrefs), effDtos),
                IfMatchValidator.subjectPrefClsEtag(section.getSubjectPrefRevision(), year.getCalendarRevision())
        );
    }

    @Override
    @Transactional
    public VersionedResult<SubjectSlotPrefsResponse> replaceClassPrefs(
            AuthorizedSchool auth,
            UUID yearId,
            UUID classSectionId,
            UUID subjectId,
            String ifMatch,
            ReplaceSubjectSlotPrefsRequest request
    ) {
        SchoolEntity school = schoolRepository.findByIdForUpdate(auth.schoolId())
                .orElseThrow(SchedulingConfigService::notFound);
        AcademicYearEntity year = yearRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), yearId)
                .orElseThrow(SchedulingConfigService::notFound);
        ClassSectionEntity probe = classSectionRepository.findBySchoolIdAndAcademicYearIdAndId(
                        auth.schoolId(), yearId, classSectionId)
                .orElseThrow(SchedulingConfigService::notFound);
        StandardEntity std = standardRepository.findBySchoolIdAndAcademicYearIdAndIdForUpdate(
                        auth.schoolId(), yearId, probe.getStandardId())
                .orElseThrow(SchedulingConfigService::notFound);
        ClassSectionEntity section = classSectionRepository.findBySchoolIdAndAcademicYearIdAndIdForUpdate(
                        auth.schoolId(), yearId, classSectionId)
                .orElseThrow(SchedulingConfigService::notFound);
        SubjectEntity subj = subjectRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), subjectId)
                .orElseThrow(SchedulingConfigService::notFound);
        if (year.getStatus() == AcademicYearStatus.ARCHIVED) {
            throw archivedYear();
        }
        if (!std.isActive() || !section.isActive() || !subj.isActive()) {
            throw conflict("Cannot configure slot preferences for an inactive class or subject.");
        }
        IfMatchValidator.requireMatches(ifMatch,
                IfMatchValidator.subjectPrefClsEtag(section.getSubjectPrefRevision(), year.getCalendarRevision()));

        Map<UUID, SlotRef> slotMap = loadSlotRefMap(auth.schoolId(), yearId);
        validatePrefItems(request.preferences(), slotMap);

        List<SubjectSlotPreferenceEntity> existing = subjectPrefRepository
                .findBySchoolIdAndAcademicYearIdAndScopeTypeAndClassSectionIdAndSubjectId(
                        auth.schoolId(), yearId, RequirementScope.CLASS_OVERRIDE, classSectionId, subjectId);
        if (!prefsEqual(existing, request.preferences())) {
            Instant now = Instant.now(clock);
            subjectPrefRepository.deleteAll(existing);
            entityManager.flush();
            List<SubjectSlotPreferenceEntity> inserted = request.preferences().stream()
                    .map(i -> new SubjectSlotPreferenceEntity(
                            auth.schoolId(), yearId, RequirementScope.CLASS_OVERRIDE, std.getId(), classSectionId,
                            subjectId, i.timeSlotId(), i.preferenceType(), blankToNull(i.reason()), now))
                    .toList();
            if (!inserted.isEmpty()) {
                subjectPrefRepository.saveAllAndFlush(inserted);
            }
            section.bumpSubjectPrefRevision(now);
            classSectionRepository.saveAndFlush(section);
            school.bumpSchedulingConfigRevision(now);
            schoolRepository.saveAndFlush(school);
            auditService.record(new AuditCommand(
                    auth.schoolId(), auth.userId(), "CLASS_SUBJECT_PREFERENCES_REPLACED", "class_section",
                    classSectionId, AuditOutcome.SUCCESS,
                    Map.of("academicYearId", yearId.toString(), "subjectId", subjectId.toString(),
                            "count", inserted.size(), "schedulingConfigRevision", school.getSchedulingConfigRevision())
            ));
        }
        return getClassPrefs(auth, yearId, classSectionId, subjectId);
    }

    @Override
    @Transactional
    public void clearClassPrefs(
            AuthorizedSchool auth,
            UUID yearId,
            UUID classSectionId,
            UUID subjectId,
            String ifMatch
    ) {
        replaceClassPrefs(auth, yearId, classSectionId, subjectId, ifMatch, new ReplaceSubjectSlotPrefsRequest(List.of()));
    }

    // =========================================================================
    // Locked Lessons (CON-H17)
    // =========================================================================

    @Override
    @Transactional(readOnly = true)
    public LockedLessonListResponse listLocks(
            AuthorizedSchool auth,
            UUID yearId,
            UUID classSectionId,
            UUID teacherId,
            UUID subjectId,
            Integer dayOfWeek
    ) {
        SchoolEntity school = schoolRepository.findById(auth.schoolId()).orElseThrow(SchedulingConfigService::notFound);
        yearRepository.findBySchoolIdAndId(auth.schoolId(), yearId).orElseThrow(SchedulingConfigService::notFound);
        LockState state = loadLockState(auth.schoolId(), yearId);

        List<LockedLessonResponse> items = new ArrayList<>();
        for (EvaluatedLock ev : state.reconciliation().evaluatedLocks()) {
            LockedLessonEntity le = state.lockEntityById().get(ev.lockId());
            TeachingAssignmentEntity ta = state.assignEntityById().get(ev.teachingAssignmentId());
            SlotRef startSlot = state.slotMap().get(ev.startTimeSlotId());
            if (classSectionId != null && !ev.classSectionId().equals(classSectionId)) continue;
            if (teacherId != null && !ev.teacherId().equals(teacherId)) continue;
            if (subjectId != null && (ta == null || !ta.getSubjectId().equals(subjectId))) continue;
            if (dayOfWeek != null && (startSlot == null || startSlot.dayOfWeek() != dayOfWeek)) continue;
            items.add(toLockResponse(ev, le, ta, startSlot, state, school.getSchedulingConfigRevision()));
        }
        items.sort(Comparator.comparingInt(LockedLessonResponse::dayOfWeek)
                .thenComparingInt(LockedLessonResponse::startSequenceNo)
                .thenComparing(LockedLessonResponse::classDisplayName, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(LockedLessonResponse::id));

        LockReconciliationResult r = state.reconciliation();
        return new LockedLessonListResponse(
                yearId, school.getSchedulingConfigRevision(),
                r.lockedLessonCount(), r.lockedSingleCount(), r.lockedDoubleBlockCount(),
                r.totalLockedPeriods(), r.totalRemainingPeriods(),
                r.invalidLockCount(), r.classCollisionCount(), r.teacherCollisionCount(),
                items
        );
    }

    @Override
    @Transactional(readOnly = true)
    public VersionedResult<LockedLessonResponse> getLock(AuthorizedSchool auth, UUID yearId, UUID lockId) {
        SchoolEntity school = schoolRepository.findById(auth.schoolId()).orElseThrow(SchedulingConfigService::notFound);
        yearRepository.findBySchoolIdAndId(auth.schoolId(), yearId).orElseThrow(SchedulingConfigService::notFound);
        LockedLessonEntity entity = lockRepository.findBySchoolIdAndAcademicYearIdAndId(auth.schoolId(), yearId, lockId)
                .orElseThrow(SchedulingConfigService::notFound);
        LockState state = loadLockState(auth.schoolId(), yearId);
        EvaluatedLock ev = state.reconciliation().evaluatedLocks().stream()
                .filter(l -> l.lockId().equals(lockId)).findFirst().orElseThrow(SchedulingConfigService::notFound);
        TeachingAssignmentEntity ta = state.assignEntityById().get(entity.getTeachingAssignmentId());
        SlotRef startSlot = state.slotMap().get(entity.getStartTimeSlotId());
        return new VersionedResult<>(
                toLockResponse(ev, entity, ta, startSlot, state, school.getSchedulingConfigRevision()),
                IfMatchValidator.lockedLessonEtag(entity.getId(), entity.getVersionLock())
        );
    }

    @Override
    @Transactional
    public VersionedResult<LockedLessonResponse> createLock(
            AuthorizedSchool auth,
            UUID yearId,
            CreateLockedLessonRequest request
    ) {
        // Lock hierarchy: schools -> academic_years -> standards -> class_sections -> subjects -> teachers -> teaching_assignments
        SchoolEntity school = schoolRepository.findByIdForUpdate(auth.schoolId())
                .orElseThrow(SchedulingConfigService::notFound);
        AcademicYearEntity year = yearRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), yearId)
                .orElseThrow(SchedulingConfigService::notFound);
        TeachingAssignmentEntity taProbe = assignmentRepository
                .findBySchoolIdAndAcademicYearIdAndId(auth.schoolId(), yearId, request.teachingAssignmentId())
                .orElseThrow(SchedulingConfigService::notFound);
        ClassSectionEntity csProbe = classSectionRepository
                .findBySchoolIdAndAcademicYearIdAndId(auth.schoolId(), yearId, taProbe.getClassSectionId())
                .orElseThrow(SchedulingConfigService::notFound);

        standardRepository.findBySchoolIdAndAcademicYearIdAndIdForUpdate(auth.schoolId(), yearId, csProbe.getStandardId())
                .orElseThrow(SchedulingConfigService::notFound);
        classSectionRepository.findBySchoolIdAndAcademicYearIdAndIdForUpdate(auth.schoolId(), yearId, taProbe.getClassSectionId())
                .orElseThrow(SchedulingConfigService::notFound);
        subjectRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), taProbe.getSubjectId())
                .orElseThrow(SchedulingConfigService::notFound);
        teacherRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), taProbe.getTeacherId())
                .orElseThrow(SchedulingConfigService::notFound);
        TeachingAssignmentEntity ta = assignmentRepository
                .findBySchoolIdAndAcademicYearIdAndIdForUpdate(auth.schoolId(), yearId, request.teachingAssignmentId())
                .orElseThrow(SchedulingConfigService::notFound);

        if (year.getStatus() == AcademicYearStatus.ARCHIVED) {
            throw archivedYear();
        }
        LockState state = loadLockState(auth.schoolId(), yearId);
        List<SlotRef> occupied = validateCandidatePlacement(
                null, ta, request.startTimeSlotId(), request.durationPeriods(), state);

        Instant now = Instant.now(clock);
        LockedLessonEntity saved = lockRepository.saveAndFlush(new LockedLessonEntity(
                auth.schoolId(), yearId, ta.getId(), ta.getClassSectionId(), ta.getTeacherId(),
                request.startTimeSlotId(), request.durationPeriods().shortValue(),
                blankToNull(request.lockReason()), now
        ));
        saveOccupiedSlots(saved, occupied);
        school.bumpSchedulingConfigRevision(now);
        schoolRepository.saveAndFlush(school);

        auditService.record(new AuditCommand(
                auth.schoolId(), auth.userId(), "LOCKED_LESSON_CREATED", "locked_lesson",
                saved.getId(), AuditOutcome.SUCCESS,
                Map.of("academicYearId", yearId.toString(), "teachingAssignmentId", ta.getId().toString(),
                        "durationPeriods", saved.getDurationPeriods(),
                        "schedulingConfigRevision", school.getSchedulingConfigRevision())
        ));
        return getLock(auth, yearId, saved.getId());
    }

    @Override
    @Transactional
    public VersionedResult<LockedLessonResponse> moveLock(
            AuthorizedSchool auth,
            UUID yearId,
            UUID lockId,
            String ifMatch,
            MoveLockedLessonRequest request
    ) {
        SchoolEntity school = schoolRepository.findByIdForUpdate(auth.schoolId())
                .orElseThrow(SchedulingConfigService::notFound);
        AcademicYearEntity year = yearRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), yearId)
                .orElseThrow(SchedulingConfigService::notFound);
        LockedLessonEntity probe = lockRepository.findBySchoolIdAndAcademicYearIdAndId(auth.schoolId(), yearId, lockId)
                .orElseThrow(SchedulingConfigService::notFound);
        TeachingAssignmentEntity taProbe = assignmentRepository
                .findBySchoolIdAndAcademicYearIdAndId(auth.schoolId(), yearId, probe.getTeachingAssignmentId())
                .orElseThrow(SchedulingConfigService::notFound);
        ClassSectionEntity csProbe = classSectionRepository
                .findBySchoolIdAndAcademicYearIdAndId(auth.schoolId(), yearId, taProbe.getClassSectionId())
                .orElseThrow(SchedulingConfigService::notFound);

        standardRepository.findBySchoolIdAndAcademicYearIdAndIdForUpdate(auth.schoolId(), yearId, csProbe.getStandardId())
                .orElseThrow(SchedulingConfigService::notFound);
        classSectionRepository.findBySchoolIdAndAcademicYearIdAndIdForUpdate(auth.schoolId(), yearId, taProbe.getClassSectionId())
                .orElseThrow(SchedulingConfigService::notFound);
        subjectRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), taProbe.getSubjectId())
                .orElseThrow(SchedulingConfigService::notFound);
        teacherRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), taProbe.getTeacherId())
                .orElseThrow(SchedulingConfigService::notFound);
        TeachingAssignmentEntity ta = assignmentRepository
                .findBySchoolIdAndAcademicYearIdAndIdForUpdate(auth.schoolId(), yearId, probe.getTeachingAssignmentId())
                .orElseThrow(SchedulingConfigService::notFound);
        LockedLessonEntity lock = lockRepository.findBySchoolIdAndAcademicYearIdAndIdForUpdate(auth.schoolId(), yearId, lockId)
                .orElseThrow(SchedulingConfigService::notFound);

        if (year.getStatus() == AcademicYearStatus.ARCHIVED) {
            throw archivedYear();
        }
        IfMatchValidator.requireMatches(ifMatch, IfMatchValidator.lockedLessonEtag(lock.getId(), lock.getVersionLock()));

        LockState state = loadLockState(auth.schoolId(), yearId);
        List<SlotRef> occupied = validateCandidatePlacement(
                lock.getId(), ta, request.startTimeSlotId(), request.durationPeriods(), state);

        Instant now = Instant.now(clock);
        boolean changed = lock.moveTo(
                request.startTimeSlotId(), request.durationPeriods().shortValue(), blankToNull(request.lockReason()), now);
        if (changed) {
            lockSlotRepository.deleteByLockedLessonId(lock.getId());
            entityManager.flush();
            lock = lockRepository.saveAndFlush(lock);
            saveOccupiedSlots(lock, occupied);
            school.bumpSchedulingConfigRevision(now);
            schoolRepository.saveAndFlush(school);
            auditService.record(new AuditCommand(
                    auth.schoolId(), auth.userId(), "LOCKED_LESSON_MOVED", "locked_lesson",
                    lock.getId(), AuditOutcome.SUCCESS,
                    Map.of("academicYearId", yearId.toString(), "startTimeSlotId", request.startTimeSlotId().toString(),
                            "durationPeriods", lock.getDurationPeriods(),
                            "schedulingConfigRevision", school.getSchedulingConfigRevision())
            ));
        }
        return getLock(auth, yearId, lock.getId());
    }

    @Override
    @Transactional
    public void deleteLock(AuthorizedSchool auth, UUID yearId, UUID lockId, String ifMatch) {
        SchoolEntity school = schoolRepository.findByIdForUpdate(auth.schoolId())
                .orElseThrow(SchedulingConfigService::notFound);
        AcademicYearEntity year = yearRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), yearId)
                .orElseThrow(SchedulingConfigService::notFound);
        LockedLessonEntity lock = lockRepository.findBySchoolIdAndAcademicYearIdAndIdForUpdate(auth.schoolId(), yearId, lockId)
                .orElseThrow(SchedulingConfigService::notFound);
        if (year.getStatus() == AcademicYearStatus.ARCHIVED) {
            throw archivedYear();
        }
        IfMatchValidator.requireMatches(ifMatch, IfMatchValidator.lockedLessonEtag(lock.getId(), lock.getVersionLock()));

        Instant now = Instant.now(clock);
        UUID deletedId = lock.getId();
        UUID taId = lock.getTeachingAssignmentId();
        lockRepository.delete(lock);
        lockRepository.flush();
        school.bumpSchedulingConfigRevision(now);
        schoolRepository.saveAndFlush(school);

        auditService.record(new AuditCommand(
                auth.schoolId(), auth.userId(), "LOCKED_LESSON_REMOVED", "locked_lesson",
                deletedId, AuditOutcome.SUCCESS,
                Map.of("academicYearId", yearId.toString(), "teachingAssignmentId", taId.toString(),
                        "schedulingConfigRevision", school.getSchedulingConfigRevision())
        ));
    }

    private void saveOccupiedSlots(LockedLessonEntity lock, List<SlotRef> occupied) {
        List<LockedLessonSlotEntity> entities = new ArrayList<>(occupied.size());
        for (int i = 0; i < occupied.size(); i++) {
            entities.add(new LockedLessonSlotEntity(
                    lock.getSchoolId(), lock.getAcademicYearId(), lock.getId(),
                    (short) i, occupied.get(i).slotId(), lock.getClassSectionId(), lock.getTeacherId()
            ));
        }
        try {
            lockSlotRepository.saveAllAndFlush(entities);
        } catch (DataIntegrityViolationException ex) {
            throw new ApiException(HttpStatus.CONFLICT, "LOCK_SLOT_COLLISION",
                    "One or more target teaching slots are already occupied by a locked lesson for this class or teacher.");
        }
    }

    private List<SlotRef> validateCandidatePlacement(
            UUID excludingLockId,
            TeachingAssignmentEntity ta,
            UUID startSlotId,
            int durationPeriods,
            LockState state
    ) {
        AssignmentMeta am = state.assignmentsById().get(ta.getId());
        if (am == null || !am.valid()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_FAILED",
                    "Cannot lock a lesson for an invalid, inactive, or zero-demand teaching assignment.");
        }
        TeacherMeta tm = state.teachersById().get(ta.getTeacherId());
        if (tm == null || !tm.active() || !tm.policyConfigured() || !tm.teachingEnabled()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_FAILED",
                    "Assigned teacher is inactive, lacks a workload policy, or has teaching disabled.");
        }
        List<SlotRef> occupied;
        try {
            occupied = LockedLessonValidator.resolveOccupiedSlots(
                    startSlotId, durationPeriods, state.slotMap(), state.orderedSlotsByDay());
        } catch (IllegalArgumentException ex) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_LOCKED_SLOT", ex.getMessage());
        }

        // Verify remaining demand allows locking this single or double block (strictly excluding self on move!)
        int otherSingles = 0;
        int otherDoubles = 0;
        Set<UUID> otherTeacherSlots = new HashSet<>();
        Set<UUID> otherClassSlots = new HashSet<>();
        Map<UUID, Integer> otherTeacherPerDay = new HashMap<>();

        for (LockInput l : state.lockInputs()) {
            if (excludingLockId != null && l.lockId().equals(excludingLockId)) {
                continue;
            }
            if (l.teachingAssignmentId().equals(ta.getId())) {
                if (l.durationPeriods() == 1) otherSingles++;
                else otherDoubles++;
            }
            if (l.teacherId().equals(ta.getTeacherId())) {
                for (UUID sid : l.occupiedSlotIds()) {
                    otherTeacherSlots.add(sid);
                    SlotRef sr = state.slotMap().get(sid);
                    if (sr != null) otherTeacherPerDay.merge(sr.dayId(), 1, Integer::sum);
                }
            }
            if (l.classSectionId().equals(ta.getClassSectionId())) {
                otherClassSlots.addAll(l.occupiedSlotIds());
            }
        }
        if (durationPeriods == 1 && otherSingles + 1 > am.requiredSingles()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "LOCK_DEMAND_EXCEEDED",
                    "All single-period slots for this assignment are already locked ("
                            + otherSingles + "/" + am.requiredSingles() + ").");
        }
        if (durationPeriods == 2 && otherDoubles + 1 > am.requiredDoubles()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "LOCK_DEMAND_EXCEEDED",
                    "All mandatory double blocks for this assignment are already locked ("
                            + otherDoubles + "/" + am.requiredDoubles() + ").");
        }

        Map<UUID, PreferenceType> tDays = state.teacherDayPrefs().getOrDefault(ta.getTeacherId(), Map.of());
        Map<UUID, PreferenceType> tSlots = state.teacherSlotPrefs().getOrDefault(ta.getTeacherId(), Map.of());
        Map<UUID, String> cDays = state.classDayReasons().getOrDefault(ta.getClassSectionId(), Map.of());
        Map<UUID, String> cSlots = state.classSlotReasons().getOrDefault(ta.getClassSectionId(), Map.of());

        Set<UUID> combinedTeacherSlots = new HashSet<>(otherTeacherSlots);
        UUID dayId = occupied.get(0).dayId();
        for (SlotRef sr : occupied) {
            if (otherClassSlots.contains(sr.slotId())) {
                throw new ApiException(HttpStatus.CONFLICT, "LOCK_SLOT_COLLISION",
                        "Class section already has a locked lesson occupying slot " + sr.slotId() + ".");
            }
            if (otherTeacherSlots.contains(sr.slotId())) {
                throw new ApiException(HttpStatus.CONFLICT, "LOCK_SLOT_COLLISION",
                        "Teacher already has a locked lesson occupying slot " + sr.slotId() + ".");
            }
            AvailabilityState ts = TeacherCapacityCalculator.resolveFromMaps(sr.dayId(), sr.slotId(), tDays, tSlots);
            if (ts == AvailabilityState.UNAVAILABLE || ts == AvailabilityState.ADMIN_FREE_REQUIRED) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "LOCK_SLOT_UNAVAILABLE",
                        ts == AvailabilityState.ADMIN_FREE_REQUIRED
                                ? "Cannot lock a lesson inside a principal administrative free slot."
                                : "Cannot lock a lesson inside a teacher hard-unavailable slot.");
            }
            if (ClassCapacityCalculator.isEffectivelyUnavailable(sr.dayId(), sr.slotId(), cDays, cSlots)) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "LOCK_SLOT_UNAVAILABLE",
                        "Cannot lock a lesson inside a class-unavailable slot.");
            }
            if (state.effectiveSubjectPrefs().get(ta.getClassSectionId() + ":" + ta.getSubjectId() + ":" + sr.slotId())
                    == SubjectSlotPreferenceType.PROHIBITED) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "SUBJECT_SLOT_PROHIBITED",
                        "This slot is marked PROHIBITED for the subject.");
            }
            combinedTeacherSlots.add(sr.slotId());
        }

        // Daily, weekly, free-period, and consecutive checks preserving fixed locked occupancy!
        int dayCount = otherTeacherPerDay.getOrDefault(dayId, 0) + durationPeriods;
        if (dayCount > tm.maxDailyPeriods()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "WORKLOAD_LIMIT_EXCEEDED",
                    "Locking would schedule " + dayCount + " periods for this teacher on that day (max "
                            + tm.maxDailyPeriods() + ").");
        }
        int totalLockedTeacher = combinedTeacherSlots.size();
        if (totalLockedTeacher > tm.maxWeeklyPeriods()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "WORKLOAD_LIMIT_EXCEEDED",
                    "Locking would schedule " + totalLockedTeacher + " locked periods (maxWeeklyPeriods="
                            + tm.maxWeeklyPeriods() + ").");
        }
        int eligibleOnDay = 0;
        for (SlotRef ds : state.orderedSlotsByDay().getOrDefault(dayId, List.of())) {
            if (ds.slotType() == SlotType.TEACHING) {
                AvailabilityState sState = TeacherCapacityCalculator.resolveFromMaps(dayId, ds.slotId(), tDays, tSlots);
                if (sState == AvailabilityState.AVAILABLE || sState == AvailabilityState.PREFERRED) {
                    eligibleOnDay++;
                }
            }
        }
        int minFreeD = tm.minFreePeriodsPerDay() != null ? tm.minFreePeriodsPerDay() : 0;
        if (dayCount > Math.max(0, eligibleOnDay - minFreeD)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "WORKLOAD_LIMIT_EXCEEDED",
                    "Locking violates teacher minFreePeriodsPerDay=" + minFreeD + ".");
        }
        if (tm.minFreePeriodsPerWeek() != null) {
            int eligibleWeek = 0;
            for (List<SlotRef> daySlots : state.orderedSlotsByDay().values()) {
                for (SlotRef ds : daySlots) {
                    if (ds.workingDay() && ds.slotType() == SlotType.TEACHING) {
                        AvailabilityState sState = TeacherCapacityCalculator.resolveFromMaps(ds.dayId(), ds.slotId(), tDays, tSlots);
                        if (sState == AvailabilityState.AVAILABLE || sState == AvailabilityState.PREFERRED) {
                            eligibleWeek++;
                        }
                    }
                }
            }
            if (totalLockedTeacher > Math.max(0, eligibleWeek - tm.minFreePeriodsPerWeek())) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "WORKLOAD_LIMIT_EXCEEDED",
                        "Locking violates teacher minFreePeriodsPerWeek=" + tm.minFreePeriodsPerWeek() + ".");
            }
        }
        if (tm.maxConsecutivePeriods() != null) {
            int maxRun = LockedLessonValidator.maxConsecutiveRunWithLocks(
                    state.orderedSlotsByDay().getOrDefault(dayId, List.of()),
                    combinedTeacherSlots, state.yearContext().breakResetsConsecutive());
            if (maxRun > tm.maxConsecutivePeriods()) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "WORKLOAD_LIMIT_EXCEEDED",
                        "Locking creates " + maxRun + " consecutive teaching periods (maxConsecutivePeriods="
                                + tm.maxConsecutivePeriods() + ").");
            }
        }
        return occupied;
    }

    // =========================================================================
    // Solver-Independent Immutable Scheduling Input Preparation
    // =========================================================================

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SchedulingInputSnapshot buildPreviewSnapshot(AuthorizedSchool auth, UUID yearId) {
        return buildSnapshotBundleInternal(auth, yearId).snapshot();
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SchedulingDisplayMetadata.SnapshotBundle buildSnapshotBundle(AuthorizedSchool auth, UUID yearId) {
        return buildSnapshotBundleInternal(auth, yearId);
    }

    private SchedulingDisplayMetadata.SnapshotBundle buildSnapshotBundleInternal(AuthorizedSchool auth, UUID yearId) {
        SchoolEntity school = schoolRepository.findById(auth.schoolId()).orElseThrow(SchedulingConfigService::notFound);
        AcademicYearEntity year = yearRepository.findBySchoolIdAndId(auth.schoolId(), yearId)
                .orElseThrow(SchedulingConfigService::notFound);
        LockState state = loadLockState(auth.schoolId(), yearId);
        Optional<SchedulingRuleProfileEntity> defProf =
                profileRepository.findBySchoolIdAndAcademicYearIdAndIsDefaultTrue(auth.schoolId(), yearId);

        SoftWeights weights = defProf.map(SchedulingConfigService::toSoftWeights)
                .orElse(SchedulingRulesPolicy.DEFAULT_WEIGHTS);
        String profName = defProf.map(SchedulingRuleProfileEntity::getName)
                .orElse(SchedulingRulesPolicy.DEFAULT_PROFILE_NAME);
        int profVer = defProf.map(SchedulingRuleProfileEntity::getProfileVersion).orElse(1);

        List<Integer> workingDaysOfWeek = state.calendarDays().stream()
                .filter(CalendarDaySlots::workingDay)
                .map(CalendarDaySlots::dayOfWeek)
                .sorted()
                .distinct()
                .toList();

        // Precompute exact adjacency to the next slot on the same working day
        Set<UUID> adjacentNextIds = new HashSet<>();
        for (List<SlotRef> dayOrdered : state.orderedSlotsByDay().values()) {
            for (int i = 0; i + 1 < dayOrdered.size(); i++) {
                SlotRef cur = dayOrdered.get(i);
                SlotRef nxt = dayOrdered.get(i + 1);
                if (cur.workingDay() && nxt.workingDay()
                        && cur.slotType() == SlotType.TEACHING
                        && nxt.slotType() == SlotType.TEACHING
                        && cur.breakGroupNo() == nxt.breakGroupNo()) {
                    adjacentNextIds.add(cur.slotId());
                }
            }
        }

        List<SlotSnapshot> teachingSlots = state.slotEntities().stream()
                .filter(s -> s.getSlotType() == SlotType.TEACHING)
                .filter(s -> {
                    SlotRef sr = state.slotMap().get(s.getId());
                    return sr != null && sr.workingDay();
                })
                .sorted(Comparator.comparingInt((TimeSlotEntity s) -> state.slotMap().get(s.getId()).dayOfWeek())
                        .thenComparingInt(TimeSlotEntity::getSequenceNo))
                .map(s -> {
                    SlotRef sr = state.slotMap().get(s.getId());
                    return new SlotSnapshot(
                            s.getId(), sr.dayId(), sr.dayOfWeek(), s.getSequenceNo(),
                            s.getTeachingSequenceNo() != null ? s.getTeachingSequenceNo() : 0,
                            s.getBreakGroupNo(), s.getStartTime().toString(), s.getEndTime().toString(),
                            adjacentNextIds.contains(s.getId())
                    );
                })
                .toList();

        // Precompute locked slots per teacher and per class for residual checks
        Map<UUID, Set<UUID>> lockedByTeacher = new HashMap<>();
        Map<UUID, Set<UUID>> lockedByClass = new HashMap<>();
        for (LockInput l : state.lockInputs()) {
            lockedByTeacher.computeIfAbsent(l.teacherId(), k -> new HashSet<>()).addAll(l.occupiedSlotIds());
            lockedByClass.computeIfAbsent(l.classSectionId(), k -> new HashSet<>()).addAll(l.occupiedSlotIds());
        }

        List<String> blockers = new ArrayList<>();
        List<TeacherSnapshot> teacherSnaps = state.teachersById().values().stream()
                .filter(tm -> tm.active() && tm.policyConfigured() && tm.teachingEnabled())
                .sorted(Comparator.comparing(TeacherMeta::teacherId))
                .map(tm -> {
                    PolicyInput pi = state.yearContext().policyInputByTeacher().get(tm.teacherId());
                    var cap = state.yearContext().teacherCapById().get(tm.teacherId());
                    Map<UUID, PreferenceType> dp = state.teacherDayPrefs().getOrDefault(tm.teacherId(), Map.of());
                    Map<UUID, PreferenceType> sp = state.teacherSlotPrefs().getOrDefault(tm.teacherId(), Map.of());
                    List<UUID> blocked = new ArrayList<>();
                    List<UUID> adminFree = new ArrayList<>();
                    List<UUID> preferred = new ArrayList<>();
                    for (SlotSnapshot ts : teachingSlots) {
                        AvailabilityState st = TeacherCapacityCalculator.resolveFromMaps(ts.dayId(), ts.slotId(), dp, sp);
                        if (st == AvailabilityState.ADMIN_FREE_REQUIRED) {
                            blocked.add(ts.slotId());
                            adminFree.add(ts.slotId());
                        } else if (st == AvailabilityState.UNAVAILABLE) {
                            blocked.add(ts.slotId());
                        } else if (st == AvailabilityState.PREFERRED) {
                            preferred.add(ts.slotId());
                        }
                    }

                    // Residual capacity check with fixed locked teaching slots
                    Set<UUID> tLocked = lockedByTeacher.getOrDefault(tm.teacherId(), Set.of());
                    List<ResidualDayInput> resDays = new ArrayList<>(state.calendarDays().size());
                    for (CalendarDaySlots cd : state.calendarDays()) {
                        List<ResidualSlotInput> rSlots = new ArrayList<>(cd.slots().size());
                        for (SlotRef sr : cd.slots()) {
                            AvailabilityState st = TeacherCapacityCalculator.resolveFromMaps(cd.dayId(), sr.slotId(), dp, sp);
                            rSlots.add(new ResidualSlotInput(
                                    sr.sequenceNo(), sr.breakGroupNo(), sr.slotType(), st, tLocked.contains(sr.slotId())));
                        }
                        resDays.add(new ResidualDayInput(cd.dayOfWeek(), cd.workingDay(), rSlots));
                    }
                    ResidualCapacityResult res = TeacherCapacityCalculator.calculateResidual(
                            resDays, pi, state.yearContext().breakResetsConsecutive());
                    if (!res.feasible()) {
                        blockers.add("Teacher " + tm.teacherId() + " residual capacity infeasible with current locked lessons.");
                    }

                    return new TeacherSnapshot(
                            tm.teacherId(),
                            state.yearContext().teacherById().get(tm.teacherId()).isPrincipalProfile(),
                            tm.maxDailyPeriods(), tm.maxWeeklyPeriods(),
                            pi.exactWeeklyTarget(), pi.preferredWeeklyTarget(),
                            tm.minFreePeriodsPerDay(), tm.minFreePeriodsPerWeek(),
                            tm.maxConsecutivePeriods(),
                            cap != null ? cap.effectiveWeeklyUpperBound() : 0,
                            blocked, adminFree, preferred
                    );
                })
                .toList();

        List<ClassSnapshot> classSnaps = state.yearContext().classById().values().stream()
                .filter(ClassSectionEntity::isActive)
                .sorted(Comparator.comparing(ClassSectionEntity::getId))
                .map(cs -> {
                    var cap = state.yearContext().classCapById().get(cs.getId());
                    Map<UUID, String> dp = state.classDayReasons().getOrDefault(cs.getId(), Map.of());
                    Map<UUID, String> sp = state.classSlotReasons().getOrDefault(cs.getId(), Map.of());
                    List<UUID> unavail = teachingSlots.stream()
                            .filter(ts -> ClassCapacityCalculator.isEffectivelyUnavailable(
                                    state.slotMap().get(ts.slotId()).dayId(), ts.slotId(), dp, sp))
                            .map(SlotSnapshot::slotId)
                            .toList();
                    return new ClassSnapshot(cs.getId(), cs.getStandardId(),
                            state.yearContext().classDisplayName(cs.getId()),
                            cap != null ? cap.effectiveAvailablePeriods() : 0, unavail);
                })
                .toList();

        List<AssignmentSnapshot> assignSnaps = state.assignmentsById().values().stream()
                .sorted(Comparator.comparing(AssignmentMeta::assignmentId))
                .map(am -> {
                    AssignmentDemandBalance bal = state.reconciliation().demandByAssignment().get(am.assignmentId());
                    ClassSectionEntity cs = state.yearContext().classById().get(am.classSectionId());
                    EffectiveRequirement er = findEffectiveReq(state.yearContext(), am.classSectionId(), am.subjectId());
                    return new AssignmentSnapshot(
                            am.assignmentId(), am.classSectionId(),
                            cs != null ? cs.getStandardId() : null,
                            am.subjectId(), am.teacherId(),
                            am.requiredSingles(), am.requiredDoubles(),
                            bal.lockedSingles(), bal.lockedDoubles(),
                            bal.remainingSingles(), bal.remainingDoubles(),
                            er != null ? er.dailyMaxPeriods() : null,
                            er != null ? er.minDistinctDays() : null
                    );
                })
                .toList();

        List<SubjectSlotPrefSnapshot> prefSnaps = state.effectiveSubjectPrefs().entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(e -> {
                    String[] parts = e.getKey().split(":");
                    return new SubjectSlotPrefSnapshot(
                            UUID.fromString(parts[0]), UUID.fromString(parts[1]),
                            UUID.fromString(parts[2]), e.getValue());
                })
                .toList();

        List<LockedLessonSnapshot> lockSnaps = state.lockInputs().stream()
                .sorted(Comparator.comparing(LockInput::lockId))
                .map(l -> new LockedLessonSnapshot(
                        l.lockId(), l.teachingAssignmentId(), l.classSectionId(),
                        l.teacherId(), l.durationPeriods(), l.occupiedSlotIds()))
                .toList();

        // Per-assignment residual intersection check + non-double-counted school accounting
        int totalValidAssigned = 0;
        int totalInvalidAssigned = 0;
        int totalRemainingValid = 0;
        for (AssignmentMeta am : state.assignmentsById().values()) {
            AssignmentDemandBalance bal = state.reconciliation().demandByAssignment().get(am.assignmentId());
            int assignTotal = am.requiredSingles() + (2 * am.requiredDoubles());
            if (am.valid()) {
                totalValidAssigned += assignTotal;
                totalRemainingValid += bal.remainingPeriods();
                if (bal.remainingPeriods() > 0) {
                    TeacherMeta tm = state.teachersById().get(am.teacherId());
                    ResidualIntersectionResult resInt = LockedLessonValidator.computeResidualIntersection(
                            state.calendarDays(),
                            lockedByTeacher.getOrDefault(am.teacherId(), Set.of()),
                            lockedByClass.getOrDefault(am.classSectionId(), Set.of()),
                            state.teacherDayPrefs().getOrDefault(am.teacherId(), Map.of()),
                            state.teacherSlotPrefs().getOrDefault(am.teacherId(), Map.of()),
                            state.classDayReasons().getOrDefault(am.classSectionId(), Map.of()),
                            state.classSlotReasons().getOrDefault(am.classSectionId(), Map.of()),
                            tm,
                            state.yearContext().breakResetsConsecutive()
                    );
                    if (bal.remainingPeriods() > resInt.maxRemainingAssignablePeriods()) {
                        blockers.add("Assignment " + am.assignmentId() + " remaining demand ("
                                + bal.remainingPeriods() + ") exceeds residual common assignable capacity ("
                                + resInt.maxRemainingAssignablePeriods() + ").");
                    }
                    if (bal.remainingDoubles() > resInt.remainingDisjointDoubleBlocks()) {
                        blockers.add("Assignment " + am.assignmentId() + " remaining double blocks ("
                                + bal.remainingDoubles() + ") exceed residual disjoint double-block capacity ("
                                + resInt.remainingDisjointDoubleBlocks() + ").");
                    }
                }
            } else {
                totalInvalidAssigned += assignTotal;
            }
        }

        var cov = state.yearContext().coverage();
        var rec = state.reconciliation();
        if (teachingSlots.isEmpty()) blockers.add("No teaching slots configured.");
        if (cov.totalUnassignedPeriods() > 0) blockers.add(cov.totalUnassignedPeriods() + " unassigned required period(s).");
        if (cov.invalidAssignmentCount() > 0) blockers.add(cov.invalidAssignmentCount() + " invalid teaching assignment(s).");
        if (cov.overloadedTeacherCount() > 0) blockers.add(cov.overloadedTeacherCount() + " overloaded teacher(s).");
        if (cov.teachersBelowExactTargetCount() > 0) blockers.add(cov.teachersBelowExactTargetCount() + " teacher(s) below exact target.");
        if (rec.invalidLockCount() > 0) blockers.add(rec.invalidLockCount() + " invalid locked lesson(s).");

        SchedulingInputSnapshot snapshot = new SchedulingInputSnapshot(
                school.getId(), yearId, school.getSchedulingConfigRevision(), year.getCalendarRevision(),
                state.yearContext().breakResetsConsecutive(), weights, profName, profVer,
                workingDaysOfWeek, teachingSlots, teacherSnaps, classSnaps, assignSnaps, prefSnaps, lockSnaps,
                cov.totalRequiredPeriods(), totalValidAssigned, cov.totalUnassignedPeriods(),
                totalInvalidAssigned, rec.totalLockedPeriods(), totalRemainingValid,
                blockers.isEmpty(), blockers
        );

        SchedulingDisplayMetadata metadata = buildDisplayMetadata(snapshot, state, adjacentNextIds);
        return new SchedulingDisplayMetadata.SnapshotBundle(snapshot, metadata);
    }

    private static SchedulingDisplayMetadata buildDisplayMetadata(
            SchedulingInputSnapshot snapshot,
            LockState state,
            Set<UUID> adjacentNextIds
    ) {
        Map<UUID, List<TimeSlotEntity>> slotEntitiesByDay = new HashMap<>();
        for (TimeSlotEntity s : state.slotEntities()) {
            slotEntitiesByDay.computeIfAbsent(s.getWorkingDayLayoutId(), k -> new ArrayList<>()).add(s);
        }

        List<SchedulingDisplayMetadata.DayMetadata> dayMetas = state.calendarDays().stream()
                .sorted(Comparator.comparingInt(CalendarDaySlots::dayOfWeek))
                .map(d -> {
                    List<SchedulingDisplayMetadata.SlotMetadata> slotMetas =
                            slotEntitiesByDay.getOrDefault(d.dayId(), List.of()).stream()
                                    .sorted(Comparator.comparingInt(TimeSlotEntity::getSequenceNo))
                                    .map(s -> new SchedulingDisplayMetadata.SlotMetadata(
                                            s.getId(),
                                            s.getSequenceNo(),
                                            s.getTeachingSequenceNo(),
                                            s.getBreakGroupNo(),
                                            s.getSlotType().name(),
                                            s.getLabel(),
                                            s.getStartTime().toString(),
                                            s.getEndTime().toString(),
                                            adjacentNextIds.contains(s.getId())
                                    ))
                                    .toList();
                    return new SchedulingDisplayMetadata.DayMetadata(d.dayId(), d.dayOfWeek(), d.workingDay(), slotMetas);
                })
                .toList();

        YearContext yCtx = state.yearContext();
        List<SchedulingDisplayMetadata.ClassMetadata> classMetas = snapshot.classes().stream()
                .map(c -> {
                    ClassSectionEntity ce = yCtx.classById().get(c.classSectionId());
                    StandardEntity se = ce != null ? yCtx.stdById().get(ce.getStandardId()) : null;
                    return new SchedulingDisplayMetadata.ClassMetadata(
                            c.classSectionId(),
                            c.standardId(),
                            se != null ? se.getName() : "",
                            ce != null ? ce.getDivisionLabel() : "",
                            c.displayName(),
                            c.effectiveAvailablePeriods(),
                            c.unavailableSlotIds()
                    );
                })
                .sorted(Comparator.comparing(SchedulingDisplayMetadata.ClassMetadata::displayName))
                .toList();

        List<SchedulingDisplayMetadata.TeacherMetadata> teacherMetas = snapshot.teachers().stream()
                .map(t -> {
                    TeacherEntity te = yCtx.teacherById().get(t.teacherId());
                    return new SchedulingDisplayMetadata.TeacherMetadata(
                            t.teacherId(),
                            te != null ? te.getTeacherCode() : "",
                            te != null ? te.getDisplayName() : t.teacherId().toString(),
                            t.principalProfile(),
                            t.maxDailyPeriods(),
                            t.maxWeeklyPeriods(),
                            t.hardBlockedSlotIds(),
                            t.adminFreeSlotIds(),
                            t.preferredSlotIds()
                    );
                })
                .sorted(Comparator.comparing(SchedulingDisplayMetadata.TeacherMetadata::displayName))
                .toList();

        Set<UUID> usedSubjectIds = snapshot.assignments().stream()
                .map(AssignmentSnapshot::subjectId)
                .collect(Collectors.toSet());
        List<SchedulingDisplayMetadata.SubjectMetadata> subjectMetas = yCtx.subjectById().values().stream()
                .filter(s -> usedSubjectIds.contains(s.id()))
                .map(s -> new SchedulingDisplayMetadata.SubjectMetadata(
                        s.id(), s.code(), s.name(), s.colorHex(), s.category().name()))
                .sorted(Comparator.comparing(SchedulingDisplayMetadata.SubjectMetadata::name))
                .toList();

        List<SchedulingDisplayMetadata.AssignmentMetadata> assignMetas = snapshot.assignments().stream()
                .map(a -> new SchedulingDisplayMetadata.AssignmentMetadata(
                        a.assignmentId(), a.classSectionId(), a.subjectId(), a.teacherId(),
                        a.requiredSingles() + (2 * a.requiredDoubles()),
                        a.requiredSingles(), a.requiredDoubles(),
                        a.lockedSingles() + (2 * a.lockedDoubles())
                ))
                .toList();

        return new SchedulingDisplayMetadata(
                snapshot.academicYearId(),
                snapshot.schedulingConfigRevision(),
                snapshot.calendarRevision(),
                snapshot.ruleProfileName(),
                snapshot.ruleProfileVersion(),
                snapshot.breakResetsConsecutive(),
                dayMetas, classMetas, teacherMetas, subjectMetas, assignMetas
        );
    }

    // =========================================================================
    // Shared Batch State Loader
    // =========================================================================

    LockState loadLockState(UUID schoolId, UUID yearId) {
        YearContext yCtx = batchLoader.load(schoolId, yearId);
        List<WorkingDayLayoutEntity> days =
                dayLayoutRepository.findBySchoolIdAndAcademicYearIdOrderByDayOfWeekAsc(schoolId, yearId);
        List<TimeSlotEntity> slots =
                timeSlotRepository.findBySchoolIdAndAcademicYearIdOrderByWorkingDayLayoutIdAscSequenceNoAsc(schoolId, yearId);
        List<TeacherSlotPreferenceEntity> tPrefs =
                teacherPrefRepository.findBySchoolIdAndAcademicYearId(schoolId, yearId);
        List<ClassSlotUnavailabilityEntity> cUnavails =
                classUnavailabilityRepository.findBySchoolIdAndAcademicYearId(schoolId, yearId);
        List<SubjectSlotPreferenceEntity> sPrefs =
                subjectPrefRepository.findBySchoolIdAndAcademicYearId(schoolId, yearId);
        List<LockedLessonEntity> lockEntities = lockRepository.findBySchoolIdAndAcademicYearId(schoolId, yearId);
        List<LockedLessonSlotEntity> lockSlotEntities = lockSlotRepository.findBySchoolIdAndAcademicYearId(schoolId, yearId);

        Map<UUID, WorkingDayLayoutEntity> dayById = new HashMap<>();
        for (WorkingDayLayoutEntity d : days) dayById.put(d.getId(), d);
        Map<UUID, SlotRef> slotMap = new HashMap<>();
        Map<UUID, List<SlotRef>> orderedSlotsByDay = new HashMap<>();
        List<CalendarDaySlots> calDays = new ArrayList<>(days.size());
        for (WorkingDayLayoutEntity d : days) {
            List<SlotRef> list = new ArrayList<>();
            orderedSlotsByDay.put(d.getId(), list);
            calDays.add(new CalendarDaySlots(d.getId(), d.getDayOfWeek(), d.isWorkingDay(), list));
        }
        for (TimeSlotEntity s : slots) {
            WorkingDayLayoutEntity d = dayById.get(s.getWorkingDayLayoutId());
            SlotRef ref = new SlotRef(s.getId(), s.getWorkingDayLayoutId(),
                    d != null ? d.getDayOfWeek() : 0, d != null && d.isWorkingDay(),
                    s.getSequenceNo(), s.getBreakGroupNo(), s.getSlotType());
            slotMap.put(s.getId(), ref);
            orderedSlotsByDay.computeIfAbsent(s.getWorkingDayLayoutId(), k -> new ArrayList<>()).add(ref);
        }
        for (List<SlotRef> list : orderedSlotsByDay.values()) {
            list.sort(Comparator.comparingInt(SlotRef::sequenceNo));
        }

        Map<UUID, Map<UUID, PreferenceType>> tDayPrefs = new HashMap<>();
        Map<UUID, Map<UUID, PreferenceType>> tSlotPrefs = new HashMap<>();
        for (TeacherSlotPreferenceEntity p : tPrefs) {
            if (p.getWorkingDayLayoutId() != null) {
                tDayPrefs.computeIfAbsent(p.getTeacherId(), k -> new HashMap<>())
                        .put(p.getWorkingDayLayoutId(), p.getPreferenceType());
            } else if (p.getTimeSlotId() != null) {
                tSlotPrefs.computeIfAbsent(p.getTeacherId(), k -> new HashMap<>())
                        .put(p.getTimeSlotId(), p.getPreferenceType());
            }
        }
        Map<UUID, Map<UUID, String>> cDayReasons = new HashMap<>();
        Map<UUID, Map<UUID, String>> cSlotReasons = new HashMap<>();
        for (ClassSlotUnavailabilityEntity u : cUnavails) {
            String reason = u.getReason() != null ? u.getReason() : "UNAVAILABLE";
            if (u.getWorkingDayLayoutId() != null) {
                cDayReasons.computeIfAbsent(u.getClassSectionId(), k -> new HashMap<>())
                        .put(u.getWorkingDayLayoutId(), reason);
            } else if (u.getTimeSlotId() != null) {
                cSlotReasons.computeIfAbsent(u.getClassSectionId(), k -> new HashMap<>())
                        .put(u.getTimeSlotId(), reason);
            }
        }

        // Resolve effective subject slot prefs (CLASS_OVERRIDE overrides STANDARD per slot)
        Map<String, SubjectSlotPreferenceType> effectiveSubjectPrefs = new HashMap<>();
        Map<UUID, List<ClassSectionEntity>> activeClassesByStd = yCtx.classById().values().stream()
                .filter(ClassSectionEntity::isActive)
                .collect(Collectors.groupingBy(ClassSectionEntity::getStandardId));
        for (SubjectSlotPreferenceEntity sp : sPrefs) {
            if (sp.getScopeType() == RequirementScope.STANDARD) {
                for (ClassSectionEntity cs : activeClassesByStd.getOrDefault(sp.getStandardId(), List.of())) {
                    effectiveSubjectPrefs.put(cs.getId() + ":" + sp.getSubjectId() + ":" + sp.getTimeSlotId(),
                            sp.getPreferenceType());
                }
            }
        }
        for (SubjectSlotPreferenceEntity cp : sPrefs) {
            if (cp.getScopeType() == RequirementScope.CLASS_OVERRIDE) {
                effectiveSubjectPrefs.put(cp.getClassSectionId() + ":" + cp.getSubjectId() + ":" + cp.getTimeSlotId(),
                        cp.getPreferenceType());
            }
        }

        Map<UUID, TeachingAssignmentEntity> assignEntityById = new HashMap<>();
        for (TeachingAssignmentEntity ta : yCtx.activeAssignments()) assignEntityById.put(ta.getId(), ta);
        Map<UUID, AssignmentMeta> assignmentsById = new HashMap<>();
        for (EvaluatedAssignment ev : yCtx.coverage().evaluatedAssignments()) {
            EffectiveRequirement er = findEffectiveReq(yCtx, ev.classSectionId(), ev.subjectId());
            int singles = er != null ? er.singlePeriods() : 0;
            int doubles = er != null ? er.doubleBlocks() : 0;
            assignmentsById.put(ev.assignmentId(), new AssignmentMeta(
                    ev.assignmentId(), ev.classSectionId(), ev.subjectId(), ev.teacherId(),
                    singles, doubles, ev.valid()));
        }

        Map<UUID, TeacherMeta> teachersById = new HashMap<>();
        for (TeacherEntity t : yCtx.teacherById().values()) {
            PolicyInput pi = yCtx.policyInputByTeacher().get(t.getId());
            teachersById.put(t.getId(), new TeacherMeta(
                    t.getId(), t.isActive(), pi != null, pi != null && pi.teachingEnabled(),
                    pi != null ? pi.maxDailyPeriods() : 0,
                    pi != null ? pi.maxWeeklyPeriods() : 0,
                    pi != null ? pi.minFreePeriodsPerDay() : null,
                    pi != null ? pi.minFreePeriodsPerWeek() : null,
                    pi != null ? pi.maxConsecutivePeriods() : null
            ));
        }

        Map<UUID, List<LockedLessonSlotEntity>> slotsByLock = lockSlotEntities.stream()
                .collect(Collectors.groupingBy(LockedLessonSlotEntity::getLockedLessonId));
        Map<UUID, LockedLessonEntity> lockEntityById = new HashMap<>();
        List<LockInput> lockInputs = new ArrayList<>(lockEntities.size());
        for (LockedLessonEntity le : lockEntities) {
            lockEntityById.put(le.getId(), le);
            List<UUID> occ = slotsByLock.getOrDefault(le.getId(), List.of()).stream()
                    .sorted(Comparator.comparingInt(LockedLessonSlotEntity::getSlotOffset))
                    .map(LockedLessonSlotEntity::getTimeSlotId)
                    .toList();
            lockInputs.add(new LockInput(le.getId(), le.getTeachingAssignmentId(), le.getClassSectionId(),
                    le.getTeacherId(), le.getStartTimeSlotId(), le.getDurationPeriods(), occ));
        }

        LockReconciliationResult rec = LockedLessonValidator.reconcile(
                calDays, yCtx.breakResetsConsecutive(), assignmentsById, teachersById,
                tDayPrefs, tSlotPrefs, cDayReasons, cSlotReasons, effectiveSubjectPrefs, lockInputs
        );

        return new LockState(yCtx, calDays, slots, slotMap, orderedSlotsByDay, tDayPrefs, tSlotPrefs,
                cDayReasons, cSlotReasons, effectiveSubjectPrefs, assignEntityById, assignmentsById,
                teachersById, lockEntityById, lockInputs, rec);
    }

    private Map<UUID, SlotRef> loadSlotRefMap(UUID schoolId, UUID yearId) {
        List<WorkingDayLayoutEntity> days =
                dayLayoutRepository.findBySchoolIdAndAcademicYearIdOrderByDayOfWeekAsc(schoolId, yearId);
        List<TimeSlotEntity> slots =
                timeSlotRepository.findBySchoolIdAndAcademicYearIdOrderByWorkingDayLayoutIdAscSequenceNoAsc(schoolId, yearId);
        Map<UUID, WorkingDayLayoutEntity> dayById = new HashMap<>();
        for (WorkingDayLayoutEntity d : days) dayById.put(d.getId(), d);
        Map<UUID, SlotRef> map = new HashMap<>();
        for (TimeSlotEntity s : slots) {
            WorkingDayLayoutEntity d = dayById.get(s.getWorkingDayLayoutId());
            map.put(s.getId(), new SlotRef(s.getId(), s.getWorkingDayLayoutId(),
                    d != null ? d.getDayOfWeek() : 0, d != null && d.isWorkingDay(),
                    s.getSequenceNo(), s.getBreakGroupNo(), s.getSlotType()));
        }
        return map;
    }

    private static void validatePrefItems(List<SubjectSlotPrefItemDto> items, Map<UUID, SlotRef> slotMap) {
        Set<UUID> seen = new HashSet<>();
        for (SubjectSlotPrefItemDto i : items) {
            if (!seen.add(i.timeSlotId())) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_FAILED",
                        "Duplicate timeSlotId supplied in subject slot preferences.");
            }
            SlotRef sr = slotMap.get(i.timeSlotId());
            if (sr == null) {
                throw notFound();
            }
            if (!sr.workingDay() || sr.slotType() != SlotType.TEACHING) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_FAILED",
                        "Subject slot preferences may only target working-day TEACHING slots.");
            }
        }
    }

    private static boolean prefsEqual(List<SubjectSlotPreferenceEntity> existing, List<SubjectSlotPrefItemDto> incoming) {
        if (existing.size() != incoming.size()) return false;
        Map<UUID, String> eMap = new HashMap<>();
        for (SubjectSlotPreferenceEntity e : existing) {
            eMap.put(e.getTimeSlotId(), e.getPreferenceType().name() + "|" + (e.getReason() == null ? "" : e.getReason()));
        }
        for (SubjectSlotPrefItemDto i : incoming) {
            String r = blankToNull(i.reason());
            String val = i.preferenceType().name() + "|" + (r == null ? "" : r);
            if (!val.equals(eMap.get(i.timeSlotId()))) return false;
        }
        return true;
    }

    private static void validateWeights(SoftWeightsDto dto) {
        try {
            SchedulingRulesPolicy.validateWeights(dto.toDomain());
        } catch (IllegalArgumentException ex) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_FAILED", ex.getMessage());
        }
    }

    private static EffectiveRequirement findEffectiveReq(YearContext ctx, UUID classId, UUID subjId) {
        ResolvedClassCurriculum rc = ctx.curriculumByClass().get(classId);
        if (rc == null) return null;
        for (EffectiveRequirement er : rc.requirements()) {
            if (er.subjectId().equals(subjId)) return er;
        }
        return null;
    }

    private static List<SubjectSlotPrefItemDto> toPrefDtos(List<SubjectSlotPreferenceEntity> entities) {
        return entities.stream()
                .map(p -> new SubjectSlotPrefItemDto(p.getTimeSlotId(), p.getPreferenceType(), p.getReason()))
                .sorted(Comparator.comparing(i -> i.timeSlotId().toString()))
                .toList();
    }

    private static EffectiveSubjectSlotPrefDto toEffectiveDto(
            SubjectSlotPreferenceEntity p,
            SlotRef sr,
            String source,
            boolean inherited
    ) {
        return new EffectiveSubjectSlotPrefDto(
                p.getTimeSlotId(),
                sr != null ? sr.dayOfWeek() : 0,
                sr != null ? sr.sequenceNo() : 0,
                sr != null ? "P" + sr.sequenceNo() : "",
                p.getPreferenceType(), source, inherited, p.getReason()
        );
    }

    private static LockedLessonResponse toLockResponse(
            EvaluatedLock ev,
            LockedLessonEntity le,
            TeachingAssignmentEntity ta,
            SlotRef startSlot,
            LockState state,
            long schoolRev
    ) {
        UUID subjId = ta != null ? ta.getSubjectId() : null;
        SubjectInfo subj = subjId != null ? state.yearContext().subjectById().get(subjId) : null;
        TeacherEntity teacher = state.yearContext().teacherById().get(ev.teacherId());
        AssignmentDemandBalance bal = state.reconciliation().demandByAssignment().get(ev.teachingAssignmentId());
        return new LockedLessonResponse(
                ev.lockId(), le != null ? le.getAcademicYearId() : state.yearContext().yearId(),
                ev.teachingAssignmentId(), ev.classSectionId(),
                state.yearContext().classDisplayName(ev.classSectionId()),
                subjId, subj != null ? subj.code() : "", subj != null ? subj.name() : "",
                ev.teacherId(), teacher != null ? teacher.getDisplayName() : "",
                ev.startTimeSlotId(),
                startSlot != null ? startSlot.dayOfWeek() : 0,
                startSlot != null ? startSlot.sequenceNo() : 0,
                ev.durationPeriods(), ev.occupiedSlotIds(),
                le != null ? le.getLockReason() : null,
                ev.valid(), ev.issues(),
                bal != null ? bal.remainingSingles() : 0,
                bal != null ? bal.remainingDoubles() : 0,
                bal != null ? bal.remainingPeriods() : 0,
                schoolRev, le != null ? le.getVersionLock() : 0
        );
    }

    private static SoftWeights toSoftWeights(SchedulingRuleProfileEntity p) {
        return new SoftWeights(
                p.getBalancedDailyLoad(), p.getMinimizeTeacherGaps(), p.getSubjectDistribution(),
                p.getPreferredMorningSubjects(), p.getAvoidLateSubjects(), p.getPreferredTeacherPeriods(),
                p.getBalancedFreeSpread(), p.getAvoidAdjacentSingles()
        );
    }

    private static RuleProfileResponse toProfileResponse(SchedulingRuleProfileEntity p, long schoolRev) {
        return new RuleProfileResponse(
                p.getId(), p.getAcademicYearId(), p.getName(), p.isDefault(), true,
                SoftWeightsDto.fromDomain(toSoftWeights(p)),
                SchedulingRulesPolicy.IMMUTABLE_HARD_CONSTRAINTS,
                DEFERRED_SOFT_CONSTRAINTS,
                p.getProfileVersion(), schoolRev, p.getVersionLock()
        );
    }

    private static String blankToNull(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private static ApiException archivedYear() {
        return new ApiException(HttpStatus.CONFLICT, "ARCHIVED_ACADEMIC_YEAR",
                "Cannot modify scheduling rules, preferences, or locked lessons for an archived academic year.");
    }

    private static ApiException conflict(String msg) {
        return new ApiException(HttpStatus.CONFLICT, "DEPENDENT_RESOURCE_CONFLICT", msg);
    }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "The requested resource was not found.");
    }

    record LockState(
            YearContext yearContext,
            List<CalendarDaySlots> calendarDays,
            List<TimeSlotEntity> slotEntities,
            Map<UUID, SlotRef> slotMap,
            Map<UUID, List<SlotRef>> orderedSlotsByDay,
            Map<UUID, Map<UUID, PreferenceType>> teacherDayPrefs,
            Map<UUID, Map<UUID, PreferenceType>> teacherSlotPrefs,
            Map<UUID, Map<UUID, String>> classDayReasons,
            Map<UUID, Map<UUID, String>> classSlotReasons,
            Map<String, SubjectSlotPreferenceType> effectiveSubjectPrefs,
            Map<UUID, TeachingAssignmentEntity> assignEntityById,
            Map<UUID, AssignmentMeta> assignmentsById,
            Map<UUID, TeacherMeta> teachersById,
            Map<UUID, LockedLessonEntity> lockEntityById,
            List<LockInput> lockInputs,
            LockReconciliationResult reconciliation
    ) {
    }
}
