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

      {/* Mobile full-width single-day card list (< lg) — full teacher names wrap naturally */}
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
              <div key={row.rowId} className="grid grid-cols-[68px_1fr] items-stretch gap-2.5">
                <div className="flex flex-col items-center justify-center rounded-lg bg-[var(--ism-surface-muted)]/60 px-1.5 py-2 text-center tabular-nums">
                  <span className="text-[12.5px] font-semibold text-[var(--ism-text)]">{row.label}</span>
                  {row.timeRange && (
                    <span className="mt-0.5 text-[10px] leading-tight text-[var(--ism-text-muted)]">
                      {row.timeRange.split("–")[0]}
                    </span>
                  )}
                </div>
                {cell.kind === "nonexistent" ? (
                  <div className="ism-closed-hatch flex min-h-[56px] items-center justify-center rounded-lg text-[12px] text-[var(--ism-text-muted)]">
                    No period
                  </div>
                ) : cell.kind === "unavailable" ? (
                  <div className="flex min-h-[56px] items-center justify-center rounded-lg border border-dashed border-[var(--ism-warning-border)] bg-[var(--ism-warning-bg)] px-3 text-[12.5px] font-medium text-[var(--ism-warning)]">
                    {cell.label || "Unavailable"}
                  </div>
                ) : cell.kind === "free" ? (
                  <div className="flex min-h-[56px] items-center justify-center rounded-lg border border-dashed border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/45 text-[12.5px] text-[var(--ism-text-muted)]">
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
                      "ism-lesson-card relative flex min-h-[58px] w-full flex-col items-start justify-center rounded-lg pl-3.5 pr-8 py-2 text-left cursor-pointer",
                      highlightCode && highlightCode !== cell.subjectCode && "opacity-25",
                      highlightCode === cell.subjectCode && "ring-2 ring-[var(--lesson-color)]"
                    )}
                  >
                    <span className="w-full break-words text-[14px] font-bold leading-snug text-[var(--ism-text)]">
                      {cell.subjectName}
                    </span>
                    <span className="mt-0.5 w-full break-words text-[12px] leading-snug text-[var(--ism-text-secondary)]">
                      {cell.secondaryLabel}
                    </span>
                    {cell.isDouble && (
                      <span className="mt-1 inline-flex rounded bg-[var(--ism-primary-soft)] px-1.5 py-0.5 text-[10px] font-semibold text-[var(--ism-primary-text)]">
                        Double period
                      </span>
                    )}
                    {cell.locked && (
                      <LockKeyhole
                        className="absolute right-2.5 top-2.5 h-3.5 w-3.5 opacity-80"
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

      {/* Desktop full multi-day table (lg+) — sticky headers, auto row height, natural wrapping */}
      <div className="hidden overflow-auto lg:block max-h-[75vh] rounded-lg">
        <table className="w-full min-w-[780px] border-separate border-spacing-[5px]">
          <thead className="sticky top-0 z-20 bg-[var(--ism-surface)]">
            <tr>
              <th className="sticky left-0 z-30 w-[82px] bg-[var(--ism-surface)] py-2 text-center text-[11.5px] font-semibold uppercase tracking-[0.04em] text-[var(--ism-text-secondary)]">
                Period
              </th>
              {model.days.map((d) => (
                <th
                  key={d.dayId}
                  className="bg-[var(--ism-surface)] py-2 text-center text-[12.5px] font-semibold text-[var(--ism-text-secondary)]"
                >
                  <span>{d.label}</span>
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
                      className="rounded-md bg-[var(--ism-surface-muted)] py-1.5 text-center text-[11.5px] font-medium text-[var(--ism-text-secondary)]"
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
                    className="sticky left-0 z-10 bg-[var(--ism-surface)] px-1 py-2 text-center align-middle text-[12px] font-semibold text-[var(--ism-text-secondary)] tabular-nums"
                  >
                    <div>{row.label}</div>
                    {row.timeRange && !compact && (
                      <div className="mt-0.5 text-[10px] font-normal text-[var(--ism-text-muted)]">
                        {row.timeRange}
                      </div>
                    )}
                  </th>
                  {model.days.map((d) => {
                    const cell: TimetableCellData = model.cells[`${d.dayId}:${row.rowId}`] ?? {
                      kind: "nonexistent",
                    };

                    return (
                      <td key={d.dayId} className="align-top min-w-[132px]">
                        {cell.kind === "nonexistent" ? (
                          <div
                            aria-label="No period scheduled"
                            className={cn(
                              "ism-closed-hatch flex w-full items-center justify-center rounded-[7px] text-[12px] text-[var(--ism-text-muted)]",
                              compact ? "min-h-[38px]" : "min-h-[62px]"
                            )}
                          >
                            —
                          </div>
                        ) : cell.kind === "unavailable" ? (
                          <div
                            className={cn(
                              "flex w-full items-center justify-center rounded-[7px] border border-dashed border-[var(--ism-warning-border)] bg-[var(--ism-warning-bg)] px-2 py-2 text-center text-[11.5px] font-medium text-[var(--ism-warning)]",
                              compact ? "min-h-[38px]" : "min-h-[62px]"
                            )}
                          >
                            {cell.label || "Unavailable"}
                          </div>
                        ) : cell.kind === "free" ? (
                          <div
                            className={cn(
                              "flex w-full items-center justify-center rounded-[7px] border border-dashed border-[var(--ism-border)] bg-[var(--ism-surface-muted)]/55 text-[11.5px] text-[var(--ism-text-muted)]",
                              compact ? "min-h-[38px]" : "min-h-[62px]"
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
                              "ism-lesson-card relative flex h-full w-full flex-col items-start justify-center rounded-[7px] pl-3 pr-2.5 text-left cursor-pointer",
                              compact ? "min-h-[40px] py-1.5" : "min-h-[62px] py-2",
                              highlightCode && highlightCode !== cell.subjectCode && "opacity-25",
                              highlightCode === cell.subjectCode && "ring-2 ring-[var(--lesson-color)]"
                            )}
                          >
                            <span
                              className={cn(
                                "w-full break-words font-bold tracking-[-0.01em] leading-snug text-[var(--ism-text)]",
                                compact ? "text-[12px]" : "text-[13px]",
                                cell.locked && "pr-4"
                              )}
                            >
                              {cell.subjectName}
                            </span>
                            {!compact && (
                              <span className="mt-0.5 w-full whitespace-normal break-words text-[11.5px] text-[var(--ism-text-secondary)] leading-snug">
                                {cell.secondaryLabel}
                              </span>
                            )}
                            {!compact && cell.isDouble && (
                              <span className="mt-1 inline-flex rounded bg-[var(--ism-primary-soft)] px-1.5 py-0.5 text-[9.5px] font-semibold text-[var(--ism-primary-text)]">
                                Double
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
