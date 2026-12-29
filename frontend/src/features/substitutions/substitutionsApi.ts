import { http } from "../../lib/api/client";

export type EligibilityMode = "SAME_SUBJECT_AND_STANDARD" | "SAME_SUBJECT" | "GENERAL_SUPERVISION";
export type AbsenceScope = "FULL_DAY" | "SELECTED_PERIODS";
export type AbsenceCategory = "SICK" | "CASUAL" | "OFFICIAL_DUTY" | "TRAINING" | "PERSONAL" | "OTHER";

export interface SubstitutionPolicy {
  id: string | null;
  schoolId: string;
  academicYearId: string;
  eligibilityMode: EligibilityMode;
  allowPrincipalSubstitution: boolean;
  respectProtectedFreePeriods: boolean;
  maxSubstitutionsPerDay: number;
  maxSubstitutionsPerWeek: number;
  weightSubjectMatch: number;
  weightClassFamiliarity: number;
  weightRecentSubLoad: number;
  weightDailyLoad: number;
  weightConsecutive: number;
  weightFreeTime: number;
  versionLock: number;
}

export interface TeacherAbsenceRecord {
  id: string;
  teacherId: string;
  teacherCode: string;
  teacherName: string;
  startDate: string;
  endDate: string;
  scope: AbsenceScope;
  slotIds: string[];
  category: AbsenceCategory;
  privateNotes: string | null;
  status: "ACTIVE" | "CANCELLED";
  versionLock: number;
}

export interface CandidateScore {
  teacherId: string;
  teacherCode: string;
  teacherName: string;
  eligibilityTier: EligibilityMode;
  score: number;
  regularDailyPeriods: number;
  recentSubCountWeek: number;
  explanation: string;
}

export interface SubstitutionAssignmentView {
  id: string;
  blockGroupId: string;
  classSectionId: string;
  classLabel: string;
  subjectId: string;
  subjectCode: string;
  subjectName: string;
  originalTeacherId: string;
  originalTeacherCode: string;
  originalTeacherName: string;
  substituteTeacherId: string | null;
  substituteTeacherCode: string | null;
  substituteTeacherName: string | null;
  timeSlotId: string;
  teachingSequenceNo: number;
  slotLabel: string;
  durationPeriods: number;
  status: "SUGGESTED" | "CONFIRMED" | "UNCOVERED" | "CANCELLED";
  source: "AUTO" | "MANUAL";
  locked: boolean;
  eligibilityTier: string;
  score: number;
  explanation: string;
  versionLock: number;
}

export interface SubstitutionPlanView {
  id: string;
  academicYearId: string;
  planDate: string;
  publishedVersionId: string;
  publishedVersionNumber: number | null;
  publicationStale: boolean;
  status: "DRAFT" | "CONFIRMED" | "NEEDS_REVIEW" | "ARCHIVED";
  totalAffectedPeriods: number;
  coveredPeriods: number;
  uncoveredPeriods: number;
  solverDurationMs: number;
  eligibilityMode: EligibilityMode;
  reviewReason: string | null;
  confirmedAt: string | null;
  versionLock: number;
  assignments: SubstitutionAssignmentView[];
}

export interface DailyHistoryRow {
  planId: string;
  planDate: string;
  status: string;
  totalAffectedPeriods: number;
  coveredPeriods: number;
  uncoveredPeriods: number;
  publicationStale: boolean;
  confirmedAt: string | null;
}

export interface MonthlyWorkloadRow {
  teacherId: string;
  teacherCode: string;
  teacherName: string;
  confirmedPeriods: number;
  totalDaysCovered: number;
}

export interface SubstitutionDashboardSummary {
  date: string;
  timezone: string;
  teachersAbsentToday: number;
  lessonsRequiringCoverage: number;
  confirmedSubstitutions: number;
  uncoveredPeriods: number;
  needsReview: boolean;
  publishedVersionId: string | null;
}

export interface WorkspaceResponse {
  date: string;
  timezone: string;
  workingDay: boolean;
  publishedVersionId: string | null;
  publishedVersionNumber: number | null;
  policy: SubstitutionPolicy;
  absentTeachers: TeacherAbsenceRecord[];
  affectedLessons: Array<{
    blockGroupId: string;
    classLabel: string;
    subjectCode: string;
    subjectName: string;
    originalTeacherName: string;
    slotLabels: string[];
    durationPeriods: number;
    locked: boolean;
  }>;
  plan: SubstitutionPlanView | null;
  teachingSlotsForDay: Array<{ id: string; label: string; teachingSequenceNo: number; startTime: string; endTime: string }>;
  recentHistory: DailyHistoryRow[];
  availableSummary: Array<{ teacherId: string; teacherCode: string; displayName: string; regularDailyPeriods: number }>;
}

async function downloadFile(url: string, filename: string) {
  const res = await fetch(url, { credentials: "include" });
  if (!res.ok) throw new Error(`Export failed (HTTP ${res.status})`);
  const blob = await res.blob();
  const objUrl = URL.createObjectURL(blob);
  const a = document.createElement("a");
  a.href = objUrl;
  a.download = filename;
  document.body.appendChild(a);
  a.click();
  a.remove();
  window.setTimeout(() => URL.revokeObjectURL(objUrl), 1500);
}

export const substitutionsApi = {
  getWorkspace: (academicYearId: string, date?: string, signal?: AbortSignal) =>
    http.get<WorkspaceResponse>("/api/v1/substitutions/workspace", {
      params: date ? { academicYearId, date } : { academicYearId },
      signal,
    }).then((r) => r.data),

  getSummary: (academicYearId: string, signal?: AbortSignal) =>
    http.get<SubstitutionDashboardSummary>("/api/v1/substitutions/summary", {
      params: { academicYearId },
      signal,
    }).then((r) => r.data),

  updatePolicy: (academicYearId: string, body: SubstitutionPolicy) =>
    http.put<SubstitutionPolicy>("/api/v1/substitutions/policy", body, {
      params: { academicYearId },
    }).then((r) => r.data),

  createAbsence: (body: {
    academicYearId: string;
    teacherId: string;
    startDate: string;
    endDate: string;
    scope: AbsenceScope;
    slotIds: string[];
    category: AbsenceCategory;
    privateNotes?: string;
  }) => http.post<TeacherAbsenceRecord>("/api/v1/substitutions/absences", body).then((r) => r.data),

  cancelAbsence: (absenceId: string) =>
    http.post<TeacherAbsenceRecord>(`/api/v1/substitutions/absences/${absenceId}/cancel`).then((r) => r.data),

  suggest: (academicYearId: string, date: string) =>
    http.post<SubstitutionPlanView>("/api/v1/substitutions/suggest", null, {
      params: { academicYearId, date },
      timeout: 30_000,
    }).then((r) => r.data),

  listCandidates: (assignmentId: string, academicYearId: string, date: string) =>
    http.get<CandidateScore[]>(`/api/v1/substitutions/assignments/${assignmentId}/candidates`, {
      params: { academicYearId, date },
    }).then((r) => r.data),

  manualAssign: (planId: string, assignmentId: string, body: { expectedVersion: number; substituteTeacherId: string | null; locked: boolean }) =>
    http.put<SubstitutionPlanView>(`/api/v1/substitutions/plans/${planId}/assignments/${assignmentId}`, body).then((r) => r.data),

  confirmPlan: (planId: string, expectedVersion: number, idempotencyKey: string) =>
    http.post<SubstitutionPlanView>(`/api/v1/substitutions/plans/${planId}/confirm`, { expectedVersion }, {
      headers: { "Idempotency-Key": idempotencyKey },
    }).then((r) => r.data),

  getMonthlyWorkload: (year: number, month: number, signal?: AbortSignal) =>
    http.get<MonthlyWorkloadRow[]>("/api/v1/substitutions/workload", {
      params: { year, month },
      signal,
    }).then((r) => r.data),

  exportXlsx: (academicYearId: string, date: string) =>
    downloadFile(`/api/v1/substitutions/export/xlsx?academicYearId=${academicYearId}&date=${date}`, `substitutions-${date}.xlsx`),

  exportPdf: (academicYearId: string, date: string) =>
    downloadFile(`/api/v1/substitutions/export/pdf?academicYearId=${academicYearId}&date=${date}`, `substitutions-${date}.pdf`),
};
