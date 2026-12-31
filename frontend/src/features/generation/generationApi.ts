import { http } from "../../lib/api/client";
import { API_TIMEOUTS } from "../../lib/api/timeouts";
import type {
  AlternativePlacementsResponse,
  GenerationAlternativeListResponse,
  GenerationDisplayMetadata,
  GenerationJobPageResponse,
  GenerationJobResponse,
  GenerationJobStatus,
  SubmitGenerationJobRequest,
} from "../../types/generationApi";

export function newIdempotencyKey(): string {
  if (typeof crypto !== "undefined" && typeof crypto.randomUUID === "function") {
    return `gen-${crypto.randomUUID()}`;
  }
  return `gen-${Date.now()}-${Math.random().toString(36).slice(2, 12)}`;
}

export const generationApi = {
  async submitJob(
    body: SubmitGenerationJobRequest,
    idempotencyKey: string
  ): Promise<GenerationJobResponse> {
    const res = await http.post<GenerationJobResponse>("/api/v1/generation-jobs", body, {
      headers: { "Idempotency-Key": idempotencyKey },
      timeout: API_TIMEOUTS.GENERATION_SUBMIT,
    });
    return res.data;
  },

  async executeJob(jobId: string, signal?: AbortSignal): Promise<GenerationJobResponse> {
    const res = await http.post<GenerationJobResponse>(
      `/api/v1/generation-jobs/${jobId}/execute`,
      {},
      { signal, timeout: API_TIMEOUTS.GENERATION_EXECUTE }
    );
    return res.data;
  },

  async listJobs(
    params: { academicYearId?: string; status?: GenerationJobStatus; page?: number; size?: number } = {},
    signal?: AbortSignal
  ): Promise<GenerationJobPageResponse> {
    const res = await http.get<GenerationJobPageResponse>("/api/v1/generation-jobs", {
      params: {
        ...(params.academicYearId ? { academicYearId: params.academicYearId } : {}),
        ...(params.status ? { status: params.status } : {}),
        page: params.page ?? 0,
        size: params.size ?? 15,
      },
      signal,
    });
    return res.data;
  },

  async getJob(jobId: string, signal?: AbortSignal): Promise<GenerationJobResponse> {
    const res = await http.get<GenerationJobResponse>(`/api/v1/generation-jobs/${jobId}`, { signal });
    return res.data;
  },

  async cancelJob(jobId: string): Promise<GenerationJobResponse> {
    const res = await http.post<GenerationJobResponse>(`/api/v1/generation-jobs/${jobId}/cancellation`, {});
    return res.data;
  },

  async listAlternatives(jobId: string, signal?: AbortSignal): Promise<GenerationAlternativeListResponse> {
    const res = await http.get<GenerationAlternativeListResponse>(
      `/api/v1/generation-jobs/${jobId}/alternatives`,
      { signal }
    );
    return res.data;
  },

  async getPlacements(
    jobId: string,
    alternativeId: string,
    signal?: AbortSignal
  ): Promise<AlternativePlacementsResponse> {
    const res = await http.get<AlternativePlacementsResponse>(
      `/api/v1/generation-jobs/${jobId}/alternatives/${alternativeId}/placements`,
      { signal }
    );
    return res.data;
  },

  async getMetadata(jobId: string, signal?: AbortSignal): Promise<GenerationDisplayMetadata> {
    const res = await http.get<GenerationDisplayMetadata>(
      `/api/v1/generation-jobs/${jobId}/metadata`,
      { signal }
    );
    return res.data;
  },
};

