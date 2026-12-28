import React from "react";
import { CalendarDays, Clock, Highlighter, LockKeyhole, Layers } from "lucide-react";
import { Dialog } from "../../components/ui/Dialog";
import { Badge } from "../../components/ui/Card";
import { cn } from "../../lib/utilities/cn";
import type { QualityMetricRow } from "./types";
import type { SelectedLessonDetail } from "./TimetableGrid";

export function LessonDetailsDialog({
  detail,
  onClose,
}: {
  detail: SelectedLessonDetail | null;
  onClose: () => void;
}) {
  return (
    <Dialog
      open={detail !== null}
      onClose={onClose}
      title={detail?.cell.subjectName ?? ""}
      description={detail ? `${detail.dayLabel} · ${detail.periodLabel}` : undefined}
    >
      {detail && (
        <div className="space-y-4">
          <div className="flex flex-wrap gap-2">
            <Badge tone="brand">{detail.cell.subjectCode}</Badge>
            {detail.cell.locked && (
              <Badge tone="warning">
                <LockKeyhole className="h-3 w-3" /> Locked placement
              </Badge>
            )}
            {detail.cell.isDouble && (
              <Badge tone="info">
                <Layers className="h-3 w-3" /> Mandatory double
              </Badge>
            )}
          </div>
          <dl className="divide-y divide-[var(--ism-border)] rounded-xl border border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/45 text-[13.5px]">
            <div className="flex items-center justify-between gap-4 px-3.5 py-2.5">
              <dt className="flex items-center gap-2 text-[var(--ism-text-secondary)]">
                <CalendarDays className="h-4 w-4" /> Context
              </dt>
              <dd className="font-medium text-[var(--ism-text)]">{detail.contextTitle}</dd>
            </div>
            {detail.cell.secondaryLabel && (
              <div className="flex items-center justify-between gap-4 px-3.5 py-2.5">
                <dt className="text-[var(--ism-text-secondary)]">Assigned</dt>
                <dd className="font-medium text-[var(--ism-text)]">{detail.cell.secondaryLabel}</dd>
              </div>
            )}
            {typeof detail.cell.weeklyCount === "number" && (
              <div className="flex items-center justify-between gap-4 px-3.5 py-2.5">
                <dt className="flex items-center gap-2 text-[var(--ism-text-secondary)]">
                  <Clock className="h-4 w-4" /> Weekly periods
                </dt>
                <dd className="font-medium text-[var(--ism-text)] tabular-nums">
                  {detail.cell.weeklyCount}
                </dd>
              </div>
            )}
          </dl>
          {detail.cell.notes && (
            <p className="text-[13px] text-[var(--ism-text-secondary)] leading-relaxed">
              {detail.cell.notes}
            </p>
          )}
        </div>
      )}
    </Dialog>
  );
}

export function SubjectLegend({
  items,
  selectedCode,
  onSelect,
}: {
  items: Array<{ code: string; label: string; color: string }>;
  selectedCode: string;
  onSelect: (code: string) => void;
}) {
  return (
    <div className="no-print flex flex-wrap items-center gap-1.5 text-[12px] text-[var(--ism-text-secondary)]">
      <span className="mr-1 inline-flex items-center gap-1.5 font-medium">
        <Highlighter className="h-3.5 w-3.5" aria-hidden="true" /> Highlight
      </span>
      {items.map((it) => {
        const active = selectedCode === it.code;
        return (
          <button
            key={it.code}
            type="button"
            aria-pressed={active}
            onClick={() => onSelect(active ? "" : it.code)}
            className={cn(
              "inline-flex items-center gap-1.5 rounded-md border px-2 py-1 text-[12px] font-medium transition-colors cursor-pointer",
              active
                ? "border-[var(--ism-border-strong)] bg-[var(--ism-surface-muted)] text-[var(--ism-text)]"
                : "border-transparent hover:bg-[var(--ism-surface-muted)] hover:text-[var(--ism-text)]"
            )}
          >
            <span
              className="h-2.5 w-2.5 rounded-[3px] shrink-0"
              style={{ backgroundColor: it.color }}
              aria-hidden="true"
            />
            {it.label}
          </button>
        );
      })}
    </div>
  );
}

export function QualityComparison({
  initialPenalty,
  finalPenalty,
  metrics,
  subtitle,
  action,
}: {
  initialPenalty: number;
  finalPenalty: number;
  metrics: QualityMetricRow[];
  subtitle: string;
  action?: React.ReactNode;
}) {
  const reduction = initialPenalty - finalPenalty;
  const pct = initialPenalty > 0 ? ((reduction / initialPenalty) * 100).toFixed(2) : null;

  return (
    <div className="rounded-2xl border border-[var(--ism-border)] bg-[var(--ism-surface)] p-5 sm:p-7 shadow-[var(--ism-shadow-sm)]">
      <div className="rounded-xl border border-[var(--ism-primary)]/20 bg-[var(--ism-primary)] p-5 sm:p-6 text-white">
        <p className="text-[12.5px] font-medium text-white/80">School-wide weighted penalty (lower is better)</p>
        <div className="mt-1.5 flex flex-wrap items-baseline gap-3">
          <span className="text-[28px] sm:text-[34px] font-semibold tracking-[-0.03em] tabular-nums">
            {initialPenalty.toLocaleString("en-IN")} → {finalPenalty.toLocaleString("en-IN")}
          </span>
          {pct && (
            <span className="rounded-full bg-white/18 px-2.5 py-0.5 text-[12.5px] font-medium tabular-nums">
              {pct}% lower penalty
            </span>
          )}
        </div>
        <p className="mt-2 text-[13px] text-white/85">{subtitle}</p>
      </div>

      <div className="mt-6">
        <h3 className="text-[17px] font-semibold tracking-[-0.02em] text-[var(--ism-text)]">
          Before and after breakdown
        </h3>
        <p className="mt-1 text-[13px] text-[var(--ism-text-secondary)]">
          Raw penalty counts across the synthetic school. Each row scales relative to its initial value.
        </p>

        <div className="mt-4 divide-y divide-[var(--ism-border)]">
          {metrics.map((m) => {
            const maxVal = Math.max(m.initialRaw, m.finalRaw, 1);
            const initPct = (m.initialRaw / maxVal) * 100;
            const finalPct = (m.finalRaw / maxVal) * 100;
            const delta = m.finalRaw - m.initialRaw;
            return (
              <div key={m.id} className="grid gap-3 py-4 sm:grid-cols-[200px_1fr] sm:items-center">
                <div>
                  <p className="text-[13.5px] font-semibold text-[var(--ism-text)]">{m.label}</p>
                  <p className="text-[12px] text-[var(--ism-text-muted)] tabular-nums">
                    Weight {m.weight} · {delta <= 0 ? `${delta}` : `+${delta}`} raw
                  </p>
                </div>
                <div className="space-y-2">
                  <div className="flex items-center gap-3">
                    <div className="h-2.5 flex-1 overflow-hidden rounded-full bg-[var(--ism-surface-muted)]">
                      <div
                        className="h-full rounded-full bg-[var(--ism-border-strong)] transition-all duration-300"
                        style={{ width: `${Math.max(initPct, 2)}%` }}
                      />
                    </div>
                    <span className="w-[78px] text-right text-[12.5px] text-[var(--ism-text-secondary)] tabular-nums">
                      {m.initialRaw} initial
                    </span>
                  </div>
                  <div className="flex items-center gap-3">
                    <div className="h-2.5 flex-1 overflow-hidden rounded-full bg-[var(--ism-surface-muted)]">
                      <div
                        className="h-full rounded-full bg-[var(--ism-primary)] transition-all duration-300"
                        style={{ width: `${Math.max(finalPct, 2)}%` }}
                      />
                    </div>
                    <span className="w-[78px] text-right text-[12.5px] font-semibold text-[var(--ism-text)] tabular-nums">
                      {m.finalRaw} opt.
                    </span>
                  </div>
                </div>
              </div>
            );
          })}
        </div>
      </div>

      {action && <div className="mt-6">{action}</div>}
    </div>
  );
}
