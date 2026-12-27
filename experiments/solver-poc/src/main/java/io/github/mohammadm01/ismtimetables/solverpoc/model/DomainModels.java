package io.github.mohammadm01.ismtimetables.solverpoc.model;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Framework-independent immutable Java 21 scheduling domain records for the Phase 7 PoC.
 * Zero imports from Spring, JPA, HTTP, PostgreSQL, or Google OR-Tools.
 */
public final class DomainModels {

    private DomainModels() {}

    public enum SlotType { TEACHING, RECESS, LUNCH, ASSEMBLY }

    public enum ViolationSeverity { ERROR, WARNING }

    public enum OutcomeStatus {
        OPTIMAL,
        FEASIBLE,
        TIMED_OUT_WITH_INCUMBENT,
        TIMED_OUT_NO_SOLUTION,
        INFEASIBLE,
        MODEL_INVALID,
        UNKNOWN,
        CANCELLED,
        SOLVER_ERROR,
        VALIDATION_FAILED
    }

    public record TeacherWorkload(
        int maxDailyPeriods,
        int maxWeeklyPeriods,
        Integer minFreeTeachingPerDay,
        Integer maxConsecutivePeriods,
        boolean principalProfile
    ) {}

    public record Teacher(
        String id,
        String displayName,
        TeacherWorkload workload,
        Set<String> unavailableSlotIds,
        Set<String> preferredSlotIds
    ) {
        public Teacher {
            Objects.requireNonNull(id, "teacher id");
            Objects.requireNonNull(displayName, "displayName");
            Objects.requireNonNull(workload, "workload");
            unavailableSlotIds = Set.copyOf(unavailableSlotIds);
            preferredSlotIds = Set.copyOf(preferredSlotIds);
        }
    }

    public record ClassSection(
        String id,
        String standardCode,
        String displayName,
        Set<String> blockedSlotIds
    ) {
        public ClassSection {
            Objects.requireNonNull(id, "class id");
            Objects.requireNonNull(standardCode, "standardCode");
            Objects.requireNonNull(displayName, "displayName");
            blockedSlotIds = Set.copyOf(blockedSlotIds);
        }
    }

    public record Subject(
        String id,
        String code,
        String name
    ) {}

    public record TimeSlot(
        String id,
        int dayOfWeek,
        int sequenceNo,
        Integer teachingSequenceNo,
        int breakGroupNo,
        SlotType slotType,
        String label
    ) {
        public boolean isTeaching() {
            return slotType == SlotType.TEACHING;
        }
    }

    public record LessonBlock(int durationPeriods, int count) {
        public int totalPeriods() {
            return durationPeriods * count;
        }
    }

    public record TeachingAssignment(
        String id,
        String classSectionId,
        String subjectId,
        String teacherId,
        int weeklyPeriods,
        List<LessonBlock> blocks
    ) {
        public TeachingAssignment {
            Objects.requireNonNull(id, "assignment id");
            Objects.requireNonNull(classSectionId, "classSectionId");
            Objects.requireNonNull(subjectId, "subjectId");
            Objects.requireNonNull(teacherId, "teacherId");
            blocks = List.copyOf(blocks);
        }
    }

    public record LockedLesson(
        String id,
        String assignmentId,
        String startSlotId,
        int durationPeriods
    ) {}

    public record SoftWeights(
        int dailyWorkloadImbalance,
        int subjectSameDayRepeat,
        int teacherIdleGap,
        int teacherNonPreferredSlot
    ) {
        public static SoftWeights feasibilityOnly() {
            return new SoftWeights(0, 0, 0, 0);
        }

        public static SoftWeights balancedDefaults() {
            return new SoftWeights(3, 5, 4, 1);
        }

        public boolean isOptimizationEnabled() {
            return dailyWorkloadImbalance > 0
                || subjectSameDayRepeat > 0
                || teacherIdleGap > 0
                || teacherNonPreferredSlot > 0;
        }
    }

    public record SchedulingProblem(
        String name,
        List<TimeSlot> timeSlots,
        List<Teacher> teachers,
        List<ClassSection> classSections,
        List<Subject> subjects,
        List<TeachingAssignment> assignments,
        List<LockedLesson> lockedLessons,
        SoftWeights softWeights,
        boolean breakResetsConsecutive
    ) {
        public SchedulingProblem {
            Objects.requireNonNull(name, "name");
            timeSlots = List.copyOf(timeSlots);
            teachers = List.copyOf(teachers);
            classSections = List.copyOf(classSections);
            subjects = List.copyOf(subjects);
            assignments = List.copyOf(assignments);
            lockedLessons = List.copyOf(lockedLessons);
            softWeights = Objects.requireNonNull(softWeights, "softWeights");
        }
    }

    public record SolverOptions(
        Duration maxWallTime,
        int numSearchWorkers,
        int requestedAlternatives,
        int minDiversityPlacements,
        Long randomSeed
    ) {
        public SolverOptions {
            Objects.requireNonNull(maxWallTime, "maxWallTime");
            if (maxWallTime.isNegative() || maxWallTime.isZero()) {
                throw new IllegalArgumentException("maxWallTime must be positive");
            }
            if (numSearchWorkers < 1) {
                throw new IllegalArgumentException("numSearchWorkers must be >= 1");
            }
            if (requestedAlternatives < 1) {
                throw new IllegalArgumentException("requestedAlternatives must be >= 1");
            }
            if (minDiversityPlacements < 0) {
                throw new IllegalArgumentException("minDiversityPlacements must be >= 0");
            }
        }

        public static SolverOptions defaults(Duration maxWallTime, int workers) {
            return new SolverOptions(maxWallTime, workers, 1, 2, 42L);
        }
    }

    public record ScheduledLesson(
        String assignmentId,
        String classSectionId,
        String subjectId,
        String teacherId,
        int durationPeriods,
        List<String> occupiedSlotIds,
        boolean locked
    ) {
        public ScheduledLesson {
            occupiedSlotIds = List.copyOf(occupiedSlotIds);
        }
    }

    public record SolutionScore(
        long totalPenalty,
        Map<String, Long> penaltyBreakdown
    ) {
        public SolutionScore {
            penaltyBreakdown = Map.copyOf(penaltyBreakdown);
        }
    }

    public record SchedulingCandidate(
        int rank,
        List<ScheduledLesson> lessons,
        SolutionScore score,
        String rawSolverStatus,
        long objectiveValue,
        double bestBound,
        long branches,
        long conflicts
    ) {
        public SchedulingCandidate {
            lessons = List.copyOf(lessons);
        }
    }

    public record ConstraintViolation(
        String code,
        String productionConstraintRef,
        ViolationSeverity severity,
        String entityRef,
        String message
    ) {}

    public record ValidationResult(
        boolean valid,
        List<ConstraintViolation> violations
    ) {
        public ValidationResult {
            violations = List.copyOf(violations);
        }

        public static ValidationResult fromViolations(List<ConstraintViolation> list) {
            boolean hasErrors = list.stream().anyMatch(v -> v.severity() == ViolationSeverity.ERROR);
            return new ValidationResult(!hasErrors, list);
        }
    }

    public record SolveMetrics(
        int decisionVariables,
        int auxiliaryVariables,
        int constraints,
        double nativeInitMs,
        double modelBuildMs,
        double solveMs,
        double extractionMs,
        double validationMs,
        double totalMs,
        long branches,
        long conflicts,
        long jvmHeapUsedBytes,
        long jvmHeapTotalBytes,
        int workers
    ) {}

    public record SolveOutcome(
        OutcomeStatus status,
        String rawSolverStatus,
        String stopReason,
        List<SchedulingCandidate> candidates,
        List<ConstraintViolation> diagnostics,
        SolveMetrics metrics,
        String message
    ) {
        public SolveOutcome {
            candidates = List.copyOf(candidates);
            diagnostics = List.copyOf(diagnostics);
        }

        public boolean hasValidCandidate() {
            return !candidates.isEmpty() && (
                status == OutcomeStatus.OPTIMAL
                || status == OutcomeStatus.FEASIBLE
                || status == OutcomeStatus.TIMED_OUT_WITH_INCUMBENT
            );
        }
    }

    /** Read-only cancellation view observed by the scheduling engine. */
    @FunctionalInterface
    public interface CancellationToken {
        boolean isCancelled();

        static CancellationToken none() {
            return () -> false;
        }
    }

    /** Authorized cancellation controller owned strictly by caller/orchestration. */
    public static final class CancellationSource {
        private final AtomicBoolean cancelled = new AtomicBoolean(false);
        private volatile Runnable onCancelHook = () -> {};

        public void requestCancel() {
            if (cancelled.compareAndSet(false, true)) {
                onCancelHook.run();
            }
        }

        public boolean isCancellationRequested() {
            return cancelled.get();
        }

        public void registerStopHook(Runnable hook) {
            Objects.requireNonNull(hook, "hook");
            this.onCancelHook = hook;
            if (cancelled.get()) {
                hook.run();
            }
        }

        public void clearStopHook() {
            this.onCancelHook = () -> {};
        }

        public CancellationToken token() {
            return cancelled::get;
        }
    }

    public interface SchedulingEngine {
        SolveOutcome solve(SchedulingProblem problem, SolverOptions options, CancellationToken cancellationToken);
    }

    public interface ScheduleValidator {
        ValidationResult validate(SchedulingProblem problem, SchedulingCandidate candidate);
    }
}
