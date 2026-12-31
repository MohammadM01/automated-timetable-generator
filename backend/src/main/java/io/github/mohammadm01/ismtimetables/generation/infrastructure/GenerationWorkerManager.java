package io.github.mohammadm01.ismtimetables.generation.infrastructure;

import io.github.mohammadm01.ismtimetables.config.CorrelationIdFilter;
import io.github.mohammadm01.ismtimetables.generation.domain.GenerationJobStatus;
import io.github.mohammadm01.ismtimetables.generation.domain.GenerationTerminationReason;
import io.github.mohammadm01.ismtimetables.generation.domain.JobExecutionMode;
import io.github.mohammadm01.ismtimetables.generation.infrastructure.GenerationJobStore.ClaimedJob;
import io.github.mohammadm01.ismtimetables.generation.infrastructure.GenerationJobStore.HeartbeatResult;
import io.github.mohammadm01.ismtimetables.generation.infrastructure.GenerationJobStore.JobRecord;
import io.github.mohammadm01.ismtimetables.scheduler.application.SchedulingEngine;
import io.github.mohammadm01.ismtimetables.scheduler.domain.CancellationSource;
import io.github.mohammadm01.ismtimetables.scheduler.domain.MultiAlternativeResult;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingOptions;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Bounded, lease-fenced PostgreSQL background worker pool executing CP-SAT timetable generation
 * strictly outside open database transactions.
 */
@Component
public class GenerationWorkerManager implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(GenerationWorkerManager.class);
    private static final long CANCEL_POLL_MS = 250L;

    private final GenerationJobStore store;
    private final SchedulingEngine engine;
    private final GenerationProperties props;
    private final ObjectMapper mapper;
    private final Clock clock;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean shuttingDown = new AtomicBoolean(false);
    private final Set<CancellationSource> activeCancels = ConcurrentHashMap.newKeySet();
    private final Semaphore requestBoundLimiter;
    private final String workerIdPrefix = "ism-worker-" + UUID.randomUUID().toString().substring(0, 8);

    private ExecutorService workerPool;
    private ScheduledExecutorService scheduler;

    public GenerationWorkerManager(
            GenerationJobStore store,
            SchedulingEngine engine,
            GenerationProperties props,
            ObjectMapper mapper,
            Clock clock
    ) {
        this.store = store;
        this.engine = engine;
        this.props = props;
        this.mapper = mapper;
        this.clock = clock;
        this.requestBoundLimiter = new Semaphore(Math.max(1, props.workerCount()), true);
    }

    @Override
    public void start() {
        if (!props.enabled() || props.executionMode() == JobExecutionMode.REQUEST_BOUND) {
            log.info("Generation background worker pool disabled [enabled={}, executionMode={}].",
                    props.enabled(), props.executionMode());
            return;
        }
        if (!running.compareAndSet(false, true)) {
            return;
        }
        shuttingDown.set(false);
        // Immediate startup crash recovery sweep
        try {
            int recovered = store.recoverExpiredLeases(Instant.now(clock));
            if (recovered > 0) {
                log.info("Startup lease recovery processed {} expired generation job(s).", recovered);
            }
        } catch (RuntimeException ex) {
            log.warn("Startup lease recovery deferred: {}", ex.getMessage());
        }

        AtomicInteger idx = new AtomicInteger(1);
        workerPool = Executors.newFixedThreadPool(props.workerCount(), r -> {
            Thread t = new Thread(r, "ism-gen-worker-" + idx.getAndIncrement());
            t.setDaemon(true);
            return t;
        });
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "ism-gen-scheduler");
            t.setDaemon(true);
            return t;
        });

        for (int i = 0; i < props.workerCount(); i++) {
            String workerName = workerIdPrefix + "-" + (i + 1);
            workerPool.submit(() -> workerLoop(workerName));
        }

        long recoverySec = Math.max(5L, props.leaseDuration().toSeconds() / 2L);
        scheduler.scheduleWithFixedDelay(this::safeRecoverExpired, recoverySec, recoverySec, TimeUnit.SECONDS);
        log.info("Generation worker pool started [workers={}, solverSearchWorkers={}, maxQueuedGlobal={}].",
                props.workerCount(), props.solverSearchWorkers(), props.maxQueuedGlobal());
    }

    @Override
    public void stop() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        shuttingDown.set(true);
        // Cooperatively cancel any active in-flight solver invocations
        for (CancellationSource cs : activeCancels) {
            cs.requestCancel();
        }
        if (scheduler != null) {
            scheduler.shutdownNow();
            try {
                scheduler.awaitTermination(2, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        }
        if (workerPool != null) {
            workerPool.shutdownNow();
            try {
                long waitMs = Math.max(1_000L, props.shutdownGracePeriod().toMillis());
                workerPool.awaitTermination(waitMs, TimeUnit.MILLISECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        }
        log.info("Generation worker pool stopped gracefully.");
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    @Override
    public int getPhase() {
        return Integer.MAX_VALUE - 100;
    }

    /**
     * Triggers a single claim-and-execute pass on the caller's thread (used by focused concurrency/crash tests).
     */
    public boolean runSinglePass(String explicitWorkerId) {
        return claimAndExecute(explicitWorkerId);
    }

    /**
     * Atomically claims and executes a specific tenant-owned job strictly on the caller's HTTP thread
     * (REQUEST_BOUND mode for Vercel Fluid Compute / serverless hosts). Returns {@code true} if this caller
     * claimed and executed the job, or {@code false} if already claimed/running/terminal.
     * Never holds a database connection or transaction open while solving.
     */
    public boolean executeSpecificJob(UUID schoolId, UUID jobId) {
        boolean acquired;
        try {
            acquired = requestBoundLimiter.tryAcquire(2, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        }
        if (!acquired) {
            log.info("REQUEST_BOUND concurrency limit reached; job {} remains QUEUED for retry/resume.", jobId);
            return false;
        }
        try {
            Instant now = Instant.now(clock);
            store.recoverExpiredLeasesForSchool(schoolId, now);
            UUID leaseToken = UUID.randomUUID();
            String workerName = workerIdPrefix + "-req-" + leaseToken.toString().substring(0, 6);
            Optional<ClaimedJob> claimedOpt = store.claimSpecificJob(
                    schoolId, jobId, workerName, leaseToken, now, now.plus(props.leaseDuration()));
            if (claimedOpt.isEmpty()) {
                return false;
            }
            executeClaimed(claimedOpt.get(), leaseToken);
            return true;
        } finally {
            requestBoundLimiter.release();
        }
    }

    private void workerLoop(String workerName) {
        while (!shuttingDown.get() && !Thread.currentThread().isInterrupted()) {
            try {
                boolean processed = claimAndExecute(workerName);
                if (!processed) {
                    Thread.sleep(props.pollIntervalMs());
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            } catch (RuntimeException ex) {
                log.warn("Worker loop encountered error ({}): {}", ex.getClass().getSimpleName(), ex.getMessage());
                try {
                    Thread.sleep(Math.max(500L, props.pollIntervalMs()));
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    private boolean claimAndExecute(String workerName) {
        Instant now = Instant.now(clock);
        UUID leaseToken = UUID.randomUUID();
        Optional<ClaimedJob> claimedOpt = store.claimNextJob(
                workerName, leaseToken, now, now.plus(props.leaseDuration()));
        if (claimedOpt.isEmpty()) {
            return false;
        }
        executeClaimed(claimedOpt.get(), leaseToken);
        return true;
    }

    private void executeClaimed(ClaimedJob claimed, UUID leaseToken) {
        JobRecord job = claimed.job();
        MDC.put(CorrelationIdFilter.MDC_KEY, "job-" + job.id());
        CancellationSource cancelSource = new CancellationSource();
        activeCancels.add(cancelSource);

        ScheduledExecutorService hbExec = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "ism-gen-hb-" + job.id().toString().substring(0, 6));
            t.setDaemon(true);
            return t;
        });

        try {
            // Periodic lease heartbeat + fast cooperative cancel poll (zero DB connection held during solve!)
            long hbMs = Math.max(1_000L, props.heartbeatInterval().toMillis());
            ScheduledFuture<?> hbTask = hbExec.scheduleAtFixedRate(() -> {
                try {
                    Instant tNow = Instant.now(clock);
                    HeartbeatResult res = store.heartbeatAndCheckCancel(
                            job.id(), leaseToken, tNow, tNow.plus(props.leaseDuration()));
                    if (res == HeartbeatResult.CANCEL_REQUESTED || res == HeartbeatResult.LOST_LEASE) {
                        cancelSource.requestCancel();
                    }
                } catch (RuntimeException ex) {
                    log.warn("Heartbeat warning for job {}: {}", job.id(), ex.getMessage());
                }
            }, hbMs, hbMs, TimeUnit.MILLISECONDS);

            ScheduledFuture<?> cancelPoll = hbExec.scheduleAtFixedRate(() -> {
                try {
                    if (store.isCancelOrLeaseLost(job.id(), leaseToken)) {
                        cancelSource.requestCancel();
                    }
                } catch (RuntimeException ignored) {
                    // Heartbeat handles transient DB blips
                }
            }, CANCEL_POLL_MS, CANCEL_POLL_MS, TimeUnit.MILLISECONDS);

            // Deserialize immutable snapshot strictly outside DB transaction
            SchedulingProblem problem;
            try {
                problem = mapper.readValue(claimed.inputSnapshotJson(), SchedulingProblem.class);
            } catch (RuntimeException ex) {
                log.error("Corrupt input snapshot for job {}: {}", job.id(), ex.getMessage());
                store.completeAtomically(job, leaseToken, GenerationJobStatus.FAILED,
                        GenerationTerminationReason.INVALID_INPUT, List.of(),
                        0, 0, 0L, 0L, null, null,
                        "INVALID_SNAPSHOT", "Captured scheduling snapshot could not be deserialized.",
                        Instant.now(clock));
                return;
            }

            SchedulingOptions opts = new SchedulingOptions(
                    job.randomSeed(),
                    props.solverSearchWorkers(),
                    Duration.ofSeconds(job.timeBudgetSeconds()),
                    0.4,
                    job.executionMode(),
                    job.requestedAlternatives()
            );

            MultiAlternativeResult result = engine.solveAlternatives(problem, opts, cancelSource.token());
            hbTask.cancel(false);
            cancelPoll.cancel(false);

            // Do not overwrite DB if JVM is stopping mid-job (lease expiry will recover cleanly!)
            if (shuttingDown.get() && result.cancelled()) {
                return;
            }

            persistOutcome(job, leaseToken, result);
        } catch (RuntimeException ex) {
            log.error("Unexpected worker fault on job {}: {}: {}", job.id(), ex.getClass().getSimpleName(), ex.getMessage());
            try {
                store.completeAtomically(job, leaseToken, GenerationJobStatus.FAILED,
                        GenerationTerminationReason.SOLVER_ERROR, List.of(),
                        0, 0, 0L, 0L, null, null,
                        "SOLVER_ERROR", "Timetable generation encountered an internal error.",
                        Instant.now(clock));
            } catch (RuntimeException ignored) {
                // Recovery sweep handles lease expiry
            }
        } finally {
            activeCancels.remove(cancelSource);
            hbExec.shutdownNow();
            try {
                hbExec.awaitTermination(1, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            MDC.remove(CorrelationIdFilter.MDC_KEY);
        }
    }

    private void persistOutcome(JobRecord job, UUID leaseToken, MultiAlternativeResult res) {
        long ttffMs = res.timeToFirstFeasibleNanos() / 1_000_000L;
        long totalMs = res.totalDurationNanos() / 1_000_000L;
        int ret = res.returnedAlternatives();
        int req = res.requestedAlternatives();

        GenerationJobStatus status;
        GenerationTerminationReason reason;
        String failureCode = null;
        String safeMessage = res.incompleteReason();

        if (res.cancelled() || res.overallStatus() == SchedulingStatus.CANCELLED) {
            status = GenerationJobStatus.CANCELLED;
            reason = GenerationTerminationReason.CANCELLED_BY_USER;
            safeMessage = ret > 0
                    ? "Generation was cancelled; " + ret + " validated alternative(s) preserved."
                    : "Generation was cancelled by the principal.";
        } else if (res.overallStatus() == SchedulingStatus.INVALID_INPUT) {
            status = GenerationJobStatus.FAILED;
            reason = GenerationTerminationReason.INVALID_INPUT;
            failureCode = "INVALID_INPUT";
        } else if (res.overallStatus() == SchedulingStatus.INFEASIBLE_PROVEN && ret == 0) {
            status = GenerationJobStatus.INFEASIBLE;
            reason = GenerationTerminationReason.EXHAUSTED_SEARCH_SPACE;
            failureCode = "INFEASIBLE";
            safeMessage = "No valid timetable satisfies all hard constraints simultaneously.";
        } else if (res.overallStatus() == SchedulingStatus.TIMED_OUT_NO_SOLUTION && ret == 0) {
            status = GenerationJobStatus.TIMED_OUT;
            reason = GenerationTerminationReason.TIME_LIMIT_EXCEEDED;
            failureCode = "TIMED_OUT_NO_SOLUTION";
            safeMessage = "Time budget expired before finding a valid timetable. This does not prove infeasibility.";
        } else if (res.overallStatus() == SchedulingStatus.MODEL_INVALID
                || res.overallStatus() == SchedulingStatus.INTERNAL_ERROR
                || res.overallStatus() == SchedulingStatus.RUNTIME_UNAVAILABLE) {
            status = GenerationJobStatus.FAILED;
            reason = GenerationTerminationReason.SOLVER_ERROR;
            failureCode = res.overallStatus().name();
        } else if (ret == req) {
            status = GenerationJobStatus.SUCCEEDED;
            reason = res.timedOut()
                    ? GenerationTerminationReason.TIME_LIMIT_EXCEEDED
                    : GenerationTerminationReason.NATURAL_COMPLETION;
        } else if (ret > 0) {
            status = GenerationJobStatus.PARTIALLY_SUCCEEDED;
            reason = res.timedOut()
                    ? GenerationTerminationReason.TIME_LIMIT_EXCEEDED
                    : GenerationTerminationReason.EXHAUSTED_SEARCH_SPACE;
        } else {
            status = GenerationJobStatus.FAILED;
            reason = GenerationTerminationReason.SOLVER_ERROR;
            failureCode = "NO_VALID_RESULT";
        }

        Double avgDiv = ret > 1 ? res.avgPairwiseDiversityPercent() : null;
        Double minDiv = ret > 1 ? res.minPairwiseDiversityPercent() : null;

        boolean committed = store.completeAtomically(
                job, leaseToken, status, reason, res.alternatives(),
                res.duplicatesRejected(), res.invalidCandidatesRejected(),
                ttffMs, totalMs, avgDiv, minDiv, failureCode, safeMessage,
                Instant.now(clock)
        );
        if (!committed) {
            log.warn("Stale worker fenced on job {} (lease={}); results discarded cleanly.", job.id(), leaseToken);
        } else {
            log.info("Generation job {} completed: status={} reason={} alts={}/{} totalMs={}.",
                    job.id(), status, reason, ret, req, totalMs);
        }
    }

    private void safeRecoverExpired() {
        if (shuttingDown.get()) return;
        try {
            int count = store.recoverExpiredLeases(Instant.now(clock));
            if (count > 0) {
                log.info("Recovered {} expired generation job lease(s).", count);
            }
        } catch (RuntimeException ex) {
            log.warn("Lease recovery sweep error: {}", ex.getMessage());
        }
    }
}
