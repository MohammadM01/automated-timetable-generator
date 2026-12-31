import { http } from "../../lib/api/client";
import { API_TIMEOUTS } from "../../lib/api/timeouts";

export type DataResetAction =
  | "TIMETABLES_RESET"
  | "ACADEMIC_YEAR_RESET"
  | "FULL_SCHOOL_RESET"
  | "ACCOUNT_DELETION";

export interface AcademicYearOption {
  id: string;
  label: string;
  status: string;
  active: boolean;
}

export interface SchoolDataSummaryResponse {
  schoolId: string;
  schoolName: string;
  ownerEmail: string;
  activeAcademicYearLabel: string | null;
  activeAcademicYearId: string | null;
  configRevision: number;
  dataResetEpoch: number;
  academicYearsCount: number;
  teachersCount: number;
  classesCount: number;
  standardsCount: number;
  subjectsCount: number;
  roomsCount: number;
  assignmentsCount: number;
  lockedLessonsCount: number;
  generationJobsCount: number;
  draftTimetablesCount: number;
  publishedVersionsCount: number;
  teacherAbsencesCount: number;
  substitutionPlansCount: number;
  importBatchesCount: number;
  activeGenerationJobRunning: boolean;
  academicYears: AcademicYearOption[];
}

export interface ResetPreviewRequest {
  action: Exclude<DataResetAction, "ACCOUNT_DELETION">;
  academicYearId?: string | null;
  includePublished?: boolean;
  removeAcademicYear?: boolean;
}

export interface ResetPreviewResponse {
  confirmationToken: string;
  action: DataResetAction;
  schoolId: string;
  schoolName: string;
  ownerEmail: string;
  academicYearId: string | null;
  academicYearLabel: string | null;
  includePublished: boolean;
  removeAcademicYear: boolean;
  expectedConfigRevision: number;
  expectedResetEpoch: number;
  expiresAt: string;
  requiredTypedPhrase: string;
  alternateTypedPhrase: string;
  blocked: boolean;
  blockers: string[];
  affectedCounts: Record<string, number>;
  preservedItems: string[];
}

export interface ResetConfirmRequest {
  confirmationToken: string;
  currentPassword: string;
  typedConfirmation: string;
  acknowledged: boolean;
}

export interface ResetConfirmResponse {
  action: DataResetAction;
  schoolId: string;
  status: string;
  completedAt: string;
  newConfigRevision: number;
  newResetEpoch: number;
  deletedCounts: Record<string, number>;
  message: string;
  idempotentReplay: boolean;
}

export interface AccountDeletionPreviewResponse {
  confirmationToken: string;
  schoolId: string;
  schoolName: string;
  ownerEmail: string;
  expiresAt: string;
  requiredTypedPhrase: string;
  alternateTypedPhrase: string;
  blocked: boolean;
  blockers: string[];
  affectedCounts: Record<string, number>;
  retentionNotice: string[];
}

export interface AccountDeletionConfirmRequest {
  confirmationToken: string;
  currentPassword: string;
  typedConfirmation: string;
  acknowledged: boolean;
}

export interface AccountDeletionConfirmResponse {
  status: string;
  completedAt: string;
  message: string;
}

export interface DataAuditEventResponse {
  id: string;
  actorUserId: string | null;
  action: string;
  outcome: string;
  occurredAt: string;
  correlationId: string;
  metadata: Record<string, unknown>;
}

export interface AssignmentSummary {
  assignmentId: string;
  academicYearId: string;
  standardId: string;
  classSectionId: string;
  classLabel: string;
  subjectId: string;
  subjectCode: string;
  subjectName: string;
  weeklyPeriods: number;
  lockedLessonsCount: number;
}

export interface ReplacementTeacherOption {
  teacherId: string;
  teacherCode: string;
  displayName: string;
  active: boolean;
  currentWeeklyPeriods: number;
  maxWeeklyPeriods: number | null;
  eligibleSubjectIds: string[];
}

export interface DeletionPreviewResponse {
  entityType: string;
  entityId: string;
  displayLabel: string;
  isOwnerIdentityLinked: boolean;
  canDeleteDirectly: boolean;
  canDeleteWithCascade: boolean;
  blockers: string[];
  warnings: string[];
  dependencies: Record<string, number>;
  assignments: AssignmentSummary[];
  eligibleReplacements: ReplacementTeacherOption[];
}

export interface DeleteResultResponse {
  entityType: string;
  entityId: string;
  deleted: boolean;
  removedDependencies: Record<string, number>;
  message: string;
}

export interface TeacherReassignRequest {
  reassignments: Array<{ assignmentId: string; targetTeacherId: string }>;
  newClassTeacherId?: string | null;
  deleteAfterReassign: boolean;
}

export interface TeacherReassignResponse {
  sourceTeacherId: string;
  reassignedAssignments: number;
  movedLockedLessons: number;
  updatedClassTeacherLinks: number;
  sourceTeacherDeleted: boolean;
  message: string;
}

export type BulkActionType = "ACTIVATE" | "DEACTIVATE" | "DELETE";

export interface BulkActionResponse {
  action: BulkActionType;
  requestedCount: number;
  succeededCount: number;
  failedCount: number;
  results: Array<{ id: string; success: boolean; code: string; message: string }>;
}

export const dataManagementApi = {
  getSummary: async (signal?: AbortSignal): Promise<SchoolDataSummaryResponse> =>
    (await http.get<SchoolDataSummaryResponse>("/api/v1/data-management/summary", {
      signal,
      timeout: API_TIMEOUTS.READ,
    })).data,

  getAuditHistory: async (signal?: AbortSignal): Promise<DataAuditEventResponse[]> =>
    (await http.get<DataAuditEventResponse[]>("/api/v1/data-management/audit-history", {
      signal,
      timeout: API_TIMEOUTS.READ,
    })).data,

  previewReset: async (payload: ResetPreviewRequest): Promise<ResetPreviewResponse> =>
    (await http.post<ResetPreviewResponse>("/api/v1/data-management/reset/preview", payload, {
      timeout: API_TIMEOUTS.READ,
    })).data,

  confirmReset: async (
    payload: ResetConfirmRequest,
    idempotencyKey: string
  ): Promise<ResetConfirmResponse> =>
    (await http.post<ResetConfirmResponse>("/api/v1/data-management/reset/confirm", payload, {
      timeout: API_TIMEOUTS.EXPORT,
      headers: { "Idempotency-Key": idempotencyKey },
    })).data,

  previewAccountDeletion: async (): Promise<AccountDeletionPreviewResponse> =>
    (await http.post<AccountDeletionPreviewResponse>(
      "/api/v1/data-management/account-deletion/preview",
      {},
      { timeout: API_TIMEOUTS.READ }
    )).data,

  confirmAccountDeletion: async (
    payload: AccountDeletionConfirmRequest
  ): Promise<AccountDeletionConfirmResponse> =>
    (await http.post<AccountDeletionConfirmResponse>(
      "/api/v1/data-management/account-deletion/confirm",
      payload,
      { timeout: API_TIMEOUTS.EXPORT }
    )).data,

  // Record-level safe delete, reassign, and bulk CRUD
  previewTeacherDeletion: async (teacherId: string): Promise<DeletionPreviewResponse> =>
    (await http.get<DeletionPreviewResponse>(`/api/v1/teachers/${teacherId}/deletion-preview`)).data,

  reassignTeacher: async (
    teacherId: string,
    payload: TeacherReassignRequest
  ): Promise<TeacherReassignResponse> =>
    (await http.post<TeacherReassignResponse>(`/api/v1/teachers/${teacherId}/reassign`, payload)).data,

  deleteTeacher: async (
    teacherId: string,
    cascadeAssignments = false
  ): Promise<DeleteResultResponse> =>
    (await http.delete<DeleteResultResponse>(`/api/v1/teachers/${teacherId}`, {
      params: { cascadeAssignments, clearClassTeacher: true },
    })).data,

  bulkTeachers: async (
    action: BulkActionType,
    ids: string[],
    cascadeDependencies = false
  ): Promise<BulkActionResponse> =>
    (await http.post<BulkActionResponse>("/api/v1/teachers/bulk-action", {
      action,
      ids,
      cascadeDependencies,
    })).data,

  previewStandardDeletion: async (standardId: string): Promise<DeletionPreviewResponse> =>
    (await http.get<DeletionPreviewResponse>(
      `/api/v1/academic-structure/standards/${standardId}/deletion-preview`
    )).data,

  deleteStandard: async (standardId: string, cascade = false): Promise<DeleteResultResponse> =>
    (await http.delete<DeleteResultResponse>(
      `/api/v1/academic-structure/standards/${standardId}`,
      { params: { cascade } }
    )).data,

  previewClassDeletion: async (classSectionId: string): Promise<DeletionPreviewResponse> =>
    (await http.get<DeletionPreviewResponse>(
      `/api/v1/academic-structure/class-sections/${classSectionId}/deletion-preview`
    )).data,

  deleteClass: async (classSectionId: string, cascade = false): Promise<DeleteResultResponse> =>
    (await http.delete<DeleteResultResponse>(
      `/api/v1/academic-structure/class-sections/${classSectionId}`,
      { params: { cascade } }
    )).data,

  bulkClasses: async (
    action: BulkActionType,
    ids: string[],
    cascadeDependencies = false
  ): Promise<BulkActionResponse> =>
    (await http.post<BulkActionResponse>("/api/v1/academic-structure/class-sections/bulk-action", {
      action,
      ids,
      cascadeDependencies,
    })).data,

  previewSubjectDeletion: async (subjectId: string): Promise<DeletionPreviewResponse> =>
    (await http.get<DeletionPreviewResponse>(
      `/api/v1/curriculum/subjects/${subjectId}/deletion-preview`
    )).data,

  deleteSubject: async (subjectId: string, cascade = false): Promise<DeleteResultResponse> =>
    (await http.delete<DeleteResultResponse>(`/api/v1/curriculum/subjects/${subjectId}`, {
      params: { cascade },
    })).data,

  bulkSubjects: async (
    action: BulkActionType,
    ids: string[],
    cascadeDependencies = false
  ): Promise<BulkActionResponse> =>
    (await http.post<BulkActionResponse>("/api/v1/curriculum/subjects/bulk-action", {
      action,
      ids,
      cascadeDependencies,
    })).data,

  previewRoomDeletion: async (roomId: string): Promise<DeletionPreviewResponse> =>
    (await http.get<DeletionPreviewResponse>(`/api/v1/rooms/${roomId}/deletion-preview`)).data,

  deleteRoom: async (roomId: string, cascade = false): Promise<DeleteResultResponse> =>
    (await http.delete<DeleteResultResponse>(`/api/v1/rooms/${roomId}`, {
      params: { cascade },
    })).data,

  bulkRooms: async (
    action: BulkActionType,
    ids: string[],
    cascadeDependencies = false
  ): Promise<BulkActionResponse> =>
    (await http.post<BulkActionResponse>("/api/v1/rooms/bulk-action", {
      action,
      ids,
      cascadeDependencies,
    })).data,

  deleteTimetableDraft: async (versionId: string): Promise<DeleteResultResponse> =>
    (await http.delete<DeleteResultResponse>(`/api/v1/timetables/${versionId}`)).data,

  bulkDeleteTimetableDrafts: async (ids: string[]): Promise<BulkActionResponse> =>
    (await http.post<BulkActionResponse>("/api/v1/timetables/bulk-delete", { ids })).data,

  deleteGenerationJob: async (jobId: string): Promise<DeleteResultResponse> =>
    (await http.delete<DeleteResultResponse>(`/api/v1/generation-jobs/${jobId}`)).data,

  bulkDeleteGenerationJobs: async (ids: string[]): Promise<BulkActionResponse> =>
    (await http.post<BulkActionResponse>("/api/v1/generation-jobs/bulk-delete", { ids })).data,

  deleteTeacherAbsence: async (absenceId: string): Promise<DeleteResultResponse> =>
    (await http.delete<DeleteResultResponse>(`/api/v1/substitutions/absences/${absenceId}`)).data,

  deleteSubstitutionPlan: async (planId: string): Promise<DeleteResultResponse> =>
    (await http.delete<DeleteResultResponse>(`/api/v1/substitutions/plans/${planId}`)).data,

  deleteImportBatch: async (batchId: string): Promise<DeleteResultResponse> =>
    (await http.delete<DeleteResultResponse>(`/api/v1/imports/${batchId}`)).data,

  deleteAcademicYear: async (yearId: string): Promise<DeleteResultResponse> =>
    (await http.delete<DeleteResultResponse>(`/api/v1/academic-years/${yearId}`)).data,

  deleteRuleProfile: async (profileId: string): Promise<DeleteResultResponse> =>
    (await http.delete<DeleteResultResponse>(`/api/v1/scheduling-rules/profiles/${profileId}`)).data,
};
