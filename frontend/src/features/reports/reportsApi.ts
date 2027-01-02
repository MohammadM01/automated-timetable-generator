import { ensureCsrfToken, http } from "../../lib/api/client";
import { API_TIMEOUTS } from "../../lib/api/timeouts";

export type ExportScope =
  | "CLASS_SINGLE"
  | "STANDARD"
  | "ALL_CLASSES"
  | "CONSOLIDATED_CLASSES"
  | "TEACHER_SINGLE"
  | "TEACHERS_MULTIPLE"
  | "ALL_TEACHERS"
  | "CONSOLIDATED_TEACHERS"
  | "COMPLETE_PACKAGE"
  | "WORKLOAD_REPORT";

export type PageSize = "A4" | "A3";
export type ColorMode = "COLOR" | "MONOCHROME";

export interface ReportSourceSummary {
  sourceType: "VERSION" | "ALTERNATIVE";
  versionId: string | null;
  jobId: string | null;
  alternativeId: string | null;
  academicYearId: string;
  academicYearLabel: string;
  versionNumber: number | null;
  name: string;
  status: "DRAFT" | "PUBLISHED" | "SUPERSEDED" | "ALTERNATIVE";
  snapshotConfigRevision: number;
  currentConfigRevision: number;
  stale: boolean;
  hasDisplayMetadata: boolean;
  qualityScore: number | null;
  totalPeriods: number;
  timestamp: string | null;
}

export interface ReportExportRequest {
  versionId?: string | null;
  jobId?: string | null;
  alternativeId?: string | null;
  scope: ExportScope;
  selectedIds?: string[];
  pageSize?: PageSize;
  colorMode?: ColorMode;
}

export interface ReportCell {
  state: "OCCUPIED" | "FREE" | "UNAVAILABLE" | "BREAK" | "NON_EXISTENT" | "UNUSED_CLASS_PERIOD";
  dayId: string | null;
  slotId: string | null;
  primaryText: string;
  secondaryText: string;
  compactLine1: string;
  compactLine2: string;
  subjectCode: string | null;
  teacherCode: string | null;
  classDisplayName: string | null;
  colorHex: string | null;
  locked: boolean;
  doubleBlock: boolean;
  durationPeriods: number;
  doublePartSecond: boolean;
  note: string | null;
  timeRange?: string | null;
}

export interface ReportDay {
  dayId: string;
  dayOfWeek: number;
  dayName: string;
  dayShort: string;
  teachingPeriodCount: number;
}

export interface ReportRow {
  rowKey: string;
  separator: boolean;
  sequenceNo: number;
  teachingSequenceNo: number | null;
  label: string;
  timeRange: string;
  variesByDay?: boolean;
  dayTimeRanges?: Record<string, string>;
}

export interface BellScheduleSlot {
  sequenceNo: number;
  teachingSequenceNo: number | null;
  slotType: string;
  label: string;
  startTime: string;
  endTime: string;
  durationMinutes: number;
}

export interface BellScheduleDay {
  dayOfWeek: number;
  dayName: string;
  dayShort: string;
  workingDay: boolean;
  teachingPeriodCount: number;
  windowSummary: string;
  slots: BellScheduleSlot[];
}

export interface ClassScheduleTable {
  classSectionId: string;
  standardId: string;
  standardName: string;
  divisionLabel: string;
  displayName: string;
  weeklyCapacity: number;
  requiredPeriods: number;
  occupiedPeriods: number;
  unusedPeriods: number;
  unavailablePeriods: number;
  lockedPeriods: number;
  doubleBlocks: number;
  dailyOccupied: Record<string, number>;
  rows: ReportCell[][];
}

export interface TeacherScheduleTable {
  teacherId: string;
  teacherCode: string;
  displayName: string;
  principalProfile: boolean;
  maxDailyPeriods: number;
  maxWeeklyPeriods: number;
  weeklyAvailablePeriods: number;
  occupiedPeriods: number;
  freePeriods: number;
  unavailablePeriods: number;
  lockedPeriods: number;
  doubleBlocks: number;
  dailyOccupied: Record<string, number>;
  dailyFree: Record<string, number>;
  dailyUnavailable: Record<string, number>;
  rows: ReportCell[][];
}

export interface TimetableReportModel {
  header: {
    schoolName: string;
    schoolAddress: string | null;
    academicYearLabel: string;
    academicYearId: string;
    versionId: string | null;
    jobId: string | null;
    alternativeId: string | null;
    versionNumber: number | null;
    timetableName: string;
    status: string;
    snapshotConfigRevision: number;
    snapshotCalendarRevision: number;
    currentConfigRevision: number;
    stale: boolean;
    canonicalHash: string | null;
    qualityScore: number | null;
    ruleProfileName: string;
    ruleProfileVersion: number;
    createdByName: string | null;
    publishedByName: string | null;
    publishedAt: string | null;
    exportedAt: string;
  };
  stats: {
    classCount: number;
    teacherCount: number;
    activeTeachingTeacherCount: number;
    subjectCount: number;
    assignmentCount: number;
    totalClassCapacity: number;
    totalRequiredPeriods: number;
    totalOccupiedPeriods: number;
    totalUnusedClassPeriods: number;
    totalTeacherFreePeriods: number;
    totalTeacherUnavailablePeriods: number;
    totalLockedPeriods: number;
    totalDoubleBlocks: number;
    totalDoublePeriods: number;
    principalTeachingEnabled: boolean;
    principalWeeklyPeriods: number;
    principalMaxWeeklyPeriods: number;
    hardViolationCount: number;
  };
  workingDays: ReportDay[];
  unifiedRows: ReportRow[];
  classes: ClassScheduleTable[];
  teachers: TeacherScheduleTable[];
  subjectAllocations: Array<{
    subjectId: string;
    code: string;
    name: string;
    category: string;
    colorHex: string;
    classCount: number;
    teacherCount: number;
    requiredPeriods: number;
    scheduledPeriods: number;
    lockedPeriods: number;
    doubleBlocks: number;
  }>;
  qualityBreakdown: Array<{
    constraintCode: string;
    description: string;
    violations: number;
    weight: number;
    penalty: number;
  }>;
  bellSchedule?: BellScheduleDay[];
}

function parseFilename(header: string | null, fallback: string): string {
  if (!header) return fallback;
  const utf8 = header.match(/filename\*=UTF-8''([^;]+)/i);
  if (utf8?.[1]) {
    try {
      return decodeURIComponent(utf8[1]);
    } catch {
      return fallback;
    }
  }
  const plain = header.match(/filename="([^"]+)"/i) ?? header.match(/filename=([^;\s]+)/i);
  return plain?.[1] ? plain[1].replace(/[\\/\r\n"]/g, "") : fallback;
}

async function downloadReport(url: string, body: ReportExportRequest, fallbackName: string): Promise<{ filename: string; bytes: number }> {
  const csrf = await ensureCsrfToken();
  const res = await fetch(url, {
    method: "POST",
    credentials: "include",
    headers: {
      "Content-Type": "application/json",
      "X-XSRF-TOKEN": csrf,
    },
    body: JSON.stringify(body),
  });
  if (!res.ok) {
    throw new Error(`Export failed with HTTP ${res.status}.`);
  }
  const blob = await res.blob();
  const filename = parseFilename(res.headers.get("content-disposition"), fallbackName);
  const objectUrl = URL.createObjectURL(blob);
  const a = document.createElement("a");
  a.href = objectUrl;
  a.download = filename;
  document.body.appendChild(a);
  a.click();
  a.remove();
  window.setTimeout(() => URL.revokeObjectURL(objectUrl), 1500);
  return { filename, bytes: blob.size };
}

export const reportsApi = {
  async listSources(academicYearId: string, signal?: AbortSignal): Promise<{ academicYearId: string; sources: ReportSourceSummary[] }> {
    const res = await http.get<{ academicYearId: string; sources: ReportSourceSummary[] }>("/api/v1/reports/sources", {
      params: { academicYearId },
      signal,
    });
    return res.data;
  },

  async preview(req: ReportExportRequest, signal?: AbortSignal): Promise<TimetableReportModel> {
    const res = await http.post<TimetableReportModel>("/api/v1/reports/preview", req, { signal, timeout: API_TIMEOUTS.EXPORT });
    return res.data;
  },

  downloadXlsx(req: ReportExportRequest) {
    return downloadReport("/api/v1/reports/export/xlsx", req, "ism-timetable-report.xlsx");
  },

  downloadPdf(req: ReportExportRequest) {
    return downloadReport("/api/v1/reports/export/pdf", req, "ism-timetable-report.pdf");
  },
};
