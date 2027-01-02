/*
 * Calendar-agnostic display model for reusable TimetableGrid components.
 * Makes zero assumptions about working-day counts, Monday-first ordering,
 * identical day lengths, fixed slot durations, or number of breaks per day.
 */

export interface TimetableDayColumn {
  dayId: string;
  label: string;
  shortLabel: string;
  isClosed?: boolean;
  /** Dynamic weekday window & period summary, e.g. "12:00–17:30 · 9P" or "10:00–13:00 · 5P" */
  dayScheduleSummary?: string;
}

export interface TimetableSeparatorRow {
  kind: "separator";
  rowId: string;
  label: string;
  timeRange?: string;
  variesByDay?: boolean;
}

export interface TimetablePeriodRow {
  kind: "period";
  rowId: string;
  label: string;
  timeRange?: string;
  variesByDay?: boolean;
}

export type TimetableRow = TimetablePeriodRow | TimetableSeparatorRow;

export interface TimetableLessonCell {
  kind: "lesson";
  subjectCode: string;
  subjectName: string;
  secondaryLabel: string;
  color: string;
  locked?: boolean;
  isDouble?: boolean;
  doublePosition?: "start" | "end";
  weeklyCount?: number;
  notes?: string;
  /** Exact day-specific slot range, e.g. "10:00–10:36" on Friday vs "12:00–12:36" Mon–Thu */
  slotTimeRange?: string;
}

export interface TimetableEmptyCell {
  kind: "free" | "unavailable" | "nonexistent";
  label?: string;
  reason?: string;
  slotTimeRange?: string;
}

export interface TimetableSeparatorCell {
  kind: "separator";
  label: string;
  timeRange?: string;
}

export type TimetableCellData = TimetableLessonCell | TimetableEmptyCell | TimetableSeparatorCell;

export interface TimetableDisplayModel {
  id: string;
  title: string;
  subtitle?: string;
  days: TimetableDayColumn[];
  rows: TimetableRow[];
  /** Keyed by `${dayId}:${rowId}` */
  cells: Record<string, TimetableCellData>;
  teachingPeriodCount: number;
  legend: Array<{ code: string; label: string; color: string }>;
}

export interface QualityMetricRow {
  id: string;
  label: string;
  description?: string;
  initialRaw: number;
  finalRaw: number;
  weight: number;
}
