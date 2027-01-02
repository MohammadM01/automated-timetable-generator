import { extractVersionToken, getVersioned, http, patchVersioned, putVersioned } from "../../lib/api/client";
import type {
  AssignmentCoverageResponse,
  CapacityDiagnostic,
  CreateTeacherRequest,
  DayUnavailabilityDto,
  EmploymentType,
  ReplaceTeacherAvailabilityRequest,
  TeacherAvailabilityResponse,
  TeacherPageResponse,
  TeacherResponse,
  TeacherSlotPreferenceDto,
  TeacherWorkloadSummaryResponse,
  UpdateTeacherRequest,
  UpsertPrincipalProfileRequest,
  UpsertWorkloadPolicyRequest,
  VersionedResponse,
  WorkloadPolicyResponse,
} from "../../types/api";

/** Exact match to backend TeacherCapacityCalculator.DailyBreakdown record. */
export interface BackendDailyBreakdown {
  dayOfWeek: number;
  workingDay: boolean;
  teachingPeriods: number;
  eligibleTeachingPeriods: number;
  unavailableTeachingPeriods: number;
  adminBlockedPeriods: number;
  minFreePeriodsPerDay: number;
  freePeriodCap: number;
  consecutiveCap: number;
  effectiveDailyUpperBound: number;
}

export interface AccurateTeacherWorkloadSummaryResponse
  extends Omit<TeacherWorkloadSummaryResponse, "dailyBreakdowns"> {
  dailyBreakdowns: BackendDailyBreakdown[];
}

/** Exact match to backend TeacherDtos.PrincipalProfileResponse record. */
export interface AccuratePrincipalProfileResponse {
  configured: boolean;
  teacherId: string | null;
  academicYearId: string;
  teachingEnabled: boolean;
  workloadPolicy: WorkloadPolicyResponse | null;
  unavailableDays: DayUnavailabilityDto[];
  availability: TeacherSlotPreferenceDto[];
  effectiveWeeklyUpperBound: number;
  diagnostics: CapacityDiagnostic[];
}

export interface TeacherListParams {
  search?: string;
  active?: boolean;
  employmentType?: EmploymentType;
  isPrincipalProfile?: boolean;
  page?: number;
  size?: number;
  sort?: string;
}

export const teachersApi = {
  async listTeachers(params: TeacherListParams = {}, signal?: AbortSignal): Promise<TeacherPageResponse> {
    const res = await http.get<TeacherPageResponse>("/api/v1/teachers", {
      params: {
        ...(params.search?.trim() ? { search: params.search.trim() } : {}),
        ...(params.active !== undefined ? { active: params.active } : {}),
        ...(params.employmentType ? { employmentType: params.employmentType } : {}),
        ...(params.isPrincipalProfile !== undefined ? { isPrincipalProfile: params.isPrincipalProfile } : {}),
        page: params.page ?? 0,
        size: params.size ?? 25,
        ...(params.sort ? { sort: params.sort } : {}),
      },
      signal,
    });
    return res.data;
  },

  getTeacher(teacherId: string, signal?: AbortSignal): Promise<VersionedResponse<TeacherResponse>> {
    return getVersioned<TeacherResponse>(`/api/v1/teachers/${teacherId}`, signal);
  },

  async createTeacher(body: CreateTeacherRequest): Promise<VersionedResponse<TeacherResponse>> {
    const res = await http.post<TeacherResponse>("/api/v1/teachers", body);
    return {
      data: res.data,
      etag: extractVersionToken(res.headers),
    };
  },

  updateTeacher(
    teacherId: string,
    body: UpdateTeacherRequest,
    etag: string | null
  ): Promise<VersionedResponse<TeacherResponse>> {
    return patchVersioned<TeacherResponse>(`/api/v1/teachers/${teacherId}`, body, etag);
  },

  getWorkloadPolicy(
    yearId: string,
    teacherId: string,
    signal?: AbortSignal
  ): Promise<VersionedResponse<WorkloadPolicyResponse>> {
    return getVersioned<WorkloadPolicyResponse>(
      `/api/v1/academic-years/${yearId}/teachers/${teacherId}/workload-policy`,
      signal
    );
  },

  upsertWorkloadPolicy(
    yearId: string,
    teacherId: string,
    body: UpsertWorkloadPolicyRequest,
    etag: string | null
  ): Promise<VersionedResponse<WorkloadPolicyResponse>> {
    return putVersioned<WorkloadPolicyResponse>(
      `/api/v1/academic-years/${yearId}/teachers/${teacherId}/workload-policy`,
      body,
      etag
    );
  },

  getAvailability(
    yearId: string,
    teacherId: string,
    signal?: AbortSignal
  ): Promise<VersionedResponse<TeacherAvailabilityResponse>> {
    return getVersioned<TeacherAvailabilityResponse>(
      `/api/v1/academic-years/${yearId}/teachers/${teacherId}/availability`,
      signal
    );
  },

  replaceAvailability(
    yearId: string,
    teacherId: string,
    body: ReplaceTeacherAvailabilityRequest,
    etag: string | null
  ): Promise<VersionedResponse<TeacherAvailabilityResponse>> {
    return putVersioned<TeacherAvailabilityResponse>(
      `/api/v1/academic-years/${yearId}/teachers/${teacherId}/availability`,
      body,
      etag
    );
  },

  async getWorkloadSummary(
    yearId: string,
    teacherId: string,
    signal?: AbortSignal
  ): Promise<AccurateTeacherWorkloadSummaryResponse> {
    const res = await http.get<AccurateTeacherWorkloadSummaryResponse>(
      `/api/v1/academic-years/${yearId}/teachers/${teacherId}/workload-summary`,
      { signal }
    );
    return res.data;
  },

  async getPrincipalProfile(
    yearId: string,
    signal?: AbortSignal
  ): Promise<AccuratePrincipalProfileResponse> {
    const res = await http.get<AccuratePrincipalProfileResponse>(
      `/api/v1/academic-years/${yearId}/principal-profile`,
      { signal }
    );
    return res.data;
  },

  async upsertPrincipalProfile(
    yearId: string,
    body: UpsertPrincipalProfileRequest
  ): Promise<AccuratePrincipalProfileResponse> {
    const res = await http.put<AccuratePrincipalProfileResponse>(
      `/api/v1/academic-years/${yearId}/principal-profile`,
      body
    );
    return res.data;
  },

  async getCoverage(yearId: string, signal?: AbortSignal): Promise<AssignmentCoverageResponse> {
    const res = await http.get<AssignmentCoverageResponse>(
      `/api/v1/academic-years/${yearId}/teaching-assignments/coverage`,
      { signal }
    );
    return res.data;
  },

  async previewBulkRestoreWorkloadDefaults(
    yearId: string,
    body: BulkRestoreWorkloadDefaultsRequest
  ): Promise<BulkRestoreWorkloadDefaultsPreviewResponse> {
    const res = await http.post<BulkRestoreWorkloadDefaultsPreviewResponse>(
      `/api/v1/academic-years/${yearId}/teachers/workload-defaults/preview`,
      body
    );
    return res.data;
  },

  async applyBulkRestoreWorkloadDefaults(
    yearId: string,
    body: BulkRestoreWorkloadDefaultsRequest
  ): Promise<BulkRestoreWorkloadDefaultsApplyResponse> {
    const res = await http.post<BulkRestoreWorkloadDefaultsApplyResponse>(
      `/api/v1/academic-years/${yearId}/teachers/workload-defaults/apply`,
      body
    );
    return res.data;
  },
};

export interface BulkRestoreWorkloadDefaultsRequest {
  teacherIds: string[];
  restoreMaxConsecutive?: boolean;
  clearTargets?: boolean;
  clearMinFree?: boolean;
  includePrincipal?: boolean;
  expectedConfigRevision?: number;
}

export interface BulkRestoreTeacherImpactRow {
  teacherId: string;
  teacherCode: string;
  displayName: string;
  isPrincipalProfile: boolean;
  policyConfigured: boolean;
  teachingEnabled: boolean;
  currentMaxConsecutive: number | null;
  newMaxConsecutive: number | null;
  currentExactTarget: number | null;
  currentPreferredTarget: number | null;
  currentMinFreePerDay: number | null;
  currentMinFreePerWeek: number | null;
  currentUpperBound: number;
  newUpperBound: number;
  assignedWeeklyPeriods: number;
  status: "WILL_UPDATE" | "ALREADY_DEFAULT" | "BLOCKED" | "SKIPPED" | "UPDATED";
  reason: string;
}

export interface BulkRestoreWorkloadDefaultsPreviewResponse {
  academicYearId: string;
  schoolDefaultMaxConsecutive: number;
  schedulingConfigRevision: number;
  willUpdateCount: number;
  alreadyDefaultCount: number;
  blockedCount: number;
  skippedCount: number;
  canApply: boolean;
  items: BulkRestoreTeacherImpactRow[];
}

export interface BulkRestoreWorkloadDefaultsApplyResponse {
  academicYearId: string;
  updatedCount: number;
  unchangedCount: number;
  skippedCount: number;
  newSchedulingConfigRevision: number;
  items: BulkRestoreTeacherImpactRow[];
}
