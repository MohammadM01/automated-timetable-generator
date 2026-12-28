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
}

export interface TimetableSeparatorRow {
  kind: "separator";
  rowId: string;
  label: string;
  timeRange?: string;
}

export interface TimetablePeriodRow {
  kind: "period";
  rowId: string;
  label: string;
  timeRange?: string;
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
}

export interface TimetableEmptyCell {
  kind: "free" | "unavailable" | "nonexistent";
  label?: string;
  reason?: string;
}

export type TimetableCellData = TimetableLessonCell | TimetableEmptyCell;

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
