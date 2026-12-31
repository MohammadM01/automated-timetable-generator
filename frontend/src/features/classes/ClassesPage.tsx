import { useEffect, useMemo, useState } from "react";
import { Link, useOutletContext } from "react-router-dom";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  AlertTriangle,
  CalendarOff,
  CheckCircle2,
  Edit3,
  Layers,
  Plus,
  RefreshCw,
  Search,
  Trash2,
} from "lucide-react";
import { Badge, Card, Skeleton } from "../../components/ui/Card";
import { Button } from "../../components/ui/Button";
import { Dialog } from "../../components/ui/Dialog";
import { Field, Input } from "../../components/ui/Input";
import { EmptyState, ErrorPanel, useToast } from "../../components/ui/Feedback";
import { ApiClientError } from "../../lib/api/client";
import { cn, formatNumber } from "../../lib/utilities/cn";
import { DAY_SHORT, parseCustomDivisionLabels } from "../../lib/schoolConfig/helpers";
import type { AppShellContext } from "../../app/layouts/AppShell";
import { useAuth } from "../auth/AuthProvider";
import { dashboardApi } from "../dashboard/dashboardApi";
import { classesApi } from "./classesApi";
import { dataManagementApi, type DeletionPreviewResponse } from "../data-management/dataManagementApi";
import { RecordDeleteDialog } from "../data-management/RecordDeleteDialog";
import { ExcelActionsBar } from "../import/ExcelActionsBar";
import type {
  BulkDivisionsPreviewResponse,
  ClassSectionResponse,
  StandardResponse,
} from "../../types/schoolConfigApi";

export default function ClassesPage() {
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

  const [selectedStandardId, setSelectedStandardId] = useState<string>("ALL");
  const [statusFilter, setStatusFilter] = useState<"ALL" | "ACTIVE" | "INACTIVE">("ALL");
  const [search, setSearch] = useState("");
  const [actionError, setActionError] = useState<ApiClientError | null>(null);

  // Dialog states
  const [stdDialogOpen, setStdDialogOpen] = useState(false);
  const [editingStd, setEditingStd] = useState<{ item: StandardResponse; etag: string | null } | null>(null);
  const [stdCode, setStdCode] = useState("");
  const [stdName, setStdName] = useState("");
  const [stdOrder, setStdOrder] = useState("1");

  const [clsDialogOpen, setClsDialogOpen] = useState(false);
  const [editingCls, setEditingCls] = useState<{ item: ClassSectionResponse; etag: string | null } | null>(null);
  const [clsStdId, setClsStdId] = useState("");
  const [clsDivLabel, setClsDivLabel] = useState("");
  const [clsCap, setClsCap] = useState("");
  const [clsRoom, setClsRoom] = useState("");

  const [bulkOpen, setBulkOpen] = useState(false);
  const [bulkStdId, setBulkStdId] = useState("");
  const [bulkMode, setBulkMode] = useState<"pattern" | "custom">("pattern");
  const [bulkPrefix, setBulkPrefix] = useState("G");
  const [selectedClassIds, setSelectedClassIds] = useState<Set<string>>(new Set());
  const [deleteKind, setDeleteKind] = useState<"standard" | "class" | null>(null);
  const [deleteTargetId, setDeleteTargetId] = useState<string | null>(null);
  const [deletePreview, setDeletePreview] = useState<DeletionPreviewResponse | null>(null);
  const [deleteLoading, setDeleteLoading] = useState(false);
  const [deleteError, setDeleteError] = useState<string | null>(null);

  async function openDeleteStandard(std: StandardResponse) {
    setDeleteKind("standard");
    setDeleteTargetId(std.id);
    setDeletePreview(null);
    setDeleteError(null);
    setDeleteLoading(true);
    try {
      setDeletePreview(await dataManagementApi.previewStandardDeletion(std.id));
    } catch (err) {
      setDeleteError(err instanceof ApiClientError ? err.message : "Could not load dependencies.");
    } finally {
      setDeleteLoading(false);
    }
  }

  async function openDeleteClass(cls: ClassSectionResponse) {
    setDeleteKind("class");
    setDeleteTargetId(cls.id);
    setDeletePreview(null);
    setDeleteError(null);
    setDeleteLoading(true);
    try {
      setDeletePreview(await dataManagementApi.previewClassDeletion(cls.id));
    } catch (err) {
      setDeleteError(err instanceof ApiClientError ? err.message : "Could not load dependencies.");
    } finally {
      setDeleteLoading(false);
    }
  }

  const deleteEntityMut = useMutation({
    mutationFn: (vars: { kind: "standard" | "class"; id: string; cascade: boolean }) =>
      vars.kind === "standard"
        ? dataManagementApi.deleteStandard(vars.id, vars.cascade)
        : dataManagementApi.deleteClass(vars.id, vars.cascade),
    onSuccess: (res) => {
      setDeleteKind(null);
      setDeleteTargetId(null);
      setDeletePreview(null);
      setSelectedClassIds((prev) => { const n = new Set(prev); n.delete(res.entityId); return n; });
      invalidateStructure();
      toast.notify({ title: "Deleted permanently", description: res.message, tone: "success" });
    },
    onError: (err) => setDeleteError(err instanceof ApiClientError ? err.message : "Delete failed."),
  });

  const bulkClassesMut = useMutation({
    mutationFn: (action: "ACTIVATE" | "DEACTIVATE" | "DELETE") =>
      dataManagementApi.bulkClasses(action, Array.from(selectedClassIds), action === "DELETE"),
    onSuccess: (res) => {
      setSelectedClassIds(new Set());
      invalidateStructure();
      toast.notify({ title: `Updated ${res.succeededCount}/${res.requestedCount} class(es)`, tone: res.failedCount > 0 ? "info" : "success" });
    },
    onError: (err) => setActionError(err instanceof ApiClientError ? err : null),
  });
  const [bulkStart, setBulkStart] = useState("1");
  const [bulkCount, setBulkCount] = useState("3");
  const [bulkCustom, setBulkCustom] = useState("A, B, C");
  const [bulkPreview, setBulkPreview] = useState<BulkDivisionsPreviewResponse | null>(null);

  const [unavailClass, setUnavailClass] = useState<ClassSectionResponse | null>(null);
  const [unavailDays, setUnavailDays] = useState<Set<number>>(new Set());
  const [unavailSlots, setUnavailSlots] = useState<Set<string>>(new Set());
  const [unavailEtag, setUnavailEtag] = useState<string | null>(null);

  const standardsQuery = useQuery({
    queryKey: ["school", schoolId, "year", selectedYearId, "standards"],
    queryFn: ({ signal }) => classesApi.listStandards(selectedYearId!, undefined, signal),
    enabled: Boolean(schoolId && selectedYearId),
  });

  const classesQuery = useQuery({
    queryKey: ["school", schoolId, "year", selectedYearId, "class-sections"],
    queryFn: ({ signal }) => classesApi.listClassSections(selectedYearId!, {}, signal),
    enabled: Boolean(schoolId && selectedYearId),
  });

  const unavailQuery = useQuery({
    queryKey: ["school", schoolId, "year", selectedYearId, "class-unavail", unavailClass?.id],
    queryFn: ({ signal }) => classesApi.getUnavailability(selectedYearId!, unavailClass!.id, signal),
    enabled: Boolean(schoolId && selectedYearId && unavailClass?.id),
  });

  const capacityQuery = useQuery({
    queryKey: ["school", schoolId, "year", selectedYearId, "class-capacity", unavailClass?.id],
    queryFn: ({ signal }) => classesApi.getCapacity(selectedYearId!, unavailClass!.id, signal),
    enabled: Boolean(schoolId && selectedYearId && unavailClass?.id),
  });

  useEffect(() => {
    if (!unavailQuery.data) return;
    setUnavailEtag(unavailQuery.data.etag);
    setUnavailDays(new Set(unavailQuery.data.data.unavailableDays.map((d) => d.dayOfWeek)));
    setUnavailSlots(new Set(unavailQuery.data.data.unavailableSlots.map((s) => s.timeSlotId)));
  }, [unavailQuery.data]);

  function invalidateStructure() {
    void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "year", selectedYearId, "standards"] });
    void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "year", selectedYearId, "class-sections"] });
    void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "year", selectedYearId, "classes-count"] });
    void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "config-status", selectedYearId] });
    void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "year", selectedYearId, "coverage"] });
  }

  const standards = useMemo(() => standardsQuery.data?.items ?? [], [standardsQuery.data]);
  const allClasses = useMemo(() => classesQuery.data?.items ?? [], [classesQuery.data]);

  const filteredClasses = useMemo(() => {
    const q = search.trim().toLowerCase();
    return allClasses.filter((c) => {
      if (selectedStandardId !== "ALL" && c.standardId !== selectedStandardId) return false;
      if (statusFilter === "ACTIVE" && !c.active) return false;
      if (statusFilter === "INACTIVE" && c.active) return false;
      if (q && !`${c.displayName} ${c.standardName} ${c.divisionLabel} ${c.homeroomLabel ?? ""}`.toLowerCase().includes(q)) {
        return false;
      }
      return true;
    });
  }, [allClasses, selectedStandardId, statusFilter, search]);

  const saveStandardMut = useMutation({
    mutationFn: async () => {
      if (!selectedYearId) throw new Error("Select an academic year first.");
      const sortOrder = Number(stdOrder);
      if (editingStd) {
        return classesApi.updateStandard(
          selectedYearId,
          editingStd.item.id,
          { name: stdName.trim(), sortOrder },
          editingStd.etag
        );
      }
      return classesApi.createStandard(selectedYearId, {
        code: stdCode.trim(),
        name: stdName.trim(),
        sortOrder,
      });
    },
    onSuccess: () => {
      setActionError(null);
      setStdDialogOpen(false);
      setEditingStd(null);
      invalidateStructure();
      toast.notify({ title: editingStd ? "Standard updated" : "Standard created", tone: "success" });
    },
    onError: (err) => setActionError(err instanceof ApiClientError ? err : null),
  });

  const toggleStandardActiveMut = useMutation({
    mutationFn: async (s: StandardResponse) => {
      const fresh = await classesApi.getStandard(selectedYearId!, s.id);
      return classesApi.updateStandard(selectedYearId!, s.id, { active: !s.active }, fresh.etag);
    },
    onSuccess: (_, s) => {
      setActionError(null);
      invalidateStructure();
      toast.notify({ title: s.active ? `Deactivated ${s.name}` : `Activated ${s.name}`, tone: "success" });
    },
    onError: (err) => setActionError(err instanceof ApiClientError ? err : null),
  });

  const saveClassMut = useMutation({
    mutationFn: async () => {
      if (!selectedYearId) throw new Error("Select an academic year first.");
      const cap = clsCap.trim() ? Number(clsCap) : undefined;
      if (editingCls) {
        return classesApi.updateClassSection(
          selectedYearId,
          editingCls.item.id,
          {
            divisionLabel: clsDivLabel.trim(),
            ...(cap !== undefined ? { studentCapacity: cap } : { clearStudentCapacity: true }),
            ...(clsRoom.trim() ? { homeroomLabel: clsRoom.trim() } : { clearHomeroomLabel: true }),
          },
          editingCls.etag
        );
      }
      return classesApi.createClassSection(selectedYearId, {
        standardId: clsStdId,
        divisionLabel: clsDivLabel.trim(),
        studentCapacity: cap,
        homeroomLabel: clsRoom.trim() || undefined,
      });
    },
    onSuccess: () => {
      setActionError(null);
      setClsDialogOpen(false);
      setEditingCls(null);
      invalidateStructure();
      toast.notify({ title: editingCls ? "Class updated" : "Class created", tone: "success" });
    },
    onError: (err) => setActionError(err instanceof ApiClientError ? err : null),
  });

  const toggleClassActiveMut = useMutation({
    mutationFn: async (c: ClassSectionResponse) => {
      const fresh = await classesApi.getClassSection(selectedYearId!, c.id);
      return classesApi.updateClassSection(selectedYearId!, c.id, { active: !c.active }, fresh.etag);
    },
    onSuccess: (_, c) => {
      setActionError(null);
      invalidateStructure();
      toast.notify({ title: c.active ? `Deactivated ${c.displayName}` : `Activated ${c.displayName}`, tone: "success" });
    },
    onError: (err) => setActionError(err instanceof ApiClientError ? err : null),
  });

  function buildBulkPayload() {
    if (bulkMode === "pattern") {
      return {
        prefix: bulkPrefix.trim(),
        startNumber: Number(bulkStart),
        count: Number(bulkCount),
      };
    }
    return { labels: parseCustomDivisionLabels(bulkCustom) };
  }

  const bulkPreviewMut = useMutation({
    mutationFn: () => classesApi.previewBulkDivisions(selectedYearId!, bulkStdId, buildBulkPayload()),
    onSuccess: (res) => {
      setActionError(null);
      setBulkPreview(res);
    },
    onError: (err) => setActionError(err instanceof ApiClientError ? err : null),
  });

  const bulkCreateMut = useMutation({
    mutationFn: () => classesApi.bulkCreateDivisions(selectedYearId!, bulkStdId, buildBulkPayload()),
    onSuccess: (res) => {
      setActionError(null);
      setBulkOpen(false);
      setBulkPreview(null);
      invalidateStructure();
      toast.notify({ title: `Created ${res.createdCount} division(s) for ${res.standardName}`, tone: "success" });
    },
    onError: (err) => setActionError(err instanceof ApiClientError ? err : null),
  });

  const saveUnavailMut = useMutation({
    mutationFn: () => {
      if (!unavailClass) throw new Error("No class selected.");
      return classesApi.replaceUnavailability(
        selectedYearId!,
        unavailClass.id,
        {
          unavailableDays: Array.from(unavailDays).map((dayOfWeek) => ({ dayOfWeek })),
          unavailableSlots: Array.from(unavailSlots).map((timeSlotId) => ({ timeSlotId })),
        },
        unavailEtag
      );
    },
    onSuccess: (res) => {
      setActionError(null);
      setUnavailEtag(res.etag);
      void queryClient.invalidateQueries({
        queryKey: ["school", schoolId, "year", selectedYearId, "class-capacity", unavailClass?.id],
      });
      void queryClient.invalidateQueries({
        queryKey: ["school", schoolId, "year", selectedYearId, "class-unavail", unavailClass?.id],
      });
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "config-status", selectedYearId] });
      toast.notify({ title: "Class availability updated", tone: "success" });
    },
    onError: (err) => setActionError(err instanceof ApiClientError ? err : null),
  });

  function openNewStandard() {
    setActionError(null);
    setEditingStd(null);
    setStdCode("");
    setStdName("");
    setStdOrder(String(standards.length + 1));
    setStdDialogOpen(true);
  }

  async function openEditStandard(s: StandardResponse) {
    setActionError(null);
    try {
      const fresh = await classesApi.getStandard(selectedYearId!, s.id);
      setEditingStd({ item: fresh.data, etag: fresh.etag });
      setStdCode(fresh.data.code);
      setStdName(fresh.data.name);
      setStdOrder(String(fresh.data.sortOrder));
      setStdDialogOpen(true);
    } catch (err) {
      setActionError(err instanceof ApiClientError ? err : null);
    }
  }

  function openNewClass() {
    setActionError(null);
    setEditingCls(null);
    setClsStdId(selectedStandardId !== "ALL" ? selectedStandardId : standards[0]?.id ?? "");
    setClsDivLabel("");
    setClsCap("");
    setClsRoom("");
    setClsDialogOpen(true);
  }

  async function openEditClass(c: ClassSectionResponse) {
    setActionError(null);
    try {
      const fresh = await classesApi.getClassSection(selectedYearId!, c.id);
      setEditingCls({ item: fresh.data, etag: fresh.etag });
      setClsStdId(fresh.data.standardId);
      setClsDivLabel(fresh.data.divisionLabel);
      setClsCap(fresh.data.studentCapacity ? String(fresh.data.studentCapacity) : "");
      setClsRoom(fresh.data.homeroomLabel ?? "");
      setClsDialogOpen(true);
    } catch (err) {
      setActionError(err instanceof ApiClientError ? err : null);
    }
  }

  function openBulk() {
    setActionError(null);
    setBulkPreview(null);
    setBulkStdId(selectedStandardId !== "ALL" ? selectedStandardId : standards[0]?.id ?? "");
    setBulkOpen(true);
  }

  if (!selectedYearId && !yearsQuery.isLoading) {
    return (
      <EmptyState
        icon={<Layers className="h-5 w-5" />}
        title="Create an academic year first"
        description="Standards and class sections belong to an academic year."
        action={<Link to="/app/school-settings"><Button>Go to school settings</Button></Link>}
      />
    );
  }

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <h1 className="text-[22px] font-semibold tracking-[-0.025em] text-[var(--ism-text)]">
            Standards &amp; classes
          </h1>
          <p className="mt-1 text-[13.5px] text-[var(--ism-text-secondary)]">
            Create standards once, add divisions individually or in bulk, and set class availability.
          </p>
        </div>
        <div className="flex flex-wrap gap-2">
          <ExcelActionsBar
            scope="DIVISIONS"
            title="Import classes from Excel"
            description="Add or update multiple class divisions at once for the selected academic year."
            schoolId={schoolId}
            academicYearId={selectedYearId || undefined}
            requiresAcademicYear
          />
          <Button variant="outline" size="sm" onClick={openNewStandard}>
            <Plus className="h-4 w-4" /> Add standard
          </Button>
          <Button variant="outline" size="sm" disabled={standards.length === 0} onClick={openBulk}>
            <Layers className="h-4 w-4" /> Bulk divisions
          </Button>
          <Button size="sm" disabled={standards.length === 0} onClick={openNewClass}>
            <Plus className="h-4 w-4" /> Add class
          </Button>
        </div>
      </div>

      {actionError && (
        <ErrorPanel
          title={actionError.isStaleVersion ? "Version conflict (412)" : "Could not complete action"}
          message={actionError.message}
          correlationId={actionError.correlationId}
          onRetry={() => {
            setActionError(null);
            void standardsQuery.refetch();
            void classesQuery.refetch();
            if (unavailClass) void unavailQuery.refetch();
          }}
        />
      )}

      {/* Standards strip */}
      <Card className="p-5">
        <div className="flex items-center justify-between gap-3 mb-3">
          <h2 className="text-[15.5px] font-semibold text-[var(--ism-text)]">
            Standards ({standards.length})
          </h2>
          <Button
            variant="ghost"
            size="sm"
            onClick={() => {
              void standardsQuery.refetch();
              void classesQuery.refetch();
            }}
          >
            <RefreshCw className="h-3.5 w-3.5" /> Refresh
          </Button>
        </div>
        {standardsQuery.isLoading ? (
          <div className="grid gap-2.5 sm:grid-cols-3 lg:grid-cols-5">
            {[1, 2, 3].map((i) => <Skeleton key={i} className="h-16 w-full" />)}
          </div>
        ) : standards.length === 0 ? (
          <p className="text-[13.5px] text-[var(--ism-text-secondary)]">
            No standards yet. Click <strong>Add standard</strong> (e.g., code <code>V</code>, name <code>Standard V</code>).
          </p>
        ) : (
          <div className="grid gap-2.5 sm:grid-cols-2 lg:grid-cols-4 xl:grid-cols-5">
            {standards.map((s) => {
              const selected = selectedStandardId === s.id;
              return (
                <div
                  key={s.id}
                  className={cn(
                    "rounded-lg border p-3 transition-colors",
                    selected
                      ? "border-[var(--ism-primary)] bg-[var(--ism-primary-soft)]/50"
                      : "border-[var(--ism-border)] bg-[var(--ism-surface)]"
                  )}
                >
                  <button
                    type="button"
                    onClick={() => setSelectedStandardId(selected ? "ALL" : s.id)}
                    className="w-full text-left cursor-pointer"
                  >
                    <div className="flex items-center justify-between gap-2">
                      <span className="text-[14px] font-semibold text-[var(--ism-text)]">{s.name}</span>
                      <Badge tone={s.active ? "success" : "neutral"}>{s.active ? s.code : "Inactive"}</Badge>
                    </div>
                    <p className="mt-1 text-[12px] text-[var(--ism-text-secondary)] tabular-nums">
                      {s.activeClassCount} active / {s.totalClassCount} total division(s)
                    </p>
                  </button>
                  <div className="mt-2.5 flex items-center gap-1.5 border-t border-[var(--ism-border)] pt-2">
                    <button
                      type="button"
                      onClick={() => void openEditStandard(s)}
                      className="text-[12px] font-medium text-[var(--ism-primary-text)] hover:underline cursor-pointer"
                    >
                      Edit
                    </button>
                    <span className="text-[var(--ism-text-muted)]">·</span>
                    <button
                      type="button"
                      onClick={() => toggleStandardActiveMut.mutate(s)}
                      className="text-[12px] font-medium text-[var(--ism-text-secondary)] hover:text-[var(--ism-text)] cursor-pointer"
                    >
                      {s.active ? "Deactivate" : "Activate"}
                    </button>
                    <span className="text-[var(--ism-text-muted)]">·</span>
                    <button
                      type="button"
                      onClick={() => void openDeleteStandard(s)}
                      className="text-[12px] font-medium text-[var(--ism-danger)] hover:underline cursor-pointer"
                    >
                      Delete
                    </button>
                  </div>
                </div>
              );
            })}
          </div>
        )}
      </Card>

      {/* Class Sections Table */}
      <Card className="p-5">
        <div className="flex flex-wrap items-center justify-between gap-3 mb-4">
          <h2 className="text-[15.5px] font-semibold text-[var(--ism-text)]">
            Class sections ({filteredClasses.length})
          </h2>
          <div className="flex flex-wrap items-center gap-2">
            <div className="relative">
              <Search className="pointer-events-none absolute left-2.5 top-1/2 h-3.5 w-3.5 -translate-y-1/2 text-[var(--ism-text-muted)]" />
              <Input
                value={search}
                onChange={(e) => setSearch(e.target.value)}
                placeholder="Search class…"
                className="h-9 w-48 pl-8 text-[13px]"
                aria-label="Search class sections"
              />
            </div>
            <select
              aria-label="Filter by standard"
              value={selectedStandardId}
              onChange={(e) => setSelectedStandardId(e.target.value)}
              className="h-9 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5 text-[13px] text-[var(--ism-text)]"
            >
              <option value="ALL">All standards</option>
              {standards.map((s) => (
                <option key={s.id} value={s.id}>{s.name}</option>
              ))}
            </select>
            <select
              aria-label="Filter by status"
              value={statusFilter}
              onChange={(e) => setStatusFilter(e.target.value as "ALL" | "ACTIVE" | "INACTIVE")}
              className="h-9 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5 text-[13px] text-[var(--ism-text)]"
            >
              <option value="ALL">All statuses</option>
              <option value="ACTIVE">Active</option>
              <option value="INACTIVE">Inactive</option>
            </select>
          </div>
        </div>

        {selectedClassIds.size > 0 && (
          <div className="mb-3 flex flex-wrap items-center justify-between gap-2 rounded-lg border border-[var(--ism-primary)]/30 bg-[var(--ism-primary-soft)]/50 px-3.5 py-2 text-[12.5px]">
            <span className="font-semibold text-[var(--ism-text)]">{selectedClassIds.size} selected</span>
            <div className="flex flex-wrap gap-1.5">
              <Button size="sm" variant="outline" onClick={() => bulkClassesMut.mutate("ACTIVATE")}>Activate</Button>
              <Button size="sm" variant="outline" onClick={() => bulkClassesMut.mutate("DEACTIVATE")}>Deactivate</Button>
              <Button size="sm" variant="danger" onClick={() => { if (window.confirm(`Permanently delete ${selectedClassIds.size} selected class(es) and their dependent assignments?`)) bulkClassesMut.mutate("DELETE"); }}>
                <Trash2 className="h-3.5 w-3.5" /> Delete
              </Button>
              <Button size="sm" variant="ghost" onClick={() => setSelectedClassIds(new Set())}>Clear</Button>
            </div>
          </div>
        )}

        {classesQuery.isLoading ? (
          <div className="space-y-2">{[1, 2, 3, 4].map((i) => <Skeleton key={i} className="h-11 w-full" />)}</div>
        ) : filteredClasses.length === 0 ? (
          <p className="py-8 text-center text-[13.5px] text-[var(--ism-text-secondary)]">
            No class sections match the current filter.
          </p>
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full min-w-[680px] text-left text-[13.5px]">
              <thead>
                <tr className="border-b border-[var(--ism-border)] text-[12px] font-medium text-[var(--ism-text-muted)]">
                  <th className="w-10 py-2.5 pr-2">
                    <input
                      type="checkbox"
                      aria-label="Select all visible classes"
                      checked={filteredClasses.length > 0 && filteredClasses.every((x) => selectedClassIds.has(x.id))}
                      onChange={() => {
                        const all = filteredClasses.every((x) => selectedClassIds.has(x.id));
                        setSelectedClassIds(all ? new Set() : new Set(filteredClasses.map((x) => x.id)));
                      }}
                      className="h-4 w-4 accent-[var(--ism-primary)]"
                    />
                  </th>
                  <th className="py-2.5 pr-4">Class</th>
                  <th className="py-2.5 pr-4">Standard</th>
                  <th className="py-2.5 pr-4">Homeroom</th>
                  <th className="py-2.5 pr-4">Students</th>
                  <th className="py-2.5 pr-4">Status</th>
                  <th className="py-2.5 text-right">Actions</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-[var(--ism-border)]">
                {filteredClasses.map((c) => (
                  <tr key={c.id} className="hover:bg-[var(--ism-surface-muted)]/35">
                    <td className="w-10 py-3 pr-2">
                      <input
                        type="checkbox"
                        aria-label={`Select ${c.displayName}`}
                        checked={selectedClassIds.has(c.id)}
                        onChange={() => setSelectedClassIds((prev) => { const n = new Set(prev); if (n.has(c.id)) n.delete(c.id); else n.add(c.id); return n; })}
                        className="h-4 w-4 accent-[var(--ism-primary)]"
                      />
                    </td>
                    <td className="py-3 pr-4 font-semibold text-[var(--ism-text)]">{c.displayName}</td>
                    <td className="py-3 pr-4 text-[var(--ism-text-secondary)]">{c.standardName}</td>
                    <td className="py-3 pr-4 text-[var(--ism-text-secondary)]">{c.homeroomLabel ?? "—"}</td>
                    <td className="py-3 pr-4 tabular-nums text-[var(--ism-text-secondary)]">
                      {c.studentCapacity ?? "—"}
                    </td>
                    <td className="py-3 pr-4">
                      <Badge tone={c.active ? "success" : "neutral"}>{c.active ? "Active" : "Inactive"}</Badge>
                    </td>
                    <td className="py-3 text-right">
                      <div className="inline-flex items-center gap-1.5">
                        <Button variant="ghost" size="sm" onClick={() => setUnavailClass(c)}>
                          <CalendarOff className="h-3.5 w-3.5" /> Availability
                        </Button>
                        <Button variant="ghost" size="sm" onClick={() => void openEditClass(c)}>
                          <Edit3 className="h-3.5 w-3.5" /> Edit
                        </Button>
                        <Button
                          variant="ghost"
                          size="sm"
                          onClick={() => toggleClassActiveMut.mutate(c)}
                        >
                          {c.active ? "Deactivate" : "Activate"}
                        </Button>
                        <Button
                          variant="ghost"
                          size="sm"
                          aria-label={`Delete ${c.displayName}`}
                          className="text-[var(--ism-danger)]"
                          onClick={() => void openDeleteClass(c)}
                        >
                          <Trash2 className="h-3.5 w-3.5" />
                        </Button>
                      </div>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </Card>

      {/* Standard Dialog */}
      <Dialog
        open={stdDialogOpen}
        onClose={() => setStdDialogOpen(false)}
        title={editingStd ? "Edit standard" : "Add standard"}
        description="Standards group divisions that normally share the same curriculum."
      >
        <form
          className="space-y-4"
          onSubmit={(e) => {
            e.preventDefault();
            saveStandardMut.mutate();
          }}
        >
          <Field label="Standard code" htmlFor="std-code" required hint="Short code used in class labels (e.g. V, IX, 10).">
            <Input
              id="std-code"
              value={stdCode}
              onChange={(e) => setStdCode(e.target.value)}
              disabled={Boolean(editingStd)}
              required
              maxLength={20}
              placeholder="V"
            />
          </Field>
          <Field label="Display name" htmlFor="std-name" required>
            <Input
              id="std-name"
              value={stdName}
              onChange={(e) => setStdName(e.target.value)}
              required
              maxLength={60}
              placeholder="Standard V"
            />
          </Field>
          <Field label="Sort order" htmlFor="std-order" required>
            <Input
              id="std-order"
              type="number"
              min={1}
              max={10000}
              value={stdOrder}
              onChange={(e) => setStdOrder(e.target.value)}
              required
            />
          </Field>
          <div className="flex justify-end gap-2 pt-2">
            <Button type="button" variant="outline" onClick={() => setStdDialogOpen(false)}>Cancel</Button>
            <Button type="submit" disabled={saveStandardMut.isPending}>
              {saveStandardMut.isPending ? "Saving…" : editingStd ? "Save changes" : "Create standard"}
            </Button>
          </div>
        </form>
      </Dialog>

      {/* Single Class Dialog */}
      <Dialog
        open={clsDialogOpen}
        onClose={() => setClsDialogOpen(false)}
        title={editingCls ? `Edit ${editingCls.item.displayName}` : "Add class section"}
      >
        <form
          className="space-y-4"
          onSubmit={(e) => {
            e.preventDefault();
            saveClassMut.mutate();
          }}
        >
          {!editingCls && (
            <Field label="Standard" htmlFor="cls-std" required>
              <select
                id="cls-std"
                value={clsStdId}
                onChange={(e) => setClsStdId(e.target.value)}
                required
                className="h-10 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 text-[14px]"
              >
                {standards.map((s) => (
                  <option key={s.id} value={s.id}>{s.name} ({s.code})</option>
                ))}
              </select>
            </Field>
          )}
          <Field label="Division label" htmlFor="cls-div" required hint="Combined with standard code (e.g. G1 → V G1).">
            <Input
              id="cls-div"
              value={clsDivLabel}
              onChange={(e) => setClsDivLabel(e.target.value)}
              required
              maxLength={20}
              placeholder="G1"
            />
          </Field>
          <div className="grid grid-cols-2 gap-3">
            <Field label="Student capacity" htmlFor="cls-cap">
              <Input
                id="cls-cap"
                type="number"
                min={1}
                max={1000}
                value={clsCap}
                onChange={(e) => setClsCap(e.target.value)}
                placeholder="40"
              />
            </Field>
            <Field label="Homeroom" htmlFor="cls-room">
              <Input
                id="cls-room"
                value={clsRoom}
                onChange={(e) => setClsRoom(e.target.value)}
                maxLength={40}
                placeholder="Room 101"
              />
            </Field>
          </div>
          <div className="flex justify-end gap-2 pt-2">
            <Button type="button" variant="outline" onClick={() => setClsDialogOpen(false)}>Cancel</Button>
            <Button type="submit" disabled={saveClassMut.isPending}>
              {saveClassMut.isPending ? "Saving…" : editingCls ? "Save changes" : "Create class"}
            </Button>
          </div>
        </form>
      </Dialog>

      {/* Bulk Divisions Dialog */}
      <Dialog
        open={bulkOpen}
        onClose={() => setBulkOpen(false)}
        title="Bulk create divisions"
        description="Preview labels and conflict checks before creating divisions atomically."
        maxWidthClass="max-w-lg"
      >
        <div className="space-y-4">
          <Field label="Standard" htmlFor="bulk-std" required>
            <select
              id="bulk-std"
              value={bulkStdId}
              onChange={(e) => {
                setBulkStdId(e.target.value);
                setBulkPreview(null);
              }}
              className="h-10 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 text-[14px]"
            >
              {standards.map((s) => (
                <option key={s.id} value={s.id}>{s.name} ({s.code})</option>
              ))}
            </select>
          </Field>

          <div className="flex gap-2">
            <Button
              type="button"
              size="sm"
              variant={bulkMode === "pattern" ? "primary" : "outline"}
              onClick={() => {
                setBulkMode("pattern");
                setBulkPreview(null);
              }}
            >
              Numbered pattern
            </Button>
            <Button
              type="button"
              size="sm"
              variant={bulkMode === "custom" ? "primary" : "outline"}
              onClick={() => {
                setBulkMode("custom");
                setBulkPreview(null);
              }}
            >
              Custom labels
            </Button>
          </div>

          {bulkMode === "pattern" ? (
            <div className="grid grid-cols-3 gap-3">
              <Field label="Prefix" htmlFor="bulk-prefix">
                <Input id="bulk-prefix" value={bulkPrefix} onChange={(e) => { setBulkPrefix(e.target.value); setBulkPreview(null); }} />
              </Field>
              <Field label="Start #" htmlFor="bulk-start">
                <Input id="bulk-start" type="number" min={1} value={bulkStart} onChange={(e) => { setBulkStart(e.target.value); setBulkPreview(null); }} />
              </Field>
              <Field label="Count" htmlFor="bulk-count">
                <Input id="bulk-count" type="number" min={1} max={30} value={bulkCount} onChange={(e) => { setBulkCount(e.target.value); setBulkPreview(null); }} />
              </Field>
            </div>
          ) : (
            <Field label="Division labels" htmlFor="bulk-custom" hint="Separate with commas or new lines (e.g. G1, G2, B1).">
              <Input
                id="bulk-custom"
                value={bulkCustom}
                onChange={(e) => {
                  setBulkCustom(e.target.value);
                  setBulkPreview(null);
                }}
                placeholder="G1, G2, B1"
              />
            </Field>
          )}

          {bulkPreview && (
            <div className="rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/40 p-3.5 space-y-2">
              <div className="flex items-center justify-between text-[13px]">
                <span className="font-medium text-[var(--ism-text)]">
                  Preview ({bulkPreview.requestedCount} label(s))
                </span>
                {bulkPreview.hasConflicts ? (
                  <Badge tone="danger">
                    <AlertTriangle className="h-3 w-3" /> Duplicates detected
                  </Badge>
                ) : (
                  <Badge tone="success">
                    <CheckCircle2 className="h-3 w-3" /> Ready to create
                  </Badge>
                )}
              </div>
              <div className="flex flex-wrap gap-1.5">
                {bulkPreview.items.map((item) => (
                  <Badge key={item.divisionLabel} tone={item.alreadyExists ? "danger" : "brand"}>
                    {item.displayName}{item.alreadyExists ? " (exists)" : ""}
                  </Badge>
                ))}
              </div>
            </div>
          )}

          <div className="flex justify-end gap-2 pt-2">
            <Button type="button" variant="outline" onClick={() => setBulkOpen(false)}>Cancel</Button>
            <Button
              type="button"
              variant="secondary"
              disabled={!bulkStdId || bulkPreviewMut.isPending}
              onClick={() => bulkPreviewMut.mutate()}
            >
              {bulkPreviewMut.isPending ? "Checking…" : "Preview"}
            </Button>
            <Button
              type="button"
              disabled={!bulkPreview || bulkPreview.hasConflicts || bulkCreateMut.isPending}
              onClick={() => bulkCreateMut.mutate()}
            >
              {bulkCreateMut.isPending ? "Creating…" : "Create divisions"}
            </Button>
          </div>
        </div>
      </Dialog>

      {/* Class Unavailability & Capacity Dialog */}
      <Dialog
        open={Boolean(unavailClass)}
        onClose={() => setUnavailClass(null)}
        title={unavailClass ? `${unavailClass.displayName} — Availability & capacity` : "Availability"}
        description="Mark whole days or specific periods unavailable. Adjacent double capacity excludes breaks and unavailable periods."
        maxWidthClass="max-w-3xl"
      >
        <div className="max-h-[70vh] space-y-4 overflow-y-auto pr-1">
          {capacityQuery.data && (
            <div className="grid grid-cols-2 gap-2.5 sm:grid-cols-4">
              <div className="rounded-lg border border-[var(--ism-border)] p-3">
                <p className="text-[11.5px] text-[var(--ism-text-muted)]">Teaching slots</p>
                <p className="text-[20px] font-semibold tabular-nums text-[var(--ism-text)]">
                  {formatNumber(capacityQuery.data.totalTeachingPeriods)}
                </p>
              </div>
              <div className="rounded-lg border border-[var(--ism-border)] p-3">
                <p className="text-[11.5px] text-[var(--ism-text-muted)]">Effective available</p>
                <p className="text-[20px] font-semibold tabular-nums text-[var(--ism-primary-text)]">
                  {formatNumber(capacityQuery.data.effectiveAvailablePeriods)}
                </p>
              </div>
              <div className="rounded-lg border border-[var(--ism-border)] p-3">
                <p className="text-[11.5px] text-[var(--ism-text-muted)]">Disjoint double cap.</p>
                <p className="text-[20px] font-semibold tabular-nums text-[var(--ism-text)]">
                  {formatNumber(capacityQuery.data.totalMaxDisjointDoubleBlocks)}
                </p>
              </div>
              <div className="rounded-lg border border-[var(--ism-border)] p-3">
                <p className="text-[11.5px] text-[var(--ism-text-muted)]">Adj. pair capacity</p>
                <p className="text-[20px] font-semibold tabular-nums text-[var(--ism-text)]">
                  {formatNumber(capacityQuery.data.totalAdjacentTeachingPairs)}
                </p>
              </div>
            </div>
          )}

          {unavailQuery.isLoading ? (
            <Skeleton className="h-44 w-full" />
          ) : unavailQuery.data ? (
            <div className="space-y-2.5">
              {unavailQuery.data.data.grid
                .filter((d) => d.workingDay)
                .map((day) => {
                  const wholeBlocked = unavailDays.has(day.dayOfWeek);
                  return (
                    <div key={day.dayOfWeek} className="rounded-lg border border-[var(--ism-border)] p-3">
                      <div className="flex flex-wrap items-center justify-between gap-2 mb-2">
                        <span className="text-[13.5px] font-semibold text-[var(--ism-text)]">
                          {DAY_SHORT[day.dayOfWeek] ?? `Day ${day.dayOfWeek}`}
                        </span>
                        <label className="inline-flex items-center gap-1.5 text-[12.5px] text-[var(--ism-text-secondary)] cursor-pointer">
                          <input
                            type="checkbox"
                            checked={wholeBlocked}
                            onChange={(e) => {
                              const next = new Set(unavailDays);
                              if (e.target.checked) next.add(day.dayOfWeek);
                              else next.delete(day.dayOfWeek);
                              setUnavailDays(next);
                            }}
                          />
                          Whole day unavailable
                        </label>
                      </div>
                      <div className="flex flex-wrap gap-1.5">
                        {day.slots.map((slot) => {
                          if (slot.slotType !== "TEACHING") {
                            return (
                              <span
                                key={slot.timeSlotId}
                                className="rounded border border-dashed border-[var(--ism-border)] px-2 py-1 text-[11px] text-[var(--ism-text-muted)]"
                              >
                                {slot.label}
                              </span>
                            );
                          }
                          const blocked = wholeBlocked || unavailSlots.has(slot.timeSlotId);
                          return (
                            <button
                              key={slot.timeSlotId}
                              type="button"
                              disabled={wholeBlocked}
                              onClick={() => {
                                const next = new Set(unavailSlots);
                                if (next.has(slot.timeSlotId)) next.delete(slot.timeSlotId);
                                else next.add(slot.timeSlotId);
                                setUnavailSlots(next);
                              }}
                              className={cn(
                                "rounded-md border px-2.5 py-1 text-[12px] font-medium transition-colors cursor-pointer disabled:cursor-not-allowed disabled:opacity-60",
                                blocked
                                  ? "border-[var(--ism-danger-border)] bg-[var(--ism-danger-bg)] text-[var(--ism-danger)]"
                                  : "border-[var(--ism-border)] bg-[var(--ism-surface)] text-[var(--ism-text)] hover:bg-[var(--ism-surface-muted)]"
                              )}
                              title={`${slot.startTime}–${slot.endTime} · Group ${slot.breakGroupNo}`}
                            >
                              {slot.label}
                            </button>
                          );
                        })}
                      </div>
                    </div>
                  );
                })}
            </div>
          ) : null}

          <div className="flex justify-end gap-2 pt-2">
            <Button type="button" variant="outline" onClick={() => setUnavailClass(null)}>Close</Button>
            <Button type="button" disabled={saveUnavailMut.isPending} onClick={() => saveUnavailMut.mutate()}>
              {saveUnavailMut.isPending ? "Saving…" : "Save availability"}
            </Button>
          </div>
        </div>
      </Dialog>

      <RecordDeleteDialog
        open={deleteKind !== null}
        preview={deletePreview}
        loading={deleteLoading}
        submitting={deleteEntityMut.isPending}
        error={deleteError}
        onClose={() => { setDeleteKind(null); setDeleteTargetId(null); setDeletePreview(null); setDeleteError(null); }}
        onConfirmDelete={(cascade) => deleteKind && deleteTargetId && deleteEntityMut.mutate({ kind: deleteKind, id: deleteTargetId, cascade })}
      />
    </div>
  );
}
