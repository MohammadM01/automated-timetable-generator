import { useEffect, useMemo, useState } from "react";
import { useOutletContext } from "react-router-dom";
import { useMutation, useQuery } from "@tanstack/react-query";
import {
  AlertTriangle,
  Building2,
  CheckCircle2,
  Download,
  Layers,
  Plus,
  Search,
  Trash2,
} from "lucide-react";
import { Badge, Card } from "../../components/ui/Card";
import { Button } from "../../components/ui/Button";
import { Dialog } from "../../components/ui/Dialog";
import { EmptyState, ErrorPanel, useToast } from "../../components/ui/Feedback";
import { ApiClientError } from "../../lib/api/client";
import { cn, formatNumber } from "../../lib/utilities/cn";
import type { AppShellContext } from "../../app/layouts/AppShell";
import { useAuth } from "../auth/AuthProvider";
import { ExcelActionsBar } from "../import/ExcelActionsBar";
import { schoolApi } from "../school/schoolApi";
import { calendarApi } from "../calendar/calendarApi";
import { classesApi } from "../classes/classesApi";
import { subjectsApi } from "../subjects/subjectsApi";
import { timetableApi } from "../my-timetables/timetableApi";
import {
  ROOM_CATEGORY_LABELS,
  roomsApi,
  type RoomCategory,
  type RoomImportResult,
  type RoomRecord,
} from "./roomsApi";
import { dataManagementApi, type DeletionPreviewResponse } from "../data-management/dataManagementApi";
import { RecordDeleteDialog } from "../data-management/RecordDeleteDialog";

const ALL_CATEGORIES = Object.keys(ROOM_CATEGORY_LABELS) as RoomCategory[];

export default function RoomsPage() {
  const { user } = useAuth();
  const schoolId = user?.membership.schoolId ?? "";
  const { selectedYearId, setSelectedYearId, setYears } = useOutletContext<AppShellContext>();
  const toast = useToast();

  const yearsQuery = useQuery({
    queryKey: ["school", schoolId, "academic-years"],
    queryFn: ({ signal }) => schoolApi.listYears(signal),
    enabled: Boolean(schoolId),
  });
  useEffect(() => {
    if (!yearsQuery.data) return;
    setYears(yearsQuery.data);
    if (!selectedYearId && yearsQuery.data.length > 0) {
      setSelectedYearId((yearsQuery.data.find((y) => y.status === "ACTIVE") ?? yearsQuery.data[0]).id);
    }
  }, [yearsQuery.data, selectedYearId, setSelectedYearId, setYears]);

  const [tab, setTab] = useState<"directory" | "classes" | "subjects" | "schedules" | "readiness">("directory");
  const [search, setSearch] = useState("");
  const [categoryFilter, setCategoryFilter] = useState<RoomCategory | "ALL">("ALL");
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const [createOpen, setCreateOpen] = useState(false);
  const [bulkOpen, setBulkOpen] = useState(false);
  const [bulkText, setBulkText] = useState("R101, Room 101, REGULAR_CLASSROOM, Main, 1, 40\nR102, Room 102, REGULAR_CLASSROOM, Main, 1, 40\nCLAB1, Computer Lab 1, COMPUTER_LAB, Lab, G, 40");
  const [selectedVersionId, setSelectedVersionId] = useState("");
  const [filterRoomId, setFilterRoomId] = useState("");
  const [selectedRoomIds, setSelectedRoomIds] = useState<Set<string>>(new Set());
  const [deleteRoomTarget, setDeleteRoomTarget] = useState<RoomRecord | null>(null);
  const [deleteRoomPreview, setDeleteRoomPreview] = useState<DeletionPreviewResponse | null>(null);
  const [deleteRoomLoading, setDeleteRoomLoading] = useState(false);
  const [deleteRoomError, setDeleteRoomError] = useState<string | null>(null);
  const [editingRoom, setEditingRoom] = useState<RoomRecord | null>(null);
  const [editCode, setEditCode] = useState("");
  const [editName, setEditName] = useState("");
  const [editCat, setEditCat] = useState<RoomCategory>("REGULAR_CLASSROOM");
  const [editBuilding, setEditBuilding] = useState("Main");
  const [editFloor, setEditFloor] = useState("Ground");
  const [editCap, setEditCap] = useState(40);
  const [editEquip, setEditEquip] = useState("");
  const [availRoom, setAvailRoom] = useState<RoomRecord | null>(null);
  const [blockedSlotIds, setBlockedSlotIds] = useState<Set<string>>(new Set());
  const [importOpen, setImportOpen] = useState(false);
  const [importFile, setImportFile] = useState<File | null>(null);
  const [enableAfterImport, setEnableAfterImport] = useState(false);
  const [importResult, setImportResult] = useState<RoomImportResult | null>(null);

  // Create room form
  const [roomCode, setRoomCode] = useState("");
  const [displayName, setDisplayName] = useState("");
  const [category, setCategory] = useState<RoomCategory>("REGULAR_CLASSROOM");
  const [building, setBuilding] = useState("Main");
  const [floorLabel, setFloorLabel] = useState("Ground");
  const [capacity, setCapacity] = useState(40);
  const [equipmentInput, setEquipmentInput] = useState("board, projector");

  // Subject requirement form
  const [reqSubjectId, setReqSubjectId] = useState("");
  const [reqCategory, setReqCategory] = useState<RoomCategory | "">("COMPUTER_LAB");
  const [reqEquipment, setReqEquipment] = useState("");
  const [reqRoomFree, setReqRoomFree] = useState(false);

  const settingsQuery = useQuery({
    queryKey: ["school", schoolId, "rooms-settings"],
    queryFn: ({ signal }) => roomsApi.getSettings(signal),
    enabled: Boolean(schoolId),
  });
  const roomsQuery = useQuery({
    queryKey: ["school", schoolId, "rooms"],
    queryFn: ({ signal }) => roomsApi.listRooms({}, signal),
    enabled: Boolean(schoolId),
  });
  const classesQuery = useQuery({
    queryKey: ["school", schoolId, "year", selectedYearId, "class-sections"],
    queryFn: ({ signal }) => classesApi.listClassSections(selectedYearId!, {}, signal),
    enabled: Boolean(schoolId && selectedYearId && tab === "classes"),
  });
  const classPoliciesQuery = useQuery({
    queryKey: ["school", schoolId, "room-class-policies", selectedYearId],
    queryFn: ({ signal }) => roomsApi.listClassPolicies(selectedYearId!, signal),
    enabled: Boolean(schoolId && selectedYearId && tab === "classes"),
  });
  const subjectsQuery = useQuery({
    queryKey: ["school", schoolId, "subjects-all"],
    queryFn: ({ signal }) => subjectsApi.listSubjects({ size: 200 }, signal),
    enabled: Boolean(schoolId && tab === "subjects"),
  });
  const subjectReqsQuery = useQuery({
    queryKey: ["school", schoolId, "room-subject-reqs", selectedYearId],
    queryFn: ({ signal }) => roomsApi.listSubjectRequirements(selectedYearId!, signal),
    enabled: Boolean(schoolId && selectedYearId && tab === "subjects"),
  });
  const readinessQuery = useQuery({
    queryKey: ["school", schoolId, "rooms-readiness", selectedYearId],
    queryFn: ({ signal }) => roomsApi.getReadiness(selectedYearId!, signal),
    enabled: Boolean(schoolId && selectedYearId),
  });
  const versionsQuery = useQuery({
    queryKey: ["school", schoolId, "timetables-for-rooms", selectedYearId],
    queryFn: ({ signal }) => timetableApi.listVersions({ academicYearId: selectedYearId! }, signal),
    enabled: Boolean(schoolId && selectedYearId && tab === "schedules"),
  });
  const activeVersionId = selectedVersionId || versionsQuery.data?.items[0]?.id || "";
  const roomScheduleQuery = useQuery({
    queryKey: ["school", schoolId, "room-timetable", activeVersionId, filterRoomId],
    queryFn: ({ signal }) => roomsApi.getRoomTimetable(activeVersionId, filterRoomId || undefined, signal),
    enabled: Boolean(schoolId && tab === "schedules" && activeVersionId),
  });
  const calendarQuery = useQuery({
    queryKey: ["school", schoolId, "calendar", selectedYearId],
    queryFn: ({ signal }) => calendarApi.getCalendar(selectedYearId!, signal),
    enabled: Boolean(schoolId && selectedYearId && availRoom),
  });

  const filteredRooms = useMemo(() => {
    return (roomsQuery.data ?? []).filter((r) => {
      if (categoryFilter !== "ALL" && r.category !== categoryFilter) return false;
      if (search.trim()) {
        const q = search.trim().toLowerCase();
        return r.roomCode.toLowerCase().includes(q)
          || r.displayName.toLowerCase().includes(q)
          || r.building.toLowerCase().includes(q);
      }
      return true;
    });
  }, [roomsQuery.data, categoryFilter, search]);

  const toggleEnabledMut = useMutation({
    mutationFn: (enabled: boolean) => {
      const s = settingsQuery.data!;
      return roomsApi.updateSettings({
        roomSchedulingEnabled: enabled,
        homeRoomBonusWeight: s.homeRoomBonusWeight,
        minimizeRoomChangesWeight: s.minimizeRoomChangesWeight,
        minimizeBuildingChangesWeight: s.minimizeBuildingChangesWeight,
        preferredSubjectRoomWeight: s.preferredSubjectRoomWeight,
        avoidUnnecessaryLabWeight: s.avoidUnnecessaryLabWeight,
        expectedVersion: s.versionLock > 0 ? s.versionLock : undefined,
      });
    },
    onSuccess: (updated) => {
      void settingsQuery.refetch();
      void readinessQuery.refetch();
      toast.notify({
        tone: "success",
        title: updated.roomSchedulingEnabled ? "Room scheduling enabled" : "Room scheduling disabled",
      });
    },
    onError: (err) => setErrorMsg(err instanceof ApiClientError ? err.message : "Could not update room settings."),
  });

  const createRoomMut = useMutation({
    mutationFn: () => roomsApi.createRoom({
      roomCode: roomCode.trim(),
      displayName: displayName.trim(),
      category,
      building: building.trim() || "Main",
      floorLabel: floorLabel.trim() || "Ground",
      capacity: Number(capacity),
      equipmentTags: equipmentInput.split(",").map((t) => t.trim()).filter(Boolean),
    }),
    onSuccess: () => {
      setCreateOpen(false);
      setRoomCode("");
      setDisplayName("");
      setErrorMsg(null);
      void roomsQuery.refetch();
      void readinessQuery.refetch();
      toast.notify({ tone: "success", title: "Room created" });
    },
    onError: (err) => setErrorMsg(err instanceof ApiClientError ? err.message : "Could not create room."),
  });

  const importRoomsMut = useMutation({
    mutationFn: () => roomsApi.importRoomWorkbook(selectedYearId!, importFile!, enableAfterImport),
    onSuccess: (res) => {
      setImportResult(res);
      if (res.committed) {
        void roomsQuery.refetch();
        void settingsQuery.refetch();
        void readinessQuery.refetch();
        void classPoliciesQuery.refetch();
        void subjectReqsQuery.refetch();
        toast.notify({
          tone: "success",
          title: `Imported ${res.roomsCreated} rooms`,
          description: `${res.classPoliciesUpdated} class policies · ${res.subjectRequirementsCreated} subject rules`,
        });
      } else {
        toast.notify({ tone: "danger", title: "Import rejected", description: `${res.issues.length} validation issue(s) found` });
      }
    },
    onError: (err) => setErrorMsg(err instanceof ApiClientError ? err.message : "Room workbook import failed."),
  });

  const bulkCreateMut = useMutation({
    mutationFn: () => {
      const items = bulkText
        .split("\n")
        .map((line) => line.trim())
        .filter(Boolean)
        .map((line) => {
          const [code, name, cat, bldg, floor, cap] = line.split(",").map((x) => x.trim());
          return {
            roomCode: code,
            displayName: name || code,
            category: (ALL_CATEGORIES.includes(cat as RoomCategory) ? cat : "REGULAR_CLASSROOM") as RoomCategory,
            building: bldg || "Main",
            floorLabel: floor || "Ground",
            capacity: Number(cap) > 0 ? Number(cap) : 40,
            equipmentTags: [],
          };
        });
      return roomsApi.bulkCreateRooms(items);
    },
    onSuccess: (created) => {
      setBulkOpen(false);
      void roomsQuery.refetch();
      void readinessQuery.refetch();
      toast.notify({ tone: "success", title: `Created ${created.length} room(s)` });
    },
    onError: (err) => setErrorMsg(err instanceof ApiClientError ? err.message : "Bulk creation failed."),
  });

  const openEditRoom = (r: RoomRecord) => {
    setEditingRoom(r);
    setEditCode(r.roomCode);
    setEditName(r.displayName);
    setEditCat(r.category);
    setEditBuilding(r.building);
    setEditFloor(r.floorLabel);
    setEditCap(r.capacity);
    setEditEquip(r.equipmentTags.join(", "));
  };

  const saveEditRoomMut = useMutation({
    mutationFn: () => roomsApi.updateRoom(editingRoom!.id, {
      expectedVersion: editingRoom!.versionLock,
      roomCode: editCode.trim(),
      displayName: editName.trim(),
      category: editCat,
      customCategoryLabel: editingRoom!.customCategoryLabel,
      building: editBuilding.trim() || "Main",
      floorLabel: editFloor.trim() || "Ground",
      capacity: Number(editCap),
      equipmentTags: editEquip.split(",").map((x) => x.trim()).filter(Boolean),
      active: editingRoom!.active,
      notes: editingRoom!.notes,
    }),
    onSuccess: () => {
      setEditingRoom(null);
      setErrorMsg(null);
      void roomsQuery.refetch();
      void readinessQuery.refetch();
      toast.notify({ tone: "success", title: "Room updated" });
    },
    onError: (err) => setErrorMsg(err instanceof ApiClientError ? err.message : "Could not update room."),
  });

  const openAvailability = async (r: RoomRecord) => {
    setAvailRoom(r);
    if (!selectedYearId) return;
    try {
      const ovs = await roomsApi.listAvailability(r.id, selectedYearId);
      setBlockedSlotIds(new Set(ovs.filter((o) => o.availabilityType === "UNAVAILABLE").map((o) => o.timeSlotId)));
    } catch {
      setBlockedSlotIds(new Set());
    }
  };

  const saveAvailMut = useMutation({
    mutationFn: () => {
      const entries = Array.from(blockedSlotIds).map((slotId) => ({
        roomId: availRoom!.id,
        timeSlotId: slotId,
        availabilityType: "UNAVAILABLE" as const,
      }));
      return roomsApi.saveAvailability(availRoom!.id, selectedYearId!, entries);
    },
    onSuccess: () => {
      setAvailRoom(null);
      toast.notify({ tone: "success", title: "Room availability saved" });
    },
    onError: (err) => setErrorMsg(err instanceof ApiClientError ? err.message : "Could not save room availability."),
  });

  const toggleActiveMut = useMutation({
    mutationFn: (r: RoomRecord) => roomsApi.updateRoom(r.id, {
      expectedVersion: r.versionLock,
      roomCode: r.roomCode,
      displayName: r.displayName,
      category: r.category,
      customCategoryLabel: r.customCategoryLabel,
      building: r.building,
      floorLabel: r.floorLabel,
      capacity: r.capacity,
      equipmentTags: r.equipmentTags,
      active: !r.active,
      notes: r.notes,
    }),
    onSuccess: () => {
      void roomsQuery.refetch();
      void readinessQuery.refetch();
    },
    onError: (err) => setErrorMsg(err instanceof ApiClientError ? err.message : "Could not update room status."),
  });

  async function openDeleteRoom(r: RoomRecord) {
    setDeleteRoomTarget(r);
    setDeleteRoomPreview(null);
    setDeleteRoomError(null);
    setDeleteRoomLoading(true);
    try {
      setDeleteRoomPreview(await dataManagementApi.previewRoomDeletion(r.id));
    } catch (err) {
      setDeleteRoomError(err instanceof ApiClientError ? err.message : "Could not load dependencies.");
    } finally {
      setDeleteRoomLoading(false);
    }
  }

  const deleteRoomMut = useMutation({
    mutationFn: (vars: { id: string; cascade: boolean }) => dataManagementApi.deleteRoom(vars.id, vars.cascade),
    onSuccess: (res) => {
      setDeleteRoomTarget(null);
      setDeleteRoomPreview(null);
      setSelectedRoomIds((prev) => { const n = new Set(prev); n.delete(res.entityId); return n; });
      void roomsQuery.refetch();
      void readinessQuery.refetch();
      toast.notify({ tone: "success", title: "Room deleted", description: res.message });
    },
    onError: (err) => setDeleteRoomError(err instanceof ApiClientError ? err.message : "Could not delete room."),
  });

  const bulkRoomsMut = useMutation({
    mutationFn: (action: "ACTIVATE" | "DEACTIVATE" | "DELETE") =>
      dataManagementApi.bulkRooms(action, Array.from(selectedRoomIds), action === "DELETE"),
    onSuccess: (res) => {
      setSelectedRoomIds(new Set());
      void roomsQuery.refetch();
      void readinessQuery.refetch();
      toast.notify({ tone: res.failedCount > 0 ? "info" : "success", title: `Updated ${res.succeededCount}/${res.requestedCount} room(s)` });
    },
    onError: (err) => setErrorMsg(err instanceof ApiClientError ? err.message : "Bulk room update failed."),
  });

  const saveClassPolicyMut = useMutation({
    mutationFn: (vars: { classSectionId: string; studentStrength: number | null; homeRoomId: string | null }) =>
      roomsApi.upsertClassPolicy(selectedYearId!, vars.classSectionId, {
        studentStrength: vars.studentStrength,
        homeRoomId: vars.homeRoomId,
        permittedRoomIds: [],
      }),
    onSuccess: () => {
      void classPoliciesQuery.refetch();
      void readinessQuery.refetch();
      toast.notify({ tone: "success", title: "Home room saved" });
    },
    onError: (err) => setErrorMsg(err instanceof ApiClientError ? err.message : "Could not save class room policy."),
  });

  const addReqMut = useMutation({
    mutationFn: () => roomsApi.createSubjectRequirement({
      academicYearId: selectedYearId!,
      subjectId: reqSubjectId,
      requiredCategory: reqRoomFree ? null : (reqCategory || null),
      requiredEquipment: reqRoomFree ? [] : reqEquipment.split(",").map((x) => x.trim()).filter(Boolean),
      roomFree: reqRoomFree,
      shareAcrossStandards: true,
    }),
    onSuccess: () => {
      setReqSubjectId("");
      setReqEquipment("");
      void subjectReqsQuery.refetch();
      void readinessQuery.refetch();
      toast.notify({ tone: "success", title: "Subject room requirement saved" });
    },
    onError: (err) => setErrorMsg(err instanceof ApiClientError ? err.message : "Could not save requirement."),
  });

  const deleteReqMut = useMutation({
    mutationFn: (id: string) => roomsApi.deleteSubjectRequirement(id),
    onSuccess: () => {
      void subjectReqsQuery.refetch();
      void readinessQuery.refetch();
    },
  });

  const rooms = roomsQuery.data ?? [];
  const activeRooms = rooms.filter((r) => r.active);
  const labCount = activeRooms.filter((r) => r.category === "COMPUTER_LAB" || r.category === "SCIENCE_LAB").length;
  const settings = settingsQuery.data;
  const issues = readinessQuery.data ?? [];
  const policyByClass = new Map((classPoliciesQuery.data ?? []).map((p) => [p.classSectionId, p]));
  const roomById = new Map(rooms.map((r) => [r.id, r]));
  const subjectById = new Map((subjectsQuery.data?.items ?? []).map((s) => [s.id, s]));

  return (
    <div className="space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-[22px] font-semibold tracking-[-0.025em] text-[var(--ism-text)]">
            Rooms &amp; facilities
          </h1>
          <p className="mt-0.5 text-[13px] text-[var(--ism-text-secondary)]">
            Optional classroom, laboratory, and resource allocation integrated directly into timetable generation.
          </p>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          {settings && (
            <Button
              variant={settings.roomSchedulingEnabled ? "outline" : "primary"}
              size="sm"
              loading={toggleEnabledMut.isPending}
              onClick={() => toggleEnabledMut.mutate(!settings.roomSchedulingEnabled)}
            >
              {settings.roomSchedulingEnabled ? "Room scheduling: ON" : "Enable room scheduling"}
            </Button>
          )}
          <ExcelActionsBar
            scope="ROOMS"
            title="Import rooms from Excel"
            description="Upload rooms, capacities, buildings, and equipment."
            schoolId={schoolId}
            academicYearId={selectedYearId || undefined}
            onImportClick={() => { setImportResult(null); setImportOpen(true); }}
          />
          <Button variant="outline" size="sm" onClick={() => setBulkOpen(true)}>
            <Layers className="h-3.5 w-3.5" /> Bulk add
          </Button>
          <Button size="sm" onClick={() => setCreateOpen(true)}>
            <Plus className="h-3.5 w-3.5" /> Add room
          </Button>
        </div>
      </div>

      {errorMsg && <ErrorPanel message={errorMsg} onRetry={() => setErrorMsg(null)} />}

      {/* KPI Strip */}
      <div className="grid grid-cols-2 gap-3 sm:grid-cols-4">
        {[
          { label: "Room scheduling", val: settings?.roomSchedulingEnabled ? "Enabled" : "Optional (off)", tone: settings?.roomSchedulingEnabled ? "text-[var(--ism-success)]" : "text-[var(--ism-text-secondary)]" },
          { label: "Active rooms", val: formatNumber(activeRooms.length), tone: "text-[var(--ism-text)]" },
          { label: "Labs", val: formatNumber(labCount), tone: "text-[var(--ism-primary-text)]" },
          { label: "Readiness issues", val: formatNumber(issues.length), tone: issues.length > 0 ? "text-[var(--ism-danger)]" : "text-[var(--ism-success)]" },
        ].map((k) => (
          <Card key={k.label} className="p-3.5">
            <p className="text-[11px] text-[var(--ism-text-muted)]">{k.label}</p>
            <p className={cn("mt-0.5 text-[20px] font-semibold tabular-nums", k.tone)}>{k.val}</p>
          </Card>
        ))}
      </div>

      {/* Tabs */}
      <div className="flex flex-wrap gap-1.5">
        {(["directory", "classes", "subjects", "schedules", "readiness"] as const).map((t) => (
          <button
            key={t}
            type="button"
            onClick={() => setTab(t)}
            className={cn(
              "rounded-lg px-3 py-1.5 text-[12.5px] font-medium transition-colors",
              tab === t
                ? "bg-[var(--ism-primary-soft)] text-[var(--ism-primary-text)]"
                : "text-[var(--ism-text-secondary)] hover:bg-[var(--ism-surface-muted)]"
            )}
          >
            {t === "directory" ? "Room directory" : t === "classes" ? "Class home rooms" : t === "subjects" ? "Subject requirements" : t === "schedules" ? "Timetables & utilization" : `Readiness (${issues.length})`}
          </button>
        ))}
      </div>

      {tab === "directory" && (
        <Card className="p-4 space-y-4">
          <div className="flex flex-wrap items-center gap-2">
            <div className="relative flex-1 min-w-[200px]">
              <Search className="pointer-events-none absolute left-2.5 top-2.5 h-4 w-4 text-[var(--ism-text-muted)]" />
              <input
                type="text"
                value={search}
                onChange={(e) => setSearch(e.target.value)}
                placeholder="Search room code, name, or building…"
                className="h-9 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] pl-8 pr-3 text-[13px]"
              />
            </div>
            <select
              value={categoryFilter}
              onChange={(e) => setCategoryFilter(e.target.value as RoomCategory | "ALL")}
              className="h-9 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5 text-[13px]"
            >
              <option value="ALL">All categories</option>
              {ALL_CATEGORIES.map((c) => (
                <option key={c} value={c}>{ROOM_CATEGORY_LABELS[c]}</option>
              ))}
            </select>
          </div>

          {selectedRoomIds.size > 0 && (
            <div className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-[var(--ism-primary)]/30 bg-[var(--ism-primary-soft)]/50 px-3.5 py-2 text-[12.5px]">
              <span className="font-semibold text-[var(--ism-text)]">{selectedRoomIds.size} selected</span>
              <div className="flex flex-wrap gap-1.5">
                <Button size="sm" variant="outline" onClick={() => bulkRoomsMut.mutate("ACTIVATE")}>Activate</Button>
                <Button size="sm" variant="outline" onClick={() => bulkRoomsMut.mutate("DEACTIVATE")}>Deactivate</Button>
                <Button size="sm" variant="danger" onClick={() => { if (window.confirm(`Permanently delete ${selectedRoomIds.size} selected room(s)?`)) bulkRoomsMut.mutate("DELETE"); }}>
                  <Trash2 className="h-3.5 w-3.5" /> Delete
                </Button>
                <Button size="sm" variant="ghost" onClick={() => setSelectedRoomIds(new Set())}>Clear</Button>
              </div>
            </div>
          )}

          {filteredRooms.length === 0 ? (
            <EmptyState
              icon={<Building2 className="h-5 w-5" />}
              title="No rooms configured"
              description="Room scheduling is optional. Add classrooms, labs, or facilities whenever you want the scheduler to allocate rooms automatically."
            />
          ) : (
            <div className="overflow-x-auto rounded-lg border border-[var(--ism-border)]">
              <table className="w-full text-left text-[12.5px]">
                <thead className="bg-[var(--ism-surface-muted)] text-[11px] uppercase text-[var(--ism-text-muted)]">
                  <tr>
                    <th className="w-10 px-3 py-2">
                      <input
                        type="checkbox"
                        aria-label="Select all visible rooms"
                        checked={filteredRooms.length > 0 && filteredRooms.every((x) => selectedRoomIds.has(x.id))}
                        onChange={() => {
                          const all = filteredRooms.every((x) => selectedRoomIds.has(x.id));
                          setSelectedRoomIds(all ? new Set() : new Set(filteredRooms.map((x) => x.id)));
                        }}
                        className="h-4 w-4 accent-[var(--ism-primary)]"
                      />
                    </th>
                    <th className="px-3 py-2">Code</th>
                    <th className="px-2 py-2">Name</th>
                    <th className="px-2 py-2">Category</th>
                    <th className="px-2 py-2">Location</th>
                    <th className="px-2 py-2">Capacity</th>
                    <th className="px-2 py-2">Equipment</th>
                    <th className="px-2 py-2">Status</th>
                    <th className="px-3 py-2 text-right">Actions</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-[var(--ism-border)]">
                  {filteredRooms.map((r) => (
                    <tr key={r.id}>
                      <td className="w-10 px-3 py-2">
                        <input
                          type="checkbox"
                          aria-label={`Select ${r.roomCode}`}
                          checked={selectedRoomIds.has(r.id)}
                          onChange={() => setSelectedRoomIds((prev) => { const n = new Set(prev); if (n.has(r.id)) n.delete(r.id); else n.add(r.id); return n; })}
                          className="h-4 w-4 accent-[var(--ism-primary)]"
                        />
                      </td>
                      <td className="px-3 py-2 font-mono font-semibold text-[var(--ism-text)]">{r.roomCode}</td>
                      <td className="px-2 py-2">{r.displayName}</td>
                      <td className="px-2 py-2"><Badge tone="brand">{ROOM_CATEGORY_LABELS[r.category]}</Badge></td>
                      <td className="px-2 py-2 text-[var(--ism-text-secondary)]">{r.building} · {r.floorLabel}</td>
                      <td className="px-2 py-2 tabular-nums">{r.capacity}</td>
                      <td className="px-2 py-2 text-[11.5px] text-[var(--ism-text-secondary)]">{r.equipmentTags.join(", ") || "—"}</td>
                      <td className="px-2 py-2"><Badge tone={r.active ? "success" : "neutral"}>{r.active ? "Active" : "Inactive"}</Badge></td>
                      <td className="px-3 py-2 text-right whitespace-nowrap">
                        <Button variant="ghost" size="sm" onClick={() => openEditRoom(r)}>
                          Edit
                        </Button>
                        <Button variant="ghost" size="sm" onClick={() => void openAvailability(r)}>
                          Availability
                        </Button>
                        <Button variant="ghost" size="sm" onClick={() => toggleActiveMut.mutate(r)}>
                          {r.active ? "Deactivate" : "Activate"}
                        </Button>
                        <Button variant="ghost" size="sm" aria-label={`Delete ${r.roomCode}`} className="text-[var(--ism-danger)]" onClick={() => void openDeleteRoom(r)}>
                          <Trash2 className="h-3.5 w-3.5" />
                        </Button>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </Card>
      )}

      {tab === "classes" && (
        <Card className="p-4 space-y-3">
          <p className="text-[13px] text-[var(--ism-text-secondary)]">
            Assign optional student strength and default home rooms per division.
          </p>
          <div className="overflow-x-auto rounded-lg border border-[var(--ism-border)]">
            <table className="w-full text-left text-[12.5px]">
              <thead className="bg-[var(--ism-surface-muted)] text-[11px] uppercase text-[var(--ism-text-muted)]">
                <tr>
                  <th className="px-3 py-2">Class</th>
                  <th className="px-2 py-2">Home room</th>
                  <th className="px-2 py-2">Strength</th>
                  <th className="px-3 py-2 text-right">Action</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-[var(--ism-border)]">
                {(classesQuery.data?.items ?? []).map((cls) => {
                  const p = policyByClass.get(cls.id);
                  return (
                    <ClassHomeRow
                      key={cls.id}
                      label={cls.displayName}
                      rooms={activeRooms}
                      initialHomeRoomId={p?.homeRoomId ?? ""}
                      initialStrength={p?.studentStrength ?? ""}
                      onSave={(homeRoomId, strength) =>
                        saveClassPolicyMut.mutate({
                          classSectionId: cls.id,
                          homeRoomId: homeRoomId || null,
                          studentStrength: strength === "" ? null : Number(strength),
                        })
                      }
                    />
                  );
                })}
              </tbody>
            </table>
          </div>
        </Card>
      )}

      {tab === "subjects" && (
        <Card className="p-4 space-y-4">
          <div className="grid gap-2 sm:grid-cols-5 items-end">
            <div>
              <label className="block text-[11px] font-medium mb-1">Subject</label>
              <select
                value={reqSubjectId}
                onChange={(e) => setReqSubjectId(e.target.value)}
                className="h-9 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2 text-[12.5px]"
              >
                <option value="">Select subject…</option>
                {(subjectsQuery.data?.items ?? []).map((s) => (
                  <option key={s.id} value={s.id}>{s.code} · {s.name}</option>
                ))}
              </select>
            </div>
            <div>
              <label className="block text-[11px] font-medium mb-1">Required category</label>
              <select
                disabled={reqRoomFree}
                value={reqCategory}
                onChange={(e) => setReqCategory(e.target.value as RoomCategory | "")}
                className="h-9 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2 text-[12.5px]"
              >
                <option value="">Any</option>
                {ALL_CATEGORIES.map((c) => (
                  <option key={c} value={c}>{ROOM_CATEGORY_LABELS[c]}</option>
                ))}
              </select>
            </div>
            <div>
              <label className="block text-[11px] font-medium mb-1">Equipment tags</label>
              <input
                disabled={reqRoomFree}
                type="text"
                value={reqEquipment}
                onChange={(e) => setReqEquipment(e.target.value)}
                placeholder="e.g. pc, projector"
                className="h-9 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2 text-[12.5px]"
              />
            </div>
            <label className="flex items-center gap-2 text-[12.5px] h-9">
              <input type="checkbox" checked={reqRoomFree} onChange={(e) => setReqRoomFree(e.target.checked)} />
              Room-free lesson
            </label>
            <Button size="sm" disabled={!reqSubjectId} loading={addReqMut.isPending} onClick={() => addReqMut.mutate()}>
              Save requirement
            </Button>
          </div>

          <div className="divide-y divide-[var(--ism-border)] text-[12.5px]">
            {(subjectReqsQuery.data ?? []).map((r) => {
              const subj = subjectById.get(r.subjectId);
              const mand = r.mandatoryRoomId ? roomById.get(r.mandatoryRoomId) : null;
              return (
                <div key={r.id} className="flex items-center justify-between py-2.5 gap-3">
                  <div>
                    <p className="font-medium text-[var(--ism-text)]">{subj ? `${subj.code} · ${subj.name}` : r.subjectId}</p>
                    <p className="text-[11.5px] text-[var(--ism-text-secondary)]">
                      {r.roomFree
                        ? "Room-free lesson"
                        : `${r.requiredCategory ? ROOM_CATEGORY_LABELS[r.requiredCategory] : "Any room"}${mand ? ` · Mandatory: ${mand.roomCode}` : ""}${r.requiredEquipment.length ? ` · Equipment: ${r.requiredEquipment.join(", ")}` : ""}`}
                    </p>
                  </div>
                  <Button variant="ghost" size="sm" onClick={() => deleteReqMut.mutate(r.id)}>
                    <Trash2 className="h-3.5 w-3.5" />
                  </Button>
                </div>
              );
            })}
            {(subjectReqsQuery.data ?? []).length === 0 && (
              <p className="py-6 text-center text-[var(--ism-text-muted)]">No special subject room requirements yet.</p>
            )}
          </div>
        </Card>
      )}

      {tab === "schedules" && (
        <Card className="p-4 space-y-4">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div className="flex flex-wrap items-center gap-2">
              <select
                value={activeVersionId}
                onChange={(e) => setSelectedVersionId(e.target.value)}
                className="h-9 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5 text-[13px]"
              >
                {(versionsQuery.data?.items ?? []).map((v) => (
                  <option key={v.id} value={v.id}>{v.name} ({v.status})</option>
                ))}
              </select>
              <select
                value={filterRoomId}
                onChange={(e) => setFilterRoomId(e.target.value)}
                className="h-9 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5 text-[13px]"
              >
                <option value="">All rooms (consolidated)</option>
                {activeRooms.map((r) => (
                  <option key={r.id} value={r.id}>{r.roomCode} · {r.displayName}</option>
                ))}
              </select>
            </div>
            {activeVersionId && (
              <div className="flex gap-2">
                <Button variant="outline" size="sm" onClick={() => void roomsApi.exportRoomXlsx(activeVersionId)}>
                  <Download className="h-3.5 w-3.5" /> Excel
                </Button>
                <Button variant="outline" size="sm" onClick={() => void roomsApi.exportRoomPdf(activeVersionId)}>
                  <Download className="h-3.5 w-3.5" /> PDF
                </Button>
              </div>
            )}
          </div>
          {!activeVersionId ? (
            <p className="py-6 text-center text-[13px] text-[var(--ism-text-muted)]">Generate or save a timetable first to inspect room occupancy and export room schedules.</p>
          ) : roomScheduleQuery.data ? (
            <div className="space-y-4">
              <div className="grid grid-cols-2 gap-2 sm:grid-cols-4">
                {roomScheduleQuery.data.utilization.slice(0, 8).map((u) => (
                  <div key={u.roomId} className="rounded-lg border border-[var(--ism-border)] p-2.5 text-[12px]">
                    <p className="font-mono font-semibold text-[var(--ism-text)]">{u.roomCode}</p>
                    <p className="text-[11px] text-[var(--ism-text-muted)]">{u.occupiedPeriods}/{u.availablePeriods} · {u.utilizationPercent}%</p>
                  </div>
                ))}
              </div>
              <div className="overflow-x-auto rounded-lg border border-[var(--ism-border)]">
                <table className="w-full text-left text-[12.5px]">
                  <thead className="bg-[var(--ism-surface-muted)] text-[11px] uppercase text-[var(--ism-text-muted)]">
                    <tr>
                      <th className="px-3 py-2">Room</th>
                      <th className="px-2 py-2">Day</th>
                      <th className="px-2 py-2">Period</th>
                      <th className="px-2 py-2">Class</th>
                      <th className="px-2 py-2">Subject</th>
                      <th className="px-3 py-2">Teacher</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-[var(--ism-border)]">
                    {roomScheduleQuery.data.cells.slice(0, 100).map((c, idx) => (
                      <tr key={idx}>
                        <td className="px-3 py-1.5 font-mono font-semibold">{c.roomCode}</td>
                        <td className="px-2 py-1.5">{c.dayLabel}</td>
                        <td className="px-2 py-1.5">{c.slotLabel}</td>
                        <td className="px-2 py-1.5">{c.classLabel}</td>
                        <td className="px-2 py-1.5 font-medium">{c.subjectCode}</td>
                        <td className="px-3 py-1.5 text-[var(--ism-text-secondary)]">{c.teacherName}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            </div>
          ) : null}
        </Card>
      )}

      {tab === "readiness" && (
        <Card className="p-4 space-y-3">
          {issues.length === 0 ? (
            <div className="flex items-center gap-2 text-[13px] text-[var(--ism-success)]">
              <CheckCircle2 className="h-4 w-4" />
              No room configuration conflicts detected.
            </div>
          ) : (
            issues.map((iss, idx) => (
              <div key={idx} className="flex items-start gap-2 rounded-lg border border-[var(--ism-danger-border)] bg-[var(--ism-danger-bg)] p-3 text-[13px]">
                <AlertTriangle className="mt-0.5 h-4 w-4 text-[var(--ism-danger)] shrink-0" />
                <div>
                  <strong>{iss.code}:</strong> {iss.message}
                </div>
              </div>
            ))
          )}
        </Card>
      )}

      <Dialog open={Boolean(editingRoom)} onClose={() => setEditingRoom(null)} title={editingRoom ? `Edit room · ${editingRoom.roomCode}` : "Edit room"}>
        {editingRoom && (
          <div className="space-y-3 text-[13px]">
            <div className="grid grid-cols-2 gap-3">
              <div>
                <label className="block text-[12px] font-medium mb-1">Room code</label>
                <input type="text" value={editCode} onChange={(e) => setEditCode(e.target.value)} className="h-9 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5" />
              </div>
              <div>
                <label className="block text-[12px] font-medium mb-1">Category</label>
                <select value={editCat} onChange={(e) => setEditCat(e.target.value as RoomCategory)} className="h-9 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2">
                  {ALL_CATEGORIES.map((c) => (
                    <option key={c} value={c}>{ROOM_CATEGORY_LABELS[c]}</option>
                  ))}
                </select>
              </div>
            </div>
            <div>
              <label className="block text-[12px] font-medium mb-1">Display name</label>
              <input type="text" value={editName} onChange={(e) => setEditName(e.target.value)} className="h-9 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5" />
            </div>
            <div className="grid grid-cols-3 gap-3">
              <div>
                <label className="block text-[12px] font-medium mb-1">Building</label>
                <input type="text" value={editBuilding} onChange={(e) => setEditBuilding(e.target.value)} className="h-9 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5" />
              </div>
              <div>
                <label className="block text-[12px] font-medium mb-1">Floor</label>
                <input type="text" value={editFloor} onChange={(e) => setEditFloor(e.target.value)} className="h-9 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5" />
              </div>
              <div>
                <label className="block text-[12px] font-medium mb-1">Capacity</label>
                <input type="number" min={1} max={5000} value={editCap} onChange={(e) => setEditCap(Number(e.target.value))} className="h-9 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5" />
              </div>
            </div>
            <div>
              <label className="block text-[12px] font-medium mb-1">Equipment (comma-separated)</label>
              <input type="text" value={editEquip} onChange={(e) => setEditEquip(e.target.value)} className="h-9 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5" />
            </div>
            <div className="flex justify-end gap-2 pt-2">
              <Button variant="outline" size="sm" onClick={() => setEditingRoom(null)}>Cancel</Button>
              <Button size="sm" loading={saveEditRoomMut.isPending} disabled={!editCode.trim() || !editName.trim()} onClick={() => saveEditRoomMut.mutate()}>
                Save changes
              </Button>
            </div>
          </div>
        )}
      </Dialog>

      <Dialog open={Boolean(availRoom)} onClose={() => setAvailRoom(null)} title={availRoom ? `Availability · ${availRoom.roomCode}` : "Room availability"}>
        {availRoom && (
          <div className="space-y-3 text-[12.5px]">
            <p className="text-[var(--ism-text-secondary)]">Click slots to mark unavailable (red). Click a day label to toggle the whole day.</p>
            <div className="max-h-72 overflow-y-auto space-y-2">
              {(calendarQuery.data?.data.days ?? []).filter((d) => d.isWorkingDay).map((d) => {
                const teaching = d.slots.filter((s): s is typeof s & { id: string } => s.slotType === "TEACHING" && Boolean(s.id));
                const allBlocked = teaching.length > 0 && teaching.every((s) => blockedSlotIds.has(s.id));
                return (
                  <div key={d.dayOfWeek} className="flex flex-wrap items-center gap-1.5 border-b border-[var(--ism-border)] pb-2">
                    <button
                      type="button"
                      onClick={() => {
                        const next = new Set(blockedSlotIds);
                        teaching.forEach((s) => allBlocked ? next.delete(s.id) : next.add(s.id));
                        setBlockedSlotIds(next);
                      }}
                      className="w-14 text-left font-semibold text-[var(--ism-text)] hover:text-[var(--ism-primary-text)]"
                    >
                      {["", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"][d.dayOfWeek]}
                    </button>
                    {teaching.map((s) => {
                      const blocked = blockedSlotIds.has(s.id);
                      return (
                        <button
                          key={s.id}
                          type="button"
                          onClick={() => {
                            const next = new Set(blockedSlotIds);
                            if (blocked) next.delete(s.id); else next.add(s.id);
                            setBlockedSlotIds(next);
                          }}
                          className={cn(
                            "rounded border px-2 py-1 text-[11px] font-medium",
                            blocked
                              ? "border-[var(--ism-danger)] bg-[var(--ism-danger-bg)] text-[var(--ism-danger)]"
                              : "border-[var(--ism-border)] bg-[var(--ism-surface)] text-[var(--ism-text-secondary)]"
                          )}
                        >
                          {s.label}
                        </button>
                      );
                    })}
                  </div>
                );
              })}
            </div>
            <div className="flex justify-between pt-2">
              <Button variant="ghost" size="sm" onClick={() => setBlockedSlotIds(new Set())}>Reset all available</Button>
              <div className="flex gap-2">
                <Button variant="outline" size="sm" onClick={() => setAvailRoom(null)}>Cancel</Button>
                <Button size="sm" loading={saveAvailMut.isPending} onClick={() => saveAvailMut.mutate()}>Save availability</Button>
              </div>
            </div>
          </div>
        )}
      </Dialog>

      <Dialog open={importOpen} onClose={() => setImportOpen(false)} title="Import rooms from Excel">
        <div className="space-y-3 text-[13px]">
          <p className="text-[12px] text-[var(--ism-text-secondary)]">
            Download a blank or Fixture A 16-sheet workbook, or upload an existing workbook containing optional <strong>Rooms</strong>, <strong>Room Availability</strong>, <strong>Class Room Policies</strong>, and <strong>Subject Room Requirements</strong> sheets.
          </p>
          <div className="flex flex-wrap gap-2">
            <Button variant="outline" size="sm" onClick={() => void roomsApi.downloadRoomTemplate(false)}>
              <Download className="h-3.5 w-3.5" /> Blank template
            </Button>
            <Button variant="outline" size="sm" onClick={() => void roomsApi.downloadRoomTemplate(true)}>
              <Download className="h-3.5 w-3.5" /> Sample workbook
            </Button>
          </div>
          <input
            type="file"
            accept=".xlsx"
            onChange={(e) => setImportFile(e.target.files?.[0] ?? null)}
            className="block w-full text-[12px] file:mr-3 file:rounded-lg file:border file:border-[var(--ism-border)] file:bg-[var(--ism-surface-muted)] file:px-3 file:py-1.5 file:text-[12px] file:font-medium"
          />
          <label className="flex items-center gap-2 text-[12px]">
            <input type="checkbox" checked={enableAfterImport} onChange={(e) => setEnableAfterImport(e.target.checked)} />
            Enable room scheduling after successful import (explicit opt-in)
          </label>
          {importResult && !importResult.committed && (
            <div className="max-h-40 overflow-y-auto rounded-lg border border-[var(--ism-danger-border)] bg-[var(--ism-danger-bg)] p-2.5 text-[11.5px] space-y-1">
              {importResult.issues.map((iss, idx) => (
                <p key={idx}><strong>{iss.sheet} R{iss.row} ({iss.column}):</strong> {iss.message}</p>
              ))}
            </div>
          )}
          {importResult?.committed && (
            <div className="rounded-lg border border-[var(--ism-success)] bg-[var(--ism-surface-muted)] p-2.5 text-[12px] text-[var(--ism-success)]">
              Committed: {importResult.roomsCreated} rooms, {importResult.classPoliciesUpdated} class policies, {importResult.subjectRequirementsCreated} subject requirements.
            </div>
          )}
          <div className="flex justify-end gap-2 pt-2">
            <Button variant="outline" size="sm" onClick={() => setImportOpen(false)}>Close</Button>
            <Button size="sm" disabled={!importFile || !selectedYearId} loading={importRoomsMut.isPending} onClick={() => importRoomsMut.mutate()}>
              Validate &amp; import
            </Button>
          </div>
        </div>
      </Dialog>

      <Dialog open={bulkOpen} onClose={() => setBulkOpen(false)} title="Bulk add rooms">
        <div className="space-y-3 text-[13px]">
          <p className="text-[12px] text-[var(--ism-text-secondary)]">
            One room per line: <code>CODE, Name, CATEGORY, Building, Floor, Capacity</code>
          </p>
          <textarea
            rows={6}
            value={bulkText}
            onChange={(e) => setBulkText(e.target.value)}
            className="w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] p-2 font-mono text-[12px]"
          />
          <div className="flex justify-end gap-2">
            <Button variant="outline" size="sm" onClick={() => setBulkOpen(false)}>Cancel</Button>
            <Button size="sm" loading={bulkCreateMut.isPending} onClick={() => bulkCreateMut.mutate()}>
              Create rooms
            </Button>
          </div>
        </div>
      </Dialog>

      <Dialog open={createOpen} onClose={() => setCreateOpen(false)} title="Add room or facility">
        <div className="space-y-3 text-[13px]">
          <div className="grid grid-cols-2 gap-3">
            <div>
              <label className="block text-[12px] font-medium mb-1">Room code</label>
              <input
                type="text"
                value={roomCode}
                onChange={(e) => setRoomCode(e.target.value)}
                placeholder="e.g. R101, CLAB1"
                className="h-9 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5"
              />
            </div>
            <div>
              <label className="block text-[12px] font-medium mb-1">Category</label>
              <select
                value={category}
                onChange={(e) => setCategory(e.target.value as RoomCategory)}
                className="h-9 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2"
              >
                {ALL_CATEGORIES.map((c) => (
                  <option key={c} value={c}>{ROOM_CATEGORY_LABELS[c]}</option>
                ))}
              </select>
            </div>
          </div>
          <div>
            <label className="block text-[12px] font-medium mb-1">Display name</label>
            <input
              type="text"
              value={displayName}
              onChange={(e) => setDisplayName(e.target.value)}
              placeholder="e.g. Computer Lab 1"
              className="h-9 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5"
            />
          </div>
          <div className="grid grid-cols-3 gap-3">
            <div>
              <label className="block text-[12px] font-medium mb-1">Building</label>
              <input type="text" value={building} onChange={(e) => setBuilding(e.target.value)} className="h-9 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5" />
            </div>
            <div>
              <label className="block text-[12px] font-medium mb-1">Floor</label>
              <input type="text" value={floorLabel} onChange={(e) => setFloorLabel(e.target.value)} className="h-9 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5" />
            </div>
            <div>
              <label className="block text-[12px] font-medium mb-1">Capacity</label>
              <input type="number" min={1} max={5000} value={capacity} onChange={(e) => setCapacity(Number(e.target.value))} className="h-9 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5" />
            </div>
          </div>
          <div>
            <label className="block text-[12px] font-medium mb-1">Equipment (comma-separated)</label>
            <input type="text" value={equipmentInput} onChange={(e) => setEquipmentInput(e.target.value)} className="h-9 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5" />
          </div>
          <div className="flex justify-end gap-2 pt-2">
            <Button variant="outline" size="sm" onClick={() => setCreateOpen(false)}>Cancel</Button>
            <Button
              size="sm"
              loading={createRoomMut.isPending}
              disabled={!roomCode.trim() || !displayName.trim()}
              onClick={() => createRoomMut.mutate()}
            >
              <Layers className="h-3.5 w-3.5" /> Create room
            </Button>
          </div>
        </div>
      </Dialog>

      <RecordDeleteDialog
        open={deleteRoomTarget !== null}
        preview={deleteRoomPreview}
        loading={deleteRoomLoading}
        submitting={deleteRoomMut.isPending}
        error={deleteRoomError}
        onClose={() => { setDeleteRoomTarget(null); setDeleteRoomPreview(null); setDeleteRoomError(null); }}
        onDeactivate={deleteRoomTarget ? () => { const t = deleteRoomTarget; setDeleteRoomTarget(null); toggleActiveMut.mutate(t); } : undefined}
        onConfirmDelete={(cascade) => deleteRoomTarget && deleteRoomMut.mutate({ id: deleteRoomTarget.id, cascade })}
      />
    </div>
  );
}

function ClassHomeRow({
  label,
  rooms,
  initialHomeRoomId,
  initialStrength,
  onSave,
}: {
  label: string;
  rooms: RoomRecord[];
  initialHomeRoomId: string;
  initialStrength: number | "";
  onSave: (homeRoomId: string, strength: number | "") => void;
}) {
  const [home, setHome] = useState(initialHomeRoomId);
  const [strength, setStrength] = useState<number | "">(initialStrength);
  useEffect(() => { setHome(initialHomeRoomId); }, [initialHomeRoomId]);
  useEffect(() => { setStrength(initialStrength); }, [initialStrength]);
  return (
    <tr>
      <td className="px-3 py-2 font-medium text-[var(--ism-text)]">{label}</td>
      <td className="px-2 py-2">
        <select
          value={home}
          onChange={(e) => setHome(e.target.value)}
          className="h-8 rounded border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2 text-[12px]"
        >
          <option value="">None</option>
          {rooms.map((r) => (
            <option key={r.id} value={r.id}>{r.roomCode} ({r.capacity})</option>
          ))}
        </select>
      </td>
      <td className="px-2 py-2">
        <input
          type="number"
          min={1}
          max={5000}
          value={strength}
          onChange={(e) => setStrength(e.target.value === "" ? "" : Number(e.target.value))}
          placeholder="—"
          className="h-8 w-20 rounded border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2 text-[12px]"
        />
      </td>
      <td className="px-3 py-2 text-right">
        <Button variant="outline" size="sm" onClick={() => onSave(home, strength)}>Save</Button>
      </td>
    </tr>
  );
}
