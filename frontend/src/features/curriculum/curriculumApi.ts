import { deleteVersioned, getVersioned, http, putVersioned } from "../../lib/api/client";
import type { VersionedResponse } from "../../types/api";
import type {
  ClassCurriculumResponse,
  EffectiveSubjectRequirementListResponse,
  EffectiveSubjectRequirementResponse,
  ReplaceTeacherEligibilitiesRequest,
  TeacherEligibilitiesResponse,
  UpsertSubjectRequirementRequest,
} from "../../types/schoolConfigApi";

export const curriculumApi = {
  async listEffectiveRequirements(
    yearId: string,
    params: { standardId?: string; classSectionId?: string; includeInherited?: boolean } = {},
    signal?: AbortSignal
  ): Promise<EffectiveSubjectRequirementListResponse> {
    const res = await http.get<EffectiveSubjectRequirementListResponse>(
      `/api/v1/academic-years/${yearId}/subject-requirements`,
      {
        params: {
          ...(params.standardId ? { standardId: params.standardId } : {}),
          ...(params.classSectionId ? { classSectionId: params.classSectionId } : {}),
          includeInherited: params.includeInherited ?? true,
        },
        signal,
      }
    );
    return res.data;
  },

  getClassCurriculum(
    yearId: string,
    classSectionId: string,
    signal?: AbortSignal
  ): Promise<VersionedResponse<ClassCurriculumResponse>> {
    return getVersioned<ClassCurriculumResponse>(
      `/api/v1/academic-years/${yearId}/class-sections/${classSectionId}/curriculum`,
      signal
    );
  },

  getStandardRequirement(
    yearId: string,
    standardId: string,
    subjectId: string,
    signal?: AbortSignal
  ): Promise<VersionedResponse<EffectiveSubjectRequirementResponse>> {
    return getVersioned<EffectiveSubjectRequirementResponse>(
      `/api/v1/academic-years/${yearId}/standards/${standardId}/subject-requirements/${subjectId}`,
      signal
    );
  },

  upsertStandardRequirement(
    yearId: string,
    standardId: string,
    subjectId: string,
    body: UpsertSubjectRequirementRequest,
    opts: { etag?: string | null; isCreate?: boolean }
  ): Promise<VersionedResponse<EffectiveSubjectRequirementResponse>> {
    return putVersioned<EffectiveSubjectRequirementResponse>(
      `/api/v1/academic-years/${yearId}/standards/${standardId}/subject-requirements/${subjectId}`,
      body,
      opts.isCreate ? null : opts.etag ?? null,
      opts.isCreate ? "*" : null
    );
  },

  deactivateStandardRequirement(
    yearId: string,
    standardId: string,
    subjectId: string,
    etag: string | null
  ): Promise<void> {
    return deleteVersioned(
      `/api/v1/academic-years/${yearId}/standards/${standardId}/subject-requirements/${subjectId}`,
      etag
    );
  },

  getDivisionOverride(
    yearId: string,
    classSectionId: string,
    subjectId: string,
    signal?: AbortSignal
  ): Promise<VersionedResponse<EffectiveSubjectRequirementResponse>> {
    return getVersioned<EffectiveSubjectRequirementResponse>(
      `/api/v1/academic-years/${yearId}/class-sections/${classSectionId}/subject-requirements/${subjectId}`,
      signal
    );
  },

  upsertDivisionOverride(
    yearId: string,
    classSectionId: string,
    subjectId: string,
    body: UpsertSubjectRequirementRequest,
    opts: { etag?: string | null; isCreate?: boolean }
  ): Promise<VersionedResponse<EffectiveSubjectRequirementResponse>> {
    return putVersioned<EffectiveSubjectRequirementResponse>(
      `/api/v1/academic-years/${yearId}/class-sections/${classSectionId}/subject-requirements/${subjectId}`,
      body,
      opts.isCreate ? null : opts.etag ?? null,
      opts.isCreate ? "*" : null
    );
  },

  deleteDivisionOverride(
    yearId: string,
    classSectionId: string,
    subjectId: string,
    etag: string | null
  ): Promise<void> {
    return deleteVersioned(
      `/api/v1/academic-years/${yearId}/class-sections/${classSectionId}/subject-requirements/${subjectId}`,
      etag
    );
  },

  getTeacherEligibilities(
    teacherId: string,
    signal?: AbortSignal
  ): Promise<VersionedResponse<TeacherEligibilitiesResponse>> {
    return getVersioned<TeacherEligibilitiesResponse>(`/api/v1/teachers/${teacherId}/eligibilities`, signal);
  },

  replaceTeacherEligibilities(
    teacherId: string,
    body: ReplaceTeacherEligibilitiesRequest,
    etag: string | null
  ): Promise<VersionedResponse<TeacherEligibilitiesResponse>> {
    return putVersioned<TeacherEligibilitiesResponse>(`/api/v1/teachers/${teacherId}/eligibilities`, body, etag);
  },
};
