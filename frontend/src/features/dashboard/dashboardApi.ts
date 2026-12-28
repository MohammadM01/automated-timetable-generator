import { getVersioned, http, patchVersioned, postVersioned } from "../../lib/api/client";
import type {
  AcademicYearListResponse,
  AcademicYearResponse,
  AssignmentCoverageResponse,
  ClassSectionListResponse,
  ConfigCompletenessResponse,
  CreateAcademicYearRequest,
  PrincipalProfileResponse,
  SchoolProfileResponse,
  TeacherPageMeta,
  UpdateAcademicYearRequest,
  UpsertPrincipalProfileRequest,
  VersionedResponse,
} from "../../types/api";

export const dashboardApi = {
  getSchoolProfile(signal?: AbortSignal): Promise<VersionedResponse<SchoolProfileResponse>> {
    return getVersioned<SchoolProfileResponse>("/api/v1/school", signal);
  },

  async listAcademicYears(signal?: AbortSignal): Promise<AcademicYearResponse[]> {
    const res = await http.get<AcademicYearListResponse>("/api/v1/academic-years", { signal });
    return res.data.items;
  },

  createAcademicYear(body: CreateAcademicYearRequest): Promise<VersionedResponse<AcademicYearResponse>> {
    return postVersioned<AcademicYearResponse>("/api/v1/academic-years", body);
  },

  updateAcademicYear(
    yearId: string,
    body: UpdateAcademicYearRequest,
    etag: string | null
  ): Promise<VersionedResponse<AcademicYearResponse>> {
    return patchVersioned<AcademicYearResponse>(`/api/v1/academic-years/${yearId}`, body, etag);
  },

  getAcademicYear(yearId: string, signal?: AbortSignal): Promise<VersionedResponse<AcademicYearResponse>> {
    return getVersioned<AcademicYearResponse>(`/api/v1/academic-years/${yearId}`, signal);
  },

  async getConfigStatus(yearId?: string | null, signal?: AbortSignal): Promise<ConfigCompletenessResponse> {
    const res = await http.get<ConfigCompletenessResponse>("/api/v1/school/config-status", {
      params: yearId ? { academicYearId: yearId } : undefined,
      signal,
    });
    return res.data;
  },

  async getPrincipalProfile(yearId: string, signal?: AbortSignal): Promise<PrincipalProfileResponse> {
    const res = await http.get<PrincipalProfileResponse>(
      `/api/v1/academic-years/${yearId}/principal-profile`,
      { signal }
    );
    return res.data;
  },

  async upsertPrincipalProfile(
    yearId: string,
    body: UpsertPrincipalProfileRequest
  ): Promise<PrincipalProfileResponse> {
    const res = await http.put<PrincipalProfileResponse>(
      `/api/v1/academic-years/${yearId}/principal-profile`,
      body
    );
    return res.data;
  },

  async countActiveTeachers(signal?: AbortSignal): Promise<number> {
    const res = await http.get<TeacherPageMeta>("/api/v1/teachers", {
      params: { active: true, page: 0, size: 1 },
      signal,
    });
    return res.data.totalElements;
  },

  async countActiveSubjects(signal?: AbortSignal): Promise<number> {
    const res = await http.get<TeacherPageMeta>("/api/v1/subjects", {
      params: { active: true, page: 0, size: 1 },
      signal,
    });
    return res.data.totalElements;
  },

  async countActiveClasses(yearId: string, signal?: AbortSignal): Promise<number> {
    const res = await http.get<ClassSectionListResponse>(
      `/api/v1/academic-years/${yearId}/class-sections`,
      { params: { active: true }, signal }
    );
    return res.data.items.length;
  },

  async getCoverage(yearId: string, signal?: AbortSignal): Promise<AssignmentCoverageResponse> {
    const res = await http.get<AssignmentCoverageResponse>(
      `/api/v1/academic-years/${yearId}/teaching-assignments/coverage`,
      { signal }
    );
    return res.data;
  },
};
