import { useEffect } from "react";
import { Link, useOutletContext } from "react-router-dom";
import { useQuery } from "@tanstack/react-query";
import { motion } from "motion/react";
import {
  AlertTriangle,
  BookOpen,
  CalendarClock,
  CheckCircle2,
  ChevronRight,
  Circle,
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
import { useAuth } from "../auth/AuthProvider";
import type { AppShellContext } from "../../app/layouts/AppShell";
import { dashboardApi } from "./dashboardApi";
import { PrincipalOnboardingCard } from "./PrincipalOnboardingCard";

function statusTone(status: string): "success" | "warning" | "danger" | "neutral" | "info" {
  switch (status) {
    case "COMPLETE":
      return "success";
    case "PARTIAL":
    case "WARNING":
      return "warning";
    case "BLOCKED":
    case "INVALID":
      return "danger";
    case "NOT_IMPLEMENTED":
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
    case "CURRICULUM":
    case "SUBJECT_REQUIREMENTS":
    case "TEACHER_ELIGIBILITY":
    case "ELIGIBILITIES":
      return "/app/curriculum";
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
  const { selectedYearId, setSelectedYearId, setYears } = useOutletContext<AppShellContext>();

  const yearsQuery = useQuery({
    queryKey: ["school", schoolId, "academic-years"],
    queryFn: ({ signal }) => dashboardApi.listAcademicYears(signal),
    enabled: Boolean(schoolId),
  });

  useEffect(() => {
    if (!yearsQuery.data) return;
    setYears(yearsQuery.data);
    if (!selectedYearId && yearsQuery.data.length > 0) {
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

  const primaryError = yearsQuery.error ?? configStatusQuery.error;
  const errObj = primaryError instanceof ApiClientError ? primaryError : null;

  const showOnboarding =
    !yearsQuery.isLoading &&
    (!selectedYear || principalQuery.data?.configured !== true);

  const coverage = coverageQuery.data;
  const status = configStatusQuery.data;
  const workloads = (coverage?.teachers ?? []).filter((t) => t.active && t.teachingEnabled);

  function refetchAll() {
    void yearsQuery.refetch();
    void configStatusQuery.refetch();
    if (selectedYearId) {
      void principalQuery.refetch();
      void classesCountQuery.refetch();
      void coverageQuery.refetch();
    }
    void teachersCountQuery.refetch();
    void subjectsCountQuery.refetch();
  }

  return (
    <div className="space-y-6">
      {/* Header */}
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <p className="text-[12.5px] font-medium text-[var(--ism-text-secondary)]">
            {selectedYear ? `Academic year ${selectedYear.label}` : "No academic year created yet"}
            {status && ` · Config revision r${status.schedulingConfigRevision}`}
          </p>
          <h1 className="mt-1 text-[26px] sm:text-[30px] font-semibold tracking-[-0.03em] text-[var(--ism-text)]">
            {user?.membership.schoolName ?? "School dashboard"}
          </h1>
        </div>
        <Button variant="outline" size="sm" onClick={refetchAll}>
          <RefreshCw className="h-3.5 w-3.5" /> Refresh status
        </Button>
      </div>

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

      {/* Compact Real Summary Metric Cards */}
      <section aria-label="School metrics" className="grid grid-cols-2 gap-3 sm:grid-cols-3 xl:grid-cols-6">
        {[
          { label: "Active teachers", value: teachersCountQuery.data, icon: Users, loading: teachersCountQuery.isLoading },
          { label: "Active classes", value: selectedYear ? classesCountQuery.data : 0, icon: GraduationCap, loading: Boolean(selectedYear && classesCountQuery.isLoading) },
          { label: "Active subjects", value: subjectsCountQuery.data, icon: BookOpen, loading: subjectsCountQuery.isLoading },
          { label: "Required periods", value: selectedYear ? coverage?.totalRequiredPeriods : 0, icon: CalendarClock, loading: Boolean(selectedYear && coverageQuery.isLoading) },
          { label: "Assigned periods", value: selectedYear ? coverage?.totalValidAssignedPeriods : 0, icon: CheckCircle2, loading: Boolean(selectedYear && coverageQuery.isLoading) },
          { label: "Unassigned", value: selectedYear ? coverage?.totalUnassignedPeriods : 0, icon: AlertTriangle, loading: Boolean(selectedYear && coverageQuery.isLoading), warn: Boolean(coverage && coverage.totalUnassignedPeriods > 0) },
        ].map((m, idx) => {
          const Icon = m.icon;
          return (
            <motion.div
              key={m.label}
              initial={{ opacity: 0, y: 8 }}
              animate={{ opacity: 1, y: 0 }}
              transition={{ duration: 0.22, delay: idx * 0.03 }}
            >
              <Card className={cn("p-4", m.warn && "border-[var(--ism-warning-border)]")}>
                <div className="flex items-center justify-between text-[var(--ism-text-muted)]">
                  <span className="text-[12px] font-medium">{m.label}</span>
                  <Icon className="h-4 w-4" />
                </div>
                <div className="mt-2">
                  {m.loading ? (
                    <Skeleton className="h-7 w-16" />
                  ) : (
                    <span className={cn("text-[24px] font-semibold tracking-[-0.03em] tabular-nums", m.warn ? "text-[var(--ism-warning)]" : "text-[var(--ism-text)]")}>
                      {formatNumber(m.value ?? 0)}
                    </span>
                  )}
                </div>
              </Card>
            </motion.div>
          );
        })}
      </section>

      <div className="grid gap-5 lg:grid-cols-[1.15fr_0.85fr]">
        {/* Configuration Readiness */}
        <Card className="p-5 sm:p-6">
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div>
              <h2 className="text-[17px] font-semibold tracking-[-0.02em] text-[var(--ism-text)]">
                Configuration readiness
              </h2>
              <p className="mt-0.5 text-[13px] text-[var(--ism-text-secondary)]">
                Live status from backend validation rules.
              </p>
            </div>
            <Badge tone={status?.readyForGeneration ? "success" : "info"}>
              {status?.readyForGeneration ? "Ready" : "Not ready for generation"}
            </Badge>
          </div>

          {configStatusQuery.isLoading ? (
            <div className="mt-5 space-y-2.5">
              {[1, 2, 3, 4].map((i) => <Skeleton key={i} className="h-11 w-full" />)}
            </div>
          ) : (
            <ul className="mt-4 divide-y divide-[var(--ism-border)]">
              {(status?.items ?? []).map((item) => {
                const route = categoryRoute(item.category);
                return (
                  <li key={item.category} className="flex items-start justify-between gap-4 py-3">
                    <div className="flex items-start gap-2.5 min-w-0">
                      {item.status === "COMPLETE" ? (
                        <CheckCircle2 className="mt-0.5 h-4 w-4 shrink-0 text-[var(--ism-success)]" />
                      ) : item.status === "NOT_IMPLEMENTED" ? (
                        <Lock className="mt-0.5 h-4 w-4 shrink-0 text-[var(--ism-info)]" />
                      ) : (
                        <Circle className="mt-0.5 h-4 w-4 shrink-0 text-[var(--ism-text-muted)]" />
                      )}
                      <div className="min-w-0">
                        <p className="text-[13.5px] font-medium text-[var(--ism-text)]">
                          {route ? (
                            <Link to={route} className="inline-flex items-center gap-1 hover:text-[var(--ism-primary-text)]">
                              {humanCategory(item.category)}
                              <ChevronRight className="h-3.5 w-3.5 opacity-65" />
                            </Link>
                          ) : (
                            humanCategory(item.category)
                          )}
                        </p>
                        <p className="mt-0.5 text-[12.5px] text-[var(--ism-text-secondary)] leading-snug">
                          {item.message}
                        </p>
                      </div>
                    </div>
                    <Badge tone={statusTone(item.status)}>{humanStatus(item.status)}</Badge>
                  </li>
                );
              })}
            </ul>
          )}
        </Card>

        {/* Issues Requiring Attention + Generation Notice */}
        <div className="space-y-5">
          <Card className="p-5 sm:p-6">
            <h2 className="text-[17px] font-semibold tracking-[-0.02em] text-[var(--ism-text)]">
              Issues requiring attention
            </h2>
            <div className="mt-3 space-y-2.5">
              {status && status.blockingIssues.length > 0 ? (
                status.blockingIssues.map((msg) => (
                  <div
                    key={msg}
                    className="flex items-start gap-2.5 rounded-lg border border-[var(--ism-warning-border)] bg-[var(--ism-warning-bg)] p-3 text-[13px] text-[var(--ism-text)]"
                  >
                    <ShieldAlert className="mt-0.5 h-4 w-4 shrink-0 text-[var(--ism-warning)]" />
                    <span>{msg}</span>
                  </div>
                ))
              ) : (
                <p className="rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/45 p-3.5 text-[13px] text-[var(--ism-text-secondary)]">
                  No blocking configuration issues reported beyond upcoming management phases.
                </p>
              )}

              {coverage && coverage.unassignedRequirements.length > 0 && (
                <div className="rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/35 p-3.5 text-[13px] text-[var(--ism-text-secondary)]">
                  <strong className="text-[var(--ism-text)] tabular-nums">
                    {coverage.unassignedRequirements.length}
                  </strong>{" "}
                  subject requirement(s) still need a teacher assigned.
                </div>
              )}

              {coverage && coverage.overloadedTeacherCount > 0 && (
                <div className="rounded-lg border border-[var(--ism-danger-border)] bg-[var(--ism-danger-bg)] p-3.5 text-[13px] text-[var(--ism-text)]">
                  <strong className="tabular-nums">{coverage.overloadedTeacherCount}</strong>{" "}
                  teacher(s) exceed their configured weekly capacity.
                </div>
              )}
            </div>
          </Card>

          <Card className="p-5 sm:p-6">
            <h2 className="text-[16px] font-semibold tracking-[-0.02em] text-[var(--ism-text)]">
              Timetable generation
            </h2>
            <p className="mt-1.5 text-[13.5px] leading-relaxed text-[var(--ism-text-secondary)]">
              {status?.readyForGeneration
                ? "Your school configuration is ready. Generate, compare, and inspect validated timetables."
                : "Resolve the remaining configuration items above, then generate and compare validated alternatives."}
            </p>
            <Link to="/app/generate" className="mt-4 inline-block">
              <Button variant={status?.readyForGeneration ? "primary" : "secondary"} size="sm">
                Open generation workspace
              </Button>
            </Link>
          </Card>
        </div>
      </div>

      {/* Aggregated Teacher Workload Overview (1 single API call — zero N+1!) */}
      {workloads.length > 0 && (
        <Card className="p-5 sm:p-6">
          <div className="mb-4 flex flex-wrap items-center justify-between gap-2">
            <div>
              <h2 className="text-[17px] font-semibold tracking-[-0.02em] text-[var(--ism-text)]">
                Teacher workload overview
              </h2>
              <p className="text-[13px] text-[var(--ism-text-secondary)]">
                Assigned weekly periods vs. effective upper bound (aggregated endpoint).
              </p>
            </div>
            {coverage && coverage.overloadedTeacherCount > 0 && (
              <Badge tone="danger">{coverage.overloadedTeacherCount} overloaded</Badge>
            )}
          </div>
          <div className="grid gap-3 sm:grid-cols-2 xl:grid-cols-3">
            {workloads.slice(0, 12).map((t) => {
              const cap = Math.max(t.effectiveWeeklyUpperBound, 1);
              const pct = Math.min(100, Math.round((t.assignedWeeklyPeriods / cap) * 100));
              return (
                <div key={t.teacherId} className="rounded-lg border border-[var(--ism-border)] p-3.5">
                  <div className="flex items-center justify-between gap-2">
                    <span className="truncate text-[13.5px] font-medium text-[var(--ism-text)]">
                      {t.displayName}
                      {t.principalProfile && (
                        <span className="ml-1.5 text-[11px] text-[var(--ism-primary-text)]">(Principal)</span>
                      )}
                    </span>
                    <span className={cn("text-[12.5px] font-semibold tabular-nums", t.overloaded ? "text-[var(--ism-danger)]" : "text-[var(--ism-text-secondary)]")}>
                      {t.assignedWeeklyPeriods}/{t.effectiveWeeklyUpperBound}
                    </span>
                  </div>
                  <div className="mt-2 h-2 overflow-hidden rounded-full bg-[var(--ism-surface-muted)]">
                    <div
                      className={cn(
                        "h-full rounded-full transition-all duration-300",
                        t.overloaded ? "bg-[var(--ism-danger)]" : "bg-[var(--ism-primary)]"
                      )}
                      style={{ width: `${pct}%` }}
                    />
                  </div>
                </div>
              );
            })}
          </div>
        </Card>
      )}
    </div>
  );
}
