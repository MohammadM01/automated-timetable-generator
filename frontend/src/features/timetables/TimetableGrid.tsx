import React, { useState } from "react";
import { Coffee, LockKeyhole } from "lucide-react";
import { cn } from "../../lib/utilities/cn";
import type { TimetableCellData, TimetableDisplayModel, TimetableLessonCell } from "./types";

export interface SelectedLessonDetail {
  cell: TimetableLessonCell;
  dayLabel: string;
  periodLabel: string;
  contextTitle: string;
}

interface TimetableGridProps {
  model: TimetableDisplayModel;
  compact?: boolean;
  highlightCode?: string;
  activeDayIndex?: number;
  onSelectDay?: (index: number) => void;
  onSelectLesson?: (detail: SelectedLessonDetail) => void;
  showMobileDayTabs?: boolean;
  className?: string;
}

export function TimetableGrid({
  model,
  compact = false,
  highlightCode = "",
  activeDayIndex: controlledDay,
  onSelectDay,
  onSelectLesson,
  showMobileDayTabs = true,
  className,
}: TimetableGridProps) {
  const [internalDay, setInternalDay] = useState(0);
  const activeDay = controlledDay ?? internalDay;
  const setActiveDay = (idx: number) => {
    setInternalDay(idx);
    onSelectDay?.(idx);
  };

  const selectedDay = model.days[activeDay] ?? model.days[0];

  return (
    <div className={cn("w-full", className)}>
      {showMobileDayTabs && model.days.length > 1 && (
        <div
          className="no-print mb-3 flex gap-1 overflow-x-auto rounded-lg bg-[var(--ism-surface-muted)] p-1 lg:hidden"
          role="tablist"
          aria-label="Select weekday"
        >
          {model.days.map((d, idx) => (
            <button
              key={d.dayId}
              type="button"
              role="tab"
              aria-selected={activeDay === idx}
              onClick={() => setActiveDay(idx)}
              className={cn(
                "flex-1 min-w-[46px] rounded-md px-2 py-1.5 text-[12.5px] font-medium transition-all cursor-pointer whitespace-nowrap",
                activeDay === idx
                  ? "bg-[var(--ism-surface)] text-[var(--ism-primary-text)] shadow-[var(--ism-shadow-xs)]"
                  : "text-[var(--ism-text-secondary)] hover:text-[var(--ism-text)]"
              )}
            >
              {d.shortLabel}
            </button>
          ))}
        </div>
      )}

      {/* Mobile full-width single-day card list (< lg) — zero squished table columns! */}
      {selectedDay && (
        <div className="space-y-2 lg:hidden">
          {model.rows.map((row) => {
            if (row.kind === "separator") {
              return (
                <div
                  key={row.rowId}
                  className="flex items-center justify-center gap-1.5 rounded-lg bg-[var(--ism-surface-muted)] py-1.5 text-[12px] font-medium text-[var(--ism-text-secondary)]"
                >
                  <Coffee className="h-3.5 w-3.5 shrink-0" aria-hidden="true" />
                  {row.label}
                  {row.timeRange && <span className="text-[var(--ism-text-muted)]">· {row.timeRange}</span>}
                </div>
              );
            }

            const cell: TimetableCellData = model.cells[`${selectedDay.dayId}:${row.rowId}`] ?? {
              kind: "nonexistent",
            };

            return (
              <div key={row.rowId} className="grid grid-cols-[64px_1fr] items-stretch gap-2.5">
                <div className="flex flex-col items-center justify-center rounded-lg bg-[var(--ism-surface-muted)]/60 px-1.5 py-2 text-center tabular-nums">
                  <span className="text-[12.5px] font-semibold text-[var(--ism-text)]">{row.label}</span>
                  {row.timeRange && (
                    <span className="mt-0.5 text-[10px] leading-tight text-[var(--ism-text-muted)]">
                      {row.timeRange.split("–")[0]}
                    </span>
                  )}
                </div>
                {cell.kind === "nonexistent" ? (
                  <div className="ism-closed-hatch flex min-h-[52px] items-center justify-center rounded-lg text-[12px] text-[var(--ism-text-muted)]">
                    No period
                  </div>
                ) : cell.kind === "unavailable" ? (
                  <div className="flex min-h-[52px] items-center justify-center rounded-lg border border-dashed border-[var(--ism-warning-border)] bg-[var(--ism-warning-bg)] px-3 text-[12.5px] font-medium text-[var(--ism-warning)]">
                    {cell.label || "Unavailable"}
                  </div>
                ) : cell.kind === "free" ? (
                  <div className="flex min-h-[52px] items-center justify-center rounded-lg border border-dashed border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/45 text-[12.5px] text-[var(--ism-text-muted)]">
                    Free period
                  </div>
                ) : cell.kind === "lesson" ? (
                  <button
                    type="button"
                    onClick={() =>
                      onSelectLesson?.({
                        cell,
                        dayLabel: selectedDay.label,
                        periodLabel: row.label,
                        contextTitle: model.title,
                      })
                    }
                    style={{ "--lesson-color": cell.color } as React.CSSProperties}
                    className={cn(
                      "ism-lesson-card flex min-h-[52px] w-full flex-col items-start justify-center rounded-lg pl-3.5 pr-8 text-left cursor-pointer",
                      highlightCode && highlightCode !== cell.subjectCode && "opacity-25",
                      highlightCode === cell.subjectCode && "ring-2 ring-[var(--lesson-color)]"
                    )}
                  >
                    <span className="text-[14px] font-semibold leading-tight">{cell.subjectName}</span>
                    <span className="mt-0.5 text-[12px] text-[var(--ism-text-secondary)] leading-tight">
                      {cell.secondaryLabel}
                      {cell.isDouble ? " · Mandatory double" : ""}
                    </span>
                    {cell.locked && (
                      <LockKeyhole
                        className="absolute right-2.5 top-1/2 -translate-y-1/2 h-3.5 w-3.5 opacity-80"
                        aria-label="Locked lesson"
                      />
                    )}
                  </button>
                ) : null}
              </div>
            );
          })}
        </div>
      )}

      {/* Desktop full multi-day table (lg+) */}
      <div className="hidden overflow-x-auto lg:block">
        <table className="w-full table-fixed border-separate border-spacing-[5px]">
          <thead>
            <tr>
              <th className="w-[72px] py-1.5 text-center text-[11.5px] font-semibold uppercase tracking-[0.04em] text-[var(--ism-text-secondary)]">
                Period
              </th>
              {model.days.map((d) => (
                <th
                  key={d.dayId}
                  className="py-1.5 text-center text-[12.5px] font-semibold text-[var(--ism-text-secondary)]"
                >
                  <span className="hidden xl:inline">{d.label}</span>
                  <span className="xl:hidden">{d.shortLabel}</span>
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {model.rows.map((row) => {
              if (row.kind === "separator") {
                return (
                  <tr key={row.rowId}>
                    <td
                      colSpan={model.days.length + 1}
                      className="rounded-md bg-[var(--ism-surface-muted)] py-1 text-center text-[11.5px] font-medium text-[var(--ism-text-secondary)]"
                    >
                      <span className="inline-flex items-center gap-1.5">
                        <Coffee className="h-3 w-3 shrink-0" aria-hidden="true" />
                        {row.label}
                        {row.timeRange && <span className="text-[var(--ism-text-muted)]">· {row.timeRange}</span>}
                      </span>
                    </td>
                  </tr>
                );
              }

              return (
                <tr key={row.rowId}>
                  <th
                    scope="row"
                    className="text-center align-middle text-[12px] font-semibold text-[var(--ism-text-secondary)] tabular-nums"
                  >
                    <div>{row.label}</div>
                    {row.timeRange && !compact && (
                      <div className="text-[10px] font-normal text-[var(--ism-text-muted)]">
                        {row.timeRange}
                      </div>
                    )}
                  </th>
                  {model.days.map((d) => {
                    const cell: TimetableCellData = model.cells[`${d.dayId}:${row.rowId}`] ?? {
                      kind: "nonexistent",
                    };

                    return (
                      <td key={d.dayId} className="align-top">
                        {cell.kind === "nonexistent" ? (
                          <div
                            aria-label="No period scheduled"
                            className={cn(
                              "ism-closed-hatch flex w-full items-center justify-center rounded-[7px] text-[12px] text-[var(--ism-text-muted)]",
                              compact ? "h-[34px]" : "h-[54px]"
                            )}
                          >
                            —
                          </div>
                        ) : cell.kind === "unavailable" ? (
                          <div
                            className={cn(
                              "flex w-full items-center justify-center rounded-[7px] border border-dashed border-[var(--ism-warning-border)] bg-[var(--ism-warning-bg)] px-2 text-center text-[11.5px] font-medium text-[var(--ism-warning)]",
                              compact ? "h-[34px]" : "h-[54px]"
                            )}
                          >
                            {cell.label || "Unavailable"}
                          </div>
                        ) : cell.kind === "free" ? (
                          <div
                            className={cn(
                              "flex w-full items-center justify-center rounded-[7px] border border-dashed border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/55 text-[11.5px] text-[var(--ism-text-muted)]",
                              compact ? "h-[34px]" : "h-[54px]"
                            )}
                          >
                            {compact ? "Free" : "Free period"}
                          </div>
                        ) : cell.kind === "lesson" ? (
                          <button
                            type="button"
                            onClick={() =>
                              onSelectLesson?.({
                                cell,
                                dayLabel: d.label,
                                periodLabel: row.label,
                                contextTitle: model.title,
                              })
                            }
                            style={{ "--lesson-color": cell.color } as React.CSSProperties}
                            className={cn(
                              "ism-lesson-card flex w-full flex-col items-start justify-center rounded-[7px] pl-3 pr-2 text-left cursor-pointer",
                              compact ? "h-[34px]" : "h-[54px]",
                              highlightCode && highlightCode !== cell.subjectCode && "opacity-25",
                              highlightCode === cell.subjectCode && "ring-2 ring-[var(--lesson-color)]"
                            )}
                          >
                            <span
                              className={cn(
                                "w-full truncate font-semibold tracking-[-0.01em] leading-tight",
                                compact ? "text-[12px]" : "text-[13px]",
                                cell.locked && "pr-4"
                              )}
                            >
                              {cell.subjectName}
                            </span>
                            {!compact && (
                              <span className="mt-0.5 w-full truncate text-[11.5px] text-[var(--ism-text-secondary)] leading-tight">
                                {cell.secondaryLabel}
                                {cell.isDouble ? " · Double" : ""}
                              </span>
                            )}
                            {cell.locked && (
                              <LockKeyhole
                                className="absolute right-2 top-2 h-3 w-3 opacity-80"
                                aria-label="Locked lesson"
                              />
                            )}
                          </button>
                        ) : null}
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
