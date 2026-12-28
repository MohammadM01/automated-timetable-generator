import { getVersioned, http, patchVersioned, postVersioned, putVersioned } from "../../lib/api/client";
import type { VersionedResponse } from "../../types/api";
import type {
  BulkCreateDivisionsRequest,
  BulkCreateDivisionsResponse,
  BulkDivisionsPreviewResponse,
  ClassCapacityResponse,
  ClassSectionListResponse,
  ClassSectionResponse,
  ClassUnavailabilityResponse,
  CreateClassSectionRequest,
  CreateStandardRequest,
  ReplaceClassUnavailabilityRequest,
  StandardListResponse,
  StandardResponse,
  UpdateClassSectionRequest,
  UpdateStandardRequest,
} from "../../types/schoolConfigApi";

export const classesApi = {
  async listStandards(yearId: string, active?: boolean, signal?: AbortSignal): Promise<StandardListResponse> {
    const res = await http.get<StandardListResponse>(`/api/v1/academic-years/${yearId}/standards`, {
      params: active !== undefined ? { active } : undefined,
      signal,
    });
    return res.data;
  },

  getStandard(yearId: string, standardId: string, signal?: AbortSignal): Promise<VersionedResponse<StandardResponse>> {
    return getVersioned<StandardResponse>(`/api/v1/academic-years/${yearId}/standards/${standardId}`, signal);
  },

  createStandard(yearId: string, body: CreateStandardRequest): Promise<VersionedResponse<StandardResponse>> {
    return postVersioned<StandardResponse>(`/api/v1/academic-years/${yearId}/standards`, body);
  },

  updateStandard(
    yearId: string,
    standardId: string,
    body: UpdateStandardRequest,
    etag: string | null
  ): Promise<VersionedResponse<StandardResponse>> {
    return patchVersioned<StandardResponse>(`/api/v1/academic-years/${yearId}/standards/${standardId}`, body, etag);
  },

  async listClassSections(
    yearId: string,
    params: { standardId?: string; active?: boolean } = {},
    signal?: AbortSignal
  ): Promise<ClassSectionListResponse> {
    const res = await http.get<ClassSectionListResponse>(`/api/v1/academic-years/${yearId}/class-sections`, {
      params: {
        ...(params.standardId ? { standardId: params.standardId } : {}),
        ...(params.active !== undefined ? { active: params.active } : {}),
      },
      signal,
    });
    return res.data;
  },

  getClassSection(
    yearId: string,
    classSectionId: string,
    signal?: AbortSignal
  ): Promise<VersionedResponse<ClassSectionResponse>> {
    return getVersioned<ClassSectionResponse>(
      `/api/v1/academic-years/${yearId}/class-sections/${classSectionId}`,
      signal
    );
  },

  createClassSection(
    yearId: string,
    body: CreateClassSectionRequest
  ): Promise<VersionedResponse<ClassSectionResponse>> {
    return postVersioned<ClassSectionResponse>(`/api/v1/academic-years/${yearId}/class-sections`, body);
  },

  updateClassSection(
    yearId: string,
    classSectionId: string,
    body: UpdateClassSectionRequest,
    etag: string | null
  ): Promise<VersionedResponse<ClassSectionResponse>> {
    return patchVersioned<ClassSectionResponse>(
      `/api/v1/academic-years/${yearId}/class-sections/${classSectionId}`,
      body,
      etag
    );
  },

  async previewBulkDivisions(
    yearId: string,
    standardId: string,
    body: BulkCreateDivisionsRequest
  ): Promise<BulkDivisionsPreviewResponse> {
    const res = await http.post<BulkDivisionsPreviewResponse>(
      `/api/v1/academic-years/${yearId}/standards/${standardId}/class-sections/bulk-preview`,
      body
    );
    return res.data;
  },

  async bulkCreateDivisions(
    yearId: string,
    standardId: string,
    body: BulkCreateDivisionsRequest
  ): Promise<BulkCreateDivisionsResponse> {
    const res = await http.post<BulkCreateDivisionsResponse>(
      `/api/v1/academic-years/${yearId}/standards/${standardId}/class-sections/bulk`,
      body
    );
    return res.data;
  },

  getUnavailability(
    yearId: string,
    classSectionId: string,
    signal?: AbortSignal
  ): Promise<VersionedResponse<ClassUnavailabilityResponse>> {
    return getVersioned<ClassUnavailabilityResponse>(
      `/api/v1/academic-years/${yearId}/class-sections/${classSectionId}/unavailability`,
      signal
    );
  },

  replaceUnavailability(
    yearId: string,
    classSectionId: string,
    body: ReplaceClassUnavailabilityRequest,
    etag: string | null
  ): Promise<VersionedResponse<ClassUnavailabilityResponse>> {
    return putVersioned<ClassUnavailabilityResponse>(
      `/api/v1/academic-years/${yearId}/class-sections/${classSectionId}/unavailability`,
      body,
      etag
    );
  },

  async getCapacity(
    yearId: string,
    classSectionId: string,
    signal?: AbortSignal
  ): Promise<ClassCapacityResponse> {
    const res = await http.get<ClassCapacityResponse>(
      `/api/v1/academic-years/${yearId}/class-sections/${classSectionId}/capacity`,
      { signal }
    );
    return res.data;
  },
};
