package io.github.mohammadm01.ismtimetables.solverpoc.solver;

import com.google.ortools.sat.*;
import io.github.mohammadm01.ismtimetables.solverpoc.model.DomainModels.*;
import io.github.mohammadm01.ismtimetables.solverpoc.validation.IndependentScheduleValidator;
import io.github.mohammadm01.ismtimetables.solverpoc.validation.PreGenerationValidator;

import java.util.*;

/**
 * Sparse block-start CP-SAT scheduling engine adapter for the Phase 7 PoC.
 *
 * Decision variables:
 *   x[a, d, s] in {0, 1} — assignment `a` starts a contiguous block of duration `d` at valid slot `s`.
 *   Impossible placements (breaks, day-crossing, teacher unavailable, class blocked) are pruned BEFORE
 *   creating any variable. Repeated identical single/double blocks share one variable set per (a, d)
 *   to eliminate symmetric occurrence-ID permutations.
 */
public final class CpSatSchedulingEngine implements SchedulingEngine {

    private final PreGenerationValidator preValidator = new PreGenerationValidator();
    private final IndependentScheduleValidator independentValidator = new IndependentScheduleValidator();

    private record PlacementKey(String assignmentId, int duration, String startSlotId) {}

    private record PlacementVar(
        PlacementKey key,
        TeachingAssignment assignment,
        List<TimeSlot> span,
        BoolVar var
    ) {}

    @Override
    public SolveOutcome solve(
        SchedulingProblem problem,
        SolverOptions options,
        CancellationToken cancellationToken
    ) {
        return solveWithHint(problem, options, cancellationToken, null, null);
    }

    /**
     * Extended solve supporting optional Stage 1 warm-start hints (NOT mandatory pins!)
     * and optional upper bound on the exact integer objective.
     */
    public SolveOutcome solveWithHint(
        SchedulingProblem problem,
        SolverOptions options,
        CancellationToken cancellationToken,
        SchedulingCandidate hintCandidate,
        Long objectiveUpperBound
    ) {
        long overallStart = System.nanoTime();
        Runtime rt = Runtime.getRuntime();

        if (cancellationToken.isCancelled()) {
            return new SolveOutcome(
                OutcomeStatus.CANCELLED, "NOT_STARTED", "CANCEL_PRE_START",
                List.of(), List.of(),
                new SolveMetrics(0, 0, 0, 0, 0, 0, 0, 0, elapsedMs(overallStart),
                    0, 0, rt.totalMemory() - rt.freeMemory(), rt.totalMemory(), options.numSearchWorkers()),
                "Cancelled before solving began"
            );
        }

        // Pre-validation (necessary conditions; fast fail)
        ValidationResult preCheck = preValidator.validate(problem);
        if (!preCheck.valid()) {
            return new SolveOutcome(
                OutcomeStatus.VALIDATION_FAILED, "PRE_VALIDATION_FAILED", "VALIDATION_FAILED",
                List.of(), preCheck.violations(),
                new SolveMetrics(0, 0, 0, 0, 0, 0, 0, elapsedMs(overallStart), elapsedMs(overallStart),
                    0, 0, rt.totalMemory() - rt.freeMemory(), rt.totalMemory(), options.numSearchWorkers()),
                "Pre-generation validation rejected input (" + preCheck.violations().size() + " violation(s))"
            );
        }

        double nativeInitMs;
        try {
            nativeInitMs = CpSatSmokeTest.ensureNativeLoaded();
        } catch (UnsatisfiedLinkError | RuntimeException ex) {
            return new SolveOutcome(
                OutcomeStatus.SOLVER_ERROR, "NATIVE_LOAD_ERROR", "ERROR",
                List.of(),
                List.of(new ConstraintViolation("NATIVE_LIBRARY_ERROR", "ENV", ViolationSeverity.ERROR,
                    "ortools", ex.getMessage())),
                new SolveMetrics(0, 0, 0, 0, 0, 0, 0, 0, elapsedMs(overallStart),
                    0, 0, rt.totalMemory() - rt.freeMemory(), rt.totalMemory(), options.numSearchWorkers()),
                "Native OR-Tools library initialization failed: " + ex.getMessage()
            );
        }

        long deadlineNanos = overallStart + options.maxWallTime().toNanos();
        List<SchedulingCandidate> accepted = new ArrayList<>();
        List<Set<String>> priorCanonicalSets = new ArrayList<>();

        int totalDecisionVars = 0;
        int totalAuxVars = 0;
        int totalConstraints = 0;
        double totalBuildMs = 0;
        double totalSolveMs = 0;
        double totalExtractMs = 0;
        double totalValidateMs = 0;
        long totalBranches = 0;
        long totalConflicts = 0;
        CpSolverStatus lastRawStatus = CpSolverStatus.UNKNOWN;
        String stopReason = "NATURAL_COMPLETION";

        for (int attempt = 1; attempt <= options.requestedAlternatives(); attempt++) {
            if (cancellationToken.isCancelled()) {
                stopReason = "CANCEL_SIGNALLED";
                break;
            }
            long remainingNanos = deadlineNanos - System.nanoTime();
            if (remainingNanos <= 0) {
                stopReason = "TIME_LIMIT_REACHED";
                break;
            }

            long buildStart = System.nanoTime();
            BuiltModel built = buildModel(problem, priorCanonicalSets, options.minDiversityPlacements(),
                hintCandidate, objectiveUpperBound);
            totalBuildMs += elapsedMs(buildStart);
            totalDecisionVars = built.decisionVarCount;
            totalAuxVars = built.auxVarCount;
            totalConstraints = built.constraintCount;

            if (built.emptyDomainReason != null) {
                lastRawStatus = CpSolverStatus.INFEASIBLE;
                stopReason = "NATURAL_COMPLETION";
                if (accepted.isEmpty()) {
                    return new SolveOutcome(
                        OutcomeStatus.INFEASIBLE, "INFEASIBLE", stopReason,
                        List.of(),
                        List.of(new ConstraintViolation("EMPTY_DOMAIN", "CON-H13", ViolationSeverity.ERROR,
                            built.emptyDomainEntity, built.emptyDomainReason)),
                        new SolveMetrics(totalDecisionVars, totalAuxVars, totalConstraints,
                            nativeInitMs, totalBuildMs, totalSolveMs, totalExtractMs, totalValidateMs,
                            elapsedMs(overallStart), totalBranches, totalConflicts,
                            rt.totalMemory() - rt.freeMemory(), rt.totalMemory(), options.numSearchWorkers()),
                        built.emptyDomainReason
                    );
                }
                break;
            }

            // Wire read-only CancellationToken -> CpSolver.stopSearch() via a short-lived daemon watcher
            // so cancellation stops native search EVEN BEFORE the first solution is discovered.
            CpSolver solver = new CpSolver();
            double remainingSec = Math.max(0.05, remainingNanos / 1_000_000_000.0);
            solver.getParameters().setMaxTimeInSeconds(remainingSec);
            solver.getParameters().setNumSearchWorkers(options.numSearchWorkers());
            if (options.randomSeed() != null) {
                solver.getParameters().setRandomSeed((int) (options.randomSeed() + attempt - 1));
            }
            solver.getParameters().setLogSearchProgress(false);

            final List<PlacementVar> pvRef = built.placementVars;
            long solveStart = System.nanoTime();
            java.util.concurrent.atomic.AtomicBoolean solveFinished = new java.util.concurrent.atomic.AtomicBoolean(false);
            java.util.concurrent.atomic.AtomicBoolean stopTriggered = new java.util.concurrent.atomic.AtomicBoolean(false);
            Thread cancelWatcher = new Thread(() -> {
                while (!solveFinished.get()) {
                    if (cancellationToken.isCancelled()) {
                        if (stopTriggered.compareAndSet(false, true)) {
                            solver.stopSearch();
                        }
                        return;
                    }
                    try {
                        Thread.sleep(20);
                    } catch (InterruptedException ignored) {
                        return;
                    }
                }
            }, "cpsat-cancel-watcher");
            cancelWatcher.setDaemon(true);
            cancelWatcher.start();

            CpSolverStatus status;
            try {
                CancelCallback cb = new CancelCallback(cancellationToken, solver);
                status = solver.solve(built.model, cb);
            } finally {
                solveFinished.set(true);
                cancelWatcher.interrupt();
                try {
                    cancelWatcher.join(1000);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                }
            }
            double solveMs = elapsedMs(solveStart);
            totalSolveMs += solveMs;
            lastRawStatus = status;
            totalBranches += solver.numBranches();
            totalConflicts += solver.numConflicts();

            if (cancellationToken.isCancelled()) {
                stopReason = "CANCEL_SIGNALLED";
                // Never emit a newly-discovered candidate as publishable once cancelled.
                if (accepted.isEmpty()) {
                    return new SolveOutcome(
                        OutcomeStatus.CANCELLED, status.name(), stopReason,
                        List.of(), List.of(),
                        new SolveMetrics(totalDecisionVars, totalAuxVars, totalConstraints,
                            nativeInitMs, totalBuildMs, totalSolveMs, totalExtractMs, totalValidateMs,
                            elapsedMs(overallStart), totalBranches, totalConflicts,
                            rt.totalMemory() - rt.freeMemory(), rt.totalMemory(), options.numSearchWorkers()),
                        "Cancelled during solver execution"
                    );
                }
                break;
            }

            if (status == CpSolverStatus.OPTIMAL || status == CpSolverStatus.FEASIBLE) {
                long extStart = System.nanoTime();
                List<ScheduledLesson> lessons = extractLessons(solver, pvRef, problem.lockedLessons());
                SolutionScore score = computeIndependentScore(problem, lessons);
                SchedulingCandidate cand = new SchedulingCandidate(
                    accepted.size() + 1,
                    lessons,
                    score,
                    status.name(),
                    Math.round(solver.objectiveValue()),
                    solver.bestObjectiveBound(),
                    solver.numBranches(),
                    solver.numConflicts()
                );
                totalExtractMs += elapsedMs(extStart);

                long valStart = System.nanoTime();
                ValidationResult vr = independentValidator.validate(problem, cand);
                totalValidateMs += elapsedMs(valStart);
                if (!vr.valid()) {
                    return new SolveOutcome(
                        OutcomeStatus.SOLVER_ERROR, "INDEPENDENT_VALIDATION_FAILED", "ERROR",
                        List.of(), vr.violations(),
                        new SolveMetrics(totalDecisionVars, totalAuxVars, totalConstraints,
                            nativeInitMs, totalBuildMs, totalSolveMs, totalExtractMs, totalValidateMs,
                            elapsedMs(overallStart), totalBranches, totalConflicts,
                            rt.totalMemory() - rt.freeMemory(), rt.totalMemory(), options.numSearchWorkers()),
                        "Independent validator rejected solver output (" + vr.violations().size() + " violation(s))"
                    );
                }
                accepted.add(cand);
                priorCanonicalSets.add(toCanonicalPlacements(lessons));

                if (options.requestedAlternatives() == 1) {
                    stopReason = (System.nanoTime() >= deadlineNanos && status != CpSolverStatus.OPTIMAL)
                        ? "TIME_LIMIT_REACHED"
                        : "NATURAL_COMPLETION";
                    break;
                }
            } else if (status == CpSolverStatus.INFEASIBLE) {
                stopReason = "NATURAL_COMPLETION";
                break;
            } else if (status == CpSolverStatus.MODEL_INVALID) {
                stopReason = "ERROR";
                return new SolveOutcome(
                    OutcomeStatus.MODEL_INVALID, status.name(), stopReason,
                    List.of(),
                    List.of(new ConstraintViolation("MODEL_INVALID", "SOLVER", ViolationSeverity.ERROR,
                        "CpModel", solver.solutionInfo())),
                    new SolveMetrics(totalDecisionVars, totalAuxVars, totalConstraints,
                        nativeInitMs, totalBuildMs, totalSolveMs, totalExtractMs, totalValidateMs,
                        elapsedMs(overallStart), totalBranches, totalConflicts,
                        rt.totalMemory() - rt.freeMemory(), rt.totalMemory(), options.numSearchWorkers()),
                    "CP-SAT reported MODEL_INVALID"
                );
            } else {
                // UNKNOWN
                stopReason = (System.nanoTime() >= deadlineNanos || solveMs >= remainingSec * 900.0)
                    ? "TIME_LIMIT_REACHED"
                    : "UNKNOWN";
                break;
            }
        }

        SolveMetrics metrics = new SolveMetrics(
            totalDecisionVars, totalAuxVars, totalConstraints,
            nativeInitMs, totalBuildMs, totalSolveMs, totalExtractMs, totalValidateMs,
            elapsedMs(overallStart), totalBranches, totalConflicts,
            rt.totalMemory() - rt.freeMemory(), rt.totalMemory(), options.numSearchWorkers()
        );

        if (!accepted.isEmpty()) {
            OutcomeStatus outcomeStatus;
            if ("TIME_LIMIT_REACHED".equals(stopReason)
                || (lastRawStatus == CpSolverStatus.FEASIBLE && accepted.size() < options.requestedAlternatives())
                || (lastRawStatus == CpSolverStatus.UNKNOWN)) {
                outcomeStatus = (lastRawStatus == CpSolverStatus.OPTIMAL && accepted.size() == options.requestedAlternatives())
                    ? OutcomeStatus.OPTIMAL
                    : OutcomeStatus.TIMED_OUT_WITH_INCUMBENT;
                if (options.requestedAlternatives() == 1 && !"TIME_LIMIT_REACHED".equals(stopReason)) {
                    outcomeStatus = OutcomeStatus.FEASIBLE;
                }
            } else if (accepted.size() == 1 && lastRawStatus == CpSolverStatus.OPTIMAL && options.requestedAlternatives() == 1) {
                outcomeStatus = OutcomeStatus.OPTIMAL;
            } else {
                outcomeStatus = (lastRawStatus == CpSolverStatus.OPTIMAL) ? OutcomeStatus.OPTIMAL : OutcomeStatus.FEASIBLE;
            }
            // Clarify message honestly when fewer alternatives were found
            String msg = accepted.size() < options.requestedAlternatives()
                ? "Found " + accepted.size() + " valid distinct candidate(s) (requested "
                    + options.requestedAlternatives() + "; stop=" + stopReason + ", lastRaw=" + lastRawStatus + ")"
                : "Found " + accepted.size() + " valid candidate(s)";
            return new SolveOutcome(outcomeStatus, lastRawStatus.name(), stopReason, accepted, List.of(), metrics, msg);
        }

        if (lastRawStatus == CpSolverStatus.INFEASIBLE) {
            return new SolveOutcome(OutcomeStatus.INFEASIBLE, "INFEASIBLE", stopReason,
                List.of(), List.of(), metrics, "Solver proved no feasible timetable satisfies all hard constraints");
        }
        if ("CANCEL_SIGNALLED".equals(stopReason)) {
            return new SolveOutcome(OutcomeStatus.CANCELLED, lastRawStatus.name(), stopReason,
                List.of(), List.of(), metrics, "Cancelled before candidate completed");
        }
        if ("TIME_LIMIT_REACHED".equals(stopReason)) {
            return new SolveOutcome(OutcomeStatus.TIMED_OUT_NO_SOLUTION, lastRawStatus.name(), stopReason,
                List.of(), List.of(), metrics, "Time budget elapsed without finding a feasible timetable (NOT proof of infeasibility)");
        }
        return new SolveOutcome(OutcomeStatus.UNKNOWN, lastRawStatus.name(), stopReason,
            List.of(), List.of(), metrics, "Solver stopped with status " + lastRawStatus);
    }

    /** Returns canonical placement keys based on (class, subject, teacher, slot) — NEVER occurrence IDs! */
    public static Set<String> toCanonicalPlacements(List<ScheduledLesson> lessons) {
        Set<String> set = new HashSet<>();
        for (ScheduledLesson l : lessons) {
            for (String sid : l.occupiedSlotIds()) {
                set.add(l.classSectionId() + "|" + l.subjectId() + "|" + l.teacherId() + "|" + sid);
            }
        }
        return set;
    }

    /** Symmetric difference count between two candidates over canonical placements. */
    public static int measurePlacementDifference(SchedulingCandidate a, SchedulingCandidate b) {
        Set<String> sa = toCanonicalPlacements(a.lessons());
        Set<String> sb = toCanonicalPlacements(b.lessons());
        int diff = 0;
        for (String x : sa) if (!sb.contains(x)) diff++;
        for (String x : sb) if (!sa.contains(x)) diff++;
        return diff;
    }

    private static final class CancelCallback extends CpSolverSolutionCallback {
        private final CancellationToken token;
        private final CpSolver solver;

        CancelCallback(CancellationToken token, CpSolver solver) {
            this.token = token;
            this.solver = solver;
        }

        @Override
        public void onSolutionCallback() {
            if (token.isCancelled()) {
                solver.stopSearch();
                stopSearch();
            }
        }
    }

    private static final class BuiltModel {
        final CpModel model = new CpModel();
        final List<PlacementVar> placementVars = new ArrayList<>();
        int decisionVarCount;
        int auxVarCount;
        int constraintCount;
        String emptyDomainEntity;
        String emptyDomainReason;
    }

    private BuiltModel buildModel(
        SchedulingProblem problem,
        List<Set<String>> priorCanonicalSets,
        int minDiversityPlacements,
        SchedulingCandidate hintCandidate,
        Long objectiveUpperBound
    ) {
        BuiltModel bm = new BuiltModel();
        CpModel model = bm.model;

        Map<Integer, List<TimeSlot>> teachingByDay = new TreeMap<>();
        List<TimeSlot> allTeaching = new ArrayList<>();
        for (TimeSlot ts : problem.timeSlots()) {
            if (ts.isTeaching()) {
                allTeaching.add(ts);
                teachingByDay.computeIfAbsent(ts.dayOfWeek(), k -> new ArrayList<>()).add(ts);
            }
        }
        teachingByDay.values().forEach(l -> l.sort(Comparator.comparingInt(TimeSlot::sequenceNo)));

        Map<String, Teacher> teachersById = new HashMap<>();
        problem.teachers().forEach(t -> teachersById.put(t.id(), t));
        Map<String, ClassSection> classesById = new HashMap<>();
        problem.classSections().forEach(c -> classesById.put(c.id(), c));

        // Index locked lessons for fast pin lookup
        Map<String, Integer> lockCountByPlacementKey = new HashMap<>();
        for (LockedLesson lock : problem.lockedLessons()) {
            String k = lock.assignmentId() + "|" + lock.durationPeriods() + "|" + lock.startSlotId();
            lockCountByPlacementKey.merge(k, 1, Integer::sum);
        }

        // Indexing structures for constraints
        Map<String, List<BoolVar>> teacherSlotOcc = new HashMap<>();
        Map<String, List<BoolVar>> classSlotOcc = new HashMap<>();
        Map<String, List<BoolVar>> teacherDayOcc = new HashMap<>();
        Map<String, List<BoolVar>> classSubjectDayOcc = new HashMap<>();
        Map<String, Map<String, List<BoolVar>>> teacherSlotMap = new HashMap<>(); // teacherId -> slotId -> vars

        for (TeachingAssignment a : problem.assignments()) {
            Teacher teacher = teachersById.get(a.teacherId());
            ClassSection cls = classesById.get(a.classSectionId());

            for (LessonBlock block : a.blocks()) {
                int dur = block.durationPeriods();
                List<BoolVar> blockVars = new ArrayList<>();
                for (Map.Entry<Integer, List<TimeSlot>> dayEntry : teachingByDay.entrySet()) {
                    List<TimeSlot> daySlots = dayEntry.getValue();
                    for (TimeSlot start : daySlots) {
                        List<TimeSlot> span = PreGenerationValidator.resolveContiguousSpan(daySlots, start, dur);
                        if (span.size() != dur) {
                            continue;
                        }
                        boolean blocked = span.stream().anyMatch(
                            s -> cls.blockedSlotIds().contains(s.id()) || teacher.unavailableSlotIds().contains(s.id()));
                        if (blocked) {
                            continue;
                        }
                        PlacementKey pk = new PlacementKey(a.id(), dur, start.id());
                        BoolVar x = model.newBoolVar("x_" + a.id() + "_d" + dur + "_" + start.id());
                        bm.decisionVarCount++;
                        bm.placementVars.add(new PlacementVar(pk, a, span, x));
                        blockVars.add(x);

                        for (TimeSlot occ : span) {
                            teacherSlotOcc.computeIfAbsent(a.teacherId() + "|" + occ.id(), k -> new ArrayList<>()).add(x);
                            classSlotOcc.computeIfAbsent(a.classSectionId() + "|" + occ.id(), k -> new ArrayList<>()).add(x);
                            teacherDayOcc.computeIfAbsent(a.teacherId() + "|" + occ.dayOfWeek(), k -> new ArrayList<>()).add(x);
                            classSubjectDayOcc.computeIfAbsent(
                                a.classSectionId() + "|" + a.subjectId() + "|" + occ.dayOfWeek(),
                                k -> new ArrayList<>()).add(x);
                            teacherSlotMap
                                .computeIfAbsent(a.teacherId(), k -> new HashMap<>())
                                .computeIfAbsent(occ.id(), k -> new ArrayList<>())
                                .add(x);
                        }

                        // HC-POC-13: Locked lesson pinned to 1
                        String lockKey = a.id() + "|" + dur + "|" + start.id();
                        if (lockCountByPlacementKey.containsKey(lockKey)) {
                            model.addEquality(x, 1);
                            bm.constraintCount++;
                        }
                    }
                }

                if (blockVars.size() < block.count()) {
                    bm.emptyDomainEntity = a.id();
                    bm.emptyDomainReason = "Assignment " + a.id() + " needs " + block.count()
                        + " block(s) of duration " + dur + " but only " + blockVars.size() + " valid start slot(s) exist";
                    return bm;
                }
                // HC-POC-03 & HC-POC-08: Exact block count (sum == block.count)
                model.addEquality(LinearExpr.sum(blockVars.toArray(new Literal[0])), block.count());
                bm.constraintCount++;
            }
        }

        // HC-POC-01: Teacher collisions (at most 1 lesson per teacher-slot)
        for (List<BoolVar> vars : teacherSlotOcc.values()) {
            if (vars.size() > 1) {
                model.addAtMostOne(vars.toArray(new Literal[0]));
                bm.constraintCount++;
            }
        }

        // HC-POC-02: Class collisions (at most 1 lesson per class-slot)
        for (List<BoolVar> vars : classSlotOcc.values()) {
            if (vars.size() > 1) {
                model.addAtMostOne(vars.toArray(new Literal[0]));
                bm.constraintCount++;
            }
        }

        // Soft objective accumulators
        LinearExprBuilder objective = LinearExpr.newBuilder();
        SoftWeights weights = problem.softWeights();

        // Teacher workload constraints (HC-POC-04, 05, 06, 11, 12) + soft daily balance & idle gaps
        for (Teacher t : problem.teachers()) {
            TeacherWorkload w = t.workload();
            Map<String, List<BoolVar>> slotVarsById = teacherSlotMap.getOrDefault(t.id(), Map.of());

            // HC-POC-05 & 06: Weekly max
            List<BoolVar> allTeacherOcc = new ArrayList<>();
            for (List<BoolVar> lv : slotVarsById.values()) allTeacherOcc.addAll(lv);
            if (!allTeacherOcc.isEmpty()) {
                model.addLessOrEqual(LinearExpr.sum(allTeacherOcc.toArray(new Literal[0])), w.maxWeeklyPeriods());
                bm.constraintCount++;
            }

            List<IntVar> dailyLoads = new ArrayList<>();
            for (Map.Entry<Integer, List<TimeSlot>> dayEntry : teachingByDay.entrySet()) {
                int day = dayEntry.getKey();
                List<TimeSlot> daySlots = dayEntry.getValue();
                List<BoolVar> dayVars = teacherDayOcc.getOrDefault(t.id() + "|" + day, List.of());

                // HC-POC-04: Daily max (and HC-POC-11: min free teaching periods excludes breaks)
                int effectiveDayCap = w.maxDailyPeriods();
                if (w.minFreeTeachingPerDay() != null) {
                    effectiveDayCap = Math.min(effectiveDayCap, Math.max(0, daySlots.size() - w.minFreeTeachingPerDay()));
                }
                if (!dayVars.isEmpty()) {
                    model.addLessOrEqual(LinearExpr.sum(dayVars.toArray(new Literal[0])), effectiveDayCap);
                    bm.constraintCount++;
                }

                // Per-slot busy booleans needed for consecutive limits and/or idle gaps
                boolean needSlotBusy = (w.maxConsecutivePeriods() != null) || weights.teacherIdleGap() > 0;
                List<BoolVar> busyPerSlot = new ArrayList<>();
                if (needSlotBusy) {
                    for (TimeSlot ts : daySlots) {
                        List<BoolVar> occAtTs = slotVarsById.getOrDefault(ts.id(), List.of());
                        BoolVar busy = model.newBoolVar("busy_" + t.id() + "_" + ts.id());
                        bm.auxVarCount++;
                        if (occAtTs.isEmpty()) {
                            model.addEquality(busy, 0);
                        } else {
                            model.addEquality(LinearExpr.sum(occAtTs.toArray(new Literal[0])), busy);
                        }
                        bm.constraintCount++;
                        busyPerSlot.add(busy);
                    }
                }

                // HC-POC-12: Max consecutive teaching periods (sliding window inside contiguous segment)
                if (w.maxConsecutivePeriods() != null) {
                    int maxC = w.maxConsecutivePeriods();
                    List<List<BoolVar>> segments = new ArrayList<>();
                    if (problem.breakResetsConsecutive()) {
                        int prevGrp = -1;
                        for (int i = 0; i < daySlots.size(); i++) {
                            int grp = daySlots.get(i).breakGroupNo();
                            if (grp != prevGrp) {
                                segments.add(new ArrayList<>());
                                prevGrp = grp;
                            }
                            segments.getLast().add(busyPerSlot.get(i));
                        }
                    } else {
                        segments.add(busyPerSlot);
                    }
                    for (List<BoolVar> seg : segments) {
                        for (int i = 0; i + maxC < seg.size(); i++) {
                            Literal[] win = seg.subList(i, i + maxC + 1).toArray(new Literal[0]);
                            model.addLessOrEqual(LinearExpr.sum(win), maxC);
                            bm.constraintCount++;
                        }
                    }
                }

                // Soft 1: Daily workload imbalance (minimize max daily load - min daily load across days)
                if (weights.dailyWorkloadImbalance() > 0) {
                    IntVar dLoad = model.newIntVar(0, Math.max(0, effectiveDayCap), "dl_" + t.id() + "_" + day);
                    bm.auxVarCount++;
                    if (dayVars.isEmpty()) {
                        model.addEquality(dLoad, 0);
                    } else {
                        model.addEquality(LinearExpr.sum(dayVars.toArray(new Literal[0])), dLoad);
                    }
                    bm.constraintCount++;
                    dailyLoads.add(dLoad);
                }

                // Soft 3: Teacher internal idle gap penalty (taught before AND after while free at i)
                if (weights.teacherIdleGap() > 0 && busyPerSlot.size() >= 3) {
                    int n = busyPerSlot.size();
                    BoolVar[] pref = new BoolVar[n];
                    BoolVar[] suff = new BoolVar[n];
                    for (int i = 0; i < n; i++) {
                        pref[i] = model.newBoolVar("pre_" + t.id() + "_" + day + "_" + i);
                        suff[i] = model.newBoolVar("suf_" + t.id() + "_" + day + "_" + i);
                        bm.auxVarCount += 2;
                        if (i == 0) {
                            model.addEquality(pref[i], busyPerSlot.get(i));
                        } else {
                            model.addMaxEquality(pref[i], new Literal[]{pref[i - 1], busyPerSlot.get(i)});
                        }
                        bm.constraintCount++;
                    }
                    for (int i = n - 1; i >= 0; i--) {
                        if (i == n - 1) {
                            model.addEquality(suff[i], busyPerSlot.get(i));
                        } else {
                            model.addMaxEquality(suff[i], new Literal[]{suff[i + 1], busyPerSlot.get(i)});
                        }
                        bm.constraintCount++;
                    }
                    for (int i = 1; i < n - 1; i++) {
                        BoolVar gap = model.newBoolVar("gap_" + t.id() + "_" + day + "_" + i);
                        bm.auxVarCount++;
                        // Exact two-sided linearization so NON-OPTIMAL incumbents cannot leave slack gap=1!
                        // gap == 1  <=>  pref[i-1] == 1 AND suff[i+1] == 1 AND busy[i] == 0
                        model.addLinearConstraint(
                            LinearExpr.newBuilder()
                                .addTerm(gap, 1)
                                .addTerm(pref[i - 1], -1)
                                .addTerm(suff[i + 1], -1)
                                .addTerm(busyPerSlot.get(i), 1)
                                .build(),
                            -1, 1
                        );
                        model.addLessOrEqual(gap, pref[i - 1]);
                        model.addLessOrEqual(gap, suff[i + 1]);
                        model.addLinearConstraint(
                            LinearExpr.newBuilder().addTerm(gap, 1).addTerm(busyPerSlot.get(i), 1).build(),
                            0, 1
                        );
                        bm.constraintCount += 3;
                        objective.addTerm(gap, weights.teacherIdleGap());
                    }
                }
            }

            if (weights.dailyWorkloadImbalance() > 0 && dailyLoads.size() >= 2) {
                IntVar maxL = model.newIntVar(0, Math.max(0, w.maxDailyPeriods()), "maxL_" + t.id());
                IntVar minL = model.newIntVar(0, Math.max(0, w.maxDailyPeriods()), "minL_" + t.id());
                bm.auxVarCount += 2;
                model.addMaxEquality(maxL, dailyLoads.toArray(new IntVar[0]));
                model.addMinEquality(minL, dailyLoads.toArray(new IntVar[0]));
                bm.constraintCount += 2;
                IntVar spread = model.newIntVar(0, Math.max(0, w.maxDailyPeriods()), "spread_" + t.id());
                bm.auxVarCount++;
                model.addEquality(spread, LinearExpr.newBuilder().addTerm(maxL, 1).addTerm(minL, -1).build());
                bm.constraintCount++;
                objective.addTerm(spread, weights.dailyWorkloadImbalance());
            }

            // Soft 4: Preferred teacher slots penalty (penalize non-preferred when teacher has preferences)
            if (weights.teacherNonPreferredSlot() > 0 && !t.preferredSlotIds().isEmpty()) {
                for (Map.Entry<String, List<BoolVar>> entry : slotVarsById.entrySet()) {
                    if (!t.preferredSlotIds().contains(entry.getKey())) {
                        for (BoolVar bv : entry.getValue()) {
                            objective.addTerm(bv, weights.teacherNonPreferredSlot());
                        }
                    }
                }
            }
        }

        // Soft 2: Subject distribution across days (EXACT equality excess = max(0, sum(vars) - 1)
        // so non-optimal incumbents cannot inflate objective with slack!)
        if (weights.subjectSameDayRepeat() > 0) {
            IntVar zero = model.newConstant(0);
            for (Map.Entry<String, List<BoolVar>> entry : classSubjectDayOcc.entrySet()) {
                List<BoolVar> vars = entry.getValue();
                if (vars.size() <= 1) continue;
                IntVar daySum = model.newIntVar(0, vars.size(), "dsum_" + entry.getKey());
                IntVar shifted = model.newIntVar(-1, vars.size() - 1, "dshift_" + entry.getKey());
                IntVar excess = model.newIntVar(0, vars.size() - 1, "rep_" + entry.getKey());
                bm.auxVarCount += 3;
                model.addEquality(daySum, LinearExpr.sum(vars.toArray(new Literal[0])));
                model.addEquality(shifted, LinearExpr.newBuilder().addTerm(daySum, 1).add(-1).build());
                model.addMaxEquality(excess, new IntVar[]{zero, shifted});
                bm.constraintCount += 3;
                objective.addTerm(excess, weights.subjectSameDayRepeat());
            }
        }

        // Alternative candidate diversity constraints (measured over REAL canonical placements, not IDs!)
        if (!priorCanonicalSets.isEmpty() && minDiversityPlacements > 0) {
            Map<String, List<BoolVar>> canonicalToVars = new HashMap<>();
            for (PlacementVar pv : bm.placementVars) {
                for (TimeSlot ts : pv.span) {
                    String canon = pv.assignment.classSectionId() + "|" + pv.assignment.subjectId()
                        + "|" + pv.assignment.teacherId() + "|" + ts.id();
                    canonicalToVars.computeIfAbsent(canon, k -> new ArrayList<>()).add(pv.var);
                }
            }
            for (Set<String> prev : priorCanonicalSets) {
                LinearExprBuilder overlap = LinearExpr.newBuilder();
                int matched = 0;
                for (String canon : prev) {
                    List<BoolVar> vs = canonicalToVars.get(canon);
                    if (vs != null) {
                        for (BoolVar bv : vs) {
                            overlap.add(bv);
                        }
                        matched++;
                    }
                }
                // Require at least ceil(minDiversityPlacements / 2) placements to drop out of `prev`
                // (symmetric difference >= minDiversityPlacements when total lessons are constant!)
                int minDrop = Math.max(1, (minDiversityPlacements + 1) / 2);
                if (matched >= minDrop) {
                    model.addLessOrEqual(overlap.build(), matched - minDrop);
                    bm.constraintCount++;
                }
            }
        }

        if (weights.isOptimizationEnabled()) {
            LinearExpr objExpr = objective.build();
            model.minimize(objExpr);
            if (objectiveUpperBound != null && objectiveUpperBound >= 0) {
                model.addLessOrEqual(objExpr, objectiveUpperBound);
                bm.constraintCount++;
            }
        }

        // Optional soft warm-start hint from Stage 1 (NEVER mandatory — solver may deviate freely!)
        if (hintCandidate != null) {
            Set<String> hintKeys = new HashSet<>();
            for (ScheduledLesson sl : hintCandidate.lessons()) {
                if (!sl.occupiedSlotIds().isEmpty()) {
                    hintKeys.add(sl.assignmentId() + "|" + sl.durationPeriods() + "|" + sl.occupiedSlotIds().getFirst());
                }
            }
            for (PlacementVar pv : bm.placementVars) {
                String k = pv.assignment.id() + "|" + pv.key.duration + "|" + pv.key.startSlotId;
                model.addHint(pv.var, hintKeys.contains(k));
            }
        }

        return bm;
    }

    private List<ScheduledLesson> extractLessons(
        CpSolver solver, List<PlacementVar> placementVars, List<LockedLesson> locks
    ) {
        Set<String> lockSet = new HashSet<>();
        for (LockedLesson l : locks) {
            lockSet.add(l.assignmentId() + "|" + l.durationPeriods() + "|" + l.startSlotId());
        }
        List<ScheduledLesson> out = new ArrayList<>();
        for (PlacementVar pv : placementVars) {
            if (solver.booleanValue(pv.var)) {
                List<String> occ = pv.span.stream().map(TimeSlot::id).toList();
                String key = pv.assignment.id() + "|" + pv.key.duration + "|" + pv.key.startSlotId;
                out.add(new ScheduledLesson(
                    pv.assignment.id(),
                    pv.assignment.classSectionId(),
                    pv.assignment.subjectId(),
                    pv.assignment.teacherId(),
                    pv.key.duration,
                    occ,
                    lockSet.contains(key)
                ));
            }
        }
        out.sort(Comparator.comparing(ScheduledLesson::classSectionId)
            .thenComparing(l -> l.occupiedSlotIds().getFirst()));
        return out;
    }

    /** Independently computes readable per-constraint penalty breakdown (no fake percentages!). */
    public static SolutionScore computeIndependentScore(SchedulingProblem problem, List<ScheduledLesson> lessons) {
        SoftWeights w = problem.softWeights();
        Map<String, TimeSlot> slotsById = new HashMap<>();
        Map<Integer, List<TimeSlot>> teachingByDay = new TreeMap<>();
        for (TimeSlot ts : problem.timeSlots()) {
            slotsById.put(ts.id(), ts);
            if (ts.isTeaching()) teachingByDay.computeIfAbsent(ts.dayOfWeek(), k -> new ArrayList<>()).add(ts);
        }
        teachingByDay.values().forEach(l -> l.sort(Comparator.comparingInt(TimeSlot::sequenceNo)));

        Map<String, Map<Integer, Set<Integer>>> tDaySeq = new HashMap<>();
        Map<String, Map<String, Integer>> classSubjDayCount = new HashMap<>();
        long nonPreferredHits = 0;
        Map<String, Teacher> tById = new HashMap<>();
        problem.teachers().forEach(t -> tById.put(t.id(), t));

        for (ScheduledLesson l : lessons) {
            Teacher t = tById.get(l.teacherId());
            for (String sid : l.occupiedSlotIds()) {
                TimeSlot ts = slotsById.get(sid);
                if (ts == null) continue;
                if (ts.teachingSequenceNo() != null) {
                    tDaySeq.computeIfAbsent(l.teacherId(), k -> new HashMap<>())
                        .computeIfAbsent(ts.dayOfWeek(), k -> new TreeSet<>())
                        .add(ts.teachingSequenceNo());
                }
                classSubjDayCount
                    .computeIfAbsent(l.classSectionId() + "|" + l.subjectId(), k -> new HashMap<>())
                    .merge(String.valueOf(ts.dayOfWeek()), 1, Integer::sum);
                if (t != null && !t.preferredSlotIds().isEmpty() && !t.preferredSlotIds().contains(sid)) {
                    nonPreferredHits++;
                }
            }
        }

        long imbalanceSum = 0;
        long gapSum = 0;
        for (Teacher t : problem.teachers()) {
            List<Integer> counts = new ArrayList<>();
            Map<Integer, Set<Integer>> dMap = tDaySeq.getOrDefault(t.id(), Map.of());
            for (Map.Entry<Integer, List<TimeSlot>> e : teachingByDay.entrySet()) {
                Set<Integer> taught = dMap.getOrDefault(e.getKey(), Set.of());
                counts.add(taught.size());
                if (taught.size() >= 2) {
                    int minSeq = taught.stream().min(Integer::compareTo).orElse(0);
                    int maxSeq = taught.stream().max(Integer::compareTo).orElse(0);
                    gapSum += (maxSeq - minSeq + 1) - taught.size();
                }
            }
            if (counts.size() >= 2) {
                imbalanceSum += (Collections.max(counts) - Collections.min(counts));
            }
        }

        long repeatExcess = 0;
        for (Map<String, Integer> dayCounts : classSubjDayCount.values()) {
            for (int c : dayCounts.values()) {
                if (c > 1) repeatExcess += (c - 1);
            }
        }

        long pImb = imbalanceSum * w.dailyWorkloadImbalance();
        long pRep = repeatExcess * w.subjectSameDayRepeat();
        long pGap = gapSum * w.teacherIdleGap();
        long pPref = nonPreferredHits * w.teacherNonPreferredSlot();
        long total = pImb + pRep + pGap + pPref;

        Map<String, Long> breakdown = new LinkedHashMap<>();
        breakdown.put("dailyWorkloadImbalance", pImb);
        breakdown.put("subjectSameDayRepeat", pRep);
        breakdown.put("teacherIdleGap", pGap);
        breakdown.put("teacherNonPreferredSlot", pPref);
        return new SolutionScore(total, breakdown);
    }

    private static double elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000.0;
    }
}
