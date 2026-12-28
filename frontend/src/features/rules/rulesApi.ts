import { deleteVersioned, getVersioned, http, postVersioned, putVersioned } from "../../lib/api/client";
import type { VersionedResponse } from "../../types/api";
import type {
  CreateRuleProfileRequest,
  ReplaceSubjectSlotPrefsRequest,
  RuleProfileListResponse,
  RuleProfileResponse,
  SubjectSlotPrefsResponse,
  UpdateRuleProfileRequest,
} from "../../types/schoolConfigApi";

export const rulesApi = {
  async listProfiles(yearId: string, signal?: AbortSignal): Promise<RuleProfileListResponse> {
    const res = await http.get<RuleProfileListResponse>(`/api/v1/academic-years/${yearId}/rule-profiles`, { signal });
    return res.data;
  },

  getEffectiveProfile(yearId: string, signal?: AbortSignal): Promise<VersionedResponse<RuleProfileResponse>> {
    return getVersioned<RuleProfileResponse>(`/api/v1/academic-years/${yearId}/rule-profiles/effective`, signal);
  },

  createProfile(yearId: string, body: CreateRuleProfileRequest): Promise<VersionedResponse<RuleProfileResponse>> {
    return postVersioned<RuleProfileResponse>(`/api/v1/academic-years/${yearId}/rule-profiles`, body);
  },

  updateProfile(
    yearId: string,
    profileId: string,
    body: UpdateRuleProfileRequest,
    etag: string | null
  ): Promise<VersionedResponse<RuleProfileResponse>> {
    return putVersioned<RuleProfileResponse>(
      `/api/v1/academic-years/${yearId}/rule-profiles/${profileId}`,
      body,
      etag
    );
  },

  resetDefaults(
    yearId: string,
    profileId: string,
    etag: string | null
  ): Promise<VersionedResponse<RuleProfileResponse>> {
    const res = http.post<RuleProfileResponse>(
      `/api/v1/academic-years/${yearId}/rule-profiles/${profileId}/reset-defaults`,
      {},
      { headers: etag ? { "If-Match": etag } : undefined }
    );
    return res.then((r) => ({ data: r.data, etag: (r.headers["etag"] as string | undefined) ?? null }));
  },

  activateProfile(
    yearId: string,
    profileId: string,
    etag: string | null
  ): Promise<VersionedResponse<RuleProfileResponse>> {
    const res = http.post<RuleProfileResponse>(
      `/api/v1/academic-years/${yearId}/rule-profiles/${profileId}/activate`,
      {},
      { headers: etag ? { "If-Match": etag } : undefined }
    );
    return res.then((r) => ({ data: r.data, etag: (r.headers["etag"] as string | undefined) ?? null }));
  },

  getStandardPrefs(
    yearId: string,
    standardId: string,
    subjectId: string,
    signal?: AbortSignal
  ): Promise<VersionedResponse<SubjectSlotPrefsResponse>> {
    return getVersioned<SubjectSlotPrefsResponse>(
      `/api/v1/academic-years/${yearId}/standards/${standardId}/subjects/${subjectId}/slot-preferences`,
      signal
    );
  },

  replaceStandardPrefs(
    yearId: string,
    standardId: string,
    subjectId: string,
    body: ReplaceSubjectSlotPrefsRequest,
    etag: string | null
  ): Promise<VersionedResponse<SubjectSlotPrefsResponse>> {
    return putVersioned<SubjectSlotPrefsResponse>(
      `/api/v1/academic-years/${yearId}/standards/${standardId}/subjects/${subjectId}/slot-preferences`,
      body,
      etag
    );
  },

  clearStandardPrefs(yearId: string, standardId: string, subjectId: string, etag: string | null): Promise<void> {
    return deleteVersioned(
      `/api/v1/academic-years/${yearId}/standards/${standardId}/subjects/${subjectId}/slot-preferences`,
      etag
    );
  },

  getClassPrefs(
    yearId: string,
    classSectionId: string,
    subjectId: string,
    signal?: AbortSignal
  ): Promise<VersionedResponse<SubjectSlotPrefsResponse>> {
    return getVersioned<SubjectSlotPrefsResponse>(
      `/api/v1/academic-years/${yearId}/class-sections/${classSectionId}/subjects/${subjectId}/slot-preferences`,
      signal
    );
  },

  replaceClassPrefs(
    yearId: string,
    classSectionId: string,
    subjectId: string,
    body: ReplaceSubjectSlotPrefsRequest,
    etag: string | null
  ): Promise<VersionedResponse<SubjectSlotPrefsResponse>> {
    return putVersioned<SubjectSlotPrefsResponse>(
      `/api/v1/academic-years/${yearId}/class-sections/${classSectionId}/subjects/${subjectId}/slot-preferences`,
      body,
      etag
    );
  },

  clearClassPrefs(yearId: string, classSectionId: string, subjectId: string, etag: string | null): Promise<void> {
    return deleteVersioned(
      `/api/v1/academic-years/${yearId}/class-sections/${classSectionId}/subjects/${subjectId}/slot-preferences`,
      etag
    );
  },
};
