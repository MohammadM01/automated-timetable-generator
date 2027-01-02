package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import io.github.mohammadm01.ismtimetables.audit.application.AuditCommand;
import io.github.mohammadm01.ismtimetables.audit.application.AuditService;
import io.github.mohammadm01.ismtimetables.audit.domain.AuditOutcome;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.VersionedResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.BulkRestoreTeacherImpactRow;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.BulkRestoreWorkloadDefaultsApplyResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.BulkRestoreWorkloadDefaultsPreviewResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.BulkRestoreWorkloadDefaultsRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.PrincipalProfileResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.TeacherAvailabilityResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.TeacherWorkloadSummaryResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.UpsertPrincipalProfileRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.UpsertWorkloadPolicyRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.WorkloadPolicyResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.TeacherOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AcademicYearStatus;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.EmploymentType;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeacherCapacityCalculator.CapacityDiagnostic;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeacherCapacityCalculator.CapacityResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeacherCapacityCalculator.PolicyInput;
import io.github.mohammadm01.ismtimetables.shared.error.ApiException;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manages academic-year-specific teacher workload policies, effective capacity summaries,
 * and the unified principal teaching profile (reusing common teacher workload & availability rules).
 */
@Service
class TeacherWorkloadService implements TeacherOperations.Workload, TeacherOperations.PrincipalProfile {

    private final SchoolRepository schoolRepository;
    private final SchoolSettingsRepository settingsRepository;
    private final AcademicYearRepository yearRepository;
    private final TeacherRepository teacherRepository;
    private final TeacherWorkloadPolicyRepository policyRepository;
    private final WorkingDayLayoutRepository dayLayoutRepository;
    private final TimeSlotRepository timeSlotRepository;
    private final TeacherSlotPreferenceRepository preferenceRepository;
    private final TeacherAvailabilityService availabilityService;
    private final TeachingAssignmentBatchLoader batchLoader;
    private final AuditService auditService;
    private final Clock clock;

    TeacherWorkloadService(
            SchoolRepository schoolRepository,
            SchoolSettingsRepository settingsRepository,
            AcademicYearRepository yearRepository,
            TeacherRepository teacherRepository,
            TeacherWorkloadPolicyRepository policyRepository,
            WorkingDayLayoutRepository dayLayoutRepository,
            TimeSlotRepository timeSlotRepository,
            TeacherSlotPreferenceRepository preferenceRepository,
            TeacherAvailabilityService availabilityService,
            TeachingAssignmentBatchLoader batchLoader,
            AuditService auditService,
            Clock clock
    ) {
        this.schoolRepository = schoolRepository;
        this.settingsRepository = settingsRepository;
        this.yearRepository = yearRepository;
        this.teacherRepository = teacherRepository;
        this.policyRepository = policyRepository;
        this.dayLayoutRepository = dayLayoutRepository;
        this.timeSlotRepository = timeSlotRepository;
        this.preferenceRepository = preferenceRepository;
        this.availabilityService = availabilityService;
        this.batchLoader = batchLoader;
        this.auditService = auditService;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public VersionedResult<WorkloadPolicyResponse> getWorkloadPolicy(
            AuthorizedSchool auth,
            UUID yearId,
            UUID teacherId
    ) {
        SchoolEntity school = schoolRepository.findById(auth.schoolId()).orElseThrow(TeacherWorkloadService::notFound);
        SchoolSettingsEntity settings = settingsRepository.findById(auth.schoolId()).orElseThrow(TeacherWorkloadService::notFound);
        AcademicYearEntity year = yearRepository.findBySchoolIdAndId(auth.schoolId(), yearId)
                .orElseThrow(TeacherWorkloadService::notFound);
        TeacherEntity teacher = teacherRepository.findBySchoolIdAndId(auth.schoolId(), teacherId)
                .orElseThrow(TeacherWorkloadService::notFound);

        Optional<TeacherWorkloadPolicyEntity> optPolicy =
                policyRepository.findBySchoolIdAndAcademicYearIdAndTeacherId(auth.schoolId(), yearId, teacherId);

        if (optPolicy.isEmpty()) {
            return new VersionedResult<>(
                    new WorkloadPolicyResponse(
                            teacher.getId(), year.getId(), false, false, 0, 0,
                            null, null, null, null, null, 0,
                            List.of(), school.getSchedulingConfigRevision(), -1L
                    ),
                    "\"workload-none\""
            );
        }

        TeacherWorkloadPolicyEntity policy = optPolicy.get();
        CapacityResult cap = computeCapacity(school.getId(), year.getId(), teacher.getId(),
                TeacherCapacityAssembler.toPolicyInput(policy, settings.getDefaultMaxConsecutivePeriods()),
                settings.isBreakResetsConsecutive());
        return new VersionedResult<>(
                toPolicyResponse(policy, cap, school.getSchedulingConfigRevision()),
                IfMatchValidator.workloadEtag(policy.getVersionLock())
        );
    }

    @Override
    @Transactional
    public VersionedResult<WorkloadPolicyResponse> upsertWorkloadPolicy(
            AuthorizedSchool auth,
            UUID yearId,
            UUID teacherId,
            String ifMatch,
            UpsertWorkloadPolicyRequest request
    ) {
        // Global lock order: schools -> academic_years -> teachers
        SchoolEntity school = schoolRepository.findByIdForUpdate(auth.schoolId())
                .orElseThrow(TeacherWorkloadService::notFound);
        SchoolSettingsEntity settings = settingsRepository.findById(auth.schoolId())
                .orElseThrow(TeacherWorkloadService::notFound);
        AcademicYearEntity year = yearRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), yearId)
                .orElseThrow(TeacherWorkloadService::notFound);
        TeacherEntity teacher = teacherRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), teacherId)
                .orElseThrow(TeacherWorkloadService::notFound);

        if (year.getStatus() == AcademicYearStatus.ARCHIVED) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "ARCHIVED_ACADEMIC_YEAR",
                    "Cannot modify workload policy for an archived academic year."
            );
        }

        Optional<TeacherWorkloadPolicyEntity> existingOpt =
                policyRepository.findBySchoolIdAndAcademicYearIdAndTeacherId(auth.schoolId(), yearId, teacherId);

        // Enforce If-Match when updating an existing policy (first-time creation allows omitted or "workload-none").
        if (existingOpt.isPresent()) {
            IfMatchValidator.requireMatches(ifMatch, IfMatchValidator.workloadEtag(existingOpt.get().getVersionLock()));
        } else if (ifMatch != null && !ifMatch.isBlank() && !ifMatch.trim().equals("\"workload-none\"")) {
            throw new ApiException(
                    HttpStatus.PRECONDITION_FAILED,
                    "PRECONDITION_FAILED",
                    "This item was updated in another session. Reload to see the latest version."
            );
        }

        UpsertResult saved = saveValidatedPolicy(school, settings, year, teacher, request, existingOpt, true);

        if (saved.changed()) {
            auditService.record(new AuditCommand(
                    auth.schoolId(),
                    auth.userId(),
                    "TEACHER_WORKLOAD_UPDATED",
                    "teacher_workload_policy",
                    saved.entity().getId(),
                    AuditOutcome.SUCCESS,
                    Map.of(
                            "teacherId", teacher.getId().toString(),
                            "academicYearId", year.getId().toString(),
                            "teachingEnabled", saved.entity().isTeachingEnabled(),
                            "maxWeeklyPeriods", saved.entity().getMaxWeeklyPeriods(),
                            "schedulingConfigRevision", school.getSchedulingConfigRevision()
                    )
            ));
        }

        return new VersionedResult<>(
                toPolicyResponse(saved.entity(), saved.capacity(), school.getSchedulingConfigRevision()),
                IfMatchValidator.workloadEtag(saved.entity().getVersionLock())
        );
    }

    @Override
    @Transactional(readOnly = true)
    public TeacherWorkloadSummaryResponse getWorkloadSummary(
            AuthorizedSchool auth,
            UUID yearId,
            UUID teacherId
    ) {
        SchoolEntity school = schoolRepository.findById(auth.schoolId()).orElseThrow(TeacherWorkloadService::notFound);
        SchoolSettingsEntity settings = settingsRepository.findById(auth.schoolId()).orElseThrow(TeacherWorkloadService::notFound);
        AcademicYearEntity year = yearRepository.findBySchoolIdAndId(auth.schoolId(), yearId)
                .orElseThrow(TeacherWorkloadService::notFound);
        TeacherEntity teacher = teacherRepository.findBySchoolIdAndId(auth.schoolId(), teacherId)
                .orElseThrow(TeacherWorkloadService::notFound);

        Optional<TeacherWorkloadPolicyEntity> optPolicy =
                policyRepository.findBySchoolIdAndAcademicYearIdAndTeacherId(auth.schoolId(), yearId, teacherId);

        TeachingAssignmentBatchLoader.YearContext ctx = batchLoader.load(school.getId(), yearId);
        int assignedPeriods = ctx.coverage().teacherReconciliations().stream()
                .filter(tr -> tr.teacherId().equals(teacherId))
                .mapToInt(io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeachingCoverageResolver.TeacherWorkloadReconciliation::assignedWeeklyPeriods)
                .findFirst()
                .orElse(0);

        if (optPolicy.isEmpty()) {
            CapacityResult calOnly = computeCapacity(
                    school.getId(), yearId, teacherId,
                    new PolicyInput(true, 99, 999, null, null, 0, null, null),
                    settings.isBreakResetsConsecutive()
            );
            return new TeacherWorkloadSummaryResponse(
                    teacher.getId(), teacher.getDisplayName(), teacher.getTeacherCode(),
                    teacher.getEmploymentType(), teacher.isPrincipalProfile(), teacher.isActive(),
                    year.getId(), false, false, 0, 0,
                    null, null, null, null, null,
                    calOnly.totalTeachingPeriods(),
                    calOnly.totalEligibleTeachingPeriods(),
                    calOnly.totalAdminBlockedPeriods(),
                    0,
                    assignedPeriods,
                    "ACTIVE",
                    assignedPeriods > 0,
                    calOnly.dailyBreakdowns(),
                    List.of(new CapacityDiagnostic("WORKLOAD_POLICY_MISSING",
                            "Configure a workload policy for this teacher and academic year.", true))
            );
        }

        TeacherWorkloadPolicyEntity p = optPolicy.get();
        CapacityResult cap = computeCapacity(
                school.getId(), yearId, teacherId,
                TeacherCapacityAssembler.toPolicyInput(p, settings.getDefaultMaxConsecutivePeriods()),
                settings.isBreakResetsConsecutive()
        );
        boolean overloaded = assignedPeriods > cap.effectiveWeeklyUpperBound()
                || (p.getExactWeeklyTarget() != null && (p.getExactWeeklyTarget() > cap.effectiveWeeklyUpperBound()
                || assignedPeriods > p.getExactWeeklyTarget()));

        return new TeacherWorkloadSummaryResponse(
                teacher.getId(), teacher.getDisplayName(), teacher.getTeacherCode(),
                teacher.getEmploymentType(), teacher.isPrincipalProfile(), teacher.isActive(),
                year.getId(), true, p.isTeachingEnabled(),
                p.getMaxWeeklyPeriods(), p.getMaxDailyPeriods(),
                p.getExactWeeklyTarget(), p.getPreferredWeeklyTarget(),
                p.getMinFreePeriodsPerDay(), p.getMinFreePeriodsPerWeek(),
                p.getMaxConsecutivePeriods(),
                cap.totalTeachingPeriods(),
                cap.totalEligibleTeachingPeriods(),
                cap.totalAdminBlockedPeriods(),
                cap.effectiveWeeklyUpperBound(),
                assignedPeriods,
                "ACTIVE",
                overloaded,
                cap.dailyBreakdowns(),
                cap.diagnostics()
        );
    }

    @Override
    @Transactional(readOnly = true)
    public PrincipalProfileResponse getPrincipalProfile(AuthorizedSchool auth, UUID yearId) {
        SchoolEntity school = schoolRepository.findById(auth.schoolId()).orElseThrow(TeacherWorkloadService::notFound);
        SchoolSettingsEntity settings = settingsRepository.findById(auth.schoolId()).orElseThrow(TeacherWorkloadService::notFound);
        AcademicYearEntity year = yearRepository.findBySchoolIdAndId(auth.schoolId(), yearId)
                .orElseThrow(TeacherWorkloadService::notFound);

        Optional<TeacherEntity> principalTeacher =
                teacherRepository.findBySchoolIdAndPrincipalProfileTrue(auth.schoolId());

        if (principalTeacher.isEmpty()) {
            return new PrincipalProfileResponse(false, null, year.getId(), false, null, List.of(), List.of(), 0, List.of());
        }

        TeacherEntity teacher = principalTeacher.get();
        Optional<TeacherWorkloadPolicyEntity> optPolicy =
                policyRepository.findBySchoolIdAndAcademicYearIdAndTeacherId(auth.schoolId(), year.getId(), teacher.getId());
        TeacherAvailabilityResponse avail = availabilityService.buildResult(school, year, teacher).body();

        if (optPolicy.isEmpty()) {
            return new PrincipalProfileResponse(
                    false, teacher.getId(), year.getId(), false, null,
                    avail.unavailableDays(), avail.preferences(), 0, List.of()
            );
        }

        TeacherWorkloadPolicyEntity policy = optPolicy.get();
        CapacityResult cap = computeCapacity(
                school.getId(), year.getId(), teacher.getId(),
                TeacherCapacityAssembler.toPolicyInput(policy, settings.getDefaultMaxConsecutivePeriods()),
                settings.isBreakResetsConsecutive()
        );
        return new PrincipalProfileResponse(
                true,
                teacher.getId(),
                year.getId(),
                policy.isTeachingEnabled(),
                toPolicyResponse(policy, cap, school.getSchedulingConfigRevision()),
                avail.unavailableDays(),
                avail.preferences(),
                cap.effectiveWeeklyUpperBound(),
                cap.diagnostics()
        );
    }

    @Override
    @Transactional
    public PrincipalProfileResponse upsertPrincipalProfile(
            AuthorizedSchool auth,
            UUID yearId,
            UpsertPrincipalProfileRequest request
    ) {
        // Global lock order: schools -> academic_years -> teachers
        SchoolEntity school = schoolRepository.findByIdForUpdate(auth.schoolId())
                .orElseThrow(TeacherWorkloadService::notFound);
        SchoolSettingsEntity settings = settingsRepository.findById(auth.schoolId())
                .orElseThrow(TeacherWorkloadService::notFound);
        AcademicYearEntity year = yearRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), yearId)
                .orElseThrow(TeacherWorkloadService::notFound);

        if (year.getStatus() == AcademicYearStatus.ARCHIVED) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "ARCHIVED_ACADEMIC_YEAR",
                    "Cannot modify principal teaching profile for an archived academic year."
            );
        }

        if (!Objects.equals(request.teachingEnabled(), request.workloadPolicy().teachingEnabled())) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "VALIDATION_FAILED",
                    "teachingEnabled must match workloadPolicy.teachingEnabled.",
                    List.of(new ApiException.FieldViolation("workloadPolicy.teachingEnabled", "INCONSISTENT_TEACHING_FLAG",
                            "teachingEnabled must match workloadPolicy.teachingEnabled."))
            );
        }

        Instant now = Instant.now(clock);
        TeacherEntity principalTeacher = findOrCreatePrincipalTeacher(auth, now);

        // Apply availability FIRST so capacity calculation immediately reflects admin blocks & day offs!
        boolean availChanged = false;
        if (request.unavailableDays() != null || request.availability() != null) {
            availChanged = availabilityService.applyAvailabilityInternal(
                    school, year, principalTeacher,
                    request.unavailableDays(), request.availability(),
                    false
            );
        }

        Optional<TeacherWorkloadPolicyEntity> existingPolicy =
                policyRepository.findBySchoolIdAndAcademicYearIdAndTeacherId(
                        school.getId(), year.getId(), principalTeacher.getId());

        UpsertResult policySaved = saveValidatedPolicy(
                school, settings, year, principalTeacher,
                request.workloadPolicy(), existingPolicy, false
        );

        boolean anyChanged = availChanged || policySaved.changed();
        if (anyChanged) {
            school.bumpSchedulingConfigRevision(now);
            schoolRepository.saveAndFlush(school);

            String action = policySaved.entity().isTeachingEnabled()
                    ? (existingPolicy.isEmpty() ? "PRINCIPAL_TEACHING_ENABLED" : "PRINCIPAL_TEACHING_POLICY_UPDATED")
                    : "PRINCIPAL_TEACHING_DISABLED";
            auditService.record(new AuditCommand(
                    auth.schoolId(),
                    auth.userId(),
                    action,
                    "teacher",
                    principalTeacher.getId(),
                    AuditOutcome.SUCCESS,
                    Map.of(
                            "academicYearId", year.getId().toString(),
                            "teachingEnabled", policySaved.entity().isTeachingEnabled(),
                            "maxWeeklyPeriods", policySaved.entity().getMaxWeeklyPeriods(),
                            "schedulingConfigRevision", school.getSchedulingConfigRevision()
                    )
            ));
        }

        TeacherAvailabilityResponse avail = availabilityService.buildResult(school, year, principalTeacher).body();
        return new PrincipalProfileResponse(
                true,
                principalTeacher.getId(),
                year.getId(),
                policySaved.entity().isTeachingEnabled(),
                toPolicyResponse(policySaved.entity(), policySaved.capacity(), school.getSchedulingConfigRevision()),
                avail.unavailableDays(),
                avail.preferences(),
                policySaved.capacity().effectiveWeeklyUpperBound(),
                policySaved.capacity().diagnostics()
        );
    }

    private TeacherEntity findOrCreatePrincipalTeacher(AuthorizedSchool auth, Instant now) {
        Optional<TeacherEntity> existing = teacherRepository.findBySchoolIdAndPrincipalProfileTrue(auth.schoolId());
        if (existing.isPresent()) {
            return teacherRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), existing.get().getId())
                    .orElse(existing.get());
        }
        try {
            return teacherRepository.saveAndFlush(new TeacherEntity(
                    auth.schoolId(),
                    auth.userId(),
                    "PRINCIPAL",
                    "School Principal",
                    EmploymentType.FULL_TIME,
                    true,
                    now
            ));
        } catch (DataIntegrityViolationException ex) {
            // Concurrent enable race protected by partial unique index uq_teachers_one_principal_per_school!
            return teacherRepository.findBySchoolIdAndPrincipalProfileTrue(auth.schoolId())
                    .orElseThrow(() -> ex);
        }
    }

    private UpsertResult saveValidatedPolicy(
            SchoolEntity school,
            SchoolSettingsEntity settings,
            AcademicYearEntity year,
            TeacherEntity teacher,
            UpsertWorkloadPolicyRequest req,
            Optional<TeacherWorkloadPolicyEntity> existingOpt,
            boolean bumpSchoolRevision
    ) {
        validateWorkloadBounds(req);

        PolicyInput policyInput = new PolicyInput(
                req.teachingEnabled(),
                req.maxDailyPeriods(),
                req.maxWeeklyPeriods(),
                req.exactWeeklyTarget(),
                req.preferredWeeklyTarget(),
                req.minFreePeriodsPerDay(),
                req.minFreePeriodsPerWeek(),
                req.maxConsecutivePeriods() != null ? req.maxConsecutivePeriods() : settings.getDefaultMaxConsecutivePeriods()
        );

        CapacityResult capacity = computeCapacity(
                school.getId(), year.getId(), teacher.getId(),
                policyInput, settings.isBreakResetsConsecutive()
        );

        // Reject impossible mandatory exact targets!
        if (req.exactWeeklyTarget() != null && req.exactWeeklyTarget() > capacity.effectiveWeeklyUpperBound()) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "WORKLOAD_LIMIT_EXCEEDED",
                    "Exact weekly target (" + req.exactWeeklyTarget()
                            + ") exceeds effective achievable upper bound (" + capacity.effectiveWeeklyUpperBound() + ").",
                    List.of(new ApiException.FieldViolation(
                            "exactWeeklyTarget",
                            "EXACT_TARGET_EXCEEDS_CAPACITY",
                            "Maximum achievable teaching periods under the current calendar and rules: "
                                    + capacity.effectiveWeeklyUpperBound() + "."
                    ))
            );
        }

        Instant now = Instant.now(clock);
        TeacherWorkloadPolicyEntity entity;
        boolean changed;
        if (existingOpt.isEmpty()) {
            entity = policyRepository.saveAndFlush(new TeacherWorkloadPolicyEntity(
                    school.getId(), year.getId(), teacher.getId(),
                    req.teachingEnabled(), req.maxDailyPeriods(), req.maxWeeklyPeriods(),
                    req.exactWeeklyTarget(), req.preferredWeeklyTarget(),
                    req.minFreePeriodsPerDay(), req.minFreePeriodsPerWeek(),
                    req.maxConsecutivePeriods(), now
            ));
            changed = true;
        } else {
            entity = existingOpt.get();
            changed = entity.applyValues(
                    req.teachingEnabled(), req.maxDailyPeriods(), req.maxWeeklyPeriods(),
                    req.exactWeeklyTarget(), req.preferredWeeklyTarget(),
                    req.minFreePeriodsPerDay(), req.minFreePeriodsPerWeek(),
                    req.maxConsecutivePeriods(), now
            );
            if (changed) {
                entity = policyRepository.saveAndFlush(entity);
            }
        }

        if (changed && bumpSchoolRevision) {
            school.bumpSchedulingConfigRevision(now);
            schoolRepository.saveAndFlush(school);
        }
        return new UpsertResult(entity, capacity, changed);
    }

    @Override
    @Transactional(readOnly = true)
    public BulkRestoreWorkloadDefaultsPreviewResponse previewBulkRestoreWorkloadDefaults(
            AuthorizedSchool auth,
            UUID yearId,
            BulkRestoreWorkloadDefaultsRequest request
    ) {
        SchoolEntity school = schoolRepository.findById(auth.schoolId()).orElseThrow(TeacherWorkloadService::notFound);
        SchoolSettingsEntity settings = settingsRepository.findById(auth.schoolId()).orElseThrow(TeacherWorkloadService::notFound);
        AcademicYearEntity year = yearRepository.findBySchoolIdAndId(auth.schoolId(), yearId)
                .orElseThrow(TeacherWorkloadService::notFound);

        BulkPlan plan = buildBulkRestorePlan(school, settings, year, request, false);
        return new BulkRestoreWorkloadDefaultsPreviewResponse(
                year.getId(),
                settings.getDefaultMaxConsecutivePeriods(),
                school.getSchedulingConfigRevision(),
                plan.willUpdate(),
                plan.alreadyDefault(),
                plan.blocked(),
                plan.skipped(),
                plan.blocked() == 0 && plan.willUpdate() > 0,
                plan.items()
        );
    }

    @Override
    @Transactional
    public BulkRestoreWorkloadDefaultsApplyResponse applyBulkRestoreWorkloadDefaults(
            AuthorizedSchool auth,
            UUID yearId,
            BulkRestoreWorkloadDefaultsRequest request
    ) {
        // Global lock order: schools -> academic_years -> teachers (sorted UUIDs)
        SchoolEntity school = schoolRepository.findByIdForUpdate(auth.schoolId())
                .orElseThrow(TeacherWorkloadService::notFound);
        SchoolSettingsEntity settings = settingsRepository.findById(auth.schoolId())
                .orElseThrow(TeacherWorkloadService::notFound);
        AcademicYearEntity year = yearRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), yearId)
                .orElseThrow(TeacherWorkloadService::notFound);

        if (year.getStatus() == AcademicYearStatus.ARCHIVED) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "ARCHIVED_ACADEMIC_YEAR",
                    "Cannot restore workload defaults for an archived academic year."
            );
        }
        if (request.expectedConfigRevision() != null
                && school.getSchedulingConfigRevision() != request.expectedConfigRevision()) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "CONFIG_REVISION_CONFLICT",
                    "School configuration changed in another session. Reload the preview before restoring defaults."
            );
        }

        BulkPlan plan = buildBulkRestorePlan(school, settings, year, request, true);
        if (plan.blocked() > 0) {
            List<ApiException.FieldViolation> violations = plan.items().stream()
                    .filter(it -> "BLOCKED".equals(it.status()))
                    .map(it -> new ApiException.FieldViolation(
                            it.teacherCode() != null ? it.teacherCode() : it.teacherId().toString(),
                            "WORKLOAD_DEFAULTS_CONFLICT",
                            it.displayName() + ": " + it.reason()))
                    .toList();
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "WORKLOAD_DEFAULTS_CONFLICT",
                    plan.blocked() + " selected teacher(s) would exceed capacity under school defaults. No changes were applied.",
                    violations
            );
        }

        Instant now = Instant.now(clock);
        int updated = 0;
        int unchanged = 0;
        int skipped = 0;
        List<BulkRestoreTeacherImpactRow> results = new ArrayList<>(plan.items().size());
        for (BulkRestoreTarget target : plan.targets()) {
            BulkRestoreTeacherImpactRow row = target.row();
            if ("WILL_UPDATE".equals(row.status()) && target.policy() != null) {
                TeacherWorkloadPolicyEntity p = target.policy();
                boolean changed = p.applyValues(
                        p.isTeachingEnabled(),
                        p.getMaxDailyPeriods(),
                        p.getMaxWeeklyPeriods(),
                        target.newExactTarget(),
                        target.newPreferredTarget(),
                        target.newMinFreePerDay(),
                        target.newMinFreePerWeek(),
                        target.newMaxConsecutiveOverride(),
                        now
                );
                if (changed) {
                    policyRepository.saveAndFlush(p);
                    updated++;
                    results.add(new BulkRestoreTeacherImpactRow(
                            row.teacherId(), row.teacherCode(), row.displayName(), row.isPrincipalProfile(),
                            row.policyConfigured(), row.teachingEnabled(), row.currentMaxConsecutive(),
                            row.newMaxConsecutive(), row.currentExactTarget(), row.currentPreferredTarget(),
                            row.currentMinFreePerDay(), row.currentMinFreePerWeek(), row.currentUpperBound(),
                            row.newUpperBound(), row.assignedWeeklyPeriods(), "UPDATED", row.reason()));
                } else {
                    unchanged++;
                    results.add(row);
                }
            } else if ("ALREADY_DEFAULT".equals(row.status())) {
                unchanged++;
                results.add(row);
            } else {
                skipped++;
                results.add(row);
            }
        }

        if (updated > 0) {
            school.bumpSchedulingConfigRevision(now);
            schoolRepository.saveAndFlush(school);
            auditService.record(new AuditCommand(
                    auth.schoolId(),
                    auth.userId(),
                    "TEACHER_WORKLOAD_DEFAULTS_RESTORED",
                    "teacher_workload_policy",
                    year.getId(),
                    AuditOutcome.SUCCESS,
                    Map.of(
                            "academicYearId", year.getId().toString(),
                            "updatedCount", updated,
                            "skippedCount", skipped,
                            "restoreMaxConsecutive", request.effectiveRestoreMaxConsecutive(),
                            "clearTargets", request.effectiveClearTargets(),
                            "clearMinFree", request.effectiveClearMinFree(),
                            "includePrincipal", request.effectiveIncludePrincipal(),
                            "schedulingConfigRevision", school.getSchedulingConfigRevision()
                    )
            ));
        }

        return new BulkRestoreWorkloadDefaultsApplyResponse(
                year.getId(),
                updated,
                unchanged,
                skipped,
                school.getSchedulingConfigRevision(),
                results
        );
    }

    private BulkPlan buildBulkRestorePlan(
            SchoolEntity school,
            SchoolSettingsEntity settings,
            AcademicYearEntity year,
            BulkRestoreWorkloadDefaultsRequest req,
            boolean lockTeachers
    ) {
        if (!req.effectiveRestoreMaxConsecutive() && !req.effectiveClearTargets() && !req.effectiveClearMinFree()) {
            throw new ApiException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "VALIDATION_FAILED",
                    "Select at least one workload override option to restore."
            );
        }

        Set<UUID> uniqueIds = new LinkedHashSet<>(req.teacherIds());
        List<UUID> sortedIds = uniqueIds.stream().sorted(Comparator.comparing(UUID::toString)).toList();

        List<TeacherEntity> teachers = new ArrayList<>(sortedIds.size());
        for (UUID tid : sortedIds) {
            Optional<TeacherEntity> opt = lockTeachers
                    ? teacherRepository.findBySchoolIdAndIdForUpdate(school.getId(), tid)
                    : teacherRepository.findBySchoolIdAndId(school.getId(), tid);
            // Cross-tenant or missing teacher ID strictly returns 404 without leaking existence.
            teachers.add(opt.orElseThrow(TeacherWorkloadService::notFound));
        }

        int schoolDefaultMaxC = settings.getDefaultMaxConsecutivePeriods();
        boolean breakResets = settings.isBreakResetsConsecutive();

        List<WorkingDayLayoutEntity> days =
                dayLayoutRepository.findBySchoolIdAndAcademicYearIdOrderByDayOfWeekAsc(school.getId(), year.getId());
        List<TimeSlotEntity> slots =
                timeSlotRepository.findBySchoolIdAndAcademicYearIdOrderByWorkingDayLayoutIdAscSequenceNoAsc(school.getId(), year.getId());

        Map<UUID, TeacherWorkloadPolicyEntity> policyByTeacher = new HashMap<>();
        for (TeacherWorkloadPolicyEntity p : policyRepository.findBySchoolIdAndAcademicYearId(school.getId(), year.getId())) {
            policyByTeacher.put(p.getTeacherId(), p);
        }

        TeachingAssignmentBatchLoader.YearContext ctx = batchLoader.load(school.getId(), year.getId());
        Map<UUID, Integer> assignedByTeacher = new HashMap<>();
        for (var tr : ctx.coverage().teacherReconciliations()) {
            assignedByTeacher.put(tr.teacherId(), tr.assignedWeeklyPeriods());
        }

        List<BulkRestoreTarget> targets = new ArrayList<>(teachers.size());
        List<BulkRestoreTeacherImpactRow> items = new ArrayList<>(teachers.size());
        int willUpdate = 0;
        int alreadyDefault = 0;
        int blocked = 0;
        int skipped = 0;

        for (TeacherEntity t : teachers) {
            TeacherWorkloadPolicyEntity p = policyByTeacher.get(t.getId());
            int assigned = assignedByTeacher.getOrDefault(t.getId(), 0);
            if (p == null) {
                skipped++;
                BulkRestoreTeacherImpactRow row = new BulkRestoreTeacherImpactRow(
                        t.getId(), t.getTeacherCode(), t.getDisplayName(), t.isPrincipalProfile(),
                        false, false, null, schoolDefaultMaxC,
                        null, null, null, null, 0, 0, assigned,
                        "SKIPPED", "No workload policy configured for this academic year."
                );
                items.add(row);
                targets.add(new BulkRestoreTarget(row, null, null, null, null, null, null));
                continue;
            }
            if (t.isPrincipalProfile() && !req.effectiveIncludePrincipal()) {
                skipped++;
                int currEff = p.getMaxConsecutivePeriods() != null ? p.getMaxConsecutivePeriods() : schoolDefaultMaxC;
                BulkRestoreTeacherImpactRow row = new BulkRestoreTeacherImpactRow(
                        t.getId(), t.getTeacherCode(), t.getDisplayName(), true,
                        true, p.isTeachingEnabled(), currEff, currEff,
                        p.getExactWeeklyTarget(), p.getPreferredWeeklyTarget(),
                        p.getMinFreePeriodsPerDay(), p.getMinFreePeriodsPerWeek(),
                        0, 0, assigned,
                        "SKIPPED", "Principal profile protected by default."
                );
                items.add(row);
                targets.add(new BulkRestoreTarget(row, p, p.getMaxConsecutivePeriods(),
                        p.getExactWeeklyTarget(), p.getPreferredWeeklyTarget(),
                        p.getMinFreePeriodsPerDay(), p.getMinFreePeriodsPerWeek()));
                continue;
            }

            List<TeacherSlotPreferenceEntity> prefs =
                    preferenceRepository.findBySchoolIdAndAcademicYearIdAndTeacherId(school.getId(), year.getId(), t.getId());
            CapacityResult currentCap = TeacherCapacityAssembler.evaluate(
                    days, slots, prefs,
                    TeacherCapacityAssembler.toPolicyInput(p, schoolDefaultMaxC),
                    breakResets
            );

            Integer newMaxCOverride = req.effectiveRestoreMaxConsecutive() ? null : p.getMaxConsecutivePeriods();
            Integer newExact = req.effectiveClearTargets() ? null : p.getExactWeeklyTarget();
            Integer newPref = req.effectiveClearTargets() ? null : p.getPreferredWeeklyTarget();
            Integer newMinFreeDay = req.effectiveClearMinFree() ? null : p.getMinFreePeriodsPerDay();
            Integer newMinFreeWeek = req.effectiveClearMinFree() ? null : p.getMinFreePeriodsPerWeek();

            boolean changed = !Objects.equals(p.getMaxConsecutivePeriods(), newMaxCOverride)
                    || !Objects.equals(p.getExactWeeklyTarget(), newExact)
                    || !Objects.equals(p.getPreferredWeeklyTarget(), newPref)
                    || !Objects.equals(p.getMinFreePeriodsPerDay(), newMinFreeDay)
                    || !Objects.equals(p.getMinFreePeriodsPerWeek(), newMinFreeWeek);

            int newEffectiveMaxC = newMaxCOverride != null ? newMaxCOverride : schoolDefaultMaxC;
            PolicyInput newInput = new PolicyInput(
                    p.isTeachingEnabled(), p.getMaxDailyPeriods(), p.getMaxWeeklyPeriods(),
                    newExact, newPref, newMinFreeDay, newMinFreeWeek, newEffectiveMaxC
            );
            CapacityResult newCap = TeacherCapacityAssembler.evaluate(days, slots, prefs, newInput, breakResets);

            String status;
            String reason;
            if (!changed) {
                status = "ALREADY_DEFAULT";
                reason = "Already matches selected school defaults.";
                alreadyDefault++;
            } else if (newExact != null && newExact > newCap.effectiveWeeklyUpperBound()) {
                status = "BLOCKED";
                reason = "Exact weekly target (" + newExact + ") exceeds new capacity (" + newCap.effectiveWeeklyUpperBound() + ").";
                blocked++;
            } else if (p.isTeachingEnabled() && assigned > newCap.effectiveWeeklyUpperBound()) {
                status = "BLOCKED";
                reason = "Assigned periods (" + assigned + ") exceed new capacity (" + newCap.effectiveWeeklyUpperBound() + ").";
                blocked++;
            } else {
                status = "WILL_UPDATE";
                reason = "Restores selected override(s) cleanly.";
                willUpdate++;
            }

            BulkRestoreTeacherImpactRow row = new BulkRestoreTeacherImpactRow(
                    t.getId(), t.getTeacherCode(), t.getDisplayName(), t.isPrincipalProfile(),
                    true, p.isTeachingEnabled(),
                    p.getMaxConsecutivePeriods() != null ? p.getMaxConsecutivePeriods() : schoolDefaultMaxC,
                    newEffectiveMaxC,
                    p.getExactWeeklyTarget(), p.getPreferredWeeklyTarget(),
                    p.getMinFreePeriodsPerDay(), p.getMinFreePeriodsPerWeek(),
                    currentCap.effectiveWeeklyUpperBound(), newCap.effectiveWeeklyUpperBound(),
                    assigned, status, reason
            );
            items.add(row);
            targets.add(new BulkRestoreTarget(row, p, newMaxCOverride, newExact, newPref, newMinFreeDay, newMinFreeWeek));
        }

        return new BulkPlan(targets, items, willUpdate, alreadyDefault, blocked, skipped);
    }

    private record BulkRestoreTarget(
            BulkRestoreTeacherImpactRow row,
            TeacherWorkloadPolicyEntity policy,
            Integer newMaxConsecutiveOverride,
            Integer newExactTarget,
            Integer newPreferredTarget,
            Integer newMinFreePerDay,
            Integer newMinFreePerWeek
    ) {
    }

    private record BulkPlan(
            List<BulkRestoreTarget> targets,
            List<BulkRestoreTeacherImpactRow> items,
            int willUpdate,
            int alreadyDefault,
            int blocked,
            int skipped
    ) {
    }

    private static void validateWorkloadBounds(UpsertWorkloadPolicyRequest req) {
        if (!req.teachingEnabled()) {
            boolean nonzero = req.maxDailyPeriods() > 0 || req.maxWeeklyPeriods() > 0
                    || (req.exactWeeklyTarget() != null && req.exactWeeklyTarget() > 0)
                    || (req.preferredWeeklyTarget() != null && req.preferredWeeklyTarget() > 0);
            if (nonzero) {
                throw workloadError("teachingEnabled", "NONZERO_WHEN_DISABLED",
                        "Periods and targets must be 0 when teachingEnabled is false.");
            }
            return;
        }
        if (req.exactWeeklyTarget() != null && req.exactWeeklyTarget() > req.maxWeeklyPeriods()) {
            throw workloadError("exactWeeklyTarget", "EXACT_EXCEEDS_MAX",
                    "exactWeeklyTarget cannot exceed maxWeeklyPeriods.");
        }
        if (req.preferredWeeklyTarget() != null && req.preferredWeeklyTarget() > req.maxWeeklyPeriods()) {
            throw workloadError("preferredWeeklyTarget", "PREFERRED_EXCEEDS_MAX",
                    "preferredWeeklyTarget cannot exceed maxWeeklyPeriods.");
        }
        if (req.exactWeeklyTarget() != null && req.preferredWeeklyTarget() != null
                && !req.exactWeeklyTarget().equals(req.preferredWeeklyTarget())) {
            throw workloadError("preferredWeeklyTarget", "CONTRADICTORY_TARGETS",
                    "When both exactWeeklyTarget and preferredWeeklyTarget are set, they must match.");
        }
    }

    private CapacityResult computeCapacity(
            UUID schoolId,
            UUID yearId,
            UUID teacherId,
            PolicyInput policy,
            boolean breakResetsConsecutive
    ) {
        List<WorkingDayLayoutEntity> days =
                dayLayoutRepository.findBySchoolIdAndAcademicYearIdOrderByDayOfWeekAsc(schoolId, yearId);
        List<TimeSlotEntity> slots =
                timeSlotRepository.findBySchoolIdAndAcademicYearIdOrderByWorkingDayLayoutIdAscSequenceNoAsc(schoolId, yearId);
        List<TeacherSlotPreferenceEntity> prefs =
                preferenceRepository.findBySchoolIdAndAcademicYearIdAndTeacherId(schoolId, yearId, teacherId);
        return TeacherCapacityAssembler.evaluate(days, slots, prefs, policy, breakResetsConsecutive);
    }

    private static WorkloadPolicyResponse toPolicyResponse(
            TeacherWorkloadPolicyEntity p,
            CapacityResult cap,
            long schedulingConfigRevision
    ) {
        return new WorkloadPolicyResponse(
                p.getTeacherId(),
                p.getAcademicYearId(),
                true,
                p.isTeachingEnabled(),
                p.getMaxDailyPeriods(),
                p.getMaxWeeklyPeriods(),
                p.getExactWeeklyTarget(),
                p.getPreferredWeeklyTarget(),
                p.getMinFreePeriodsPerDay(),
                p.getMinFreePeriodsPerWeek(),
                p.getMaxConsecutivePeriods(),
                cap.effectiveWeeklyUpperBound(),
                cap.diagnostics(),
                schedulingConfigRevision,
                p.getVersionLock()
        );
    }

    private static ApiException workloadError(String field, String code, String msg) {
        return new ApiException(
                HttpStatus.UNPROCESSABLE_ENTITY,
                "WORKLOAD_LIMIT_EXCEEDED",
                msg,
                List.of(new ApiException.FieldViolation(field, code, msg))
        );
    }

    private static ApiException notFound() {
        return new ApiException(
                HttpStatus.NOT_FOUND,
                "RESOURCE_NOT_FOUND",
                "The requested resource was not found."
        );
    }

    private record UpsertResult(TeacherWorkloadPolicyEntity entity, CapacityResult capacity, boolean changed) {
    }
}
