import { deleteVersioned, getVersioned, http, patchVersioned, postVersioned } from "../../lib/api/client";
import type { VersionedResponse } from "../../types/api";
import type {
  CreateTeachingAssignmentRequest,
  EligibleTeacherCandidateListResponse,
  FullAssignmentCoverageResponse,
  TeachingAssignmentPageResponse,
  TeachingAssignmentResponse,
  UpdateTeachingAssignmentRequest,
} from "../../types/schoolConfigApi";

export interface AutoAssignProposal {
  classSectionId: string;
  classDisplayName: string;
  subjectId: string;
  subjectCode: string;
  subjectName: string;
  requiredPeriods: number;
  teacherId: string;
  teacherCode: string;
  teacherName: string;
  currentWorkload: number;
  proposedWorkload: number;
  remainingCapacity: number;
}

export interface AutoAssignUnresolved {
  classSectionId: string;
  classDisplayName: string;
  subjectId: string;
  subjectCode: string;
  subjectName: string;
  requiredPeriods: number;
  reason: string;
}

export interface AutoAssignTeacherLoad {
  teacherId: string;
  teacherCode: string;
  displayName: string;
  principalProfile: boolean;
  currentWorkload: number;
  proposedWorkload: number;
  effectiveUpperBound: number;
  remainingCapacity: number;
}

export interface AutoAssignPreviewResponse {
  academicYearId: string;
  expectedConfigRevision: number;
  assignedCount: number;
  assignedPeriods: number;
  unresolvedCount: number;
  unresolvedPeriods: number;
  proposals: AutoAssignProposal[];
  unresolved: AutoAssignUnresolved[];
  teacherLoads: AutoAssignTeacherLoad[];
}

export interface ApplyAutoAssignResponse {
  academicYearId: string;
  appliedCount: number;
  appliedPeriods: number;
  newConfigRevision: number;
}

export const assignmentsApi = {
  async listAssignments(
    yearId: string,
    params: { classSectionId?: string; standardId?: string; teacherId?: string; subjectId?: string; page?: number; size?: number } = {},
    signal?: AbortSignal
  ): Promise<TeachingAssignmentPageResponse> {
    const res = await http.get<TeachingAssignmentPageResponse>(
      `/api/v1/academic-years/${yearId}/teaching-assignments`,
      { params: { ...params, page: params.page ?? 0, size: params.size ?? 200 }, signal }
    );
    return res.data;
  },

  async getCoverage(yearId: string, signal?: AbortSignal): Promise<FullAssignmentCoverageResponse> {
    const res = await http.get<FullAssignmentCoverageResponse>(
      `/api/v1/academic-years/${yearId}/teaching-assignments/coverage`,
      { signal }
    );
    return res.data;
  },

  async getCandidates(
    yearId: string,
    classSectionId: string,
    subjectId: string,
    signal?: AbortSignal
  ): Promise<EligibleTeacherCandidateListResponse> {
    const res = await http.get<EligibleTeacherCandidateListResponse>(
      `/api/v1/academic-years/${yearId}/teaching-assignments/candidates`,
      { params: { classSectionId, subjectId }, signal }
    );
    return res.data;
  },

  getAssignment(
    yearId: string,
    assignmentId: string,
    signal?: AbortSignal
  ): Promise<VersionedResponse<TeachingAssignmentResponse>> {
    return getVersioned<TeachingAssignmentResponse>(
      `/api/v1/academic-years/${yearId}/teaching-assignments/${assignmentId}`,
      signal
    );
  },

  createAssignment(
    yearId: string,
    body: CreateTeachingAssignmentRequest
  ): Promise<VersionedResponse<TeachingAssignmentResponse>> {
    return postVersioned<TeachingAssignmentResponse>(
      `/api/v1/academic-years/${yearId}/teaching-assignments`,
      body
    );
  },

  updateAssignment(
    yearId: string,
    assignmentId: string,
    body: UpdateTeachingAssignmentRequest,
    etag: string | null
  ): Promise<VersionedResponse<TeachingAssignmentResponse>> {
    return patchVersioned<TeachingAssignmentResponse>(
      `/api/v1/academic-years/${yearId}/teaching-assignments/${assignmentId}`,
      body,
      etag
    );
  },

  deleteAssignment(yearId: string, assignmentId: string, etag: string | null): Promise<void> {
    return deleteVersioned(
      `/api/v1/academic-years/${yearId}/teaching-assignments/${assignmentId}`,
      etag
    );
  },

  async previewAutoAssign(yearId: string): Promise<AutoAssignPreviewResponse> {
    const res = await http.post<AutoAssignPreviewResponse>(
      `/api/v1/academic-years/${yearId}/teaching-assignments/auto-assign/preview`,
      {}
    );
    return res.data;
  },

  async applyAutoAssign(
    yearId: string,
    body: {
      expectedConfigRevision: number;
      assignments: Array<{ classSectionId: string; subjectId: string; teacherId: string }>;
    }
  ): Promise<ApplyAutoAssignResponse> {
    const res = await http.post<ApplyAutoAssignResponse>(
      `/api/v1/academic-years/${yearId}/teaching-assignments/auto-assign/apply`,
      body
    );
    return res.data;
  },
};
