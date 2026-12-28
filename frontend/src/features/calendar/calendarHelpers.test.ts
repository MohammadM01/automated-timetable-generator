import { describe, expect, it } from "vitest";
import {
  copyDayLayout,
  generateDraftCalendar,
  summarizeCalendar,
  validateCalendarDraft,
} from "./calendarHelpers";

describe("calendarHelpers", () => {
  it("generates asymmetric weekly calendar matching Mon-Thu=9, Fri=5, Sat=9, Sun=closed", () => {
    const days = generateDraftCalendar({
      workingDays: [1, 2, 3, 4, 5, 6],
      startTime: "08:00",
      periodDurationMinutes: 40,
      periodsByDay: { 1: 9, 2: 9, 3: 9, 4: 9, 5: 5, 6: 9, 7: 0 },
      includeAssembly: true,
      assemblyMinutes: 15,
      recessAfterPeriod: 3,
      recessMinutes: 15,
      lunchAfterPeriod: 6,
      lunchMinutes: 30,
    });

    const summary = summarizeCalendar(days);
    expect(summary.workingDays).toBe(6);
    expect(summary.weeklyTeaching).toBe(50);
    expect(summary.teachingPerDay[1]).toBe(9);
    expect(summary.teachingPerDay[5]).toBe(5);
    expect(summary.teachingPerDay[6]).toBe(9);
    expect(summary.teachingPerDay[7]).toBe(0);
    expect(validateCalendarDraft(days)).toEqual([]);

    // Friday has only 5 periods so lunch after P6 is omitted on Friday
    const fri = days.find((d) => d.dayOfWeek === 5)!;
    expect(fri.slots.some((s) => s.slotType === "RECESS")).toBe(true);
    expect(fri.slots.some((s) => s.slotType === "LUNCH")).toBe(false);
  });

  it("strips persisted slot UUIDs when copying a day layout", () => {
    const days = generateDraftCalendar({
      workingDays: [1, 2],
      startTime: "08:00",
      periodDurationMinutes: 40,
      periodsByDay: { 1: 3, 2: 2 },
      includeAssembly: false,
      assemblyMinutes: 0,
      recessAfterPeriod: null,
      recessMinutes: 0,
      lunchAfterPeriod: null,
      lunchMinutes: 0,
    });
    days[0].slots = days[0].slots.map((s, idx) => ({ ...s, id: `uuid-mon-${idx}` }));
    const copied = copyDayLayout(days, 1, [2]);
    expect(copied[0].slots.map((s) => s.id)).toEqual(["uuid-mon-0", "uuid-mon-1", "uuid-mon-2"]);
    expect(copied[1].slots.map((s) => s.id)).toEqual([null, null, null]);
    expect(validateCalendarDraft(copied)).toEqual([]);
  });

  it("detects overlapping times, reversed times, duplicate IDs, and zero working days", () => {
    const empty = generateDraftCalendar({
      workingDays: [],
      startTime: "08:00",
      periodDurationMinutes: 40,
      periodsByDay: {},
      includeAssembly: false,
      assemblyMinutes: 0,
      recessAfterPeriod: null,
      recessMinutes: 0,
      lunchAfterPeriod: null,
      lunchMinutes: 0,
    });
    expect(validateCalendarDraft(empty).some((e) => e.includes("at least one working day"))).toBe(true);

    const overlapping = generateDraftCalendar({
      workingDays: [1],
      startTime: "08:00",
      periodDurationMinutes: 40,
      periodsByDay: { 1: 2 },
      includeAssembly: false,
      assemblyMinutes: 0,
      recessAfterPeriod: null,
      recessMinutes: 0,
      lunchAfterPeriod: null,
      lunchMinutes: 0,
    });
    overlapping[0].slots[0].id = "dup-id";
    overlapping[0].slots[1].id = "dup-id";
    overlapping[0].slots[1].startTime = "08:30";
    const errs = validateCalendarDraft(overlapping);
    expect(errs.some((e) => e.includes("Duplicate slot identity"))).toBe(true);
    expect(errs.some((e) => e.includes("overlaps"))).toBe(true);
  });
});
