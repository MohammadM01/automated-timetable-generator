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
  /** dayId:sequenceNo -> SlotMetadata for O(1) lookup (raw sequence) */
  slotByDaySeq: Map<string, SnapshotSlotMetadata>;
  /** dayId:teachingSequenceNo -> teaching SlotMetadata (independent of break positions!) */
  slotByDayTeachingSeq: Map<string, SnapshotSlotMetadata>;
  /** separator rowId -> (dayId -> break SlotMetadata) */
  sepBreakByRowDay: Map<string, Map<string, SnapshotSlotMetadata>>;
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
  const slotByDayTeachingSeq = new Map<string, SnapshotSlotMetadata>();
  const sepBreakByRowDay = new Map<string, Map<string, SnapshotSlotMetadata>>();
  const slotById = new Map<string, { day: SnapshotDayMetadata; slot: SnapshotSlotMetadata }>();
  let maxTeachingSeq = 0;

  for (const day of workingDays) {
    const orderedSlots = day.slots.slice().sort((a, b) => a.sequenceNo - b.sequenceNo);
    let tSeqFallback = 0;
    for (const slot of orderedSlots) {
      slotByDaySeq.set(`${day.dayId}:${slot.sequenceNo}`, slot);
      slotById.set(slot.slotId, { day, slot });
      if (slot.slotType === "TEACHING") {
        tSeqFallback += 1;
        const effTSeq = slot.teachingSequenceNo ?? tSeqFallback;
        maxTeachingSeq = Math.max(maxTeachingSeq, effTSeq);
        slotByDayTeachingSeq.set(`${day.dayId}:${effTSeq}`, slot);
      }
    }
  }

  const unifiedRows: TimetableRow[] = [];

  // Pre-teaching separators (e.g. Assembly) grouped by sequenceNo per day
  const preBySeq = new Map<number, Map<string, SnapshotSlotMetadata>>();
  for (const day of workingDays) {
    const orderedSlots = day.slots.slice().sort((a, b) => a.sequenceNo - b.sequenceNo);
    for (const slot of orderedSlots) {
      if (slot.slotType === "TEACHING") break;
      let m = preBySeq.get(slot.sequenceNo);
      if (!m) {
        m = new Map();
        preBySeq.set(slot.sequenceNo, m);
      }
      m.set(day.dayId, slot);
    }
  }
  for (const [seq, byDay] of Array.from(preBySeq.entries()).sort((a, b) => a[0] - b[0])) {
    const rowId = `sep-pre-${seq}`;
    sepBreakByRowDay.set(rowId, byDay);
    const times = new Set<string>();
    let label = "";
    for (const sl of byDay.values()) {
      if (!label) label = sl.label;
      times.add(`${sl.startTime.slice(0, 5)}–${sl.endTime.slice(0, 5)}`);
    }
    const variesByDay = times.size > 1 || byDay.size < workingDays.length;
    unifiedRows.push({
      rowId,
      kind: "separator",
      label,
      timeRange: times.size === 1 ? Array.from(times)[0] : "By day",
      variesByDay,
    });
  }

  // Teaching rows aligned strictly by teachingSequenceNo (never confusing Monday timings or breaks with Friday!)
  for (let tSeq = 1; tSeq <= maxTeachingSeq; tSeq += 1) {
    const times = new Set<string>();
    let label = `P${tSeq}`;
    const afterBreaks = new Map<string, SnapshotSlotMetadata>();

    for (const day of workingDays) {
      const orderedSlots = day.slots.slice().sort((a, b) => a.sequenceNo - b.sequenceNo);
      let tSeqFallback = 0;
      for (let i = 0; i < orderedSlots.length; i += 1) {
        const sl = orderedSlots[i];
        if (sl.slotType !== "TEACHING") continue;
        tSeqFallback += 1;
        const effTSeq = sl.teachingSequenceNo ?? tSeqFallback;
        if (effTSeq === tSeq) {
          if (sl.label && label === `P${tSeq}`) label = sl.label;
          times.add(`${sl.startTime.slice(0, 5)}–${sl.endTime.slice(0, 5)}`);
          if (i + 1 < orderedSlots.length && orderedSlots[i + 1].slotType !== "TEACHING") {
            afterBreaks.set(day.dayId, orderedSlots[i + 1]);
          }
          break;
        }
      }
    }

    const variesByDay = times.size > 1;
    unifiedRows.push({
      rowId: `tseq-${tSeq}`,
      kind: "period",
      label,
      timeRange: times.size === 1 ? Array.from(times)[0] : variesByDay ? "By day" : "",
      variesByDay,
    });

    if (afterBreaks.size > 0) {
      const bRowId = `sep-after-${tSeq}`;
      sepBreakByRowDay.set(bRowId, afterBreaks);
      const bTimes = new Set<string>();
      let bLabel = "";
      for (const bs of afterBreaks.values()) {
        if (!bLabel) bLabel = bs.label;
        bTimes.add(`${bs.startTime.slice(0, 5)}–${bs.endTime.slice(0, 5)}`);
      }
      const bVaries = bTimes.size > 1 || afterBreaks.size < workingDays.length;
      unifiedRows.push({
        rowId: bRowId,
        kind: "separator",
        label: bLabel,
        timeRange: bTimes.size === 1 ? Array.from(bTimes)[0] : "By day",
        variesByDay: bVaries,
      });
    }
  }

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
    slotByDayTeachingSeq,
    sepBreakByRowDay,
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
  return workingDays.map((d) => {
    const ordered = d.slots.slice().sort((a, b) => a.sequenceNo - b.sequenceNo);
    const tCount = ordered.filter((s) => s.slotType === "TEACHING").length;
    const win =
      ordered.length > 0
        ? `${ordered[0].startTime.slice(0, 5)}–${ordered[ordered.length - 1].endTime.slice(0, 5)}`
        : "Closed";
    return {
      dayId: d.dayId,
      label: DAY_NAMES[d.dayOfWeek] ?? `Day ${d.dayOfWeek}`,
      shortLabel: DAY_SHORT[d.dayOfWeek] ?? `D${d.dayOfWeek}`,
      dayScheduleSummary: ordered.length > 0 ? `${win} · ${tCount}P` : "Closed",
    };
  });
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
      const key = `${day.dayId}:${row.rowId}`;
      if (row.kind === "separator") {
        const brk = indexed.sepBreakByRowDay.get(row.rowId)?.get(day.dayId);
        cells[key] = brk
          ? { kind: "separator", label: brk.label, timeRange: `${brk.startTime.slice(0, 5)}–${brk.endTime.slice(0, 5)}` }
          : { kind: "nonexistent", label: "No break" };
        continue;
      }
      const tSeq = Number(row.rowId.replace("tseq-", ""));
      const slot = indexed.slotByDayTeachingSeq.get(`${day.dayId}:${tSeq}`);
      if (!slot || slot.slotType !== "TEACHING") {
        cells[key] = { kind: "nonexistent" };
        continue;
      }
      const slotTimeRange = `${slot.startTime.slice(0, 5)}–${slot.endTime.slice(0, 5)}`;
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
          notes: slotTimeRange,
          slotTimeRange,
        };
      } else if (unavailSet.has(slot.slotId)) {
        cells[key] = { kind: "unavailable", label: "Unavailable", slotTimeRange };
      } else {
        cells[key] = { kind: "free", label: "Unused", slotTimeRange };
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
      const key = `${day.dayId}:${row.rowId}`;
      if (row.kind === "separator") {
        const brk = indexed.sepBreakByRowDay.get(row.rowId)?.get(day.dayId);
        cells[key] = brk
          ? { kind: "separator", label: brk.label, timeRange: `${brk.startTime.slice(0, 5)}–${brk.endTime.slice(0, 5)}` }
          : { kind: "nonexistent", label: "No break" };
        continue;
      }
      const tSeq = Number(row.rowId.replace("tseq-", ""));
      const slot = indexed.slotByDayTeachingSeq.get(`${day.dayId}:${tSeq}`);
      if (!slot || slot.slotType !== "TEACHING") {
        cells[key] = { kind: "nonexistent" };
        continue;
      }
      const slotTimeRange = `${slot.startTime.slice(0, 5)}–${slot.endTime.slice(0, 5)}`;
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
          notes: slotTimeRange,
          slotTimeRange,
        };
      } else if (adminSet.has(slot.slotId)) {
        cells[key] = { kind: "unavailable", label: "Admin free", slotTimeRange };
      } else if (hardSet.has(slot.slotId)) {
        cells[key] = { kind: "unavailable", label: "Unavailable", slotTimeRange };
      } else {
        cells[key] = { kind: "free", label: "Free", slotTimeRange };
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
  totalInternalIdleGaps: number;
  excessiveGapTeacherCount: number;
  avgTeacherWorkload: number;
  minTeacherWorkload: number;
  maxTeacherWorkload: number;
  unassignedPeriods: number;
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
    internalIdleGaps: number;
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
  let totalInternalIdleGaps = 0;
  let excessiveGapTeacherCount = 0;
  let minTeacherWorkload = Number.MAX_SAFE_INTEGER;
  let maxTeacherWorkload = 0;
  let teachingTeacherCount = 0;
  let sumTeacherLoad = 0;

  const teacherBusySlots = new Map<string, Set<string>>();
  for (const lesson of lessons) {
    let set = teacherBusySlots.get(lesson.teacherId);
    if (!set) {
      set = new Set();
      teacherBusySlots.set(lesson.teacherId, set);
    }
    for (const sid of lesson.occupiedSlotIds) set.add(sid);
  }

  const teacherRows = indexed.metadata.teachers.map((t) => {
    const allocated = schedByTeacher.get(t.teacherId) ?? 0;
    const blocked = new Set([...t.hardBlockedSlotIds, ...t.adminFreeSlotIds]);
    const busy = teacherBusySlots.get(t.teacherId) ?? new Set<string>();
    const unavailCount = blocked.size;
    // Exact internal idle gap calculation (excludes breaks, closed slots, assembly, and blocked/unavailable slots!)
    let internalIdleGaps = 0;
    for (const day of indexed.workingDays) {
      const teachingSlots = day.slots
        .filter((s) => s.slotType === "TEACHING")
        .slice()
        .sort((a, b) => a.sequenceNo - b.sequenceNo);
      let firstT = -1;
      let lastT = -1;
      for (let i = 0; i < teachingSlots.length; i += 1) {
        if (busy.has(teachingSlots[i].slotId)) {
          if (firstT === -1) firstT = i;
          lastT = i;
        }
      }
      if (firstT >= 0 && lastT > firstT + 1) {
        for (let i = firstT + 1; i < lastT; i += 1) {
          const sid = teachingSlots[i].slotId;
          if (!blocked.has(sid) && !busy.has(sid)) {
            internalIdleGaps += 1;
          }
        }
      }
    }
    totalInternalIdleGaps += internalIdleGaps;
    if (internalIdleGaps >= 10) excessiveGapTeacherCount += 1;

    if (t.principalProfile) {
      principalAllocatedPeriods = allocated;
      principalMaxWeekly = t.maxWeeklyPeriods;
    } else if (t.maxWeeklyPeriods > 0) {
      teachingTeacherCount += 1;
      sumTeacherLoad += allocated;
      minTeacherWorkload = Math.min(minTeacherWorkload, allocated);
      maxTeacherWorkload = Math.max(maxTeacherWorkload, allocated);
    }

    return {
      teacherId: t.teacherId,
      teacherCode: t.teacherCode,
      displayName: t.displayName,
      principalProfile: t.principalProfile,
      allocated,
      maxWeekly: t.maxWeeklyPeriods,
      freePeriods: Math.max(0, totalTeachingSlots - allocated - unavailCount),
      internalIdleGaps,
      unavailablePeriods: unavailCount,
      byDay: teacherByDay.get(t.teacherId) ?? {},
    };
  });

  if (teachingTeacherCount === 0) minTeacherWorkload = 0;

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
    totalInternalIdleGaps,
    excessiveGapTeacherCount,
    avgTeacherWorkload: teachingTeacherCount > 0 ? sumTeacherLoad / teachingTeacherCount : 0,
    minTeacherWorkload,
    maxTeacherWorkload,
    unassignedPeriods: Math.max(0, totalRequiredPeriods - indexed.totalScheduledPeriods),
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
