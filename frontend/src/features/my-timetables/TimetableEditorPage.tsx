import React, { useEffect, useMemo, useState } from "react";
import { Link, useNavigate, useOutletContext, useParams } from "react-router-dom";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  AlertTriangle,
  ArrowLeft,
  Building2,
  CheckCircle2,
  Coffee,
  Copy,
  History,
  LockKeyhole,
  Maximize2,
  Minimize2,
  Redo2,
  RotateCcw,
  Send,
  Sparkles,
  Undo2,
  X,
} from "lucide-react";
import { Badge, Card, Skeleton } from "../../components/ui/Card";
import { Button } from "../../components/ui/Button";
import { Dialog } from "../../components/ui/Dialog";
import { Field, Input } from "../../components/ui/Input";
import { EmptyState, ErrorPanel, useToast } from "../../components/ui/Feedback";
import { ApiClientError } from "../../lib/api/client";
import { cn, formatNumber } from "../../lib/utilities/cn";
import { DAY_NAMES, DAY_SHORT } from "../../lib/schoolConfig/helpers";
import type { AppShellContext } from "../../app/layouts/AppShell";
import { useAuth } from "../auth/AuthProvider";
import { dashboardApi } from "../dashboard/dashboardApi";
import {
  computeScheduleAnalytics,
  indexSchedule,
} from "../generation/timetableTransform";
import { ConsolidatedTimetableMatrix } from "../generation/ConsolidatedTimetableMatrix";
import { formatTeacherLabel, type TeacherDisplayMode, useTeacherDisplayMode } from "../timetables/teacherDisplay";
import { ScheduleAnalyticsPanel } from "../generation/ScheduleAnalyticsPanel";
import type { ScheduledLesson } from "../../types/generationApi";
import type { VersionedResponse } from "../../types/api";
import {
  buildLessonKey,
  timetableApi,
  type ConflictDetail,
  type MoveSuggestion,
  type TimetableDetail,
} from "./timetableApi";
import { roomsApi, ROOM_CATEGORY_LABELS, type AvailableRoomView } from "../rooms/roomsApi";

type EditorMode = "class" | "teacher" | "all-classes" | "all-teachers" | "analytics" | "revisions";

export default function TimetableEditorPage({ publishedMode = false }: { publishedMode?: boolean }) {
  const { versionId: paramVersionId = "" } = useParams();
  const { user } = useAuth();
  const schoolId = user?.membership.schoolId ?? "";
  const { selectedYearId, setSelectedYearId, setYears } = useOutletContext<AppShellContext>();
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const toast = useToast();

  const yearsQuery = useQuery({
    queryKey: ["school", schoolId, "academic-years"],
    queryFn: ({ signal }) => dashboardApi.listAcademicYears(signal),
    enabled: Boolean(schoolId && publishedMode),
  });

  useEffect(() => {
    if (!publishedMode || !yearsQuery.data) return;
    setYears(yearsQuery.data);
    if (!selectedYearId && yearsQuery.data.length > 0) {
      setSelectedYearId((yearsQuery.data.find((y) => y.status === "ACTIVE") ?? yearsQuery.data[0]).id);
    }
  }, [publishedMode, yearsQuery.data, selectedYearId, setSelectedYearId, setYears]);

  const versionQuery = useQuery({
    queryKey: publishedMode
      ? ["school", schoolId, "timetable-published", selectedYearId]
      : ["school", schoolId, "timetable", paramVersionId],
    queryFn: ({ signal }) =>
      publishedMode
        ? timetableApi.getPublishedForYear(selectedYearId!, signal)
        : timetableApi.getVersion(paramVersionId, signal),
    enabled: publishedMode ? Boolean(schoolId && selectedYearId) : Boolean(schoolId && paramVersionId),
    retry: false,
  });

  const resolvedId = versionQuery.data?.data.version.id ?? "";
  const version = versionQuery.data?.data.version ?? null;
  const lessons = useMemo(() => versionQuery.data?.data.lessons ?? [], [versionQuery.data]);
  const etag = versionQuery.data?.etag ?? null;
  const isDraft = version?.status === "DRAFT";

  const metaQuery = useQuery({
    queryKey: ["school", schoolId, "timetable-meta", resolvedId],
    queryFn: ({ signal }) => timetableApi.getMetadata(resolvedId, signal),
    enabled: Boolean(schoolId && resolvedId),
    retry: false,
  });

  const revisionsQuery = useQuery({
    queryKey: ["school", schoolId, "timetable-revs", resolvedId],
    queryFn: ({ signal }) => timetableApi.listRevisions(resolvedId, signal),
    enabled: Boolean(schoolId && resolvedId),
  });

  const [mode, setMode] = useState<EditorMode>("class");
  const [fullscreen, setFullscreen] = useState(false);
  const [selectedClassId, setSelectedClassId] = useState("");
  const [selectedTeacherId, setSelectedTeacherId] = useState("");
  const [selectedLessonKey, setSelectedLessonKey] = useState<string | null>(null);
  const [dragKey, setDragKey] = useState<string | null>(null);
  const [conflicts, setConflicts] = useState<ConflictDetail[]>([]);
  const [apiError, setApiError] = useState<ApiClientError | null>(null);
  const [publishOpen, setPublishOpen] = useState(false);
  const [publishNote, setPublishNote] = useState("");
  const [cloneOpen, setCloneOpen] = useState(false);
  const [cloneName, setCloneName] = useState("");
  const [compact, setCompact] = useState(false);
  const [teacherDisplayMode, setTeacherDisplayMode] = useTeacherDisplayMode();
  const [mobileView, setMobileView] = useState<"day" | "week">("day");
  const [mobileDayIdx, setMobileDayIdx] = useState(0);
  const [suggestionsOpen, setSuggestionsOpen] = useState(true);
  const [roomModalOpen, setRoomModalOpen] = useState(false);
  const [availableRooms, setAvailableRooms] = useState<AvailableRoomView[]>([]);
  const [loadingRooms, setLoadingRooms] = useState(false);

  const meta = metaQuery.data ?? null;
  const indexed = useMemo(
    () => (meta ? indexSchedule(meta, lessons) : null),
    [meta, lessons]
  );
  const sortedClasses = useMemo(() => (indexed ? indexed.metadata.classes : meta?.classes ?? []), [indexed, meta]);
  const sortedTeachers = useMemo(() => (indexed ? indexed.metadata.teachers : meta?.teachers ?? []), [indexed, meta]);
  useEffect(() => {
    if (!meta) return;
    if (!selectedClassId && sortedClasses.length > 0) setSelectedClassId(sortedClasses[0].classSectionId);
    if (!selectedTeacherId && sortedTeachers.length > 0) setSelectedTeacherId(sortedTeachers[0].teacherId);
  }, [meta, sortedClasses, sortedTeachers, selectedClassId, selectedTeacherId]);

  // Escape clears selection first, then exits fullscreen workspace
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") {
        if (selectedLessonKey) {
          setSelectedLessonKey(null);
          setConflicts([]);
        } else if (fullscreen) {
          setFullscreen(false);
        }
      }
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [selectedLessonKey, fullscreen]);

  const suggestionsQuery = useQuery({
    queryKey: ["school", schoolId, "timetable-sug", resolvedId, selectedLessonKey, version?.versionLock],
    queryFn: ({ signal }) => timetableApi.getSuggestions(resolvedId, selectedLessonKey!, 15, signal),
    enabled: Boolean(schoolId && resolvedId && isDraft && selectedLessonKey),
  });

  const suggestedMoveSlots = useMemo(() => {
    const map = new Map<string, MoveSuggestion>();
    for (const s of suggestionsQuery.data ?? []) {
      if (s.kind === "MOVE") map.set(s.targetStartSlotId, s);
    }
    return map;
  }, [suggestionsQuery.data]);

  const suggestedSwapKeys = useMemo(() => {
    const map = new Map<string, MoveSuggestion>();
    for (const s of suggestionsQuery.data ?? []) {
      if (s.kind === "SWAP" && s.targetLessonKey) map.set(s.targetLessonKey, s);
    }
    return map;
  }, [suggestionsQuery.data]);

  const analytics = useMemo(
    () => (indexed ? computeScheduleAnalytics(indexed, lessons) : null),
    [indexed, lessons]
  );

  const selectedLessonObj = useMemo(() => {
    if (!selectedLessonKey) return null;
    return lessons.find((l) => buildLessonKey(l) === selectedLessonKey) ?? null;
  }, [lessons, selectedLessonKey]);

  function syncVersion(payload: VersionedResponse<TimetableDetail>) {
    const qKey = publishedMode
      ? ["school", schoolId, "timetable-published", selectedYearId]
      : ["school", schoolId, "timetable", paramVersionId];
    queryClient.setQueryData(qKey, payload);
    void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "timetable-revs", resolvedId] });
    void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "timetables"] });
  }

  const moveMut = useMutation({
    mutationFn: (vars: { lessonKey: string; targetDayId: string; targetStartSlotId: string }) => {
      if (!etag) throw new Error("Missing ETag.");
      return timetableApi.moveLesson(resolvedId, vars, etag);
    },
    onSuccess: (res) => {
      setApiError(null);
      if (res.data.applied) {
        setConflicts([]);
        setSelectedLessonKey(null);
        syncVersion({ data: res.data.timetable, etag: res.etag });
        toast.notify({ title: res.data.message, tone: "success" });
      } else {
        setConflicts(res.data.conflicts);
        toast.notify({ title: "Move blocked", description: res.data.message, tone: "danger" });
      }
    },
    onError: (err) => setApiError(err instanceof ApiClientError ? err : null),
  });

  const swapMut = useMutation({
    mutationFn: (vars: { lessonKeyA: string; lessonKeyB: string }) => {
      if (!etag) throw new Error("Missing ETag.");
      return timetableApi.swapLessons(resolvedId, vars, etag);
    },
    onSuccess: (res) => {
      setApiError(null);
      if (res.data.applied) {
        setConflicts([]);
        setSelectedLessonKey(null);
        syncVersion({ data: res.data.timetable, etag: res.etag });
        toast.notify({ title: res.data.message, tone: "success" });
      } else {
        setConflicts(res.data.conflicts);
        toast.notify({ title: "Swap blocked", description: res.data.message, tone: "danger" });
      }
    },
    onError: (err) => setApiError(err instanceof ApiClientError ? err : null),
  });

  const roomChangeMut = useMutation({
    mutationFn: (vars: { lessonKey: string; targetRoomId: string | null }) => {
      if (!etag) throw new Error("Missing ETag.");
      return timetableApi.reassignRoom(resolvedId, vars, etag);
    },
    onSuccess: (res) => {
      setApiError(null);
      setRoomModalOpen(false);
      if (res.data.applied) {
        setConflicts([]);
        setSelectedLessonKey(null);
        syncVersion({ data: res.data.timetable, etag: res.etag });
        toast.notify({ title: res.data.message, tone: "success" });
      } else {
        setConflicts(res.data.conflicts);
        toast.notify({ title: "Room change blocked", description: res.data.message, tone: "danger" });
      }
    },
    onError: (err) => {
      setRoomModalOpen(false);
      setApiError(err instanceof ApiClientError ? err : null);
    },
  });

  const hasRoomData = useMemo(() => lessons.some((l) => Boolean(l.roomId)), [lessons]);
  const roomsQuery = useQuery({
    queryKey: ["school", schoolId, "rooms-active"],
    queryFn: ({ signal }) => roomsApi.listRooms({ activeOnly: true }, signal),
    enabled: Boolean(schoolId && hasRoomData),
  });
  const roomCodeById = useMemo(() => {
    const m = new Map<string, string>();
    for (const r of roomsQuery.data ?? []) m.set(r.id, r.roomCode);
    return m;
  }, [roomsQuery.data]);

  const openRoomModal = async () => {
    if (!selectedLessonObj) return;
    setRoomModalOpen(true);
    setLoadingRooms(true);
    try {
      const list = await roomsApi.getAvailableRooms(resolvedId, selectedLessonObj.startSlotId);
      setAvailableRooms(list);
    } catch {
      setAvailableRooms([]);
    } finally {
      setLoadingRooms(false);
    }
  };

  const undoMut = useMutation({
    mutationFn: () => timetableApi.undo(resolvedId, etag!),
    onSuccess: (res) => {
      setApiError(null);
      setConflicts([]);
      setSelectedLessonKey(null);
      syncVersion(res);
      toast.notify({ title: "Undid last edit", tone: "info" });
    },
    onError: (err) => setApiError(err instanceof ApiClientError ? err : null),
  });

  const redoMut = useMutation({
    mutationFn: () => timetableApi.redo(resolvedId, etag!),
    onSuccess: (res) => {
      setApiError(null);
      setConflicts([]);
      setSelectedLessonKey(null);
      syncVersion(res);
      toast.notify({ title: "Redid edit", tone: "info" });
    },
    onError: (err) => setApiError(err instanceof ApiClientError ? err : null),
  });

  const publishMut = useMutation({
    mutationFn: () => timetableApi.publish(resolvedId, publishNote.trim() || undefined, etag!),
    onSuccess: (res) => {
      setPublishOpen(false);
      setApiError(null);
      queryClient.setQueryData(["school", schoolId, "timetable", res.data.version.id], res);
      if (metaQuery.data) {
        queryClient.setQueryData(["school", schoolId, "timetable-meta", res.data.version.id], metaQuery.data);
      }
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "timetables"] });
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "timetable-published"] });
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "substitutions-summary"] });
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "substitutions-workload"] });
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "config-status"] });
      toast.notify({ title: `Published v${res.data.version.versionNumber}`, tone: "success" });
      navigate(`/app/timetables/${res.data.version.id}`);
    },
    onError: (err) => {
      setPublishOpen(false);
      setApiError(err instanceof ApiClientError ? err : null);
    },
  });

  const cloneMut = useMutation({
    mutationFn: () =>
      version?.status === "SUPERSEDED"
        ? timetableApi.restoreAsDraft(resolvedId, cloneName.trim())
        : timetableApi.duplicate(resolvedId, cloneName.trim()),
    onSuccess: (res) => {
      setCloneOpen(false);
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "timetables"] });
      toast.notify({ title: `Created draft "${res.data.version.name}"`, tone: "success" });
      navigate(`/app/timetables/${res.data.version.id}`);
    },
    onError: (err) => setApiError(err instanceof ApiClientError ? err : null),
  });

  function handleLessonClick(lesson: ScheduledLesson) {
    if (!isDraft) return;
    const key = buildLessonKey(lesson);
    if (lesson.locked) {
      setConflicts([
        {
          code: "LOCKED_LESSON_IMMOVABLE",
          constraintId: "CON-H17",
          teacherId: lesson.teacherId,
          teacherName: null,
          classSectionId: lesson.classSectionId,
          className: null,
          subjectId: lesson.subjectId,
          subjectCode: null,
          subjectName: null,
          dayOfWeek: null,
          dayLabel: null,
          slotId: lesson.startSlotId,
          slotLabel: null,
          message: "Locked lessons are pinned by school policy and cannot be moved or swapped.",
        },
      ]);
      return;
    }
    if (!selectedLessonKey) {
      setConflicts([]);
      setSelectedLessonKey(key);
      return;
    }
    if (selectedLessonKey === key) {
      setSelectedLessonKey(null);
      setConflicts([]);
      return;
    }
    swapMut.mutate({ lessonKeyA: selectedLessonKey, lessonKeyB: key });
  }

  function handleEmptySlotClick(dayId: string, slotId: string) {
    if (!isDraft || !selectedLessonKey) return;
    moveMut.mutate({ lessonKey: selectedLessonKey, targetDayId: dayId, targetStartSlotId: slotId });
  }

  if (publishedMode && versionQuery.isError) {
    return (
      <EmptyState
        icon={<CheckCircle2 className="h-5 w-5" />}
        title="No published timetable yet"
        description="Generate alternatives, optionally refine a draft, and publish an official school timetable."
        action={
          <div className="flex gap-2">
            <Link to="/app/timetables"><Button variant="outline">My timetables</Button></Link>
            <Link to="/app/generate"><Button>Generate timetables</Button></Link>
          </div>
        }
      />
    );
  }

  if (versionQuery.isLoading || !version || !indexed) {
    return (
      <div className="space-y-4">
        <Skeleton className="h-10 w-64" />
        <Skeleton className="h-28 w-full" />
        <Skeleton className="h-96 w-full" />
      </div>
    );
  }

  const workingDayNumbers = indexed.workingDays.map((d) => d.dayOfWeek);
  const entityId =
    mode === "class"
      ? (selectedClassId || sortedClasses[0]?.classSectionId || "")
      : (selectedTeacherId || sortedTeachers[0]?.teacherId || "");

  return (
    <div className={cn("space-y-4", fullscreen && "fixed inset-0 z-40 overflow-auto bg-[var(--ism-bg)] p-4 sm:p-5")}>
      {/* Header */}
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <Link to="/app/timetables" className="inline-flex items-center gap-1 text-[12px] font-medium text-[var(--ism-primary-text)] hover:underline">
            <ArrowLeft className="h-3.5 w-3.5" /> Back to My timetables
          </Link>
          <div className="mt-1 flex flex-wrap items-center gap-2">
            <h1 className="text-[20px] sm:text-[22px] font-semibold tracking-[-0.025em] text-[var(--ism-text)]">
              v{version.versionNumber} · {version.name}
            </h1>
            <Badge tone={version.status === "PUBLISHED" ? "success" : version.status === "DRAFT" ? "brand" : "neutral"}>
              {version.status}
            </Badge>
            {version.stale && (
              <Badge tone="warning">
                <AlertTriangle className="h-3 w-3" /> Settings updated (v{version.snapshotConfigRevision} vs v{version.currentConfigRevision})
              </Badge>
            )}
          </div>
          <p className="mt-1 text-[12.5px] text-[var(--ism-text-secondary)] tabular-nums">
            {formatNumber(version.totalPeriods)} periods · Schedule score <strong>{version.qualityScore ?? "—"}</strong> (lower is better) ·{" "}
            {version.manualEditCount} manual edit{version.manualEditCount === 1 ? "" : "s"} · Edit {version.currentRevisionNo} of {version.maxRevisionNo}
            {moveMut.isPending || swapMut.isPending || undoMut.isPending || redoMut.isPending ? " · Saving…" : " · Saved"}
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          {isDraft && (
            <>
              <Button
                variant="outline"
                size="sm"
                disabled={!version.canUndo || undoMut.isPending || !etag}
                onClick={() => undoMut.mutate()}
              >
                <Undo2 className="h-3.5 w-3.5" /> Undo
              </Button>
              <Button
                variant="outline"
                size="sm"
                disabled={!version.canRedo || redoMut.isPending || !etag}
                onClick={() => redoMut.mutate()}
              >
                <Redo2 className="h-3.5 w-3.5" /> Redo
              </Button>
              <Button
                size="sm"
                disabled={version.stale || publishMut.isPending || !etag}
                onClick={() => setPublishOpen(true)}
                title={version.stale ? "Generate a fresh timetable for current configuration before publishing" : "Publish as official school timetable"}
              >
                <Send className="h-3.5 w-3.5" /> Publish
              </Button>
            </>
          )}
          <Button
            variant="outline"
            size="sm"
            onClick={() => {
              setCloneName(version.status === "SUPERSEDED" ? `Restored from v${version.versionNumber}` : `${version.name} (Copy)`);
              setCloneOpen(true);
            }}
          >
            {version.status === "SUPERSEDED" ? <RotateCcw className="h-3.5 w-3.5" /> : <Copy className="h-3.5 w-3.5" />}
            {version.status === "SUPERSEDED" ? "Restore as draft" : "Duplicate"}
          </Button>
        </div>
      </div>

      {version.stale && (
        <div className="rounded-lg border border-[var(--ism-warning-border)] bg-[var(--ism-warning-bg)] px-4 py-2.5 text-[13px] text-[var(--ism-text)]">
          <strong>School settings updated since v{version.snapshotConfigRevision}:</strong> You can review this timetable safely with its original period layout and names, but publishing requires generating a fresh timetable for current settings (v{version.currentConfigRevision}).
        </div>
      )}

      {apiError && (
        <ErrorPanel
          title={apiError.isStaleVersion ? "Version conflict (412)" : "Action failed"}
          message={apiError.message}
          correlationId={apiError.correlationId}
          onRetry={() => {
            setApiError(null);
            void versionQuery.refetch();
          }}
        />
      )}

      {conflicts.length > 0 && (
        <div role="alert" className="rounded-xl border border-[var(--ism-danger-border)] bg-[var(--ism-danger-bg)] p-4 space-y-1.5">
          <div className="flex items-center justify-between gap-2">
            <span className="text-[13.5px] font-semibold text-[var(--ism-danger)]">
              Edit blocked — scheduling conflict
            </span>
            <button type="button" onClick={() => setConflicts([])} className="text-[var(--ism-text-muted)] hover:text-[var(--ism-text)] cursor-pointer">
              <X className="h-4 w-4" />
            </button>
          </div>
          <ul className="space-y-1 text-[13px] text-[var(--ism-text)]">
            {conflicts.map((c, idx) => (
              <li key={`${c.code}-${idx}`}>
                <Badge tone="danger" className="mr-1.5 font-mono text-[10px]">{c.constraintId}</Badge>
                {c.message}
              </li>
            ))}
          </ul>
        </div>
      )}

      {/* Selected lesson active bar */}
      {isDraft && selectedLessonObj && (
        <div className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-[var(--ism-primary)] bg-[var(--ism-primary-soft)]/50 px-4 py-2.5 text-[13px]">
          <span>
            Selected:{" "}
            <strong>
              {indexed.subjectById.get(selectedLessonObj.subjectId)?.name ?? "Subject"} (
              {indexed.subjectById.get(selectedLessonObj.subjectId)?.code ?? ""}) ·{" "}
              {indexed.classById.get(selectedLessonObj.classSectionId)?.displayName ?? "Class"}
            </strong>
            {" · "}
            {indexed.teacherById.get(selectedLessonObj.teacherId)?.displayName ?? ""}
            {selectedLessonObj.durationPeriods === 2 ? " · Double block (2P)" : " · Single"} — tap or drop on a highlighted slot to move, or tap another lesson to swap.
          </span>
          <div className="flex items-center gap-2">
            {hasRoomData && (
              <Button variant="outline" size="sm" onClick={() => void openRoomModal()}>
                <Building2 className="h-3.5 w-3.5" /> Change room
              </Button>
            )}
            <Button variant="outline" size="sm" onClick={() => setSuggestionsOpen((v) => !v)}>
              <Sparkles className="h-3.5 w-3.5" /> {suggestionsOpen ? "Hide tips" : "Show tips"}
            </Button>
            <Button variant="outline" size="sm" onClick={() => setSelectedLessonKey(null)}>
              <X className="h-3.5 w-3.5" /> Cancel
            </Button>
          </div>
        </div>
      )}

      <div className={cn("grid gap-4", isDraft && selectedLessonKey && suggestionsOpen ? "xl:grid-cols-[1fr_290px]" : "grid-cols-1")}>
        <Card className="p-4 sm:p-5 space-y-4 min-w-0">
          {/* Toolbar */}
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div className="flex flex-wrap gap-1 rounded-lg bg-[var(--ism-surface-muted)] p-1">
              {[
                { id: "class" as const, label: "Class view" },
                { id: "teacher" as const, label: "Teacher view" },
                { id: "all-classes" as const, label: "All classes" },
                { id: "all-teachers" as const, label: "All teachers" },
                { id: "analytics" as const, label: "Analytics" },
                { id: "revisions" as const, label: "Edit history" },
              ].map((t) => (
                <button
                  key={t.id}
                  type="button"
                  onClick={() => setMode(t.id)}
                  className={cn(
                    "rounded-md px-2.5 py-1.5 text-[12.5px] font-medium cursor-pointer",
                    mode === t.id
                      ? "bg-[var(--ism-surface)] text-[var(--ism-primary-text)] shadow-[var(--ism-shadow-xs)]"
                      : "text-[var(--ism-text-secondary)] hover:text-[var(--ism-text)]"
                  )}
                >
                  {t.label}
                </button>
              ))}
            </div>

            <div className="flex flex-wrap items-center gap-2">
              {mode === "class" && meta && (
                <select
                  aria-label="Select class"
                  value={selectedClassId}
                  onChange={(e) => setSelectedClassId(e.target.value)}
                  className="h-8 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5 text-[12.5px]"
                >
                  {sortedClasses.map((c) => (
                    <option key={c.classSectionId} value={c.classSectionId}>{c.displayName}</option>
                  ))}
                </select>
              )}
              {mode === "teacher" && meta && (
                <select
                  aria-label="Select teacher"
                  value={selectedTeacherId}
                  onChange={(e) => setSelectedTeacherId(e.target.value)}
                  className="h-8 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5 text-[12.5px]"
                >
                  {sortedTeachers.map((t) => (
                    <option key={t.teacherId} value={t.teacherId}>
                      {t.displayName} ({t.teacherCode}){t.principalProfile ? " — Principal" : ""}
                    </option>
                  ))}
                </select>
              )}
              {(mode === "class" || mode === "teacher") && (
                <div className="inline-flex rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/60 p-0.5 lg:hidden">
                  <button
                    type="button"
                    aria-pressed={mobileView === "day"}
                    onClick={() => setMobileView("day")}
                    className={cn(
                      "rounded-md px-2 py-1 text-[11.5px] font-medium cursor-pointer",
                      mobileView === "day" ? "bg-[var(--ism-surface)] text-[var(--ism-primary-text)] shadow-[var(--ism-shadow-xs)]" : "text-[var(--ism-text-secondary)]"
                    )}
                  >
                    Day view
                  </button>
                  <button
                    type="button"
                    aria-pressed={mobileView === "week"}
                    onClick={() => setMobileView("week")}
                    className={cn(
                      "rounded-md px-2 py-1 text-[11.5px] font-medium cursor-pointer",
                      mobileView === "week" ? "bg-[var(--ism-surface)] text-[var(--ism-primary-text)] shadow-[var(--ism-shadow-xs)]" : "text-[var(--ism-text-secondary)]"
                    )}
                  >
                    Week grid
                  </button>
                </div>
              )}
              {(mode === "class" || mode === "teacher" || mode === "all-classes" || mode === "all-teachers") && (
                <>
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
                  <Button
                    variant="outline"
                    size="sm"
                    onClick={() => setFullscreen((v) => !v)}
                    aria-label={fullscreen ? "Exit fullscreen" : "Enter fullscreen"}
                    title={fullscreen ? "Exit fullscreen" : "Fullscreen workspace"}
                  >
                    {fullscreen ? <Minimize2 className="h-3.5 w-3.5" /> : <Maximize2 className="h-3.5 w-3.5" />}
                    <span className="hidden sm:inline">{fullscreen ? "Exit" : "Fullscreen"}</span>
                  </Button>
                </>
              )}
            </div>
          </div>

          {mode === "class" || mode === "teacher" ? (
            <>
              {/* Mobile Touch-Friendly Day View (< lg) */}
              {mobileView === "day" && indexed.workingDays.length > 0 && (() => {
                const safeIdx = Math.min(mobileDayIdx, indexed.workingDays.length - 1);
                const activeDay = indexed.workingDays[safeIdx];
                return (
                  <div className="space-y-2.5 lg:hidden">
                    <div className="flex gap-1 overflow-x-auto rounded-lg bg-[var(--ism-surface-muted)] p-1" role="tablist" aria-label="Select weekday">
                      {indexed.workingDays.map((d, idx) => (
                        <button
                          key={d.dayId}
                          type="button"
                          role="tab"
                          aria-selected={safeIdx === idx}
                          onClick={() => setMobileDayIdx(idx)}
                          className={cn(
                            "flex-1 min-w-[46px] rounded-md px-2 py-1.5 text-[12.5px] font-medium cursor-pointer whitespace-nowrap",
                            safeIdx === idx
                              ? "bg-[var(--ism-surface)] text-[var(--ism-primary-text)] shadow-[var(--ism-shadow-xs)]"
                              : "text-[var(--ism-text-secondary)]"
                          )}
                        >
                          {DAY_SHORT[d.dayOfWeek] ?? `D${d.dayOfWeek}`}
                        </button>
                      ))}
                    </div>
                    <div className="space-y-2">
                      {indexed.unifiedRows.map((row) => {
                        if (row.kind === "separator") {
                          const brk = indexed.sepBreakByRowDay.get(row.rowId)?.get(activeDay.dayId);
                          if (!brk) return null; // Never show Lunch on a day without Lunch (e.g. Friday)!
                          return (
                            <div key={row.rowId} className="flex items-center justify-center gap-1.5 rounded-lg bg-[var(--ism-surface-muted)] py-1.5 text-[12px] font-medium text-[var(--ism-text-secondary)]">
                              <Coffee className="h-3.5 w-3.5" /> {brk.label} · {brk.startTime.slice(0, 5)}–{brk.endTime.slice(0, 5)}
                            </div>
                          );
                        }
                        const tSeq = Number(row.rowId.replace("tseq-", ""));
                        const slot = indexed.slotByDayTeachingSeq.get(`${activeDay.dayId}:${tSeq}`);
                        if (!slot || slot.slotType !== "TEACHING") {
                          return (
                            <div key={row.rowId} className="grid grid-cols-[62px_1fr] gap-2">
                              <div className="flex flex-col items-center justify-center rounded-lg bg-[var(--ism-surface-muted)]/60 py-2 text-[12px] font-semibold tabular-nums">{row.label}</div>
                              <div className="ism-closed-hatch flex min-h-[52px] items-center justify-center rounded-lg text-[12px] text-[var(--ism-text-muted)]">No period</div>
                            </div>
                          );
                        }
                        const slotStart = slot.startTime.slice(0, 5);
                        const lesson =
                          mode === "class"
                            ? indexed.classSlotLesson.get(`${entityId}:${slot.slotId}`)
                            : indexed.teacherSlotLesson.get(`${entityId}:${slot.slotId}`);
                        if (lesson) {
                          const key = buildLessonKey(lesson);
                          const isSelected = selectedLessonKey === key;
                          const swapSug = suggestedSwapKeys.get(key);
                          const subj = indexed.subjectById.get(lesson.subjectId);
                          const sec =
                            mode === "class"
                              ? indexed.teacherById.get(lesson.teacherId)?.displayName ?? ""
                              : indexed.classById.get(lesson.classSectionId)?.displayName ?? "";
                          return (
                            <div key={row.rowId} className="grid grid-cols-[62px_1fr] gap-2">
                              <div className="flex flex-col items-center justify-center rounded-lg bg-[var(--ism-surface-muted)]/60 py-2 text-center tabular-nums">
                                <span className="text-[12px] font-semibold">{row.label}</span>
                                <span className="text-[9.5px] text-[var(--ism-text-muted)]">{slotStart}</span>
                              </div>
                              <button
                                type="button"
                                aria-pressed={isSelected}
                                onClick={() => handleLessonClick(lesson)}
                                style={{ "--lesson-color": subj?.colorHex ?? "#2563EB" } as React.CSSProperties}
                                className={cn(
                                  "ism-lesson-card flex min-h-[56px] w-full flex-col items-start justify-center rounded-lg pl-3.5 pr-9 text-left cursor-pointer",
                                  isSelected && "ring-2 ring-[var(--ism-primary)]",
                                  swapSug && "ring-2 ring-[var(--ism-success)]",
                                  lesson.durationPeriods === 2 && "border-l-[4px]"
                                )}
                              >
                                <span className="text-[13.5px] font-semibold leading-tight">
                                  {subj?.name ?? subj?.code}
                                  {subj?.code && subj.name && subj.name.toLowerCase() !== subj.code.toLowerCase() && (
                                    <span className="ml-1.5 text-[11px] font-medium text-[var(--ism-text-muted)]">{subj.code}</span>
                                  )}
                                </span>
                                <span className="mt-0.5 text-[12px] text-[var(--ism-text-secondary)]">
                                  {sec}{lesson.durationPeriods === 2 ? " · Double (2P)" : ""}
                                  {lesson.roomId && (
                                    <span className="ml-1.5 rounded bg-[var(--ism-surface-muted)] px-1 py-0.5 font-mono text-[10px] font-semibold text-[var(--ism-text)]">
                                      {roomCodeById.get(lesson.roomId) ?? "RM"}
                                    </span>
                                  )}
                                </span>
                                {lesson.locked && (
                                  <LockKeyhole className="absolute right-2.5 top-1/2 -translate-y-1/2 h-3.5 w-3.5 opacity-90" aria-label="Locked lesson" />
                                )}
                              </button>
                            </div>
                          );
                        }
                        const unavail =
                          mode === "class"
                            ? indexed.classUnavail.get(entityId)?.has(slot.slotId)
                            : indexed.teacherHardBlocked.get(entityId)?.has(slot.slotId) ||
                              indexed.teacherAdminFree.get(entityId)?.has(slot.slotId);
                        const moveSug = suggestedMoveSlots.get(slot.slotId);
                        return (
                          <div key={row.rowId} className="grid grid-cols-[62px_1fr] gap-2">
                            <div className="flex flex-col items-center justify-center rounded-lg bg-[var(--ism-surface-muted)]/60 py-2 text-[12px] font-semibold tabular-nums">{row.label}</div>
                            <button
                              type="button"
                              disabled={!isDraft || !selectedLessonKey}
                              onClick={() => handleEmptySlotClick(activeDay.dayId, slot.slotId)}
                              className={cn(
                                "flex min-h-[52px] w-full items-center justify-center rounded-lg border border-dashed text-[12.5px]",
                                moveSug
                                  ? "border-[var(--ism-success)] bg-[var(--ism-success-bg)] text-[var(--ism-success)] font-medium cursor-pointer"
                                  : unavail
                                    ? "border-[var(--ism-warning-border)] bg-[var(--ism-warning-bg)] text-[var(--ism-warning)]"
                                    : "border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/40 text-[var(--ism-text-muted)]"
                              )}
                            >
                              {moveSug ? `Move here${moveSug.qualityDelta != null ? ` (${moveSug.qualityDelta >= 0 ? "+" : ""}${moveSug.qualityDelta})` : ""}` : unavail ? "Unavailable" : mode === "teacher" ? "Free period" : "Empty"}
                            </button>
                          </div>
                        );
                      })}
                    </div>
                  </div>
                );
              })()}

              {/* Full Week Grid (always on lg+, opt-in on mobile) */}
              <div className={cn("ism-tt-scroll max-h-[calc(100vh-220px)] overflow-auto rounded-md border border-[var(--ism-border)]", mobileView === "day" && "hidden lg:block")}>
                <table className="w-full min-w-[700px] table-fixed border-separate border-spacing-[4px]">
                  <thead>
                    <tr>
                      <th className="w-[74px] py-1.5 text-center text-[11px] font-semibold uppercase text-[var(--ism-text-muted)]">
                        Period
                      </th>
                      {indexed.workingDays.map((d) => (
                        <th key={d.dayId} className="py-1.5 text-center text-[12.5px] font-semibold text-[var(--ism-text-secondary)]">
                          {DAY_NAMES[d.dayOfWeek] ?? `Day ${d.dayOfWeek}`}
                        </th>
                      ))}
                    </tr>
                  </thead>
                  <tbody>
                    {indexed.unifiedRows.map((row) => {
                      if (row.kind === "separator") {
                        const dayBreaks = indexed.workingDays.map((d) =>
                          indexed.sepBreakByRowDay.get(row.rowId)?.get(d.dayId)
                        );
                        const allSameBreak =
                          dayBreaks.length > 0 &&
                          dayBreaks.every(
                            (b) =>
                              b != null &&
                              b.label === dayBreaks[0]?.label &&
                              b.startTime === dayBreaks[0]?.startTime &&
                              b.endTime === dayBreaks[0]?.endTime
                          );
                        if (allSameBreak) {
                          return (
                            <tr key={row.rowId}>
                              <td colSpan={indexed.workingDays.length + 1} className="rounded-md bg-[var(--ism-surface-muted)] py-1 text-center text-[11.5px] font-medium text-[var(--ism-text-secondary)]">
                                <Coffee className="mr-1 inline h-3 w-3" /> {row.label} · {row.timeRange}
                              </td>
                            </tr>
                          );
                        }
                        return (
                          <tr key={row.rowId}>
                            <th scope="row" className="text-center text-[10px] font-semibold text-[var(--ism-text-muted)]">
                              {row.label}
                            </th>
                            {indexed.workingDays.map((d, di) => {
                              const b = dayBreaks[di];
                              return (
                                <td key={d.dayId}>
                                  {b ? (
                                    <div className="flex min-h-[28px] items-center justify-center gap-1 rounded-md bg-[var(--ism-surface-muted)] px-1 text-[10px] font-medium text-[var(--ism-text-secondary)] tabular-nums">
                                      <Coffee className="h-3 w-3 shrink-0" /> {b.startTime.slice(0, 5)}–{b.endTime.slice(0, 5)}
                                    </div>
                                  ) : (
                                    <div className="ism-closed-hatch flex min-h-[28px] items-center justify-center rounded-md text-[10px] text-[var(--ism-text-muted)]">
                                      No break
                                    </div>
                                  )}
                                </td>
                              );
                            })}
                          </tr>
                        );
                      }
                      const tSeq = Number(row.rowId.replace("tseq-", ""));
                      return (
                        <tr key={row.rowId}>
                          <th scope="row" className="text-center text-[11.5px] font-semibold text-[var(--ism-text-secondary)] tabular-nums">
                            {row.label}
                            {!compact && (
                              <span className="block text-[9.5px] font-normal text-[var(--ism-text-muted)]">
                                {row.variesByDay ? "By day" : row.timeRange}
                              </span>
                            )}
                          </th>
                          {indexed.workingDays.map((d) => {
                            const slot = indexed.slotByDayTeachingSeq.get(`${d.dayId}:${tSeq}`);
                            if (!slot || slot.slotType !== "TEACHING") {
                              return (
                                <td key={d.dayId}>
                                  <div className={cn("ism-closed-hatch flex items-center justify-center rounded-[7px] text-[11px] text-[var(--ism-text-muted)]", compact ? "h-[36px]" : "h-[58px]")}>
                                    —
                                  </div>
                                </td>
                              );
                            }
                            const lesson =
                              mode === "class"
                                ? indexed.classSlotLesson.get(`${entityId}:${slot.slotId}`)
                                : indexed.teacherSlotLesson.get(`${entityId}:${slot.slotId}`);
                            if (lesson) {
                              const key = buildLessonKey(lesson);
                              const isSelected = selectedLessonKey === key;
                              const swapSug = suggestedSwapKeys.get(key);
                              const subj = indexed.subjectById.get(lesson.subjectId);
                              const teacherObj = indexed.teacherById.get(lesson.teacherId);
                              const sec =
                                mode === "class"
                                  ? formatTeacherLabel(teacherObj?.displayName, teacherObj?.teacherCode, teacherDisplayMode)
                                  : indexed.classById.get(lesson.classSectionId)?.displayName ?? "";
                              const codeLabel = subj?.code || subj?.name || "—";
                              const displayTitle = compact ? codeLabel : (subj?.name ?? codeLabel);
                              return (
                                <td key={d.dayId}>
                                  <button
                                    type="button"
                                    aria-pressed={isSelected}
                                    aria-label={`${subj?.name ?? subj?.code} ${sec} on ${DAY_NAMES[d.dayOfWeek] ?? d.dayOfWeek} ${row.label}${lesson.locked ? " locked" : ""}`}
                                    draggable={isDraft && !lesson.locked}
                                    onDragStart={() => {
                                      if (!isDraft || lesson.locked) return;
                                      setDragKey(key);
                                      setSelectedLessonKey(key);
                                    }}
                                    onDragOver={(e) => {
                                      if (isDraft && dragKey && dragKey !== key && !lesson.locked) e.preventDefault();
                                    }}
                                    onDrop={() => {
                                      if (isDraft && dragKey && dragKey !== key && !lesson.locked) {
                                        swapMut.mutate({ lessonKeyA: dragKey, lessonKeyB: key });
                                        setDragKey(null);
                                      }
                                    }}
                                    onClick={() => handleLessonClick(lesson)}
                                    style={{ "--lesson-color": subj?.colorHex ?? "#2563EB" } as React.CSSProperties}
                                    className={cn(
                                      "ism-lesson-card flex w-full flex-col items-start justify-center rounded-[7px] pl-3 pr-2 text-left transition-all",
                                      isDraft && !lesson.locked ? "cursor-pointer" : "cursor-default",
                                      compact ? "min-h-[38px] py-1" : "min-h-[62px] py-2",
                                      isSelected && "ring-2 ring-[var(--ism-primary)] scale-[1.01]",
                                      swapSug && "ring-2 ring-[var(--ism-success)]",
                                      lesson.durationPeriods === 2 && "ring-1 ring-inset ring-[var(--lesson-color)]/45"
                                    )}
                                    title={`${subj?.name ?? ""} (${codeLabel}) · ${sec} · ${row.timeRange}${lesson.durationPeriods === 2 ? " · Double block" : ""}${lesson.locked ? " · Locked" : ""}${swapSug && swapSug.qualityDelta != null ? ` · Swap change ${swapSug.qualityDelta}` : ""}`}
                                  >
                                    <span className="flex w-full items-start gap-1 pr-4">
                                      <span className="break-words text-[12.5px] font-bold leading-snug">
                                        {displayTitle}
                                      </span>
                                      {lesson.durationPeriods === 2 && !compact && (
                                        <span className="shrink-0 rounded bg-[var(--ism-primary-soft)] px-1 py-0 text-[9.5px] font-bold tracking-tight text-[var(--ism-primary-text)]">
                                          Double
                                        </span>
                                      )}
                                    </span>
                                    {!compact && (
                                      <span className="mt-0.5 flex w-full flex-wrap items-center gap-1 whitespace-normal break-words text-[11px] text-[var(--ism-text-secondary)] leading-snug">
                                        <span className="break-words">{sec}</span>
                                        {lesson.roomId && (
                                          <span className="shrink-0 rounded bg-[var(--ism-surface-muted)] px-1 font-mono text-[9.5px] font-semibold text-[var(--ism-text)]">
                                            {roomCodeById.get(lesson.roomId) ?? "RM"}
                                          </span>
                                        )}
                                      </span>
                                    )}
                                    {lesson.locked && (
                                      <LockKeyhole className="absolute right-2 top-2 h-3.5 w-3.5 opacity-90" aria-label="Locked lesson" />
                                    )}
                                  </button>
                                </td>
                              );
                            }

                            const unavail =
                              mode === "class"
                                ? indexed.classUnavail.get(entityId)?.has(slot.slotId)
                                : indexed.teacherHardBlocked.get(entityId)?.has(slot.slotId) ||
                                  indexed.teacherAdminFree.get(entityId)?.has(slot.slotId);
                            const moveSug = suggestedMoveSlots.get(slot.slotId);

                            return (
                              <td key={d.dayId}>
                                <button
                                  type="button"
                                  aria-label={`${moveSug ? "Legal destination: " : ""}${DAY_NAMES[d.dayOfWeek] ?? d.dayOfWeek} ${row.label} ${unavail ? "unavailable" : mode === "teacher" ? "free" : "unused"}`}
                                  disabled={!isDraft || !selectedLessonKey}
                                  onDragOver={(e) => {
                                    if (isDraft && dragKey) e.preventDefault();
                                  }}
                                  onDrop={() => {
                                    if (isDraft && dragKey) {
                                      moveMut.mutate({ lessonKey: dragKey, targetDayId: d.dayId, targetStartSlotId: slot.slotId });
                                      setDragKey(null);
                                    }
                                  }}
                                  onClick={() => handleEmptySlotClick(d.dayId, slot.slotId)}
                                  className={cn(
                                    "flex w-full items-center justify-center rounded-[7px] border border-dashed text-[11px] transition-colors",
                                    compact ? "h-[36px]" : "h-[58px]",
                                    moveSug
                                      ? "border-[var(--ism-success)] bg-[var(--ism-success-bg)] text-[var(--ism-success)] font-medium cursor-pointer"
                                      : unavail
                                        ? "border-[var(--ism-warning-border)] bg-[var(--ism-warning-bg)] text-[var(--ism-warning)]"
                                        : "border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/40 text-[var(--ism-text-muted)]",
                                    isDraft && selectedLessonKey && !moveSug && "hover:border-[var(--ism-primary)] cursor-pointer"
                                  )}
                                >
                                  {moveSug
                                    ? `Move${moveSug.qualityDelta != null ? ` (${moveSug.qualityDelta >= 0 ? "+" : ""}${moveSug.qualityDelta})` : ""}`
                                    : unavail
                                      ? "Unavailable"
                                      : mode === "teacher"
                                        ? "Free"
                                        : "Empty"}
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
            </>
          ) : mode === "all-classes" ? (
            <ConsolidatedTimetableMatrix
              indexed={indexed}
              mode="classes"
              compact={compact}
              teacherDisplayMode={teacherDisplayMode}
              onSelectEntity={(id) => { setSelectedClassId(id); setMode("class"); }}
            />
          ) : mode === "all-teachers" ? (
            <ConsolidatedTimetableMatrix
              indexed={indexed}
              mode="teachers"
              compact={compact}
              teacherDisplayMode={teacherDisplayMode}
              onSelectEntity={(id) => { setSelectedTeacherId(id); setMode("teacher"); }}
            />
          ) : mode === "analytics" && analytics ? (
            <ScheduleAnalyticsPanel
              analytics={analytics}
              workingDayNumbers={workingDayNumbers}
              classClashCount={indexed.classClashCount}
              teacherClashCount={indexed.teacherClashCount}
            />
          ) : mode === "revisions" ? (
            <div className="space-y-2.5">
              <div className="flex items-center gap-2 text-[14px] font-semibold text-[var(--ism-text)]">
                <History className="h-4 w-4" /> Edit &amp; revision audit trail
              </div>
              <div className="divide-y divide-[var(--ism-border)]">
                {(revisionsQuery.data?.items ?? []).map((r) => (
                  <div key={r.id} className={cn("py-2.5 flex flex-wrap items-center justify-between gap-2 text-[12.5px]", !r.activeBranch && "opacity-55")}>
                    <div>
                      <Badge tone={r.revisionNo === version.currentRevisionNo ? "brand" : "neutral"} className="mr-1.5">
                        r{r.revisionNo} · {r.actionType}
                      </Badge>
                      {!r.activeBranch && <Badge tone="warning" className="mr-1.5">Superseded branch</Badge>}
                      <span className="font-medium text-[var(--ism-text)]">{r.summaryMessage}</span>
                      <span className="block text-[11px] text-[var(--ism-text-muted)]">
                        {r.actorName} · {new Date(r.createdAt).toLocaleString()}
                      </span>
                    </div>
                    <span className="tabular-nums text-[var(--ism-text-secondary)]">
                      Penalty {r.qualityScore ?? "—"}
                      {r.qualityDelta != null && r.qualityDelta !== 0 ? ` (${r.qualityDelta > 0 ? "+" : ""}${r.qualityDelta})` : ""}
                    </span>
                  </div>
                ))}
              </div>
            </div>
          ) : null}
        </Card>

        {/* Smart Move & Swap Suggestions Panel (collapsible!) */}
        {isDraft && selectedLessonKey && suggestionsOpen && (
          <Card className="p-4 h-fit max-h-[680px] overflow-y-auto space-y-3">
            <div className="flex items-center justify-between gap-2">
              <div className="flex items-center gap-1.5">
                <Sparkles className="h-4 w-4 text-[var(--ism-primary-text)]" />
                <h2 className="text-[14.5px] font-semibold text-[var(--ism-text)]">Smart suggestions</h2>
              </div>
              <button
                type="button"
                aria-label="Collapse smart suggestions"
                onClick={() => setSuggestionsOpen(false)}
                className="rounded-md p-1 text-[var(--ism-text-muted)] hover:bg-[var(--ism-surface-muted)] hover:text-[var(--ism-text)] cursor-pointer"
              >
                <X className="h-3.5 w-3.5" />
              </button>
            </div>
            <p className="text-[11.5px] text-[var(--ism-text-secondary)]">
              Conflict-free moves and swaps ranked by balance improvement (negative numbers improve the week).
            </p>
            {suggestionsQuery.isLoading ? (
              <div className="space-y-2">{[1, 2, 3].map((i) => <Skeleton key={i} className="h-12 w-full" />)}</div>
            ) : (suggestionsQuery.data ?? []).length === 0 ? (
              <p className="text-[12.5px] text-[var(--ism-text-muted)]">No conflict-free moves or swaps found for this lesson.</p>
            ) : (
              <div className="space-y-2">
                {(suggestionsQuery.data ?? []).map((sug, idx) => (
                  <button
                    key={`${sug.kind}-${sug.targetStartSlotId}-${idx}`}
                    type="button"
                    onClick={() => {
                      if (sug.kind === "MOVE") {
                        moveMut.mutate({ lessonKey: selectedLessonKey, targetDayId: sug.targetDayId, targetStartSlotId: sug.targetStartSlotId });
                      } else if (sug.targetLessonKey) {
                        swapMut.mutate({ lessonKeyA: selectedLessonKey, lessonKeyB: sug.targetLessonKey });
                      }
                    }}
                    className="w-full rounded-lg border border-[var(--ism-border)] p-2.5 text-left hover:border-[var(--ism-primary)] cursor-pointer transition-colors"
                  >
                    <div className="flex items-center justify-between gap-2 text-[12px]">
                      <Badge tone={sug.kind === "MOVE" ? "success" : "brand"}>{sug.kind}</Badge>
                      <span className={cn("font-semibold tabular-nums", (sug.qualityDelta ?? 0) < 0 ? "text-[var(--ism-success)]" : (sug.qualityDelta ?? 0) > 0 ? "text-[var(--ism-warning)]" : "text-[var(--ism-text-secondary)]")}>
                        Δ {sug.qualityDelta != null ? `${sug.qualityDelta > 0 ? "+" : ""}${sug.qualityDelta}` : "0"}
                      </span>
                    </div>
                    <p className="mt-1 text-[12.5px] font-medium text-[var(--ism-text)]">
                      {DAY_SHORT[sug.targetDayOfWeek] ?? sug.targetDayLabel} · {sug.targetStartSlotLabel}
                    </p>
                    {sug.swapPartnerSummary && (
                      <p className="text-[11px] text-[var(--ism-text-secondary)] truncate">Swap w/ {sug.swapPartnerSummary}</p>
                    )}
                  </button>
                ))}
              </div>
            )}
          </Card>
        )}
      </div>

      {/* Publish Confirmation Dialog */}
      <Dialog
        open={publishOpen}
        onClose={() => setPublishOpen(false)}
        title="Publish official school timetable?"
        description="Publishes this timetable as the official active version for this academic year. All scheduling rules are re-checked before publishing."
      >
        <form
          className="space-y-4"
          onSubmit={(e) => {
            e.preventDefault();
            publishMut.mutate();
          }}
        >
          <Field label="Release note (optional)" htmlFor="pub-note">
            <Input
              id="pub-note"
              value={publishNote}
              onChange={(e) => setPublishNote(e.target.value)}
              maxLength={400}
              placeholder="e.g. Term 1 final release"
            />
          </Field>
          <div className="flex justify-end gap-2">
            <Button type="button" variant="outline" onClick={() => setPublishOpen(false)}>Cancel</Button>
            <Button type="submit" disabled={publishMut.isPending}>
              {publishMut.isPending ? "Publishing…" : "Confirm publish"}
            </Button>
          </div>
        </form>
      </Dialog>

      {/* Reassign Room Dialog */}
      <Dialog
        open={roomModalOpen && Boolean(selectedLessonObj)}
        onClose={() => setRoomModalOpen(false)}
        title="Change room"
        description="Select a free compatible room or choose any active room to validate constraints."
      >
        {loadingRooms ? (
          <p className="py-4 text-[13px] text-[var(--ism-text-muted)]">Checking available rooms…</p>
        ) : (
          <div className="space-y-2 max-h-80 overflow-y-auto">
            {availableRooms.map((r) => (
              <button
                key={r.roomId}
                type="button"
                onClick={() => selectedLessonKey && roomChangeMut.mutate({ lessonKey: selectedLessonKey, targetRoomId: r.roomId })}
                className="flex w-full items-center justify-between gap-2 rounded-lg border border-[var(--ism-border)] p-3 text-left hover:border-[var(--ism-primary)]"
              >
                <div>
                  <p className="text-[13px] font-semibold text-[var(--ism-text)]">
                    <span className="font-mono mr-1.5">{r.roomCode}</span>{r.displayName}
                  </p>
                  <p className="text-[11.5px] text-[var(--ism-text-secondary)]">
                    {ROOM_CATEGORY_LABELS[r.category]} · {r.building} {r.floorLabel} · Cap {r.capacity}
                  </p>
                </div>
                <Badge tone="success">Free</Badge>
              </button>
            ))}
            {availableRooms.length === 0 && (
              <p className="py-3 text-[13px] text-[var(--ism-text-muted)]">No free rooms found for this period.</p>
            )}
          </div>
        )}
      </Dialog>

      {/* Duplicate / Restore Dialog */}
      <Dialog
        open={cloneOpen}
        onClose={() => setCloneOpen(false)}
        title={version.status === "SUPERSEDED" ? "Restore as new draft" : "Duplicate as new draft"}
      >
        <form
          className="space-y-4"
          onSubmit={(e) => {
            e.preventDefault();
            cloneMut.mutate();
          }}
        >
          <Field label="New draft name" htmlFor="ed-clone-name" required>
            <Input id="ed-clone-name" value={cloneName} onChange={(e) => setCloneName(e.target.value)} required minLength={2} maxLength={120} />
          </Field>
          <div className="flex justify-end gap-2">
            <Button type="button" variant="outline" onClick={() => setCloneOpen(false)}>Cancel</Button>
            <Button type="submit" disabled={cloneMut.isPending}>Create draft</Button>
          </div>
        </form>
      </Dialog>
    </div>
  );
}
