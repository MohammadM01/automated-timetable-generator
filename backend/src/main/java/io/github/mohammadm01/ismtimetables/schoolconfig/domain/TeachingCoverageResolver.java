package io.github.mohammadm01.ismtimetables.schoolconfig.domain;

import io.github.mohammadm01.ismtimetables.schoolconfig.domain.AssignmentFeasibilityCalculator.FeasibilityDiagnostic;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.EffectiveCurriculumResolver.EffectiveRequirement;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.EffectiveCurriculumResolver.ResolvedClassCurriculum;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Pure, framework-independent reconciliation engine comparing effective curriculum requirements
 * against active teaching assignments, teacher eligibility, workload capacity, and teacher-class
 * availability intersections.
 * <p>
 * Complexity: {@code O(C * S_avg + A + T)} time and {@code O(C + A + T)} space using hash maps
 * over batch-loaded inputs (zero N+1 loops). Zero-period opt-outs ({@code EC-007}) are excluded
 * from required coverage counts. Invalid assignments are never counted as valid coverage.
 */
public final class TeachingCoverageResolver {

    private TeachingCoverageResolver() {
    }

    public static SchoolCoverageResult reconcile(
            UUID academicYearId,
            List<ClassInput> activeClasses,
            Map<UUID, ResolvedClassCurriculum> curriculumByClass,
            List<TeacherInput> allTeachers,
            List<EligibilityInput> allEligibilities,
            List<AssignmentInput> activeAssignments,
            IntersectionProvider intersectionProvider
    ) {
        Map<UUID, ClassInput> classById = new HashMap<>();
        for (ClassInput c : activeClasses) {
            classById.put(c.classSectionId(), c);
        }
        Map<UUID, TeacherInput> teacherById = new HashMap<>();
        for (TeacherInput t : allTeachers) {
            teacherById.put(t.teacherId(), t);
        }

        // Index teacher eligibilities: teacherId -> list of matching rules
        Map<UUID, List<EligibilityInput>> eligByTeacher = new HashMap<>();
        for (EligibilityInput e : allEligibilities) {
            eligByTeacher.computeIfAbsent(e.teacherId(), k -> new ArrayList<>()).add(e);
        }

        // Index effective requirements by (classSectionId, subjectId)
        Map<ClassSubjectKey, EffectiveRequirement> reqByKey = new HashMap<>();
        for (ClassInput c : activeClasses) {
            ResolvedClassCurriculum curr = curriculumByClass.get(c.classSectionId());
            if (curr == null) {
                continue;
            }
            for (EffectiveRequirement er : curr.requirements()) {
                reqByKey.put(new ClassSubjectKey(c.classSectionId(), er.subjectId()), er);
            }
        }

        // Index active assignments by (classSectionId, subjectId)
        Map<ClassSubjectKey, AssignmentInput> assignmentByKey = new HashMap<>();
        Map<UUID, TeacherAccum> teacherAccumById = new HashMap<>();
        for (TeacherInput t : allTeachers) {
            teacherAccumById.put(t.teacherId(), new TeacherAccum());
        }

        List<EvaluatedAssignment> evaluatedAssignments = new ArrayList<>(activeAssignments.size());
        Map<UUID, List<EvaluatedAssignment>> invalidByClass = new HashMap<>();
        int totalInvalidAssignments = 0;

        for (AssignmentInput a : activeAssignments) {
            ClassSubjectKey key = new ClassSubjectKey(a.classSectionId(), a.subjectId());
            ClassInput cls = classById.get(a.classSectionId());
            TeacherInput teacher = teacherById.get(a.teacherId());
            EffectiveRequirement req = reqByKey.get(key);

            List<String> issues = new ArrayList<>();
            int demandPeriods = 0;
            int demandDoubles = 0;
            int commonSlots = 0;
            int commonDisjointDoubles = 0;

            if (cls == null) {
                issues.add("INACTIVE_CLASS_SECTION");
            } else if (!cls.standardActive()) {
                issues.add("INACTIVE_STANDARD");
            }
            if (req == null) {
                issues.add("MISSING_CURRICULUM_REQUIREMENT");
            } else {
                demandPeriods = req.weeklyPeriods();
                demandDoubles = req.doubleBlocks();
                if (demandPeriods == 0) {
                    issues.add("ZERO_DEMAND_REQUIREMENT");
                }
            }
            if (teacher == null || !teacher.active()) {
                issues.add("INACTIVE_TEACHER");
            } else if (!teacher.policyConfigured()) {
                issues.add("TEACHER_WORKLOAD_POLICY_MISSING");
            } else if (!teacher.teachingEnabled()) {
                issues.add(teacher.principalProfile() ? "PRINCIPAL_TEACHING_DISABLED" : "TEACHER_TEACHING_DISABLED");
            }
            if (cls != null && teacher != null && req != null && demandPeriods > 0) {
                if (!isEligible(eligByTeacher.getOrDefault(teacher.teacherId(), List.of()),
                        academicYearId, cls.standardId(), a.subjectId())) {
                    issues.add("TEACHER_INELIGIBLE");
                }
                if (teacher.policyConfigured() && teacher.teachingEnabled() && intersectionProvider != null) {
                    AssignmentFeasibilityCalculator.IntersectionResult inter =
                            intersectionProvider.get(teacher.teacherId(), cls.classSectionId());
                    commonSlots = inter.commonAvailableSlots();
                    commonDisjointDoubles = inter.commonMaxDisjointDoubleBlocks();
                    for (FeasibilityDiagnostic d : AssignmentFeasibilityCalculator.checkRequirement(
                            inter, demandPeriods, demandDoubles, teacher.maxConsecutivePeriods())) {
                        if (d.blocking()) {
                            issues.add(d.code());
                        }
                    }
                }
            }

            boolean valid = issues.isEmpty();
            EvaluatedAssignment ev = new EvaluatedAssignment(
                    a.assignmentId(), a.classSectionId(), a.subjectId(), a.teacherId(),
                    demandPeriods, demandDoubles, commonSlots, commonDisjointDoubles,
                    valid, issues, a.versionLock()
            );
            evaluatedAssignments.add(ev);
            assignmentByKey.putIfAbsent(key, a);
            if (!valid) {
                totalInvalidAssignments++;
                invalidByClass.computeIfAbsent(a.classSectionId(), k -> new ArrayList<>()).add(ev);
            }

            // Still accumulate demand onto teacher so overloads are NEVER hidden!
            TeacherAccum acc = teacherAccumById.computeIfAbsent(a.teacherId(), k -> new TeacherAccum());
            if (demandPeriods > 0) {
                acc.assignedPeriods += demandPeriods;
                acc.assignedDoubles += demandDoubles;
                acc.classes.add(a.classSectionId());
                acc.subjects.add(a.subjectId());
                acc.assignments.add(ev);
            } else {
                acc.assignments.add(ev);
            }
        }

        // Map evaluated assignment by ID for class rows
        Map<UUID, EvaluatedAssignment> evById = new HashMap<>();
        for (EvaluatedAssignment ev : evaluatedAssignments) {
            evById.put(ev.assignmentId(), ev);
        }

        // Reconcile per-class coverage
        int schoolRequired = 0;
        int schoolCovered = 0;
        int schoolUnassigned = 0;
        int schoolInvalidPeriods = 0;
        int fullyCoveredClasses = 0;
        int partiallyCoveredClasses = 0;
        int unassignedClasses = 0;

        List<ClassCoverageSummary> classSummaries = new ArrayList<>(activeClasses.size());
        List<UnassignedRequirement> unassignedItems = new ArrayList<>();

        List<ClassInput> sortedClasses = new ArrayList<>(activeClasses);
        sortedClasses.sort(Comparator.comparing(ClassInput::displayName, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(ClassInput::classSectionId));

        for (ClassInput cls : sortedClasses) {
            ResolvedClassCurriculum curr = curriculumByClass.get(cls.classSectionId());
            List<EffectiveRequirement> reqs = curr != null ? curr.requirements() : List.of();

            int clsRequired = 0;
            int clsCovered = 0;
            int clsUnassigned = 0;
            int clsInvalid = 0;
            int reqSubjCount = 0;
            int covSubjCount = 0;
            int missSubjCount = 0;

            List<ClassSubjectCoverageRow> rows = new ArrayList<>(reqs.size());
            for (EffectiveRequirement er : reqs) {
                AssignmentInput assign = assignmentByKey.get(new ClassSubjectKey(cls.classSectionId(), er.subjectId()));
                EvaluatedAssignment ev = assign != null ? evById.get(assign.assignmentId()) : null;
                TeacherInput teacher = assign != null ? teacherById.get(assign.teacherId()) : null;

                if (er.weeklyPeriods() == 0) {
                    // Opted-out zero-period subject: excluded from required coverage (EC-007)
                    rows.add(new ClassSubjectCoverageRow(
                            er.subjectId(), er.subjectCode(), er.subjectName(),
                            0, 0, er.source(), er.inherited(),
                            assign != null ? assign.assignmentId() : null,
                            assign != null ? assign.teacherId() : null,
                            teacher != null ? teacher.displayName() : null,
                            assign != null ? "INVALID" : "OPTED_OUT",
                            ev != null ? ev.issues() : List.of()
                    ));
                    if (ev != null && !ev.valid()) {
                        clsInvalid += 0;
                    }
                    continue;
                }

                reqSubjCount++;
                clsRequired += er.weeklyPeriods();
                if (ev == null) {
                    clsUnassigned += er.weeklyPeriods();
                    missSubjCount++;
                    rows.add(new ClassSubjectCoverageRow(
                            er.subjectId(), er.subjectCode(), er.subjectName(),
                            er.weeklyPeriods(), er.doubleBlocks(), er.source(), er.inherited(),
                            null, null, null, "UNASSIGNED", List.of("MISSING_ASSIGNMENT")
                    ));
                    unassignedItems.add(new UnassignedRequirement(
                            cls.classSectionId(), cls.displayName(), cls.standardId(),
                            er.subjectId(), er.subjectCode(), er.subjectName(),
                            er.weeklyPeriods(), er.doubleBlocks()
                    ));
                } else if (ev.valid()) {
                    clsCovered += er.weeklyPeriods();
                    covSubjCount++;
                    rows.add(new ClassSubjectCoverageRow(
                            er.subjectId(), er.subjectCode(), er.subjectName(),
                            er.weeklyPeriods(), er.doubleBlocks(), er.source(), er.inherited(),
                            ev.assignmentId(), ev.teacherId(),
                            teacher != null ? teacher.displayName() : null,
                            "COMPLETE", List.of()
                    ));
                } else {
                    clsInvalid += er.weeklyPeriods();
                    clsUnassigned += er.weeklyPeriods();
                    missSubjCount++;
                    rows.add(new ClassSubjectCoverageRow(
                            er.subjectId(), er.subjectCode(), er.subjectName(),
                            er.weeklyPeriods(), er.doubleBlocks(), er.source(), er.inherited(),
                            ev.assignmentId(), ev.teacherId(),
                            teacher != null ? teacher.displayName() : null,
                            "INVALID", ev.issues()
                    ));
                }
            }

            // Include orphan assignments pointing to removed/deactivated requirements
            boolean hasOrphanInvalid = false;
            for (EvaluatedAssignment ev : invalidByClass.getOrDefault(cls.classSectionId(), List.of())) {
                if (ev.issues().contains("MISSING_CURRICULUM_REQUIREMENT")) {
                    clsInvalid += ev.weeklyPeriods();
                    hasOrphanInvalid = true;
                }
            }

            String status;
            if (clsInvalid > 0 || hasOrphanInvalid) {
                status = "INVALID";
            } else if (clsRequired == 0) {
                status = "NO_DEMAND";
            } else if (clsCovered == clsRequired) {
                status = "COMPLETE";
                fullyCoveredClasses++;
            } else if (clsCovered > 0) {
                status = "PARTIAL";
                partiallyCoveredClasses++;
            } else {
                status = "UNASSIGNED";
                unassignedClasses++;
            }

            schoolRequired += clsRequired;
            schoolCovered += clsCovered;
            schoolUnassigned += clsUnassigned;
            schoolInvalidPeriods += clsInvalid;

            classSummaries.add(new ClassCoverageSummary(
                    cls.classSectionId(), cls.displayName(), cls.standardId(), cls.standardName(),
                    clsRequired, clsCovered, clsUnassigned, clsInvalid,
                    reqSubjCount, covSubjCount, missSubjCount, status, rows
            ));
        }

        // Reconcile per-teacher workloads
        int overloadedTeachers = 0;
        int teachersBelowExactTarget = 0;
        List<TeacherWorkloadReconciliation> teacherReconciliations = new ArrayList<>(allTeachers.size());

        List<TeacherInput> sortedTeachers = new ArrayList<>(allTeachers);
        sortedTeachers.sort(Comparator.comparing(TeacherInput::displayName, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(TeacherInput::teacherId));

        for (TeacherInput t : sortedTeachers) {
            TeacherAccum acc = teacherAccumById.getOrDefault(t.teacherId(), new TeacherAccum());
            int effectiveCap = t.policyConfigured() ? t.effectiveWeeklyUpperBound() : 0;
            int assigned = acc.assignedPeriods;
            int remaining = Math.max(0, effectiveCap - assigned);
            int excess = Math.max(0, assigned - effectiveCap);

            Integer remToExact = null;
            boolean exactUnmet = false;
            boolean overloaded = excess > 0;
            List<String> diagnostics = new ArrayList<>();

            if (!t.active() && assigned > 0) {
                diagnostics.add("INACTIVE_TEACHER_HAS_ASSIGNMENTS");
            }
            if (t.policyConfigured() && !t.teachingEnabled() && assigned > 0) {
                diagnostics.add(t.principalProfile() ? "PRINCIPAL_TEACHING_DISABLED_HAS_ASSIGNMENTS"
                        : "TEACHING_DISABLED_HAS_ASSIGNMENTS");
            }
            if (overloaded) {
                diagnostics.add("WORKLOAD_EXCEEDS_EFFECTIVE_CAPACITY");
            }
            if (t.exactWeeklyTarget() != null && t.policyConfigured() && t.teachingEnabled() && t.active()) {
                remToExact = t.exactWeeklyTarget() - assigned;
                if (assigned > t.exactWeeklyTarget()) {
                    overloaded = true;
                    diagnostics.add("WORKLOAD_EXCEEDS_EXACT_TARGET");
                } else if (assigned < t.exactWeeklyTarget()) {
                    exactUnmet = true;
                    teachersBelowExactTarget++;
                    diagnostics.add("BELOW_EXACT_TARGET");
                }
            }
            if (t.preferredWeeklyTarget() != null && t.policyConfigured() && t.teachingEnabled()) {
                if (assigned > t.preferredWeeklyTarget()) {
                    diagnostics.add("ABOVE_PREFERRED_TARGET");
                } else if (assigned < t.preferredWeeklyTarget()) {
                    diagnostics.add("BELOW_PREFERRED_TARGET");
                }
            }
            if (overloaded) {
                overloadedTeachers++;
            }

            teacherReconciliations.add(new TeacherWorkloadReconciliation(
                    t.teacherId(), t.displayName(), t.teacherCode(),
                    t.principalProfile(), t.active(), t.policyConfigured(), t.teachingEnabled(),
                    t.maxWeeklyPeriods(), t.maxDailyPeriods(),
                    t.exactWeeklyTarget(), t.preferredWeeklyTarget(),
                    effectiveCap, assigned, remaining, excess, remToExact,
                    acc.classes.size(), acc.subjects.size(), acc.assignedDoubles,
                    overloaded, exactUnmet, diagnostics
            ));
        }

        return new SchoolCoverageResult(
                schoolRequired,
                schoolCovered,
                schoolUnassigned,
                schoolInvalidPeriods,
                totalInvalidAssignments,
                fullyCoveredClasses,
                partiallyCoveredClasses,
                unassignedClasses,
                overloadedTeachers,
                teachersBelowExactTarget,
                evaluatedAssignments,
                classSummaries,
                unassignedItems,
                teacherReconciliations
        );
    }

    public static boolean isEligible(
            List<EligibilityInput> eligibilities,
            UUID academicYearId,
            UUID standardId,
            UUID subjectId
    ) {
        for (EligibilityInput e : eligibilities) {
            if (!e.subjectId().equals(subjectId)) {
                continue;
            }
            if (e.standardId() == null && e.academicYearId() == null) {
                return true;
            }
            if (academicYearId.equals(e.academicYearId()) && standardId.equals(e.standardId())) {
                return true;
            }
        }
        return false;
    }

    private static final class TeacherAccum {
        int assignedPeriods = 0;
        int assignedDoubles = 0;
        final Set<UUID> classes = new HashSet<>();
        final Set<UUID> subjects = new HashSet<>();
        final List<EvaluatedAssignment> assignments = new ArrayList<>();
    }

    public record ClassSubjectKey(UUID classSectionId, UUID subjectId) {
    }

    public record ClassInput(
            UUID classSectionId,
            String displayName,
            UUID standardId,
            String standardName,
            boolean standardActive
    ) {
    }

    public record TeacherInput(
            UUID teacherId,
            String displayName,
            String teacherCode,
            boolean principalProfile,
            boolean active,
            boolean policyConfigured,
            boolean teachingEnabled,
            int maxWeeklyPeriods,
            int maxDailyPeriods,
            Integer exactWeeklyTarget,
            Integer preferredWeeklyTarget,
            Integer maxConsecutivePeriods,
            int effectiveWeeklyUpperBound
    ) {
    }

    public record EligibilityInput(UUID teacherId, UUID subjectId, UUID academicYearId, UUID standardId) {
    }

    public record AssignmentInput(
            UUID assignmentId,
            UUID classSectionId,
            UUID subjectId,
            UUID teacherId,
            long versionLock
    ) {
    }

    @FunctionalInterface
    public interface IntersectionProvider {
        AssignmentFeasibilityCalculator.IntersectionResult get(UUID teacherId, UUID classSectionId);
    }

    public record EvaluatedAssignment(
            UUID assignmentId,
            UUID classSectionId,
            UUID subjectId,
            UUID teacherId,
            int weeklyPeriods,
            int doubleBlocks,
            int commonAvailableSlots,
            int commonMaxDisjointDoubleBlocks,
            boolean valid,
            List<String> issues,
            long versionLock
    ) {
    }

    public record ClassSubjectCoverageRow(
            UUID subjectId,
            String subjectCode,
            String subjectName,
            int requiredPeriods,
            int doubleBlocks,
            RequirementScope source,
            boolean inherited,
            UUID assignmentId,
            UUID teacherId,
            String teacherDisplayName,
            String coverageStatus,
            List<String> issues
    ) {
    }

    public record ClassCoverageSummary(
            UUID classSectionId,
            String displayName,
            UUID standardId,
            String standardName,
            int totalRequiredPeriods,
            int coveredPeriods,
            int unassignedPeriods,
            int invalidAssignmentPeriods,
            int requiredSubjectCount,
            int coveredSubjectCount,
            int missingSubjectCount,
            String coverageStatus,
            List<ClassSubjectCoverageRow> subjects
    ) {
    }

    public record UnassignedRequirement(
            UUID classSectionId,
            String classDisplayName,
            UUID standardId,
            UUID subjectId,
            String subjectCode,
            String subjectName,
            int requiredPeriods,
            int doubleBlocks
    ) {
    }

    public record TeacherWorkloadReconciliation(
            UUID teacherId,
            String displayName,
            String teacherCode,
            boolean principalProfile,
            boolean active,
            boolean policyConfigured,
            boolean teachingEnabled,
            int maxWeeklyPeriods,
            int maxDailyPeriods,
            Integer exactWeeklyTarget,
            Integer preferredWeeklyTarget,
            int effectiveWeeklyUpperBound,
            int assignedWeeklyPeriods,
            int remainingAssignableCapacity,
            int excessAssignedDemand,
            Integer remainingToExactTarget,
            int assignedClassCount,
            int assignedSubjectCount,
            int assignedDoubleBlocks,
            boolean overloaded,
            boolean exactTargetUnmet,
            List<String> diagnostics
    ) {
    }

    public record SchoolCoverageResult(
            int totalRequiredPeriods,
            int totalValidAssignedPeriods,
            int totalUnassignedPeriods,
            int totalInvalidAssignmentPeriods,
            int invalidAssignmentCount,
            int fullyCoveredClasses,
            int partiallyCoveredClasses,
            int unassignedClasses,
            int overloadedTeacherCount,
            int teachersBelowExactTargetCount,
            List<EvaluatedAssignment> evaluatedAssignments,
            List<ClassCoverageSummary> classSummaries,
            List<UnassignedRequirement> unassignedRequirements,
            List<TeacherWorkloadReconciliation> teacherReconciliations
    ) {
    }
}
