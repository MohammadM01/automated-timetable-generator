import { useEffect, useMemo, useRef, useState } from "react";
import { Link, useOutletContext } from "react-router-dom";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  AlertCircle,
  ArrowDown,
  ArrowUp,
  CalendarClock,
  Copy,
  Lock,
  Plus,
  RefreshCw,
  Save,
  Trash2,
  Undo2,
  Wand2,
} from "lucide-react";
import { Badge, Card, Skeleton } from "../../components/ui/Card";
import { Button } from "../../components/ui/Button";
import { Dialog } from "../../components/ui/Dialog";
import { Field, Input } from "../../components/ui/Input";
import { EmptyState, ErrorPanel, useToast } from "../../components/ui/Feedback";
import { ApiClientError } from "../../lib/api/client";
import { cn } from "../../lib/utilities/cn";
import { useAuth } from "../auth/AuthProvider";
import { ExcelActionsBar } from "../import/ExcelActionsBar";
import type { AppShellContext } from "../../app/layouts/AppShell";
import type { CalendarTimeSlotDto, SlotType, WorkingDayLayoutDto } from "../../types/api";
import { calendarApi } from "./calendarApi";
import { schoolApi } from "../school/schoolApi";
import {
  DAY_NAMES,
  SLOT_TYPE_OPTIONS,
  copyDayLayout,
  generateDraftCalendar,
  minutesToTime,
  normalizeDaySlots,
  summarizeCalendar,
  timeToMinutes,
  validateCalendarDraft,
  type QuickSetupConfig,
} from "./calendarHelpers";

function emptyWeek(): WorkingDayLayoutDto[] {
  return [1, 2, 3, 4, 5, 6, 7].map((dow) => ({
    dayOfWeek: dow,
    isWorkingDay: false,
    teachingPeriodCount: 0,
    slots: [],
  }));
}

function defaultQuickConfig(): QuickSetupConfig {
  return {
    workingDays: [1, 2, 3, 4, 5, 6],
    startTime: "08:00",
    periodDurationMinutes: 40,
    periodsByDay: { 1: 9, 2: 9, 3: 9, 4: 9, 5: 5, 6: 9, 7: 0 },
    includeAssembly: false,
    assemblyMinutes: 15,
    recessAfterPeriod: 3,
    recessMinutes: 15,
    lunchAfterPeriod: 6,
    lunchMinutes: 30,
  };
}

function quickSetupError(cfg: QuickSetupConfig): string | null {
  const valid = (n: number, min: number, max: number) => Number.isInteger(n) && n >= min && n <= max;
  if (!cfg.workingDays.length) return "Select at least one working day.";
  const start = timeToMinutes(cfg.startTime);
  if (start === null) return "Enter a valid start time.";
  if (!valid(cfg.periodDurationMinutes, 20, 90)) return "Enter 20 to 90 whole minutes per period.";
  if (!valid(cfg.recessAfterPeriod ?? 0, 0, 12) || !valid(cfg.lunchAfterPeriod ?? 0, 0, 12))
    return "Choose a whole period number from 0 to 12 for each break.";
  if (cfg.recessAfterPeriod && !valid(cfg.recessMinutes, 5, 60)) return "Enter 5 to 60 whole minutes for recess.";
  if (cfg.lunchAfterPeriod && !valid(cfg.lunchMinutes, 10, 90)) return "Enter 10 to 90 whole minutes for lunch.";
  const counts = cfg.workingDays.map(day => cfg.periodsByDay[day] ?? 0);
  if (counts.some(n => !valid(n, 1, 18))) return "Enter 1 to 18 whole periods for each working day.";
  const longest = Math.max(...counts);
  if ((cfg.recessAfterPeriod ?? 0) >= longest || (cfg.lunchAfterPeriod ?? 0) >= longest)
    return "Place each break before the last period of at least one day, or use 0 to omit it.";
  const end = start + longest * cfg.periodDurationMinutes +
    (cfg.includeAssembly ? cfg.assemblyMinutes : 0) +
    (cfg.recessAfterPeriod ? cfg.recessMinutes : 0) + (cfg.lunchAfterPeriod ? cfg.lunchMinutes : 0);
  return end >= 1440 ? "The school day must end before midnight." : null;
}

export default function CalendarPage() {
  const { user } = useAuth();
  const schoolId = user?.membership.schoolId ?? "";
  const { selectedYearId, setSelectedYearId, years, setYears } = useOutletContext<AppShellContext>();
  const queryClient = useQueryClient();
  const { notify } = useToast();

  // Ensure academic years are loaded even when navigating directly to /app/calendar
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

  const selectedYear = (yearsQuery.data ?? years).find((y) => y.id === selectedYearId) ?? null;
  const isArchived = selectedYear?.status === "ARCHIVED";

  const calendarQuery = useQuery({
    queryKey: ["school", schoolId, "year", selectedYearId, "calendar"],
    queryFn: ({ signal }) => calendarApi.getCalendar(selectedYearId!, signal),
    enabled: Boolean(schoolId && selectedYearId),
  });

  const [draftDays, setDraftDays] = useState<WorkingDayLayoutDto[]>(emptyWeek);
  const [etag, setEtag] = useState<string | null>(null);
  const [dirty, setDirty] = useState(false);
  const [activeDow, setActiveDow] = useState<number>(1);
  const [saveError, setSaveError] = useState<ApiClientError | null>(null);
  const [quickOpen, setQuickOpen] = useState(false);
  const [quickCfg, setQuickCfg] = useState<QuickSetupConfig>(defaultQuickConfig);
  const [copyOpen, setCopyOpen] = useState(false);
  const [copyTargets, setCopyTargets] = useState<number[]>([]);

  // Reset local editor only when switching from one academic year to a different year
  const prevYearIdRef = useRef<string | null>(selectedYearId);
  useEffect(() => {
    if (prevYearIdRef.current !== null && prevYearIdRef.current !== selectedYearId) {
      setDirty(false);
      setSaveError(null);
    }
    prevYearIdRef.current = selectedYearId;
  }, [selectedYearId]);

  // Hydrate draft from server when clean
  useEffect(() => {
    if (calendarQuery.data && !dirty) {
      const serverDays = calendarQuery.data.data.days;
      const byDow = new Map(serverDays.map((d) => [d.dayOfWeek, d]));
      const fullWeek: WorkingDayLayoutDto[] = [1, 2, 3, 4, 5, 6, 7].map((dow) => {
        const found = byDow.get(dow);
        if (!found) return { dayOfWeek: dow, isWorkingDay: false, teachingPeriodCount: 0, slots: [] };
        return {
          dayOfWeek: dow,
          isWorkingDay: found.isWorkingDay,
          teachingPeriodCount: found.teachingPeriodCount ?? 0,
          slots: normalizeDaySlots(
            found.slots.map((s) => ({
              ...s,
              startTime: s.startTime.slice(0, 5),
              endTime: s.endTime.slice(0, 5),
            }))
          ),
        };
      });
      setDraftDays(fullWeek);
      setEtag(calendarQuery.data.etag);
      const firstWorking = fullWeek.find((d) => d.isWorkingDay)?.dayOfWeek ?? 1;
      setActiveDow((cur) => (fullWeek.some((d) => d.dayOfWeek === cur) ? cur : firstWorking));
    }
  }, [calendarQuery.data, dirty]);

  // Unsaved changes browser warning
  useEffect(() => {
    if (!dirty) return undefined;
    const handler = (e: BeforeUnloadEvent) => {
      e.preventDefault();
      e.returnValue = "";
    };
    window.addEventListener("beforeunload", handler);
    return () => window.removeEventListener("beforeunload", handler);
  }, [dirty]);

  const summary = useMemo(() => summarizeCalendar(draftDays), [draftDays]);
  const validationErrors = useMemo(() => validateCalendarDraft(draftDays), [draftDays]);

  const saveMutation = useMutation({
    mutationFn: () => {
      const payloadDays: WorkingDayLayoutDto[] = draftDays.map((d) => ({
        dayOfWeek: d.dayOfWeek,
        isWorkingDay: d.isWorkingDay,
        slots: d.isWorkingDay
          ? normalizeDaySlots(d.slots).map((s) => ({
              id: s.id,
              sequenceNo: s.sequenceNo,
              slotType: s.slotType,
              label: s.label.trim() || s.slotType,
              startTime: s.startTime,
              endTime: s.endTime,
            }))
          : [],
      }));
      return calendarApi.replaceCalendar(selectedYearId!, { days: payloadDays }, etag);
    },
    onSuccess: (res) => {
      setEtag(res.etag);
      setDirty(false);
      setSaveError(null);
      queryClient.setQueryData(["school", schoolId, "year", selectedYearId, "calendar"], res);
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "academic-years"] });
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "config-status"] });
      void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "year", selectedYearId] });
      notify({
        tone: "success",
        title: "Academic calendar saved",
        description: `${res.data.weeklyTeachingCapacity} weekly teaching periods configured.`,
      });
    },
    onError: (err) => {
      setSaveError(err instanceof ApiClientError ? err : null);
    },
  });

  const activeDay = draftDays.find((d) => d.dayOfWeek === activeDow) ?? draftDays[0];

  function updateDay(dow: number, updater: (day: WorkingDayLayoutDto) => WorkingDayLayoutDto) {
    if (isArchived) return;
    setDraftDays((prev) => prev.map((d) => (d.dayOfWeek === dow ? updater(d) : d)));
    setDirty(true);
    setSaveError(null);
  }

  function addSlot(dow: number, type: SlotType) {
    updateDay(dow, (d) => {
      const last = d.slots[d.slots.length - 1];
      const startMin = last ? (timeToMinutes(last.endTime) ?? 8 * 60) : 8 * 60;
      const dur = type === "TEACHING" ? 40 : type === "RECESS" ? 15 : type === "LUNCH" ? 30 : 15;
      const teachingCount = d.slots.filter((s) => s.slotType === "TEACHING").length;
      const defaultLabel =
        type === "TEACHING"
          ? `P${teachingCount + 1}`
          : type === "RECESS"
            ? "Short Recess"
            : type === "LUNCH"
              ? "Lunch Break"
              : type === "ASSEMBLY"
                ? "Assembly"
                : "Blocked";
      const nextSlot: CalendarTimeSlotDto = {
        id: null,
        sequenceNo: d.slots.length + 1,
        slotType: type,
        label: defaultLabel,
        startTime: minutesToTime(startMin),
        endTime: minutesToTime(startMin + dur),
      };
      return {
        ...d,
        isWorkingDay: true,
        slots: normalizeDaySlots([...d.slots, nextSlot]),
      };
    });
  }

  function updateSlot(dow: number, idx: number, patch: Partial<CalendarTimeSlotDto>) {
    updateDay(dow, (d) => {
      const slots = d.slots.map((s, i) => (i === idx ? { ...s, ...patch } : s));
      return { ...d, slots: normalizeDaySlots(slots) };
    });
  }

  function moveSlot(dow: number, idx: number, delta: -1 | 1) {
    updateDay(dow, (d) => {
      const target = idx + delta;
      if (target < 0 || target >= d.slots.length) return d;
      const next = [...d.slots];
      const [moved] = next.splice(idx, 1);
      next.splice(target, 0, moved);
      return { ...d, slots: normalizeDaySlots(next) };
    });
  }

  function removeSlot(dow: number, idx: number) {
    updateDay(dow, (d) => ({
      ...d,
      slots: normalizeDaySlots(d.slots.filter((_, i) => i !== idx)),
    }));
  }

  const quickError = quickSetupError(quickCfg);

  function applyQuickSetup() {
    if (quickError || (dirty && !window.confirm("Replace your unsaved calendar changes with this draft?"))) return;
    const generated = generateDraftCalendar(quickCfg);
    setDraftDays(generated);
    setDirty(true);
    setSaveError(null);
    setQuickOpen(false);
    const firstWorking = generated.find((d) => d.isWorkingDay)?.dayOfWeek ?? 1;
    setActiveDow(firstWorking);
    notify({
      tone: "info",
      title: "Draft calendar generated",
      description: "Review every day below, then click Save calendar to persist.",
    });
  }

  function applyCopyDay() {
    if (copyTargets.length === 0) return;
    setDraftDays((prev) => copyDayLayout(prev, activeDow, copyTargets));
    setDirty(true);
    setSaveError(null);
    setCopyOpen(false);
    setCopyTargets([]);
    notify({
      tone: "info",
      title: `Copied ${DAY_NAMES[activeDow].full} layout`,
      description: "Target days will receive fresh slot IDs when saved.",
    });
  }

  if (!yearsQuery.isLoading && !selectedYear) {
    return (
      <div className="space-y-6">
        <h1 className="text-[22px] font-semibold tracking-[-0.025em]">Academic calendar</h1>
        <EmptyState
          icon={<CalendarClock className="h-5 w-5" />}
          title="Create an academic year first"
          description="Calendars, working days, and bell schedules belong to an academic year."
          action={
            <Link to="/app/school-settings">
              <Button variant="primary" size="sm">Go to school settings</Button>
            </Link>
          }
        />
      </div>
    );
  }

  return (
    <div className="space-y-6">
      {/* Header */}
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <p className="text-[12.5px] font-medium text-[var(--ism-text-secondary)]">
            {selectedYear ? `Academic year ${selectedYear.label}` : "Academic calendar"}
            {dirty && " · Unsaved changes"}
          </p>
          <h1 className="mt-1 text-[22px] font-semibold tracking-[-0.025em] text-[var(--ism-text)]">
            Academic calendar
          </h1>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <ExcelActionsBar
            scope="CALENDAR"
            title="Import academic calendar"
            description="Import working days, periods, assembly, recess, and lunch timings from Excel."
            schoolId={schoolId}
            academicYearId={selectedYearId || undefined}
            requiresAcademicYear
          />
          {!isArchived && (
            <Button variant="outline" size="sm" onClick={() => setQuickOpen(true)}>
              <Wand2 className="h-3.5 w-3.5" /> Quick setup
            </Button>
          )}
          <Button
            variant="outline"
            size="sm"
            onClick={() => {
              if (dirty && !window.confirm("Discard unsaved calendar changes and reload?")) return;
              setDirty(false);
              setSaveError(null);
              void calendarQuery.refetch();
            }}
          >
            <RefreshCw className="h-3.5 w-3.5" /> Reload
          </Button>
          {!isArchived && (
            <Button
              variant="primary"
              size="sm"
              disabled={!dirty || validationErrors.length > 0}
              loading={saveMutation.isPending}
              onClick={() => saveMutation.mutate()}
            >
              <Save className="h-3.5 w-3.5" /> Save calendar
            </Button>
          )}
        </div>
      </div>

      {isArchived && (
        <div className="flex items-start gap-2.5 rounded-xl border border-[var(--ism-border-strong)] bg-[var(--ism-surface-muted)]/65 p-4 text-[13.5px] text-[var(--ism-text-secondary)]">
          <Lock className="mt-0.5 h-4 w-4 shrink-0" />
          <span>
            <strong className="text-[var(--ism-text)]">{selectedYear?.label}</strong> is archived and read-only.
            Switch to an active or draft academic year to edit its calendar.
          </span>
        </div>
      )}

      {/* Save Error / Stale ETag Panel (preserves draft!) */}
      {saveError && (
        <ErrorPanel
          title={saveError.isStaleVersion ? "Calendar changed in another tab" : "Could not save calendar"}
          message={
            saveError.isStaleVersion
              ? `${saveError.message} Your unsaved edits are still preserved below.`
              : saveError.message
          }
          correlationId={saveError.correlationId}
          onRetry={() => {
            if (dirty && !window.confirm("Discard unsaved calendar changes and reload?")) return;
            setDirty(false);
            setSaveError(null);
            void calendarQuery.refetch();
          }}
        />
      )}

      {/* Live Summary */}
      <section aria-label="Weekly calendar summary" className="grid grid-cols-2 gap-3 sm:grid-cols-4">
        <Card className="p-4">
          <p className="text-[12px] font-medium text-[var(--ism-text-muted)]">Working days</p>
          <p className="mt-1 text-[24px] font-semibold tracking-[-0.03em] tabular-nums">{summary.workingDays}</p>
        </Card>
        <Card className="p-4">
          <p className="text-[12px] font-medium text-[var(--ism-text-muted)]">Weekly teaching periods</p>
          <p className="mt-1 text-[24px] font-semibold tracking-[-0.03em] tabular-nums text-[var(--ism-primary-text)]">
            {summary.weeklyTeaching}
          </p>
        </Card>
        <Card className="p-4">
          <p className="text-[12px] font-medium text-[var(--ism-text-muted)]">Break / assembly slots</p>
          <p className="mt-1 text-[24px] font-semibold tracking-[-0.03em] tabular-nums">{summary.weeklyNonTeaching}</p>
        </Card>
        <Card className="p-4">
          <p className="text-[12px] font-medium text-[var(--ism-text-muted)]">Non-teaching minutes</p>
          <p className="mt-1 text-[24px] font-semibold tracking-[-0.03em] tabular-nums">{summary.weeklyBreakMinutes}</p>
        </Card>
      </section>

      {/* Client-side Validation Banner */}
      {validationErrors.length > 0 && (dirty || summary.workingDays > 0) && (
        <div role="alert" className="rounded-xl border border-[var(--ism-warning-border)] bg-[var(--ism-warning-bg)] p-4">
          <div className="flex items-start gap-2.5">
            <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-[var(--ism-warning)]" />
            <div className="space-y-1 text-[13px]">
              <p className="font-semibold text-[var(--ism-text)]">Fix before saving:</p>
              <ul className="list-disc pl-4 space-y-0.5 text-[var(--ism-text-secondary)]">
                {validationErrors.slice(0, 6).map((err) => (
                  <li key={err}>{err}</li>
                ))}
              </ul>
            </div>
          </div>
        </div>
      )}

      {/* Day Selector + Editor */}
      {calendarQuery.isLoading ? (
        <Card className="p-6 space-y-3">
          {[1, 2, 3, 4].map((i) => <Skeleton key={i} className="h-11 w-full" />)}
        </Card>
      ) : (
        <Card className="overflow-hidden">
          {/* Day Tabs */}
          <div className="flex gap-1 overflow-x-auto border-b border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/35 p-2">
            {draftDays.map((d) => {
              const selected = d.dayOfWeek === activeDow;
              const teachingCount = summary.teachingPerDay[d.dayOfWeek] ?? 0;
              return (
                <button
                  key={d.dayOfWeek}
                  type="button"
                  onClick={() => setActiveDow(d.dayOfWeek)}
                  className={cn(
                    "flex shrink-0 flex-col items-center rounded-lg px-3.5 py-2 text-[13px] transition-colors cursor-pointer min-w-[78px]",
                    selected
                      ? "bg-[var(--ism-surface)] text-[var(--ism-text)] font-semibold shadow-[var(--ism-shadow-xs)] border border-[var(--ism-border)]"
                      : "text-[var(--ism-text-secondary)] hover:bg-[var(--ism-surface)]/60 border border-transparent"
                  )}
                >
                  <span>{DAY_NAMES[d.dayOfWeek].short}</span>
                  <span className="mt-0.5 text-[11px] font-medium tabular-nums text-[var(--ism-text-muted)]">
                    {d.isWorkingDay ? `${teachingCount}P` : "Closed"}
                  </span>
                </button>
              );
            })}
          </div>

          {/* Active Day Editor */}
          <div className="p-5 sm:p-6 space-y-5">
            <div className="flex flex-wrap items-center justify-between gap-3">
              <div className="flex flex-wrap items-center gap-3">
                <h2 className="text-[18px] font-semibold tracking-[-0.02em]">
                  {DAY_NAMES[activeDay.dayOfWeek].full}
                </h2>
                <label className="inline-flex items-center gap-2 text-[13px] font-medium cursor-pointer">
                  <input
                    type="checkbox"
                    disabled={isArchived}
                    checked={activeDay.isWorkingDay}
                    onChange={(e) => {
                      const nextWorking = e.target.checked;
                      updateDay(activeDay.dayOfWeek, (d) => ({
                        ...d,
                        isWorkingDay: nextWorking,
                        slots: nextWorking ? d.slots : [],
                      }));
                    }}
                    className="h-4 w-4 rounded accent-[var(--ism-primary)]"
                  />
                  Working day
                </label>
                {!activeDay.isWorkingDay && <Badge tone="neutral">Closed</Badge>}
              </div>

              {!isArchived && activeDay.isWorkingDay && (
                <div className="flex flex-wrap items-center gap-2">
                  <Button
                    variant="outline"
                    size="sm"
                    onClick={() => {
                      setCopyTargets([]);
                      setCopyOpen(true);
                    }}
                  >
                    <Copy className="h-3.5 w-3.5" /> Copy day to…
                  </Button>
                  <Button variant="secondary" size="sm" onClick={() => addSlot(activeDay.dayOfWeek, "TEACHING")}>
                    <Plus className="h-3.5 w-3.5" /> Teaching period
                  </Button>
                  <Button variant="outline" size="sm" onClick={() => addSlot(activeDay.dayOfWeek, "RECESS")}>
                    <Plus className="h-3.5 w-3.5" /> Break
                  </Button>
                </div>
              )}
            </div>

            {!activeDay.isWorkingDay ? (
              <p className="rounded-lg border border-dashed border-[var(--ism-border-strong)] p-6 text-center text-[13.5px] text-[var(--ism-text-secondary)]">
                {DAY_NAMES[activeDay.dayOfWeek].full} is marked as a non-working day. Toggle &ldquo;Working day&rdquo; above to add periods.
              </p>
            ) : activeDay.slots.length === 0 ? (
              <p className="rounded-lg border border-dashed border-[var(--ism-border-strong)] p-6 text-center text-[13.5px] text-[var(--ism-text-secondary)]">
                No periods added yet. Click <strong>Teaching period</strong>, <strong>Break</strong>, or use <strong>Quick setup</strong>.
              </p>
            ) : (
              <div className="space-y-3">
                {/* Daily Timeline Preview + Start / Close / Teaching Minutes */}
                {(() => {
                  const firstStart = activeDay.slots[0]?.startTime;
                  const lastEnd = activeDay.slots[activeDay.slots.length - 1]?.endTime;
                  const teachingMins = activeDay.slots.reduce((sum, s) => {
                    if (s.slotType !== "TEACHING") return sum;
                    const st = timeToMinutes(s.startTime);
                    const en = timeToMinutes(s.endTime);
                    return st !== null && en !== null && en > st ? sum + (en - st) : sum;
                  }, 0);
                  return (
                    <div className="rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/35 p-3 space-y-2">
                      <div className="flex flex-wrap items-center justify-between gap-2 text-[12px] text-[var(--ism-text-secondary)] tabular-nums">
                        <span>
                          School day: <strong className="text-[var(--ism-text)]">{firstStart ?? "—"}</strong> to{" "}
                          <strong className="text-[var(--ism-text)]">{lastEnd ?? "—"}</strong>
                        </span>
                        <span>
                          Teaching time: <strong className="text-[var(--ism-text)]">{teachingMins} min</strong> ({Math.floor(teachingMins / 60)}h {teachingMins % 60}m)
                        </span>
                      </div>
                      <div className="flex h-2.5 overflow-hidden rounded-full bg-[var(--ism-border)]/45">
                        {activeDay.slots.map((s, i) => {
                          const st = timeToMinutes(s.startTime);
                          const en = timeToMinutes(s.endTime);
                          const dur = st !== null && en !== null && en > st ? en - st : 10;
                          return (
                            <div
                              key={`${s.id ?? i}-bar`}
                              title={`${s.label}: ${s.startTime}–${s.endTime} (${dur} min)`}
                              style={{ flexGrow: dur }}
                              className={cn(
                                "h-full border-r border-[var(--ism-surface)] last:border-r-0",
                                s.slotType === "TEACHING" ? "bg-[var(--ism-primary)]/80" : s.slotType === "ASSEMBLY" ? "bg-sky-500/80" : "bg-amber-400/90"
                              )}
                            />
                          );
                        })}
                      </div>
                    </div>
                  );
                })()}

                {/* Column Headings (Desktop) */}
                <div className="hidden sm:grid sm:grid-cols-[44px_140px_1fr_136px_136px_68px_auto] sm:items-center gap-2.5 px-3 text-[11.5px] font-semibold uppercase tracking-[0.04em] text-[var(--ism-text-muted)]">
                  <span>#</span>
                  <span>Type</span>
                  <span>Label</span>
                  <span>Start time</span>
                  <span>End time</span>
                  <span className="text-right">Duration</span>
                  <span className="text-right">Actions</span>
                </div>

                {activeDay.slots.map((slot, idx) => {
                  const st = timeToMinutes(slot.startTime);
                  const en = timeToMinutes(slot.endTime);
                  const durMin = st !== null && en !== null && en > st ? en - st : null;
                  const prevEnd = idx > 0 ? timeToMinutes(activeDay.slots[idx - 1].endTime) : null;
                  const hasOverlap = prevEnd !== null && st !== null && st < prevEnd;
                  return (
                    <div
                      key={`${activeDay.dayOfWeek}-${slot.id ?? `new-${idx}`}`}
                      className={cn(
                        "grid gap-2.5 rounded-xl border p-3 sm:grid-cols-[44px_140px_1fr_136px_136px_68px_auto] sm:items-center",
                        hasOverlap
                          ? "border-[var(--ism-danger-border)] bg-[var(--ism-danger-bg)]/50"
                          : slot.slotType === "TEACHING"
                            ? "border-[var(--ism-border)] bg-[var(--ism-surface)]"
                            : slot.slotType === "ASSEMBLY"
                              ? "border-[var(--ism-info-border)] bg-[var(--ism-info-bg)]/45"
                              : "border-[var(--ism-warning-border)] bg-[var(--ism-warning-bg)]/45"
                      )}
                    >
                      <span className="text-[12px] font-semibold text-[var(--ism-text-muted)] tabular-nums">
                        #{idx + 1}
                      </span>
                      <select
                        aria-label={`Slot ${idx + 1} type`}
                        disabled={isArchived}
                        value={slot.slotType}
                        onChange={(e) => updateSlot(activeDay.dayOfWeek, idx, { slotType: e.target.value as SlotType })}
                        className="h-9 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5 text-[13px]"
                      >
                        {SLOT_TYPE_OPTIONS.map((o) => (
                          <option key={o.value} value={o.value}>{o.label}</option>
                        ))}
                      </select>
                      <Input
                        aria-label={`Slot ${idx + 1} label`}
                        disabled={isArchived}
                        value={slot.label}
                        onChange={(e) => updateSlot(activeDay.dayOfWeek, idx, { label: e.target.value })}
                        className="h-9 text-[13px]"
                      />
                      <Input
                        aria-label={`Slot ${idx + 1} start time`}
                        disabled={isArchived}
                        type="time"
                        value={slot.startTime}
                        onChange={(e) => updateSlot(activeDay.dayOfWeek, idx, { startTime: e.target.value })}
                        className="h-9 text-[13px] tabular-nums"
                      />
                      <Input
                        aria-label={`Slot ${idx + 1} end time`}
                        disabled={isArchived}
                        type="time"
                        value={slot.endTime}
                        onChange={(e) => updateSlot(activeDay.dayOfWeek, idx, { endTime: e.target.value })}
                        className="h-9 text-[13px] tabular-nums"
                      />
                      <span className={cn("text-right text-[12px] font-medium tabular-nums", hasOverlap ? "text-[var(--ism-danger)]" : "text-[var(--ism-text-secondary)]")}>
                        {hasOverlap ? "Overlap" : durMin != null ? `${durMin} min` : "—"}
                      </span>
                      {!isArchived && (
                        <div className="flex items-center justify-end gap-1">
                          <Button
                            variant="ghost"
                            size="icon"
                            title="Move up"
                            aria-label={`Move slot ${idx + 1} up`}
                            disabled={idx === 0}
                            onClick={() => moveSlot(activeDay.dayOfWeek, idx, -1)}
                          >
                            <ArrowUp className="h-3.5 w-3.5" />
                          </Button>
                          <Button
                            variant="ghost"
                            size="icon"
                            title="Move down"
                            aria-label={`Move slot ${idx + 1} down`}
                            disabled={idx === activeDay.slots.length - 1}
                            onClick={() => moveSlot(activeDay.dayOfWeek, idx, 1)}
                          >
                            <ArrowDown className="h-3.5 w-3.5" />
                          </Button>
                          <Button
                            variant="ghost"
                            size="icon"
                            title="Remove slot"
                            aria-label={`Remove slot ${idx + 1}`}
                            onClick={() => removeSlot(activeDay.dayOfWeek, idx)}
                          >
                            <Trash2 className="h-3.5 w-3.5 text-[var(--ism-danger)]" />
                          </Button>
                        </div>
                      )}
                    </div>
                  );
                })}
              </div>
            )}

            {!isArchived && dirty && (
              <div className="sticky bottom-3 z-20 flex flex-wrap items-center justify-between gap-3 rounded-xl border border-[var(--ism-primary)]/40 bg-[var(--ism-surface)]/95 p-3.5 shadow-[var(--ism-shadow-md)] backdrop-blur-sm">
                <p className="text-[12.5px] text-[var(--ism-text-secondary)]">
                  Unsaved draft changes. Existing slot IDs are preserved on save so teacher availability stays linked.
                </p>
                <div className="flex items-center gap-2">
                  <Button variant="outline" size="sm" onClick={() => { if (window.confirm("Discard unsaved calendar changes?")) { setDirty(false); setSaveError(null); } }}>
                    <Undo2 className="h-3.5 w-3.5" /> Discard edits
                  </Button>
                  <Button
                    variant="primary"
                    size="sm"
                    disabled={validationErrors.length > 0}
                    loading={saveMutation.isPending}
                    onClick={() => saveMutation.mutate()}
                  >
                    <Save className="h-3.5 w-3.5" /> Save calendar
                  </Button>
                </div>
              </div>
            )}
          </div>
        </Card>
      )}

      {/* Quick Setup Dialog */}
      <Dialog
        open={quickOpen}
        onClose={() => setQuickOpen(false)}
        title="Quick calendar setup"
        description="Generates an editable weekly draft with optional assembly, recess, and lunch breaks. Nothing is saved until you click Save calendar."
        maxWidthClass="max-w-lg"
      >
        <div className="space-y-4">
          <div>
            <p className="mb-2 text-[13px] font-medium">Working days</p>
            <div className="flex flex-wrap gap-2">
              {[1, 2, 3, 4, 5, 6, 7].map((dow) => {
                const checked = quickCfg.workingDays.includes(dow);
                return (
                  <button
                    key={dow}
                    type="button"
                    aria-pressed={checked}
                    onClick={() =>
                      setQuickCfg((c) => ({
                        ...c,
                        workingDays: checked
                          ? c.workingDays.filter((x) => x !== dow)
                          : [...c.workingDays, dow].sort(),
                        periodsByDay: {
                          ...c.periodsByDay,
                          [dow]: !checked && (c.periodsByDay[dow] ?? 0) === 0 ? 8 : c.periodsByDay[dow],
                        },
                      }))
                    }
                    className={cn(
                      "rounded-lg border px-3 py-1.5 text-[13px] font-medium cursor-pointer transition-colors",
                      checked
                        ? "border-[var(--ism-primary)] bg-[var(--ism-primary-soft)] text-[var(--ism-primary-text)]"
                        : "border-[var(--ism-border)] text-[var(--ism-text-secondary)]"
                    )}
                  >
                    {DAY_NAMES[dow].short}
                  </button>
                );
              })}
            </div>
          </div>

          <div className="grid gap-3 sm:grid-cols-2">
            <Field label="Start time" htmlFor="qs-start">
              <Input
                id="qs-start"
                type="time"
                value={quickCfg.startTime}
                onChange={(e) => setQuickCfg((c) => ({ ...c, startTime: e.target.value }))}
              />
            </Field>
            <Field label="Period duration (min)" htmlFor="qs-dur">
              <Input
                id="qs-dur"
                type="number"
                min={20}
                max={90}
                value={quickCfg.periodDurationMinutes}
                onChange={(e) => setQuickCfg((c) => ({ ...c, periodDurationMinutes: Number(e.target.value) }))}
              />
            </Field>
          </div>

          <div>
            <p className="mb-2 text-[13px] font-medium">Teaching periods per working day</p>
            <div className="grid grid-cols-3 gap-2 sm:grid-cols-6">
              {[1, 2, 3, 4, 5, 6, 7]
                .filter((dow) => quickCfg.workingDays.includes(dow))
                .map((dow) => (
                  <label key={dow} className="space-y-1 text-[12px]">
                    <span className="text-[var(--ism-text-secondary)]">{DAY_NAMES[dow].short}</span>
                    <Input
                      type="number"
                      min={1}
                      max={18}
                      aria-label={`${DAY_NAMES[dow].full} teaching periods`}
                      value={quickCfg.periodsByDay[dow] ?? 8}
                      onChange={(e) =>
                        setQuickCfg((c) => ({
                          ...c,
                          periodsByDay: { ...c.periodsByDay, [dow]: Number(e.target.value) },
                        }))
                      }
                      className="h-8 px-2 text-[13px] tabular-nums"
                    />
                  </label>
                ))}
            </div>
          </div>

          <div className="grid gap-3 sm:grid-cols-2">
            <Field label="Recess after period (0 = none)" htmlFor="qs-recess">
              <Input
                id="qs-recess"
                type="number"
                min={0}
                max={12}
                value={quickCfg.recessAfterPeriod ?? 0}
                onChange={(e) => {
                  const v = Number(e.target.value);
                  setQuickCfg((c) => ({ ...c, recessAfterPeriod: v === 0 ? null : v }));
                }}
              />
            </Field>
            <Field label="Recess duration (min)" htmlFor="qs-recess-min">
              <Input
                id="qs-recess-min"
                type="number"
                min={5}
                max={60}
                value={quickCfg.recessMinutes}
                onChange={(e) => setQuickCfg((c) => ({ ...c, recessMinutes: Number(e.target.value) }))}
              />
            </Field>
            <Field label="Lunch after period (0 = none)" htmlFor="qs-lunch">
              <Input
                id="qs-lunch"
                type="number"
                min={0}
                max={12}
                value={quickCfg.lunchAfterPeriod ?? 0}
                onChange={(e) => {
                  const v = Number(e.target.value);
                  setQuickCfg((c) => ({ ...c, lunchAfterPeriod: v === 0 ? null : v }));
                }}
              />
            </Field>
            <Field label="Lunch duration (min)" htmlFor="qs-lunch-min">
              <Input
                id="qs-lunch-min"
                type="number"
                min={10}
                max={90}
                value={quickCfg.lunchMinutes}
                onChange={(e) => setQuickCfg((c) => ({ ...c, lunchMinutes: Number(e.target.value) }))}
              />
            </Field>
          </div>

          <label className="inline-flex items-center gap-2 text-[13px] cursor-pointer">
            <input
              type="checkbox"
              checked={quickCfg.includeAssembly}
              onChange={(e) => setQuickCfg((c) => ({ ...c, includeAssembly: e.target.checked }))}
              className="h-4 w-4 rounded accent-[var(--ism-primary)]"
            />
            Include morning assembly ({quickCfg.assemblyMinutes} min)
          </label>

          <div className="flex justify-end gap-2 pt-2">
            {quickError && <p role="alert" className="mr-auto text-sm text-[var(--ism-danger)]">{quickError}</p>}
            <Button variant="outline" size="sm" onClick={() => setQuickOpen(false)}>Cancel</Button>
            <Button
              variant="primary"
              size="sm"
              disabled={Boolean(quickError)}
              onClick={applyQuickSetup}
            >
              Generate draft
            </Button>
          </div>
        </div>
      </Dialog>

      {/* Copy Day Dialog */}
      <Dialog
        open={copyOpen}
        onClose={() => setCopyOpen(false)}
        title={`Copy ${DAY_NAMES[activeDay.dayOfWeek].full} layout`}
        description="Destination days receive a fresh copy of every slot without reusing existing slot IDs."
      >
        <div className="flex flex-wrap gap-2">
          {[1, 2, 3, 4, 5, 6, 7]
            .filter((dow) => dow !== activeDay.dayOfWeek)
            .map((dow) => {
              const checked = copyTargets.includes(dow);
              return (
                <button
                  key={dow}
                  type="button"
                  aria-pressed={checked}
                  onClick={() =>
                    setCopyTargets((prev) => (checked ? prev.filter((x) => x !== dow) : [...prev, dow]))
                  }
                  className={cn(
                    "rounded-lg border px-3 py-1.5 text-[13px] font-medium cursor-pointer",
                    checked
                      ? "border-[var(--ism-primary)] bg-[var(--ism-primary-soft)] text-[var(--ism-primary-text)]"
                      : "border-[var(--ism-border)] text-[var(--ism-text-secondary)]"
                  )}
                >
                  {DAY_NAMES[dow].short}
                </button>
              );
            })}
        </div>
        <div className="mt-5 flex justify-end gap-2">
          <Button variant="outline" size="sm" onClick={() => setCopyOpen(false)}>Cancel</Button>
          <Button variant="primary" size="sm" disabled={copyTargets.length === 0} onClick={applyCopyDay}>
            Apply copy
          </Button>
        </div>
      </Dialog>
    </div>
  );
}
