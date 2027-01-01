import { useMemo, useState } from "react";
import { LockKeyhole } from "lucide-react";
import { cn } from "../../lib/utilities/cn";
import { DAY_SHORT } from "../../lib/schoolConfig/helpers";
import type { ScheduledLesson } from "../../types/generationApi";
import { formatTeacherLabel, type TeacherDisplayMode } from "../timetables/teacherDisplay";
import type { IndexedSchedule } from "./timetableTransform";

interface ConsolidatedTimetableMatrixProps {
  indexed: IndexedSchedule;
  mode: "classes" | "teachers";
  compact: boolean;
  standardFilter?: string;
  search?: string;
  changedKeys?: Set<string> | null;
  teacherDisplayMode?: TeacherDisplayMode;
  onSelectEntity?: (id: string) => void;
}

/**
 * High-density consolidated timetable matrix for all classes or all teachers.
 * Uses O(1) indexed hash maps from IndexedSchedule (zero array scans inside cells!).
 */
export function ConsolidatedTimetableMatrix({
  indexed,
  mode,
  compact,
  standardFilter = "ALL",
  search = "",
  changedKeys = null,
  teacherDisplayMode = "FULL_NAMES",
  onSelectEntity,
}: ConsolidatedTimetableMatrixProps) {
  const [dayFilter, setDayFilter] = useState<string>("ALL");

  const columns = useMemo(() => {
    const q = search.trim().toLowerCase();
    if (mode === "classes") {
      return indexed.metadata.classes
        .filter((c) => standardFilter === "ALL" || c.standardId === standardFilter)
        .filter((c) => !q || `${c.displayName} ${c.standardName}`.toLowerCase().includes(q))
        .map((c) => ({
          id: c.classSectionId,
          label: c.displayName,
          sublabel: c.standardName,
          isPrincipal: false,
        }));
    }
    return indexed.metadata.teachers
      .filter((t) => !q || `${t.displayName} ${t.teacherCode}`.toLowerCase().includes(q))
      .map((t) => ({
        id: t.teacherId,
        label: formatTeacherLabel(t.displayName, t.teacherCode, teacherDisplayMode),
        sublabel: t.principalProfile ? "Principal" : "",
        isPrincipal: t.principalProfile,
      }));
  }, [indexed, mode, standardFilter, search, teacherDisplayMode]);

  const rows = useMemo(() => {
    const out: Array<{
      key: string;
      dayId: string;
      dayLabel: string;
      label: string;
      isBreak: boolean;
      slotType: string;
      timeRange: string;
      slotId: string;
    }> = [];
    for (const d of indexed.workingDays) {
      if (dayFilter !== "ALL" && String(d.dayOfWeek) !== dayFilter) continue;
      for (const s of d.slots) {
        out.push({
          key: s.slotId,
          dayId: d.dayId,
          dayLabel: DAY_SHORT[d.dayOfWeek] ?? `D${d.dayOfWeek}`,
          label: s.label,
          isBreak: s.slotType !== "TEACHING",
          slotType: s.slotType,
          timeRange: `${s.startTime.slice(0, 5)}–${s.endTime.slice(0, 5)}`,
          slotId: s.slotId,
        });
      }
    }
    return out;
  }, [indexed, dayFilter]);

  return (
    <div className="space-y-3">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex flex-wrap gap-1">
          <button
            type="button"
            onClick={() => setDayFilter("ALL")}
            className={cn(
              "rounded-md border px-2.5 py-1 text-[12px] font-medium cursor-pointer",
              dayFilter === "ALL"
                ? "border-[var(--ism-primary)] bg-[var(--ism-primary-soft)] text-[var(--ism-primary-text)]"
                : "border-[var(--ism-border)] text-[var(--ism-text-secondary)]"
            )}
          >
            All days
          </button>
          {indexed.workingDays.map((d) => (
            <button
              key={d.dayId}
              type="button"
              onClick={() => setDayFilter(String(d.dayOfWeek))}
              className={cn(
                "rounded-md border px-2.5 py-1 text-[12px] font-medium cursor-pointer",
                dayFilter === String(d.dayOfWeek)
                  ? "border-[var(--ism-primary)] bg-[var(--ism-primary-soft)] text-[var(--ism-primary-text)]"
                  : "border-[var(--ism-border)] text-[var(--ism-text-secondary)]"
              )}
            >
              {DAY_SHORT[d.dayOfWeek] ?? `D${d.dayOfWeek}`}
            </button>
          ))}
        </div>
        <span className="text-[12px] text-[var(--ism-text-muted)] tabular-nums">
          {columns.length} {mode === "classes" ? "class(es)" : "teacher(s)"} · {rows.length} slot row(s)
        </span>
      </div>

      <div className="overflow-auto max-h-[68vh] rounded-lg border border-[var(--ism-border)]">
        <table className="w-max min-w-full border-collapse text-left text-[11.5px]">
          <thead className="sticky top-0 z-20 bg-[var(--ism-surface)] shadow-[0_1px_0_var(--ism-border)]">
            <tr>
              <th className="sticky left-0 z-30 bg-[var(--ism-surface)] px-2.5 py-2 font-semibold text-[var(--ism-text-secondary)] border-r border-[var(--ism-border)] min-w-[106px]">
                Day / Slot
              </th>
              {columns.map((col) => (
                <th
                  key={col.id}
                  className={cn(
                    "px-2 py-2 font-semibold border-r border-[var(--ism-border)] align-top",
                    compact ? "min-w-[96px]" : "min-w-[148px] max-w-[200px]",
                    col.isPrincipal ? "bg-[var(--ism-primary-soft)]/50 text-[var(--ism-primary-text)]" : "text-[var(--ism-text)]"
                  )}
                >
                  {onSelectEntity ? (
                    <button
                      type="button"
                      onClick={() => onSelectEntity(col.id)}
                      className="block w-full whitespace-normal break-words text-left leading-snug hover:underline cursor-pointer"
                      title={`Open ${col.label} timetable`}
                    >
                      {col.label}
                    </button>
                  ) : (
                    <span className="block whitespace-normal break-words leading-snug">{col.label}</span>
                  )}
                  {!compact && col.sublabel && (
                    <span className="block text-[10px] font-normal text-[var(--ism-text-muted)]">
                      {col.sublabel}
                    </span>
                  )}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {rows.map((r) => {
              if (r.isBreak) {
                return (
                  <tr key={r.key} className="bg-[var(--ism-surface-muted)]/75">
                    <td className="sticky left-0 z-10 bg-[var(--ism-surface-muted)] px-2.5 py-1 text-[10.5px] font-medium text-[var(--ism-text-secondary)] border-r border-b border-[var(--ism-border)] whitespace-nowrap">
                      {r.dayLabel} · {r.label}
                    </td>
                    <td
                      colSpan={Math.max(columns.length, 1)}
                      className="px-2 py-1 text-center text-[10.5px] font-medium text-[var(--ism-text-muted)] border-b border-[var(--ism-border)]"
                    >
                      {r.label} ({r.timeRange})
                    </td>
                  </tr>
                );
              }

              return (
                <tr key={r.key} className="border-b border-[var(--ism-border)]">
                  <th
                    scope="row"
                    className="sticky left-0 z-10 bg-[var(--ism-surface)] px-2.5 py-1.5 font-medium text-[var(--ism-text-secondary)] border-r border-[var(--ism-border)] whitespace-nowrap tabular-nums"
                  >
                    <span className="font-semibold text-[var(--ism-text)]">{r.dayLabel}</span> {r.label}
                    {!compact && (
                      <span className="block text-[9.5px] font-normal text-[var(--ism-text-muted)]">
                        {r.timeRange}
                      </span>
                    )}
                  </th>
                  {columns.map((col) => {
                    const lesson: ScheduledLesson | undefined =
                      mode === "classes"
                        ? indexed.classSlotLesson.get(`${col.id}:${r.slotId}`)
                        : indexed.teacherSlotLesson.get(`${col.id}:${r.slotId}`);
                    const isChanged =
                      changedKeys && lesson
                        ? changedKeys.has(`${lesson.classSectionId}:${r.slotId}`)
                        : changedKeys
                          ? mode === "classes" && changedKeys.has(`${col.id}:${r.slotId}`)
                          : false;

                    if (lesson) {
                      const subj = indexed.subjectById.get(lesson.subjectId);
                      const teacherObj = indexed.teacherById.get(lesson.teacherId);
                      const partner =
                        mode === "classes"
                          ? formatTeacherLabel(teacherObj?.displayName, teacherObj?.teacherCode, teacherDisplayMode)
                          : indexed.classById.get(lesson.classSectionId)?.displayName ?? "";
                      return (
                        <td
                          key={col.id}
                          style={{ borderLeft: `3px solid ${subj?.colorHex ?? "#2563EB"}` }}
                          className={cn(
                            "border-r border-[var(--ism-border)] px-1.5 align-top",
                            compact ? "py-1" : "py-1.5",
                            isChanged ? "bg-[var(--ism-warning-bg)]" : "bg-[var(--ism-surface)]"
                          )}
                          title={`${subj?.name ?? ""} · ${partner}${lesson.locked ? " (Locked)" : ""}${lesson.durationPeriods === 2 ? " (Double)" : ""}`}
                        >
                          <div className="flex items-start justify-between gap-1">
                            <span className="break-words font-bold leading-snug text-[var(--ism-text)]">
                              {compact ? subj?.code ?? "—" : subj?.name ?? subj?.code ?? "—"}
                            </span>
                            {lesson.locked && (
                              <LockKeyhole className="mt-0.5 h-2.5 w-2.5 shrink-0 opacity-75" aria-label="Locked" />
                            )}
                          </div>
                          {!compact && (
                            <span className="mt-0.5 block whitespace-normal break-words text-[10.5px] leading-snug text-[var(--ism-text-secondary)]">
                              {partner}
                              {lesson.durationPeriods === 2 ? " · Double" : ""}
                            </span>
                          )}
                        </td>
                      );
                    }

                    const unavail =
                      mode === "classes"
                        ? indexed.classUnavail.get(col.id)?.has(r.slotId)
                        : indexed.teacherHardBlocked.get(col.id)?.has(r.slotId) ||
                          indexed.teacherAdminFree.get(col.id)?.has(r.slotId);

                    return (
                      <td
                        key={col.id}
                        className={cn(
                          "border-r border-[var(--ism-border)] px-1.5 py-1 text-center text-[10px]",
                          unavail
                            ? "bg-[var(--ism-warning-bg)]/70 text-[var(--ism-warning)]"
                            : "bg-[var(--ism-surface-muted)]/35 text-[var(--ism-text-muted)]"
                        )}
                      >
                        {unavail ? (compact ? "N/A" : "Unavail.") : compact ? "·" : "Free"}
                      </td>
                    );
                  })}
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>
    </div>
  );
}

