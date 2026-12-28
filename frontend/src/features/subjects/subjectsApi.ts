import { getVersioned, http, patchVersioned, postVersioned } from "../../lib/api/client";
import type { VersionedResponse } from "../../types/api";
import type {
  CreateSubjectRequest,
  SubjectPageResponse,
  SubjectResponse,
  UpdateSubjectRequest,
} from "../../types/schoolConfigApi";

export interface SubjectListParams {
  active?: boolean;
  search?: string;
  page?: number;
  size?: number;
  sort?: string;
}

export const subjectsApi = {
  async listSubjects(params: SubjectListParams = {}, signal?: AbortSignal): Promise<SubjectPageResponse> {
    const res = await http.get<SubjectPageResponse>("/api/v1/subjects", {
      params: {
        ...(params.active !== undefined ? { active: params.active } : {}),
        ...(params.search?.trim() ? { search: params.search.trim() } : {}),
        page: params.page ?? 0,
        size: params.size ?? 100,
        ...(params.sort ? { sort: params.sort } : {}),
      },
      signal,
    });
    return res.data;
  },

  getSubject(subjectId: string, signal?: AbortSignal): Promise<VersionedResponse<SubjectResponse>> {
    return getVersioned<SubjectResponse>(`/api/v1/subjects/${subjectId}`, signal);
  },

  createSubject(body: CreateSubjectRequest): Promise<VersionedResponse<SubjectResponse>> {
    return postVersioned<SubjectResponse>("/api/v1/subjects", body);
  },

  updateSubject(
    subjectId: string,
    body: UpdateSubjectRequest,
    etag: string | null
  ): Promise<VersionedResponse<SubjectResponse>> {
    return patchVersioned<SubjectResponse>(`/api/v1/subjects/${subjectId}`, body, etag);
  },
};
