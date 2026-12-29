import axios, { AxiosError, type InternalAxiosRequestConfig } from "axios";
import type { CsrfTokenResponse, FieldViolation, ProblemDetailPayload, VersionedResponse } from "../../types/api";
import { getCookie } from "../utilities/cn";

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
  timeout: 15_000,
  headers: {
    Accept: "application/json",
  },
});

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
        : "Unable to reach the server. Check your connection and try again.",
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
    412: "This record was updated elsewhere. Refresh to review the latest version before saving.",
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
  (error: unknown) => {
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

export async function getVersioned<T>(url: string, signal?: AbortSignal): Promise<VersionedResponse<T>> {
  const res = await http.get<T>(url, { signal });
  return {
    data: res.data,
    etag: (res.headers["etag"] as string | undefined) ?? null,
  };
}

export async function postVersioned<T>(
  url: string,
  body: unknown,
  ifNoneMatch?: string
): Promise<VersionedResponse<T>> {
  const res = await http.post<T>(url, body, {
    headers: ifNoneMatch ? { "If-None-Match": ifNoneMatch } : undefined,
  });
  return {
    data: res.data,
    etag: (res.headers["etag"] as string | undefined) ?? null,
  };
}

export async function patchVersioned<T>(
  url: string,
  body: unknown,
  ifMatch?: string | null
): Promise<VersionedResponse<T>> {
  const res = await http.patch<T>(url, body, {
    headers: ifMatch ? { "If-Match": ifMatch } : undefined,
  });
  return {
    data: res.data,
    etag: (res.headers["etag"] as string | undefined) ?? null,
  };
}

export async function putVersioned<T>(
  url: string,
  body: unknown,
  ifMatch?: string | null,
  ifNoneMatch?: string | null
): Promise<VersionedResponse<T>> {
  const headers: Record<string, string> = {};
  if (ifMatch) headers["If-Match"] = ifMatch;
  if (ifNoneMatch) headers["If-None-Match"] = ifNoneMatch;
  const res = await http.put<T>(url, body, {
    headers: Object.keys(headers).length > 0 ? headers : undefined,
  });
  return {
    data: res.data,
    etag: (res.headers["etag"] as string | undefined) ?? null,
  };
}

export async function deleteVersioned(
  url: string,
  ifMatch?: string | null
): Promise<void> {
  await http.delete(url, {
    headers: ifMatch ? { "If-Match": ifMatch } : undefined,
  });
}
