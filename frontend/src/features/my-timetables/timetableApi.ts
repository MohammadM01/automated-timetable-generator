import { buildVersionHeaders, extractVersionToken, http } from "../../lib/api/client";
import type { VersionedResponse } from "../../types/api";
import type {
  GenerationDisplayMetadata,
  ScheduledLesson,
  SoftPenaltyItem,
} from "../../types/generationApi";

export type TimetableVersionStatus = "DRAFT" | "PUBLISHED" | "SUPERSEDED";

export interface TimetableVersionSummary {
  id: string;
  academicYearId: string;
  versionNumber: number;
  name: string;
  status: TimetableVersionStatus;
  sourceJobId: string | null;
  sourceAlternativeId: string | null;
  sourceAlternativeCode: string | null;
  sourceVersionId: string | null;
  snapshotConfigRevision: number;
  snapshotCalendarRevision: number;
  currentConfigRevision: number;
  stale: boolean;
  hasDisplayMetadata: boolean;
  canonicalHash: string;
  qualityScore: number | null;
  valid: boolean;
  hardViolationCount: number;
  totalLessons: number;
  totalPeriods: number;
  currentRevisionNo: number;
  maxRevisionNo: number;
  manualEditCount: number;
  canUndo: boolean;
  canRedo: boolean;
  createdByName: string;
  publishedByName: string | null;
  publishedAt: string | null;
  supersededAt: string | null;
  publicationNote: string | null;
  createdAt: string;
  updatedAt: string;
  versionLock: number;
}

export interface TimetableDetail {
  version: TimetableVersionSummary;
  qualityBreakdown: SoftPenaltyItem[];
  lessons: ScheduledLesson[];
}

export interface TimetableRevision {
  id: string;
  revisionNo: number;
  actionType: string;
  activeBranch: boolean;
  summaryMessage: string;
  beforeLessons: ScheduledLesson[];
  afterLessons: ScheduledLesson[];
  canonicalHash: string;
  qualityScore: number | null;
  qualityDelta: number | null;
  actorName: string;
  createdAt: string;
}

export interface TimetableRevisionList {
  versionId: string;
  currentRevisionNo: number;
  maxRevisionNo: number;
  items: TimetableRevision[];
}

export interface ConflictDetail {
  code: string;
  constraintId: string;
  teacherId: string | null;
  teacherName: string | null;
  classSectionId: string | null;
  className: string | null;
  subjectId: string | null;
  subjectCode: string | null;
  subjectName: string | null;
  dayOfWeek: number | null;
  dayLabel: string | null;
  slotId: string | null;
  slotLabel: string | null;
  message: string;
}

export interface EditResponse {
  applied: boolean;
  timetable: TimetableDetail;
  revision: TimetableRevision | null;
  conflicts: ConflictDetail[];
  message: string;
}

export interface MoveSuggestion {
  kind: "MOVE" | "SWAP";
  targetLessonKey: string | null;
  targetDayId: string;
  targetDayOfWeek: number;
  targetDayLabel: string;
  targetStartSlotId: string;
  targetStartSlotLabel: string;
  targetOccupiedSlotIds: string[];
  swapPartnerSummary: string | null;
  resultingQualityScore: number | null;
  qualityDelta: number | null;
}

export interface VersionCompareResponse {
  leftVersion: TimetableVersionSummary;
  rightVersion: TimetableVersionSummary;
  changedClassSlotCount: number;
  changedClassSlotKeys: string[];
  qualityScoreDelta: number | null;
}

export function buildLessonKey(l: ScheduledLesson): string {
  return `${l.assignmentId}|${l.durationPeriods}|${l.startSlotId}|${l.locked ? "L" : "G"}`;
}

function wrapVersioned<T>(data: T, headers: Record<string, unknown>): VersionedResponse<T> {
  return { data, etag: extractVersionToken(headers) };
}

export const timetableApi = {
  async listVersions(
    params: { academicYearId?: string; status?: TimetableVersionStatus } = {},
    signal?: AbortSignal
  ): Promise<{ items: TimetableVersionSummary[] }> {
    const res = await http.get<{ items: TimetableVersionSummary[] }>("/api/v1/timetables", {
      params,
      signal,
    });
    return res.data;
  },

  async getPublishedForYear(yearId: string, signal?: AbortSignal): Promise<VersionedResponse<TimetableDetail>> {
    const res = await http.get<TimetableDetail>("/api/v1/timetables/published", {
      params: { academicYearId: yearId },
      signal,
    });
    return wrapVersioned(res.data, res.headers);
  },

  async createDraft(body: { jobId: string; alternativeId: string; name: string }): Promise<VersionedResponse<TimetableDetail>> {
    const res = await http.post<TimetableDetail>("/api/v1/timetables/drafts", body);
    return wrapVersioned(res.data, res.headers);
  },

  async getVersion(versionId: string, signal?: AbortSignal): Promise<VersionedResponse<TimetableDetail>> {
    const res = await http.get<TimetableDetail>(`/api/v1/timetables/${versionId}`, { signal });
    return wrapVersioned(res.data, res.headers);
  },

  async getMetadata(versionId: string, signal?: AbortSignal): Promise<GenerationDisplayMetadata> {
    const res = await http.get<GenerationDisplayMetadata>(`/api/v1/timetables/${versionId}/metadata`, { signal });
    return res.data;
  },

  async listRevisions(versionId: string, signal?: AbortSignal): Promise<TimetableRevisionList> {
    const res = await http.get<TimetableRevisionList>(`/api/v1/timetables/${versionId}/revisions`, { signal });
    return res.data;
  },

  async getSuggestions(versionId: string, lessonKey: string, limit = 12, signal?: AbortSignal): Promise<MoveSuggestion[]> {
    const res = await http.get<{ lessonKey: string; suggestions: MoveSuggestion[] }>(
      `/api/v1/timetables/${versionId}/suggestions`,
      { params: { lessonKey, limit }, signal }
    );
    return res.data.suggestions;
  },

  async renameDraft(versionId: string, name: string, etag: string): Promise<VersionedResponse<TimetableDetail>> {
    const res = await http.patch<TimetableDetail>(
      `/api/v1/timetables/${versionId}`,
      { name },
      { headers: buildVersionHeaders(etag) }
    );
    return wrapVersioned(res.data, res.headers);
  },

  async duplicate(versionId: string, name: string): Promise<VersionedResponse<TimetableDetail>> {
    const res = await http.post<TimetableDetail>(`/api/v1/timetables/${versionId}/duplicate`, { name });
    return wrapVersioned(res.data, res.headers);
  },

  async restoreAsDraft(versionId: string, name: string): Promise<VersionedResponse<TimetableDetail>> {
    const res = await http.post<TimetableDetail>(`/api/v1/timetables/${versionId}/restore`, { name });
    return wrapVersioned(res.data, res.headers);
  },

  async moveLesson(
    versionId: string,
    body: { lessonKey: string; targetDayId: string; targetStartSlotId: string; idempotencyKey?: string },
    etag: string
  ): Promise<VersionedResponse<EditResponse>> {
    const res = await http.post<EditResponse>(`/api/v1/timetables/${versionId}/edits/move`, body, {
      headers: buildVersionHeaders(etag),
      validateStatus: (s) => (s >= 200 && s < 300) || s === 422,
    });
    return wrapVersioned(res.data, res.headers);
  },

  async swapLessons(
    versionId: string,
    body: { lessonKeyA: string; lessonKeyB: string; idempotencyKey?: string },
    etag: string
  ): Promise<VersionedResponse<EditResponse>> {
    const res = await http.post<EditResponse>(`/api/v1/timetables/${versionId}/edits/swap`, body, {
      headers: buildVersionHeaders(etag),
      validateStatus: (s) => (s >= 200 && s < 300) || s === 422,
    });
    return wrapVersioned(res.data, res.headers);
  },

  async reassignRoom(
    versionId: string,
    body: { lessonKey: string; targetRoomId: string | null; idempotencyKey?: string },
    etag: string
  ): Promise<VersionedResponse<EditResponse>> {
    const res = await http.post<EditResponse>(`/api/v1/timetables/${versionId}/edits/room`, body, {
      headers: buildVersionHeaders(etag),
      validateStatus: (s) => (s >= 200 && s < 300) || s === 422,
    });
    return wrapVersioned(res.data, res.headers);
  },

  async undo(versionId: string, etag: string): Promise<VersionedResponse<TimetableDetail>> {
    const res = await http.post<TimetableDetail>(
      `/api/v1/timetables/${versionId}/undo`,
      {},
      { headers: buildVersionHeaders(etag) }
    );
    return wrapVersioned(res.data, res.headers);
  },

  async redo(versionId: string, etag: string): Promise<VersionedResponse<TimetableDetail>> {
    const res = await http.post<TimetableDetail>(
      `/api/v1/timetables/${versionId}/redo`,
      {},
      { headers: buildVersionHeaders(etag) }
    );
    return wrapVersioned(res.data, res.headers);
  },

  async publish(versionId: string, note: string | undefined, etag: string): Promise<VersionedResponse<TimetableDetail>> {
    const res = await http.post<TimetableDetail>(
      `/api/v1/timetables/${versionId}/publish`,
      { note },
      { headers: buildVersionHeaders(etag) }
    );
    return wrapVersioned(res.data, res.headers);
  },

  async compareVersions(leftId: string, rightId: string, signal?: AbortSignal): Promise<VersionCompareResponse> {
    const res = await http.get<VersionCompareResponse>("/api/v1/timetables/compare", {
      params: { leftId, rightId },
      signal,
    });
    return res.data;
  },
};
