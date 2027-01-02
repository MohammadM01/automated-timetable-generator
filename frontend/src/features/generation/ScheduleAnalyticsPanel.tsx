import { useMemo, useState } from "react";
import { ArrowUpDown, Info } from "lucide-react";
import { Badge, Card } from "../../components/ui/Card";
import { DAY_SHORT } from "../../lib/schoolConfig/helpers";
import { cn, formatNumber } from "../../lib/utilities/cn";
import type { ScheduleAnalytics } from "./timetableTransform";

type SortKey = "name" | "allocated" | "free" | "gaps" | "unavailable";

export function ScheduleAnalyticsPanel({
  analytics,
  workingDayNumbers,
  classClashCount,
  teacherClashCount,
  onSelectTeacher,
  roomUtilizationText,
}: {
  analytics: ScheduleAnalytics;
  workingDayNumbers: number[];
  classClashCount: number;
  teacherClashCount: number;
  onSelectTeacher?: (teacherId: string) => void;
  roomUtilizationText?: string | null;
}) {
  const [sortKey, setSortKey] = useState<SortKey>("gaps");
  const [sortDir, setSortDir] = useState<"asc" | "desc">("desc");

  const toggleSort = (key: SortKey) => {
    if (sortKey === key) {
      setSortDir((d) => (d === "asc" ? "desc" : "asc"));
    } else {
      setSortKey(key);
      setSortDir(key === "name" ? "asc" : "desc");
    }
  };

  const sortedTeachers = useMemo(() => {
    const rows = analytics.teacherRows.slice();
    rows.sort((a, b) => {
      let cmp = 0;
      switch (sortKey) {
        case "name":
          cmp = a.displayName.localeCompare(b.displayName);
          break;
        case "allocated":
          cmp = a.allocated - b.allocated;
          break;
        case "free":
          cmp = a.freePeriods - b.freePeriods;
          break;
        case "gaps":
          cmp = a.internalIdleGaps - b.internalIdleGaps;
          break;
        case "unavailable":
          cmp = a.unavailablePeriods - b.unavailablePeriods;
          break;
      }
      return sortDir === "asc" ? cmp : -cmp;
    });
    return rows;
  }, [analytics.teacherRows, sortKey, sortDir]);

  const sortBtn = (label: string, key: SortKey, alignRight = true) => (
    <button
      type="button"
      onClick={() => toggleSort(key)}
      className={cn(
        "inline-flex items-center gap-1 font-medium text-[var(--ism-text-muted)] hover:text-[var(--ism-text)] cursor-pointer",
        alignRight && "ml-auto"
      )}
    >
      {label}
      <ArrowUpDown className="h-3 w-3 opacity-70" aria-hidden="true" />
    </button>
  );

  return (
    <div className="space-y-5">
      {/* KPI Overview */}
      <div className="grid grid-cols-2 gap-3 sm:grid-cols-4 lg:grid-cols-4">
        <Card className="p-3.5">
          <p className="text-[11.5px] text-[var(--ism-text-muted)]">Scheduled / Required</p>
          <p className="text-[20px] font-semibold tabular-nums text-[var(--ism-text)]">
            {formatNumber(analytics.totalScheduledPeriods)}/{formatNumber(analytics.totalRequiredPeriods)}
          </p>
          <p className="mt-0.5 text-[11px] text-[var(--ism-text-secondary)] tabular-nums">
            Unassigned: {formatNumber(analytics.unassignedPeriods)} · Locked: {formatNumber(analytics.totalLockedPeriods)}
          </p>
        </Card>

        <Card className="p-3.5">
          <p className="text-[11.5px] text-[var(--ism-text-muted)]">Schedule clashes</p>
          <div className="mt-1 flex flex-wrap gap-1.5">
            <Badge tone={teacherClashCount === 0 ? "success" : "danger"}>
              {teacherClashCount} teacher
            </Badge>
            <Badge tone={classClashCount === 0 ? "success" : "danger"}>
              {classClashCount} class
            </Badge>
          </div>
          <p className="mt-1 text-[11px] text-[var(--ism-text-secondary)]">
            Double blocks: {formatNumber(analytics.doubleBlockCount)} ({formatNumber(analytics.doubleBlockCount * 2)}P)
          </p>
        </Card>

        <Card className="p-3.5">
          <p className="text-[11.5px] text-[var(--ism-text-muted)]">Weekly teacher load</p>
          <p className="text-[20px] font-semibold tabular-nums text-[var(--ism-text)]">
            {analytics.avgTeacherWorkload.toFixed(1)} avg
          </p>
          <p className="mt-0.5 text-[11px] text-[var(--ism-text-secondary)] tabular-nums">
            Range: {analytics.minTeacherWorkload}–{analytics.maxTeacherWorkload}P · Principal:{" "}
            {analytics.principalAllocatedPeriods}
            {analytics.principalMaxWeekly != null ? `/${analytics.principalMaxWeekly}` : ""}P
          </p>
        </Card>

        <Card className="p-3.5">
          <p className="text-[11.5px] text-[var(--ism-text-muted)]">Internal idle gaps</p>
          <p className="text-[20px] font-semibold tabular-nums text-[var(--ism-text)]">
            {formatNumber(analytics.totalInternalIdleGaps)}
          </p>
          <p className="mt-0.5 text-[11px] text-[var(--ism-text-secondary)] tabular-nums">
            {analytics.excessiveGapTeacherCount > 0 ? (
              <span className="text-[var(--ism-warning)] font-medium">
                {analytics.excessiveGapTeacherCount} teacher(s) with ≥ 10 gaps
              </span>
            ) : (
              "No teacher has ≥ 10 gaps"
            )}
            {roomUtilizationText ? ` · ${roomUtilizationText}` : ""}
          </p>
        </Card>
      </div>

      {/* Plain-English Glossary */}
      <Card className="bg-[var(--ism-surface-muted)]/55 p-3.5">
        <div className="flex items-start gap-2 text-[12px] text-[var(--ism-text-secondary)]">
          <Info className="mt-0.5 h-4 w-4 shrink-0 text-[var(--ism-primary-text)]" aria-hidden="true" />
          <div className="grid gap-1.5 sm:grid-cols-2 lg:grid-cols-4 w-full">
            <p>
              <strong className="text-[var(--ism-text)]">Free period:</strong> Any open teaching slot with no assigned class.
            </p>
            <p>
              <strong className="text-[var(--ism-text)]">Internal idle gap:</strong> A free teaching slot sitting <em>between</em> two classes on the same day.
            </p>
            <p>
              <strong className="text-[var(--ism-text)]">Unavailable period:</strong> Time marked off-duty or blocked in teacher availability.
            </p>
            <p>
              <strong className="text-[var(--ism-text)]">Non-teaching break:</strong> Lunch, recess, assembly, or closed time — never counted as an idle gap.
            </p>
          </div>
        </div>
      </Card>

      {/* Sortable Teacher Workload Table */}
      <Card className="p-4 sm:p-5">
        <div className="mb-3 flex flex-wrap items-center justify-between gap-2">
          <h3 className="text-[15px] font-semibold text-[var(--ism-text)]">
            Teacher workload &amp; idle gaps ({analytics.teacherRows.length})
          </h3>
          {onSelectTeacher && (
            <span className="text-[11.5px] text-[var(--ism-text-muted)]">
              Click any teacher to open their weekly timetable
            </span>
          )}
        </div>
        <div className="overflow-auto max-h-[440px]">
          <table className="w-full min-w-[740px] text-left text-[12.5px]">
            <thead className="sticky top-0 z-10 bg-[var(--ism-surface)]">
              <tr className="border-b border-[var(--ism-border)] text-[11.5px] text-[var(--ism-text-muted)]">
                <th className="py-2 pr-3">{sortBtn("Teacher", "name", false)}</th>
                <th className="py-2 pr-3 text-right">{sortBtn("Load / Cap", "allocated")}</th>
                <th className="py-2 pr-3 text-right">{sortBtn("Internal gaps", "gaps")}</th>
                <th className="py-2 pr-3 text-right">{sortBtn("Free", "free")}</th>
                <th className="py-2 pr-3 text-right">{sortBtn("Unavail", "unavailable")}</th>
                {workingDayNumbers.map((d) => (
                  <th key={d} className="py-2 px-2 text-right">{DAY_SHORT[d] ?? `D${d}`}</th>
                ))}
              </tr>
            </thead>
            <tbody className="divide-y divide-[var(--ism-border)]">
              {sortedTeachers.map((t) => (
                <tr
                  key={t.teacherId}
                  onClick={onSelectTeacher ? () => onSelectTeacher(t.teacherId) : undefined}
                  className={cn(
                    t.principalProfile && "bg-[var(--ism-primary-soft)]/30",
                    onSelectTeacher && "cursor-pointer hover:bg-[var(--ism-surface-muted)]/70 transition-colors"
                  )}
                >
                  <td className="py-2 pr-3 font-medium text-[var(--ism-text)]">
                    {t.displayName}
                    {t.principalProfile && <Badge tone="brand" className="ml-1.5 text-[10px]">Principal</Badge>}
                  </td>
                  <td className="py-2 pr-3 text-right tabular-nums font-semibold">
                    {t.allocated}/{t.maxWeekly}
                  </td>
                  <td className="py-2 pr-3 text-right tabular-nums">
                    {t.internalIdleGaps >= 10 ? (
                      <Badge tone="warning">{t.internalIdleGaps}</Badge>
                    ) : (
                      <span className="text-[var(--ism-text-secondary)]">{t.internalIdleGaps}</span>
                    )}
                  </td>
                  <td className="py-2 pr-3 text-right tabular-nums text-[var(--ism-text-secondary)]">
                    {t.freePeriods}
                  </td>
                  <td className="py-2 pr-3 text-right tabular-nums text-[var(--ism-text-muted)]">
                    {t.unavailablePeriods}
                  </td>
                  {workingDayNumbers.map((d) => (
                    <td key={d} className="py-2 px-2 text-right tabular-nums text-[var(--ism-text-secondary)]">
                      {t.byDay[d] ?? 0}
                    </td>
                  ))}
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </Card>

      <div className="grid gap-5 lg:grid-cols-2">
        {/* Class-wise Coverage */}
        <Card className="p-4 sm:p-5">
          <h3 className="text-[15px] font-semibold text-[var(--ism-text)] mb-3">
            Class coverage ({analytics.classRows.length})
          </h3>
          <div className="max-h-[340px] overflow-auto">
            <table className="w-full text-left text-[12.5px]">
              <thead>
                <tr className="border-b border-[var(--ism-border)] text-[11.5px] text-[var(--ism-text-muted)]">
                  <th className="py-2 pr-3">Class</th>
                  <th className="py-2 pr-3 text-right">Sched / Req</th>
                  <th className="py-2 pr-3 text-right">Avail</th>
                  <th className="py-2 text-right">Unused</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-[var(--ism-border)]">
                {analytics.classRows.map((c) => (
                  <tr key={c.classSectionId}>
                    <td className="py-2 pr-3 font-medium text-[var(--ism-text)]">{c.displayName}</td>
                    <td className="py-2 pr-3 text-right tabular-nums">
                      {c.scheduled}/{c.required}
                    </td>
                    <td className="py-2 pr-3 text-right tabular-nums text-[var(--ism-text-secondary)]">
                      {c.available}
                    </td>
                    <td className="py-2 text-right tabular-nums text-[var(--ism-text-muted)]">{c.unused}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </Card>

        {/* Subject-wise Allocated Periods */}
        <Card className="p-4 sm:p-5">
          <h3 className="text-[15px] font-semibold text-[var(--ism-text)] mb-3">
            Subject distribution ({analytics.subjectRows.length})
          </h3>
          <div className="max-h-[340px] overflow-auto">
            <table className="w-full text-left text-[12.5px]">
              <thead>
                <tr className="border-b border-[var(--ism-border)] text-[11.5px] text-[var(--ism-text-muted)]">
                  <th className="py-2 pr-3">Subject</th>
                  <th className="py-2 pr-3 text-right">Allocated</th>
                  <th className="py-2 text-right">Double blocks</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-[var(--ism-border)]">
                {analytics.subjectRows.map((s) => (
                  <tr key={s.subjectId}>
                    <td className="py-2 pr-3">
                      <span className="inline-flex items-center gap-2 font-medium text-[var(--ism-text)]">
                        <span className="h-2.5 w-2.5 rounded-full" style={{ backgroundColor: s.colorHex }} />
                        {s.name} <span className="text-[11px] text-[var(--ism-text-muted)]">{s.code}</span>
                      </span>
                    </td>
                    <td className="py-2 pr-3 text-right tabular-nums font-semibold">{s.allocated}</td>
                    <td className="py-2 text-right tabular-nums text-[var(--ism-text-secondary)]">{s.doubleBlocks}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </Card>
      </div>
    </div>
  );
}
