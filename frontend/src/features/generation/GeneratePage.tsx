import { useEffect, useMemo, useRef, useState } from "react";
import { Link, useNavigate, useOutletContext } from "react-router-dom";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  AlertTriangle,
  ArrowRight,
  Ban,
  CheckCircle2,
  Clock,
  RefreshCw,
  ShieldAlert,
  Sparkles,
  Trash2,
} from "lucide-react";
import { Badge, Card, Skeleton } from "../../components/ui/Card";
import { Button } from "../../components/ui/Button";
import { Dialog } from "../../components/ui/Dialog";
import { Field, Input } from "../../components/ui/Input";
import { EmptyState, ErrorPanel, useToast } from "../../components/ui/Feedback";
import { ApiClientError } from "../../lib/api/client";
import { cn, formatNumber } from "../../lib/utilities/cn";
import { humanizeCode } from "../../lib/schoolConfig/helpers";
import type { AppShellContext } from "../../app/layouts/AppShell";
import { useAuth } from "../auth/AuthProvider";
import { dashboardApi } from "../dashboard/dashboardApi";
import { rulesApi } from "../rules/rulesApi";
import { lockedLessonsApi } from "../locked-lessons/lockedLessonsApi";
import { generationApi, newIdempotencyKey } from "./generationApi";
import { dataManagementApi } from "../data-management/dataManagementApi";
import { formatDurationMs } from "./timetableTransform";
import {
  isActiveJobStatus,
  type ExecutionMode,
  type GenerationJobResponse,
  type GenerationJobStatus,
} from "../../types/generationApi";

function jobStatusTone(status: GenerationJobStatus): "success" | "warning" | "danger" | "info" | "neutral" {
  switch (status) {
    case "SUCCEEDED": return "success";
    case "PARTIALLY_SUCCEEDED":
    case "TIMED_OUT": return "warning";
    case "FAILED":
    case "INFEASIBLE": return "danger";
    case "QUEUED":
    case "RUNNING":
    case "CANCEL_REQUESTED": return "info";
    default: return "neutral";
  }
}

function blockerRoute(msg: string): string | null {
  const m = msg.toLowerCase();
  if (m.includes("calendar") || m.includes("slot")) return "/app/calendar";
  if (m.includes("unassigned") || m.includes("assignment")) return "/app/assignments";
  if (m.includes("overloaded") || m.includes("teacher") || m.includes("exact target")) return "/app/teachers";
  if (m.includes("lock")) return "/app/locked-lessons";
  if (m.includes("curriculum") || m.includes("subject")) return "/app/curriculum";
  if (m.includes("class")) return "/app/classes";
  return null;
}

export default function GeneratePage() {
  const { user } = useAuth();
  const schoolId = user?.membership.schoolId ?? "";
  const { selectedYearId, setSelectedYearId, setYears } = useOutletContext<AppShellContext>();
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const toast = useToast();

  const yearsQuery = useQuery({
    queryKey: ["school", schoolId, "academic-years"],
    queryFn: ({ signal }) => dashboardApi.listAcademicYears(signal),
    enabled: Boolean(schoolId),
  });

  useEffect(() => {
    if (!yearsQuery.data) return;
    setYears(yearsQuery.data);
    if (!selectedYearId && yearsQuery.data.length > 0) {
      setSelectedYearId((yearsQuery.data.find((y) => y.status === "ACTIVE") ?? yearsQuery.data[0]).id);
    }
  }, [yearsQuery.data, selectedYearId, setSelectedYearId, setYears]);

  // Generation parameters
  const [requestedAlternatives, setRequestedAlternatives] = useState(3);
  const [executionMode, setExecutionMode] = useState<ExecutionMode>("TWO_STAGE_FEASIBILITY_THEN_OPTIMIZE");
  const [timeBudgetSeconds, setTimeBudgetSeconds] = useState(30);
  const [manualSeed, setManualSeed] = useState("");
  const [advancedOpen, setAdvancedOpen] = useState(false);
  const [historyExpanded, setHistoryExpanded] = useState(true);
  const [historyPage, setHistoryPage] = useState(0);
  const [cancelTarget, setCancelTarget] = useState<GenerationJobResponse | null>(null);
  const [submitError, setSubmitError] = useState<ApiClientError | null>(null);

  // Idempotency key retained across retries of an uncertain submission; rotated on confirmed success or parameter change!
  const pendingKeyRef = useRef<string | null>(null);
  const executingJobIdsRef = useRef<Set<string>>(new Set());

  function triggerExecute(jobId: string) {
    if (executingJobIdsRef.current.has(jobId)) return;
    executingJobIdsRef.current.add(jobId);
    void generationApi
      .executeJob(jobId)
      .then((updated) => {
        invalidateJobs();
        if (updated.status === "SUCCEEDED" || updated.status === "PARTIALLY_SUCCEEDED") {
          toast.notify({
            title: `Timetable ready (${updated.returnedAlternatives}/${updated.requestedAlternatives} options)`,
            tone: "success",
          });
        } else if (updated.status === "INFEASIBLE" || updated.status === "TIMED_OUT" || updated.status === "FAILED") {
          toast.notify({
            title: updated.safeMessage ?? "Generation did not complete",
            tone: "danger",
          });
        }
      })
      .catch(() => {
        // Polling & on-demand lease recovery will reconcile server state cleanly.
        invalidateJobs();
      })
      .finally(() => {
        executingJobIdsRef.current.delete(jobId);
      });
  }
  const [nowMs, setNowMs] = useState(() => Date.now());

  const configStatusQuery = useQuery({
    queryKey: ["school", schoolId, "config-status", selectedYearId],
    queryFn: ({ signal }) => dashboardApi.getConfigStatus(selectedYearId, signal),
    enabled: Boolean(schoolId && selectedYearId),
  });
  const coverageQuery = useQuery({
    queryKey: ["school", schoolId, "year", selectedYearId, "coverage"],
    queryFn: ({ signal }) => dashboardApi.getCoverage(selectedYearId!, signal),
    enabled: Boolean(schoolId && selectedYearId),
  });
  const teachersCountQuery = useQuery({
    queryKey: ["school", schoolId, "teachers-count"],
    queryFn: ({ signal }) => dashboardApi.countActiveTeachers(signal),
    enabled: Boolean(schoolId),
  });
  const subjectsCountQuery = useQuery({
    queryKey: ["school", schoolId, "subjects-count"],
    queryFn: ({ signal }) => dashboardApi.countActiveSubjects(signal),
    enabled: Boolean(schoolId),
  });
  const classesCountQuery = useQuery({
    queryKey: ["school", schoolId, "year", selectedYearId, "classes-count"],
    queryFn: ({ signal }) => dashboardApi.countActiveClasses(selectedYearId!, signal),
    enabled: Boolean(schoolId && selectedYearId),
  });
  const locksQuery = useQuery({
    queryKey: ["school", schoolId, "year", selectedYearId, "locked-lessons"],
    queryFn: ({ signal }) => lockedLessonsApi.listLocks(selectedYearId!, {}, signal),
    enabled: Boolean(schoolId && selectedYearId),
  });
  const profileQuery = useQuery({
    queryKey: ["school", schoolId, "year", selectedYearId, "rule-profile-effective"],
    queryFn: ({ signal }) => rulesApi.getEffectiveProfile(selectedYearId!, signal),
    enabled: Boolean(schoolId && selectedYearId),
  });

  // History list (also used to detect an existing active job after refresh/navigation!)
  const historyQuery = useQuery({
    queryKey: ["school", schoolId, "generation-jobs", selectedYearId, historyPage],
    queryFn: ({ signal }) =>
      generationApi.listJobs(
        { academicYearId: selectedYearId ?? undefined, page: historyPage, size: 10 },
        signal
      ),
    enabled: Boolean(schoolId && selectedYearId),
    refetchInterval: (q) => {
      const items = q.state.data?.items ?? [];
      return items.some((j) => isActiveJobStatus(j.status)) ? 2000 : false;
    },
  });

  // Dedicated active-job detector (always page 0, catches active jobs even when viewing page > 0)
  const activeScanQuery = useQuery({
    queryKey: ["school", schoolId, "generation-active-scan", selectedYearId],
    queryFn: ({ signal }) => generationApi.listJobs({ page: 0, size: 5 }, signal),
    enabled: Boolean(schoolId),
    refetchInterval: (q) => {
      const items = q.state.data?.items ?? [];
      return items.some((j) => isActiveJobStatus(j.status)) ? 2000 : false;
    },
  });

  const activeJob = useMemo(() => {
    const scan = activeScanQuery.data?.items ?? [];
    return scan.find((j) => isActiveJobStatus(j.status)) ?? null;
  }, [activeScanQuery.data]);

  // Live elapsed timer ONLY while a job is active (stops immediately on terminal!)
  useEffect(() => {
    if (!activeJob) return undefined;
    const t = window.setInterval(() => setNowMs(Date.now()), 1000);
    return () => window.clearInterval(t);
  }, [activeJob]);

  function resetPendingKey() {
    pendingKeyRef.current = null;
  }

  function invalidateJobs() {
    void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "generation-jobs"] });
    void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "generation-active-scan"] });
  }

  const submitMut = useMutation({
    mutationFn: () => {
      if (!selectedYearId) throw new Error("Select an academic year first.");
      const seedTrimmed = manualSeed.trim();
      const parsedSeed = seedTrimmed ? Number(seedTrimmed) : undefined;
      if (parsedSeed !== undefined && (!Number.isSafeInteger(parsedSeed) || parsedSeed < 0)) {
        throw new ApiClientError({
          message: "Manual seed must be a non-negative integer.",
          status: 400,
          errorCode: "INVALID_SEED",
        });
      }
      const key = pendingKeyRef.current ?? newIdempotencyKey();
      pendingKeyRef.current = key;
      return generationApi.submitJob(
        {
          academicYearId: selectedYearId,
          expectedConfigRevision: configStatusQuery.data?.schedulingConfigRevision,
          requestedAlternatives,
          executionMode,
          timeBudgetSeconds,
          ...(parsedSeed !== undefined ? { randomSeed: parsedSeed } : {}),
        },
        key
      );
    },
    onSuccess: (job) => {
      pendingKeyRef.current = null;
      setSubmitError(null);
      setHistoryPage(0);
      invalidateJobs();
      toast.notify({
        title: `Preparing timetable (${job.requestedAlternatives} option${job.requestedAlternatives === 1 ? "" : "s"})`,
        tone: "info",
      });
      // Works in BOTH modes: REQUEST_BOUND executes on this HTTP call; BACKGROUND_WORKER returns immediately.
      if (job.status === "QUEUED") {
        triggerExecute(job.jobId);
      }
    },
    onError: (err) => {
      const apiErr = err instanceof ApiClientError ? err : null;
      // Rotate key on definitive 4xx rejection; KEEP same key on network/5xx uncertain retry!
      if (apiErr && apiErr.status >= 400 && apiErr.status < 500 && apiErr.status !== 408) {
        pendingKeyRef.current = null;
      }
      setSubmitError(apiErr);
      invalidateJobs();
    },
  });

  const cancelMut = useMutation({
    mutationFn: (jobId: string) => generationApi.cancelJob(jobId),
    onSuccess: (job) => {
      setCancelTarget(null);
      invalidateJobs();
      toast.notify({
        title: job.status === "CANCELLED" ? "Generation cancelled" : "Cancellation requested",
        tone: "info",
      });
    },
    onError: (err) => {
      setCancelTarget(null);
      setSubmitError(err instanceof ApiClientError ? err : null);
      invalidateJobs();
    },
  });

  const status = configStatusQuery.data;
  const coverage = coverageQuery.data;
  const ready = Boolean(status?.readyForGeneration);
  const canGenerate = Boolean(selectedYearId && ready && !activeJob && !submitMut.isPending);

  const elapsedActiveSec = activeJob
    ? Math.max(0, Math.floor((nowMs - new Date(activeJob.startedAt ?? activeJob.createdAt).getTime()) / 1000))
    : 0;

  if (!selectedYearId && !yearsQuery.isLoading) {
    return (
      <EmptyState
        icon={<Sparkles className="h-5 w-5" />}
        title="Create an academic year first"
        description="Configure your school profile, calendar, classes, curriculum, and assignments before generating timetables."
        action={<Link to="/app/school-settings"><Button>Go to school settings</Button></Link>}
      />
    );
  }

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <p className="text-[12.5px] font-medium text-[var(--ism-text-secondary)]">
            {profileQuery.data?.data ? `Schedule profile: ${profileQuery.data.data.name}` : "Automatic timetable builder"}
            {status ? "" : ""}
          </p>
          <h1 className="mt-1 text-[22px] font-semibold tracking-[-0.025em] text-[var(--ism-text)]">
            Generate timetables
          </h1>
        </div>
        <Button
          variant="outline"
          size="sm"
          onClick={() => {
            void configStatusQuery.refetch();
            void coverageQuery.refetch();
            invalidateJobs();
          }}
        >
          <RefreshCw className="h-3.5 w-3.5" /> Refresh
        </Button>
      </div>

      {/* Real Readiness Metrics */}
      <div className="grid grid-cols-2 gap-3 sm:grid-cols-3 lg:grid-cols-6">
        <Card className="p-3.5">
          <p className="text-[11.5px] text-[var(--ism-text-muted)]">Teachers</p>
          <p className="text-[20px] font-semibold tabular-nums">{formatNumber(teachersCountQuery.data ?? 0)}</p>
        </Card>
        <Card className="p-3.5">
          <p className="text-[11.5px] text-[var(--ism-text-muted)]">Classes</p>
          <p className="text-[20px] font-semibold tabular-nums">{formatNumber(classesCountQuery.data ?? 0)}</p>
        </Card>
        <Card className="p-3.5">
          <p className="text-[11.5px] text-[var(--ism-text-muted)]">Subjects</p>
          <p className="text-[20px] font-semibold tabular-nums">{formatNumber(subjectsCountQuery.data ?? 0)}</p>
        </Card>
        <Card className="p-3.5">
          <p className="text-[11.5px] text-[var(--ism-text-muted)]">Required periods</p>
          <p className="text-[20px] font-semibold tabular-nums">{formatNumber(coverage?.totalRequiredPeriods ?? 0)}</p>
        </Card>
        <Card className="p-3.5">
          <p className="text-[11.5px] text-[var(--ism-text-muted)]">Assigned periods</p>
          <p className="text-[20px] font-semibold tabular-nums">{formatNumber(coverage?.totalValidAssignedPeriods ?? 0)}</p>
        </Card>
        <Card className="p-3.5">
          <p className="text-[11.5px] text-[var(--ism-text-muted)]">Locked periods</p>
          <p className="text-[20px] font-semibold tabular-nums">{formatNumber(locksQuery.data?.totalLockedPeriods ?? 0)}</p>
        </Card>
      </div>

      {/* Blocking Issues */}
      {status && status.blockingIssues.length > 0 && (
        <Card className="border-[var(--ism-warning-border)] bg-[var(--ism-warning-bg)] p-4 sm:p-5 space-y-2.5">
          <div className="flex items-center gap-2 font-semibold text-[var(--ism-text)]">
            <ShieldAlert className="h-4 w-4 text-[var(--ism-warning)]" />
            Resolve blocking issues before generating
          </div>
          <ul className="space-y-1.5 text-[13px]">
            {status.blockingIssues.map((msg) => {
              const route = blockerRoute(msg);
              return (
                <li key={msg} className="flex flex-wrap items-center justify-between gap-2">
                  <span className="text-[var(--ism-text-secondary)]">{msg}</span>
                  {route && (
                    <Link to={route} className="inline-flex items-center gap-1 font-medium text-[var(--ism-primary-text)] hover:underline">
                      Fix <ArrowRight className="h-3.5 w-3.5" />
                    </Link>
                  )}
                </li>
              );
            })}
          </ul>
        </Card>
      )}

      {submitError && (
        <ErrorPanel
          title="Generation request failed"
          message={submitError.message}
          correlationId={submitError.correlationId}
          onRetry={
            pendingKeyRef.current
              ? () => submitMut.mutate()
              : () => {
                  setSubmitError(null);
                  void configStatusQuery.refetch();
                }
          }
        />
      )}

      {/* Active Job Live Monitor */}
      {activeJob && (
        <Card className="border-[var(--ism-info-border)] bg-[var(--ism-info-bg)] p-5 space-y-3" role="status">
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div className="flex flex-wrap items-center gap-2">
              <Badge tone={jobStatusTone(activeJob.status)}>{humanizeCode(activeJob.status)}</Badge>
              <span className="text-[14px] font-semibold text-[var(--ism-text)]">
                Stage: {humanizeCode(activeJob.stage)}
              </span>
              <span className="inline-flex items-center gap-1 text-[12.5px] text-[var(--ism-text-secondary)] tabular-nums">
                <Clock className="h-3.5 w-3.5" /> Elapsed: {elapsedActiveSec}s
              </span>
            </div>
            <Button
              variant="outline"
              size="sm"
              disabled={activeJob.status === "CANCEL_REQUESTED" || cancelMut.isPending}
              onClick={() => setCancelTarget(activeJob)}
            >
              <Ban className="h-3.5 w-3.5" />
              {activeJob.status === "CANCEL_REQUESTED" ? "Cancellation requested" : "Cancel job"}
            </Button>
          </div>
          <p className="text-[12.5px] text-[var(--ism-text-secondary)]">
            Requesting {activeJob.requestedAlternatives} alternative(s) · Mode:{" "}
            {activeJob.executionMode === "FEASIBILITY_ONLY" ? "Fast feasibility" : "Two-stage optimization"} ·
            Budget: {activeJob.timeBudgetSeconds}s · Config r{activeJob.snapshotConfigRevision} · Seed {activeJob.randomSeed}
          </p>
        </Card>
      )}

      <div className="grid gap-5 lg:grid-cols-[0.95fr_1.05fr]">
        {/* Controls */}
        <Card className="p-5 sm:p-6 space-y-5 h-fit">
          <div className="flex items-center justify-between gap-2">
            <div>
              <h2 className="text-[16.5px] font-semibold text-[var(--ism-text)]">Create a timetable</h2>
              <p className="mt-0.5 text-[12.5px] text-[var(--ism-text-secondary)]">
                Choose how many conflict-free options to create and compare.
              </p>
            </div>
            <Badge tone={ready ? "success" : "warning"}>
              {ready ? "Ready to generate" : "Setup incomplete"}
            </Badge>
          </div>

          <div className="grid gap-4 sm:grid-cols-2">
            <Field label="Number of timetable options" htmlFor="gen-alts">
              <select
                id="gen-alts"
                value={requestedAlternatives}
                onChange={(e) => {
                  resetPendingKey();
                  setRequestedAlternatives(Number(e.target.value));
                }}
                className="h-10 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 text-[13.5px]"
              >
                {[1, 2, 3, 4, 5].map((n) => (
                  <option key={n} value={n}>{n} option{n === 1 ? "" : "s"}</option>
                ))}
              </select>
            </Field>
            <Field label="Scheduling approach" htmlFor="gen-mode">
              <select
                id="gen-mode"
                value={executionMode}
                onChange={(e) => {
                  resetPendingKey();
                  setExecutionMode(e.target.value as ExecutionMode);
                }}
                className="h-10 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 text-[13.5px]"
              >
                <option value="FEASIBILITY_ONLY">Quick generation</option>
                <option value="TWO_STAGE_FEASIBILITY_THEN_OPTIMIZE">Optimized generation</option>
              </select>
            </Field>
          </div>

          <div className="rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/35 px-3.5 py-2.5 text-[12.5px] text-[var(--ism-text-secondary)]">
            {executionMode === "FEASIBILITY_ONLY"
              ? "Choose Quick for a first draft. You can review and edit lessons before publishing."
              : "Choose Optimized to spend more time balancing daily workloads and reducing gaps between lessons."}
          </div>

          <div className="rounded-lg border border-[var(--ism-border)]">
            <button
              type="button"
              aria-expanded={advancedOpen}
              onClick={() => setAdvancedOpen((v) => !v)}
              className="flex w-full items-center justify-between px-3.5 py-2.5 text-[13px] font-medium text-[var(--ism-text-secondary)] hover:text-[var(--ism-text)] cursor-pointer"
            >
              <span>Advanced settings</span>
              <span className="text-[11.5px]">{advancedOpen ? "Hide" : `Time limit ${timeBudgetSeconds}s`}</span>
            </button>
            {advancedOpen && (
              <div className="grid gap-4 border-t border-[var(--ism-border)] p-3.5 sm:grid-cols-2">
                <Field label="Time limit per run" htmlFor="gen-budget">
                  <select
                    id="gen-budget"
                    value={timeBudgetSeconds}
                    onChange={(e) => {
                      resetPendingKey();
                      setTimeBudgetSeconds(Number(e.target.value));
                    }}
                    className="h-10 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 text-[13.5px]"
                  >
                    {[10, 20, 30, 60, 90, 120].map((s) => (
                      <option key={s} value={s}>{s} seconds</option>
                    ))}
                  </select>
                </Field>
                <Field
                  label="Repeatability code (optional)"
                  htmlFor="gen-seed"
                  hint="Leave blank for automatic variety."
                >
                  <Input
                    id="gen-seed"
                    type="text"
                    inputMode="numeric"
                    value={manualSeed}
                    onChange={(e) => {
                      resetPendingKey();
                      setManualSeed(e.target.value);
                    }}
                    placeholder="Automatic"
                  />
                </Field>
              </div>
            )}
          </div>

          <div className="flex flex-wrap items-center justify-between gap-3 pt-1">
            <span className="text-[12px] text-[var(--ism-text-secondary)]">
              Every option is checked for zero clashes before saving.
            </span>
            <Button
              size="lg"
              disabled={!canGenerate}
              loading={submitMut.isPending}
              onClick={() => submitMut.mutate()}
            >
              <Sparkles className="h-4 w-4" />
              {activeJob ? "Generating…" : "Generate timetables"}
            </Button>
          </div>
        </Card>

        {/* Expandable Paginated History */}
        <Card className="p-5 sm:p-6 space-y-4">
          <div className="flex items-center justify-between gap-2">
            <h2 className="text-[16.5px] font-semibold text-[var(--ism-text)]">
              Recent generation history
            </h2>
            <div className="flex items-center gap-2">
              <span className="text-[12px] text-[var(--ism-text-muted)] tabular-nums">
                {historyQuery.data?.totalElements ?? 0} total
              </span>
              <button
                type="button"
                onClick={() => setHistoryExpanded((v) => !v)}
                className="text-[12px] font-medium text-[var(--ism-primary-text)] hover:underline cursor-pointer"
              >
                {historyExpanded ? "Collapse" : "Expand"}
              </button>
            </div>
          </div>

          {!historyExpanded ? null : historyQuery.isLoading ? (
            <div className="space-y-2">{[1, 2, 3].map((i) => <Skeleton key={i} className="h-16 w-full" />)}</div>
          ) : (historyQuery.data?.items ?? []).length === 0 ? (
            <p className="py-10 text-center text-[13.5px] text-[var(--ism-text-secondary)]">
              No generation runs yet for this academic year.
            </p>
          ) : (
            <div className="divide-y divide-[var(--ism-border)]">
              {(historyQuery.data?.items ?? []).map((job) => (
                <div key={job.jobId} className="py-3 flex flex-wrap items-center justify-between gap-3">
                  <div className="min-w-0 space-y-1">
                    <div className="flex flex-wrap items-center gap-1.5">
                      <Badge tone={jobStatusTone(job.status)}>{humanizeCode(job.status)}</Badge>
                      {job.stale && (
                        <Badge tone="warning">
                          <AlertTriangle className="h-3 w-3" /> Configuration updated
                        </Badge>
                      )}
                      <span className="text-[12px] font-medium text-[var(--ism-text)] tabular-nums">
                        {job.returnedAlternatives}/{job.requestedAlternatives} options
                      </span>
                      <span className="text-[11.5px] text-[var(--ism-text-muted)] tabular-nums">
                        · {formatDurationMs(job.totalDurationMs)}
                      </span>
                    </div>
                    <p className="text-[12px] text-[var(--ism-text-secondary)]">
                      {job.executionMode === "FEASIBILITY_ONLY" ? "Quick generation" : "Optimized generation"} ·{" "}
                      {new Date(job.createdAt).toLocaleString()}
                      {job.safeMessage ? ` · ${job.safeMessage}` : ""}
                    </p>
                    {job.failureCode && !job.safeMessage && (
                      <p className="text-[12px] text-[var(--ism-danger)]">{humanizeCode(job.failureCode)}</p>
                    )}
                  </div>
                  <div className="flex items-center gap-1.5">
                    {job.status === "QUEUED" && (
                      <Button
                        variant="outline"
                        size="sm"
                        onClick={() => triggerExecute(job.jobId)}
                      >
                        Resume
                      </Button>
                    )}
                    {isActiveJobStatus(job.status) && (
                      <Button
                        variant="outline"
                        size="sm"
                        disabled={job.status === "CANCEL_REQUESTED"}
                        onClick={() => setCancelTarget(job)}
                      >
                        Cancel
                      </Button>
                    )}
                    <Link to={`/app/generate/jobs/${job.jobId}`}>
                      <Button variant={job.returnedAlternatives > 0 ? "secondary" : "outline"} size="sm">
                        {job.returnedAlternatives > 0 ? (
                          <>
                            <CheckCircle2 className="h-3.5 w-3.5" /> View ({job.returnedAlternatives})
                          </>
                        ) : (
                          "Details"
                        )}
                      </Button>
                    </Link>
                    {!isActiveJobStatus(job.status) && (
                      <Button
                        variant="ghost"
                        size="sm"
                        aria-label={`Delete generation job ${job.jobId}`}
                        className="text-[var(--ism-danger)]"
                        onClick={() => {
                          if (window.confirm("Permanently delete this generation job and its alternatives? Drafts and published timetables created from it remain intact.")) {
                            void dataManagementApi.deleteGenerationJob(job.jobId)
                              .then(() => {
                                void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "generation-jobs"] });
                                toast.notify({ title: "Generation job deleted", tone: "success" });
                              })
                              .catch((err) => toast.notify({ title: "Could not delete job", description: err instanceof ApiClientError ? err.message : "Please try again.", tone: "danger" }));
                          }
                        }}
                      >
                        <Trash2 className="h-3.5 w-3.5" />
                      </Button>
                    )}
                    {job.status === "FAILED" && !activeJob && ready && (
                      <Button
                        variant="ghost"
                        size="sm"
                        onClick={() => {
                          resetPendingKey();
                          setRequestedAlternatives(job.requestedAlternatives);
                          setExecutionMode(job.executionMode);
                          setTimeBudgetSeconds(job.timeBudgetSeconds);
                          navigate("/app/generate");
                          submitMut.mutate();
                        }}
                      >
                        Retry
                      </Button>
                    )}
                  </div>
                </div>
              ))}
            </div>
          )}

          {historyQuery.data && historyQuery.data.totalPages > 1 && (
            <div className="flex items-center justify-between pt-2">
              <Button
                variant="outline"
                size="sm"
                disabled={historyPage === 0}
                onClick={() => setHistoryPage((p) => Math.max(0, p - 1))}
              >
                Previous
              </Button>
              <span className={cn("text-[12.5px] text-[var(--ism-text-secondary)] tabular-nums")}>
                Page {historyPage + 1} of {historyQuery.data.totalPages}
              </span>
              <Button
                variant="outline"
                size="sm"
                disabled={historyPage + 1 >= historyQuery.data.totalPages}
                onClick={() => setHistoryPage((p) => p + 1)}
              >
                Next
              </Button>
            </div>
          )}
        </Card>
      </div>

      {/* Cancel confirmation dialog */}
      <Dialog
        open={Boolean(cancelTarget)}
        onClose={() => setCancelTarget(null)}
        title="Cancel generation job?"
        description="The worker will stop at the next safe checkpoint. Any completed alternatives from earlier runs stay preserved."
      >
        <div className="flex justify-end gap-2">
          <Button variant="outline" onClick={() => setCancelTarget(null)}>Keep running</Button>
          <Button
            variant="danger"
            disabled={cancelMut.isPending}
            onClick={() => cancelTarget && cancelMut.mutate(cancelTarget.jobId)}
          >
            {cancelMut.isPending ? "Cancelling…" : "Confirm cancel"}
          </Button>
        </div>
      </Dialog>
    </div>
  );
}
