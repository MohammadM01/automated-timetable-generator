import { useEffect, useMemo, useRef, useState } from "react";
import { Link, useNavigate, useParams } from "react-router-dom";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  AlertTriangle,
  ArrowLeft,
  BarChart3,
  CheckCircle2,
  GitCompare,
  Maximize2,
  Minimize2,
  Search,
  Sparkles,
} from "lucide-react";
import { Badge, Card, Skeleton } from "../../components/ui/Card";
import { Button } from "../../components/ui/Button";
import { Dialog } from "../../components/ui/Dialog";
import { Field, Input } from "../../components/ui/Input";
import { ErrorPanel, useToast } from "../../components/ui/Feedback";
import { timetableApi } from "../my-timetables/timetableApi";
import { ApiClientError } from "../../lib/api/client";
import { cn } from "../../lib/utilities/cn";
import { humanizeCode } from "../../lib/schoolConfig/helpers";
import { TimetableGrid, type SelectedLessonDetail } from "../timetables/TimetableGrid";
import { type TeacherDisplayMode, useTeacherDisplayMode } from "../timetables/teacherDisplay";
import { LessonDetailsDialog, SubjectLegend } from "../timetables/TimetableExtras";
import { useAuth } from "../auth/AuthProvider";
import { generationApi } from "./generationApi";
import {
  buildClassDisplayModel,
  buildTeacherDisplayModel,
  computeScheduleAnalytics,
  diffAlternativePlacements,
  formatDurationMs,
  indexSchedule,
} from "./timetableTransform";
import { ConsolidatedTimetableMatrix } from "./ConsolidatedTimetableMatrix";
import { ScheduleAnalyticsPanel } from "./ScheduleAnalyticsPanel";
import { isActiveJobStatus, SOFT_CONSTRAINT_LABELS } from "../../types/generationApi";

type ViewerMode = "class" | "teacher" | "all-classes" | "all-teachers" | "compare" | "analytics";

export default function JobDetailPage() {
  const { jobId = "" } = useParams();
  const { user } = useAuth();
  const schoolId = user?.membership.schoolId ?? "";
  const containerRef = useRef<HTMLDivElement>(null);
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const toast = useToast();
  const [draftAltId, setDraftAltId] = useState<string | null>(null);
  const [draftName, setDraftName] = useState("");

  const createDraftMut = useMutation({
    mutationFn: () => timetableApi.createDraft({ jobId, alternativeId: draftAltId!, name: draftName.trim() }),
    onSuccess: (res) => {
      setDraftAltId(null);
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "timetables"] });
      toast.notify({ title: `Draft "${res.data.version.name}" created`, tone: "success" });
      navigate(`/app/timetables/${res.data.version.id}`);
    },
    onError: (err) => {
      setDraftAltId(null);
      toast.notify({ title: "Could not create draft", description: err instanceof Error ? err.message : undefined, tone: "danger" });
    },
  });

  const [primaryAltId, setPrimaryAltId] = useState<string>("");
  const [compareAltId, setCompareAltId] = useState<string>("");
  const [mode, setMode] = useState<ViewerMode>("class");
  const [selectedClassId, setSelectedClassId] = useState("");
  const [selectedTeacherId, setSelectedTeacherId] = useState("");
  const [standardFilter, setStandardFilter] = useState("ALL");
  const [search, setSearch] = useState("");
  const [compact, setCompact] = useState(false);
  const [teacherDisplayMode, setTeacherDisplayMode] = useTeacherDisplayMode();
  const [advancedOpen, setAdvancedOpen] = useState(false);
  const [resuming, setResuming] = useState(false);
  const [resumeError, setResumeError] = useState<string | null>(null);
  const autoExecutedRef = useRef<Set<string>>(new Set());
  const leftCompareRef = useRef<HTMLDivElement>(null);
  const rightCompareRef = useRef<HTMLDivElement>(null);
  const syncingScrollRef = useRef(false);

  function syncCompareScroll(source: "left" | "right") {
    if (syncingScrollRef.current) return;
    const from = source === "left" ? leftCompareRef.current : rightCompareRef.current;
    const to = source === "left" ? rightCompareRef.current : leftCompareRef.current;
    if (!from || !to) return;
    syncingScrollRef.current = true;
    to.scrollTop = from.scrollTop;
    to.scrollLeft = from.scrollLeft;
    requestAnimationFrame(() => {
      syncingScrollRef.current = false;
    });
  }
  const [highlightCode, setHighlightCode] = useState("");
  const [selectedLesson, setSelectedLesson] = useState<SelectedLessonDetail | null>(null);
  const [fullscreen, setFullscreen] = useState(false);

  const jobQuery = useQuery({
    queryKey: ["school", schoolId, "generation-job", jobId],
    queryFn: ({ signal }) => generationApi.getJob(jobId, signal),
    enabled: Boolean(schoolId && jobId),
    refetchInterval: (q) => (isActiveJobStatus(q.state.data?.status) ? 2000 : false),
  });

  function resumeQueuedJob(targetJobId: string) {
    if (resuming) return;
    setResuming(true);
    setResumeError(null);
    void generationApi
      .executeJob(targetJobId)
      .then((updated) => {
        void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "generation-job", targetJobId] });
        void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "generation-job-alts", targetJobId] });
        void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "generation-jobs"] });
        if (updated.status === "QUEUED") {
          setResumeError(
            updated.safeMessage ?? "Job is still queued (another generation may be running). Try Resume again shortly."
          );
        } else if (updated.status === "SUCCEEDED" || updated.status === "PARTIALLY_SUCCEEDED") {
          toast.notify({
            title: `Timetable ready (${updated.returnedAlternatives}/${updated.requestedAlternatives} options)`,
            tone: "success",
          });
        }
      })
      .catch((err) => {
        setResumeError(
          err instanceof ApiClientError
            ? err.message
            : "Could not resume generation. Please check your connection and retry."
        );
      })
      .finally(() => setResuming(false));
  }

  useEffect(() => {
    const j = jobQuery.data;
    if (!j || j.status !== "QUEUED") return;
    if (autoExecutedRef.current.has(j.jobId)) return;
    autoExecutedRef.current.add(j.jobId);
    resumeQueuedJob(j.jobId);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [jobQuery.data?.jobId, jobQuery.data?.status]);

  const altsQuery = useQuery({
    queryKey: ["school", schoolId, "generation-job-alts", jobId],
    queryFn: ({ signal }) => generationApi.listAlternatives(jobId, signal),
    enabled: Boolean(schoolId && jobId && jobQuery.data && !isActiveJobStatus(jobQuery.data.status)),
  });

  const metaQuery = useQuery({
    queryKey: ["school", schoolId, "generation-job-meta", jobId],
    queryFn: ({ signal }) => generationApi.getMetadata(jobId, signal),
    enabled: Boolean(schoolId && jobId),
    retry: false,
  });

  const alternatives = useMemo(() => altsQuery.data?.items ?? [], [altsQuery.data]);

  useEffect(() => {
    if (alternatives.length > 0 && !alternatives.some((a) => a.alternativeId === primaryAltId)) {
      setPrimaryAltId(alternatives[0].alternativeId);
    }
    if (alternatives.length > 1 && !alternatives.some((a) => a.alternativeId === compareAltId)) {
      setCompareAltId(alternatives[1].alternativeId);
    }
  }, [alternatives, primaryAltId, compareAltId]);

  const primaryPlacementsQuery = useQuery({
    queryKey: ["school", schoolId, "generation-placements", jobId, primaryAltId],
    queryFn: ({ signal }) => generationApi.getPlacements(jobId, primaryAltId, signal),
    enabled: Boolean(schoolId && jobId && primaryAltId),
  });

  const comparePlacementsQuery = useQuery({
    queryKey: ["school", schoolId, "generation-placements", jobId, compareAltId],
    queryFn: ({ signal }) => generationApi.getPlacements(jobId, compareAltId, signal),
    enabled: Boolean(schoolId && jobId && compareAltId && mode === "compare"),
  });

  const meta = metaQuery.data;
  useEffect(() => {
    if (!meta) return;
    if (!selectedClassId && meta.classes.length > 0) setSelectedClassId(meta.classes[0].classSectionId);
    if (!selectedTeacherId && meta.teachers.length > 0) setSelectedTeacherId(meta.teachers[0].teacherId);
  }, [meta, selectedClassId, selectedTeacherId]);

  const indexedPrimary = useMemo(
    () => (meta && primaryPlacementsQuery.data ? indexSchedule(meta, primaryPlacementsQuery.data.lessons) : null),
    [meta, primaryPlacementsQuery.data]
  );

  const indexedCompare = useMemo(
    () => (meta && comparePlacementsQuery.data ? indexSchedule(meta, comparePlacementsQuery.data.lessons) : null),
    [meta, comparePlacementsQuery.data]
  );

  const diffKeys = useMemo(() => {
    if (mode !== "compare" || !primaryPlacementsQuery.data || !comparePlacementsQuery.data) return null;
    return diffAlternativePlacements(primaryPlacementsQuery.data.lessons, comparePlacementsQuery.data.lessons);
  }, [mode, primaryPlacementsQuery.data, comparePlacementsQuery.data]);

  const analytics = useMemo(
    () => (indexedPrimary && primaryPlacementsQuery.data ? computeScheduleAnalytics(indexedPrimary, primaryPlacementsQuery.data.lessons) : null),
    [indexedPrimary, primaryPlacementsQuery.data]
  );

  const standards = useMemo(() => {
    if (!meta) return [];
    const seen = new Map<string, string>();
    for (const c of meta.classes) seen.set(c.standardId, c.standardName);
    return Array.from(seen.entries()).map(([id, name]) => ({ id, name }));
  }, [meta]);

  const filteredClasses = useMemo(() => {
    const q = search.trim().toLowerCase();
    return (meta?.classes ?? []).filter(
      (c) => (standardFilter === "ALL" || c.standardId === standardFilter) && (!q || `${c.displayName} ${c.standardName}`.toLowerCase().includes(q))
    );
  }, [meta, standardFilter, search]);

  const filteredTeachers = useMemo(() => {
    const q = search.trim().toLowerCase();
    return (meta?.teachers ?? []).filter((t) => !q || `${t.displayName} ${t.teacherCode}`.toLowerCase().includes(q));
  }, [meta, search]);

  const bestAlt = useMemo(() => {
    const valid = alternatives.filter((a) => a.valid && a.hardViolationCount === 0);
    if (valid.length === 0) return null;
    return valid.reduce((best, cur) => {
      if (best.qualityScore == null) return cur;
      if (cur.qualityScore == null) return best;
      return cur.qualityScore < best.qualityScore ? cur : best;
    });
  }, [alternatives]);

  const activeAlt = alternatives.find((a) => a.alternativeId === primaryAltId) ?? null;

  async function toggleFullscreen() {
    if (!document.fullscreenElement && containerRef.current?.requestFullscreen) {
      await containerRef.current.requestFullscreen();
      setFullscreen(true);
    } else if (document.fullscreenElement) {
      await document.exitFullscreen();
      setFullscreen(false);
    }
  }

  useEffect(() => {
    const onFs = () => setFullscreen(Boolean(document.fullscreenElement));
    document.addEventListener("fullscreenchange", onFs);
    return () => document.removeEventListener("fullscreenchange", onFs);
  }, []);

  if (jobQuery.isLoading) {
    return (
      <div className="space-y-4">
        <Skeleton className="h-10 w-64" />
        <Skeleton className="h-40 w-full" />
        <Skeleton className="h-96 w-full" />
      </div>
    );
  }

  if (jobQuery.error) {
    const err = jobQuery.error instanceof ApiClientError ? jobQuery.error : null;
    return (
      <ErrorPanel
        title="Could not load generation job"
        message={err?.message ?? "Job not found or access denied."}
        correlationId={err?.correlationId}
      />
    );
  }

  const job = jobQuery.data!;
  const workingDayNumbers = (meta?.days ?? []).filter((d) => d.workingDay).map((d) => d.dayOfWeek);

  const legendItems = (meta?.subjects ?? []).map((s) => ({
    code: s.code,
    label: s.name,
    color: s.colorHex,
  }));

  return (
    <div ref={containerRef} className={cn("space-y-5", fullscreen && "bg-[var(--ism-bg)] p-5 overflow-auto")}>
      {/* Header */}
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <Link to="/app/generate" className="inline-flex items-center gap-1 text-[12.5px] font-medium text-[var(--ism-primary-text)] hover:underline">
            <ArrowLeft className="h-3.5 w-3.5" /> Back to generation history
          </Link>
          <div className="mt-1 flex flex-wrap items-center gap-2">
            <h1 className="text-[22px] font-semibold tracking-[-0.025em] text-[var(--ism-text)]">
              Generation run
            </h1>
            <Badge tone={job.status === "SUCCEEDED" ? "success" : job.status === "FAILED" || job.status === "INFEASIBLE" ? "danger" : "warning"}>
              {humanizeCode(job.status)}
            </Badge>
            {job.status === "QUEUED" && (
        <Card className="border-[var(--ism-info-border)] bg-[var(--ism-info-bg)] p-4 flex flex-wrap items-center justify-between gap-3">
          <div>
            <p className="font-semibold text-[var(--ism-text)]">Generation job is queued</p>
            <p className="text-[13px] text-[var(--ism-text-secondary)]">
              {resumeError ?? job.safeMessage ?? "Click Resume generation if it does not start automatically."}
            </p>
          </div>
          <Button size="sm" variant="primary" loading={resuming} onClick={() => resumeQueuedJob(job.jobId)}>
            Resume generation
          </Button>
        </Card>
      )}

      {resumeError && job.status !== "QUEUED" && (
        <ErrorPanel title="Could not resume generation" message={resumeError} onRetry={() => resumeQueuedJob(job.jobId)} />
      )}

      {job.stale && (
              <Badge tone="warning">
                <AlertTriangle className="h-3 w-3" /> Read-only stale snapshot (r{job.snapshotConfigRevision} vs r{job.currentConfigRevision})
              </Badge>
            )}
          </div>
          <p className="mt-1 text-[12.5px] text-[var(--ism-text-secondary)] tabular-nums">
            {job.returnedAlternatives} of {job.requestedAlternatives} option{job.requestedAlternatives === 1 ? "" : "s"} ready · Completed in {formatDurationMs(job.totalDurationMs)}
            {meta ? ` · Profile: ${meta.ruleProfileName}` : ""}
          </p>
        </div>
        <div className="flex flex-wrap gap-2">
          <Button variant="outline" size="sm" onClick={() => void toggleFullscreen()}>
            {fullscreen ? <Minimize2 className="h-3.5 w-3.5" /> : <Maximize2 className="h-3.5 w-3.5" />}
            {fullscreen ? "Exit fullscreen" : "Fullscreen"}
          </Button>
          <Link to="/app/generate">
            <Button variant="secondary" size="sm">
              <Sparkles className="h-3.5 w-3.5" /> Generate new set
            </Button>
          </Link>
          {activeAlt && activeAlt.valid && activeAlt.hardViolationCount === 0 && (
            <Button
              size="sm"
              onClick={() => {
                setDraftAltId(activeAlt.alternativeId);
                setDraftName(`Draft from ${activeAlt.alternativeCode}`);
              }}
            >
              Create editable draft
            </Button>
          )}
        </div>
      </div>

      {job.status === "QUEUED" && (
        <Card className="border-[var(--ism-info-border)] bg-[var(--ism-info-bg)] p-4 flex flex-wrap items-center justify-between gap-3">
          <div>
            <p className="font-semibold text-[var(--ism-text)]">Generation job is queued</p>
            <p className="text-[13px] text-[var(--ism-text-secondary)]">
              {resumeError ?? job.safeMessage ?? "Click Resume generation if it does not start automatically."}
            </p>
          </div>
          <Button size="sm" variant="primary" loading={resuming} onClick={() => resumeQueuedJob(job.jobId)}>
            Resume generation
          </Button>
        </Card>
      )}

      {resumeError && job.status !== "QUEUED" && (
        <ErrorPanel title="Could not resume generation" message={resumeError} onRetry={() => resumeQueuedJob(job.jobId)} />
      )}

      {job.stale && (
        <div className="rounded-lg border border-[var(--ism-warning-border)] bg-[var(--ism-warning-bg)] px-4 py-2.5 text-[13px] text-[var(--ism-text)]">
          <strong>Historical read-only view:</strong> School settings have changed since this timetable was generated (saved v{job.snapshotConfigRevision}, current v{job.currentConfigRevision}). Displayed names, breaks, and periods reflect the original schedule version.
        </div>
      )}

      {metaQuery.error && (
        <ErrorPanel
          title="Historical display metadata unavailable"
          message="This job does not include immutable display metadata. Raw placements are never mixed with current mutable school settings."
        />
      )}

      {/* Option Cards */}
      {alternatives.length > 0 && (
        <div className="space-y-2.5">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <h2 className="text-[15px] font-semibold text-[var(--ism-text)]">
              Schedule options ({alternatives.length})
            </h2>
            <span className="text-[12px] text-[var(--ism-text-secondary)]">
              Lower balance score means fewer idle periods and smoother days.
            </span>
          </div>
          <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-5">
            {alternatives.map((alt) => {
              const selected = alt.alternativeId === primaryAltId;
              const isBest = bestAlt?.alternativeId === alt.alternativeId;
              const idleItem = alt.qualityBreakdown.find((q) => (q.constraintId ?? q.code) === "CON_S02");
              const idleRaw = idleItem ? (idleItem.rawPenalty ?? idleItem.rawUnits ?? 0) : null;
              return (
                <button
                  key={alt.alternativeId}
                  type="button"
                  onClick={() => setPrimaryAltId(alt.alternativeId)}
                  className={cn(
                    "rounded-xl border p-3.5 text-left transition-all cursor-pointer",
                    selected
                      ? "border-[var(--ism-primary)] bg-[var(--ism-primary-soft)]/50 shadow-[var(--ism-shadow-xs)]"
                      : "border-[var(--ism-border)] bg-[var(--ism-surface)] hover:border-[var(--ism-border-strong)]"
                  )}
                >
                  <div className="flex items-center justify-between gap-1.5">
                    <span className="text-[14px] font-semibold text-[var(--ism-text)]">
                      Option {alt.rank}
                    </span>
                    {isBest && <Badge tone="success">Recommended</Badge>}
                  </div>
                  <div className="mt-2 flex items-baseline justify-between gap-2">
                    <div>
                      <p className="text-[10.5px] uppercase tracking-wide text-[var(--ism-text-muted)]">Schedule quality</p>
                      <p className="text-[20px] font-semibold tabular-nums text-[var(--ism-text)]">
                        {alt.qualityScore ?? "—"}
                      </p>
                    </div>
                    <div className="text-right text-[11.5px] text-[var(--ism-text-secondary)] tabular-nums">
                      {idleRaw != null && <p>{idleRaw} idle</p>}
                      <p>{formatDurationMs(alt.generationDurationMs)}</p>
                    </div>
                  </div>
                  <div className="mt-2 flex flex-wrap gap-1">
                    <Badge tone={alt.valid && alt.hardViolationCount === 0 ? "success" : "danger"} className="text-[10.5px]">
                      <CheckCircle2 className="h-2.5 w-2.5" /> {alt.hardViolationCount} conflicts
                    </Badge>
                    {alt.optimalProven && (
                      <Badge tone="brand" className="text-[10.5px]">Best possible</Badge>
                    )}
                  </div>
                </button>
              );
            })}
          </div>
        </div>
      )}

      {/* Principal-friendly Schedule Quality Summary + Expandable Advanced Details */}
      {activeAlt && activeAlt.qualityBreakdown.length > 0 && (() => {
        const findRaw = (cid: string) => {
          const item = activeAlt.qualityBreakdown.find((q) => (q.constraintId ?? q.code) === cid);
          return item ? (item.rawPenalty ?? item.rawUnits ?? 0) : null;
        };
        const idle = findRaw("CON_S02");
        const balance = findRaw("CON_S01");
        const repeats = findRaw("CON_S09");
        const spread = findRaw("CON_S03");
        return (
          <Card className="p-4 space-y-3">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="flex flex-wrap items-center gap-3 text-[12.5px]">
                <span className="font-semibold text-[var(--ism-text)]">Option {activeAlt.rank} summary</span>
                {idle != null && <span className="text-[var(--ism-text-secondary)] tabular-nums">Teacher idle periods: <strong className="text-[var(--ism-text)]">{idle}</strong></span>}
                {balance != null && <span className="text-[var(--ism-text-secondary)] tabular-nums">Workload balance score: <strong className="text-[var(--ism-text)]">{balance}</strong></span>}
                {spread != null && <span className="text-[var(--ism-text-secondary)] tabular-nums">Same-day subject extras: <strong className="text-[var(--ism-text)]">{spread}</strong></span>}
                {repeats != null && <span className="text-[var(--ism-text-secondary)] tabular-nums">Repeated back-to-back: <strong className="text-[var(--ism-text)]">{repeats}</strong></span>}
              </div>
              <button
                type="button"
                aria-expanded={advancedOpen}
                onClick={() => setAdvancedOpen((v) => !v)}
                className="text-[12px] font-medium text-[var(--ism-primary-text)] hover:underline cursor-pointer"
              >
                {advancedOpen ? "Hide advanced details" : "Advanced details"}
              </button>
            </div>
            {advancedOpen && (
              <div className="border-t border-[var(--ism-border)] pt-3 space-y-2.5">
                <p className="text-[11.5px] text-[var(--ism-text-muted)] tabular-nums">
                  Code: {activeAlt.alternativeCode} · Repeatability seed: {activeAlt.seed} (run {job.randomSeed}) · Settings v{job.snapshotConfigRevision}
                  {job.terminationReason ? ` · Completion: ${humanizeCode(job.terminationReason)}` : ""} · Difference vs others: {activeAlt.minDiversityPct.toFixed(1)}%
                </p>
                <div className="flex flex-wrap gap-2">
                  {activeAlt.qualityBreakdown.map((item, idx) => {
                    const id = item.constraintId ?? item.code ?? `rule-${idx}`;
                    const label =
                      (item.constraintId ? SOFT_CONSTRAINT_LABELS[item.constraintId] : undefined) ??
                      item.label ??
                      item.constraintId ??
                      item.code ??
                      "Schedule rule";
                    const raw = item.rawPenalty ?? item.rawUnits ?? 0;
                    return (
                      <div
                        key={id}
                        className="rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/35 px-2.5 py-1.5 text-[11.5px] tabular-nums"
                        title={item.constraintId ? `${item.constraintId}: ${label}` : label}
                      >
                        <span className="font-medium text-[var(--ism-text)]">{label}</span>{" "}
                        <span className="text-[var(--ism-text-secondary)]">
                          {raw}×{item.weight} = <strong className="text-[var(--ism-text)]">{item.weightedPenalty}</strong>
                        </span>
                      </div>
                    );
                  })}
                </div>
              </div>
            )}
          </Card>
        );
      })()}

      {/* View Switcher & Filters */}
      {meta && indexedPrimary && (
        <Card className="p-4 sm:p-5 space-y-4">
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div className="flex flex-wrap gap-1 rounded-lg bg-[var(--ism-surface-muted)] p-1">
              {[
                { id: "class" as const, label: "Class view" },
                { id: "teacher" as const, label: "Teacher view" },
                { id: "all-classes" as const, label: "All classes" },
                { id: "all-teachers" as const, label: "All teachers" },
                ...(alternatives.length > 1 ? [{ id: "compare" as const, label: "Compare", icon: GitCompare }] : []),
                { id: "analytics" as const, label: "Analytics", icon: BarChart3 },
              ].map((t) => (
                <button
                  key={t.id}
                  type="button"
                  onClick={() => setMode(t.id)}
                  className={cn(
                    "inline-flex items-center gap-1 rounded-md px-2.5 py-1.5 text-[12.5px] font-medium cursor-pointer transition-colors",
                    mode === t.id
                      ? "bg-[var(--ism-surface)] text-[var(--ism-primary-text)] shadow-[var(--ism-shadow-xs)]"
                      : "text-[var(--ism-text-secondary)] hover:text-[var(--ism-text)]"
                  )}
                >
                  {t.label}
                </button>
              ))}
            </div>

            {mode !== "analytics" && (
              <div className="flex flex-wrap items-center gap-2">
                <div className="relative">
                  <Search className="pointer-events-none absolute left-2.5 top-1/2 h-3.5 w-3.5 -translate-y-1/2 text-[var(--ism-text-muted)]" />
                  <Input
                    value={search}
                    onChange={(e) => setSearch(e.target.value)}
                    placeholder="Filter classes / teachers…"
                    className="h-8 w-52 pl-8 text-[12.5px]"
                  />
                </div>
                {(mode === "class" || mode === "all-classes" || mode === "compare") && (
                  <select
                    aria-label="Filter by standard"
                    value={standardFilter}
                    onChange={(e) => setStandardFilter(e.target.value)}
                    className="h-8 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2 text-[12.5px]"
                  >
                    <option value="ALL">All standards</option>
                    {standards.map((s) => (
                      <option key={s.id} value={s.id}>{s.name}</option>
                    ))}
                  </select>
                )}
                {mode === "class" && (
                  <select
                    aria-label="Select class timetable"
                    value={selectedClassId}
                    onChange={(e) => setSelectedClassId(e.target.value)}
                    className="h-8 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5 text-[12.5px]"
                  >
                    {filteredClasses.map((c) => (
                      <option key={c.classSectionId} value={c.classSectionId}>{c.displayName}</option>
                    ))}
                  </select>
                )}
                {mode === "teacher" && (
                  <select
                    aria-label="Select teacher timetable"
                    value={selectedTeacherId}
                    onChange={(e) => setSelectedTeacherId(e.target.value)}
                    className="h-8 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5 text-[12.5px]"
                  >
                    {filteredTeachers.map((t) => (
                      <option key={t.teacherId} value={t.teacherId}>
                        {t.displayName} ({t.teacherCode}){t.principalProfile ? " — Principal" : ""}
                      </option>
                    ))}
                  </select>
                )}
                {mode === "compare" && (
                  <select
                    aria-label="Compare against alternative"
                    value={compareAltId}
                    onChange={(e) => setCompareAltId(e.target.value)}
                    className="h-8 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5 text-[12.5px]"
                  >
                    {alternatives
                      .filter((a) => a.alternativeId !== primaryAltId)
                      .map((a) => (
                        <option key={a.alternativeId} value={a.alternativeId}>
                          vs #{a.rank} {a.alternativeCode} (pen {a.qualityScore ?? "—"})
                        </option>
                      ))}
                  </select>
                )}
                <select
              aria-label="Teacher name display"
              value={teacherDisplayMode}
              onChange={(e) => setTeacherDisplayMode(e.target.value as TeacherDisplayMode)}
              className="h-8 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2 text-[12px] text-[var(--ism-text)]"
            >
              <option value="FULL_NAMES">Full names</option>
              <option value="CODES">Teacher codes</option>
              <option value="FULL_NAMES_WITH_CODES">Full names + codes</option>
            </select>
            <Button variant="outline" size="sm" onClick={() => setCompact((v) => !v)}>
                  {compact ? "Comfortable" : "Compact"}
                </Button>
              </div>
            )}
          </div>

          {primaryPlacementsQuery.isLoading ? (
            <Skeleton className="h-80 w-full" />
          ) : mode === "class" ? (
            <>
              <TimetableGrid
                model={buildClassDisplayModel(indexedPrimary, selectedClassId, undefined, teacherDisplayMode)}
                compact={compact}
                highlightCode={highlightCode}
                onSelectLesson={setSelectedLesson}
              />
              <SubjectLegend items={legendItems} selectedCode={highlightCode} onSelect={setHighlightCode} />
            </>
          ) : mode === "teacher" ? (
            <>
              <TimetableGrid
                model={buildTeacherDisplayModel(indexedPrimary, selectedTeacherId)}
                compact={compact}
                highlightCode={highlightCode}
                onSelectLesson={setSelectedLesson}
              />
              <SubjectLegend items={legendItems} selectedCode={highlightCode} onSelect={setHighlightCode} />
            </>
          ) : mode === "all-classes" ? (
            <ConsolidatedTimetableMatrix
              indexed={indexedPrimary}
              mode="classes"
              compact={compact}
              teacherDisplayMode={teacherDisplayMode}
              standardFilter={standardFilter}
              search={search}
              onSelectEntity={(id) => {
                setSelectedClassId(id);
                setMode("class");
              }}
            />
          ) : mode === "all-teachers" ? (
            <ConsolidatedTimetableMatrix
              indexed={indexedPrimary}
              mode="teachers"
              compact={compact}
              teacherDisplayMode={teacherDisplayMode}
              search={search}
              onSelectEntity={(id) => {
                setSelectedTeacherId(id);
                setMode("teacher");
              }}
            />
          ) : mode === "compare" ? (
            <div className="space-y-3">
              {(() => {
                const otherAlt = alternatives.find((a) => a.alternativeId === compareAltId);
                const getRaw = (alt: typeof activeAlt | undefined, cid: string) => {
                  const found = alt?.qualityBreakdown.find((q) => (q.constraintId ?? q.code) === cid);
                  return found ? (found.rawPenalty ?? found.rawUnits ?? 0) : "—";
                };
                return (
                  <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-5 text-[12.5px]">
                    <div className="rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/30 p-3">
                      <p className="text-[11px] text-[var(--ism-text-muted)]">Changed placements</p>
                      <p className="mt-0.5 text-[17px] font-semibold tabular-nums">{diffKeys?.size ?? 0}</p>
                    </div>
                    <div className="rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/30 p-3">
                      <p className="text-[11px] text-[var(--ism-text-muted)]">Conflicts (Opt {activeAlt?.rank} / {otherAlt?.rank})</p>
                      <p className="mt-0.5 text-[17px] font-semibold tabular-nums text-[var(--ism-success)]">
                        {activeAlt?.hardViolationCount ?? 0} / {otherAlt?.hardViolationCount ?? 0}
                      </p>
                    </div>
                    <div className="rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/30 p-3">
                      <p className="text-[11px] text-[var(--ism-text-muted)]">Teacher idle periods</p>
                      <p className="mt-0.5 text-[17px] font-semibold tabular-nums">
                        {getRaw(activeAlt, "CON_S02")} / {getRaw(otherAlt, "CON_S02")}
                      </p>
                    </div>
                    <div className="rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/30 p-3">
                      <p className="text-[11px] text-[var(--ism-text-muted)]">Workload balance</p>
                      <p className="mt-0.5 text-[17px] font-semibold tabular-nums">
                        {getRaw(activeAlt, "CON_S01")} / {getRaw(otherAlt, "CON_S01")}
                      </p>
                    </div>
                    <div className="rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/30 p-3">
                      <p className="text-[11px] text-[var(--ism-text-muted)]">Repeated subjects</p>
                      <p className="mt-0.5 text-[17px] font-semibold tabular-nums">
                        {getRaw(activeAlt, "CON_S09")} / {getRaw(otherAlt, "CON_S09")}
                      </p>
                    </div>
                  </div>
                );
              })()}
              {comparePlacementsQuery.isLoading || !indexedCompare ? (
                <Skeleton className="h-72 w-full" />
              ) : (
                <div className="grid gap-4 xl:grid-cols-2">
                  <div className="space-y-2 min-w-0">
                    <h3 className="text-[13.5px] font-semibold text-[var(--ism-text)]">
                      Option {activeAlt?.rank} · Score {activeAlt?.qualityScore ?? "—"}
                    </h3>
                    <div
                      ref={leftCompareRef}
                      onScroll={() => syncCompareScroll("left")}
                      className="max-h-[60vh] overflow-auto rounded-lg border border-[var(--ism-border)]"
                    >
                      <ConsolidatedTimetableMatrix
                        indexed={indexedPrimary}
                        mode="classes"
                        compact
                        standardFilter={standardFilter}
                        search={search}
                        changedKeys={diffKeys}
                      />
                    </div>
                  </div>
                  <div className="space-y-2 min-w-0">
                    <h3 className="text-[13.5px] font-semibold text-[var(--ism-text)]">
                      Option {alternatives.find((a) => a.alternativeId === compareAltId)?.rank ?? "—"} · Score{" "}
                      {alternatives.find((a) => a.alternativeId === compareAltId)?.qualityScore ?? "—"}
                    </h3>
                    <div
                      ref={rightCompareRef}
                      onScroll={() => syncCompareScroll("right")}
                      className="max-h-[60vh] overflow-auto rounded-lg border border-[var(--ism-border)]"
                    >
                      <ConsolidatedTimetableMatrix
                        indexed={indexedCompare}
                        mode="classes"
                        compact
                        standardFilter={standardFilter}
                        search={search}
                        changedKeys={diffKeys}
                      />
                    </div>
                  </div>
                </div>
              )}
            </div>
          ) : analytics ? (
            <ScheduleAnalyticsPanel
              analytics={analytics}
              workingDayNumbers={workingDayNumbers}
              classClashCount={indexedPrimary.classClashCount}
              teacherClashCount={indexedPrimary.teacherClashCount}
              onSelectTeacher={(id) => {
                setSelectedTeacherId(id);
                setMode("teacher");
              }}
            />
          ) : null}
        </Card>
      )}

      <LessonDetailsDialog detail={selectedLesson} onClose={() => setSelectedLesson(null)} />

      <Dialog
        open={Boolean(draftAltId)}
        onClose={() => setDraftAltId(null)}
        title="Create editable draft"
        description="Creates an independent editable copy of this validated alternative. The original generated timetable remains immutable."
      >
        <form
          className="space-y-4"
          onSubmit={(e) => {
            e.preventDefault();
            createDraftMut.mutate();
          }}
        >
          <Field label="Draft name" htmlFor="new-draft-name" required>
            <Input
              id="new-draft-name"
              value={draftName}
              onChange={(e) => setDraftName(e.target.value)}
              required
              minLength={2}
              maxLength={120}
            />
          </Field>
          <div className="flex justify-end gap-2">
            <Button type="button" variant="outline" onClick={() => setDraftAltId(null)}>Cancel</Button>
            <Button type="submit" disabled={createDraftMut.isPending}>
              {createDraftMut.isPending ? "Creating…" : "Create draft"}
            </Button>
          </div>
        </form>
      </Dialog>
    </div>
  );
}
