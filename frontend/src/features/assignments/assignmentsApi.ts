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
};
