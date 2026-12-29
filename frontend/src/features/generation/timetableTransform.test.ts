import { describe, expect, it } from "vitest";
import type { GenerationDisplayMetadata, ScheduledLesson } from "../../types/generationApi";
import {
  buildClassDisplayModel,
  buildTeacherDisplayModel,
  computeScheduleAnalytics,
  diffAlternativePlacements,
  formatDurationMs,
  indexSchedule,
} from "./timetableTransform";

const meta: GenerationDisplayMetadata = {
  academicYearId: "y1",
  schedulingConfigRevision: 5,
  calendarRevision: 2,
  ruleProfileName: "Default",
  ruleProfileVersion: 1,
  breakResetsConsecutive: true,
  days: [
    {
      dayId: "mon",
      dayOfWeek: 1,
      workingDay: true,
      slots: [
        { slotId: "m1", sequenceNo: 1, teachingSequenceNo: 1, breakGroupNo: 0, slotType: "TEACHING", label: "P1", startTime: "08:00:00", endTime: "08:40:00", adjacentToNextTeachingSlot: true },
        { slotId: "m2", sequenceNo: 2, teachingSequenceNo: 2, breakGroupNo: 0, slotType: "TEACHING", label: "P2", startTime: "08:40:00", endTime: "09:20:00", adjacentToNextTeachingSlot: false },
        { slotId: "mr", sequenceNo: 3, teachingSequenceNo: null, breakGroupNo: 1, slotType: "RECESS", label: "Recess", startTime: "09:20:00", endTime: "09:40:00", adjacentToNextTeachingSlot: false },
      ],
    },
    {
      dayId: "fri",
      dayOfWeek: 5,
      workingDay: true,
      slots: [
        { slotId: "f1", sequenceNo: 1, teachingSequenceNo: 1, breakGroupNo: 0, slotType: "TEACHING", label: "P1", startTime: "08:00:00", endTime: "08:40:00", adjacentToNextTeachingSlot: false },
      ],
    },
  ],
  classes: [
    { classSectionId: "c1", standardId: "s1", standardName: "Standard V", divisionLabel: "G1", displayName: "Standard V G1", effectiveAvailablePeriods: 3, unavailableSlotIds: [] },
  ],
  teachers: [
    { teacherId: "t1", teacherCode: "PRINCIPAL", displayName: "School Principal", principalProfile: true, maxDailyPeriods: 2, maxWeeklyPeriods: 3, hardBlockedSlotIds: ["f1"], adminFreeSlotIds: [], preferredSlotIds: [] },
  ],
  subjects: [
    { subjectId: "sub1", code: "MATH", name: "Mathematics", colorHex: "#2563EB", category: "CORE" },
  ],
  assignments: [
    { assignmentId: "a1", classSectionId: "c1", subjectId: "sub1", teacherId: "t1", requiredPeriods: 2, requiredSingles: 0, requiredDoubles: 1, lockedPeriods: 2 },
  ],
};

const lessonsA: ScheduledLesson[] = [
  { assignmentId: "a1", classSectionId: "c1", subjectId: "sub1", teacherId: "t1", dayId: "mon", startSlotId: "m1", durationPeriods: 2, occupiedSlotIds: ["m1", "m2"], locked: true },
];

const lessonsB: ScheduledLesson[] = [
  { assignmentId: "a1", classSectionId: "c1", subjectId: "sub1", teacherId: "t1", dayId: "mon", startSlotId: "m1", durationPeriods: 1, occupiedSlotIds: ["m1"], locked: false },
  { assignmentId: "a1", classSectionId: "c1", subjectId: "sub1", teacherId: "t1", dayId: "fri", startSlotId: "f1", durationPeriods: 1, occupiedSlotIds: ["f1"], locked: false },
];

describe("timetableTransform", () => {
  it("indexes breaks, short Friday nonexistent slots, teacher unavailable, and locked double blocks", () => {
    const indexed = indexSchedule(meta, lessonsA);
    expect(indexed.classClashCount).toBe(0);
    expect(indexed.teacherClashCount).toBe(0);
    expect(indexed.totalScheduledPeriods).toBe(2);
    expect(indexed.totalLockedPeriods).toBe(2);
    expect(indexed.doubleBlockCount).toBe(1);

    const clsModel = buildClassDisplayModel(indexed, "c1");
    expect(clsModel.rows.map((r) => r.kind)).toEqual(["period", "period", "separator"]);
    expect(clsModel.cells["mon:seq-1"]).toMatchObject({ kind: "lesson", subjectCode: "MATH", locked: true, isDouble: true });
    expect(clsModel.cells["fri:seq-1"]).toEqual({ kind: "free", label: "Unused" });
    expect(clsModel.cells["fri:seq-2"]).toEqual({ kind: "nonexistent" });

    const tModel = buildTeacherDisplayModel(indexed, "t1");
    expect(tModel.cells["fri:seq-1"]).toEqual({ kind: "unavailable", label: "Unavailable" });
  });

  it("computes accurate analytics and alternative placement diffs", () => {
    const indexed = indexSchedule(meta, lessonsA);
    const analytics = computeScheduleAnalytics(indexed, lessonsA);
    expect(analytics.totalRequiredPeriods).toBe(2);
    expect(analytics.totalScheduledPeriods).toBe(2);
    expect(analytics.principalAllocatedPeriods).toBe(2);
    expect(analytics.teacherRows[0].freePeriods).toBe(0);
    expect(analytics.teacherRows[0].unavailablePeriods).toBe(1);
    expect(analytics.classRows[0].unused).toBe(1);

    const diff = diffAlternativePlacements(lessonsA, lessonsB);
    expect(Array.from(diff).sort()).toEqual(["c1:f1", "c1:m2"]);
    expect(formatDurationMs(645)).toBe("645 ms");
    expect(formatDurationMs(1250)).toBe("1.25 s");
  });
});

