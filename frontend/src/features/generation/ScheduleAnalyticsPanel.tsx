import { Badge, Card } from "../../components/ui/Card";
import { DAY_SHORT } from "../../lib/schoolConfig/helpers";
import { formatNumber } from "../../lib/utilities/cn";
import type { ScheduleAnalytics } from "./timetableTransform";

export function ScheduleAnalyticsPanel({
  analytics,
  workingDayNumbers,
  classClashCount,
  teacherClashCount,
}: {
  analytics: ScheduleAnalytics;
  workingDayNumbers: number[];
  classClashCount: number;
  teacherClashCount: number;
}) {
  return (
    <div className="space-y-5">
      <div className="grid grid-cols-2 gap-3 sm:grid-cols-3 lg:grid-cols-6">
        <Card className="p-3.5">
          <p className="text-[11.5px] text-[var(--ism-text-muted)]">Scheduled / Required</p>
          <p className="text-[20px] font-semibold tabular-nums">
            {formatNumber(analytics.totalScheduledPeriods)}/{formatNumber(analytics.totalRequiredPeriods)}
          </p>
        </Card>
        <Card className="p-3.5">
          <p className="text-[11.5px] text-[var(--ism-text-muted)]">Locked periods</p>
          <p className="text-[20px] font-semibold tabular-nums">{formatNumber(analytics.totalLockedPeriods)}</p>
        </Card>
        <Card className="p-3.5">
          <p className="text-[11.5px] text-[var(--ism-text-muted)]">Generated periods</p>
          <p className="text-[20px] font-semibold tabular-nums">{formatNumber(analytics.totalGeneratedPeriods)}</p>
        </Card>
        <Card className="p-3.5">
          <p className="text-[11.5px] text-[var(--ism-text-muted)]">Double blocks</p>
          <p className="text-[20px] font-semibold tabular-nums">{formatNumber(analytics.doubleBlockCount)}</p>
        </Card>
        <Card className="p-3.5">
          <p className="text-[11.5px] text-[var(--ism-text-muted)]">Principal load</p>
          <p className="text-[20px] font-semibold tabular-nums">
            {analytics.principalAllocatedPeriods}
            {analytics.principalMaxWeekly != null ? `/${analytics.principalMaxWeekly}` : ""}
          </p>
        </Card>
        <Card className="p-3.5">
          <p className="text-[11.5px] text-[var(--ism-text-muted)]">Detected clashes</p>
          <div className="mt-1">
            {classClashCount === 0 && teacherClashCount === 0 ? (
              <Badge tone="success">0 clashes</Badge>
            ) : (
              <Badge tone="danger">{classClashCount + teacherClashCount} clash(es)</Badge>
            )}
          </div>
        </Card>
      </div>

      <div className="grid gap-5 lg:grid-cols-2">
        {/* Class-wise Coverage */}
        <Card className="p-4 sm:p-5">
          <h3 className="text-[15px] font-semibold text-[var(--ism-text)] mb-3">
            Class-wise coverage ({analytics.classRows.length})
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
            Subject-wise allocation ({analytics.subjectRows.length})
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

      {/* Teacher-wise Weekly & Daily Distribution */}
      <Card className="p-4 sm:p-5">
        <h3 className="text-[15px] font-semibold text-[var(--ism-text)] mb-3">
          Teacher-wise weekly &amp; daily workload ({analytics.teacherRows.length})
        </h3>
        <div className="overflow-auto max-h-[420px]">
          <table className="w-full min-w-[680px] text-left text-[12.5px]">
            <thead className="sticky top-0 bg-[var(--ism-surface)]">
              <tr className="border-b border-[var(--ism-border)] text-[11.5px] text-[var(--ism-text-muted)]">
                <th className="py-2 pr-3">Teacher</th>
                <th className="py-2 pr-3 text-right">Alloc / Cap</th>
                <th className="py-2 pr-3 text-right">Free</th>
                <th className="py-2 pr-3 text-right">Unavail</th>
                {workingDayNumbers.map((d) => (
                  <th key={d} className="py-2 px-2 text-right">{DAY_SHORT[d] ?? `D${d}`}</th>
                ))}
              </tr>
            </thead>
            <tbody className="divide-y divide-[var(--ism-border)]">
              {analytics.teacherRows.map((t) => (
                <tr key={t.teacherId} className={t.principalProfile ? "bg-[var(--ism-primary-soft)]/30" : undefined}>
                  <td className="py-2 pr-3 font-medium text-[var(--ism-text)]">
                    {t.displayName}
                    {t.principalProfile && <Badge tone="brand" className="ml-1.5 text-[10px]">Principal</Badge>}
                  </td>
                  <td className="py-2 pr-3 text-right tabular-nums font-semibold">
                    {t.allocated}/{t.maxWeekly}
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
    </div>
  );
}

