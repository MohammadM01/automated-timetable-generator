import { useEffect, useMemo, useState } from "react";
import { Link, useOutletContext } from "react-router-dom";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  ChevronLeft,
  ChevronRight,
  Plus,
  RefreshCw,
  RotateCcw,
  Search,
  Trash2,
  UserCheck,
  UserMinus,
  UserPlus,
  Users,
} from "lucide-react";
import { Badge, Card, Skeleton } from "../../components/ui/Card";
import { Button } from "../../components/ui/Button";
import { Dialog } from "../../components/ui/Dialog";
import { Input } from "../../components/ui/Input";
import { EmptyState, ErrorPanel, useToast } from "../../components/ui/Feedback";
import { ApiClientError } from "../../lib/api/client";
import { cn } from "../../lib/utilities/cn";
import { compareAcademicNatural } from "../../lib/utilities/naturalSort";
import { useAuth } from "../auth/AuthProvider";
import type { AppShellContext } from "../../app/layouts/AppShell";
import type { EmploymentType, TeacherResponse, TeacherWorkloadReconciliation } from "../../types/api";
import { schoolApi } from "../school/schoolApi";
import { dataManagementApi, type DeletionPreviewResponse } from "../data-management/dataManagementApi";
import { RecordDeleteDialog } from "../data-management/RecordDeleteDialog";
import { ExcelActionsBar } from "../import/ExcelActionsBar";
import {
  teachersApi,
  type BulkRestoreWorkloadDefaultsPreviewResponse,
} from "./teachersApi";

const PAGE_SIZE = 20;

export default function TeacherDirectoryPage() {
  const { user } = useAuth();
  const schoolId = user?.membership.schoolId ?? "";
  const { selectedYearId, setSelectedYearId, setYears } = useOutletContext<AppShellContext>();
  const queryClient = useQueryClient();
  const { notify } = useToast();

  const yearsQuery = useQuery({
    queryKey: ["school", schoolId, "academic-years"],
    queryFn: ({ signal }) => schoolApi.listYears(signal),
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

  const [searchInput, setSearchInput] = useState("");
  const [search, setSearch] = useState("");
  const [statusFilter, setStatusFilter] = useState<"all" | "active" | "inactive">("all");
  const [employmentFilter, setEmploymentFilter] = useState<EmploymentType | "">("");
  const [sort, setSort] = useState("displayName,asc");
  const [clientSort, setClientSort] = useState<"default" | "workloadDesc" | "remainingDesc">("default");
  const [page, setPage] = useState(0);
  const [toggleTarget, setToggleTarget] = useState<TeacherResponse | null>(null);
  const [selectedIds, setSelectedIds] = useState<Set<string>>(new Set());
  const [bulkConfirm, setBulkConfirm] = useState<"ACTIVATE" | "DEACTIVATE" | "DELETE" | null>(null);
  const [bulkCascade, setBulkCascade] = useState(false);
  const [restoreOpen, setRestoreOpen] = useState(false);
  const [restoreMaxConsec, setRestoreMaxConsec] = useState(true);
  const [restoreClearTargets, setRestoreClearTargets] = useState(false);
  const [restoreClearMinFree, setRestoreClearMinFree] = useState(false);
  const [restoreIncludePrincipal, setRestoreIncludePrincipal] = useState(false);
  const [restorePreview, setRestorePreview] = useState<BulkRestoreWorkloadDefaultsPreviewResponse | null>(null);
  const [restoreLoading, setRestoreLoading] = useState(false);
  const [restoreError, setRestoreError] = useState<string | null>(null);
  const [deleteTarget, setDeleteTarget] = useState<TeacherResponse | null>(null);
  const [deletePreview, setDeletePreview] = useState<DeletionPreviewResponse | null>(null);
  const [deleteLoading, setDeleteLoading] = useState(false);
  const [deleteError, setDeleteError] = useState<string | null>(null);

  useEffect(() => {
    const t = window.setTimeout(() => {
      setSearch(searchInput);
      setPage(0);
    }, 250);
    return () => window.clearTimeout(t);
  }, [searchInput]);

  const teachersQuery = useQuery({
    queryKey: ["school", schoolId, "teachers", { search, statusFilter, employmentFilter, sort, page }],
    queryFn: ({ signal }) =>
      teachersApi.listTeachers(
        {
          search,
          active: statusFilter === "all" ? undefined : statusFilter === "active",
          employmentType: employmentFilter || undefined,
          page,
          size: PAGE_SIZE,
          sort,
        },
        signal
      ),
    enabled: Boolean(schoolId),
  });

  // Single-call aggregated workload join (zero N+1 per-teacher fetches!)
  const coverageQuery = useQuery({
    queryKey: ["school", schoolId, "year", selectedYearId, "coverage"],
    queryFn: ({ signal }) => teachersApi.getCoverage(selectedYearId!, signal),
    enabled: Boolean(schoolId && selectedYearId),
  });

  const workloadById = useMemo(() => {
    const map = new Map<string, TeacherWorkloadReconciliation>();
    for (const w of coverageQuery.data?.teachers ?? []) {
      map.set(w.teacherId, w);
    }
    return map;
  }, [coverageQuery.data]);

  const summaryStats = useMemo(() => {
    const all = coverageQuery.data?.teachers ?? [];
    const activeList = all.filter((w) => w.active);
    const totalCap = activeList.reduce((sum, w) => sum + (w.teachingEnabled ? w.effectiveWeeklyUpperBound : 0), 0);
    const totalAssigned = activeList.reduce((sum, w) => sum + w.assignedWeeklyPeriods, 0);
    const overloaded = activeList.filter((w) => w.overloaded).length;
    const unassigned = activeList.filter((w) => w.teachingEnabled && w.assignedWeeklyPeriods === 0).length;
    return {
      active: activeList.length,
      availableCap: Math.max(0, totalCap - totalAssigned),
      overloaded,
      unassigned,
    };
  }, [coverageQuery.data]);

  const sortedItems = useMemo(() => {
    const raw = (teachersQuery.data?.items ?? []).slice();
    if (clientSort === "workloadDesc") {
      return raw.sort(
        (a, b) =>
          (workloadById.get(b.id)?.assignedWeeklyPeriods ?? -1) -
          (workloadById.get(a.id)?.assignedWeeklyPeriods ?? -1)
      );
    }
    if (clientSort === "remainingDesc") {
      const rem = (id: string) => {
        const w = workloadById.get(id);
        return w && w.teachingEnabled ? w.effectiveWeeklyUpperBound - w.assignedWeeklyPeriods : -999;
      };
      return raw.sort((a, b) => rem(b.id) - rem(a.id));
    }
    if (sort === "teacherCode,asc") {
      return raw.sort((a, b) => compareAcademicNatural(a.teacherCode || a.displayName, b.teacherCode || b.displayName));
    }
    if (sort === "displayName,asc") {
      return raw.sort((a, b) => compareAcademicNatural(a.displayName, b.displayName));
    }
    return raw;
  }, [teachersQuery.data, clientSort, sort, workloadById]);

  const toggleActiveMutation = useMutation({
    mutationFn: async (teacher: TeacherResponse) => {
      const fresh = await teachersApi.getTeacher(teacher.id);
      return teachersApi.updateTeacher(teacher.id, { active: !teacher.active }, fresh.etag);
    },
    onSuccess: (res) => {
      setToggleTarget(null);
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId] });
      notify({
        tone: "success",
        title: res.data.active ? `${res.data.displayName} reactivated` : `${res.data.displayName} deactivated`,
        description: "Teacher records and past timetables are preserved.",
      });
    },
    onError: (err) => {
      setToggleTarget(null);
      notify({
        tone: "danger",
        title: "Could not update teacher status",
        description: err instanceof ApiClientError ? err.message : "Please try again.",
      });
    },
  });

  async function openDeleteModal(teacher: TeacherResponse) {
    setDeleteTarget(teacher);
    setDeletePreview(null);
    setDeleteError(null);
    setDeleteLoading(true);
    try {
      const preview = await dataManagementApi.previewTeacherDeletion(teacher.id);
      setDeletePreview(preview);
    } catch (err) {
      setDeleteError(err instanceof ApiClientError ? err.message : "Could not load dependency preview.");
    } finally {
      setDeleteLoading(false);
    }
  }

  const deleteTeacherMut = useMutation({
    mutationFn: (vars: { id: string; cascade: boolean }) =>
      dataManagementApi.deleteTeacher(vars.id, vars.cascade),
    onSuccess: (res) => {
      setDeleteTarget(null);
      setDeletePreview(null);
      setSelectedIds((prev) => {
        const next = new Set(prev);
        next.delete(res.entityId);
        return next;
      });
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId] });
      notify({ tone: "success", title: "Teacher deleted", description: res.message });
    },
    onError: (err) => {
      setDeleteError(err instanceof ApiClientError ? err.message : "Could not delete teacher.");
    },
  });

  const reassignTeacherMut = useMutation({
    mutationFn: (vars: {
      id: string;
      reassignments: Array<{ assignmentId: string; targetTeacherId: string }>;
      deleteAfter: boolean;
    }) =>
      dataManagementApi.reassignTeacher(vars.id, {
        reassignments: vars.reassignments,
        deleteAfterReassign: vars.deleteAfter,
      }),
    onSuccess: (res) => {
      setDeleteTarget(null);
      setDeletePreview(null);
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId] });
      notify({ tone: "success", title: "Responsibilities reassigned", description: res.message });
    },
    onError: (err) => {
      setDeleteError(err instanceof ApiClientError ? err.message : "Reassignment failed.");
    },
  });

  const bulkActionMut = useMutation({
    mutationFn: (vars: { action: "ACTIVATE" | "DEACTIVATE" | "DELETE"; cascade: boolean }) =>
      dataManagementApi.bulkTeachers(vars.action, Array.from(selectedIds), vars.cascade),
    onSuccess: (res) => {
      setBulkConfirm(null);
      setBulkCascade(false);
      setSelectedIds(new Set());
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId] });
      notify({
        tone: res.failedCount > 0 ? "info" : "success",
        title: `Bulk action finished (${res.succeededCount}/${res.requestedCount})`,
        description:
          res.failedCount > 0
            ? `${res.failedCount} teacher(s) could not be updated due to dependencies.`
            : "All selected teachers updated.",
      });
    },
    onError: (err) => {
      setBulkConfirm(null);
      notify({
        tone: "danger",
        title: "Bulk action failed",
        description: err instanceof ApiClientError ? err.message : "Please try again.",
      });
    },
  });

  async function loadRestorePreview(opts?: {
    maxC?: boolean;
    targets?: boolean;
    minFree?: boolean;
    principal?: boolean;
  }) {
    if (!selectedYearId || selectedIds.size === 0) return;
    setRestoreLoading(true);
    setRestoreError(null);
    try {
      const preview = await teachersApi.previewBulkRestoreWorkloadDefaults(selectedYearId, {
        teacherIds: Array.from(selectedIds),
        restoreMaxConsecutive: opts?.maxC ?? restoreMaxConsec,
        clearTargets: opts?.targets ?? restoreClearTargets,
        clearMinFree: opts?.minFree ?? restoreClearMinFree,
        includePrincipal: opts?.principal ?? restoreIncludePrincipal,
      });
      setRestorePreview(preview);
    } catch (err) {
      setRestorePreview(null);
      setRestoreError(err instanceof ApiClientError ? err.message : "Could not load workload defaults preview.");
    } finally {
      setRestoreLoading(false);
    }
  }

  const applyRestoreDefaultsMut = useMutation({
    mutationFn: () =>
      teachersApi.applyBulkRestoreWorkloadDefaults(selectedYearId!, {
        teacherIds: Array.from(selectedIds),
        restoreMaxConsecutive: restoreMaxConsec,
        clearTargets: restoreClearTargets,
        clearMinFree: restoreClearMinFree,
        includePrincipal: restoreIncludePrincipal,
        expectedConfigRevision: restorePreview?.schedulingConfigRevision,
      }),
    onSuccess: (res) => {
      setRestoreOpen(false);
      setRestorePreview(null);
      setSelectedIds(new Set());
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId] });
      notify({
        tone: "success",
        title: `Workload defaults restored (${res.updatedCount} updated)`,
        description:
          res.unchangedCount + res.skippedCount > 0
            ? `${res.unchangedCount} already default · ${res.skippedCount} skipped.`
            : "Selected teachers now inherit school defaults.",
      });
    },
    onError: (err) => {
      setRestoreError(err instanceof ApiClientError ? err.message : "Could not restore workload defaults.");
    },
  });

  const visibleIds = sortedItems.map((t) => t.id);
  const allVisibleSelected = visibleIds.length > 0 && visibleIds.every((id) => selectedIds.has(id));
  function toggleRow(id: string) {
    setSelectedIds((prev) => {
      const next = new Set(prev);
      if (next.has(id)) next.delete(id);
      else next.add(id);
      return next;
    });
  }
  function toggleSelectAllVisible() {
    setSelectedIds((prev) => {
      const next = new Set(prev);
      if (allVisibleSelected) visibleIds.forEach((id) => next.delete(id));
      else visibleIds.forEach((id) => next.add(id));
      return next;
    });
  }

  const data = teachersQuery.data;
  const errObj = teachersQuery.error instanceof ApiClientError ? teachersQuery.error : null;

  return (
    <div className="space-y-6">
      {/* Header */}
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <p className="text-[12.5px] font-medium text-[var(--ism-text-secondary)]">
            Staff directory &amp; workload summary
            {data && ` · ${data.totalElements} matching`}
          </p>
          <h1 className="mt-1 text-[22px] font-semibold tracking-[-0.025em] text-[var(--ism-text)]">
            Teachers
          </h1>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          {selectedYearId && (
            <Link to="/app/teachers/principal">
              <Button variant="outline" size="sm">
                <UserCheck className="h-3.5 w-3.5" /> Principal profile
              </Button>
            </Link>
          )}
          <Button
            variant="outline"
            size="sm"
            onClick={() => {
              void teachersQuery.refetch();
              if (selectedYearId) void coverageQuery.refetch();
            }}
          >
            <RefreshCw className="h-3.5 w-3.5" /> Refresh
          </Button>
          <ExcelActionsBar
            scope="TEACHERS"
            title="Import teachers from Excel"
            description="Add or update multiple teachers at once using our template or your school's spreadsheet."
            schoolId={schoolId}
            academicYearId={selectedYearId || undefined}
            requiresAcademicYear={false}
          />
          <Link to="/app/teachers/new">
            <Button variant="primary" size="sm">
              <Plus className="h-4 w-4" /> Add teachers
            </Button>
          </Link>
        </div>
      </div>

      {/* Summary Stats */}
      <div className="grid grid-cols-2 gap-3 sm:grid-cols-4">
        <Card className="p-3.5">
          <p className="text-[11.5px] font-medium text-[var(--ism-text-muted)]">Active teachers</p>
          <p className="mt-1 text-[22px] font-semibold tabular-nums text-[var(--ism-text)]">
            {summaryStats.active || data?.totalElements || 0}
          </p>
        </Card>
        <Card className="p-3.5">
          <p className="text-[11.5px] font-medium text-[var(--ism-text-muted)]">Available capacity</p>
          <p className="mt-1 text-[22px] font-semibold tabular-nums text-[var(--ism-primary-text)]">
            {summaryStats.availableCap}p
          </p>
        </Card>
        <Card className={cn("p-3.5", summaryStats.overloaded > 0 && "border-[var(--ism-danger-border)]")}>
          <p className="text-[11.5px] font-medium text-[var(--ism-text-muted)]">Overloaded</p>
          <p className={cn("mt-1 text-[22px] font-semibold tabular-nums", summaryStats.overloaded > 0 ? "text-[var(--ism-danger)]" : "text-[var(--ism-text)]")}>
            {summaryStats.overloaded}
          </p>
        </Card>
        <Card className="p-3.5">
          <p className="text-[11.5px] font-medium text-[var(--ism-text-muted)]">Unassigned staff</p>
          <p className="mt-1 text-[22px] font-semibold tabular-nums text-[var(--ism-text)]">
            {summaryStats.unassigned}
          </p>
        </Card>
      </div>

      {/* Filters */}
      <Card className="p-4">
        <div className="grid gap-3 sm:grid-cols-[1.4fr_150px_150px_210px]">
          <div className="relative">
            <Search className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-[var(--ism-text-muted)]" />
            <Input
              aria-label="Search teachers"
              placeholder="Search by name or code…"
              value={searchInput}
              onChange={(e) => setSearchInput(e.target.value)}
              className="pl-9"
            />
          </div>
          <select
            aria-label="Filter by status"
            value={statusFilter}
            onChange={(e) => { setStatusFilter(e.target.value as "all" | "active" | "inactive"); setPage(0); }}
            className="h-10 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 text-[13.5px]"
          >
            <option value="all">All statuses</option>
            <option value="active">Active only</option>
            <option value="inactive">Inactive only</option>
          </select>
          <select
            aria-label="Filter by employment type"
            value={employmentFilter}
            onChange={(e) => { setEmploymentFilter(e.target.value as EmploymentType | ""); setPage(0); }}
            className="h-10 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 text-[13.5px]"
          >
            <option value="">All types</option>
            <option value="FULL_TIME">Full-time</option>
            <option value="PART_TIME">Part-time</option>
            <option value="VISITING">Visiting</option>
          </select>
          <select
            aria-label="Sort teachers"
            value={clientSort !== "default" ? clientSort : sort}
            onChange={(e) => {
              const v = e.target.value;
              if (v === "workloadDesc" || v === "remainingDesc") {
                setClientSort(v);
              } else {
                setClientSort("default");
                setSort(v);
              }
              setPage(0);
            }}
            className="h-10 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 text-[13.5px]"
          >
            <option value="displayName,asc">Name (A–Z)</option>
            <option value="displayName,desc">Name (Z–A)</option>
            <option value="teacherCode,asc">Code (natural order)</option>
            <option value="workloadDesc">Highest workload</option>
            <option value="remainingDesc">Most remaining capacity</option>
          </select>
        </div>
      </Card>

      {teachersQuery.error && (
        <ErrorPanel
          title="Could not load teachers"
          message={errObj?.message ?? "Please try again."}
          correlationId={errObj?.correlationId}
          onRetry={() => void teachersQuery.refetch()}
        />
      )}

      {selectedIds.size > 0 && (
        <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-[var(--ism-primary)]/30 bg-[var(--ism-primary-soft)]/50 px-4 py-2.5 text-[13px]">
          <span className="font-semibold text-[var(--ism-text)]">
            {selectedIds.size} selected <span className="font-normal text-[var(--ism-text-secondary)]">(this page selection)</span>
          </span>
          <div className="flex flex-wrap items-center gap-2">
            {selectedYearId && (
              <Button
                variant="outline"
                size="sm"
                onClick={() => {
                  setRestoreOpen(true);
                  void loadRestorePreview();
                }}
              >
                <RotateCcw className="h-3.5 w-3.5" /> Restore defaults
              </Button>
            )}
            <Button variant="outline" size="sm" onClick={() => setBulkConfirm("ACTIVATE")}>Activate</Button>
            <Button variant="outline" size="sm" onClick={() => setBulkConfirm("DEACTIVATE")}>Deactivate</Button>
            <Button variant="danger" size="sm" onClick={() => setBulkConfirm("DELETE")}>
              <Trash2 className="h-3.5 w-3.5" /> Delete selected
            </Button>
            <Button variant="ghost" size="sm" onClick={() => setSelectedIds(new Set())}>Clear</Button>
          </div>
        </div>
      )}

      {/* Directory List / Table */}
      <Card className="overflow-hidden">
        {teachersQuery.isLoading ? (
          <div className="p-5 space-y-3">
            {[1, 2, 3, 4, 5].map((i) => <Skeleton key={i} className="h-12 w-full" />)}
          </div>
        ) : !data || data.items.length === 0 ? (
          <div className="p-6">
            <EmptyState
              icon={<Users className="h-5 w-5" />}
              title={search || statusFilter !== "all" || employmentFilter ? "No matching teachers" : "No teachers added yet"}
              description={
                search || statusFilter !== "all" || employmentFilter
                  ? "Adjust your search or filters to see more teachers."
                  : "Add individual teachers or use fast multi-row entry to onboard your entire staff."
              }
              action={
                <Link to="/app/teachers/new">
                  <Button variant="primary" size="sm">
                    <UserPlus className="h-4 w-4" /> Add teachers
                  </Button>
                </Link>
              }
            />
          </div>
        ) : (
          <>
            {/* Desktop Table */}
            <div className="hidden overflow-x-auto md:block">
              <table className="w-full text-left text-[13.5px]">
                <thead className="border-b border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/45 text-[12px] font-semibold uppercase tracking-[0.04em] text-[var(--ism-text-muted)]">
                  <tr>
                    <th className="w-10 px-4 py-3">
                      <input
                        type="checkbox"
                        aria-label="Select all visible teachers"
                        checked={allVisibleSelected}
                        onChange={toggleSelectAllVisible}
                        className="h-4 w-4 accent-[var(--ism-primary)]"
                      />
                    </th>
                    <th className="px-4 py-3">Teacher</th>
                    <th className="px-4 py-3">Code</th>
                    <th className="px-4 py-3">Type</th>
                    <th className="px-4 py-3">Status</th>
                    <th className="px-4 py-3">Weekly capacity</th>
                    <th className="px-4 py-3 text-right">Remaining</th>
                    <th className="px-5 py-3 text-right">Actions</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-[var(--ism-border)]">
                  {sortedItems.map((t) => {
                    const wl = workloadById.get(t.id);
                    const cap = wl?.policyConfigured && wl.teachingEnabled ? wl.effectiveWeeklyUpperBound : 0;
                    const assigned = wl?.assignedWeeklyPeriods ?? 0;
                    const rem = cap > 0 ? cap - assigned : null;
                    const pct = cap > 0 ? Math.min(100, Math.round((assigned / cap) * 100)) : 0;
                    const nearCap = cap > 0 && !wl?.overloaded && pct >= 85;
                    return (
                      <tr
                        key={t.id}
                        className={cn(
                          "hover:bg-[var(--ism-surface-muted)]/35 transition-colors",
                          t.isPrincipalProfile && "bg-[var(--ism-primary-soft)]/25",
                          selectedIds.has(t.id) && "bg-[var(--ism-primary-soft)]/35"
                        )}
                      >
                        <td className="w-10 px-4 py-3.5">
                          <input
                            type="checkbox"
                            aria-label={`Select ${t.displayName}`}
                            checked={selectedIds.has(t.id)}
                            onChange={() => toggleRow(t.id)}
                            className="h-4 w-4 accent-[var(--ism-primary)]"
                          />
                        </td>
                        <td className="px-4 py-3.5">
                          <Link
                            to={`/app/teachers/${t.id}`}
                            className="font-medium text-[var(--ism-text)] hover:text-[var(--ism-primary-text)]"
                          >
                            {t.displayName}
                          </Link>
                          {t.isPrincipalProfile && (
                            <Badge tone="brand" className="ml-2">Principal</Badge>
                          )}
                        </td>
                        <td className="px-4 py-3.5 font-mono text-[12.5px] text-[var(--ism-text-secondary)]">
                          {t.teacherCode ?? "—"}
                        </td>
                        <td className="px-4 py-3.5 text-[var(--ism-text-secondary)]">
                          {t.employmentType.replace("_", "-")}
                        </td>
                        <td className="px-4 py-3.5">
                          <Badge tone={t.active ? "success" : "neutral"}>
                            {t.active ? "Active" : "Inactive"}
                          </Badge>
                        </td>
                        <td className="px-4 py-3.5 min-w-[165px]">
                          {wl?.policyConfigured ? (
                            wl.teachingEnabled ? (
                              <div className="space-y-1">
                                <div className="flex items-center justify-between text-[12.5px] tabular-nums">
                                  <span className={cn("font-semibold", wl.overloaded ? "text-[var(--ism-danger)]" : nearCap ? "text-[var(--ism-primary-text)]" : "text-[var(--ism-text)]")}>
                                    {assigned}/{cap}
                                  </span>
                                  {wl.overloaded ? (
                                    <Badge tone="danger" className="text-[10px]">Over</Badge>
                                  ) : nearCap ? (
                                    <Badge tone="brand" className="text-[10px]">High</Badge>
                                  ) : null}
                                </div>
                                <div className="h-1.5 overflow-hidden rounded-full bg-[var(--ism-surface-muted)]">
                                  <div
                                    className={cn(
                                      "h-full rounded-full transition-all",
                                      wl.overloaded ? "bg-[var(--ism-danger)]" : nearCap ? "bg-[var(--ism-primary)]" : "bg-[var(--ism-accent-mint)]"
                                    )}
                                    style={{ width: `${pct}%` }}
                                  />
                                </div>
                              </div>
                            ) : (
                              <span className="text-[12.5px] text-[var(--ism-text-muted)]">0 (Admin only)</span>
                            )
                          ) : (
                            <span className="text-[12.5px] text-[var(--ism-text-muted)]">Not configured</span>
                          )}
                        </td>
                        <td className={cn("px-4 py-3.5 text-right tabular-nums font-medium", rem !== null && rem < 0 && "text-[var(--ism-danger)]")}>
                          {rem === null ? "—" : rem}
                        </td>
                        <td className="px-5 py-3.5">
                          <div className="flex items-center justify-end gap-1.5">
                            <Link to={`/app/teachers/${t.id}`}>
                              <Button variant="outline" size="sm">Manage</Button>
                            </Link>
                            <Button
                              variant="ghost"
                              size="sm"
                              onClick={() => setToggleTarget(t)}
                              title={t.active ? `Deactivate ${t.displayName}` : `Reactivate ${t.displayName}`}
                              aria-label={t.active ? `Deactivate ${t.displayName}` : `Reactivate ${t.displayName}`}
                            >
                              {t.active ? <UserMinus className="h-3.5 w-3.5" /> : <UserPlus className="h-3.5 w-3.5" />}
                            </Button>
                            <Button
                              variant="ghost"
                              size="sm"
                              onClick={() => void openDeleteModal(t)}
                              title={`Delete ${t.displayName}`}
                              aria-label={`Delete ${t.displayName}`}
                              className="text-[var(--ism-danger)] hover:bg-[var(--ism-danger-bg)]"
                            >
                              <Trash2 className="h-3.5 w-3.5" />
                            </Button>
                          </div>
                        </td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            </div>

            {/* Mobile Card List */}
            <ul className="divide-y divide-[var(--ism-border)] md:hidden">
              {data.items.map((t) => {
                const wl = workloadById.get(t.id);
                return (
                  <li key={t.id} className="p-4 space-y-2.5">
                    <div className="flex items-start justify-between gap-2">
                      <div>
                        <Link to={`/app/teachers/${t.id}`} className="text-[14.5px] font-semibold text-[var(--ism-text)]">
                          {t.displayName}
                        </Link>
                        <p className="text-[12.5px] text-[var(--ism-text-muted)]">
                          {t.teacherCode ? `${t.teacherCode} · ` : ""}
                          {t.employmentType.replace("_", "-")}
                        </p>
                      </div>
                      <div className="flex items-center gap-1.5">
                        {t.isPrincipalProfile && <Badge tone="brand">Principal</Badge>}
                        <Badge tone={t.active ? "success" : "neutral"}>{t.active ? "Active" : "Inactive"}</Badge>
                      </div>
                    </div>
                    <div className="flex items-center justify-between text-[12.5px] text-[var(--ism-text-secondary)]">
                      <span className="tabular-nums">
                        Cap: {wl?.policyConfigured ? (wl.teachingEnabled ? wl.effectiveWeeklyUpperBound : "0") : "Not set"}
                        {" · "}
                        Assigned: {wl ? wl.assignedWeeklyPeriods : "—"}
                      </span>
                      <div className="flex items-center gap-1.5">
                        <Link to={`/app/teachers/${t.id}`}>
                          <Button variant="outline" size="sm">Manage</Button>
                        </Link>
                        <Button variant="ghost" size="sm" onClick={() => setToggleTarget(t)}>
                          {t.active ? "Deactivate" : "Activate"}
                        </Button>
                        <Button
                          variant="ghost"
                          size="sm"
                          onClick={() => void openDeleteModal(t)}
                          className="text-[var(--ism-danger)]"
                          aria-label={`Delete ${t.displayName}`}
                        >
                          <Trash2 className="h-3.5 w-3.5" />
                        </Button>
                      </div>
                    </div>
                  </li>
                );
              })}
            </ul>

            {/* Pagination */}
            {data.totalPages > 1 && (
              <div className="flex flex-wrap items-center justify-between gap-3 border-t border-[var(--ism-border)] px-5 py-3.5 text-[13px] text-[var(--ism-text-secondary)]">
                <span className="tabular-nums">
                  Page {data.page + 1} of {data.totalPages} ({data.totalElements} teachers)
                </span>
                <div className="flex items-center gap-2">
                  <Button
                    variant="outline"
                    size="sm"
                    disabled={page === 0}
                    onClick={() => setPage((p) => Math.max(0, p - 1))}
                  >
                    <ChevronLeft className="h-4 w-4" /> Previous
                  </Button>
                  <Button
                    variant="outline"
                    size="sm"
                    disabled={page + 1 >= data.totalPages}
                    onClick={() => setPage((p) => p + 1)}
                  >
                    Next <ChevronRight className="h-4 w-4" />
                  </Button>
                </div>
              </div>
            )}
          </>
        )}
      </Card>

      {/* Confirm Deactivate / Reactivate */}
      <Dialog
        open={toggleTarget !== null}
        onClose={() => setToggleTarget(null)}
        title={toggleTarget?.active ? `Deactivate ${toggleTarget.displayName}?` : `Reactivate ${toggleTarget?.displayName}?`}
      >
        <p className="text-[13.5px] leading-relaxed text-[var(--ism-text-secondary)]">
          {toggleTarget?.active
            ? "Deactivating preserves this teacher's past timetables, records, and availability without deleting anything."
            : "Reactivating restores this teacher as eligible for future teaching assignments."}
        </p>
        <div className="mt-5 flex justify-end gap-2">
          <Button variant="outline" size="sm" onClick={() => setToggleTarget(null)}>Cancel</Button>
          <Button
            variant={toggleTarget?.active ? "danger" : "primary"}
            size="sm"
            loading={toggleActiveMutation.isPending}
            onClick={() => toggleTarget && toggleActiveMutation.mutate(toggleTarget)}
          >
            {toggleTarget?.active ? "Deactivate" : "Reactivate"}
          </Button>
        </div>
      </Dialog>

      {/* Safe Deletion & Reassignment Modal */}
      <RecordDeleteDialog
        open={deleteTarget !== null}
        preview={deletePreview}
        loading={deleteLoading}
        submitting={deleteTeacherMut.isPending || reassignTeacherMut.isPending}
        error={deleteError}
        onClose={() => { setDeleteTarget(null); setDeletePreview(null); setDeleteError(null); }}
        onDeactivate={
          deleteTarget
            ? () => {
                const target = deleteTarget;
                setDeleteTarget(null);
                setToggleTarget(target);
              }
            : undefined
        }
        onConfirmDelete={(cascade) =>
          deleteTarget && deleteTeacherMut.mutate({ id: deleteTarget.id, cascade })
        }
        onConfirmReassign={(reassignments, deleteAfter) =>
          deleteTarget && reassignTeacherMut.mutate({ id: deleteTarget.id, reassignments, deleteAfter })
        }
      />

      {/* Bulk Action Confirmation */}
      <Dialog
        open={bulkConfirm !== null}
        onClose={() => { setBulkConfirm(null); setBulkCascade(false); }}
        title={
          bulkConfirm === "DELETE"
            ? `Delete ${selectedIds.size} selected teacher(s)?`
            : bulkConfirm === "DEACTIVATE"
              ? `Deactivate ${selectedIds.size} selected teacher(s)?`
              : `Activate ${selectedIds.size} selected teacher(s)?`
        }
      >
        <div className="space-y-3 text-[13.5px] text-[var(--ism-text-secondary)]">
          <p>
            This applies strictly to the <strong>{selectedIds.size}</strong> selected teacher(s) on this page.
          </p>
          {bulkConfirm === "DELETE" && (
            <label className="flex items-start gap-2 rounded-lg border border-red-200 bg-red-50/50 p-3 text-[12.5px] text-red-900 dark:border-red-900/60 dark:bg-red-950/30 dark:text-red-200 cursor-pointer">
              <input type="checkbox" checked={bulkCascade} onChange={(e) => setBulkCascade(e.target.checked)} className="mt-0.5 h-4 w-4 accent-red-600" />
              <span>Also remove dependent teaching assignments, fixed periods, and absences for selected teachers. Owner login accounts remain protected.</span>
            </label>
          )}
        </div>
        <div className="mt-5 flex justify-end gap-2">
          <Button variant="outline" size="sm" onClick={() => setBulkConfirm(null)}>Cancel</Button>
          <Button
            variant={bulkConfirm === "DELETE" ? "danger" : "primary"}
            size="sm"
            loading={bulkActionMut.isPending}
            onClick={() => bulkConfirm && bulkActionMut.mutate({ action: bulkConfirm, cascade: bulkCascade })}
          >
            Confirm {bulkConfirm?.toLowerCase()}
          </Button>
        </div>
      </Dialog>

      {/* Bulk Restore Workload Defaults Impact Preview Modal */}
      <Dialog
        open={restoreOpen}
        onClose={() => {
          setRestoreOpen(false);
          setRestorePreview(null);
          setRestoreError(null);
        }}
        title="Restore teachers to school workload defaults"
      >
        <div className="space-y-4 text-[13px] text-[var(--ism-text-secondary)]">
          <p>
            Preview how restoring selected overrides affects{" "}
            <strong className="text-[var(--ism-text)]">{selectedIds.size}</strong> selected teacher(s).
            No changes are saved until you confirm.
          </p>

          <div className="grid gap-2 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/40 p-3 sm:grid-cols-2">
            <label className="flex items-center gap-2 cursor-pointer">
              <input
                type="checkbox"
                checked={restoreMaxConsec}
                onChange={(e) => {
                  const v = e.target.checked;
                  setRestoreMaxConsec(v);
                  void loadRestorePreview({ maxC: v });
                }}
                className="h-4 w-4 accent-[var(--ism-primary)]"
              />
              <span>Max consecutive → school default</span>
            </label>
            <label className="flex items-center gap-2 cursor-pointer">
              <input
                type="checkbox"
                checked={restoreClearTargets}
                onChange={(e) => {
                  const v = e.target.checked;
                  setRestoreClearTargets(v);
                  void loadRestorePreview({ targets: v });
                }}
                className="h-4 w-4 accent-[var(--ism-primary)]"
              />
              <span>Clear exact/preferred weekly targets</span>
            </label>
            <label className="flex items-center gap-2 cursor-pointer">
              <input
                type="checkbox"
                checked={restoreClearMinFree}
                onChange={(e) => {
                  const v = e.target.checked;
                  setRestoreClearMinFree(v);
                  void loadRestorePreview({ minFree: v });
                }}
                className="h-4 w-4 accent-[var(--ism-primary)]"
              />
              <span>Clear min free period overrides</span>
            </label>
            <label className="flex items-center gap-2 cursor-pointer">
              <input
                type="checkbox"
                checked={restoreIncludePrincipal}
                onChange={(e) => {
                  const v = e.target.checked;
                  setRestoreIncludePrincipal(v);
                  void loadRestorePreview({ principal: v });
                }}
                className="h-4 w-4 accent-[var(--ism-primary)]"
              />
              <span>Include principal profile</span>
            </label>
          </div>

          {restoreError && (
            <div className="rounded-lg border border-red-200 bg-red-50 px-3 py-2 text-[12.5px] text-red-800 dark:border-red-900/60 dark:bg-red-950/30 dark:text-red-200">
              {restoreError}
            </div>
          )}

          {restoreLoading ? (
            <div className="space-y-2">
              <Skeleton className="h-8 w-full" />
              <Skeleton className="h-8 w-full" />
            </div>
          ) : restorePreview ? (
            <div className="space-y-3">
              <div className="flex flex-wrap gap-2 text-[12px]">
                <Badge tone="brand">School default: {restorePreview.schoolDefaultMaxConsecutive} consecutive</Badge>
                <Badge tone="success">Will update: {restorePreview.willUpdateCount}</Badge>
                <Badge tone="neutral">Already default: {restorePreview.alreadyDefaultCount}</Badge>
                {restorePreview.blockedCount > 0 && (
                  <Badge tone="danger">Blocked: {restorePreview.blockedCount}</Badge>
                )}
                {restorePreview.skippedCount > 0 && (
                  <Badge tone="warning">Skipped: {restorePreview.skippedCount}</Badge>
                )}
              </div>

              <div className="max-h-64 overflow-y-auto rounded-lg border border-[var(--ism-border)]">
                <table className="w-full text-left text-[12px]">
                  <thead className="sticky top-0 bg-[var(--ism-surface-muted)] text-[11px] uppercase text-[var(--ism-text-muted)]">
                    <tr>
                      <th className="px-3 py-2">Teacher</th>
                      <th className="px-2 py-2">Max consec</th>
                      <th className="px-2 py-2">Cap (assigned)</th>
                      <th className="px-3 py-2">Status</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-[var(--ism-border)]">
                    {restorePreview.items.map((it) => (
                      <tr key={it.teacherId}>
                        <td className="px-3 py-2">
                          <div className="font-medium text-[var(--ism-text)]">{it.displayName}</div>
                          <div className="text-[11px] text-[var(--ism-text-muted)]">{it.teacherCode}</div>
                        </td>
                        <td className="px-2 py-2 tabular-nums">
                          {it.currentMaxConsecutive ?? "—"} → {it.newMaxConsecutive ?? "—"}
                        </td>
                        <td className="px-2 py-2 tabular-nums">
                          {it.currentUpperBound} → {it.newUpperBound} ({it.assignedWeeklyPeriods})
                        </td>
                        <td className="px-3 py-2">
                          <Badge
                            tone={
                              it.status === "WILL_UPDATE"
                                ? "success"
                                : it.status === "BLOCKED"
                                  ? "danger"
                                  : it.status === "SKIPPED"
                                    ? "warning"
                                    : "neutral"
                            }
                          >
                            {it.status.replace("_", " ")}
                          </Badge>
                          {it.status === "BLOCKED" && (
                            <p className="mt-1 text-[11px] text-[var(--ism-danger)]">{it.reason}</p>
                          )}
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            </div>
          ) : null}
        </div>
        <div className="mt-5 flex justify-end gap-2">
          <Button
            variant="outline"
            size="sm"
            onClick={() => {
              setRestoreOpen(false);
              setRestorePreview(null);
              setRestoreError(null);
            }}
          >
            Cancel
          </Button>
          <Button
            variant="primary"
            size="sm"
            loading={applyRestoreDefaultsMut.isPending}
            disabled={!restorePreview?.canApply || restoreLoading}
            onClick={() => applyRestoreDefaultsMut.mutate()}
          >
            Confirm &amp; restore ({restorePreview?.willUpdateCount ?? 0})
          </Button>
        </div>
      </Dialog>
    </div>
  );
}
