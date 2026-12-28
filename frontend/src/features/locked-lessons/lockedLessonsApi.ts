import { deleteVersioned, getVersioned, http, patchVersioned, postVersioned } from "../../lib/api/client";
import type { VersionedResponse } from "../../types/api";
import type {
  CreateLockedLessonRequest,
  LockedLessonListResponse,
  LockedLessonResponse,
  MoveLockedLessonRequest,
} from "../../types/schoolConfigApi";

export const lockedLessonsApi = {
  async listLocks(
    yearId: string,
    params: { classSectionId?: string; teacherId?: string; subjectId?: string; dayOfWeek?: number } = {},
    signal?: AbortSignal
  ): Promise<LockedLessonListResponse> {
    const res = await http.get<LockedLessonListResponse>(
      `/api/v1/academic-years/${yearId}/locked-lessons`,
      { params, signal }
    );
    return res.data;
  },

  getLock(yearId: string, lockId: string, signal?: AbortSignal): Promise<VersionedResponse<LockedLessonResponse>> {
    return getVersioned<LockedLessonResponse>(
      `/api/v1/academic-years/${yearId}/locked-lessons/${lockId}`,
      signal
    );
  },

  createLock(yearId: string, body: CreateLockedLessonRequest): Promise<VersionedResponse<LockedLessonResponse>> {
    return postVersioned<LockedLessonResponse>(`/api/v1/academic-years/${yearId}/locked-lessons`, body);
  },

  moveLock(
    yearId: string,
    lockId: string,
    body: MoveLockedLessonRequest,
    etag: string | null
  ): Promise<VersionedResponse<LockedLessonResponse>> {
    return patchVersioned<LockedLessonResponse>(
      `/api/v1/academic-years/${yearId}/locked-lessons/${lockId}`,
      body,
      etag
    );
  },

  deleteLock(yearId: string, lockId: string, etag: string | null): Promise<void> {
    return deleteVersioned(`/api/v1/academic-years/${yearId}/locked-lessons/${lockId}`, etag);
  },
};
