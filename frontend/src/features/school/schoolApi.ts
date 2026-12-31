import { getVersioned, http, patchVersioned, postVersioned, putVersioned } from "../../lib/api/client";
import type {
  AcademicTermResponse,
  AcademicYearListResponse,
  AcademicYearResponse,
  CreateAcademicTermRequest,
  CreateAcademicYearRequest,
  SchoolProfileResponse,
  SchoolSettingsResponse,
  UpdateAcademicYearRequest,
  UpdateSchoolProfileRequest,
  UpdateSchoolSettingsRequest,
  VersionedResponse,
} from "../../types/api";

export const schoolApi = {
  getProfile(signal?: AbortSignal): Promise<VersionedResponse<SchoolProfileResponse>> {
    return getVersioned<SchoolProfileResponse>("/api/v1/school", signal);
  },

  updateProfile(
    body: UpdateSchoolProfileRequest,
    etag: string | null
  ): Promise<VersionedResponse<SchoolProfileResponse>> {
    return patchVersioned<SchoolProfileResponse>("/api/v1/school", body, etag);
  },

  getSettings(signal?: AbortSignal): Promise<VersionedResponse<SchoolSettingsResponse>> {
    return getVersioned<SchoolSettingsResponse>("/api/v1/school/settings", signal);
  },

  updateSettings(
    body: UpdateSchoolSettingsRequest,
    etag: string | null
  ): Promise<VersionedResponse<SchoolSettingsResponse>> {
    return putVersioned<SchoolSettingsResponse>("/api/v1/school/settings", body, etag);
  },

  async listYears(signal?: AbortSignal): Promise<AcademicYearResponse[]> {
    const res = await http.get<AcademicYearListResponse>("/api/v1/academic-years", { signal });
    return res.data.items;
  },

  getYear(yearId: string, signal?: AbortSignal): Promise<VersionedResponse<AcademicYearResponse>> {
    return getVersioned<AcademicYearResponse>(`/api/v1/academic-years/${yearId}`, signal);
  },

  createYear(body: CreateAcademicYearRequest): Promise<VersionedResponse<AcademicYearResponse>> {
    return postVersioned<AcademicYearResponse>("/api/v1/academic-years", body);
  },

  updateYear(
    yearId: string,
    body: UpdateAcademicYearRequest,
    etag: string | null
  ): Promise<VersionedResponse<AcademicYearResponse>> {
    return patchVersioned<AcademicYearResponse>(`/api/v1/academic-years/${yearId}`, body, etag);
  },

  async createTerm(yearId: string, body: CreateAcademicTermRequest): Promise<AcademicTermResponse> {
    const res = await http.post<AcademicTermResponse>(`/api/v1/academic-years/${yearId}/terms`, body);
    return res.data;
  },

  async updateTerm(yearId: string, termId: string, body: CreateAcademicTermRequest): Promise<AcademicTermResponse> {
    const res = await http.patch<AcademicTermResponse>(`/api/v1/academic-years/${yearId}/terms/${termId}`, body);
    return res.data;
  },

  async deleteTerm(yearId: string, termId: string): Promise<void> {
    await http.delete(`/api/v1/academic-years/${yearId}/terms/${termId}`);
  },
};
