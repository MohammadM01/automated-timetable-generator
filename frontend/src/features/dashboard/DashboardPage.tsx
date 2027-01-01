import { useEffect, useMemo, useState } from "react";
import { Link, useLocation, useOutletContext } from "react-router-dom";
import { useQuery } from "@tanstack/react-query";
import { motion } from "motion/react";
import {
  AlertTriangle,
  ArrowRight,
  BookOpen,
  CalendarClock,
  CheckCircle2,
  ChevronRight,
  Circle,
  Upload,
  GraduationCap,
  Lock,
  RefreshCw,
  ShieldAlert,
  Users,
} from "lucide-react";
import { Badge, Card, Skeleton } from "../../components/ui/Card";
import { Button } from "../../components/ui/Button";
import { ErrorPanel } from "../../components/ui/Feedback";
import { ApiClientError } from "../../lib/api/client";
import { cn, formatNumber } from "../../lib/utilities/cn";
import { compareAcademicNatural } from "../../lib/utilities/naturalSort";
import { useAuth } from "../auth/AuthProvider";
import type { AppShellContext } from "../../app/layouts/AppShell";
import { generationApi } from "../generation/generationApi";
import { substitutionsApi } from "../substitutions/substitutionsApi";
import { formatDurationMs } from "../generation/timetableTransform";
import { timetableApi } from "../my-timetables/timetableApi";
import { dashboardApi } from "./dashboardApi";
import { PrincipalOnboardingCard } from "./PrincipalOnboardingCard";

function statusTone(status: string): "success" | "warning" | "danger" | "neutral" | "info" {
  switch (status) {
    case "COMPLETE":
    case "SUCCEEDED":
    case "PUBLISHED":
      return "success";
    case "PARTIAL":
    case "WARNING":
    case "PARTIALLY_SUCCEEDED":
    case "TIMED_OUT":
      return "warning";
    case "BLOCKED":
    case "INVALID":
    case "FAILED":
    case "INFEASIBLE":
      return "danger";
    case "NOT_IMPLEMENTED":
    case "QUEUED":
    case "RUNNING":
      return "info";
    default:
      return "neutral";
  }
}

function humanStatus(status: string): string {
  switch (status) {
    case "COMPLETE": return "Complete";
    case "MISSING": return "Incomplete";
    case "PARTIAL": return "Incomplete";
    case "WARNING": return "Warning";
    case "BLOCKED": return "Blocked";
    case "NOT_IMPLEMENTED": return "Unavailable";
    default: return status;
  }
}

function humanCategory(category: string): string {
  return category
    .toLowerCase()
    .split("_")
    .map((w) => w.charAt(0).toUpperCase() + w.slice(1))
    .join(" ");
}

function categoryRoute(category: string): string | null {
  switch (category.toUpperCase()) {
    case "ACADEMIC_YEAR":
    case "SCHOOL_PROFILE":
    case "SCHOOL_SETTINGS":
      return "/app/school-settings";
    case "CALENDAR":
    case "ACADEMIC_CALENDAR":
      return "/app/calendar";
    case "TEACHERS":
    case "PRINCIPAL_PROFILE":
    case "TEACHER_WORKLOAD":
    case "TEACHER_AVAILABILITY":
      return "/app/teachers";
    case "STANDARDS":
    case "CLASSES":
    case "CLASS_SECTIONS":
    case "CLASS_STRUCTURE":
    case "CLASS_AVAILABILITY":
      return "/app/classes";
    case "SUBJECTS":
      return "/app/subjects";
    case "CURRICULUM_REQUIREMENTS":
    case "CURRICULUM":
    case "SUBJECT_REQUIREMENTS":
      return "/app/curriculum";
    case "TEACHER_ELIGIBILITIES":
    case "TEACHER_ELIGIBILITY":
    case "ELIGIBILITIES":
      return "/app/curriculum?tab=eligibility";
    case "TEACHING_ASSIGNMENTS":
    case "ASSIGNMENTS":
    case "COVERAGE":
      return "/app/assignments";
    case "SCHEDULING_RULES":
    case "RULE_PROFILES":
    case "SUBJECT_PREFERENCES":
      return "/app/rules";
    case "LOCKED_LESSONS":
      return "/app/locked-lessons";
    case "ROOMS":
    case "ROOM_AVAILABILITY":
      return "/app/rooms";
    case "SCHEDULING_ENGINE":
    case "GENERATION":
      return "/app/generate";
    default:
      return null;
  }
}

export default function DashboardPage() {
  const { user } = useAuth();
  const schoolId = user?.membership.schoolId ?? "";
  const location = useLocation();
  const schoolResetSuccess = Boolean((location.state as { schoolResetSuccess?: boolean } | null)?.schoolResetSuccess);
  const { selectedYearId, setSelectedYearId, setYears } = useOutletContext<AppShellContext>();

  const yearsQuery = useQuery({
    queryKey: ["school", schoolId, "academic-years"],
    queryFn: ({ signal }) => dashboardApi.listAcademicYears(signal),
    enabled: Boolean(schoolId),
  });

  useEffect(() => {
    if (!yearsQuery.data) return;
    setYears(yearsQuery.data);
    if (yearsQuery.data.length > 0 && !yearsQuery.data.some(year => year.id === selectedYearId)) {
      const active = yearsQuery.data.find((y) => y.status === "ACTIVE") ?? yearsQuery.data[0];
      setSelectedYearId(active.id);
    }
  }, [yearsQuery.data, selectedYearId, setSelectedYearId, setYears]);

  const selectedYear = yearsQuery.data?.find((y) => y.id === selectedYearId) ?? null;

  const configStatusQuery = useQuery({
    queryKey: ["school", schoolId, "config-status", selectedYearId],
    queryFn: ({ signal }) => dashboardApi.getConfigStatus(selectedYearId, signal),
    enabled: Boolean(schoolId),
  });

  const principalQuery = useQuery({
    queryKey: ["school", schoolId, "year", selectedYearId, "principal-profile"],
    queryFn: ({ signal }) => dashboardApi.getPrincipalProfile(selectedYearId!, signal),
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

  const coverageQuery = useQuery({
    queryKey: ["school", schoolId, "year", selectedYearId, "coverage"],
    queryFn: ({ signal }) => dashboardApi.getCoverage(selectedYearId!, signal),
    enabled: Boolean(schoolId && selectedYearId),
  });

  const publishedQuery = useQuery({
    queryKey: ["school", schoolId, "timetable-published", selectedYearId],
    queryFn: ({ signal }) => timetableApi.getPublishedForYear(selectedYearId!, signal),
    enabled: Boolean(schoolId && selectedYearId),
    retry: false,
  });

  const jobsQuery = useQuery({
    queryKey: ["school", schoolId, "generation-jobs", "recent", selectedYearId],
    queryFn: ({ signal }) => generationApi.listJobs({ academicYearId: selectedYearId ?? undefined, page: 0, size: 4 }, signal),
    enabled: Boolean(schoolId && selectedYearId),
  });

  const subSummaryQuery = useQuery({
    queryKey: ["school", schoolId, "substitutions-summary", selectedYearId],
    queryFn: ({ signal }) => substitutionsApi.getSummary(selectedYearId!, signal),
    enabled: Boolean(schoolId && selectedYearId),
  });

  const primaryError = yearsQuery.error ?? configStatusQuery.error;
  const errObj = primaryError instanceof ApiClientError ? primaryError : null;

  const yearPending = !yearsQuery.isError && (!yearsQuery.data || (yearsQuery.data.length > 0 && !selectedYear));
  const showOnboarding =
    !yearPending && !yearsQuery.isError && (!selectedYear || principalQuery.isSuccess) &&
    (!selectedYear || principalQuery.data?.configured !== true);

  const coverage = coverageQuery.data;
  const status = configStatusQuery.data;
  const published = publishedQuery.data?.data.version ?? null;
  const recentJobs = jobsQuery.data?.items ?? [];
  const [showAllChecks, setShowAllChecks] = useState(false);
  const workloads = useMemo(
    () =>
      (coverage?.teachers ?? [])
        .filter((t) => t.active && t.teachingEnabled)
        .slice()
        .sort((a, b) => compareAcademicNatural(a.teacherCode || a.displayName, b.teacherCode || b.displayName)),
    [coverage]
  );

  const waitingForCalendar = status?.weeklyTeachingCapacity === 0;
  const items = useMemo(() => (status?.items ?? []).map(item =>
    waitingForCalendar && item.category.startsWith("CURRICULUM") && /slot capacity|double-block capacity/i.test(item.message)
      ? { ...item, status: "PENDING", message: "Set up the calendar to check subject hours and double periods." }
      : item
  ), [status?.items, waitingForCalendar]);
  const completeCount = items.filter((i) => i.status === "COMPLETE").length;
  const setupPct = items.length > 0 ? Math.round((completeCount / items.length) * 100) : 0;
  const coveragePct =
    coverage && coverage.totalRequiredPeriods > 0
      ? Math.round((coverage.totalValidAssignedPeriods / coverage.totalRequiredPeriods) * 100)
      : 0;
  const visibleChecks = useMemo(() => {
    if (showAllChecks) return items;
    return items.filter((i) => i.status !== "COMPLETE");
  }, [items, showAllChecks]);

  const nextCheck = items.find((item) =>
    ["MISSING", "PARTIAL", "BLOCKED", "INVALID"].includes(item.status) &&
    !["LOCKED_LESSONS", "SUBJECT_SLOT_PREFERENCES", "TEACHER_PREFERENCES"].includes(item.category) &&
    categoryRoute(item.category) && categoryRoute(item.category) !== "/app/generate"
  );
  const ready = status?.readyForGeneration;
  const nextRoute = ready
    ? (published ? "/app/timetables/published" : "/app/generate")
    : nextCheck && categoryRoute(nextCheck.category);

  function refetchAll() {
    void yearsQuery.refetch();
    void configStatusQuery.refetch();
    if (selectedYearId) {
      void principalQuery.refetch();
      void classesCountQuery.refetch();
      void coverageQuery.refetch();
      void publishedQuery.refetch();
      void jobsQuery.refetch();
      void subSummaryQuery.refetch();
    }
    void teachersCountQuery.refetch();
    void subjectsCountQuery.refetch();
  }

  return (
    <div className="space-y-5">
      {/* Compact Enterprise Header + Contextual Quick Actions */}
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-[22px] font-semibold tracking-[-0.025em] text-[var(--ism-text)]">
            School dashboard
          </h1>
          <p className="mt-0.5 text-[12.5px] text-[var(--ism-text-secondary)]">
            {selectedYear ? `Academic year ${selectedYear.label} (${selectedYear.status})` : yearsQuery.isError ? "Could not load academic years" : yearPending ? "Loading academic year…" : "No academic year created yet"}
          </p>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <Button variant="outline" size="sm" onClick={refetchAll}>
            <RefreshCw className="h-3.5 w-3.5" /> Refresh
          </Button>
          <Link to="/app/import" className="ism-action">
            <Upload size={16} /> Import from Excel
          </Link>
        </div>
      </div>

      {schoolResetSuccess && (
        <div
          role="status"
          className="flex flex-col gap-3 rounded-xl border border-emerald-200 bg-emerald-50 p-4 text-[13.5px] text-emerald-950 sm:flex-row sm:items-center sm:justify-between dark:border-emerald-900/60 dark:bg-emerald-950/35 dark:text-emerald-100"
        >
          <div className="flex items-start gap-2.5">
            <CheckCircle2 className="mt-0.5 h-5 w-5 shrink-0 text-emerald-600" />
            <div>
              <p className="font-semibold">Your school data has been reset successfully. You can now set up your school again.</p>
              <p className="text-[12.5px] text-emerald-800 dark:text-emerald-200">
                Your login account and school identity remain active. Choose how you would like to start fresh.
              </p>
            </div>
          </div>
          <div className="flex flex-wrap gap-2 shrink-0">
            <Link to="/app/import">
              <Button size="sm" variant="primary">Import school data from Excel</Button>
            </Link>
            <Link to="/app/school-settings">
              <Button size="sm" variant="outline">Set up school manually</Button>
            </Link>
          </div>
        </div>
      )}

      {!primaryError && !showOnboarding && status && (
        <section className="ism-next" aria-label="Next step">
          <div>
            <div className="ism-kicker">{ready ? "Timetables" : "Next step"}</div>
            <h2>{ready ? (published ? published.name : "Ready to create your timetable")
              : nextCheck ? humanCategory(nextCheck.category) : "Review your school setup"}</h2>
            <p>{ready ? (published ? "View the current schedule or download a copy for staff." :
              "Generate a schedule, review the lessons and publish when you’re ready.")
              : nextCheck?.message || "Check the remaining items below before generating a timetable."}</p>
          </div>
          {nextRoute && (
            <Link className="ism-action primary" to={nextRoute}>
              {ready ? (published ? "View published timetable" : "Generate timetable") : "Continue setup"}
              <ArrowRight size={17} />
            </Link>
          )}
        </section>
      )}

      {primaryError && (
        <ErrorPanel
          title="Could not load school dashboard"
          message={errObj?.message ?? "Please check your connection and try again."}
          correlationId={errObj?.correlationId}
          onRetry={refetchAll}
        />
      )}

      {/* First-Time Onboarding */}
      {showOnboarding && (
        <PrincipalOnboardingCard
          schoolId={schoolId}
          selectedYear={selectedYear}
          principalProfile={principalQuery.data ?? null}
          onYearCreated={(y) => setSelectedYearId(y.id)}
        />
      )}

      {/* KPI Strip (real backend counts only) */}
      <section aria-label="School metrics" className="grid grid-cols-2 gap-3 sm:grid-cols-3 xl:grid-cols-6">
        {[
          { label: "Teachers", value: teachersCountQuery.data, icon: Users, to: "/app/teachers", loading: teachersCountQuery.isLoading },
          { label: "Classes", value: selectedYear ? classesCountQuery.data : 0, icon: GraduationCap, to: "/app/classes", loading: (yearPending || yearsQuery.isError) || Boolean(selectedYear && classesCountQuery.isLoading) },
          { label: "Subjects", value: subjectsCountQuery.data, icon: BookOpen, to: "/app/subjects", loading: subjectsCountQuery.isLoading },
          { label: "Weekly periods", value: selectedYear ? coverage?.totalRequiredPeriods : 0, icon: CalendarClock, to: "/app/curriculum", loading: (yearPending || yearsQuery.isError) || Boolean(selectedYear && coverageQuery.isLoading) },
          { label: "Unassigned", value: selectedYear ? coverage?.totalUnassignedPeriods : 0, icon: AlertTriangle, to: "/app/assignments", loading: (yearPending || yearsQuery.isError) || Boolean(selectedYear && coverageQuery.isLoading), warn: Boolean(coverage && coverage.totalUnassignedPeriods > 0) },
          { label: "Today's absences", value: selectedYear ? subSummaryQuery.data?.teachersAbsentToday ?? 0 : 0, icon: Users, to: "/app/substitutions", loading: (yearPending || yearsQuery.isError) || Boolean(selectedYear && subSummaryQuery.isLoading), warn: Boolean(subSummaryQuery.data && subSummaryQuery.data.uncoveredPeriods > 0) },
        ].map((m, idx) => {
          const Icon = m.icon;
          return (
            <motion.div
              key={m.label}
              initial={{ opacity: 0, y: 6 }}
              animate={{ opacity: 1, y: 0 }}
              transition={{ duration: 0.18, delay: idx * 0.025 }}
            >
              <Link to={m.to} className="block">
                <Card className={cn("p-3.5 hover:border-[var(--ism-border-strong)] transition-colors", m.warn && "border-[var(--ism-warning-border)]")}>
                  <div className="flex items-center justify-between text-[var(--ism-text-muted)]">
                    <span className="text-[12.5px] font-medium">{m.label}</span>
                    <Icon className="h-3.5 w-3.5" />
                  </div>
                  <div className="mt-1.5">
                    {m.loading ? (
                      <Skeleton className="h-6 w-14" />
                    ) : (
                      <span className={cn("text-[22px] font-semibold tracking-[-0.03em] tabular-nums", m.warn ? "text-[var(--ism-warning)]" : "text-[var(--ism-text)]")}>
                        {formatNumber(m.value ?? 0)}
                      </span>
                    )}
                  </div>
                </Card>
              </Link>
            </motion.div>
          );
        })}
      </section>

      {/* Daily Substitution Summary */}
      {selectedYear && subSummaryQuery.data && (
        <Card className="p-4 flex flex-wrap items-center justify-between gap-4">
          <div>
            <p className="text-[11px] font-medium uppercase tracking-wide text-[var(--ism-text-muted)]">
              Daily substitutions · {subSummaryQuery.data.date} ({subSummaryQuery.data.timezone})
            </p>
            <div className="mt-1.5 flex flex-wrap items-center gap-4 text-[13px]">
              <span><strong>{subSummaryQuery.data.teachersAbsentToday}</strong> absent</span>
              <span><strong>{subSummaryQuery.data.lessonsRequiringCoverage}</strong> affected</span>
              <span className="text-[var(--ism-success)]"><strong>{subSummaryQuery.data.confirmedSubstitutions}</strong> confirmed</span>
              <span className={subSummaryQuery.data.uncoveredPeriods > 0 ? "text-[var(--ism-danger)] font-medium" : "text-[var(--ism-text-secondary)]"}>
                <strong>{subSummaryQuery.data.uncoveredPeriods}</strong> uncovered
              </span>
              {subSummaryQuery.data.needsReview && <Badge tone="warning">Needs review</Badge>}
            </div>
          </div>
          <Link to="/app/substitutions">
            <Button variant="outline" size="sm">
              Manage substitutions <ArrowRight className="h-3.5 w-3.5" />
            </Button>
          </Link>
        </Card>
      )}

      {/* Main 2-column operational grid */}
      <div className="grid gap-4 lg:grid-cols-[1.15fr_0.85fr]">
        {/* Left: Configuration Readiness + Setup Progress Bar */}
        <Card className="p-4 sm:p-5">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div>
              <h2 className="text-[15px] font-semibold tracking-[-0.015em] text-[var(--ism-text)]">
                School setup
              </h2>
              <p className="mt-0.5 text-[12px] text-[var(--ism-text-secondary)]">
                {completeCount} of {items.length} checks complete · Required assignments {coveragePct}%
                {status?.readyForGeneration && items.length > completeCount && " · Remaining item is optional"}
              </p>
            </div>
            <Badge tone={status?.readyForGeneration ? "success" : "info"}>
              {status?.readyForGeneration ? "Ready to generate" : "Setup in progress"}
            </Badge>
          </div>

          <div className="mt-3 h-1.5 overflow-hidden rounded-full bg-[var(--ism-surface-muted)]">
            <div
              className="h-full rounded-full bg-[var(--ism-accent-mint)] transition-all duration-300"
              style={{ width: `${setupPct}%` }}
            />
          </div>

          {configStatusQuery.isLoading ? (
            <div className="mt-4 space-y-2">
              {[1, 2, 3, 4].map((i) => <Skeleton key={i} className="h-10 w-full" />)}
            </div>
          ) : (
            <div className="mt-3 space-y-2">
              {completeCount > 0 && (
                <div className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-[var(--ism-success-border)] bg-[var(--ism-success-bg)]/60 px-3 py-2 text-[12.5px]">
                  <span className="inline-flex items-center gap-1.5 font-medium text-[var(--ism-success)]">
                    <CheckCircle2 className="h-3.5 w-3.5" />
                    {completeCount} completed checks{showAllChecks ? "" : " hidden"}
                  </span>
                  <button
                    type="button"
                    onClick={() => setShowAllChecks((v) => !v)}
                    className="font-semibold text-[var(--ism-primary-text)] hover:underline cursor-pointer"
                  >
                    {showAllChecks ? "Hide completed" : "Show all checks"}
                  </button>
                </div>
              )}
              {visibleChecks.length > 0 && (
                <ul className="divide-y divide-[var(--ism-border)]">
                  {visibleChecks.map((item) => {
                    const route = categoryRoute(item.category);
                    const optional =
                      item.category === "LOCKED_LESSONS" ||
                      item.category === "SUBJECT_SLOT_PREFERENCES" ||
                      item.category === "TEACHER_PREFERENCES";
                    return (
                      <li key={item.category} className="flex items-start justify-between gap-3 py-2.5">
                        <div className="flex items-start gap-2 min-w-0">
                          {item.status === "COMPLETE" ? (
                            <CheckCircle2 className="mt-0.5 h-3.5 w-3.5 shrink-0 text-[var(--ism-accent-mint)]" />
                          ) : item.status === "NOT_IMPLEMENTED" ? (
                            <Lock className="mt-0.5 h-3.5 w-3.5 shrink-0 text-[var(--ism-info)]" />
                          ) : (
                            <Circle className="mt-0.5 h-3.5 w-3.5 shrink-0 text-[var(--ism-text-muted)]" />
                          )}
                          <div className="min-w-0">
                            <p className="text-[13px] font-medium text-[var(--ism-text)]">
                              {route ? (
                                <Link to={route} className="inline-flex items-center gap-0.5 hover:text-[var(--ism-primary-text)]">
                                  {humanCategory(item.category)}
                                  <ChevronRight className="h-3.5 w-3.5 opacity-60" />
                                </Link>
                              ) : (
                                humanCategory(item.category)
                              )}
                              <span className="ml-1.5 text-[11px] font-normal text-[var(--ism-text-muted)]">
                                ({optional ? "Optional" : "Required"})
                              </span>
                            </p>
                            <p className="text-[12px] text-[var(--ism-text-secondary)] leading-snug">{item.message}</p>
                          </div>
                        </div>
                        <Badge tone={statusTone(item.status)}>{humanStatus(item.status)}</Badge>
                      </li>
                    );
                  })}
                </ul>
              )}
            </div>
          )}
        </Card>

        {/* Right Column: Published Status, Recent Generation History, Blocking Issues */}
        <div className="space-y-4">
          {/* Official Published Timetable */}
          <Card className="p-4 sm:p-5">
            <div className="flex items-center justify-between gap-2">
              <h2 className="text-[15px] font-semibold tracking-[-0.015em] text-[var(--ism-text)]">
                Published timetable
              </h2>
              <Badge tone={published ? "success" : "neutral"}>
                {published ? `PUBLISHED v${published.versionNumber}` : "Not published"}
              </Badge>
            </div>
            {published ? (
              <div className="mt-3 space-y-3">
                <p className="text-[13px] font-medium text-[var(--ism-text)]">{published.name}</p>
                <div className="grid grid-cols-3 gap-2 text-center">
                  <div className="rounded-md border border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/50 py-2">
                    <span className="block text-[10.5px] uppercase text-[var(--ism-text-muted)]">Periods</span>
                    <span className="text-[14px] font-semibold tabular-nums">{formatNumber(published.totalPeriods)}</span>
                  </div>
                  <div className="rounded-md border border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/50 py-2">
                    <span className="block text-[10.5px] uppercase text-[var(--ism-text-muted)]">Score</span>
                    <span className="text-[14px] font-semibold tabular-nums">{published.qualityScore ?? "—"}</span>
                  </div>
                  <div className="rounded-md border border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/50 py-2">
                    <span className="block text-[10.5px] uppercase text-[var(--ism-text-muted)]">Edits</span>
                    <span className="text-[14px] font-semibold tabular-nums">{published.manualEditCount}</span>
                  </div>
                </div>
                <div className="flex flex-wrap gap-2">
                  <Link to="/app/timetables/published">
                    <Button size="sm" variant="primary">Open published</Button>
                  </Link>
                  <Link to="/app/reports">
                    <Button size="sm" variant="outline">Download Excel / PDF</Button>
                  </Link>
                </div>
              </div>
            ) : (
              <div className="mt-2 space-y-3">
                <p className="text-[12.5px] text-[var(--ism-text-secondary)]">
                  No official timetable published for {selectedYear ? `AY ${selectedYear.label}` : "this year"} yet.
                </p>
                <div className="flex flex-wrap gap-2">
                  <Link to="/app/generate">
                    <Button size="sm" variant={status?.readyForGeneration ? "primary" : "outline"}>
                      Generate timetable
                    </Button>
                  </Link>
                  <Link to="/app/timetables">
                    <Button size="sm" variant="outline">View drafts</Button>
                  </Link>
                </div>
              </div>
            )}
          </Card>

          {/* Recent Generation Jobs */}
          <Card className="p-4 sm:p-5">
            <div className="flex items-center justify-between gap-2">
              <h2 className="text-[15px] font-semibold tracking-[-0.015em] text-[var(--ism-text)]">
                Recent generation runs
              </h2>
              <Link to="/app/generate" className="inline-flex items-center gap-0.5 text-[12px] font-medium text-[var(--ism-primary-text)] hover:underline">
                All runs <ArrowRight className="h-3 w-3" />
              </Link>
            </div>
            {recentJobs.length === 0 ? (
              <p className="mt-3 text-[12.5px] text-[var(--ism-text-secondary)]">
                No generation runs recorded for this academic year yet.
              </p>
            ) : (
              <ul className="mt-3 divide-y divide-[var(--ism-border)]">
                {recentJobs.map((j) => (
                  <li key={j.jobId} className="flex items-center justify-between gap-2 py-2 text-[12.5px]">
                    <Link to={`/app/generate/jobs/${j.jobId}`} className="min-w-0 flex-1 hover:text-[var(--ism-primary-text)]">
                      <span className="font-medium text-[var(--ism-text)]">
                        {j.returnedAlternatives}/{j.requestedAlternatives} options
                      </span>
                      <span className="block text-[11px] text-[var(--ism-text-muted)] tabular-nums">
                        {j.totalDurationMs != null ? formatDurationMs(j.totalDurationMs) : "In progress"}
                      </span>
                    </Link>
                    <Badge tone={statusTone(j.status)}>{j.status}</Badge>
                  </li>
                ))}
              </ul>
            )}
          </Card>

          {/* Actionable Blocking Issues */}
          {((status && status.blockingIssues.length > 0) || (coverage && coverage.overloadedTeacherCount > 0)) && (
            <Card className="p-4 sm:p-5">
              <h2 className="text-[14.5px] font-semibold text-[var(--ism-text)]">Action required</h2>
              <div className="mt-2.5 space-y-2">
                {(status?.blockingIssues ?? []).filter(msg => !waitingForCalendar || !/infeasible curriculum or double-block demand/i.test(msg)).slice(0, 4).map((msg) => (
                  <div
                    key={msg}
                    className="flex items-start gap-2 rounded-md border border-[var(--ism-warning-border)] bg-[var(--ism-warning-bg)] p-2.5 text-[12px] text-[var(--ism-text)]"
                  >
                    <ShieldAlert className="mt-0.5 h-3.5 w-3.5 shrink-0 text-[var(--ism-warning)]" />
                    <span>{msg}</span>
                  </div>
                ))}
                {coverage && coverage.overloadedTeacherCount > 0 && (
                  <div className="rounded-md border border-[var(--ism-danger-border)] bg-[var(--ism-danger-bg)] p-2.5 text-[12px] text-[var(--ism-text)]">
                    <strong className="tabular-nums">{coverage.overloadedTeacherCount}</strong> teacher(s) exceed configured weekly capacity.
                  </div>
                )}
              </div>
            </Card>
          )}
        </div>
      </div>

      {/* Teacher Workload Distribution */}
      {workloads.length > 0 && (
        <Card className="p-4 sm:p-5">
          <div className="mb-3.5 flex flex-wrap items-center justify-between gap-2">
            <div>
              <h2 className="text-[15px] font-semibold tracking-[-0.015em] text-[var(--ism-text)]">
                Teacher workload distribution
              </h2>
              <p className="text-[12px] text-[var(--ism-text-secondary)]">
                Assigned weekly periods vs. weekly capacity (showing first 12 of {workloads.length}).
              </p>
            </div>
            <Link to="/app/teachers">
              <Button variant="outline" size="sm">View all teachers</Button>
            </Link>
          </div>
          <div className="grid gap-2.5 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-4">
            {workloads.slice(0, 12).map((t) => {
              const cap = Math.max(t.effectiveWeeklyUpperBound, 1);
              const pct = Math.min(100, Math.round((t.assignedWeeklyPeriods / cap) * 100));
              return (
                <Link
                  key={t.teacherId}
                  to={`/app/teachers/${t.teacherId}`}
                  className="block rounded-md border border-[var(--ism-border)] p-3 hover:border-[var(--ism-border-strong)] transition-colors"
                >
                  <div className="flex items-center justify-between gap-2">
                    <span className="truncate text-[12.5px] font-medium text-[var(--ism-text)]">
                      {t.displayName}
                      {t.principalProfile && (
                        <span className="ml-1 text-[10.5px] text-[var(--ism-primary-text)]">[P]</span>
                      )}
                    </span>
                    <span className={cn("text-[12px] font-semibold tabular-nums", t.overloaded ? "text-[var(--ism-danger)]" : "text-[var(--ism-text-secondary)]")}>
                      {t.assignedWeeklyPeriods}/{t.effectiveWeeklyUpperBound}
                    </span>
                  </div>
                  <div className="mt-1.5 h-1.5 overflow-hidden rounded-full bg-[var(--ism-surface-muted)]">
                    <div
                      className={cn(
                        "h-full rounded-full transition-all duration-300",
                        t.overloaded ? "bg-[var(--ism-danger)]" : pct >= 90 ? "bg-[var(--ism-primary)]" : "bg-[var(--ism-accent-mint)]"
                      )}
                      style={{ width: `${pct}%` }}
                    />
                  </div>
                </Link>
              );
            })}
          </div>
        </Card>
      )}
    </div>
  );
}
