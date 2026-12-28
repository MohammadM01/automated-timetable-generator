package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import io.github.mohammadm01.ismtimetables.audit.application.AuditCommand;
import io.github.mohammadm01.ismtimetables.audit.application.AuditService;
import io.github.mohammadm01.ismtimetables.audit.domain.AuditOutcome;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.ClassCurriculumResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.EffectiveSubjectRequirementListResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.EffectiveSubjectRequirementResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.LessonBlockDto;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.UpsertSubjectRequirementRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.VersionedResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.CurriculumOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AcademicStructureRules;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AcademicYearStatus;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.ClassCapacityCalculator;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.EffectiveCurriculumResolver;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.EffectiveCurriculumResolver.EffectiveRequirement;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.EffectiveCurriculumResolver.RequirementInput;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.EffectiveCurriculumResolver.ResolvedClassCurriculum;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.EffectiveCurriculumResolver.SubjectInfo;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.LessonBlockRules;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.LessonBlockRules.BlockBreakdown;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.LessonBlockRules.BlockSpec;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.RequirementScope;
import io.github.mohammadm01.ismtimetables.shared.error.ApiException;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manages standard-level curriculum defaults, complete division overrides (BR-023),
 * BR-005 single+double lesson block validation, and batch effective curriculum resolution.
 * <p>
 * Global lock order: {@code schools} → {@code academic_years} → {@code standards} →
 * {@code class_sections} → {@code subjects} → {@code subject_requirements}.
 */
@Service
class CurriculumService implements CurriculumOperations.Requirements {

    private final SchoolRepository schoolRepository;
    private final AcademicYearRepository yearRepository;
    private final StandardRepository standardRepository;
    private final ClassSectionRepository classSectionRepository;
    private final SubjectRepository subjectRepository;
    private final SubjectRequirementRepository requirementRepository;
    private final WorkingDayLayoutRepository dayLayoutRepository;
    private final TimeSlotRepository timeSlotRepository;
    private final ClassSlotUnavailabilityRepository classUnavailabilityRepository;
    private final AuditService auditService;
    private final Clock clock;

    CurriculumService(
            SchoolRepository schoolRepository,
            AcademicYearRepository yearRepository,
            StandardRepository standardRepository,
            ClassSectionRepository classSectionRepository,
            SubjectRepository subjectRepository,
            SubjectRequirementRepository requirementRepository,
            WorkingDayLayoutRepository dayLayoutRepository,
            TimeSlotRepository timeSlotRepository,
            ClassSlotUnavailabilityRepository classUnavailabilityRepository,
            AuditService auditService,
            Clock clock
    ) {
        this.schoolRepository = schoolRepository;
        this.yearRepository = yearRepository;
        this.standardRepository = standardRepository;
        this.classSectionRepository = classSectionRepository;
        this.subjectRepository = subjectRepository;
        this.requirementRepository = requirementRepository;
        this.dayLayoutRepository = dayLayoutRepository;
        this.timeSlotRepository = timeSlotRepository;
        this.classUnavailabilityRepository = classUnavailabilityRepository;
        this.auditService = auditService;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public EffectiveSubjectRequirementListResponse listEffectiveRequirements(
            AuthorizedSchool auth,
            UUID yearId,
            UUID standardId,
            UUID classSectionId,
            boolean includeInherited
    ) {
        SchoolEntity school = schoolRepository.findById(auth.schoolId()).orElseThrow(CurriculumService::notFound);
        yearRepository.findBySchoolIdAndId(auth.schoolId(), yearId).orElseThrow(CurriculumService::notFound);

        Map<UUID, SubjectInfo> subjectsById = loadSubjectsMap(auth.schoolId());
        List<SubjectRequirementEntity> allReqs = standardId != null
                ? requirementRepository.findBySchoolIdAndAcademicYearIdAndStandardId(auth.schoolId(), yearId, standardId)
                : requirementRepository.findBySchoolIdAndAcademicYearId(auth.schoolId(), yearId);

        List<EffectiveSubjectRequirementResponse> out = new ArrayList<>();
        if (classSectionId != null) {
            ClassSectionEntity section = classSectionRepository.findBySchoolIdAndAcademicYearIdAndId(
                            auth.schoolId(), yearId, classSectionId)
                    .orElseThrow(CurriculumService::notFound);
            if (standardId != null && !section.getStandardId().equals(standardId)) {
                throw notFound();
            }
            List<RequirementInput> stdInputs = toInputs(allReqs, RequirementScope.STANDARD);
            List<RequirementInput> ovInputs = toInputs(allReqs, RequirementScope.CLASS_OVERRIDE);
            ResolvedClassCurriculum resolved = EffectiveCurriculumResolver.resolve(
                    section.getId(), section.getStandardId(), stdInputs, ovInputs, subjectsById, null);
            for (EffectiveRequirement er : resolved.requirements()) {
                if (!includeInherited && er.inherited()) {
                    continue;
                }
                out.add(toResponse(er, school.getSchedulingConfigRevision()));
            }
            return new EffectiveSubjectRequirementListResponse(out);
        }

        // Standard-level listing (plus explicit overrides when standardId omitted or queried directly)
        for (SubjectRequirementEntity r : allReqs) {
            if (standardId != null && !r.getStandardId().equals(standardId)) {
                continue;
            }
            if (!includeInherited && r.getScopeType() == RequirementScope.STANDARD) {
                continue;
            }
            SubjectInfo subj = subjectsById.get(r.getSubjectId());
            if (subj == null) {
                continue;
            }
            out.add(toEntityResponse(r, subj, r.getScopeType() == RequirementScope.STANDARD, null,
                    school.getSchedulingConfigRevision()));
        }
        out.sort(Comparator
                .comparing(EffectiveSubjectRequirementResponse::standardId)
                .thenComparing(r -> r.classSectionId() == null ? "" : r.classSectionId().toString())
                .thenComparing(EffectiveSubjectRequirementResponse::subjectName, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(EffectiveSubjectRequirementResponse::subjectId));
        return new EffectiveSubjectRequirementListResponse(out);
    }

    @Override
    @Transactional(readOnly = true)
    public VersionedResult<ClassCurriculumResponse> getClassCurriculum(
            AuthorizedSchool auth,
            UUID yearId,
            UUID classSectionId
    ) {
        SchoolEntity school = schoolRepository.findById(auth.schoolId()).orElseThrow(CurriculumService::notFound);
        AcademicYearEntity year = yearRepository.findBySchoolIdAndId(auth.schoolId(), yearId)
                .orElseThrow(CurriculumService::notFound);
        ClassSectionEntity section = classSectionRepository.findBySchoolIdAndAcademicYearIdAndId(
                        auth.schoolId(), yearId, classSectionId)
                .orElseThrow(CurriculumService::notFound);
        StandardEntity standard = standardRepository.findBySchoolIdAndAcademicYearIdAndId(
                        auth.schoolId(), yearId, section.getStandardId())
                .orElseThrow(CurriculumService::notFound);

        Map<UUID, SubjectInfo> subjectsById = loadSubjectsMap(auth.schoolId());
        List<SubjectRequirementEntity> reqs =
                requirementRepository.findBySchoolIdAndAcademicYearIdAndStandardId(
                        auth.schoolId(), yearId, standard.getId());
        List<WorkingDayLayoutEntity> days =
                dayLayoutRepository.findBySchoolIdAndAcademicYearIdOrderByDayOfWeekAsc(auth.schoolId(), yearId);
        List<TimeSlotEntity> slots =
                timeSlotRepository.findBySchoolIdAndAcademicYearIdOrderByWorkingDayLayoutIdAscSequenceNoAsc(
                        auth.schoolId(), yearId);
        List<ClassSlotUnavailabilityEntity> unavails =
                classUnavailabilityRepository.findBySchoolIdAndAcademicYearIdAndClassSectionId(
                        auth.schoolId(), yearId, section.getId());

        ClassCapacityCalculator.CapacityResult cap = ClassCapacityAssembler.evaluate(days, slots, unavails);
        ResolvedClassCurriculum resolved = EffectiveCurriculumResolver.resolve(
                section.getId(),
                standard.getId(),
                toInputs(reqs, RequirementScope.STANDARD),
                toInputs(reqs, RequirementScope.CLASS_OVERRIDE),
                subjectsById,
                cap
        );

        String etag = IfMatchValidator.effectiveCurriculumEtag(
                standard.getCurriculumRevision(),
                section.getCurriculumRevision(),
                year.getCalendarRevision(),
                section.getAvailabilityRevision()
        );
        List<EffectiveSubjectRequirementResponse> items = resolved.requirements().stream()
                .map(er -> toResponse(er, school.getSchedulingConfigRevision()))
                .toList();

        return new VersionedResult<>(
                new ClassCurriculumResponse(
                        section.getId(),
                        AcademicStructureRules.formatClassDisplayLabel(standard.getName(), section.getDivisionLabel()),
                        standard.getId(),
                        standard.getName(),
                        year.getId(),
                        school.getSchedulingConfigRevision(),
                        resolved.totalRequiredPeriods(),
                        resolved.totalSinglePeriods(),
                        resolved.totalDoubleBlocks(),
                        resolved.effectiveAvailablePeriods(),
                        resolved.remainingUnallocatedPeriods(),
                        resolved.excessDemandPeriods(),
                        resolved.adjacentTeachingPairsCapacity(),
                        resolved.maxDisjointDoubleBlockCapacity(),
                        items,
                        resolved.diagnostics()
                ),
                etag
        );
    }

    @Override
    @Transactional(readOnly = true)
    public VersionedResult<EffectiveSubjectRequirementResponse> getStandardRequirement(
            AuthorizedSchool auth,
            UUID yearId,
            UUID standardId,
            UUID subjectId
    ) {
        SchoolEntity school = schoolRepository.findById(auth.schoolId()).orElseThrow(CurriculumService::notFound);
        yearRepository.findBySchoolIdAndId(auth.schoolId(), yearId).orElseThrow(CurriculumService::notFound);
        standardRepository.findBySchoolIdAndAcademicYearIdAndId(auth.schoolId(), yearId, standardId)
                .orElseThrow(CurriculumService::notFound);
        SubjectEntity subject = subjectRepository.findBySchoolIdAndId(auth.schoolId(), subjectId)
                .orElseThrow(CurriculumService::notFound);
        SubjectRequirementEntity entity = requirementRepository
                .findBySchoolIdAndAcademicYearIdAndScopeTypeAndStandardIdAndSubjectId(
                        auth.schoolId(), yearId, RequirementScope.STANDARD, standardId, subjectId)
                .orElseThrow(CurriculumService::notFound);
        return new VersionedResult<>(
                toEntityResponse(entity, toSubjectInfo(subject), false, null, school.getSchedulingConfigRevision()),
                IfMatchValidator.requirementEtag(entity.getId(), entity.getVersionLock())
        );
    }

    @Override
    @Transactional(readOnly = true)
    public VersionedResult<EffectiveSubjectRequirementResponse> getDivisionOverride(
            AuthorizedSchool auth,
            UUID yearId,
            UUID classSectionId,
            UUID subjectId
    ) {
        SchoolEntity school = schoolRepository.findById(auth.schoolId()).orElseThrow(CurriculumService::notFound);
        yearRepository.findBySchoolIdAndId(auth.schoolId(), yearId).orElseThrow(CurriculumService::notFound);
        ClassSectionEntity section = classSectionRepository.findBySchoolIdAndAcademicYearIdAndId(
                        auth.schoolId(), yearId, classSectionId)
                .orElseThrow(CurriculumService::notFound);
        SubjectEntity subject = subjectRepository.findBySchoolIdAndId(auth.schoolId(), subjectId)
                .orElseThrow(CurriculumService::notFound);
        SubjectRequirementEntity override = requirementRepository
                .findBySchoolIdAndAcademicYearIdAndScopeTypeAndClassSectionIdAndSubjectId(
                        auth.schoolId(), yearId, RequirementScope.CLASS_OVERRIDE, classSectionId, subjectId)
                .orElseThrow(CurriculumService::notFound);
        Optional<SubjectRequirementEntity> baseOpt = requirementRepository
                .findBySchoolIdAndAcademicYearIdAndScopeTypeAndStandardIdAndSubjectId(
                        auth.schoolId(), yearId, RequirementScope.STANDARD, section.getStandardId(), subjectId);
        return new VersionedResult<>(
                toEntityResponse(override, toSubjectInfo(subject), false,
                        baseOpt.map(SubjectRequirementEntity::getId).orElse(null),
                        school.getSchedulingConfigRevision()),
                IfMatchValidator.requirementEtag(override.getId(), override.getVersionLock())
        );
    }

    @Override
    @Transactional
    public VersionedResult<EffectiveSubjectRequirementResponse> upsertStandardRequirement(
            AuthorizedSchool auth,
            UUID yearId,
            UUID standardId,
            UUID subjectId,
            String ifMatch,
            String ifNoneMatch,
            UpsertSubjectRequirementRequest request
    ) {
        // Global lock order: schools -> academic_years -> standards -> subjects
        SchoolEntity school = schoolRepository.findByIdForUpdate(auth.schoolId())
                .orElseThrow(CurriculumService::notFound);
        AcademicYearEntity year = yearRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), yearId)
                .orElseThrow(CurriculumService::notFound);
        StandardEntity standard = standardRepository.findBySchoolIdAndAcademicYearIdAndIdForUpdate(
                        auth.schoolId(), yearId, standardId)
                .orElseThrow(CurriculumService::notFound);
        SubjectEntity subject = subjectRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), subjectId)
                .orElseThrow(CurriculumService::notFound);

        if (year.getStatus() == AcademicYearStatus.ARCHIVED) {
            throw archivedYear();
        }
        if (!standard.isActive()) {
            throw conflict("Cannot configure curriculum requirements on an inactive standard.");
        }
        boolean targetActive = request.active() == null || request.active();
        if (targetActive && !subject.isActive()) {
            throw conflict("Cannot attach an inactive subject to a curriculum requirement.");
        }

        Optional<SubjectRequirementEntity> existingOpt =
                requirementRepository.findBySchoolIdAndAcademicYearIdAndScopeTypeAndStandardIdAndSubjectId(
                        auth.schoolId(), yearId, RequirementScope.STANDARD, standardId, subjectId);

        IfMatchValidator.requireCreateOrMatch(
                ifMatch,
                ifNoneMatch,
                existingOpt.map(e -> IfMatchValidator.requirementEtag(e.getId(), e.getVersionLock()))
        );

        if (existingOpt.isEmpty() && !targetActive) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_FAILED",
                    "Cannot create a new standard requirement already marked inactive.");
        }

        BlockBreakdown breakdown = validateBlocks(request, false);
        validateDailyBounds(request);

        Instant now = Instant.now(clock);
        SubjectRequirementEntity entity;
        boolean changed;
        if (existingOpt.isEmpty()) {
            try {
                entity = requirementRepository.saveAndFlush(new SubjectRequirementEntity(
                        auth.schoolId(), yearId, RequirementScope.STANDARD, standardId, null, subjectId,
                        (short) breakdown.weeklyPeriods(),
                        (short) breakdown.singlePeriods(),
                        (short) breakdown.doubleBlocks(),
                        toShortOrNull(request.dailyMaxPeriods()),
                        toShortOrNull(request.minDistinctDays()),
                        now
                ));
            } catch (DataIntegrityViolationException ex) {
                throw new ApiException(HttpStatus.CONFLICT, "DUPLICATE_RESOURCE",
                        "A standard requirement for this subject already exists.");
            }
            changed = true;
        } else {
            entity = existingOpt.get();
            changed = entity.applyValues(
                    (short) breakdown.weeklyPeriods(),
                    (short) breakdown.singlePeriods(),
                    (short) breakdown.doubleBlocks(),
                    toShortOrNull(request.dailyMaxPeriods()),
                    toShortOrNull(request.minDistinctDays()),
                    targetActive,
                    now
            );
            if (changed) {
                entity = requirementRepository.saveAndFlush(entity);
            }
        }

        if (changed) {
            standard.bumpCurriculumRevision(now);
            standardRepository.saveAndFlush(standard);
            school.bumpSchedulingConfigRevision(now);
            schoolRepository.saveAndFlush(school);

            auditService.record(new AuditCommand(
                    auth.schoolId(),
                    auth.userId(),
                    existingOpt.isEmpty() ? "STANDARD_REQUIREMENT_CREATED" : "STANDARD_REQUIREMENT_UPDATED",
                    "subject_requirement",
                    entity.getId(),
                    AuditOutcome.SUCCESS,
                    Map.of(
                            "academicYearId", yearId.toString(),
                            "standardId", standardId.toString(),
                            "subjectId", subjectId.toString(),
                            "weeklyPeriods", entity.getWeeklyPeriods(),
                            "active", entity.isActive(),
                            "schedulingConfigRevision", school.getSchedulingConfigRevision()
                    )
            ));
        }

        SubjectInfo sInfo = toSubjectInfo(subject);
        return new VersionedResult<>(
                toEntityResponse(entity, sInfo, false, null, school.getSchedulingConfigRevision()),
                IfMatchValidator.requirementEtag(entity.getId(), entity.getVersionLock())
        );
    }

    @Override
    @Transactional
    public void deactivateStandardRequirement(
            AuthorizedSchool auth,
            UUID yearId,
            UUID standardId,
            UUID subjectId,
            String ifMatch
    ) {
        // Global lock order: schools -> academic_years -> standards
        SchoolEntity school = schoolRepository.findByIdForUpdate(auth.schoolId())
                .orElseThrow(CurriculumService::notFound);
        AcademicYearEntity year = yearRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), yearId)
                .orElseThrow(CurriculumService::notFound);
        StandardEntity standard = standardRepository.findBySchoolIdAndAcademicYearIdAndIdForUpdate(
                        auth.schoolId(), yearId, standardId)
                .orElseThrow(CurriculumService::notFound);

        if (year.getStatus() == AcademicYearStatus.ARCHIVED) {
            throw archivedYear();
        }

        SubjectRequirementEntity existing =
                requirementRepository.findBySchoolIdAndAcademicYearIdAndScopeTypeAndStandardIdAndSubjectId(
                                auth.schoolId(), yearId, RequirementScope.STANDARD, standardId, subjectId)
                        .orElseThrow(CurriculumService::notFound);

        IfMatchValidator.requireMatches(ifMatch, IfMatchValidator.requirementEtag(existing.getId(), existing.getVersionLock()));

        // Idempotent no-op if already deactivated (preserves revisions & audit count!)
        if (!existing.isActive()) {
            return;
        }

        Instant now = Instant.now(clock);
        existing.applyValues(
                (short) existing.getWeeklyPeriods(),
                (short) existing.getSinglePeriods(),
                (short) existing.getDoubleBlocks(),
                toShortOrNull(existing.getDailyMaxPeriods()),
                toShortOrNull(existing.getMinDistinctDays()),
                false,
                now
        );
        existing = requirementRepository.saveAndFlush(existing);
        standard.bumpCurriculumRevision(now);
        standardRepository.saveAndFlush(standard);
        school.bumpSchedulingConfigRevision(now);
        schoolRepository.saveAndFlush(school);

        auditService.record(new AuditCommand(
                auth.schoolId(),
                auth.userId(),
                "STANDARD_REQUIREMENT_REMOVED",
                "subject_requirement",
                existing.getId(),
                AuditOutcome.SUCCESS,
                Map.of(
                        "academicYearId", yearId.toString(),
                        "standardId", standardId.toString(),
                        "subjectId", subjectId.toString(),
                        "schedulingConfigRevision", school.getSchedulingConfigRevision()
                )
        ));
    }

    @Override
    @Transactional
    public VersionedResult<EffectiveSubjectRequirementResponse> upsertDivisionOverride(
            AuthorizedSchool auth,
            UUID yearId,
            UUID classSectionId,
            UUID subjectId,
            String ifMatch,
            String ifNoneMatch,
            UpsertSubjectRequirementRequest request
    ) {
        // Global lock order: schools -> academic_years -> standards -> class_sections -> subjects
        SchoolEntity school = schoolRepository.findByIdForUpdate(auth.schoolId())
                .orElseThrow(CurriculumService::notFound);
        AcademicYearEntity year = yearRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), yearId)
                .orElseThrow(CurriculumService::notFound);
        ClassSectionEntity probe = classSectionRepository.findBySchoolIdAndAcademicYearIdAndId(
                        auth.schoolId(), yearId, classSectionId)
                .orElseThrow(CurriculumService::notFound);
        StandardEntity standard = standardRepository.findBySchoolIdAndAcademicYearIdAndIdForUpdate(
                        auth.schoolId(), yearId, probe.getStandardId())
                .orElseThrow(CurriculumService::notFound);
        ClassSectionEntity section = classSectionRepository.findBySchoolIdAndAcademicYearIdAndIdForUpdate(
                        auth.schoolId(), yearId, classSectionId)
                .orElseThrow(CurriculumService::notFound);
        SubjectEntity subject = subjectRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), subjectId)
                .orElseThrow(CurriculumService::notFound);

        if (year.getStatus() == AcademicYearStatus.ARCHIVED) {
            throw archivedYear();
        }
        if (!section.isActive() || !standard.isActive()) {
            throw conflict("Cannot create or modify an override on an inactive class section or standard.");
        }
        boolean targetActive = request.active() == null || request.active();
        if (targetActive && !subject.isActive()) {
            throw conflict("Cannot attach an inactive subject to a division override.");
        }

        Optional<SubjectRequirementEntity> baseOpt =
                requirementRepository.findBySchoolIdAndAcademicYearIdAndScopeTypeAndStandardIdAndSubjectId(
                        auth.schoolId(), yearId, RequirementScope.STANDARD, standard.getId(), subjectId);
        Optional<SubjectRequirementEntity> existingOpt =
                requirementRepository.findBySchoolIdAndAcademicYearIdAndScopeTypeAndClassSectionIdAndSubjectId(
                        auth.schoolId(), yearId, RequirementScope.CLASS_OVERRIDE, classSectionId, subjectId);

        IfMatchValidator.requireCreateOrMatch(
                ifMatch,
                ifNoneMatch,
                existingOpt.map(e -> IfMatchValidator.requirementEtag(e.getId(), e.getVersionLock()))
        );

        if (existingOpt.isEmpty() && !targetActive) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_FAILED",
                    "Cannot create a new division override already marked inactive.");
        }

        // Division override permits weeklyPeriods=0 opt-out (EC-007)
        BlockBreakdown breakdown = validateBlocks(request, true);
        validateDailyBounds(request);

        Instant now = Instant.now(clock);
        SubjectRequirementEntity entity;
        boolean changed;
        if (existingOpt.isEmpty()) {
            try {
                entity = requirementRepository.saveAndFlush(new SubjectRequirementEntity(
                        auth.schoolId(), yearId, RequirementScope.CLASS_OVERRIDE, standard.getId(), classSectionId,
                        subjectId,
                        (short) breakdown.weeklyPeriods(),
                        (short) breakdown.singlePeriods(),
                        (short) breakdown.doubleBlocks(),
                        toShortOrNull(request.dailyMaxPeriods()),
                        toShortOrNull(request.minDistinctDays()),
                        now
                ));
            } catch (DataIntegrityViolationException ex) {
                throw new ApiException(HttpStatus.CONFLICT, "DUPLICATE_RESOURCE",
                        "A division override for this subject already exists.");
            }
            changed = true;
        } else {
            entity = existingOpt.get();
            changed = entity.applyValues(
                    (short) breakdown.weeklyPeriods(),
                    (short) breakdown.singlePeriods(),
                    (short) breakdown.doubleBlocks(),
                    toShortOrNull(request.dailyMaxPeriods()),
                    toShortOrNull(request.minDistinctDays()),
                    targetActive,
                    now
            );
            if (changed) {
                entity = requirementRepository.saveAndFlush(entity);
            }
        }

        if (changed) {
            section.bumpCurriculumRevision(now);
            classSectionRepository.saveAndFlush(section);
            school.bumpSchedulingConfigRevision(now);
            schoolRepository.saveAndFlush(school);

            auditService.record(new AuditCommand(
                    auth.schoolId(),
                    auth.userId(),
                    existingOpt.isEmpty() ? "DIVISION_OVERRIDE_CREATED" : "DIVISION_OVERRIDE_UPDATED",
                    "subject_requirement",
                    entity.getId(),
                    AuditOutcome.SUCCESS,
                    Map.of(
                            "academicYearId", yearId.toString(),
                            "classSectionId", classSectionId.toString(),
                            "subjectId", subjectId.toString(),
                            "weeklyPeriods", entity.getWeeklyPeriods(),
                            "schedulingConfigRevision", school.getSchedulingConfigRevision()
                    )
            ));
        }

        return new VersionedResult<>(
                toEntityResponse(entity, toSubjectInfo(subject), false,
                        baseOpt.map(SubjectRequirementEntity::getId).orElse(null),
                        school.getSchedulingConfigRevision()),
                IfMatchValidator.requirementEtag(entity.getId(), entity.getVersionLock())
        );
    }

    @Override
    @Transactional
    public void deleteDivisionOverride(
            AuthorizedSchool auth,
            UUID yearId,
            UUID classSectionId,
            UUID subjectId,
            String ifMatch
    ) {
        SchoolEntity school = schoolRepository.findByIdForUpdate(auth.schoolId())
                .orElseThrow(CurriculumService::notFound);
        AcademicYearEntity year = yearRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), yearId)
                .orElseThrow(CurriculumService::notFound);
        ClassSectionEntity probe = classSectionRepository.findBySchoolIdAndAcademicYearIdAndId(
                        auth.schoolId(), yearId, classSectionId)
                .orElseThrow(CurriculumService::notFound);
        standardRepository.findBySchoolIdAndAcademicYearIdAndIdForUpdate(
                        auth.schoolId(), yearId, probe.getStandardId())
                .orElseThrow(CurriculumService::notFound);
        ClassSectionEntity section = classSectionRepository.findBySchoolIdAndAcademicYearIdAndIdForUpdate(
                        auth.schoolId(), yearId, classSectionId)
                .orElseThrow(CurriculumService::notFound);

        if (year.getStatus() == AcademicYearStatus.ARCHIVED) {
            throw archivedYear();
        }

        SubjectRequirementEntity override =
                requirementRepository.findBySchoolIdAndAcademicYearIdAndScopeTypeAndClassSectionIdAndSubjectId(
                                auth.schoolId(), yearId, RequirementScope.CLASS_OVERRIDE, classSectionId, subjectId)
                        .orElseThrow(CurriculumService::notFound);

        IfMatchValidator.requireMatches(ifMatch, IfMatchValidator.requirementEtag(override.getId(), override.getVersionLock()));

        Instant now = Instant.now(clock);
        UUID deletedId = override.getId();
        requirementRepository.delete(override);
        requirementRepository.flush();

        section.bumpCurriculumRevision(now);
        classSectionRepository.saveAndFlush(section);
        school.bumpSchedulingConfigRevision(now);
        schoolRepository.saveAndFlush(school);

        auditService.record(new AuditCommand(
                auth.schoolId(),
                auth.userId(),
                "DIVISION_OVERRIDE_REMOVED",
                "subject_requirement",
                deletedId,
                AuditOutcome.SUCCESS,
                Map.of(
                        "academicYearId", yearId.toString(),
                        "classSectionId", classSectionId.toString(),
                        "subjectId", subjectId.toString(),
                        "schedulingConfigRevision", school.getSchedulingConfigRevision()
                )
        ));
    }

    private static BlockBreakdown validateBlocks(UpsertSubjectRequirementRequest req, boolean allowZero) {
        List<BlockSpec> specs = req.blocks().stream()
                .map(b -> new BlockSpec(b.durationPeriods(), b.count()))
                .toList();
        try {
            return LessonBlockRules.validateAndNormalize(req.weeklyPeriods(), specs, allowZero);
        } catch (IllegalArgumentException ex) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "INVALID_LESSON_BLOCK",
                    ex.getMessage(),
                    List.of(new ApiException.FieldViolation("blocks", "INVALID_LESSON_BLOCK", ex.getMessage()))
            );
        }
    }

    private static void validateDailyBounds(UpsertSubjectRequirementRequest req) {
        if (req.weeklyPeriods() > 0 && req.dailyMaxPeriods() != null && req.minDistinctDays() != null
                && (long) req.dailyMaxPeriods() * req.minDistinctDays() < 0) {
            // unreachable guard for clarity
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_FAILED", "Invalid daily bounds.");
        }
    }

    Map<UUID, SubjectInfo> loadSubjectsMap(UUID schoolId) {
        Map<UUID, SubjectInfo> map = new HashMap<>();
        for (SubjectEntity s : subjectRepository.findBySchoolIdOrderByNameAscIdAsc(schoolId)) {
            map.put(s.getId(), toSubjectInfo(s));
        }
        return map;
    }

    static SubjectInfo toSubjectInfo(SubjectEntity s) {
        return new SubjectInfo(s.getId(), s.getCode(), s.getName(), s.getColorHex(), s.getCategory(), s.isActive());
    }

    static List<RequirementInput> toInputs(List<SubjectRequirementEntity> entities, RequirementScope filter) {
        return entities.stream()
                .filter(e -> e.getScopeType() == filter)
                .map(e -> new RequirementInput(
                        e.getId(), e.getScopeType(), e.getStandardId(), e.getClassSectionId(),
                        e.getSubjectId(), e.getWeeklyPeriods(), e.getSinglePeriods(), e.getDoubleBlocks(),
                        e.getDailyMaxPeriods(), e.getMinDistinctDays(), e.isActive(), e.getVersionLock()
                ))
                .toList();
    }

    private static EffectiveSubjectRequirementResponse toResponse(EffectiveRequirement er, long schoolRev) {
        List<LessonBlockDto> blocks = new BlockBreakdown(er.weeklyPeriods(), er.singlePeriods(), er.doubleBlocks())
                .toBlockSpecs().stream()
                .map(b -> new LessonBlockDto(b.durationPeriods(), b.count()))
                .toList();
        return new EffectiveSubjectRequirementResponse(
                er.id(), er.source(), er.inherited(), er.baseRequirementId(),
                er.standardId(), er.classSectionId(), er.subjectId(),
                er.subjectCode(), er.subjectName(), er.subjectColorHex(), er.subjectCategory(),
                er.weeklyPeriods(), er.singlePeriods(), er.doubleBlocks(),
                er.dailyMaxPeriods(), er.minDistinctDays(), blocks, true, schoolRev, er.versionLock()
        );
    }

    private static EffectiveSubjectRequirementResponse toEntityResponse(
            SubjectRequirementEntity r,
            SubjectInfo s,
            boolean inherited,
            UUID baseId,
            long schoolRev
    ) {
        List<LessonBlockDto> blocks = new BlockBreakdown(r.getWeeklyPeriods(), r.getSinglePeriods(), r.getDoubleBlocks())
                .toBlockSpecs().stream()
                .map(b -> new LessonBlockDto(b.durationPeriods(), b.count()))
                .toList();
        return new EffectiveSubjectRequirementResponse(
                r.getId(), r.getScopeType(), inherited, baseId,
                r.getStandardId(), r.getClassSectionId(), r.getSubjectId(),
                s.code(), s.name(), s.colorHex(), s.category(),
                r.getWeeklyPeriods(), r.getSinglePeriods(), r.getDoubleBlocks(),
                r.getDailyMaxPeriods(), r.getMinDistinctDays(), blocks, r.isActive(), schoolRev, r.getVersionLock()
        );
    }

    private static Short toShortOrNull(Integer val) {
        return val != null ? val.shortValue() : null;
    }

    private static ApiException archivedYear() {
        return new ApiException(HttpStatus.CONFLICT, "ARCHIVED_ACADEMIC_YEAR",
                "Cannot modify curriculum requirements for an archived academic year.");
    }

    private static ApiException conflict(String msg) {
        return new ApiException(HttpStatus.CONFLICT, "DEPENDENT_RESOURCE_CONFLICT", msg);
    }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "The requested resource was not found.");
    }
}
