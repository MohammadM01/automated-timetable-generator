import { clearInMemoryCsrfToken, ensureCsrfToken, http, syncCsrfTokenFromCookie } from "../../lib/api/client";
import { API_TIMEOUTS } from "../../lib/api/timeouts";
import type { CurrentUserResponse, LoginRequest, RegisterSchoolRequest } from "../../types/api";

export const authApi = {
  async me(signal?: AbortSignal): Promise<CurrentUserResponse> {
    const res = await http.get<CurrentUserResponse>("/api/v1/auth/me", {
      signal,
      timeout: API_TIMEOUTS.SESSION,
    });
    return res.data;
  },

  async login(payload: LoginRequest): Promise<CurrentUserResponse> {
    await ensureCsrfToken(false);
    const res = await http.post<CurrentUserResponse>("/api/v1/auth/login", payload, {
      timeout: API_TIMEOUTS.AUTH,
    });
    syncCsrfTokenFromCookie();
    return res.data;
  },

  async register(payload: RegisterSchoolRequest): Promise<CurrentUserResponse> {
    await ensureCsrfToken(false);
    const res = await http.post<CurrentUserResponse>("/api/v1/auth/register", payload, {
      timeout: API_TIMEOUTS.AUTH,
    });
    syncCsrfTokenFromCookie();
    return res.data;
  },

  async logout(): Promise<void> {
    try {
      await ensureCsrfToken(false);
      await http.post("/api/v1/auth/logout", undefined, {
        timeout: API_TIMEOUTS.AUTH,
      });
    } finally {
      clearInMemoryCsrfToken();
    }
  },
};
