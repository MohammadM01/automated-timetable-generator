import type { LessonBlockDto, SoftWeightsDto, SubjectCategory } from "../../types/schoolConfigApi";

export const DAY_NAMES: Record<number, string> = {
  1: "Monday",
  2: "Tuesday",
  3: "Wednesday",
  4: "Thursday",
  5: "Friday",
  6: "Saturday",
  7: "Sunday",
};

export const DAY_SHORT: Record<number, string> = {
  1: "Mon",
  2: "Tue",
  3: "Wed",
  4: "Thu",
  5: "Fri",
  6: "Sat",
  7: "Sun",
};

export const SUBJECT_CATEGORIES: Array<{ value: SubjectCategory; label: string }> = [
  { value: "CORE", label: "Core" },
  { value: "PRACTICAL", label: "Practical / Lab" },
  { value: "ELECTIVE", label: "Elective" },
  { value: "CO_CURRICULAR", label: "Co-curricular" },
];

export const SUBJECT_COLOR_SWATCHES = [
  "#2563EB",
  "#0891B2",
  "#059669",
  "#D97706",
  "#DC2626",
  "#7C3AED",
  "#DB2777",
  "#475569",
];

export function computeSinglePeriods(weeklyPeriods: number, doubleBlocks: number): number {
  return weeklyPeriods - doubleBlocks * 2;
}

export function buildLessonBlocks(weeklyPeriods: number, doubleBlocks: number): {
  valid: boolean;
  error: string | null;
  singlePeriods: number;
  blocks: LessonBlockDto[];
} {
  if (!Number.isInteger(weeklyPeriods) || weeklyPeriods < 0 || weeklyPeriods > 168) {
    return { valid: false, error: "Weekly periods must be between 0 and 168.", singlePeriods: 0, blocks: [] };
  }
  if (!Number.isInteger(doubleBlocks) || doubleBlocks < 0) {
    return { valid: false, error: "Double blocks cannot be negative.", singlePeriods: 0, blocks: [] };
  }
  const singlePeriods = computeSinglePeriods(weeklyPeriods, doubleBlocks);
  if (singlePeriods < 0) {
    return {
      valid: false,
      error: `${doubleBlocks} double block(s) need ${doubleBlocks * 2} periods, exceeding ${weeklyPeriods} weekly periods.`,
      singlePeriods,
      blocks: [],
    };
  }
  const blocks: LessonBlockDto[] = [];
  if (singlePeriods > 0) blocks.push({ durationPeriods: 1, count: singlePeriods });
  if (doubleBlocks > 0) blocks.push({ durationPeriods: 2, count: doubleBlocks });
  return { valid: true, error: null, singlePeriods, blocks };
}

export function parseCustomDivisionLabels(raw: string): string[] {
  const seen = new Set<string>();
  const labels: string[] = [];
  for (const part of raw.split(/[\n,;]+/)) {
    const trimmed = part.trim();
    if (!trimmed) continue;
    const key = trimmed.toUpperCase();
    if (seen.has(key)) continue;
    seen.add(key);
    labels.push(trimmed);
  }
  return labels;
}

export function formatCategoryLabel(category: SubjectCategory): string {
  return SUBJECT_CATEGORIES.find((c) => c.value === category)?.label ?? category;
}

export function humanizeCode(code: string): string {
  return code
    .toLowerCase()
    .split("_")
    .filter(Boolean)
    .map((part) => part.charAt(0).toUpperCase() + part.slice(1))
    .join(" ");
}

export const SOFT_WEIGHT_META: Array<{
  key: keyof SoftWeightsDto;
  label: string;
  description: string;
}> = [
  {
    key: "balancedDailyLoad",
    label: "Balanced daily teacher load",
    description: "Evens out how many lessons each teacher handles across working days.",
  },
  {
    key: "minimizeTeacherGaps",
    label: "Minimize teacher idle gaps",
    description: "Reduces isolated empty periods trapped between a teacher's classes.",
  },
  {
    key: "subjectDistribution",
    label: "Spread subjects across days",
    description: "Avoids clustering the same subject heavily on one day when days are available.",
  },
  {
    key: "preferredMorningSubjects",
    label: "Prefer morning slots for marked subjects",
    description: "Rewards placing subjects marked PREFERRED in preferred/earlier periods.",
  },
  {
    key: "avoidLateSubjects",
    label: "Avoid late/avoided subject slots",
    description: "Penalizes placing subjects in slots marked AVOIDED.",
  },
  {
    key: "preferredTeacherPeriods",
    label: "Respect preferred teacher periods",
    description: "Rewards teachers' preferred slots and discourages avoided slots.",
  },
  {
    key: "balancedFreeSpread",
    label: "Balanced free-period spread",
    description: "Distributes free periods evenly across a teacher's week.",
  },
  {
    key: "avoidAdjacentSingles",
    label: "Avoid accidental back-to-back singles",
    description: "Discourages placing two single lessons of the same subject consecutively.",
  },
];

export const HARD_CONSTRAINT_LABELS: Record<string, string> = {
  "CON-H01": "No teacher can be assigned to two classes in the same period.",
  "CON-H02": "No class can have two subjects scheduled in the same period.",
  "CON-H03": "Every class receives its exact required weekly periods per subject.",
  "CON-H04": "Single periods and mandatory double blocks are preserved exactly.",
  "CON-H05": "Mandatory double blocks occupy two adjacent teaching periods without crossing breaks.",
  "CON-H06": "Teachers are never placed on unavailable days or blocked slots.",
  "CON-H07": "Classes are never scheduled on unavailable days or blocked slots.",
  "CON-H08": "Subject slots marked PROHIBITED are strictly excluded.",
  "CON-H09": "Teachers never exceed their configured daily or weekly teaching limits.",
  "CON-H10": "Exact weekly teaching targets are respected when enabled.",
  "CON-H11": "Minimum daily free periods are preserved for each teacher.",
  "CON-H12": "Teachers never exceed their maximum consecutive teaching periods.",
  "CON-H13": "Only eligible teachers assigned to a class-subject can teach it.",
  "CON-H14": "Principal teaching policy and admin-blocked slots are always enforced.",
  "CON-H15": "Lessons are placed only on active working days and teaching slots.",
  "CON-H17": "Locked lessons stay fixed at their exact assigned day and period(s).",
};
