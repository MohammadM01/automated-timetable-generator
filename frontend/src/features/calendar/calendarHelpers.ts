import type { CalendarTimeSlotDto, SlotType, WorkingDayLayoutDto } from "../../types/api";

export const DAY_NAMES: Record<number, { full: string; short: string }> = {
  1: { full: "Monday", short: "Mon" },
  2: { full: "Tuesday", short: "Tue" },
  3: { full: "Wednesday", short: "Wed" },
  4: { full: "Thursday", short: "Thu" },
  5: { full: "Friday", short: "Fri" },
  6: { full: "Saturday", short: "Sat" },
  7: { full: "Sunday", short: "Sun" },
};

export interface QuickSetupConfig {
  workingDays: number[];
  startTime: string; // HH:mm
  periodDurationMinutes: number;
  periodsByDay: Record<number, number>;
  includeAssembly: boolean;
  assemblyMinutes: number;
  recessAfterPeriod: number | null;
  recessMinutes: number;
  lunchAfterPeriod: number | null;
  lunchMinutes: number;
}

export function timeToMinutes(hhmm: string): number | null {
  const m = /^(\d{2}):(\d{2})$/.exec(hhmm.trim());
  if (!m) return null;
  const h = Number(m[1]);
  const min = Number(m[2]);
  if (h < 0 || h > 23 || min < 0 || min > 59) return null;
  return h * 60 + min;
}

export function minutesToTime(total: number): string {
  const clamped = Math.max(0, Math.min(23 * 60 + 59, total));
  const h = Math.floor(clamped / 60);
  const m = clamped % 60;
  return `${String(h).padStart(2, "0")}:${String(m).padStart(2, "0")}`;
}

export function normalizeDaySlots(slots: CalendarTimeSlotDto[]): CalendarTimeSlotDto[] {
  return slots.map((s, idx) => ({
    ...s,
    sequenceNo: idx + 1,
  }));
}

export function generateDraftCalendar(cfg: QuickSetupConfig): WorkingDayLayoutDto[] {
  const baseMin = timeToMinutes(cfg.startTime) ?? 8 * 60;
  const result: WorkingDayLayoutDto[] = [];

  for (let dow = 1; dow <= 7; dow++) {
    const isWorking = cfg.workingDays.includes(dow);
    if (!isWorking) {
      result.push({ dayOfWeek: dow, isWorkingDay: false, teachingPeriodCount: 0, slots: [] });
      continue;
    }
    const count = Math.max(1, Math.min(18, cfg.periodsByDay[dow] ?? 8));
    let cur = baseMin;
    let seq = 1;
    const slots: CalendarTimeSlotDto[] = [];

    if (cfg.includeAssembly && cfg.assemblyMinutes > 0) {
      slots.push({
        id: null,
        sequenceNo: seq++,
        slotType: "ASSEMBLY",
        label: "Assembly",
        startTime: minutesToTime(cur),
        endTime: minutesToTime(cur + cfg.assemblyMinutes),
      });
      cur += cfg.assemblyMinutes;
    }

    for (let p = 1; p <= count; p++) {
      slots.push({
        id: null,
        sequenceNo: seq++,
        slotType: "TEACHING",
        label: `P${p}`,
        startTime: minutesToTime(cur),
        endTime: minutesToTime(cur + cfg.periodDurationMinutes),
      });
      cur += cfg.periodDurationMinutes;

      if (cfg.recessAfterPeriod === p && cfg.recessMinutes > 0 && p < count) {
        slots.push({
          id: null,
          sequenceNo: seq++,
          slotType: "RECESS",
          label: "Short Recess",
          startTime: minutesToTime(cur),
          endTime: minutesToTime(cur + cfg.recessMinutes),
        });
        cur += cfg.recessMinutes;
      }

      if (cfg.lunchAfterPeriod === p && cfg.lunchMinutes > 0 && p < count) {
        slots.push({
          id: null,
          sequenceNo: seq++,
          slotType: "LUNCH",
          label: "Lunch Break",
          startTime: minutesToTime(cur),
          endTime: minutesToTime(cur + cfg.lunchMinutes),
        });
        cur += cfg.lunchMinutes;
      }
    }

    result.push({ dayOfWeek: dow, isWorkingDay: true, teachingPeriodCount: count, slots });
  }
  return result;
}

/**
 * Copies a source day's layout to target days, ALWAYS stripping persisted slot IDs
 * so destination days receive brand-new UUIDs on save (never reusing source IDs!).
 */
export function copyDayLayout(
  days: WorkingDayLayoutDto[],
  sourceDow: number,
  targetDows: number[]
): WorkingDayLayoutDto[] {
  const source = days.find((d) => d.dayOfWeek === sourceDow);
  if (!source) return days;
  return days.map((d) => {
    if (!targetDows.includes(d.dayOfWeek) || d.dayOfWeek === sourceDow) return d;
    return {
      dayOfWeek: d.dayOfWeek,
      isWorkingDay: source.isWorkingDay,
      slots: normalizeDaySlots(
        source.slots.map((s) => ({
          ...s,
          id: null, // CRITICAL: never reuse source day's persisted slot UUID!
        }))
      ),
    };
  });
}

export function summarizeCalendar(days: WorkingDayLayoutDto[]) {
  let workingDays = 0;
  let weeklyTeaching = 0;
  let weeklyNonTeaching = 0;
  let weeklyBreakMinutes = 0;
  const teachingPerDay: Record<number, number> = {};

  for (const d of days) {
    if (!d.isWorkingDay) {
      teachingPerDay[d.dayOfWeek] = 0;
      continue;
    }
    workingDays++;
    let dt = 0;
    for (const s of d.slots) {
      if (s.slotType === "TEACHING") {
        dt++;
        weeklyTeaching++;
      } else {
        weeklyNonTeaching++;
        const st = timeToMinutes(s.startTime);
        const en = timeToMinutes(s.endTime);
        if (st !== null && en !== null && en > st) weeklyBreakMinutes += en - st;
      }
    }
    teachingPerDay[d.dayOfWeek] = dt;
  }
  return { workingDays, weeklyTeaching, weeklyNonTeaching, weeklyBreakMinutes, teachingPerDay };
}

export function validateCalendarDraft(days: WorkingDayLayoutDto[]): string[] {
  const errors: string[] = [];
  const seenIds = new Set<string>();
  const workingCount = days.filter((d) => d.isWorkingDay).length;
  if (workingCount === 0) {
    errors.push("Enable at least one working day.");
  }

  for (const d of days) {
    const label = DAY_NAMES[d.dayOfWeek]?.full ?? `Day ${d.dayOfWeek}`;
    if (!d.isWorkingDay) {
      if (d.slots.length > 0) errors.push(`${label} is closed but still has slots.`);
      continue;
    }
    if (d.slots.length === 0) {
      errors.push(`${label} is enabled as a working day but has no periods.`);
      continue;
    }
    let prevEnd: number | null = null;
    for (let i = 0; i < d.slots.length; i++) {
      const s = d.slots[i];
      if (s.id) {
        if (seenIds.has(s.id)) errors.push(`Duplicate slot identity detected in ${label}.`);
        seenIds.add(s.id);
      }
      const st = timeToMinutes(s.startTime);
      const en = timeToMinutes(s.endTime);
      if (st === null || en === null) {
        errors.push(`${label} slot #${i + 1} (${s.label}) has an invalid time format (use HH:mm).`);
        continue;
      }
      if (en <= st) {
        errors.push(`${label} slot #${i + 1} (${s.label}) must end after it starts.`);
      }
      if (prevEnd !== null && st < prevEnd) {
        errors.push(`${label} slot #${i + 1} (${s.label}) overlaps the previous slot.`);
      }
      prevEnd = en;
    }
  }
  return errors;
}

export const SLOT_TYPE_OPTIONS: Array<{ value: SlotType; label: string }> = [
  { value: "TEACHING", label: "Teaching" },
  { value: "RECESS", label: "Recess" },
  { value: "LUNCH", label: "Lunch" },
  { value: "ASSEMBLY", label: "Assembly" },
  { value: "BLOCKED", label: "Blocked" },
];
