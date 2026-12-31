import axios, { AxiosError, type InternalAxiosRequestConfig } from "axios";
import type { CsrfTokenResponse, FieldViolation, ProblemDetailPayload, VersionedResponse } from "../../types/api";
import { getCookie } from "../utilities/cn";
import { API_TIMEOUTS } from "./timeouts";

export class ApiClientError extends Error {
  readonly status: number;
  readonly errorCode: string;
  readonly correlationId: string | null;
  readonly fieldErrors: FieldViolation[];
  readonly isNetworkError: boolean;
  readonly isStaleVersion: boolean;

  constructor(params: {
    message: string;
    status: number;
    errorCode: string;
    correlationId?: string | null;
    fieldErrors?: FieldViolation[];
    isNetworkError?: boolean;
  }) {
    super(params.message);
    this.name = "ApiClientError";
    this.status = params.status;
    this.errorCode = params.errorCode;
    this.correlationId = params.correlationId ?? null;
    this.fieldErrors = params.fieldErrors ?? [];
    this.isNetworkError = Boolean(params.isNetworkError);
    this.isStaleVersion = params.status === 412;
  }
}

let inMemoryCsrfToken: string | null = null;
let unauthorizedHandler: (() => void) | null = null;

export function setUnauthorizedHandler(fn: (() => void) | null) {
  unauthorizedHandler = fn;
}

export function clearInMemoryCsrfToken() {
  inMemoryCsrfToken = null;
}

export const http = axios.create({
  baseURL: (import.meta.env.VITE_API_BASE_URL as string | undefined) ?? "",
  withCredentials: true,
  timeout: API_TIMEOUTS.READ,
  headers: {
    Accept: "application/json",
  },
});

const SAFE_RETRY_METHODS = new Set(["get", "head"]);
const TRANSIENT_RETRY_STATUSES = new Set([502, 503, 504]);
const MAX_TRANSIENT_RETRIES = 2;

type RetryableConfig = InternalAxiosRequestConfig & {
  _retryCount?: number;
  _retryStartedAt?: number;
  _totalBudgetMs?: number;
};

function computeRetryDelayMs(err: AxiosError, attempt: number): number {
  const retryAfter = err.response?.headers?.["retry-after"] as string | undefined;
  if (retryAfter) {
    const secs = Number(retryAfter);
    if (Number.isFinite(secs) && secs >= 0 && secs <= 15) {
      return Math.round(secs * 1000);
    }
  }
  const base = 750 * Math.pow(2, attempt - 1);
  const jitter = Math.floor(Math.random() * 300);
  return Math.min(6_000, base + jitter);
}

function isRetryableTransientError(err: AxiosError): boolean {
  if (err.code === "ERR_CANCELED") return false;
  if (!err.response) {
    // Retry connection drops / gateway resets, but do not stack full timeouts.
    return err.code !== "ECONNABORTED";
  }
  return TRANSIENT_RETRY_STATUSES.has(err.response.status);
}

const MUTATING_METHODS = new Set(["post", "put", "patch", "delete"]);

export async function ensureCsrfToken(forceRefresh = false): Promise<string> {
  const cookieToken = getCookie("XSRF-TOKEN");
  if (!forceRefresh && cookieToken) {
    inMemoryCsrfToken = cookieToken;
    return cookieToken;
  }
  if (!forceRefresh && inMemoryCsrfToken) {
    return inMemoryCsrfToken;
  }
  const res = await http.get<CsrfTokenResponse>("/api/v1/auth/csrf");
  const token = getCookie("XSRF-TOKEN") ?? res.data.token;
  inMemoryCsrfToken = token;
  return token;
}

export function syncCsrfTokenFromCookie() {
  const cookie = getCookie("XSRF-TOKEN");
  if (cookie) {
    inMemoryCsrfToken = cookie;
  }
}

http.interceptors.request.use(async (config: InternalAxiosRequestConfig) => {
  const method = (config.method ?? "get").toLowerCase();
  if (MUTATING_METHODS.has(method) && config.url !== "/api/v1/auth/csrf") {
    const token = await ensureCsrfToken(false);
    if (token) {
      config.headers.set("X-XSRF-TOKEN", token);
    }
  }
  return config;
});

function normalizeAxiosError(error: unknown): ApiClientError {
  if (error instanceof ApiClientError) return error;
  if (!axios.isAxiosError(error)) {
    return new ApiClientError({
      message: "An unexpected error occurred. Please try again.",
      status: 0,
      errorCode: "UNEXPECTED_ERROR",
    });
  }
  const ax = error as AxiosError<ProblemDetailPayload>;
  if (!ax.response) {
    return new ApiClientError({
      message: ax.code === "ERR_CANCELED"
        ? "Request was cancelled."
        : "Unable to connect. Please try again.",
      status: 0,
      errorCode: ax.code === "ERR_CANCELED" ? "REQUEST_CANCELLED" : "NETWORK_ERROR",
      isNetworkError: ax.code !== "ERR_CANCELED",
    });
  }

  const status = ax.response.status;
  const data = ax.response.data;
  const correlationId =
    (typeof data?.correlationId === "string" ? data.correlationId : null) ??
    (ax.response.headers["x-correlation-id"] as string | undefined) ??
    null;

  const fallbackByStatus: Record<number, string> = {
    401: "Your session has expired. Please sign in again.",
    403: "You do not have permission to perform this action.",
    404: "The requested record could not be found.",
    409: "This change conflicts with an existing record or dependency.",
    412: "Someone updated this information while you were editing it. Review the latest version before saving.",
    422: "Please review the highlighted fields and try again.",
    428: "A version check is required before saving. Refresh and try again.",
    429: "Too many requests. Please wait a moment and try again.",
  };

  return new ApiClientError({
    message: data?.detail || fallbackByStatus[status] || data?.title || "Request failed. Please try again.",
    status,
    errorCode: data?.errorCode || `HTTP_${status}`,
    correlationId,
    fieldErrors: Array.isArray(data?.fieldErrors) ? data.fieldErrors : [],
  });
}

http.interceptors.response.use(
  (response) => {
    syncCsrfTokenFromCookie();
    return response;
  },
  async (error: unknown) => {
    // Bounded exponential-backoff retry strictly for safe idempotent reads (GET/HEAD)
    // on transient cold-start/gateway errors (502/503/504 or connection drop).
    // Non-idempotent mutations (login, register, imports, publish, edits, generate) are NEVER retried here.
    if (axios.isAxiosError(error) && error.config) {
      const cfg = error.config as RetryableConfig;
      const method = (cfg.method ?? "get").toLowerCase();
      const attempt = cfg._retryCount ?? 0;
      if (cfg._retryStartedAt === undefined) {
        cfg._retryStartedAt = Date.now();
        cfg._totalBudgetMs = Math.min(cfg.timeout ?? API_TIMEOUTS.READ, 60_000);
      }
      if (
        SAFE_RETRY_METHODS.has(method) &&
        attempt < MAX_TRANSIENT_RETRIES &&
        isRetryableTransientError(error)
      ) {
        const delayMs = computeRetryDelayMs(error, attempt + 1);
        const elapsedMs = Date.now() - cfg._retryStartedAt;
        const remainingMs = (cfg._totalBudgetMs ?? API_TIMEOUTS.READ) - elapsedMs - delayMs;
        // Enforce total retry wall-clock budget so a 45s SESSION check never stalls for minutes.
        if (remainingMs >= 1_500) {
          cfg._retryCount = attempt + 1;
          cfg.timeout = Math.max(1_500, remainingMs);
          await new Promise((r) => setTimeout(r, delayMs));
          return http.request(cfg);
        }
      }
    }

    const normalized = normalizeAxiosError(error);
    const reqUrl = axios.isAxiosError(error) ? error.config?.url ?? "" : "";
    if (
      normalized.status === 401 &&
      !reqUrl.includes("/api/v1/auth/me") &&
      !reqUrl.includes("/api/v1/auth/login") &&
      !reqUrl.includes("/api/v1/auth/register") &&
      unauthorizedHandler
    ) {
      unauthorizedHandler();
    }
    return Promise.reject(normalized);
  }
);

export function extractVersionToken(headers: Record<string, unknown> | undefined): string | null {
  if (!headers) return null;
  const xrv = headers["x-resource-version"];
  if (typeof xrv === "string") {
    const t = xrv.trim();
    if (t && !t.startsWith("W/") && !t.startsWith("w/")) {
      return t;
    }
  }
  const etag = headers["etag"];
  if (typeof etag === "string") {
    const t = etag.trim();
    if (t && !t.startsWith("W/") && !t.startsWith("w/")) {
      return t;
    }
  }
  return null;
}

export function buildVersionHeaders(
  ifMatch?: string | null,
  ifNoneMatch?: string | null
): Record<string, string> | undefined {
  const headers: Record<string, string> = {};
  if (ifMatch && ifMatch.trim()) {
    const token = ifMatch.trim();
    headers["If-Match"] = token;
    headers["If-Resource-Version"] = token;
  }
  if (ifNoneMatch && ifNoneMatch.trim()) {
    headers["If-None-Match"] = ifNoneMatch.trim();
  }
  return Object.keys(headers).length > 0 ? headers : undefined;
}

export async function getVersioned<T>(url: string, signal?: AbortSignal): Promise<VersionedResponse<T>> {
  const res = await http.get<T>(url, { signal });
  return {
    data: res.data,
    etag: extractVersionToken(res.headers),
  };
}

export async function postVersioned<T>(
  url: string,
  body: unknown,
  ifNoneMatch?: string
): Promise<VersionedResponse<T>> {
  const res = await http.post<T>(url, body, {
    headers: buildVersionHeaders(null, ifNoneMatch),
  });
  return {
    data: res.data,
    etag: extractVersionToken(res.headers),
  };
}

export async function patchVersioned<T>(
  url: string,
  body: unknown,
  ifMatch?: string | null
): Promise<VersionedResponse<T>> {
  const res = await http.patch<T>(url, body, {
    headers: buildVersionHeaders(ifMatch),
  });
  return {
    data: res.data,
    etag: extractVersionToken(res.headers),
  };
}

export async function putVersioned<T>(
  url: string,
  body: unknown,
  ifMatch?: string | null,
  ifNoneMatch?: string | null
): Promise<VersionedResponse<T>> {
  const res = await http.put<T>(url, body, {
    headers: buildVersionHeaders(ifMatch, ifNoneMatch),
  });
  return {
    data: res.data,
    etag: extractVersionToken(res.headers),
  };
}

export async function deleteVersioned(
  url: string,
  ifMatch?: string | null
): Promise<void> {
  await http.delete(url, {
    headers: buildVersionHeaders(ifMatch),
  });
}
