package io.github.mohammadm01.ismtimetables.schoolconfig.persistence;

import io.github.mohammadm01.ismtimetables.audit.application.AuditCommand;
import io.github.mohammadm01.ismtimetables.audit.application.AuditService;
import io.github.mohammadm01.ismtimetables.audit.domain.AuditOutcome;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.VersionedResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeachingAssignmentDtos.ApplyAutoAssignRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeachingAssignmentDtos.ApplyAutoAssignResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeachingAssignmentDtos.AssignmentCoverageResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeachingAssignmentDtos.AutoAssignItemRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeachingAssignmentDtos.AutoAssignPreviewResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AutoAssignmentPlanner;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeachingAssignmentDtos.CreateTeachingAssignmentRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeachingAssignmentDtos.EligibleTeacherCandidateDto;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeachingAssignmentDtos.EligibleTeacherCandidateListResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeachingAssignmentDtos.TeacherAssignmentBreakdownItem;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeachingAssignmentDtos.TeacherWorkloadDetailResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeachingAssignmentDtos.TeachingAssignmentPageResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeachingAssignmentDtos.TeachingAssignmentResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeachingAssignmentDtos.UpdateTeachingAssignmentRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.TeachingAssignmentOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AcademicYearStatus;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AssignmentFeasibilityCalculator;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AssignmentFeasibilityCalculator.FeasibilityDiagnostic;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AssignmentFeasibilityCalculator.IntersectionResult;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.EffectiveCurriculumResolver.EffectiveRequirement;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.EffectiveCurriculumResolver.ResolvedClassCurriculum;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.EffectiveCurriculumResolver.SubjectInfo;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeacherCapacityCalculator.PolicyInput;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeachingCoverageResolver;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeachingCoverageResolver.EvaluatedAssignment;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.TeachingCoverageResolver.TeacherWorkloadReconciliation;
import io.github.mohammadm01.ismtimetables.schoolconfig.persistence.TeachingAssignmentBatchLoader.YearContext;
import io.github.mohammadm01.ismtimetables.shared.error.ApiException;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Concurrency-safe Teaching Assignment service enforcing V1.0 single-teacher cardinality
 * per effective class-subject identity, dynamic demand derivation, eligibility, availability
 * intersection, and aggregate teacher workload reconciliation.
 * <p>
 * Global lock hierarchy (prevents both deadlocks and write skew under PostgreSQL READ COMMITTED):
 * {@code schools} → {@code academic_years} → {@code standards} → {@code class_sections} →
 * {@code subjects} → {@code teachers} (sorted ascending by UUID when locking two teachers) →
 * {@code teaching_assignments}.
 */
@Service
class TeachingAssignmentService implements TeachingAssignmentOperations {

    private static final int MAX_PAGE_SIZE = 100;
    private static final String FEASIBILITY_NOTICE =
            "Complete curriculum coverage does not guarantee a conflict-free weekly timetable; "
                    + "global period placement is performed by the scheduling engine.";

    private final SchoolRepository schoolRepository;
    private final AcademicYearRepository yearRepository;
    private final StandardRepository standardRepository;
    private final ClassSectionRepository classSectionRepository;
    private final SubjectRepository subjectRepository;
    private final TeacherRepository teacherRepository;
    private final TeachingAssignmentRepository assignmentRepository;
    private final LockedLessonRepository lockRepository;
    private final TeachingAssignmentBatchLoader batchLoader;
    private final AuditService auditService;
    private final Clock clock;

    TeachingAssignmentService(
            SchoolRepository schoolRepository,
            AcademicYearRepository yearRepository,
            StandardRepository standardRepository,
            ClassSectionRepository classSectionRepository,
            SubjectRepository subjectRepository,
            TeacherRepository teacherRepository,
            TeachingAssignmentRepository assignmentRepository,
            LockedLessonRepository lockRepository,
            TeachingAssignmentBatchLoader batchLoader,
            AuditService auditService,
            Clock clock
    ) {
        this.schoolRepository = schoolRepository;
        this.yearRepository = yearRepository;
        this.standardRepository = standardRepository;
        this.classSectionRepository = classSectionRepository;
        this.subjectRepository = subjectRepository;
        this.teacherRepository = teacherRepository;
        this.assignmentRepository = assignmentRepository;
        this.lockRepository = lockRepository;
        this.batchLoader = batchLoader;
        this.auditService = auditService;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public TeachingAssignmentPageResponse listAssignments(
            AuthorizedSchool auth,
            UUID yearId,
            UUID classSectionId,
            UUID standardId,
            UUID teacherId,
            UUID subjectId,
            int page,
            int size,
            String sort
    ) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(MAX_PAGE_SIZE, Math.max(1, size));

        SchoolEntity school = schoolRepository.findById(auth.schoolId()).orElseThrow(TeachingAssignmentService::notFound);
        yearRepository.findBySchoolIdAndId(auth.schoolId(), yearId).orElseThrow(TeachingAssignmentService::notFound);

        YearContext ctx = batchLoader.load(auth.schoolId(), yearId);
        List<TeachingAssignmentResponse> all = new ArrayList<>();
        for (EvaluatedAssignment ev : ctx.coverage().evaluatedAssignments()) {
            ClassSectionEntity cs = ctx.classById().get(ev.classSectionId());
            if (classSectionId != null && !ev.classSectionId().equals(classSectionId)) {
                continue;
            }
            if (standardId != null && (cs == null || !cs.getStandardId().equals(standardId))) {
                continue;
            }
            if (teacherId != null && !ev.teacherId().equals(teacherId)) {
                continue;
            }
            if (subjectId != null && !ev.subjectId().equals(subjectId)) {
                continue;
            }
            all.add(toResponse(ev, yearId, ctx, school.getSchedulingConfigRevision()));
        }

        all.sort(buildComparator(sort));
        int total = all.size();
        int totalPages = total == 0 ? 0 : (int) Math.ceil((double) total / safeSize);
        int from = Math.min(total, safePage * safeSize);
        int to = Math.min(total, from + safeSize);

        return new TeachingAssignmentPageResponse(all.subList(from, to), safePage, safeSize, total, totalPages);
    }

    @Override
    @Transactional(readOnly = true)
    public VersionedResult<TeachingAssignmentResponse> getAssignment(
            AuthorizedSchool auth,
            UUID yearId,
            UUID assignmentId
    ) {
        SchoolEntity school = schoolRepository.findById(auth.schoolId()).orElseThrow(TeachingAssignmentService::notFound);
        yearRepository.findBySchoolIdAndId(auth.schoolId(), yearId).orElseThrow(TeachingAssignmentService::notFound);
        TeachingAssignmentEntity entity = assignmentRepository
                .findBySchoolIdAndAcademicYearIdAndId(auth.schoolId(), yearId, assignmentId)
                .orElseThrow(TeachingAssignmentService::notFound);

        YearContext ctx = batchLoader.load(auth.schoolId(), yearId);
        EvaluatedAssignment ev = findEvaluated(ctx, entity.getId());
        return new VersionedResult<>(
                toResponse(ev, yearId, ctx, school.getSchedulingConfigRevision()),
                IfMatchValidator.assignmentEtag(entity.getId(), entity.getVersionLock())
        );
    }

    @Override
    @Transactional
    public VersionedResult<TeachingAssignmentResponse> createAssignment(
            AuthorizedSchool auth,
            UUID yearId,
            CreateTeachingAssignmentRequest request
    ) {
        // Global lock hierarchy: schools -> academic_years -> standards -> class_sections -> subjects -> teachers
        SchoolEntity school = schoolRepository.findByIdForUpdate(auth.schoolId())
                .orElseThrow(TeachingAssignmentService::notFound);
        AcademicYearEntity year = yearRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), yearId)
                .orElseThrow(TeachingAssignmentService::notFound);
        ClassSectionEntity classProbe = classSectionRepository.findBySchoolIdAndAcademicYearIdAndId(
                        auth.schoolId(), yearId, request.classSectionId())
                .orElseThrow(TeachingAssignmentService::notFound);
        StandardEntity standard = standardRepository.findBySchoolIdAndAcademicYearIdAndIdForUpdate(
                        auth.schoolId(), yearId, classProbe.getStandardId())
                .orElseThrow(TeachingAssignmentService::notFound);
        ClassSectionEntity section = classSectionRepository.findBySchoolIdAndAcademicYearIdAndIdForUpdate(
                        auth.schoolId(), yearId, request.classSectionId())
                .orElseThrow(TeachingAssignmentService::notFound);
        SubjectEntity subject = subjectRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), request.subjectId())
                .orElseThrow(TeachingAssignmentService::notFound);
        TeacherEntity teacher = teacherRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), request.teacherId())
                .orElseThrow(TeachingAssignmentService::notFound);

        if (year.getStatus() == AcademicYearStatus.ARCHIVED) {
            throw archivedYear();
        }
        if (assignmentRepository.findBySchoolIdAndAcademicYearIdAndClassSectionIdAndSubjectIdAndActiveTrue(
                auth.schoolId(), yearId, section.getId(), subject.getId()).isPresent()) {
            throw new ApiException(HttpStatus.CONFLICT, "DUPLICATE_RESOURCE",
                    "An active teaching assignment already exists for this class section and subject.");
        }

        // Re-load authoritative year state AFTER acquiring locks!
        YearContext ctx = batchLoader.load(auth.schoolId(), yearId);
        EffectiveRequirement req = validateAllocationTarget(
                yearId, standard, section, subject, teacher, ctx, null);

        Instant now = Instant.now(clock);
        TeachingAssignmentEntity saved;
        try {
            saved = assignmentRepository.saveAndFlush(new TeachingAssignmentEntity(
                    auth.schoolId(), yearId, section.getId(), subject.getId(), teacher.getId(), now));
        } catch (DataIntegrityViolationException ex) {
            throw new ApiException(HttpStatus.CONFLICT, "DUPLICATE_RESOURCE",
                    "An active teaching assignment already exists for this class section and subject.");
        }

        school.bumpSchedulingConfigRevision(now);
        schoolRepository.saveAndFlush(school);

        auditService.record(new AuditCommand(
                auth.schoolId(),
                auth.userId(),
                "TEACHING_ASSIGNMENT_CREATED",
                "teaching_assignment",
                saved.getId(),
                AuditOutcome.SUCCESS,
                Map.of(
                        "academicYearId", yearId.toString(),
                        "classSectionId", section.getId().toString(),
                        "subjectId", subject.getId().toString(),
                        "teacherId", teacher.getId().toString(),
                        "derivedWeeklyPeriods", req.weeklyPeriods(),
                        "schedulingConfigRevision", school.getSchedulingConfigRevision()
                )
        ));

        YearContext updatedCtx = batchLoader.load(auth.schoolId(), yearId);
        EvaluatedAssignment ev = findEvaluated(updatedCtx, saved.getId());
        return new VersionedResult<>(
                toResponse(ev, yearId, updatedCtx, school.getSchedulingConfigRevision()),
                IfMatchValidator.assignmentEtag(saved.getId(), saved.getVersionLock())
        );
    }

    @Override
    @Transactional
    public VersionedResult<TeachingAssignmentResponse> reassignAssignment(
            AuthorizedSchool auth,
            UUID yearId,
            UUID assignmentId,
            String ifMatch,
            UpdateTeachingAssignmentRequest request
    ) {
        // Probe assignment to know target entities before locking in strict global order
        SchoolEntity school = schoolRepository.findByIdForUpdate(auth.schoolId())
                .orElseThrow(TeachingAssignmentService::notFound);
        AcademicYearEntity year = yearRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), yearId)
                .orElseThrow(TeachingAssignmentService::notFound);
        TeachingAssignmentEntity probe = assignmentRepository
                .findBySchoolIdAndAcademicYearIdAndId(auth.schoolId(), yearId, assignmentId)
                .orElseThrow(TeachingAssignmentService::notFound);
        ClassSectionEntity classProbe = classSectionRepository.findBySchoolIdAndAcademicYearIdAndId(
                        auth.schoolId(), yearId, probe.getClassSectionId())
                .orElseThrow(TeachingAssignmentService::notFound);

        StandardEntity standard = standardRepository.findBySchoolIdAndAcademicYearIdAndIdForUpdate(
                        auth.schoolId(), yearId, classProbe.getStandardId())
                .orElseThrow(TeachingAssignmentService::notFound);
        ClassSectionEntity section = classSectionRepository.findBySchoolIdAndAcademicYearIdAndIdForUpdate(
                        auth.schoolId(), yearId, probe.getClassSectionId())
                .orElseThrow(TeachingAssignmentService::notFound);
        SubjectEntity subject = subjectRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), probe.getSubjectId())
                .orElseThrow(TeachingAssignmentService::notFound);

        // Lock both old and new teachers in strictly ascending UUID order (deadlock-free!)
        Set<UUID> teacherIdsSorted = new TreeSet<>();
        teacherIdsSorted.add(probe.getTeacherId());
        teacherIdsSorted.add(request.teacherId());
        Map<UUID, TeacherEntity> lockedTeachers = new HashMap<>();
        for (UUID tid : teacherIdsSorted) {
            TeacherEntity locked = teacherRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), tid)
                    .orElseThrow(TeachingAssignmentService::notFound);
            lockedTeachers.put(tid, locked);
        }

        TeachingAssignmentEntity assignment = assignmentRepository
                .findBySchoolIdAndAcademicYearIdAndIdForUpdate(auth.schoolId(), yearId, assignmentId)
                .orElseThrow(TeachingAssignmentService::notFound);

        if (year.getStatus() == AcademicYearStatus.ARCHIVED) {
            throw archivedYear();
        }
        IfMatchValidator.requireMatches(ifMatch,
                IfMatchValidator.assignmentEtag(assignment.getId(), assignment.getVersionLock()));

        if (lockRepository.existsBySchoolIdAndAcademicYearIdAndTeachingAssignmentId(
                auth.schoolId(), yearId, assignment.getId())) {
            throw conflict("Cannot remove a teaching assignment that has locked lessons. Unlock them first.");
        }

        // Idempotent no-op when reassigning to the same teacher!
        UUID oldTeacherId = assignment.getTeacherId();
        UUID newTeacherId = request.teacherId();
        if (oldTeacherId.equals(newTeacherId)) {
            YearContext ctx = batchLoader.load(auth.schoolId(), yearId);
            EvaluatedAssignment ev = findEvaluated(ctx, assignment.getId());
            return new VersionedResult<>(
                    toResponse(ev, yearId, ctx, school.getSchedulingConfigRevision()),
                    IfMatchValidator.assignmentEtag(assignment.getId(), assignment.getVersionLock())
            );
        }

        if (lockRepository.existsBySchoolIdAndAcademicYearIdAndTeachingAssignmentId(
                auth.schoolId(), yearId, assignment.getId())) {
            throw conflict("Cannot reassign a teaching assignment that has locked lessons. Unlock them first.");
        }

        TeacherEntity newTeacher = lockedTeachers.get(newTeacherId);
        YearContext ctx = batchLoader.load(auth.schoolId(), yearId);
        EffectiveRequirement req = validateAllocationTarget(
                yearId, standard, section, subject, newTeacher, ctx, assignment.getId());

        Instant now = Instant.now(clock);
        assignment.reassignTeacher(newTeacherId, now);
        assignment = assignmentRepository.saveAndFlush(assignment);
        school.bumpSchedulingConfigRevision(now);
        schoolRepository.saveAndFlush(school);

        auditService.record(new AuditCommand(
                auth.schoolId(),
                auth.userId(),
                "TEACHING_ASSIGNMENT_REASSIGNED",
                "teaching_assignment",
                assignment.getId(),
                AuditOutcome.SUCCESS,
                Map.of(
                        "academicYearId", yearId.toString(),
                        "classSectionId", section.getId().toString(),
                        "subjectId", subject.getId().toString(),
                        "previousTeacherId", oldTeacherId.toString(),
                        "newTeacherId", newTeacherId.toString(),
                        "derivedWeeklyPeriods", req.weeklyPeriods(),
                        "schedulingConfigRevision", school.getSchedulingConfigRevision()
                )
        ));

        YearContext updatedCtx = batchLoader.load(auth.schoolId(), yearId);
        EvaluatedAssignment ev = findEvaluated(updatedCtx, assignment.getId());
        return new VersionedResult<>(
                toResponse(ev, yearId, updatedCtx, school.getSchedulingConfigRevision()),
                IfMatchValidator.assignmentEtag(assignment.getId(), assignment.getVersionLock())
        );
    }

    @Override
    @Transactional
    public void deleteAssignment(
            AuthorizedSchool auth,
            UUID yearId,
            UUID assignmentId,
            String ifMatch
    ) {
        SchoolEntity school = schoolRepository.findByIdForUpdate(auth.schoolId())
                .orElseThrow(TeachingAssignmentService::notFound);
        AcademicYearEntity year = yearRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), yearId)
                .orElseThrow(TeachingAssignmentService::notFound);
        TeachingAssignmentEntity assignment = assignmentRepository
                .findBySchoolIdAndAcademicYearIdAndIdForUpdate(auth.schoolId(), yearId, assignmentId)
                .orElseThrow(TeachingAssignmentService::notFound);

        if (year.getStatus() == AcademicYearStatus.ARCHIVED) {
            throw archivedYear();
        }
        IfMatchValidator.requireMatches(ifMatch,
                IfMatchValidator.assignmentEtag(assignment.getId(), assignment.getVersionLock()));

        if (lockRepository.existsBySchoolIdAndAcademicYearIdAndTeachingAssignmentId(
                auth.schoolId(), yearId, assignment.getId())) {
            throw conflict("Cannot remove a teaching assignment that has locked lessons. Unlock them first.");
        }

        Instant now = Instant.now(clock);
        UUID deletedId = assignment.getId();
        UUID classId = assignment.getClassSectionId();
        UUID subjectId = assignment.getSubjectId();
        UUID teacherId = assignment.getTeacherId();

        assignmentRepository.delete(assignment);
        assignmentRepository.flush();
        school.bumpSchedulingConfigRevision(now);
        schoolRepository.saveAndFlush(school);

        auditService.record(new AuditCommand(
                auth.schoolId(),
                auth.userId(),
                "TEACHING_ASSIGNMENT_REMOVED",
                "teaching_assignment",
                deletedId,
                AuditOutcome.SUCCESS,
                Map.of(
                        "academicYearId", yearId.toString(),
                        "classSectionId", classId.toString(),
                        "subjectId", subjectId.toString(),
                        "teacherId", teacherId.toString(),
                        "schedulingConfigRevision", school.getSchedulingConfigRevision()
                )
        ));
    }

    @Override
    @Transactional(readOnly = true)
    public AssignmentCoverageResponse getCoverage(AuthorizedSchool auth, UUID yearId) {
        SchoolEntity school = schoolRepository.findById(auth.schoolId()).orElseThrow(TeachingAssignmentService::notFound);
        yearRepository.findBySchoolIdAndId(auth.schoolId(), yearId).orElseThrow(TeachingAssignmentService::notFound);

        YearContext ctx = batchLoader.load(auth.schoolId(), yearId);
        var cov = ctx.coverage();
        List<TeachingAssignmentResponse> invalids = cov.evaluatedAssignments().stream()
                .filter(ev -> !ev.valid())
                .map(ev -> toResponse(ev, yearId, ctx, school.getSchedulingConfigRevision()))
                .toList();

        boolean complete = cov.totalUnassignedPeriods() == 0
                && cov.invalidAssignmentCount() == 0
                && cov.overloadedTeacherCount() == 0
                && cov.teachersBelowExactTargetCount() == 0;

        return new AssignmentCoverageResponse(
                yearId,
                school.getSchedulingConfigRevision(),
                cov.totalRequiredPeriods(),
                cov.totalValidAssignedPeriods(),
                cov.totalUnassignedPeriods(),
                cov.totalInvalidAssignmentPeriods(),
                cov.invalidAssignmentCount(),
                cov.fullyCoveredClasses(),
                cov.partiallyCoveredClasses(),
                cov.unassignedClasses(),
                cov.overloadedTeacherCount(),
                cov.teachersBelowExactTargetCount(),
                complete,
                FEASIBILITY_NOTICE,
                cov.classSummaries(),
                cov.unassignedRequirements(),
                cov.teacherReconciliations(),
                invalids
        );
    }

    @Override
    @Transactional(readOnly = true)
    public EligibleTeacherCandidateListResponse getCandidates(
            AuthorizedSchool auth,
            UUID yearId,
            UUID classSectionId,
            UUID subjectId
    ) {
        schoolRepository.findById(auth.schoolId()).orElseThrow(TeachingAssignmentService::notFound);
        yearRepository.findBySchoolIdAndId(auth.schoolId(), yearId).orElseThrow(TeachingAssignmentService::notFound);

        YearContext ctx = batchLoader.load(auth.schoolId(), yearId);
        ClassSectionEntity section = ctx.classById().get(classSectionId);
        SubjectInfo subject = ctx.subjectById().get(subjectId);
        if (section == null || subject == null) {
            throw notFound();
        }
        EffectiveRequirement req = findEffectiveRequirement(ctx, classSectionId, subjectId);
        if (req == null) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_FAILED",
                    "No active effective curriculum requirement exists for this class section and subject.");
        }

        Map<UUID, List<TeachingCoverageResolver.EligibilityInput>> eligByTeacher = new HashMap<>();
        for (var e : ctx.eligInputs()) {
            eligByTeacher.computeIfAbsent(e.teacherId(), k -> new ArrayList<>()).add(e);
        }

        List<EligibleTeacherCandidateDto> candidates = new ArrayList<>();
        for (TeacherWorkloadReconciliation tr : ctx.coverage().teacherReconciliations()) {
            List<String> blocking = new ArrayList<>();
            List<String> warnings = new ArrayList<>();
            boolean eligible = TeachingCoverageResolver.isEligible(
                    eligByTeacher.getOrDefault(tr.teacherId(), List.of()), yearId, section.getStandardId(), subjectId);

            if (!tr.active()) {
                blocking.add("INACTIVE_TEACHER");
            }
            if (!tr.policyConfigured()) {
                blocking.add("WORKLOAD_POLICY_MISSING");
            } else if (!tr.teachingEnabled()) {
                blocking.add(tr.principalProfile() ? "PRINCIPAL_TEACHING_DISABLED" : "TEACHING_DISABLED");
            }
            if (!eligible) {
                blocking.add("TEACHER_INELIGIBLE");
            }

            int projected = tr.assignedWeeklyPeriods() + req.weeklyPeriods();
            int projectedRem = Math.max(0, tr.effectiveWeeklyUpperBound() - projected);

            int commonSlots = 0;
            int commonDoubles = 0;
            int maxAssignableCommon = 0;
            if (tr.policyConfigured() && tr.teachingEnabled() && req.weeklyPeriods() > 0) {
                PolicyInput pi = ctx.policyInputByTeacher().get(tr.teacherId());
                IntersectionResult inter = ctx.intersectionProvider().get(tr.teacherId(), classSectionId);
                commonSlots = inter.commonAvailableSlots();
                commonDoubles = inter.commonMaxDisjointDoubleBlocks();
                maxAssignableCommon = inter.maxAssignableInCommonSlots();
                for (FeasibilityDiagnostic d : AssignmentFeasibilityCalculator.checkRequirement(
                        inter, req.weeklyPeriods(), req.doubleBlocks(), pi.maxConsecutivePeriods())) {
                    if (d.blocking()) {
                        blocking.add(d.code());
                    }
                }
                if (projected > tr.effectiveWeeklyUpperBound()) {
                    blocking.add("EXCEEDS_EFFECTIVE_CAPACITY");
                }
                if (tr.exactWeeklyTarget() != null && projected > tr.exactWeeklyTarget()) {
                    blocking.add("EXCEEDS_EXACT_TARGET");
                }
                if (tr.preferredWeeklyTarget() != null && projected > tr.preferredWeeklyTarget()) {
                    warnings.add("ABOVE_PREFERRED_TARGET");
                }
            }
            if (req.weeklyPeriods() == 0) {
                blocking.add("ZERO_DEMAND_REQUIREMENT");
            }

            boolean assignable = blocking.isEmpty();
            candidates.add(new EligibleTeacherCandidateDto(
                    tr.teacherId(), tr.displayName(), tr.teacherCode(),
                    tr.principalProfile(), tr.active(), tr.policyConfigured(), tr.teachingEnabled(),
                    eligible, tr.effectiveWeeklyUpperBound(), tr.assignedWeeklyPeriods(),
                    tr.remainingAssignableCapacity(), projected, projectedRem,
                    tr.exactWeeklyTarget(), tr.preferredWeeklyTarget(),
                    commonSlots, commonDoubles, maxAssignableCommon,
                    assignable, blocking, warnings
            ));
        }

        // Sort assignable eligible candidates first, then by most remaining capacity, then name
        candidates.sort(Comparator
                .comparing((EligibleTeacherCandidateDto c) -> !c.assignable())
                .thenComparing(c -> !c.eligible())
                .thenComparing(Comparator.comparingInt(EligibleTeacherCandidateDto::remainingCapacity).reversed())
                .thenComparing(EligibleTeacherCandidateDto::displayName, String.CASE_INSENSITIVE_ORDER));

        return new EligibleTeacherCandidateListResponse(
                yearId, classSectionId, ctx.classDisplayName(classSectionId),
                section.getStandardId(), subjectId, subject.code(), subject.name(),
                req.weeklyPeriods(), req.doubleBlocks(), true, candidates
        );
    }

    @Override
    @Transactional(readOnly = true)
    public TeacherWorkloadDetailResponse getTeacherWorkloadDetail(
            AuthorizedSchool auth,
            UUID yearId,
            UUID teacherId
    ) {
        schoolRepository.findById(auth.schoolId()).orElseThrow(TeachingAssignmentService::notFound);
        yearRepository.findBySchoolIdAndId(auth.schoolId(), yearId).orElseThrow(TeachingAssignmentService::notFound);
        teacherRepository.findBySchoolIdAndId(auth.schoolId(), teacherId).orElseThrow(TeachingAssignmentService::notFound);

        YearContext ctx = batchLoader.load(auth.schoolId(), yearId);
        TeacherWorkloadReconciliation tr = ctx.coverage().teacherReconciliations().stream()
                .filter(t -> t.teacherId().equals(teacherId))
                .findFirst()
                .orElseThrow(TeachingAssignmentService::notFound);

        List<TeacherAssignmentBreakdownItem> items = ctx.coverage().evaluatedAssignments().stream()
                .filter(ev -> ev.teacherId().equals(teacherId))
                .map(ev -> {
                    ClassSectionEntity cs = ctx.classById().get(ev.classSectionId());
                    SubjectInfo subj = ctx.subjectById().get(ev.subjectId());
                    return new TeacherAssignmentBreakdownItem(
                            ev.assignmentId(),
                            ev.classSectionId(),
                            ctx.classDisplayName(ev.classSectionId()),
                            cs != null ? cs.getStandardId() : null,
                            ev.subjectId(),
                            subj != null ? subj.code() : "",
                            subj != null ? subj.name() : "",
                            ev.weeklyPeriods(),
                            ev.doubleBlocks(),
                            ev.valid(),
                            ev.issues()
                    );
                })
                .sorted(Comparator.comparing(TeacherAssignmentBreakdownItem::classDisplayName, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(TeacherAssignmentBreakdownItem::subjectName, String.CASE_INSENSITIVE_ORDER))
                .toList();

        return new TeacherWorkloadDetailResponse(
                tr.teacherId(), tr.displayName(), tr.teacherCode(), tr.principalProfile(), tr.active(),
                yearId, tr.policyConfigured(), tr.teachingEnabled(),
                tr.maxWeeklyPeriods(), tr.maxDailyPeriods(),
                tr.exactWeeklyTarget(), tr.preferredWeeklyTarget(),
                tr.effectiveWeeklyUpperBound(), tr.assignedWeeklyPeriods(),
                tr.remainingAssignableCapacity(), tr.excessAssignedDemand(), tr.remainingToExactTarget(),
                tr.assignedClassCount(), tr.assignedSubjectCount(), tr.assignedDoubleBlocks(),
                tr.overloaded(), tr.exactTargetUnmet(), tr.diagnostics(), items
        );
    }

    @Override
    @Transactional(readOnly = true)
    public AutoAssignPreviewResponse previewAutoAssign(AuthorizedSchool auth, UUID yearId) {
        SchoolEntity school = schoolRepository.findById(auth.schoolId()).orElseThrow(TeachingAssignmentService::notFound);
        yearRepository.findBySchoolIdAndId(auth.schoolId(), yearId).orElseThrow(TeachingAssignmentService::notFound);

        YearContext ctx = batchLoader.load(auth.schoolId(), yearId);
        Map<UUID, List<TeachingCoverageResolver.EligibilityInput>> eligByTeacher = new HashMap<>();
        for (var e : ctx.eligInputs()) {
            eligByTeacher.computeIfAbsent(e.teacherId(), k -> new ArrayList<>()).add(e);
        }

        List<AutoAssignmentPlanner.TeacherCapacity> teacherCaps = new ArrayList<>();
        for (TeacherWorkloadReconciliation tr : ctx.coverage().teacherReconciliations()) {
            if (!tr.active() || !tr.policyConfigured() || !tr.teachingEnabled()) continue;
            int bound = tr.effectiveWeeklyUpperBound();
            if (tr.exactWeeklyTarget() != null) bound = Math.min(bound, tr.exactWeeklyTarget());
            teacherCaps.add(new AutoAssignmentPlanner.TeacherCapacity(
                    tr.teacherId(), tr.teacherCode(), tr.displayName(), tr.principalProfile(),
                    tr.assignedWeeklyPeriods(), bound
            ));
        }

        List<AutoAssignmentPlanner.RequirementDemand> demands = new ArrayList<>();
        Map<Integer, List<UUID>> candsByIdx = new HashMap<>();
        for (var ur : ctx.coverage().unassignedRequirements()) {
            ClassSectionEntity section = ctx.classById().get(ur.classSectionId());
            SubjectInfo subject = ctx.subjectById().get(ur.subjectId());
            if (section == null || subject == null || !section.isActive() || !subject.active()) continue;
            if (ur.requiredPeriods() <= 0) continue;

            int idx = demands.size();
            demands.add(new AutoAssignmentPlanner.RequirementDemand(
                    ur.classSectionId(), ctx.classDisplayName(ur.classSectionId()),
                    section.getStandardId(), ur.subjectId(), subject.code(), subject.name(),
                    ur.requiredPeriods(), ur.doubleBlocks()
            ));

            List<UUID> feasible = new ArrayList<>();
            for (AutoAssignmentPlanner.TeacherCapacity tc : teacherCaps) {
                boolean eligible = TeachingCoverageResolver.isEligible(
                        eligByTeacher.getOrDefault(tc.teacherId(), List.of()),
                        yearId, section.getStandardId(), ur.subjectId());
                if (!eligible) continue;
                PolicyInput pi = ctx.policyInputByTeacher().get(tc.teacherId());
                if (pi == null) continue;
                IntersectionResult inter = ctx.intersectionProvider().get(tc.teacherId(), ur.classSectionId());
                boolean hasBlocking = AssignmentFeasibilityCalculator.checkRequirement(
                                inter, ur.requiredPeriods(), ur.doubleBlocks(), pi.maxConsecutivePeriods())
                        .stream().anyMatch(FeasibilityDiagnostic::blocking);
                if (!hasBlocking) {
                    feasible.add(tc.teacherId());
                }
            }
            candsByIdx.put(idx, feasible);
        }

        AutoAssignmentPlanner.PlanResult plan = AutoAssignmentPlanner.plan(demands, teacherCaps, candsByIdx);
        return new AutoAssignPreviewResponse(
                yearId,
                school.getSchedulingConfigRevision(),
                plan.assignedCount(),
                plan.assignedPeriods(),
                plan.unresolvedCount(),
                plan.unresolvedPeriods(),
                plan.proposals(),
                plan.unresolved(),
                plan.teacherLoads()
        );
    }

    @Override
    @Transactional
    public ApplyAutoAssignResponse applyAutoAssign(
            AuthorizedSchool auth,
            UUID yearId,
            ApplyAutoAssignRequest request
    ) {
        if (request.assignments().isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "EMPTY_ASSIGNMENTS",
                    "No proposed assignments were provided to apply.");
        }
        // Global lock hierarchy: schools -> academic_years
        SchoolEntity school = schoolRepository.findByIdForUpdate(auth.schoolId())
                .orElseThrow(TeachingAssignmentService::notFound);
        AcademicYearEntity year = yearRepository.findBySchoolIdAndIdForUpdate(auth.schoolId(), yearId)
                .orElseThrow(TeachingAssignmentService::notFound);
        if (year.getStatus() == AcademicYearStatus.ARCHIVED) {
            throw conflict("Cannot modify teaching assignments in an archived academic year.");
        }
        if (school.getSchedulingConfigRevision() != request.expectedConfigRevision()) {
            throw new ApiException(HttpStatus.CONFLICT, "STALE_CONFIGURATION",
                    "School configuration changed since the auto-assign preview was generated "
                            + "(expected r" + request.expectedConfigRevision()
                            + ", current r" + school.getSchedulingConfigRevision()
                            + "). Please regenerate the preview.");
        }

        YearContext ctx = batchLoader.load(auth.schoolId(), yearId);
        Map<UUID, List<TeachingCoverageResolver.EligibilityInput>> eligByTeacher = new HashMap<>();
        for (var e : ctx.eligInputs()) {
            eligByTeacher.computeIfAbsent(e.teacherId(), k -> new ArrayList<>()).add(e);
        }
        Map<UUID, Integer> remByTeacher = new HashMap<>();
        Map<UUID, TeacherWorkloadReconciliation> trById = new HashMap<>();
        for (TeacherWorkloadReconciliation tr : ctx.coverage().teacherReconciliations()) {
            int bound = tr.effectiveWeeklyUpperBound();
            if (tr.exactWeeklyTarget() != null) bound = Math.min(bound, tr.exactWeeklyTarget());
            remByTeacher.put(tr.teacherId(), Math.max(0, bound - tr.assignedWeeklyPeriods()));
            trById.put(tr.teacherId(), tr);
        }

        Instant now = Instant.now(clock);
        java.util.Set<String> seenPairs = new java.util.HashSet<>();
        int appliedCount = 0;
        int appliedPeriods = 0;

        for (AutoAssignItemRequest item : request.assignments()) {
            String pairKey = item.classSectionId() + ":" + item.subjectId();
            if (!seenPairs.add(pairKey)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "DUPLICATE_PAIR",
                        "Duplicate class-subject pair found in auto-assign request.");
            }
            ClassSectionEntity section = ctx.classById().get(item.classSectionId());
            SubjectInfo subject = ctx.subjectById().get(item.subjectId());
            TeacherWorkloadReconciliation tr = trById.get(item.teacherId());
            if (section == null || subject == null || tr == null) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_FAILED",
                        "One or more referenced classes, subjects, or teachers no longer exist in this school.");
            }
            if (assignmentRepository.findBySchoolIdAndAcademicYearIdAndClassSectionIdAndSubjectIdAndActiveTrue(
                    auth.schoolId(), yearId, item.classSectionId(), item.subjectId()).isPresent()) {
                throw new ApiException(HttpStatus.CONFLICT, "DUPLICATE_RESOURCE",
                        "A teacher is already assigned to " + ctx.classDisplayName(item.classSectionId())
                                + " " + subject.name() + ". Existing assignments are never overwritten.");
            }
            EffectiveRequirement req = findEffectiveRequirement(ctx, item.classSectionId(), item.subjectId());
            if (req == null || req.weeklyPeriods() <= 0) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_FAILED",
                        "No active curriculum requirement found for " + ctx.classDisplayName(item.classSectionId())
                                + " " + subject.name() + ".");
            }
            if (!tr.active() || !tr.policyConfigured() || !tr.teachingEnabled()) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_FAILED",
                        "Teacher " + tr.displayName() + " is not eligible for active teaching.");
            }
            boolean eligible = TeachingCoverageResolver.isEligible(
                    eligByTeacher.getOrDefault(item.teacherId(), List.of()),
                    yearId, section.getStandardId(), item.subjectId());
            if (!eligible) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_FAILED",
                        "Teacher " + tr.displayName() + " is not eligible to teach " + subject.name() + ".");
            }
            int remaining = remByTeacher.getOrDefault(item.teacherId(), 0);
            if (remaining < req.weeklyPeriods()) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "WORKLOAD_EXCEEDED",
                        "Teacher " + tr.displayName() + " does not have enough remaining weekly capacity for "
                                + ctx.classDisplayName(item.classSectionId()) + " " + subject.name() + ".");
            }
            PolicyInput pi = ctx.policyInputByTeacher().get(item.teacherId());
            IntersectionResult inter = ctx.intersectionProvider().get(item.teacherId(), item.classSectionId());
            boolean hasBlocking = AssignmentFeasibilityCalculator.checkRequirement(
                            inter, req.weeklyPeriods(), req.doubleBlocks(), pi.maxConsecutivePeriods())
                    .stream().anyMatch(FeasibilityDiagnostic::blocking);
            if (hasBlocking) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "AVAILABILITY_CONFLICT",
                        "Teacher " + tr.displayName() + " has insufficient common availability with "
                                + ctx.classDisplayName(item.classSectionId()) + ".");
            }

            assignmentRepository.save(new TeachingAssignmentEntity(
                    auth.schoolId(), yearId, item.classSectionId(), item.subjectId(), item.teacherId(), now));
            remByTeacher.put(item.teacherId(), remaining - req.weeklyPeriods());
            appliedCount++;
            appliedPeriods += req.weeklyPeriods();
        }

        assignmentRepository.flush();
        school.bumpSchedulingConfigRevision(now);
        schoolRepository.saveAndFlush(school);

        auditService.record(new AuditCommand(
                auth.schoolId(),
                auth.userId(),
                "TEACHING_ASSIGNMENTS_AUTO_APPLIED",
                "academic_year",
                yearId,
                AuditOutcome.SUCCESS,
                Map.of(
                        "appliedCount", appliedCount,
                        "appliedPeriods", appliedPeriods,
                        "schedulingConfigRevision", school.getSchedulingConfigRevision()
                )
        ));

        return new ApplyAutoAssignResponse(yearId, appliedCount, appliedPeriods, school.getSchedulingConfigRevision());
    }

    private EffectiveRequirement validateAllocationTarget(
            UUID yearId,
            StandardEntity standard,
            ClassSectionEntity section,
            SubjectEntity subject,
            TeacherEntity teacher,
            YearContext ctx,
            UUID excludingAssignmentId
    ) {
        if (!standard.isActive()) {
            throw conflict("Cannot assign a teacher to a class section in an inactive standard.");
        }
        if (!section.isActive()) {
            throw conflict("Cannot assign a teacher to an inactive class section.");
        }
        if (!subject.isActive()) {
            throw conflict("Cannot assign a teacher to an inactive subject.");
        }
        if (!teacher.isActive()) {
            throw conflict("Cannot assign an inactive teacher.");
        }

        EffectiveRequirement req = findEffectiveRequirement(ctx, section.getId(), subject.getId());
        if (req == null) {
            throw validation("subjectId", "MISSING_CURRICULUM_REQUIREMENT",
                    "No active effective curriculum requirement exists for this class section and subject.");
        }
        if (req.weeklyPeriods() <= 0) {
            throw validation("subjectId", "ZERO_DEMAND_REQUIREMENT",
                    "Cannot create a teaching assignment for an opted-out (0-period) subject requirement.");
        }

        TeacherWorkloadReconciliation tr = ctx.coverage().teacherReconciliations().stream()
                .filter(t -> t.teacherId().equals(teacher.getId()))
                .findFirst()
                .orElseThrow(TeachingAssignmentService::notFound);

        if (!tr.policyConfigured()) {
            throw validation("teacherId", "WORKLOAD_POLICY_MISSING",
                    "Teacher does not have a workload policy configured for this academic year.");
        }
        if (!tr.teachingEnabled()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "WORKLOAD_LIMIT_EXCEEDED",
                    tr.principalProfile()
                            ? "Principal teaching is disabled for this academic year."
                            : "Teaching is disabled for this teacher in this academic year.",
                    List.of(new ApiException.FieldViolation("teacherId",
                            tr.principalProfile() ? "PRINCIPAL_TEACHING_DISABLED" : "TEACHING_DISABLED",
                            "Teaching is disabled for this profile.")));
        }

        List<TeachingCoverageResolver.EligibilityInput> teacherEligs = ctx.eligInputs().stream()
                .filter(e -> e.teacherId().equals(teacher.getId()))
                .toList();
        if (!TeachingCoverageResolver.isEligible(teacherEligs, yearId, standard.getId(), subject.getId())) {
            throw validation("teacherId", "TEACHER_INELIGIBLE",
                    "Teacher is not eligible to teach this subject in the target standard.");
        }

        // Availability intersection feasibility checks (necessary conditions!)
        PolicyInput pi = ctx.policyInputByTeacher().get(teacher.getId());
        IntersectionResult inter = ctx.intersectionProvider().get(teacher.getId(), section.getId());
        List<FeasibilityDiagnostic> feasDiags = AssignmentFeasibilityCalculator.checkRequirement(
                inter, req.weeklyPeriods(), req.doubleBlocks(), pi.maxConsecutivePeriods());
        for (FeasibilityDiagnostic d : feasDiags) {
            if (d.blocking()) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "ASSIGNMENT_CAPACITY_EXCEEDED",
                        d.message(),
                        List.of(new ApiException.FieldViolation("teacherId", d.code(), d.message())));
            }
        }

        // Authoritative aggregate workload check (excluding old assignment only on reassignment of same teacher)
        int currentAssigned = tr.assignedWeeklyPeriods();
        if (excludingAssignmentId != null) {
            for (EvaluatedAssignment ev : ctx.coverage().evaluatedAssignments()) {
                if (ev.assignmentId().equals(excludingAssignmentId) && ev.teacherId().equals(teacher.getId())) {
                    currentAssigned -= ev.weeklyPeriods();
                }
            }
        }
        int projected = currentAssigned + req.weeklyPeriods();
        if (projected > tr.effectiveWeeklyUpperBound()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "ASSIGNMENT_CAPACITY_EXCEEDED",
                    "Assigning " + req.weeklyPeriods() + " period(s) would raise teacher '"
                            + teacher.getDisplayName() + "' to " + projected
                            + " periods, exceeding effective weekly capacity (" + tr.effectiveWeeklyUpperBound() + ").",
                    List.of(new ApiException.FieldViolation("teacherId", "EXCEEDS_EFFECTIVE_CAPACITY",
                            "Current: " + currentAssigned + ", adding: " + req.weeklyPeriods()
                                    + ", effective max: " + tr.effectiveWeeklyUpperBound() + ".")));
        }
        if (tr.exactWeeklyTarget() != null && projected > tr.exactWeeklyTarget()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "ASSIGNMENT_CAPACITY_EXCEEDED",
                    "Assigning " + req.weeklyPeriods() + " period(s) would raise teacher '"
                            + teacher.getDisplayName() + "' to " + projected
                            + " periods, exceeding exact hard weekly target (" + tr.exactWeeklyTarget() + ").",
                    List.of(new ApiException.FieldViolation("teacherId", "EXCEEDS_EXACT_TARGET",
                            "Current: " + currentAssigned + ", adding: " + req.weeklyPeriods()
                                    + ", exact target: " + tr.exactWeeklyTarget() + ".")));
        }
        return req;
    }

    private static EffectiveRequirement findEffectiveRequirement(YearContext ctx, UUID classSectionId, UUID subjectId) {
        ResolvedClassCurriculum curr = ctx.curriculumByClass().get(classSectionId);
        if (curr == null) {
            return null;
        }
        for (EffectiveRequirement er : curr.requirements()) {
            if (er.subjectId().equals(subjectId)) {
                return er;
            }
        }
        return null;
    }

    private static EvaluatedAssignment findEvaluated(YearContext ctx, UUID assignmentId) {
        return ctx.coverage().evaluatedAssignments().stream()
                .filter(e -> e.assignmentId().equals(assignmentId))
                .findFirst()
                .orElseThrow(TeachingAssignmentService::notFound);
    }

    private static TeachingAssignmentResponse toResponse(
            EvaluatedAssignment ev,
            UUID yearId,
            YearContext ctx,
            long schoolConfigRevision
    ) {
        ClassSectionEntity cs = ctx.classById().get(ev.classSectionId());
        StandardEntity std = cs != null ? ctx.stdById().get(cs.getStandardId()) : null;
        SubjectInfo subj = ctx.subjectById().get(ev.subjectId());
        TeacherEntity teacher = ctx.teacherById().get(ev.teacherId());
        return new TeachingAssignmentResponse(
                ev.assignmentId(),
                yearId,
                ev.classSectionId(),
                ctx.classDisplayName(ev.classSectionId()),
                cs != null ? cs.getStandardId() : null,
                std != null ? std.getName() : "",
                ev.subjectId(),
                subj != null ? subj.code() : "",
                subj != null ? subj.name() : "",
                ev.teacherId(),
                teacher != null ? teacher.getDisplayName() : "",
                teacher != null ? teacher.getTeacherCode() : null,
                ev.weeklyPeriods(),
                ev.doubleBlocks(),
                ev.commonAvailableSlots(),
                ev.commonMaxDisjointDoubleBlocks(),
                ev.valid(),
                ev.issues(),
                true,
                schoolConfigRevision,
                ev.versionLock()
        );
    }

    private static Comparator<TeachingAssignmentResponse> buildComparator(String sort) {
        String key = sort == null || sort.isBlank() ? "classDisplayName,asc" : sort.trim();
        boolean desc = key.endsWith(",desc");
        String field = key.contains(",") ? key.substring(0, key.indexOf(',')) : key;
        Comparator<TeachingAssignmentResponse> cmp = switch (field) {
            case "teacherDisplayName" -> Comparator.comparing(TeachingAssignmentResponse::teacherDisplayName,
                    String.CASE_INSENSITIVE_ORDER);
            case "subjectName" -> Comparator.comparing(TeachingAssignmentResponse::subjectName,
                    String.CASE_INSENSITIVE_ORDER);
            case "derivedWeeklyPeriods" -> Comparator.comparingInt(TeachingAssignmentResponse::derivedWeeklyPeriods);
            default -> Comparator.comparing(TeachingAssignmentResponse::classDisplayName, String.CASE_INSENSITIVE_ORDER)
                    .thenComparing(TeachingAssignmentResponse::subjectName, String.CASE_INSENSITIVE_ORDER);
        };
        if (desc) {
            cmp = cmp.reversed();
        }
        return cmp.thenComparing(TeachingAssignmentResponse::id);
    }

    private static ApiException archivedYear() {
        return new ApiException(HttpStatus.CONFLICT, "ARCHIVED_ACADEMIC_YEAR",
                "Cannot modify teaching assignments for an archived academic year.");
    }

    private static ApiException conflict(String msg) {
        return new ApiException(HttpStatus.CONFLICT, "DEPENDENT_RESOURCE_CONFLICT", msg);
    }

    private static ApiException validation(String field, String code, String msg) {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_FAILED", msg,
                List.of(new ApiException.FieldViolation(field, code, msg)));
    }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "The requested resource was not found.");
    }
}
