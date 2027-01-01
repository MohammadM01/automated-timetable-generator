import { useEffect, useMemo, useState } from "react";
import { Link, useOutletContext } from "react-router-dom";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  AlertTriangle,
  CheckCircle2,
  Link2,
  Maximize2,
  Minimize2,
  PanelRightClose,
  PanelRightOpen,
  RefreshCw,
  Sparkles,
  Trash2,
  UserPlus,
} from "lucide-react";
import { Badge, Card, Skeleton } from "../../components/ui/Card";
import { Button } from "../../components/ui/Button";
import { Dialog } from "../../components/ui/Dialog";
import { ErrorPanel, EmptyState, useToast } from "../../components/ui/Feedback";
import { ApiClientError } from "../../lib/api/client";
import { cn, formatNumber } from "../../lib/utilities/cn";
import { compareAcademicNatural } from "../../lib/utilities/naturalSort";
import { humanizeCode } from "../../lib/schoolConfig/helpers";
import type { AppShellContext } from "../../app/layouts/AppShell";
import { useAuth } from "../auth/AuthProvider";
import { ExcelActionsBar } from "../import/ExcelActionsBar";
import { dashboardApi } from "../dashboard/dashboardApi";
import { assignmentsApi, type AutoAssignPreviewResponse } from "./assignmentsApi";
import type {
  ClassSubjectCoverageRow,
  EligibleTeacherCandidateDto,
} from "../../types/schoolConfigApi";

export default function AssignmentsPage() {
  const { user } = useAuth();
  const schoolId = user?.membership.schoolId ?? "";
  const { selectedYearId, setSelectedYearId, setYears } = useOutletContext<AppShellContext>();
  const queryClient = useQueryClient();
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

  const [standardFilter, setStandardFilter] = useState("ALL");
  const [unassignedOnly, setUnassignedOnly] = useState(false);
  const [search, setSearch] = useState("");
  const [matrixFullscreen, setMatrixFullscreen] = useState(false);
  const [workloadOpen, setWorkloadOpen] = useState(true);
  const [selectedTeacherHighlight, setSelectedTeacherHighlight] = useState<string | null>(null);
  const [hoveredCell, setHoveredCell] = useState<{ row: number; col: number } | null>(null);
  const [actionError, setActionError] = useState<ApiClientError | null>(null);

  useEffect(() => {
    if (!matrixFullscreen) return undefined;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") setMatrixFullscreen(false);
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [matrixFullscreen]);

  const [pickerTarget, setPickerTarget] = useState<{
    classSectionId: string;
    classDisplayName: string;
    row: ClassSubjectCoverageRow;
  } | null>(null);
  const [pickerSearch, setPickerSearch] = useState("");

  const coverageQuery = useQuery({
    queryKey: ["school", schoolId, "year", selectedYearId, "coverage"],
    queryFn: ({ signal }) => assignmentsApi.getCoverage(selectedYearId!, signal),
    enabled: Boolean(schoolId && selectedYearId),
  });

  const candidatesQuery = useQuery({
    queryKey: [
      "school",
      schoolId,
      "year",
      selectedYearId,
      "candidates",
      pickerTarget?.classSectionId,
      pickerTarget?.row.subjectId,
    ],
    queryFn: ({ signal }) =>
      assignmentsApi.getCandidates(
        selectedYearId!,
        pickerTarget!.classSectionId,
        pickerTarget!.row.subjectId,
        signal
      ),
    enabled: Boolean(schoolId && selectedYearId && pickerTarget),
  });

  function invalidate() {
    void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "year", selectedYearId, "coverage"] });
    void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "year", selectedYearId, "candidates"] });
    void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "config-status", selectedYearId] });
    void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "year", selectedYearId, "locked-lessons"] });
  }

  const assignMut = useMutation({
    mutationFn: async (candidate: EligibleTeacherCandidateDto) => {
      if (!candidate.assignable || candidate.blockingReasons.length > 0) {
        throw new Error("Choose a teacher who meets the assignment requirements.");
      }
      if (!selectedYearId || !pickerTarget) throw new Error("Missing assignment target.");
      if (pickerTarget.row.assignmentId) {
        const fresh = await assignmentsApi.getAssignment(selectedYearId, pickerTarget.row.assignmentId);
        return assignmentsApi.updateAssignment(
          selectedYearId,
          pickerTarget.row.assignmentId,
          { teacherId: candidate.teacherId },
          fresh.etag
        );
      }
      return assignmentsApi.createAssignment(selectedYearId, {
        classSectionId: pickerTarget.classSectionId,
        subjectId: pickerTarget.row.subjectId,
        teacherId: candidate.teacherId,
      });
    },
    onSuccess: (_, candidate) => {
      setActionError(null);
      setPickerTarget(null);
      invalidate();
      toast.notify({ title: `Assigned ${candidate.displayName}`, tone: "success" });
    },
    onError: (err) => setActionError(err instanceof ApiClientError ? err : null),
  });

  const removeMut = useMutation({
    mutationFn: async (assignmentId: string) => {
      const fresh = await assignmentsApi.getAssignment(selectedYearId!, assignmentId);
      await assignmentsApi.deleteAssignment(selectedYearId!, assignmentId, fresh.etag);
    },
    onSuccess: () => {
      setActionError(null);
      setPickerTarget(null);
      invalidate();
      toast.notify({ title: "Assignment removed", tone: "success" });
    },
    onError: (err) => setActionError(err instanceof ApiClientError ? err : null),
  });

  const coverage = coverageQuery.data;

  const standardOptions = useMemo(() => {
    const map = new Map<string, string>();
    for (const c of coverage?.classes ?? []) {
      map.set(c.standardId, c.standardName);
    }
    return Array.from(map.entries())
      .map(([id, name]) => ({ id, name }))
      .sort((a, b) => compareAcademicNatural(a.name, b.name));
  }, [coverage]);

  const filteredClasses = useMemo(() => {
    const q = search.trim().toLowerCase();
    return (coverage?.classes ?? [])
      .filter((c) => {
        if (standardFilter !== "ALL" && c.standardId !== standardFilter) return false;
        if (unassignedOnly && c.unassignedPeriods === 0 && c.invalidAssignmentPeriods === 0) return false;
        if (
          q &&
          !`${c.displayName} ${c.standardName} ${c.subjects.map((s) => `${s.subjectName} ${s.subjectCode} ${s.teacherDisplayName ?? ""}`).join(" ")}`
            .toLowerCase()
            .includes(q)
        ) {
          return false;
        }
        return true;
      })
      .slice()
      .sort((a, b) => compareAcademicNatural(a.displayName, b.displayName));
  }, [coverage, standardFilter, unassignedOnly, search]);

  const sortedTeachers = useMemo(
    () =>
      (coverage?.teachers ?? [])
        .filter((t) => t.active && t.teachingEnabled)
        .slice()
        .sort((a, b) => compareAcademicNatural(a.teacherCode || a.displayName, b.teacherCode || b.displayName)),
    [coverage]
  );

  const matrixSubjects = useMemo(() => {
    const seen = new Map<string, { id: string; code: string; name: string }>();
    for (const c of filteredClasses) {
      for (const s of c.subjects) {
        if (s.requiredPeriods === 0) continue;
        if (!seen.has(s.subjectId)) {
          seen.set(s.subjectId, { id: s.subjectId, code: s.subjectCode, name: s.subjectName });
        }
      }
    }
    return Array.from(seen.values()).sort((a, b) => compareAcademicNatural(a.code, b.code));
  }, [filteredClasses]);

  const filteredCandidates = useMemo(() => {
    const q = pickerSearch.trim().toLowerCase();
    const list = candidatesQuery.data?.candidates ?? [];
    return list
      .filter((c) => !q || `${c.displayName} ${c.teacherCode}`.toLowerCase().includes(q))
      .sort((a, b) => {
        if (a.assignable !== b.assignable) return a.assignable ? -1 : 1;
        if (a.eligible !== b.eligible) return a.eligible ? -1 : 1;
        return b.remainingCapacity - a.remainingCapacity;
      });
  }, [candidatesQuery.data, pickerSearch]);

  const [autoOpen, setAutoOpen] = useState(false);
  const [autoLoading, setAutoLoading] = useState(false);
  const [autoApplying, setAutoApplying] = useState(false);
  const [autoError, setAutoError] = useState<string | null>(null);
  const [autoPreview, setAutoPreview] = useState<AutoAssignPreviewResponse | null>(null);

  if (!selectedYearId && !yearsQuery.isLoading) {
    return (
      <EmptyState
        icon={<Link2 className="h-5 w-5" />}
        title="Create an academic year first"
        description="Teaching assignments link teachers, classes, and curriculum requirements per academic year."
        action={<Link to="/app/school-settings"><Button>Go to school settings</Button></Link>}
      />
    );
  }

  const filtered = standardFilter !== "ALL" || search.trim() !== "" || unassignedOnly;

  async function buildAutoAssignPreview() {
    if (!selectedYearId || filtered || autoApplying || autoLoading) return;
    setAutoOpen(true);
    setAutoLoading(true);
    setAutoError(null);
    setAutoPreview(null);
    try {
      const preview = await assignmentsApi.previewAutoAssign(selectedYearId);
      setAutoPreview(preview);
    } catch (err) {
      setAutoError(err instanceof ApiClientError ? err.message : "Could not build auto-assign preview.");
    } finally {
      setAutoLoading(false);
    }
  }

  async function applyAutoAssignPlan() {
    if (!selectedYearId || filtered || autoApplying || !autoPreview || autoPreview.proposals.length === 0) return;
    setAutoApplying(true);
    setAutoError(null);
    try {
      const res = await assignmentsApi.applyAutoAssign(selectedYearId, {
        expectedConfigRevision: autoPreview.expectedConfigRevision,
        assignments: autoPreview.proposals.map((p) => ({
          classSectionId: p.classSectionId,
          subjectId: p.subjectId,
          teacherId: p.teacherId,
        })),
      });
      invalidate();
      setAutoOpen(false);
      toast.notify({
        tone: "success",
        title: `Assigned ${res.appliedCount} subject(s) (${res.appliedPeriods} periods)`,
      });
    } catch (err) {
      setAutoError(
        err instanceof ApiClientError
          ? err.message
          : "Could not apply assignments. Nothing was changed."
      );
      invalidate();
    } finally {
      setAutoApplying(false);
    }
  }

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <h1 className="text-[22px] font-semibold tracking-[-0.025em] text-[var(--ism-text)]">
            Teaching assignments
          </h1>
          <p className="mt-1 text-[13.5px] text-[var(--ism-text-secondary)]">
            Assign one eligible teacher to every class-subject pair. Required periods are derived live from curriculum.
          </p>
        </div>
        <div className="flex flex-wrap gap-2">
          <Button
            variant="primary"
            size="sm"
            disabled={filtered || !coverage || coverage.totalUnassignedPeriods === 0 || autoLoading || autoApplying}
            onClick={() => void buildAutoAssignPreview()}
          >
            <Sparkles className="h-3.5 w-3.5" /> Auto Assign Teachers
          </Button>
          {filtered && (
            <Button variant="outline" size="sm" onClick={() => {
              setStandardFilter("ALL");
              setSearch("");
              setUnassignedOnly(false);
            }}>Clear filters for whole-school auto-assign</Button>
          )}
          <ExcelActionsBar
            scope="ASSIGNMENTS"
            title="Import teaching assignments from Excel"
            description="Assign teachers to class-subject pairs using your curriculum."
            schoolId={schoolId}
            academicYearId={selectedYearId || undefined}
            requiresAcademicYear
          />
          <Button variant="outline" size="sm" onClick={() => void coverageQuery.refetch()}>
            <RefreshCw className="h-3.5 w-3.5" /> Refresh coverage
          </Button>
        </div>
      </div>

      {actionError && (
        <ErrorPanel
          title={actionError.isStaleVersion ? "Version conflict (412)" : "Assignment rejected"}
          message={actionError.message}
          correlationId={actionError.correlationId}
          onRetry={() => {
            setActionError(null);
            invalidate();
          }}
        />
      )}

      {/* Summary metrics (skeleton while loading — never flashes fake 0s!) */}
      <div className="grid grid-cols-2 gap-3 sm:grid-cols-5">
        <Card className="p-3.5">
          <p className="text-[12px] text-[var(--ism-text-muted)]">Required periods</p>
          {coverageQuery.isLoading || !coverage ? (
            <Skeleton className="mt-1 h-7 w-14" />
          ) : (
            <p className="text-[22px] font-semibold tabular-nums">{formatNumber(coverage.totalRequiredPeriods)}</p>
          )}
        </Card>
        <Card className="p-3.5">
          <p className="text-[12px] text-[var(--ism-text-muted)]">Valid assigned</p>
          {coverageQuery.isLoading || !coverage ? (
            <Skeleton className="mt-1 h-7 w-14" />
          ) : (
            <p className="text-[22px] font-semibold tabular-nums text-[var(--ism-success)]">
              {formatNumber(coverage.totalValidAssignedPeriods)}
            </p>
          )}
        </Card>
        <Card className={cn("p-3.5", (coverage?.totalUnassignedPeriods ?? 0) > 0 && "border-[var(--ism-warning-border)]")}>
          <p className="text-[12px] text-[var(--ism-text-muted)]">Unassigned</p>
          {coverageQuery.isLoading || !coverage ? (
            <Skeleton className="mt-1 h-7 w-14" />
          ) : (
            <p className={cn("text-[22px] font-semibold tabular-nums", coverage.totalUnassignedPeriods > 0 && "text-[var(--ism-warning)]")}>
              {formatNumber(coverage.totalUnassignedPeriods)}
            </p>
          )}
        </Card>
        <Card className={cn("p-3.5", (coverage?.invalidAssignmentCount ?? 0) > 0 && "border-[var(--ism-danger-border)]")}>
          <p className="text-[12px] text-[var(--ism-text-muted)]">Invalid</p>
          {coverageQuery.isLoading || !coverage ? (
            <Skeleton className="mt-1 h-7 w-14" />
          ) : (
            <p className={cn("text-[22px] font-semibold tabular-nums", coverage.invalidAssignmentCount > 0 && "text-[var(--ism-danger)]")}>
              {formatNumber(coverage.invalidAssignmentCount)}
            </p>
          )}
        </Card>
        <Card className={cn("p-3.5", (coverage?.overloadedTeacherCount ?? 0) > 0 && "border-[var(--ism-danger-border)]")}>
          <p className="text-[12px] text-[var(--ism-text-muted)]">Overloaded teachers</p>
          {coverageQuery.isLoading || !coverage ? (
            <Skeleton className="mt-1 h-7 w-14" />
          ) : (
            <p className={cn("text-[22px] font-semibold tabular-nums", coverage.overloadedTeacherCount > 0 && "text-[var(--ism-danger)]")}>
              {formatNumber(coverage.overloadedTeacherCount)}
            </p>
          )}
        </Card>
      </div>

      <div className={cn("grid gap-5", workloadOpen && !matrixFullscreen ? "xl:grid-cols-[1fr_300px]" : "grid-cols-1", matrixFullscreen && "fixed inset-0 z-40 overflow-auto bg-[var(--ism-bg)] p-4 sm:p-5")}>
        {/* Assignment Matrix */}
        <Card className="p-4 sm:p-5 min-w-0">
          <div className="flex flex-wrap items-center justify-between gap-3 mb-4">
            <div className="flex flex-wrap items-center gap-2">
              <input
                type="search"
                value={search}
                onChange={(e) => setSearch(e.target.value)}
                placeholder="Search class, subject, teacher…"
                aria-label="Search assignments"
                className="h-9 w-56 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 text-[13px]"
              />
              <select
                aria-label="Filter by standard"
                value={standardFilter}
                onChange={(e) => setStandardFilter(e.target.value)}
                className="h-9 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5 text-[13px]"
              >
                <option value="ALL">All standards</option>
                {standardOptions.map((s) => (
                  <option key={s.id} value={s.id}>{s.name}</option>
                ))}
              </select>
              <label className="inline-flex items-center gap-1.5 text-[13px] text-[var(--ism-text-secondary)] cursor-pointer">
                <input
                  type="checkbox"
                  checked={unassignedOnly}
                  onChange={(e) => setUnassignedOnly(e.target.checked)}
                />
                Needs attention only
              </label>
              {selectedTeacherHighlight && (
                <button
                  type="button"
                  onClick={() => setSelectedTeacherHighlight(null)}
                  className="rounded-md bg-[var(--ism-primary-soft)] px-2 py-1 text-[11.5px] font-medium text-[var(--ism-primary-text)] cursor-pointer"
                >
                  Clear highlight
                </button>
              )}
            </div>
            <div className="flex flex-wrap items-center gap-2">
              {coverage?.coverageComplete ? (
                <Badge tone="success"><CheckCircle2 className="h-3 w-3" /> Complete coverage</Badge>
              ) : (
                <Badge tone="warning">Incomplete coverage</Badge>
              )}
              <Button variant="outline" size="sm" onClick={() => setMatrixFullscreen((v) => !v)} title="Toggle fullscreen matrix">
                {matrixFullscreen ? <Minimize2 className="h-3.5 w-3.5" /> : <Maximize2 className="h-3.5 w-3.5" />}
                <span className="hidden sm:inline">{matrixFullscreen ? "Exit" : "Fullscreen"}</span>
              </Button>
              {!matrixFullscreen && (
                <Button variant="outline" size="sm" onClick={() => setWorkloadOpen((v) => !v)} title="Toggle teacher workload panel">
                  {workloadOpen ? <PanelRightClose className="h-3.5 w-3.5" /> : <PanelRightOpen className="h-3.5 w-3.5" />}
                  <span className="hidden sm:inline">{workloadOpen ? "Hide workload" : "Workload"}</span>
                </Button>
              )}
            </div>
          </div>

          {coverageQuery.isLoading ? (
            <Skeleton className="h-64 w-full" />
          ) : filteredClasses.length === 0 || matrixSubjects.length === 0 ? (
            <p className="py-10 text-center text-[13.5px] text-[var(--ism-text-secondary)]">
              No active curriculum demand matches the current filter. Configure <Link to="/app/curriculum" className="text-[var(--ism-primary-text)] hover:underline">curriculum</Link> first.
            </p>
          ) : (
            <div className="overflow-auto max-h-[68vh] rounded-lg border border-[var(--ism-border)]">
              <table className="w-full border-collapse text-left text-[12.5px]">
                <thead className="sticky top-0 z-20 bg-[var(--ism-surface)] shadow-[0_1px_0_var(--ism-border)]">
                  <tr>
                    <th className="sticky left-0 z-30 bg-[var(--ism-surface)] px-3 py-2.5 text-[12px] font-semibold text-[var(--ism-text-muted)] border-r border-[var(--ism-border)] min-w-[116px]">
                      Class
                    </th>
                    {matrixSubjects.map((s, cIdx) => (
                      <th
                        key={s.id}
                        className={cn(
                          "px-2 py-2.5 text-[11.5px] font-semibold text-[var(--ism-text-muted)] min-w-[134px] transition-colors",
                          hoveredCell?.col === cIdx && "bg-[var(--ism-primary-soft)]/50 text-[var(--ism-primary-text)]"
                        )}
                      >
                        <span className="block truncate" title={s.name}>{s.code}</span>
                      </th>
                    ))}
                  </tr>
                </thead>
                <tbody className="divide-y divide-[var(--ism-border)]">
                  {filteredClasses.map((cls, rIdx) => {
                    const rowMap = new Map(cls.subjects.map((r) => [r.subjectId, r]));
                    const rowHot = hoveredCell?.row === rIdx;
                    return (
                      <tr key={cls.classSectionId} className={cn(rowHot && "bg-[var(--ism-primary-soft)]/20")}>
                        <td className={cn("sticky left-0 z-10 px-3 py-2 font-semibold text-[var(--ism-text)] border-r border-[var(--ism-border)] whitespace-nowrap", rowHot ? "bg-[var(--ism-primary-soft)]/45" : "bg-[var(--ism-surface)]")}>
                          {cls.displayName}
                          <span className="ml-1.5 text-[11px] font-normal text-[var(--ism-text-muted)] tabular-nums">
                            {cls.coveredPeriods}/{cls.totalRequiredPeriods}
                          </span>
                        </td>
                        {matrixSubjects.map((subj, cIdx) => {
                          const row = rowMap.get(subj.id);
                          if (!row || row.requiredPeriods === 0) {
                            return (
                              <td key={subj.id} className="px-1.5 py-1.5 text-center text-[var(--ism-text-muted)]">—</td>
                            );
                          }
                          const assigned = Boolean(row.assignmentId);
                          const invalid = assigned && row.issues.length > 0;
                          const teacherMatched = selectedTeacherHighlight && row.teacherId === selectedTeacherHighlight;
                          return (
                            <td
                              key={subj.id}
                              onMouseEnter={() => setHoveredCell({ row: rIdx, col: cIdx })}
                              onMouseLeave={() => setHoveredCell(null)}
                              className={cn("px-1.5 py-1.5 align-top", hoveredCell?.col === cIdx && "bg-[var(--ism-primary-soft)]/15")}
                            >
                              <button
                                type="button"
                                onClick={() => {
                                  setActionError(null);
                                  setPickerSearch("");
                                  setPickerTarget({
                                    classSectionId: cls.classSectionId,
                                    classDisplayName: cls.displayName,
                                    row,
                                  });
                                }}
                                className={cn(
                                  "w-full rounded-lg border px-2 py-1.5 text-left transition-colors cursor-pointer",
                                  invalid
                                    ? "border-[var(--ism-danger-border)] bg-[var(--ism-danger-bg)] text-[var(--ism-danger)]"
                                    : teacherMatched
                                      ? "border-[var(--ism-primary)] bg-[var(--ism-primary-soft)] ring-1 ring-[var(--ism-primary)]"
                                      : assigned
                                        ? "border-[var(--ism-border)] bg-[var(--ism-surface)] hover:border-[var(--ism-primary)]"
                                        : "border-dashed border-[var(--ism-warning-border)] bg-[var(--ism-warning-bg)] text-[var(--ism-text)] hover:border-[var(--ism-primary)]"
                                )}
                                title={invalid ? row.issues.join(", ") : `${cls.displayName} · ${row.subjectName} · ${row.teacherDisplayName ?? "Unassigned"} (${row.requiredPeriods}p/wk)`}
                              >
                                <div className="flex items-center justify-between gap-1">
                                  <span className="truncate text-[12px] font-medium">
                                    {assigned ? row.teacherDisplayName : "Assign…"}
                                  </span>
                                  <span className="shrink-0 text-[10.5px] font-semibold tabular-nums text-[var(--ism-text-muted)]">
                                    {row.requiredPeriods}p{row.doubleBlocks > 0 ? `·${row.doubleBlocks}d` : ""}
                                  </span>
                                </div>
                                {invalid && (
                                  <span className="mt-0.5 block truncate text-[10px]">
                                    <AlertTriangle className="mr-0.5 inline h-2.5 w-2.5" />
                                    {humanizeCode(row.issues[0])}
                                  </span>
                                )}
                              </button>
                            </td>
                          );
                        })}
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            </div>
          )}
        </Card>

        {/* Collapsible Teacher Workload Sidebar */}
        {workloadOpen && !matrixFullscreen && (
        <Card className="p-4 sm:p-5 h-fit max-h-[680px] overflow-y-auto">
          <h2 className="text-[15px] font-semibold text-[var(--ism-text)] mb-1">Teacher workload</h2>
          <p className="text-[12px] text-[var(--ism-text-secondary)] mb-3">
            Click a teacher to highlight their classes in the matrix.
          </p>
          <div className="space-y-2.5">
            {sortedTeachers.map((t) => {
                const cap = Math.max(t.effectiveWeeklyUpperBound, 1);
                const pct = Math.min(100, Math.round((t.assignedWeeklyPeriods / cap) * 100));
                const activeHi = selectedTeacherHighlight === t.teacherId;
                return (
                  <button
                    key={t.teacherId}
                    type="button"
                    onClick={() => setSelectedTeacherHighlight((prev) => (prev === t.teacherId ? null : t.teacherId))}
                    className={cn(
                      "w-full rounded-lg border p-2.5 text-left transition-colors cursor-pointer",
                      activeHi ? "border-[var(--ism-primary)] bg-[var(--ism-primary-soft)]/50" : "border-[var(--ism-border)] hover:border-[var(--ism-border-strong)]"
                    )}
                  >
                    <div className="flex items-center justify-between gap-2 text-[12.5px]">
                      <span className="truncate font-medium text-[var(--ism-text)]">
                        {t.displayName}
                        {t.principalProfile && <span className="ml-1 text-[11px] text-[var(--ism-primary-text)]">(P)</span>}
                      </span>
                      <span className={cn("tabular-nums font-semibold shrink-0", t.overloaded ? "text-[var(--ism-danger)]" : "text-[var(--ism-text-secondary)]")}>
                        {t.assignedWeeklyPeriods}/{t.effectiveWeeklyUpperBound}
                      </span>
                    </div>
                    <div className="mt-1.5 h-1.5 rounded-full bg-[var(--ism-surface-muted)] overflow-hidden">
                      <div
                        className={cn("h-full rounded-full", t.overloaded ? "bg-[var(--ism-danger)]" : pct >= 85 ? "bg-[var(--ism-primary)]" : "bg-[var(--ism-accent-mint)]")}
                        style={{ width: `${pct}%` }}
                      />
                    </div>
                  </button>
                );
              })}
          </div>
        </Card>
        )}
      </div>

      {/* Candidate Picker Dialog */}
      <Dialog
        open={Boolean(pickerTarget)}
        onClose={() => setPickerTarget(null)}
        title={
          pickerTarget
            ? `${pickerTarget.classDisplayName} — ${pickerTarget.row.subjectName}`
            : "Assign teacher"
        }
        description={
          pickerTarget
            ? `Derived load: ${pickerTarget.row.requiredPeriods} period(s)/week${pickerTarget.row.doubleBlocks > 0 ? `, ${pickerTarget.row.doubleBlocks} double block(s)` : ""}. Candidates are checked against eligibility, capacity, and common free slots.`
            : undefined
        }
        maxWidthClass="max-w-2xl"
      >
        <div className="space-y-3">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <input
              type="search"
              value={pickerSearch}
              onChange={(e) => setPickerSearch(e.target.value)}
              placeholder="Filter teacher candidates…"
              className="h-9 flex-1 min-w-[200px] rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 text-[13px]"
            />
            {pickerTarget?.row.assignmentId && (
              <Button
                variant="outline"
                size="sm"
                disabled={removeMut.isPending}
                onClick={() => removeMut.mutate(pickerTarget.row.assignmentId!)}
              >
                <Trash2 className="h-3.5 w-3.5 text-[var(--ism-danger)]" /> Remove assignment
              </Button>
            )}
          </div>

          {candidatesQuery.isLoading ? (
            <div className="space-y-2">{[1, 2, 3].map((i) => <Skeleton key={i} className="h-14 w-full" />)}</div>
          ) : (
            <div className="max-h-[55vh] space-y-2 overflow-y-auto pr-1">
              {filteredCandidates.map((c) => {
                const isCurrent = pickerTarget?.row.teacherId === c.teacherId;
                return (
                  <div
                    key={c.teacherId}
                    className={cn(
                      "flex flex-wrap items-center justify-between gap-3 rounded-lg border p-3",
                      isCurrent
                        ? "border-[var(--ism-primary)] bg-[var(--ism-primary-soft)]/40"
                        : c.assignable
                          ? "border-[var(--ism-border)]"
                          : "border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/35 opacity-80"
                    )}
                  >
                    <div className="min-w-0 flex-1">
                      <div className="flex flex-wrap items-center gap-1.5">
                        <span className="font-medium text-[13.5px] text-[var(--ism-text)]">{c.displayName}</span>
                        <span className="text-[11.5px] text-[var(--ism-text-muted)]">{c.teacherCode}</span>
                        {c.principalProfile && <Badge tone="brand">Principal</Badge>}
                        {c.eligible ? <Badge tone="success">Eligible</Badge> : <Badge tone="danger">Ineligible</Badge>}
                      </div>
                      <p className="mt-1 text-[12px] text-[var(--ism-text-secondary)] tabular-nums">
                        Load: {c.currentAssignedWeeklyPeriods}/{c.effectiveWeeklyUpperBound} (projected {c.projectedAssignedWeeklyPeriods}) ·
                        Common slots: {c.commonAvailableSlots} · Available double periods: {c.commonMaxDisjointDoubleBlocks}
                      </p>
                      {c.blockingReasons.length > 0 && (
                        <p className="mt-0.5 text-[11.5px] text-[var(--ism-danger)]">
                          Blocked: {c.blockingReasons.map(humanizeCode).join(", ")}
                        </p>
                      )}
                      {c.warnings.length > 0 && (
                        <p className="mt-0.5 text-[11.5px] text-[var(--ism-warning)]">
                          Note: {c.warnings.map(humanizeCode).join(", ")}
                        </p>
                      )}
                    </div>
                    <Button
                      size="sm"
                      variant={isCurrent ? "secondary" : "primary"}
                      disabled={isCurrent || !c.assignable || c.blockingReasons.length > 0 || assignMut.isPending || candidatesQuery.isFetching}
                      onClick={() => assignMut.mutate(c)}
                    >
                      <UserPlus className="h-3.5 w-3.5" /> {isCurrent ? "Assigned" : "Assign"}
                    </Button>
                  </div>
                );
              })}
            </div>
          )}
        </div>
      </Dialog>

      {/* Auto Assign Teachers Preview Dialog (Global MRV planner + atomic apply) */}
      <Dialog
        open={autoOpen}
        onClose={() => !autoApplying && setAutoOpen(false)}
        title="Preview automatic teacher assignments"
        description="This preview covers all classes in the selected year. Existing assignments stay unchanged. Review the proposed teachers before confirming."
        maxWidthClass="max-w-4xl"
      >
        {autoLoading ? (
          <div className="space-y-2 py-4">
            <p className="text-[13px] text-[var(--ism-text-secondary)]">Computing globally balanced assignment plan…</p>
            {[1, 2, 3].map((i) => <Skeleton key={i} className="h-9 w-full" />)}
          </div>
        ) : autoError ? (
          <div className="space-y-3 py-2">
            <ErrorPanel title="Auto-assign failed" message={autoError} onRetry={() => void buildAutoAssignPreview()} />
            <div className="flex justify-end">
              <Button variant="outline" size="sm" onClick={() => setAutoOpen(false)}>Close</Button>
            </div>
          </div>
        ) : !autoPreview || (autoPreview.proposals.length === 0 && autoPreview.unresolved.length === 0) ? (
          <p className="py-4 text-[13.5px] text-[var(--ism-text-secondary)]">All class-subject pairs are already assigned.</p>
        ) : (
          <div className="space-y-4">
            <div className="flex flex-wrap gap-3 text-[12.5px]">
              <Badge tone="success">Proposed: {autoPreview.assignedCount} ({autoPreview.assignedPeriods}p)</Badge>
              {autoPreview.unresolvedCount > 0 && (
                <Badge tone="warning">Unresolved: {autoPreview.unresolvedCount} ({autoPreview.unresolvedPeriods}p)</Badge>
              )}

            </div>

            {autoPreview.proposals.length > 0 && (
              <div className="max-h-72 overflow-auto rounded-lg border border-[var(--ism-border)]">
                <table className="w-full text-left text-[12.5px]">
                  <thead className="sticky top-0 bg-[var(--ism-surface-muted)] text-[11.5px] text-[var(--ism-text-secondary)]">
                    <tr>
                      <th className="px-3 py-2">Class</th>
                      <th className="px-3 py-2">Subject</th>
                      <th className="px-3 py-2 text-right">Req</th>
                      <th className="px-3 py-2">Teacher name</th>
                      <th className="px-3 py-2 text-right">Current</th>
                      <th className="px-3 py-2 text-right">Proposed</th>
                      <th className="px-3 py-2 text-right">Remaining</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-[var(--ism-border)]">
                    {autoPreview.proposals.map((p) => (
                      <tr key={`${p.classSectionId}-${p.subjectId}`}>
                        <td className="px-3 py-2 font-medium">{p.classDisplayName}</td>
                        <td className="px-3 py-2">{p.subjectName}</td>
                        <td className="px-3 py-2 text-right tabular-nums">{p.requiredPeriods}</td>
                        <td className="px-3 py-2 font-medium text-emerald-700 dark:text-emerald-400">{p.teacherName}</td>
                        <td className="px-3 py-2 text-right tabular-nums">{p.currentWorkload}</td>
                        <td className="px-3 py-2 text-right tabular-nums">{p.proposedWorkload}</td>
                        <td className="px-3 py-2 text-right tabular-nums">{p.remainingCapacity}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}

            {autoPreview.unresolved.length > 0 && (
              <div className="space-y-1.5">
                <p className="text-[12.5px] font-semibold text-[var(--ism-warning)]">Unresolved requirements</p>
                <div className="max-h-40 overflow-auto rounded-lg border border-[var(--ism-warning-border)] bg-[var(--ism-warning-bg)]">
                  <table className="w-full text-left text-[12px]">
                    <tbody className="divide-y divide-[var(--ism-warning-border)]/50">
                      {autoPreview.unresolved.map((u) => (
                        <tr key={`${u.classSectionId}-${u.subjectId}`}>
                          <td className="px-3 py-1.5 font-medium">{u.classDisplayName}</td>
                          <td className="px-3 py-1.5">{u.subjectName} ({u.requiredPeriods}p)</td>
                          <td className="px-3 py-1.5 text-[var(--ism-text-secondary)]">{u.reason}</td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              </div>
            )}

            <div className="flex flex-wrap justify-between gap-2">
              <span className="text-[12.5px] text-[var(--ism-text-secondary)]">
                If school settings change, review a new preview before applying.
              </span>
              <div className="flex gap-2">
                <Button variant="outline" size="sm" disabled={autoApplying} onClick={() => setAutoOpen(false)}>Cancel</Button>
                <Button
                  variant="primary"
                  size="sm"
                  loading={autoApplying}
                  disabled={autoPreview.proposals.length === 0}
                  onClick={() => void applyAutoAssignPlan()}
                >
                  Confirm & apply {autoPreview.assignedCount} assignment(s)
                </Button>
              </div>
            </div>
          </div>
        )}
      </Dialog>
    </div>
  );
}
