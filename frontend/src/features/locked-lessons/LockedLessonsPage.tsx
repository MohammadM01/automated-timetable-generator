import { useEffect, useMemo, useState } from "react";
import { Link, useOutletContext } from "react-router-dom";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  AlertTriangle,
  LockKeyhole,
  MoveRight,
  Plus,
  RefreshCw,
  Trash2,
} from "lucide-react";
import { Badge, Card, Skeleton } from "../../components/ui/Card";
import { Button } from "../../components/ui/Button";
import { Dialog } from "../../components/ui/Dialog";
import { Field, Input } from "../../components/ui/Input";
import { EmptyState, ErrorPanel, useToast } from "../../components/ui/Feedback";
import { ApiClientError } from "../../lib/api/client";
import { cn, formatNumber } from "../../lib/utilities/cn";
import { DAY_SHORT, humanizeCode } from "../../lib/schoolConfig/helpers";
import type { AppShellContext } from "../../app/layouts/AppShell";
import { useAuth } from "../auth/AuthProvider";
import { ExcelActionsBar } from "../import/ExcelActionsBar";
import { dashboardApi } from "../dashboard/dashboardApi";
import { calendarApi } from "../calendar/calendarApi";
import { assignmentsApi } from "../assignments/assignmentsApi";
import { lockedLessonsApi } from "./lockedLessonsApi";
import type { LockedLessonResponse } from "../../types/schoolConfigApi";

export default function LockedLessonsPage() {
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

  const [dayFilter, setDayFilter] = useState("ALL");
  const [search, setSearch] = useState("");
  const [actionError, setActionError] = useState<ApiClientError | null>(null);

  const [dialogOpen, setDialogOpen] = useState(false);
  const [moving, setMoving] = useState<{ item: LockedLessonResponse; etag: string | null } | null>(null);
  const [assignmentId, setAssignmentId] = useState("");
  const [dayOfWeek, setDayOfWeek] = useState<number>(1);
  const [startSlotId, setStartSlotId] = useState("");
  const [durationPeriods, setDurationPeriods] = useState<1 | 2>(1);
  const [lockReason, setLockReason] = useState("");

  const locksQuery = useQuery({
    queryKey: ["school", schoolId, "year", selectedYearId, "locked-lessons"],
    queryFn: ({ signal }) => lockedLessonsApi.listLocks(selectedYearId!, {}, signal),
    enabled: Boolean(schoolId && selectedYearId),
  });

  const assignmentsQuery = useQuery({
    queryKey: ["school", schoolId, "year", selectedYearId, "assignments-for-locks"],
    queryFn: ({ signal }) => assignmentsApi.listAssignments(selectedYearId!, { size: 500 }, signal),
    enabled: Boolean(schoolId && selectedYearId),
  });

  const calendarQuery = useQuery({
    queryKey: ["school", schoolId, "year", selectedYearId, "calendar"],
    queryFn: ({ signal }) => calendarApi.getCalendar(selectedYearId!, signal),
    enabled: Boolean(schoolId && selectedYearId),
  });

  const workingDays = useMemo(
    () => (calendarQuery.data?.data.days ?? []).filter((d) => d.isWorkingDay),
    [calendarQuery.data]
  );

  const slotsForSelectedDay = useMemo(() => {
    const day = workingDays.find((d) => d.dayOfWeek === dayOfWeek) ?? workingDays[0];
    return (day?.slots ?? []).filter((s) => s.slotType === "TEACHING" && s.id);
  }, [workingDays, dayOfWeek]);

  useEffect(() => {
    if (workingDays.length > 0 && !workingDays.some((d) => d.dayOfWeek === dayOfWeek)) {
      setDayOfWeek(workingDays[0].dayOfWeek);
    }
  }, [workingDays, dayOfWeek]);

  useEffect(() => {
    if (slotsForSelectedDay.length > 0 && !slotsForSelectedDay.some((s) => s.id === startSlotId)) {
      setStartSlotId(slotsForSelectedDay[0].id ?? "");
    }
  }, [slotsForSelectedDay, startSlotId]);

  const assignments = useMemo(
    () => (assignmentsQuery.data?.items ?? []).filter((a) => a.active),
    [assignmentsQuery.data]
  );

  const filteredLocks = useMemo(() => {
    const q = search.trim().toLowerCase();
    return (locksQuery.data?.items ?? []).filter((l) => {
      if (dayFilter !== "ALL" && String(l.dayOfWeek) !== dayFilter) return false;
      if (
        q &&
        !`${l.classDisplayName} ${l.subjectCode} ${l.subjectName} ${l.teacherDisplayName} ${l.lockReason ?? ""}`
          .toLowerCase()
          .includes(q)
      ) {
        return false;
      }
      return true;
    });
  }, [locksQuery.data, dayFilter, search]);

  function invalidate() {
    void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "year", selectedYearId, "locked-lessons"] });
    void queryClient.invalidateQueries({ queryKey: ["school", schoolId, "config-status", selectedYearId] });
  }

  const saveMut = useMutation({
    mutationFn: () => {
      if (moving) {
        return lockedLessonsApi.moveLock(
          selectedYearId!,
          moving.item.id,
          { startTimeSlotId: startSlotId, durationPeriods, lockReason: lockReason.trim() || null },
          moving.etag
        );
      }
      return lockedLessonsApi.createLock(selectedYearId!, {
        teachingAssignmentId: assignmentId,
        startTimeSlotId: startSlotId,
        durationPeriods,
        lockReason: lockReason.trim() || null,
      });
    },
    onSuccess: () => {
      setActionError(null);
      setDialogOpen(false);
      setMoving(null);
      invalidate();
      toast.notify({ title: moving ? "Locked lesson moved" : "Lesson locked", tone: "success" });
    },
    onError: (err) => setActionError(err instanceof ApiClientError ? err : null),
  });

  const deleteMut = useMutation({
    mutationFn: async (lock: LockedLessonResponse) => {
      const fresh = await lockedLessonsApi.getLock(selectedYearId!, lock.id);
      await lockedLessonsApi.deleteLock(selectedYearId!, lock.id, fresh.etag);
    },
    onSuccess: () => {
      setActionError(null);
      invalidate();
      toast.notify({ title: "Locked lesson removed", tone: "success" });
    },
    onError: (err) => setActionError(err instanceof ApiClientError ? err : null),
  });

  function openCreate() {
    setActionError(null);
    setMoving(null);
    setAssignmentId(assignments[0]?.id ?? "");
    setDurationPeriods(1);
    setLockReason("");
    setDialogOpen(true);
  }

  async function openMove(lock: LockedLessonResponse) {
    setActionError(null);
    try {
      const fresh = await lockedLessonsApi.getLock(selectedYearId!, lock.id);
      setMoving({ item: fresh.data, etag: fresh.etag });
      setAssignmentId(fresh.data.teachingAssignmentId);
      setDayOfWeek(fresh.data.dayOfWeek);
      setStartSlotId(fresh.data.startTimeSlotId);
      setDurationPeriods(fresh.data.durationPeriods === 2 ? 2 : 1);
      setLockReason(fresh.data.lockReason ?? "");
      setDialogOpen(true);
    } catch (err) {
      setActionError(err instanceof ApiClientError ? err : null);
    }
  }

  if (!selectedYearId && !yearsQuery.isLoading) {
    return (
      <EmptyState
        icon={<LockKeyhole className="h-5 w-5" />}
        title="Create an academic year first"
        description="Locked lessons pin assigned lessons to exact periods before generation."
        action={<Link to="/app/school-settings"><Button>Go to school settings</Button></Link>}
      />
    );
  }

  const data = locksQuery.data;

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <h1 className="text-[26px] font-semibold tracking-[-0.025em] text-[var(--ism-text)]">
            Fixed periods
          </h1>
          <p className="mt-1 text-[13.5px] text-[var(--ism-text-secondary)]">
            Pin single or back-to-back double lessons to fixed periods. Clashes, break-crossing doubles, and excess locks are prevented automatically.
          </p>
        </div>
        <div className="flex flex-wrap gap-2">
          <ExcelActionsBar
            scope="LOCKED_LESSONS"
            title="Import fixed periods from Excel"
            description="Import pinned single or double lessons for specific days and periods."
            schoolId={schoolId}
            academicYearId={selectedYearId || undefined}
            requiresAcademicYear
          />
          <Button variant="outline" size="sm" onClick={() => void locksQuery.refetch()}>
            <RefreshCw className="h-3.5 w-3.5" /> Refresh
          </Button>
          <Button size="sm" disabled={assignments.length === 0 || workingDays.length === 0} onClick={openCreate}>
            <Plus className="h-4 w-4" /> Lock a lesson
          </Button>
        </div>
      </div>

      {actionError && (
        <ErrorPanel
          title={actionError.isStaleVersion ? "Version conflict (412)" : "Locked lesson rejected"}
          message={actionError.message}
          correlationId={actionError.correlationId}
          onRetry={() => {
            setActionError(null);
            invalidate();
          }}
        />
      )}

      <div className="grid grid-cols-2 gap-3 sm:grid-cols-4">
        <Card className="p-3.5">
          <p className="text-[12px] text-[var(--ism-text-muted)]">Locked lessons</p>
          <p className="text-[22px] font-semibold tabular-nums">{formatNumber(data?.lockedLessonCount ?? 0)}</p>
        </Card>
        <Card className="p-3.5">
          <p className="text-[12px] text-[var(--ism-text-muted)]">Locked periods</p>
          <p className="text-[22px] font-semibold tabular-nums text-[var(--ism-primary-text)]">
            {formatNumber(data?.totalLockedPeriods ?? 0)}
          </p>
        </Card>
        <Card className="p-3.5">
          <p className="text-[12px] text-[var(--ism-text-muted)]">Remaining to place</p>
          <p className="text-[22px] font-semibold tabular-nums">{formatNumber(data?.totalRemainingPeriods ?? 0)}</p>
        </Card>
        <Card className={cn("p-3.5", ((data?.invalidLockCount ?? 0) + (data?.classCollisionCount ?? 0) + (data?.teacherCollisionCount ?? 0)) > 0 && "border-[var(--ism-danger-border)]")}>
          <p className="text-[12px] text-[var(--ism-text-muted)]">Conflicts / invalid</p>
          <p className="text-[22px] font-semibold tabular-nums">
            {formatNumber((data?.invalidLockCount ?? 0) + (data?.classCollisionCount ?? 0) + (data?.teacherCollisionCount ?? 0))}
          </p>
        </Card>
      </div>

      <Card className="p-5">
        <div className="flex flex-wrap items-center justify-between gap-3 mb-4">
          <h2 className="text-[15.5px] font-semibold text-[var(--ism-text)]">
            Fixed placements ({filteredLocks.length})
          </h2>
          <div className="flex flex-wrap gap-2">
            <input
              type="search"
              value={search}
              onChange={(e) => setSearch(e.target.value)}
              placeholder="Search class, subject, teacher…"
              className="h-9 w-52 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 text-[13px]"
            />
            <select
              aria-label="Filter by day"
              value={dayFilter}
              onChange={(e) => setDayFilter(e.target.value)}
              className="h-9 rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-2.5 text-[13px]"
            >
              <option value="ALL">All days</option>
              {workingDays.map((d) => (
                <option key={d.dayOfWeek} value={String(d.dayOfWeek)}>{DAY_SHORT[d.dayOfWeek] ?? `Day ${d.dayOfWeek}`}</option>
              ))}
            </select>
          </div>
        </div>

        {locksQuery.isLoading ? (
          <Skeleton className="h-44 w-full" />
        ) : filteredLocks.length === 0 ? (
          <p className="py-8 text-center text-[13.5px] text-[var(--ism-text-secondary)]">
            No locked lessons configured yet. Optional — lock only lessons that must occur at an exact day and period.
          </p>
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full min-w-[680px] text-left text-[13.5px]">
              <thead>
                <tr className="border-b border-[var(--ism-border)] text-[12px] font-medium text-[var(--ism-text-muted)]">
                  <th className="py-2.5 pr-4">Class</th>
                  <th className="py-2.5 pr-4">Subject</th>
                  <th className="py-2.5 pr-4">Teacher</th>
                  <th className="py-2.5 pr-4">Day &amp; slot</th>
                  <th className="py-2.5 pr-4">Duration</th>
                  <th className="py-2.5 pr-4">Status</th>
                  <th className="py-2.5 text-right">Actions</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-[var(--ism-border)]">
                {filteredLocks.map((lock) => (
                  <tr key={lock.id} className="hover:bg-[var(--ism-surface-muted)]/35">
                    <td className="py-3 pr-4 font-semibold text-[var(--ism-text)]">{lock.classDisplayName}</td>
                    <td className="py-3 pr-4">{lock.subjectName} <span className="text-[11.5px] text-[var(--ism-text-muted)]">{lock.subjectCode}</span></td>
                    <td className="py-3 pr-4 text-[var(--ism-text-secondary)]">{lock.teacherDisplayName}</td>
                    <td className="py-3 pr-4 tabular-nums">
                      {DAY_SHORT[lock.dayOfWeek] ?? `Day ${lock.dayOfWeek}`} · P{lock.startSequenceNo}
                    </td>
                    <td className="py-3 pr-4">
                      <Badge tone={lock.durationPeriods === 2 ? "brand" : "neutral"}>
                        {lock.durationPeriods === 2 ? "Double (2)" : "Single (1)"}
                      </Badge>
                    </td>
                    <td className="py-3 pr-4">
                      {lock.valid ? (
                        <Badge tone="success">Valid</Badge>
                      ) : (
                        <Badge tone="danger" title={lock.issues.join(", ")}>
                          <AlertTriangle className="h-3 w-3" /> {humanizeCode(lock.issues[0] ?? "INVALID")}
                        </Badge>
                      )}
                    </td>
                    <td className="py-3 text-right">
                      <div className="inline-flex items-center gap-1">
                        <Button variant="ghost" size="sm" onClick={() => void openMove(lock)}>
                          <MoveRight className="h-3.5 w-3.5" /> Move
                        </Button>
                        <Button variant="ghost" size="sm" onClick={() => deleteMut.mutate(lock)}>
                          <Trash2 className="h-3.5 w-3.5 text-[var(--ism-danger)]" />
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

      <Dialog
        open={dialogOpen}
        onClose={() => setDialogOpen(false)}
        title={moving ? `Move lock: ${moving.item.classDisplayName} ${moving.item.subjectCode}` : "Lock a lesson"}
        description="Double blocks must start on a teaching period with an adjacent teaching period in the same break group."
      >
        <form
          className="space-y-4"
          onSubmit={(e) => {
            e.preventDefault();
            saveMut.mutate();
          }}
        >
          {!moving && (
            <Field label="Teaching assignment" htmlFor="lock-assign" required>
              <select
                id="lock-assign"
                value={assignmentId}
                onChange={(e) => setAssignmentId(e.target.value)}
                required
                className="h-10 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 text-[13.5px]"
              >
                {assignments.map((a) => (
                  <option key={a.id} value={a.id}>
                    {a.classDisplayName} · {a.subjectCode} · {a.teacherDisplayName} ({a.derivedWeeklyPeriods}p
                    {a.derivedDoubleBlocks > 0 ? `, ${a.derivedDoubleBlocks}d` : ""})
                  </option>
                ))}
              </select>
            </Field>
          )}
          <div className="grid grid-cols-2 gap-3">
            <Field label="Day" htmlFor="lock-day" required>
              <select
                id="lock-day"
                value={dayOfWeek}
                onChange={(e) => setDayOfWeek(Number(e.target.value))}
                className="h-10 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 text-[13.5px]"
              >
                {workingDays.map((d) => (
                  <option key={d.dayOfWeek} value={d.dayOfWeek}>
                    {DAY_SHORT[d.dayOfWeek] ?? `Day ${d.dayOfWeek}`}
                  </option>
                ))}
              </select>
            </Field>
            <Field label="Duration" htmlFor="lock-dur" required>
              <select
                id="lock-dur"
                value={durationPeriods}
                onChange={(e) => setDurationPeriods(Number(e.target.value) === 2 ? 2 : 1)}
                className="h-10 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 text-[13.5px]"
              >
                <option value={1}>Single (1 period)</option>
                <option value={2}>Double (2 adjacent)</option>
              </select>
            </Field>
          </div>
          <Field label="Start teaching period" htmlFor="lock-slot" required>
            <select
              id="lock-slot"
              value={startSlotId}
              onChange={(e) => setStartSlotId(e.target.value)}
              required
              className="h-10 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 text-[13.5px]"
            >
              {slotsForSelectedDay.map((s) => (
                <option key={s.id!} value={s.id!}>
                  {s.label} ({s.startTime}–{s.endTime}) · Group {s.breakGroupNo ?? 0}
                </option>
              ))}
            </select>
          </Field>
          <Field label="Reason (optional)" htmlFor="lock-reason">
            <Input
              id="lock-reason"
              value={lockReason}
              onChange={(e) => setLockReason(e.target.value)}
              maxLength={120}
              placeholder="e.g. Lab availability window"
            />
          </Field>
          <div className="flex justify-end gap-2 pt-2">
            <Button type="button" variant="outline" onClick={() => setDialogOpen(false)}>Cancel</Button>
            <Button type="submit" disabled={saveMut.isPending || !startSlotId}>
              {saveMut.isPending ? "Saving…" : moving ? "Move lesson" : "Lock lesson"}
            </Button>
          </div>
        </form>
      </Dialog>
    </div>
  );
}
