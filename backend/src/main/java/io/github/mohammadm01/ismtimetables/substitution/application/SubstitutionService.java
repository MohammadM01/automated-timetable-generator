package io.github.mohammadm01.ismtimetables.substitution.application;

import io.github.mohammadm01.ismtimetables.audit.application.AuditCommand;
import io.github.mohammadm01.ismtimetables.audit.application.AuditService;
import io.github.mohammadm01.ismtimetables.audit.domain.AuditOutcome;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduledLesson;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.ClassSectionSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TeacherSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TimeSlotSpec;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.CurriculumDtos.SubjectResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.CalendarResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.CalendarTimeSlotDto;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.SchoolProfileResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.WorkingDayLayoutDto;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.TeacherDtos.TeacherResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.AcademicCalendarOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.BulkSchoolConfigImportOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.CurriculumOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.SchoolConfigOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.application.TeacherOperations;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.PreferenceType;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingDisplayMetadata;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingInputSnapshot;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingInputSnapshot.ClassSnapshot;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingInputSnapshot.SlotSnapshot;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingInputSnapshot.TeacherSnapshot;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SlotType;
import io.github.mohammadm01.ismtimetables.shared.error.ApiException;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.AbsenceCategory;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.AbsenceScope;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.AbsenceStatus;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.AffectedLessonGroup;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.AssignmentSource;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.AssignmentStatus;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.CandidateScore;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.CandidateTeacherState;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.DailyHistoryRow;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.EligibilityMode;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.MonthlyWorkloadRow;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.PlanStatus;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.SolvedGroupAssignment;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.SubstitutionAssignmentView;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.SubstitutionDashboardSummary;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.SubstitutionPlanView;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.SubstitutionPolicy;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.SubstitutionSolveResult;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionModels.TeacherAbsenceRecord;
import io.github.mohammadm01.ismtimetables.substitution.domain.SubstitutionPolicyEvaluator;
import io.github.mohammadm01.ismtimetables.substitution.infrastructure.SubstitutionReportExporter;
import io.github.mohammadm01.ismtimetables.substitution.infrastructure.SubstitutionStore;
import io.github.mohammadm01.ismtimetables.substitution.infrastructure.SubstitutionStore.RawAbsence;
import io.github.mohammadm01.ismtimetables.substitution.infrastructure.SubstitutionStore.RawAssignment;
import io.github.mohammadm01.ismtimetables.substitution.infrastructure.SubstitutionStore.RawPlan;
import io.github.mohammadm01.ismtimetables.substitution.infrastructure.ortools.CpSatSubstitutionSolver;
import io.github.mohammadm01.ismtimetables.timetable.application.TimetableReportReadPort;
import io.github.mohammadm01.ismtimetables.timetable.application.TimetableReportReadPort.ReportSourceData;
import io.github.mohammadm01.ismtimetables.timetable.application.TimetableReportReadPort.ReportSourceSummary;
import java.io.IOException;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * Orchestrates Phase F12 Automatic Teacher Substitution Management.
 * Uses published timetable snapshots strictly as an immutable baseline overlay;
 * runs OR-Tools CP-SAT outside DB transactions; revalidates at confirm time.
 */
@Service
public class SubstitutionService {

    private final SubstitutionStore store;
    private final CpSatSubstitutionSolver solver;
    private final SubstitutionReportExporter exporter;
    private final TimetableReportReadPort timetableReadPort;
    private final SchoolConfigOperations schoolConfigOps;
    private final AcademicCalendarOperations calendarOps;
    private final TeacherOperations.Directory teacherOps;
    private final CurriculumOperations.Subjects subjectOps;
    private final AuditService auditService;
    private final TransactionTemplate transactionTemplate;
    private final ObjectMapper mapper;
    private final Clock clock;

    public SubstitutionService(
            SubstitutionStore store,
            CpSatSubstitutionSolver solver,
            SubstitutionReportExporter exporter,
            TimetableReportReadPort timetableReadPort,
            SchoolConfigOperations schoolConfigOps,
            AcademicCalendarOperations calendarOps,
            TeacherOperations.Directory teacherOps,
            CurriculumOperations.Subjects subjectOps,
            AuditService auditService,
            TransactionTemplate transactionTemplate,
            ObjectMapper mapper,
            Clock clock
    ) {
        this.store = store;
        this.solver = solver;
        this.exporter = exporter;
        this.timetableReadPort = timetableReadPort;
        this.schoolConfigOps = schoolConfigOps;
        this.calendarOps = calendarOps;
        this.teacherOps = teacherOps;
        this.subjectOps = subjectOps;
        this.auditService = auditService;
        this.transactionTemplate = transactionTemplate;
        this.mapper = mapper;
        this.clock = clock;
    }

    public SubstitutionPolicy getPolicy(AuthorizedSchool auth, UUID yearId) {
        calendarOps.getAcademicYear(auth, yearId);
        return store.loadPolicy(auth.schoolId(), yearId);
    }

    @Transactional
    public SubstitutionPolicy updatePolicy(AuthorizedSchool auth, UUID yearId, SubstitutionPolicy req) {
        calendarOps.getAcademicYear(auth, yearId);
        if (req.maxSubstitutionsPerDay() < 0 || req.maxSubstitutionsPerWeek() < req.maxSubstitutionsPerDay()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_SUBSTITUTION_POLICY",
                    "Weekly substitution limit must be greater than or equal to the daily limit.");
        }
        SubstitutionPolicy saved = store.upsertPolicy(new SubstitutionPolicy(
                null, auth.schoolId(), yearId,
                req.eligibilityMode(), req.allowPrincipalSubstitution(), req.respectProtectedFreePeriods(),
                req.maxSubstitutionsPerDay(), req.maxSubstitutionsPerWeek(),
                req.weightSubjectMatch(), req.weightClassFamiliarity(), req.weightRecentSubLoad(),
                req.weightDailyLoad(), req.weightConsecutive(), req.weightFreeTime(), 0L
        ), Instant.now(clock));
        auditService.record(new AuditCommand(auth.schoolId(), auth.userId(), "SUBSTITUTION_POLICY_UPDATED",
                "SUBSTITUTION_POLICY", saved.id(), AuditOutcome.SUCCESS,
                Map.of("eligibilityMode", saved.eligibilityMode().name(),
                        "allowPrincipal", saved.allowPrincipalSubstitution())));
        return saved;
    }

    @Transactional
    public TeacherAbsenceRecord recordAbsence(
            AuthorizedSchool auth,
            UUID yearId,
            UUID teacherId,
            LocalDate startDate,
            LocalDate endDate,
            AbsenceScope scope,
            List<UUID> slotIds,
            AbsenceCategory category,
            String privateNotes
    ) {
        var yr = calendarOps.getAcademicYear(auth, yearId).body();
        if (endDate == null) endDate = startDate;
        if (endDate.isBefore(startDate)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_DATE_RANGE",
                    "Absence end date cannot be before start date.");
        }
        if (startDate.isBefore(yr.startDate()) || endDate.isAfter(yr.endDate())) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "DATE_OUTSIDE_ACADEMIC_YEAR",
                    "Absence dates must fall within the selected academic year.");
        }
        // Verify teacher belongs to authorized school
        TeacherResponse teacher = teacherOps.getTeacher(auth, teacherId).body();
        if (!teacher.active()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "TEACHER_INACTIVE",
                    "Cannot record absence for an inactive teacher.");
        }
        if (store.hasOverlappingActiveAbsence(auth.schoolId(), yearId, teacherId, startDate, endDate, null)) {
            throw new ApiException(HttpStatus.CONFLICT, "OVERLAPPING_ABSENCE",
                    "This teacher already has an active absence overlapping those dates.");
        }
        List<UUID> cleanSlots = scope == AbsenceScope.SELECTED_PERIODS && slotIds != null ? slotIds : List.of();
        if (scope == AbsenceScope.SELECTED_PERIODS && cleanSlots.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "SLOTS_REQUIRED",
                    "Select at least one period for a partial-day absence.");
        }
        Instant now = Instant.now(clock);
        UUID id = UUID.randomUUID();
        RawAbsence row = new RawAbsence(id, auth.schoolId(), yearId, teacherId, startDate, endDate,
                scope, cleanSlots, category == null ? AbsenceCategory.SICK : category,
                privateNotes == null || privateNotes.isBlank() ? null : privateNotes.trim(),
                AbsenceStatus.ACTIVE, 0L, now, now);
        store.insertAbsence(row, auth.userId());
        auditService.record(new AuditCommand(auth.schoolId(), auth.userId(), "TEACHER_ABSENCE_RECORDED",
                "TEACHER_ABSENCE", id, AuditOutcome.SUCCESS,
                Map.of("teacherId", teacherId.toString(), "startDate", startDate.toString(),
                        "endDate", endDate.toString(), "scope", scope.name())));
        return toAbsenceRecord(row, teacher.teacherCode(), teacher.displayName());
    }

    @Transactional
    public TeacherAbsenceRecord cancelAbsence(AuthorizedSchool auth, UUID absenceId) {
        RawAbsence existing = store.findAbsence(auth.schoolId(), absenceId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ABSENCE_NOT_FOUND", "Absence record not found."));
        int updated = store.cancelAbsence(auth.schoolId(), absenceId, auth.userId(), Instant.now(clock));
        if (updated == 0) {
            throw new ApiException(HttpStatus.CONFLICT, "ABSENCE_ALREADY_CANCELLED", "Absence is already cancelled.");
        }
        TeacherResponse teacher = teacherOps.getTeacher(auth, existing.teacherId()).body();
        auditService.record(new AuditCommand(auth.schoolId(), auth.userId(), "TEACHER_ABSENCE_CANCELLED",
                "TEACHER_ABSENCE", absenceId, AuditOutcome.SUCCESS,
                Map.of("teacherId", existing.teacherId().toString())));
        return toAbsenceRecord(store.findAbsence(auth.schoolId(), absenceId).orElseThrow(),
                teacher.teacherCode(), teacher.displayName());
    }

    public List<TeacherAbsenceRecord> listAbsences(AuthorizedSchool auth, UUID yearId, LocalDate from, LocalDate to) {
        calendarOps.getAcademicYear(auth, yearId);
        Map<UUID, TeacherResponse> teachers = loadTeachersMap(auth);
        LocalDate safeFrom = from == null ? LocalDate.now(schoolZone(auth)).minusDays(7) : from;
        LocalDate safeTo = to == null ? safeFrom.plusDays(30) : to;
        return store.listAbsencesInRange(auth.schoolId(), yearId, safeFrom, safeTo).stream()
                .map(a -> {
                    TeacherResponse t = teachers.get(a.teacherId());
                    return toAbsenceRecord(a, t == null ? "" : t.teacherCode(), t == null ? "Teacher" : t.displayName());
                }).toList();
    }

    public record WorkspaceResponse(
            LocalDate date,
            String timezone,
            boolean workingDay,
            UUID publishedVersionId,
            Integer publishedVersionNumber,
            SubstitutionPolicy policy,
            List<TeacherAbsenceRecord> absentTeachers,
            List<AffectedLessonGroup> affectedLessons,
            SubstitutionPlanView plan,
            List<CalendarTimeSlotDto> teachingSlotsForDay,
            List<DailyHistoryRow> recentHistory,
            List<CandidateTeacherState> availableSummary
    ) {}

    public WorkspaceResponse getWorkspace(AuthorizedSchool auth, UUID yearId, LocalDate date) {
        calendarOps.getAcademicYear(auth, yearId);
        ZoneId zone = schoolZone(auth);
        LocalDate target = date != null ? date : LocalDate.now(zone);
        SubstitutionPolicy policy = store.loadPolicy(auth.schoolId(), yearId);
        Map<UUID, TeacherResponse> teachers = loadTeachersMap(auth);
        List<RawAbsence> absences = store.listActiveAbsencesOnDate(auth.schoolId(), yearId, target);
        List<TeacherAbsenceRecord> absViews = absences.stream().map(a -> {
            TeacherResponse t = teachers.get(a.teacherId());
            return toAbsenceRecord(a, t == null ? "" : t.teacherCode(), t == null ? "Teacher" : t.displayName());
        }).toList();

        // Find current published timetable (immutable baseline)
        Optional<ReportSourceSummary> pubSummary = findPublishedSummary(auth.schoolId(), yearId);
        List<CalendarTimeSlotDto> dayTeachingSlots = loadDayTeachingSlots(auth, yearId, target);
        boolean isWorkingDay = !dayTeachingSlots.isEmpty();

        Optional<RawPlan> rawPlan = store.findPlanByDate(auth.schoolId(), yearId, target);
        if (pubSummary.isPresent() && rawPlan.isPresent()
                && !rawPlan.get().publishedVersionId().equals(pubSummary.get().versionId())
                && rawPlan.get().status() != PlanStatus.NEEDS_REVIEW
                && !target.isBefore(LocalDate.now(zone))) {
            store.flagFuturePlansNeedsReview(auth.schoolId(), yearId, pubSummary.get().versionId(), LocalDate.now(zone));
            rawPlan = store.findPlanByDate(auth.schoolId(), yearId, target);
        }

        List<AffectedLessonGroup> affected = List.of();
        List<CandidateTeacherState> available = List.of();
        SubstitutionPlanView planView = null;

        if (pubSummary.isPresent()) {
            ReportSourceData pub = timetableReadPort.loadVersionForSchool(auth.schoolId(), pubSummary.get().versionId()).orElse(null);
            if (pub != null) {
                OverlayContext ctx = buildOverlay(auth.schoolId(), pub, target, absences, rawPlan.orElse(null));
                affected = ctx.affectedGroups();
                available = ctx.candidates().stream().filter(c -> c.active() && c.teachingEnabled() && c.absentSlotIds().isEmpty()).toList();
                if (rawPlan.isPresent()) {
                    planView = buildPlanView(rawPlan.get(), pubSummary.get().versionId(), pubSummary.get().versionNumber(),
                            ctx, store.listAssignmentsForPlan(auth.schoolId(), rawPlan.get().id()));
                }
            }
        }

        return new WorkspaceResponse(
                target, zone.getId(), isWorkingDay,
                pubSummary.map(ReportSourceSummary::versionId).orElse(null),
                pubSummary.map(ReportSourceSummary::versionNumber).orElse(null),
                policy, absViews, affected, planView, dayTeachingSlots,
                store.listHistory(auth.schoolId(), yearId, 20), available
        );
    }

    /**
     * Runs global lexicographic OR-Tools CP-SAT outside any DB transaction,
     * persists DRAFT suggestions (preserving any locked manual assignments), and returns the plan.
     */
    public SubstitutionPlanView generateSuggestions(AuthorizedSchool auth, UUID yearId, LocalDate date) {
        calendarOps.getAcademicYear(auth, yearId);
        ReportSourceSummary pubSum = findPublishedSummary(auth.schoolId(), yearId)
                .orElseThrow(() -> new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "NO_PUBLISHED_TIMETABLE",
                        "Publish a timetable before generating substitutions."));
        ReportSourceData pub = timetableReadPort.loadVersionForSchool(auth.schoolId(), pubSum.versionId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PUBLISHED_NOT_FOUND", "Published timetable unavailable."));
        SubstitutionPolicy policy = store.loadPolicy(auth.schoolId(), yearId);
        List<RawAbsence> absences = store.listActiveAbsencesOnDate(auth.schoolId(), yearId, date);
        RawPlan existingPlan = store.findPlanByDate(auth.schoolId(), yearId, date).orElse(null);

        OverlayContext ctx = buildOverlay(auth.schoolId(), pub, date, absences, existingPlan);
        // Solve OUTSIDE any database transaction!
        SubstitutionSolveResult solved = solver.solve(
                ctx.affectedGroups(), ctx.candidates(), policy, ctx.slotIdByTeachingSeq(), 10);
        if (!solved.independentlyValid()) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "SUBSTITUTION_VALIDATION_FAILED",
                    "Generated substitution plan failed independent policy checks: " + String.join("; ", solved.validationErrors()));
        }

        return transactionTemplate.execute(tx ->
                persistSolvedDraft(auth, yearId, date, pubSum, policy, existingPlan, ctx, solved));
    }

    private SubstitutionPlanView persistSolvedDraft(
            AuthorizedSchool auth, UUID yearId, LocalDate date, ReportSourceSummary pubSum,
            SubstitutionPolicy policy, RawPlan existingPlan, OverlayContext ctx, SubstitutionSolveResult solved
    ) {
        Instant now = Instant.now(clock);
        UUID planId = existingPlan != null ? existingPlan.id() : UUID.randomUUID();
        RawPlan header = new RawPlan(planId, auth.schoolId(), yearId, date, pubSum.versionId(),
                PlanStatus.DRAFT, null, solved.totalAffectedPeriods(), solved.coveredPeriods(),
                solved.uncoveredPeriods(), solved.solverDurationMs(), policy.eligibilityMode(),
                null, null, existingPlan == null ? 0L : existingPlan.versionLock());
        store.upsertPlanHeader(header, now);

        store.cancelUnlockedAssignmentsForPlan(auth.schoolId(), planId, now);

        Map<UUID, AffectedLessonGroup> groupById = new HashMap<>();
        for (AffectedLessonGroup g : ctx.affectedGroups()) groupById.put(g.blockGroupId(), g);
        Set<UUID> lockedGroupIds = new HashSet<>();
        for (AffectedLessonGroup g : ctx.affectedGroups()) if (g.locked()) lockedGroupIds.add(g.blockGroupId());

        for (SolvedGroupAssignment sa : solved.assignments()) {
            AffectedLessonGroup g = groupById.get(sa.blockGroupId());
            if (g == null || lockedGroupIds.contains(g.blockGroupId())) continue;
            for (int i = 0; i < g.timeSlotIds().size(); i++) {
                UUID subId = sa.substituteTeacherId();
                AssignmentStatus st = subId != null ? AssignmentStatus.SUGGESTED : AssignmentStatus.UNCOVERED;
                store.insertAssignment(new RawAssignment(
                        UUID.randomUUID(), auth.schoolId(), planId, date, pubSum.versionId(),
                        g.blockGroupId(), g.classSectionId(), g.subjectId(), g.originalTeacherId(),
                        subId, g.timeSlotIds().get(i), g.teachingSequenceNos().get(i), g.durationPeriods(),
                        st, AssignmentSource.AUTO, false,
                        sa.eligibilityTier() == null ? "NONE" : sa.eligibilityTier().name(),
                        sa.score(), sa.explanation(), 0L
                ), now);
            }
        }
        auditService.record(new AuditCommand(auth.schoolId(), auth.userId(), "SUBSTITUTION_SUGGESTED",
                "SUBSTITUTION_PLAN", planId, AuditOutcome.SUCCESS,
                Map.of("date", date.toString(), "affected", solved.totalAffectedPeriods(),
                        "covered", solved.coveredPeriods(), "uncovered", solved.uncoveredPeriods(),
                        "solverMs", solved.solverDurationMs())));

        RawPlan refreshed = store.findPlanById(auth.schoolId(), planId).orElseThrow();
        return buildPlanView(refreshed, pubSum.versionId(), pubSum.versionNumber(),
                ctx, store.listAssignmentsForPlan(auth.schoolId(), planId));
    }

    public List<CandidateScore> getCandidatesForAssignment(AuthorizedSchool auth, UUID assignmentId, UUID yearId, LocalDate date) {
        ReportSourceSummary pubSum = findPublishedSummary(auth.schoolId(), yearId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "NO_PUBLISHED_TIMETABLE", "No published timetable."));
        ReportSourceData pub = timetableReadPort.loadVersionForSchool(auth.schoolId(), pubSum.versionId()).orElseThrow();
        RawPlan plan = store.findPlanByDate(auth.schoolId(), yearId, date)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PLAN_NOT_FOUND", "Plan not found."));
        RawAssignment target = store.listAssignmentsForPlan(auth.schoolId(), plan.id()).stream()
                .filter(a -> a.id().equals(assignmentId)).findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ASSIGNMENT_NOT_FOUND", "Assignment not found."));
        SubstitutionPolicy policy = store.loadPolicy(auth.schoolId(), yearId);
        List<RawAbsence> absences = store.listActiveAbsencesOnDate(auth.schoolId(), yearId, date);
        OverlayContext ctx = buildOverlay(auth.schoolId(), pub, date, absences, plan);
        AffectedLessonGroup grp = ctx.affectedGroups().stream()
                .filter(g -> g.blockGroupId().equals(target.blockGroupId())).findFirst().orElse(null);
        if (grp == null) return List.of();
        List<CandidateScore> out = new ArrayList<>();
        for (CandidateTeacherState t : ctx.candidates()) {
            if (SubstitutionPolicyEvaluator.isHardEligible(grp, t, policy, ctx.slotIdByTeachingSeq())) {
                out.add(SubstitutionPolicyEvaluator.scoreCandidate(grp, t, policy, ctx.slotIdByTeachingSeq()));
            }
        }
        out.sort(Comparator.comparingInt(CandidateScore::score).reversed().thenComparing(CandidateScore::teacherCode));
        return out;
    }

    @Transactional
    public SubstitutionPlanView manualAssign(
            AuthorizedSchool auth, UUID planId, UUID assignmentId, long expectedVersion,
            UUID substituteTeacherId, boolean locked
    ) {
        RawPlan plan = store.findPlanByIdForUpdate(auth.schoolId(), planId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PLAN_NOT_FOUND", "Substitution plan not found."));
        RawAssignment target = store.listAssignmentsForPlan(auth.schoolId(), planId).stream()
                .filter(a -> a.id().equals(assignmentId)).findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ASSIGNMENT_NOT_FOUND", "Assignment not found."));
        if (target.versionLock() != expectedVersion) {
            throw new ApiException(HttpStatus.PRECONDITION_FAILED, "PRECONDITION_FAILED",
                    "This substitution changed in another session. Refresh and try again.");
        }
        if (substituteTeacherId != null && substituteTeacherId.equals(target.originalTeacherId())) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "SELF_SUBSTITUTION",
                    "A teacher cannot substitute for themselves.");
        }
        // Validate substitute isn't absent if assigning
        if (substituteTeacherId != null) {
            List<RawAbsence> absences = store.listActiveAbsencesOnDate(auth.schoolId(), plan.yearId(), plan.planDate());
            boolean abs = absences.stream().anyMatch(a -> a.teacherId().equals(substituteTeacherId)
                    && (a.scope() == AbsenceScope.FULL_DAY || a.slotIds().contains(target.timeSlotId())));
            if (abs) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "SUBSTITUTE_ABSENT",
                        "Selected substitute teacher is absent during this period.");
            }
        }
        Instant now = Instant.now(clock);
        try {
            // Apply atomically to entire block_group_id so double periods remain cohesive
            List<RawAssignment> groupRows = store.listAssignmentsForPlan(auth.schoolId(), planId).stream()
                    .filter(a -> a.blockGroupId().equals(target.blockGroupId())).toList();
            AssignmentStatus st = substituteTeacherId == null ? AssignmentStatus.UNCOVERED : AssignmentStatus.SUGGESTED;
            String tier = substituteTeacherId == null ? "NONE" : "MANUAL";
            String exp = substituteTeacherId == null ? "Marked uncovered by principal." : "Manually assigned by principal.";
            for (RawAssignment gr : groupRows) {
                store.updateAssignmentManual(auth.schoolId(), gr.id(), gr.versionLock(), substituteTeacherId, st, locked, tier, exp, now);
            }
        } catch (DataIntegrityViolationException ex) {
            throw new ApiException(HttpStatus.CONFLICT, "SUBSTITUTE_CONFLICT",
                    "Selected substitute is already assigned during this period.");
        }
        auditService.record(new AuditCommand(auth.schoolId(), auth.userId(), "SUBSTITUTION_MANUAL_UPDATED",
                "SUBSTITUTION_ASSIGNMENT", assignmentId, AuditOutcome.SUCCESS,
                Map.of("planId", planId.toString(), "locked", locked)));

        ReportSourceSummary pubSum = findPublishedSummary(auth.schoolId(), plan.yearId()).orElse(null);
        ReportSourceData pub = timetableReadPort.loadVersionForSchool(auth.schoolId(), plan.publishedVersionId()).orElseThrow();
        OverlayContext ctx = buildOverlay(auth.schoolId(), pub, plan.planDate(),
                store.listActiveAbsencesOnDate(auth.schoolId(), plan.yearId(), plan.planDate()), plan);
        return buildPlanView(plan, pubSum == null ? plan.publishedVersionId() : pubSum.versionId(),
                pubSum == null ? null : pubSum.versionNumber(), ctx, store.listAssignmentsForPlan(auth.schoolId(), planId));
    }

    @Transactional
    public SubstitutionPlanView confirmPlan(
            AuthorizedSchool auth, UUID planId, long expectedVersion, String idempotencyKey
    ) {
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            Optional<RawPlan> replay = store.findPlanByIdempotencyKey(auth.schoolId(), idempotencyKey.trim());
            if (replay.isPresent() && replay.get().status() == PlanStatus.CONFIRMED) {
                return loadPlanViewOnly(auth, replay.get());
            }
        }
        RawPlan plan = store.findPlanByIdForUpdate(auth.schoolId(), planId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PLAN_NOT_FOUND", "Substitution plan not found."));
        if (plan.versionLock() != expectedVersion) {
            throw new ApiException(HttpStatus.PRECONDITION_FAILED, "PRECONDITION_FAILED",
                    "Plan changed in another session. Reload before confirming.");
        }
        // Check published timetable staleness before confirming
        ReportSourceSummary currentPub = findPublishedSummary(auth.schoolId(), plan.yearId()).orElse(null);
        if (currentPub != null && !currentPub.versionId().equals(plan.publishedVersionId())) {
            throw new ApiException(HttpStatus.CONFLICT, "PUBLISHED_TIMETABLE_CHANGED",
                    "The published timetable changed since this plan was drafted. Regenerate substitutions first.");
        }
        List<RawAssignment> rows = store.listAssignmentsForPlan(auth.schoolId(), planId);
        // Full confirmation-time revalidation against active absences
        List<RawAbsence> absences = store.listActiveAbsencesOnDate(auth.schoolId(), plan.yearId(), plan.planDate());
        for (RawAssignment a : rows) {
            if (a.substituteTeacherId() == null) continue;
            boolean abs = absences.stream().anyMatch(x -> x.teacherId().equals(a.substituteTeacherId())
                    && (x.scope() == AbsenceScope.FULL_DAY || x.slotIds().contains(a.timeSlotId())));
            if (abs) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "SUBSTITUTE_ABSENT_AT_CONFIRM",
                        "One or more assigned substitutes became absent. Regenerate before confirming.");
            }
        }

        Instant now = Instant.now(clock);
        store.confirmAllAssignmentsForPlan(auth.schoolId(), planId, now);
        List<RawAssignment> after = store.listAssignmentsForPlan(auth.schoolId(), planId);
        int covered = (int) after.stream().filter(a -> a.substituteTeacherId() != null).count();
        int uncovered = after.size() - covered;
        String safeKey = idempotencyKey == null || idempotencyKey.isBlank() ? null : idempotencyKey.trim();
        int updated = store.markPlanConfirmed(auth.schoolId(), planId, expectedVersion, safeKey, auth.userId(), covered, uncovered, now);
        if (updated == 0) {
            throw new ApiException(HttpStatus.CONFLICT, "CONCURRENT_CONFIRMATION",
                    "Another session confirmed this plan simultaneously.");
        }
        auditService.record(new AuditCommand(auth.schoolId(), auth.userId(), "SUBSTITUTION_PLAN_CONFIRMED",
                "SUBSTITUTION_PLAN", planId, AuditOutcome.SUCCESS,
                Map.of("date", plan.planDate().toString(), "covered", covered, "uncovered", uncovered)));
        return loadPlanViewOnly(auth, store.findPlanById(auth.schoolId(), planId).orElseThrow());
    }

    public SubstitutionDashboardSummary getDashboardSummary(AuthorizedSchool auth, UUID yearId) {
        ZoneId zone = schoolZone(auth);
        LocalDate today = LocalDate.now(zone);
        List<RawAbsence> absences = store.listActiveAbsencesOnDate(auth.schoolId(), yearId, today);
        int absentTeachers = (int) absences.stream().map(RawAbsence::teacherId).distinct().count();
        Optional<RawPlan> plan = store.findPlanByDate(auth.schoolId(), yearId, today);
        Optional<ReportSourceSummary> pub = findPublishedSummary(auth.schoolId(), yearId);
        int affected = plan.map(RawPlan::totalAffected).orElse(0);
        int confirmed = plan.filter(p -> p.status() == PlanStatus.CONFIRMED).map(RawPlan::covered).orElse(0);
        int uncovered = plan.map(RawPlan::uncovered).orElse(0);
        boolean needsReview = plan.map(p -> p.status() == PlanStatus.NEEDS_REVIEW).orElse(false);
        return new SubstitutionDashboardSummary(today, zone.getId(), absentTeachers, affected, confirmed, uncovered,
                needsReview, pub.map(ReportSourceSummary::versionId).orElse(null));
    }

    public List<MonthlyWorkloadRow> getMonthlyWorkload(AuthorizedSchool auth, int year, int month) {
        LocalDate from = LocalDate.of(year, month, 1);
        LocalDate to = from.withDayOfMonth(from.lengthOfMonth());
        return store.listMonthlyWorkload(auth.schoolId(), from, to);
    }

    public byte[] exportDailyXlsx(AuthorizedSchool auth, UUID yearId, LocalDate date) throws IOException {
        SchoolProfileResponse prof = schoolConfigOps.getSchoolProfile(auth).body();
        WorkspaceResponse ws = getWorkspace(auth, yearId, date);
        SubstitutionPlanView plan = ws.plan();
        if (plan == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "PLAN_NOT_FOUND", "Generate a substitution plan for this date first.");
        }
        List<MonthlyWorkloadRow> monthly = getMonthlyWorkload(auth, date.getYear(), date.getMonthValue());
        return exporter.exportDailyXlsx(prof.name(), plan, monthly);
    }

    public byte[] exportDailyPdf(AuthorizedSchool auth, UUID yearId, LocalDate date) {
        SchoolProfileResponse prof = schoolConfigOps.getSchoolProfile(auth).body();
        WorkspaceResponse ws = getWorkspace(auth, yearId, date);
        SubstitutionPlanView plan = ws.plan();
        if (plan == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "PLAN_NOT_FOUND", "Generate a substitution plan for this date first.");
        }
        return exporter.exportDailyPdf(prof.name(), plan);
    }

    private SubstitutionPlanView loadPlanViewOnly(AuthorizedSchool auth, RawPlan plan) {
        ReportSourceSummary pubSum = findPublishedSummary(auth.schoolId(), plan.yearId()).orElse(null);
        ReportSourceData pub = timetableReadPort.loadVersionForSchool(auth.schoolId(), plan.publishedVersionId()).orElseThrow();
        OverlayContext ctx = buildOverlay(auth.schoolId(), pub, plan.planDate(),
                store.listActiveAbsencesOnDate(auth.schoolId(), plan.yearId(), plan.planDate()), plan);
        return buildPlanView(plan, pubSum == null ? plan.publishedVersionId() : pubSum.versionId(),
                pubSum == null ? null : pubSum.versionNumber(), ctx, store.listAssignmentsForPlan(auth.schoolId(), plan.id()));
    }

    private record OverlayContext(
            List<AffectedLessonGroup> affectedGroups,
            List<CandidateTeacherState> candidates,
            Map<Integer, UUID> slotIdByTeachingSeq,
            Map<UUID, String> slotLabelById,
            Map<UUID, String> classLabelById,
            Map<UUID, SubjectMeta> subjectById,
            Map<UUID, TeacherMeta> teacherById
    ) {}

    private record SubjectMeta(String code, String name) {}
    private record TeacherMeta(String code, String name) {}

    private OverlayContext buildOverlay(
            UUID schoolId, ReportSourceData pub, LocalDate date, List<RawAbsence> absences, RawPlan existingPlan
    ) {
        SchedulingProblem snap = readSnapshot(pub.inputSnapshotJson());
        SchedulingDisplayMetadata meta = pub.displayMetadataJson() == null ? null : readMetadata(pub.displayMetadataJson());
        int dow = date.getDayOfWeek().getValue();

        Map<UUID, TimeSlotSpec> daySlotById = new HashMap<>();
        Map<Integer, UUID> slotIdByTeachingSeq = new LinkedHashMap<>();
        Map<UUID, String> slotLabelById = new HashMap<>();
        Map<UUID, String> metaSlotLabels = new HashMap<>();
        if (meta != null) {
            for (var d : meta.days()) {
                for (var sm : d.slots()) {
                    metaSlotLabels.put(sm.slotId(), sm.label());
                }
            }
        }
        for (TimeSlotSpec sl : snap.teachingSlots()) {
            if (sl.dayOfWeek() == dow) {
                daySlotById.put(sl.slotId(), sl);
                slotIdByTeachingSeq.put(sl.teachingSequenceNo(), sl.slotId());
                String baseLabel = metaSlotLabels.getOrDefault(sl.slotId(), "P" + sl.teachingSequenceNo());
                String range = (sl.startTime() != null && !sl.startTime().isBlank() && sl.endTime() != null && !sl.endTime().isBlank())
                        ? sl.startTime() + "–" + sl.endTime()
                        : (sl.startTime() != null ? sl.startTime() : "");
                String fullLabel = range.isEmpty() || baseLabel.contains(range) ? baseLabel : baseLabel + " (" + range + ")";
                slotLabelById.put(sl.slotId(), fullLabel);
            }
        }
        Map<UUID, ClassSectionSpec> classSnapById = new HashMap<>();
        Map<UUID, String> classLabelById = new HashMap<>();
        for (ClassSectionSpec c : snap.classes()) {
            classSnapById.put(c.classSectionId(), c);
            classLabelById.put(c.classSectionId(), c.displayName());
        }
        Map<UUID, SubjectMeta> subjectById = new HashMap<>();
        if (meta != null) {
            for (var sm : meta.subjects()) {
                subjectById.put(sm.subjectId(), new SubjectMeta(sm.code(), sm.name()));
            }
        }
        Map<UUID, TeacherMeta> teacherById = new HashMap<>();
        if (meta != null) {
            for (var tm : meta.teachers()) {
                teacherById.put(tm.teacherId(), new TeacherMeta(
                        tm.teacherCode() == null ? "" : tm.teacherCode(), tm.displayName()));
            }
        }
        for (TeacherSpec t : snap.teachers()) {
            teacherById.putIfAbsent(t.teacherId(), new TeacherMeta("", "Teacher"));
        }

        // Absent slot map per teacher
        Map<UUID, Set<UUID>> absentSlotsByTeacher = new HashMap<>();
        for (RawAbsence a : absences) {
            Set<UUID> targetSet = absentSlotsByTeacher.computeIfAbsent(a.teacherId(), k -> new HashSet<>());
            if (a.scope() == AbsenceScope.FULL_DAY) {
                targetSet.addAll(daySlotById.keySet());
            } else {
                targetSet.addAll(a.slotIds());
            }
        }

        // Regular teaching schedule per teacher on this day + class familiarity
        Map<UUID, Set<UUID>> teachingSlotsByTeacher = new HashMap<>();
        Map<UUID, Set<UUID>> familiarClassesByTeacher = new HashMap<>();
        Map<UUID, ScheduledLesson> lessonByTeacherSlot = new HashMap<>();
        for (ScheduledLesson l : pub.lessons()) {
            familiarClassesByTeacher.computeIfAbsent(l.teacherId(), k -> new HashSet<>()).add(l.classSectionId());
            if (daySlotById.containsKey(l.startSlotId())) {
                for (int off = 0; off < l.durationPeriods(); off++) {
                    TimeSlotSpec start = daySlotById.get(l.startSlotId());
                    UUID sid = slotIdByTeachingSeq.get(start.teachingSequenceNo() + off);
                    if (sid != null) {
                        teachingSlotsByTeacher.computeIfAbsent(l.teacherId(), k -> new HashSet<>()).add(sid);
                        lessonByTeacherSlot.put(sid, l);
                    }
                }
            }
        }

        // Existing locked substitutions on this plan (preserve verbatim!)
        Map<UUID, UUID> lockedSubByBlockGroup = new HashMap<>();
        if (existingPlan != null) {
            for (RawAssignment ra : store.listAssignmentsForPlan(schoolId, existingPlan.id())) {
                if (ra.locked()) {
                    lockedSubByBlockGroup.put(ra.blockGroupId(), ra.substituteTeacherId());
                }
            }
        }

        // Build AffectedLessonGroup list for all published lessons whose original teacher is absent on that day/slot
        List<AffectedLessonGroup> affected = new ArrayList<>();
        for (ScheduledLesson l : pub.lessons()) {
            if (!daySlotById.containsKey(l.startSlotId())) continue;
            TimeSlotSpec start = daySlotById.get(l.startSlotId());
            List<UUID> slots = new ArrayList<>();
            List<Integer> seqs = new ArrayList<>();
            List<String> labels = new ArrayList<>();
            boolean anyAbsent = false;
            Set<UUID> tAbs = absentSlotsByTeacher.getOrDefault(l.teacherId(), Set.of());
            for (int off = 0; off < l.durationPeriods(); off++) {
                int seq = start.teachingSequenceNo() + off;
                UUID sid = slotIdByTeachingSeq.get(seq);
                if (sid != null) {
                    slots.add(sid);
                    seqs.add(seq);
                    labels.add(slotLabelById.getOrDefault(sid, "P" + seq));
                    if (tAbs.contains(sid)) anyAbsent = true;
                }
            }
            if (!anyAbsent) continue;
            UUID groupId = UUID.nameUUIDFromBytes((l.assignmentId() + ":" + l.startSlotId()).getBytes());
            ClassSectionSpec cls = classSnapById.get(l.classSectionId());
            SubjectMeta sm = subjectById.getOrDefault(l.subjectId(), new SubjectMeta("SUB", "Subject"));
            TeacherMeta tm = teacherById.getOrDefault(l.teacherId(), new TeacherMeta("", "Teacher"));
            boolean isLocked = lockedSubByBlockGroup.containsKey(groupId);
            affected.add(new AffectedLessonGroup(
                    groupId, l.classSectionId(), classLabelById.getOrDefault(l.classSectionId(), "Class"),
                    cls == null ? null : cls.standardId(),
                    l.subjectId(), sm.code(), sm.name(),
                    l.teacherId(), tm.code(), tm.name(),
                    slots, seqs, labels, l.durationPeriods(), isLocked, lockedSubByBlockGroup.get(groupId)
            ));
        }
        affected.sort(Comparator.comparingInt((AffectedLessonGroup g) -> g.teachingSequenceNos().get(0))
                .thenComparing(AffectedLessonGroup::classLabel));

        // Recent week/month substitution counts
        Map<UUID, Integer> weekSubs = store.countConfirmedSubPeriodsInRange(schoolId, date.minusDays(6), date);
        Map<UUID, Integer> monthSubs = store.countConfirmedSubPeriodsInRange(schoolId, date.withDayOfMonth(1), date);
        Map<UUID, Set<UUID>> otherSubBusy = store.loadBusySubSlotsOnDate(schoolId, date, existingPlan == null ? null : existingPlan.id());

        // Eligibility derived from published teaching assignments per teacher (snapshot-faithful, zero mutable drift!)
        Map<UUID, Set<UUID>> eligSubjByTeacher = new HashMap<>();
        Map<UUID, Map<UUID, Set<UUID>>> eligStdByTeacher = new HashMap<>();
        for (var asg : snap.assignments()) {
            eligSubjByTeacher.computeIfAbsent(asg.teacherId(), k -> new HashSet<>()).add(asg.subjectId());
            ClassSectionSpec cs = classSnapById.get(asg.classSectionId());
            if (cs != null) {
                eligStdByTeacher.computeIfAbsent(asg.teacherId(), k -> new HashMap<>())
                        .computeIfAbsent(asg.subjectId(), k -> new HashSet<>()).add(cs.standardId());
            }
        }

        List<CandidateTeacherState> candidates = new ArrayList<>();
        for (TeacherSpec t : snap.teachers()) {
            TeacherMeta tm = teacherById.getOrDefault(t.teacherId(), new TeacherMeta("", "Teacher"));
            Set<UUID> teachSlots = teachingSlotsByTeacher.getOrDefault(t.teacherId(), Set.of());
            Set<UUID> unavail = new HashSet<>(t.hardBlockedSlotIds());
            unavail.addAll(t.adminFreeSlotIds());
            boolean teachingEnabled = t.maxWeeklyPeriods() > 0 && t.maxDailyPeriods() > 0;
            candidates.add(new CandidateTeacherState(
                    t.teacherId(), tm.code(), tm.name(),
                    true, teachingEnabled, t.principalProfile(),
                    t.maxDailyPeriods(),
                    t.maxConsecutivePeriods() == null ? 0 : t.maxConsecutivePeriods(),
                    t.minFreePeriodsPerDay() == null ? 0 : t.minFreePeriodsPerDay(),
                    teachSlots.size(),
                    weekSubs.getOrDefault(t.teacherId(), 0),
                    monthSubs.getOrDefault(t.teacherId(), 0),
                    teachSlots,
                    unavail,
                    absentSlotsByTeacher.getOrDefault(t.teacherId(), Set.of()),
                    otherSubBusy.getOrDefault(t.teacherId(), Set.of()),
                    eligSubjByTeacher.getOrDefault(t.teacherId(), Set.of()),
                    eligStdByTeacher.getOrDefault(t.teacherId(), Map.of()),
                    familiarClassesByTeacher.getOrDefault(t.teacherId(), Set.of()),
                    daySlotById.size()
            ));
        }

        return new OverlayContext(affected, candidates, slotIdByTeachingSeq, slotLabelById, classLabelById, subjectById, teacherById);
    }

    private SubstitutionPlanView buildPlanView(
            RawPlan plan, UUID currentPubId, Integer currentPubNum, OverlayContext ctx, List<RawAssignment> rows
    ) {
        List<SubstitutionAssignmentView> views = rows.stream().map(a -> {
            SubjectMeta sm = ctx.subjectById().getOrDefault(a.subjectId(), new SubjectMeta("SUB", "Subject"));
            TeacherMeta om = ctx.teacherById().getOrDefault(a.originalTeacherId(), new TeacherMeta("", "Teacher"));
            TeacherMeta sub = a.substituteTeacherId() == null ? null : ctx.teacherById().getOrDefault(a.substituteTeacherId(), new TeacherMeta("", "Teacher"));
            return new SubstitutionAssignmentView(
                    a.id(), a.blockGroupId(), a.classSectionId(),
                    ctx.classLabelById().getOrDefault(a.classSectionId(), "Class"),
                    a.subjectId(), sm.code(), sm.name(),
                    a.originalTeacherId(), om.code(), om.name(),
                    a.substituteTeacherId(), sub == null ? null : sub.code(), sub == null ? null : sub.name(),
                    a.timeSlotId(), a.teachingSequenceNo(),
                    ctx.slotLabelById().getOrDefault(a.timeSlotId(), "P" + a.teachingSequenceNo()),
                    a.durationPeriods(), a.status(), a.source(), a.locked(),
                    a.eligibilityTier(), a.score(), a.explanation(), a.versionLock()
            );
        }).toList();
        return new SubstitutionPlanView(
                plan.id(), plan.yearId(), plan.planDate(), plan.publishedVersionId(),
                currentPubNum, !plan.publishedVersionId().equals(currentPubId),
                plan.status(), plan.totalAffected(), plan.covered(), plan.uncovered(),
                plan.solverDurationMs(), plan.eligibilityMode(), plan.reviewReason(),
                plan.confirmedAt(), plan.versionLock(), views
        );
    }

    private Optional<ReportSourceSummary> findPublishedSummary(UUID schoolId, UUID yearId) {
        return timetableReadPort.listSourcesForSchoolYear(schoolId, yearId).stream()
                .filter(s -> "PUBLISHED".equalsIgnoreCase(s.status()))
                .max(Comparator.comparing(s -> s.versionNumber() == null ? 0 : s.versionNumber()));
    }

    private List<CalendarTimeSlotDto> loadDayTeachingSlots(AuthorizedSchool auth, UUID yearId, LocalDate date) {
        CalendarResponse cal = calendarOps.getCalendar(auth, yearId).body();
        int dow = date.getDayOfWeek().getValue();
        return cal.days().stream()
                .filter(d -> d.dayOfWeek() == dow && d.isWorkingDay())
                .flatMap(d -> d.slots().stream())
                .filter(s -> s.slotType() == SlotType.TEACHING)
                .toList();
    }

    private ZoneId schoolZone(AuthorizedSchool auth) {
        String tz = schoolConfigOps.getSchoolProfile(auth).body().timezone();
        try { return tz == null || tz.isBlank() ? ZoneId.of("Asia/Kolkata") : ZoneId.of(tz); }
        catch (Exception ex) { return ZoneId.of("UTC"); }
    }

    private Map<UUID, TeacherResponse> loadTeachersMap(AuthorizedSchool auth) {
        Map<UUID, TeacherResponse> map = new HashMap<>();
        for (TeacherResponse t : teacherOps.listTeachers(auth, null, null, null, null, 0, 500, "displayName,asc").items()) {
            map.put(t.id(), t);
        }
        return map;
    }

    private static TeacherAbsenceRecord toAbsenceRecord(RawAbsence a, String code, String name) {
        return new TeacherAbsenceRecord(a.id(), a.schoolId(), a.yearId(), a.teacherId(), code, name,
                a.startDate(), a.endDate(), a.scope(), a.slotIds(), a.category(), a.privateNotes(),
                a.status(), a.versionLock(), a.createdAt(), a.updatedAt());
    }

    private SchedulingProblem readSnapshot(String json) {
        try { return mapper.readValue(json, SchedulingProblem.class); }
        catch (Exception ex) { throw new IllegalStateException("Failed to read published snapshot", ex); }
    }

    private SchedulingDisplayMetadata readMetadata(String json) {
        try { return mapper.readValue(json, SchedulingDisplayMetadata.class); }
        catch (Exception ex) { return null; }
    }
}
