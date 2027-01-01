import { ensureCsrfToken, http } from "../../lib/api/client";
import { API_TIMEOUTS } from "../../lib/api/timeouts";

export type ImportScope =
  | "FULL_SCHOOL"
  | "CALENDAR"
  | "STANDARDS"
  | "DIVISIONS"
  | "SUBJECTS"
  | "TEACHERS"
  | "WORKLOAD"
  | "AVAILABILITY"
  | "CURRICULUM"
  | "ELIGIBILITY"
  | "ASSIGNMENTS"
  | "LOCKED_LESSONS";

export type ConflictMode = "CREATE_ONLY" | "UPDATE_ONLY" | "CREATE_AND_UPDATE";

export interface ModuleCounts {
  teachers: number;
  standards: number;
  divisions: number;
  subjects: number;
  curriculum: number;
  assignments: number;
  calendarSlots: number;
  lockedLessons: number;
  rooms: number;
}

export interface ImportIssue {
  sheet: string;
  rowNumber: number;
  column: string;
  rejectedValue: string;
  severity: "ERROR" | "WARNING";
  code: string;
  message: string;
  suggestedFix: string;
}

export interface SheetPreviewCounts {
  sheetType: string;
  sheetName: string;
  totalRows: number;
  toCreate: number;
  toUpdate: number;
  unchanged: number;
  conflicts: number;
  warnings: number;
  errors: number;
}

export interface ImportPreviewSummary {
  totalRows: number;
  toCreate: number;
  toUpdate: number;
  unchanged: number;
  conflicts: number;
  warnings: number;
  errors: number;
  sheets: SheetPreviewCounts[];
}

export interface ImportCommitResult {
  createdCount: number;
  updatedCount: number;
  skippedCount: number;
  resultingConfigRevision: number;
  perSheetCreated: Record<string, number>;
  perSheetUpdated: Record<string, number>;
  committedAt: string;
}

export interface ImportBatchSummary {
  id: string;
  academicYearId: string;
  fileName: string;
  scope: ImportScope;
  conflictMode: ConflictMode;
  baseConfigRevision: number;
  status: "NEEDS_MAPPING" | "VALIDATED" | "VALIDATION_FAILED" | "COMMITTED" | "EXPIRED" | "CANCELLED";
  summary: ImportPreviewSummary;
  errors: ImportIssue[];
  result: ImportCommitResult | null;
  createdAt: string;
  committedAt: string | null;
  expiresAt: string;
}

export interface ColumnFieldSpec {
  fieldKey: string;
  header: string;
  required: boolean;
  description: string;
  example: string;
  aliases: string[];
}

export interface SheetMappingProposal {
  sheetType: string;
  sourceSheetName: string;
  sourceHeaders: string[];
  mappedFields: Record<string, string>;
  ambiguousCandidates: Record<string, string[]>;
  missingRequiredFields: string[];
  needsConfirmation: boolean;
  sampleValuesByHeader?: Record<string, string[]>;
  fieldSpecs?: ColumnFieldSpec[];
  ignoredHeaders?: string[];
}

export interface ImportPreviewResponse {
  batch: ImportBatchSummary;
  mappingProposals: SheetMappingProposal[];
}

async function downloadXlsx(url: string, fallbackName: string) {
  const res = await fetch(url, { credentials: "include" });
  if (!res.ok) throw new Error(`Download failed (HTTP ${res.status}).`);
  const blob = await res.blob();
  const objUrl = URL.createObjectURL(blob);
  const a = document.createElement("a");
  a.href = objUrl;
  a.download = fallbackName;
  document.body.appendChild(a);
  a.click();
  a.remove();
  window.setTimeout(() => URL.revokeObjectURL(objUrl), 1500);
}

export const importApi = {
  downloadBlankTemplate: () =>
    downloadXlsx("/api/v1/imports/templates/blank", "ism-timetables-blank-template.xlsx"),
  downloadSampleTemplate: () =>
    downloadXlsx("/api/v1/imports/templates/sample", "ism-timetables-sample-school.xlsx"),
  downloadModuleTemplate: (scope: ImportScope, sample = false, academicYearId?: string) => {
    const fileMap: Record<ImportScope, string> = {
      FULL_SCHOOL: sample ? "iSM-Sample-School.xlsx" : "iSM-School-Template.xlsx",
      TEACHERS: sample ? "iSM-Teachers-Sample.xlsx" : "iSM-Teachers-Template.xlsx",
      STANDARDS: sample ? "iSM-Standards-Sample.xlsx" : "iSM-Standards-Template.xlsx",
      DIVISIONS: sample ? "iSM-Classes-Sample.xlsx" : "iSM-Classes-Template.xlsx",
      SUBJECTS: sample ? "iSM-Subjects-Sample.xlsx" : "iSM-Subjects-Template.xlsx",
      CURRICULUM: sample ? "iSM-Curriculum-Sample.xlsx" : "iSM-Curriculum-Template.xlsx",
      ASSIGNMENTS: sample ? "iSM-Assignments-Sample.xlsx" : "iSM-Assignments-Template.xlsx",
      CALENDAR: sample ? "iSM-Calendar-Sample.xlsx" : "iSM-Calendar-Template.xlsx",
      WORKLOAD: sample ? "iSM-Teacher-Workload-Sample.xlsx" : "iSM-Teacher-Workload-Template.xlsx",
      AVAILABILITY: sample ? "iSM-Teacher-Availability-Sample.xlsx" : "iSM-Teacher-Availability-Template.xlsx",
      ELIGIBILITY: sample ? "iSM-Teacher-Eligibility-Sample.xlsx" : "iSM-Teacher-Eligibility-Template.xlsx",
      LOCKED_LESSONS: sample ? "iSM-Fixed-Periods-Sample.xlsx" : "iSM-Fixed-Periods-Template.xlsx",
    };
    const qs = new URLSearchParams({ sample: String(sample) });
    if (!sample && scope !== "FULL_SCHOOL") {
      qs.set("prefill", "true");
      if (academicYearId) qs.set("academicYearId", academicYearId);
    }
    return downloadXlsx(`/api/v1/imports/templates/${scope}?${qs.toString()}`, fileMap[scope]);
  },
  exportModuleExcel: (scope: ImportScope, academicYearId?: string) => {
    const qs = academicYearId ? `?academicYearId=${encodeURIComponent(academicYearId)}` : "";
    const label = scope.toLowerCase().replaceAll("_", "-");
    return downloadXlsx(`/api/v1/imports/exports/${scope}${qs}`, `iSM-${label}-export.xlsx`);
  },
  exportRoomsExcel: (academicYearId?: string) => {
    const qs = academicYearId ? `?academicYearId=${encodeURIComponent(academicYearId)}` : "";
    return downloadXlsx(`/api/v1/imports/exports/rooms${qs}`, "iSM-Rooms-Export.xlsx");
  },
  async getModuleCounts(academicYearId?: string, signal?: AbortSignal): Promise<ModuleCounts> {
    const res = await http.get<ModuleCounts>("/api/v1/imports/counts", {
      params: academicYearId ? { academicYearId } : undefined,
      signal,
    });
    return res.data;
  },
  downloadErrorWorkbook: (batchId: string) =>
    downloadXlsx(`/api/v1/imports/${batchId}/errors.xlsx`, "ism-import-validation-errors.xlsx"),

  async listRecent(academicYearId?: string, signal?: AbortSignal): Promise<ImportBatchSummary[]> {
    const res = await http.get<ImportBatchSummary[]>("/api/v1/imports", {
      params: academicYearId ? { academicYearId } : undefined,
      signal,
    });
    return res.data;
  },

  async uploadPreview(params: {
    file: File;
    academicYearId?: string;
    scope: ImportScope;
    conflictMode: ConflictMode;
    headerRow?: number;
    autoGenerateCodes?: boolean;
  }): Promise<ImportPreviewResponse> {
    const csrf = await ensureCsrfToken();
    const form = new FormData();
    form.append("file", params.file);
    if (params.academicYearId) form.append("academicYearId", params.academicYearId);
    form.append("scope", params.scope);
    form.append("conflictMode", params.conflictMode);
    if (params.headerRow && params.headerRow > 1) form.append("headerRow", String(params.headerRow));
    if (params.autoGenerateCodes) form.append("autoGenerateCodes", "true");
    const res = await http.post<ImportPreviewResponse>("/api/v1/imports/preview", form, {
      headers: {
        "Content-Type": "multipart/form-data",
        "X-XSRF-TOKEN": csrf,
      },
      timeout: API_TIMEOUTS.IMPORT,
    });
    return res.data;
  },

  async remapBatch(
    batchId: string,
    body: {
      conflictMode: ConflictMode;
      mappingOverrides: Record<string, Record<string, string>>;
    }
  ): Promise<ImportPreviewResponse> {
    const res = await http.post<ImportPreviewResponse>(`/api/v1/imports/${batchId}/remap`, body, {
      timeout: API_TIMEOUTS.IMPORT,
    });
    return res.data;
  },

  async commitBatch(
    batchId: string,
    body: { conflictMode: ConflictMode; expectedConfigRevision: number },
    idempotencyKey: string
  ): Promise<ImportCommitResult> {
    const res = await http.post<ImportCommitResult>(`/api/v1/imports/${batchId}/commit`, body, {
      headers: { "Idempotency-Key": idempotencyKey },
      timeout: API_TIMEOUTS.IMPORT,
    });
    return res.data;
  },
};
