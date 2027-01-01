import { DAY_NAMES, DAY_SHORT } from "../../lib/schoolConfig/helpers";
import { compareAcademicNatural } from "../../lib/utilities/naturalSort";
import type {
  GenerationDisplayMetadata,
  ScheduledLesson,
  SnapshotClassMetadata,
  SnapshotDayMetadata,
  SnapshotSlotMetadata,
  SnapshotSubjectMetadata,
  SnapshotTeacherMetadata,
} from "../../types/generationApi";
import type {
  TimetableCellData,
  TimetableDayColumn,
  TimetableDisplayModel,
  TimetableRow,
} from "../timetables/types";
import { formatTeacherLabel, type TeacherDisplayMode } from "../timetables/teacherDisplay";

export interface IndexedSchedule {
  metadata: GenerationDisplayMetadata;
  workingDays: SnapshotDayMetadata[];
  /** Unified row timeline ordered by sequenceNo across working days (preserves breaks & variable lengths). */
  unifiedRows: TimetableRow[];
  /** dayId:sequenceNo -> SlotMetadata for O(1) lookup */
  slotByDaySeq: Map<string, SnapshotSlotMetadata>;
  /** slotId -> { day, slot } */
  slotById: Map<string, { day: SnapshotDayMetadata; slot: SnapshotSlotMetadata }>;
  classById: Map<string, SnapshotClassMetadata>;
  teacherById: Map<string, SnapshotTeacherMetadata>;
  subjectById: Map<string, SnapshotSubjectMetadata>;
  /** classSectionId:slotId -> lesson */
  classSlotLesson: Map<string, ScheduledLesson>;
  /** teacherId:slotId -> lesson */
  teacherSlotLesson: Map<string, ScheduledLesson>;
  /** classSectionId -> Set<unavailableSlotId> */
  classUnavail: Map<string, Set<string>>;
  /** teacherId -> Set<hardBlockedSlotId> */
  teacherHardBlocked: Map<string, Set<string>>;
  /** teacherId -> Set<adminFreeSlotId> */
  teacherAdminFree: Map<string, Set<string>>;
  /** Clash detection counts computed directly from persisted placements */
  classClashCount: number;
  teacherClashCount: number;
  totalScheduledPeriods: number;
  totalLockedPeriods: number;
  totalGeneratedPeriods: number;
  doubleBlockCount: number;
}

/**
 * Pure O(L + D*S) indexed projection of immutable snapshot metadata and persisted placements.
 * Zero full-array scans inside grid cells!
 */
export function indexSchedule(
  metadata: GenerationDisplayMetadata,
  lessons: ScheduledLesson[]
): IndexedSchedule {
  const workingDays = metadata.days
    .filter((d) => d.workingDay)
    .slice()
    .sort((a, b) => a.dayOfWeek - b.dayOfWeek);

  const sortedClasses = metadata.classes
    .slice()
    .sort((a, b) => compareAcademicNatural(a.displayName, b.displayName));
  const sortedTeachers = metadata.teachers
    .slice()
    .sort((a, b) => compareAcademicNatural(a.teacherCode || a.displayName, b.teacherCode || b.displayName));
  const sortedSubjects = metadata.subjects
    .slice()
    .sort((a, b) => compareAcademicNatural(a.code || a.name, b.code || b.name));
  const sortedMetadata: GenerationDisplayMetadata = {
    ...metadata,
    classes: sortedClasses,
    teachers: sortedTeachers,
    subjects: sortedSubjects,
  };

  const slotByDaySeq = new Map<string, SnapshotSlotMetadata>();
  const slotById = new Map<string, { day: SnapshotDayMetadata; slot: SnapshotSlotMetadata }>();
  const seqMeta = new Map<number, { isBreak: boolean; label: string; timeRange: string; slotType: string }>();

  for (const day of workingDays) {
    for (const slot of day.slots) {
      slotByDaySeq.set(`${day.dayId}:${slot.sequenceNo}`, slot);
      slotById.set(slot.slotId, { day, slot });
      const existing = seqMeta.get(slot.sequenceNo);
      const isBreak = slot.slotType !== "TEACHING";
      const timeRange = `${slot.startTime.slice(0, 5)}–${slot.endTime.slice(0, 5)}`;
      if (!existing) {
        seqMeta.set(slot.sequenceNo, {
          isBreak,
          label: slot.label,
          timeRange,
          slotType: slot.slotType,
        });
      }
    }
  }

  const unifiedRows: TimetableRow[] = Array.from(seqMeta.entries())
    .sort((a, b) => a[0] - b[0])
    .map(([seq, meta]) => ({
      rowId: `seq-${seq}`,
      kind: meta.isBreak ? "separator" : "period",
      label: meta.label,
      timeRange: meta.timeRange,
    }));

  const classById = new Map(metadata.classes.map((c) => [c.classSectionId, c]));
  const teacherById = new Map(metadata.teachers.map((t) => [t.teacherId, t]));
  const subjectById = new Map(metadata.subjects.map((s) => [s.subjectId, s]));

  const classUnavail = new Map(metadata.classes.map((c) => [c.classSectionId, new Set(c.unavailableSlotIds)]));
  const teacherHardBlocked = new Map(metadata.teachers.map((t) => [t.teacherId, new Set(t.hardBlockedSlotIds)]));
  const teacherAdminFree = new Map(metadata.teachers.map((t) => [t.teacherId, new Set(t.adminFreeSlotIds)]));

  const classSlotLesson = new Map<string, ScheduledLesson>();
  const teacherSlotLesson = new Map<string, ScheduledLesson>();
  let classClashCount = 0;
  let teacherClashCount = 0;
  let totalScheduledPeriods = 0;
  let totalLockedPeriods = 0;
  let doubleBlockCount = 0;

  for (const lesson of lessons) {
    if (lesson.durationPeriods === 2) doubleBlockCount += 1;
    for (const slotId of lesson.occupiedSlotIds) {
      totalScheduledPeriods += 1;
      if (lesson.locked) totalLockedPeriods += 1;
      const ck = `${lesson.classSectionId}:${slotId}`;
      const tk = `${lesson.teacherId}:${slotId}`;
      if (classSlotLesson.has(ck)) classClashCount += 1;
      else classSlotLesson.set(ck, lesson);
      if (teacherSlotLesson.has(tk)) teacherClashCount += 1;
      else teacherSlotLesson.set(tk, lesson);
    }
  }

  return {
    metadata: sortedMetadata,
    workingDays,
    unifiedRows,
    slotByDaySeq,
    slotById,
    classById,
    teacherById,
    subjectById,
    classSlotLesson,
    teacherSlotLesson,
    classUnavail,
    teacherHardBlocked,
    teacherAdminFree,
    classClashCount,
    teacherClashCount,
    totalScheduledPeriods,
    totalLockedPeriods,
    totalGeneratedPeriods: totalScheduledPeriods - totalLockedPeriods,
    doubleBlockCount,
  };
}

function buildDays(workingDays: SnapshotDayMetadata[]): TimetableDayColumn[] {
  return workingDays.map((d) => ({
    dayId: d.dayId,
    label: DAY_NAMES[d.dayOfWeek] ?? `Day ${d.dayOfWeek}`,
    shortLabel: DAY_SHORT[d.dayOfWeek] ?? `D${d.dayOfWeek}`,
  }));
}

function buildLegend(indexed: IndexedSchedule, usedSubjectIds: Set<string>) {
  return indexed.metadata.subjects
    .filter((s) => usedSubjectIds.has(s.subjectId))
    .map((s) => ({ code: s.code, label: s.name, color: s.colorHex }));
}

export function buildClassDisplayModel(
  indexed: IndexedSchedule,
  classSectionId: string,
  subtitle?: string,
  teacherDisplayMode: TeacherDisplayMode = "FULL_NAMES"
): TimetableDisplayModel {
  const cls = indexed.classById.get(classSectionId);
  const unavailSet = indexed.classUnavail.get(classSectionId) ?? new Set<string>();
  const cells: Record<string, TimetableCellData> = {};
  const usedSubjects = new Set<string>();
  let teachingPeriodCount = 0;

  for (const day of indexed.workingDays) {
    for (const row of indexed.unifiedRows) {
      if (row.kind === "separator") continue;
      const seq = Number(row.rowId.replace("seq-", ""));
      const slot = indexed.slotByDaySeq.get(`${day.dayId}:${seq}`);
      const key = `${day.dayId}:${row.rowId}`;
      if (!slot || slot.slotType !== "TEACHING") {
        cells[key] = { kind: "nonexistent" };
        continue;
      }
      teachingPeriodCount += 1;
      const lesson = indexed.classSlotLesson.get(`${classSectionId}:${slot.slotId}`);
      if (lesson) {
        usedSubjects.add(lesson.subjectId);
        const subj = indexed.subjectById.get(lesson.subjectId);
        const teacher = indexed.teacherById.get(lesson.teacherId);
        cells[key] = {
          kind: "lesson",
          subjectCode: subj?.code ?? "SUBJ",
          subjectName: subj?.name ?? "Unknown Subject",
          secondaryLabel: teacher
            ? `${formatTeacherLabel(teacher.displayName, teacher.teacherCode, teacherDisplayMode)}${teacher.principalProfile ? " (Principal)" : ""}`
            : "Unknown Teacher",
          color: subj?.colorHex ?? "#2563EB",
          locked: lesson.locked,
          isDouble: lesson.durationPeriods === 2,
          notes: `${slot.startTime.slice(0, 5)}–${slot.endTime.slice(0, 5)}`,
        };
      } else if (unavailSet.has(slot.slotId)) {
        cells[key] = { kind: "unavailable", label: "Unavailable" };
      } else {
        cells[key] = { kind: "free", label: "Unused" };
      }
    }
  }

  return {
    id: classSectionId,
    title: cls?.displayName ?? "Class",
    subtitle: subtitle ?? (cls ? `${cls.standardName} · ${cls.effectiveAvailablePeriods} avail. periods` : ""),
    days: buildDays(indexed.workingDays),
    rows: indexed.unifiedRows,
    cells,
    teachingPeriodCount,
    legend: buildLegend(indexed, usedSubjects),
  };
}

export function buildTeacherDisplayModel(
  indexed: IndexedSchedule,
  teacherId: string,
  subtitle?: string
): TimetableDisplayModel {
  const teacher = indexed.teacherById.get(teacherId);
  const hardSet = indexed.teacherHardBlocked.get(teacherId) ?? new Set<string>();
  const adminSet = indexed.teacherAdminFree.get(teacherId) ?? new Set<string>();
  const cells: Record<string, TimetableCellData> = {};
  const usedSubjects = new Set<string>();
  let teachingPeriodCount = 0;

  for (const day of indexed.workingDays) {
    for (const row of indexed.unifiedRows) {
      if (row.kind === "separator") continue;
      const seq = Number(row.rowId.replace("seq-", ""));
      const slot = indexed.slotByDaySeq.get(`${day.dayId}:${seq}`);
      const key = `${day.dayId}:${row.rowId}`;
      if (!slot || slot.slotType !== "TEACHING") {
        cells[key] = { kind: "nonexistent" };
        continue;
      }
      teachingPeriodCount += 1;
      const lesson = indexed.teacherSlotLesson.get(`${teacherId}:${slot.slotId}`);
      if (lesson) {
        usedSubjects.add(lesson.subjectId);
        const subj = indexed.subjectById.get(lesson.subjectId);
        const cls = indexed.classById.get(lesson.classSectionId);
        cells[key] = {
          kind: "lesson",
          subjectCode: subj?.code ?? "SUBJ",
          subjectName: subj?.name ?? "Unknown Subject",
          secondaryLabel: cls?.displayName ?? "Class",
          color: subj?.colorHex ?? "#2563EB",
          locked: lesson.locked,
          isDouble: lesson.durationPeriods === 2,
          notes: `${slot.startTime.slice(0, 5)}–${slot.endTime.slice(0, 5)}`,
        };
      } else if (adminSet.has(slot.slotId)) {
        cells[key] = { kind: "unavailable", label: "Admin free" };
      } else if (hardSet.has(slot.slotId)) {
        cells[key] = { kind: "unavailable", label: "Unavailable" };
      } else {
        cells[key] = { kind: "free", label: "Free" };
      }
    }
  }

  return {
    id: teacherId,
    title: teacher ? `${teacher.displayName}${teacher.principalProfile ? " (Principal)" : ""}` : "Teacher",
    subtitle:
      subtitle ??
      (teacher
        ? `${teacher.teacherCode} · Cap ${teacher.maxWeeklyPeriods}/wk (${teacher.maxDailyPeriods}/day)`
        : ""),
    days: buildDays(indexed.workingDays),
    rows: indexed.unifiedRows,
    cells,
    teachingPeriodCount,
    legend: buildLegend(indexed, usedSubjects),
  };
}

export interface ScheduleAnalytics {
  totalRequiredPeriods: number;
  totalScheduledPeriods: number;
  totalLockedPeriods: number;
  totalGeneratedPeriods: number;
  doubleBlockCount: number;
  principalAllocatedPeriods: number;
  principalMaxWeekly: number | null;
  classRows: Array<{
    classSectionId: string;
    displayName: string;
    standardName: string;
    required: number;
    scheduled: number;
    available: number;
    unused: number;
  }>;
  teacherRows: Array<{
    teacherId: string;
    teacherCode: string;
    displayName: string;
    principalProfile: boolean;
    allocated: number;
    maxWeekly: number;
    freePeriods: number;
    unavailablePeriods: number;
    byDay: Record<number, number>;
  }>;
  subjectRows: Array<{
    subjectId: string;
    code: string;
    name: string;
    colorHex: string;
    allocated: number;
    doubleBlocks: number;
  }>;
}

export function computeScheduleAnalytics(
  indexed: IndexedSchedule,
  lessons: ScheduledLesson[]
): ScheduleAnalytics {
  const reqByClass = new Map<string, number>();
  let totalRequiredPeriods = 0;
  for (const a of indexed.metadata.assignments) {
    totalRequiredPeriods += a.requiredPeriods;
    reqByClass.set(a.classSectionId, (reqByClass.get(a.classSectionId) ?? 0) + a.requiredPeriods);
  }

  const schedByClass = new Map<string, number>();
  const schedByTeacher = new Map<string, number>();
  const teacherByDay = new Map<string, Record<number, number>>();
  const schedBySubject = new Map<string, number>();
  const doublesBySubject = new Map<string, number>();

  for (const lesson of lessons) {
    schedByClass.set(
      lesson.classSectionId,
      (schedByClass.get(lesson.classSectionId) ?? 0) + lesson.durationPeriods
    );
    schedByTeacher.set(
      lesson.teacherId,
      (schedByTeacher.get(lesson.teacherId) ?? 0) + lesson.durationPeriods
    );
    schedBySubject.set(
      lesson.subjectId,
      (schedBySubject.get(lesson.subjectId) ?? 0) + lesson.durationPeriods
    );
    if (lesson.durationPeriods === 2) {
      doublesBySubject.set(lesson.subjectId, (doublesBySubject.get(lesson.subjectId) ?? 0) + 1);
    }
    const dayMap = teacherByDay.get(lesson.teacherId) ?? {};
    for (const sid of lesson.occupiedSlotIds) {
      const info = indexed.slotById.get(sid);
      if (info) {
        dayMap[info.day.dayOfWeek] = (dayMap[info.day.dayOfWeek] ?? 0) + 1;
      }
    }
    teacherByDay.set(lesson.teacherId, dayMap);
  }

  const totalTeachingSlots = indexed.workingDays.reduce(
    (sum, d) => sum + d.slots.filter((s) => s.slotType === "TEACHING").length,
    0
  );

  const classRows = indexed.metadata.classes.map((c) => {
    const scheduled = schedByClass.get(c.classSectionId) ?? 0;
    return {
      classSectionId: c.classSectionId,
      displayName: c.displayName,
      standardName: c.standardName,
      required: reqByClass.get(c.classSectionId) ?? 0,
      scheduled,
      available: c.effectiveAvailablePeriods,
      unused: Math.max(0, c.effectiveAvailablePeriods - scheduled),
    };
  });

  let principalAllocatedPeriods = 0;
  let principalMaxWeekly: number | null = null;
  const teacherRows = indexed.metadata.teachers.map((t) => {
    const allocated = schedByTeacher.get(t.teacherId) ?? 0;
    const unavailCount = new Set([...t.hardBlockedSlotIds, ...t.adminFreeSlotIds]).size;
    if (t.principalProfile) {
      principalAllocatedPeriods = allocated;
      principalMaxWeekly = t.maxWeeklyPeriods;
    }
    return {
      teacherId: t.teacherId,
      teacherCode: t.teacherCode,
      displayName: t.displayName,
      principalProfile: t.principalProfile,
      allocated,
      maxWeekly: t.maxWeeklyPeriods,
      freePeriods: Math.max(0, totalTeachingSlots - allocated - unavailCount),
      unavailablePeriods: unavailCount,
      byDay: teacherByDay.get(t.teacherId) ?? {},
    };
  });

  const subjectRows = indexed.metadata.subjects.map((s) => ({
    subjectId: s.subjectId,
    code: s.code,
    name: s.name,
    colorHex: s.colorHex,
    allocated: schedBySubject.get(s.subjectId) ?? 0,
    doubleBlocks: doublesBySubject.get(s.subjectId) ?? 0,
  }));

  return {
    totalRequiredPeriods,
    totalScheduledPeriods: indexed.totalScheduledPeriods,
    totalLockedPeriods: indexed.totalLockedPeriods,
    totalGeneratedPeriods: indexed.totalGeneratedPeriods,
    doubleBlockCount: indexed.doubleBlockCount,
    principalAllocatedPeriods,
    principalMaxWeekly,
    classRows,
    teacherRows,
    subjectRows,
  };
}

/**
 * Computes exact changed placement keys (`classSectionId:slotId`) between two alternatives.
 */
export function diffAlternativePlacements(
  lessonsA: ScheduledLesson[],
  lessonsB: ScheduledLesson[]
): Set<string> {
  const mapA = new Map<string, string>();
  const mapB = new Map<string, string>();
  for (const l of lessonsA) {
    for (const s of l.occupiedSlotIds) mapA.set(`${l.classSectionId}:${s}`, l.assignmentId);
  }
  for (const l of lessonsB) {
    for (const s of l.occupiedSlotIds) mapB.set(`${l.classSectionId}:${s}`, l.assignmentId);
  }
  const changed = new Set<string>();
  for (const [k, v] of mapA.entries()) {
    if (mapB.get(k) !== v) changed.add(k);
  }
  for (const [k, v] of mapB.entries()) {
    if (mapA.get(k) !== v) changed.add(k);
  }
  return changed;
}

export function formatDurationMs(ms: number | null | undefined): string {
  if (ms == null) return "—";
  if (ms < 1000) return `${ms} ms`;
  return `${(ms / 1000).toFixed(2)} s`;
}
