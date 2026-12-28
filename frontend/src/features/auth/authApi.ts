import { clearInMemoryCsrfToken, ensureCsrfToken, http, syncCsrfTokenFromCookie } from "../../lib/api/client";
import type { CurrentUserResponse, LoginRequest, RegisterSchoolRequest } from "../../types/api";

export const authApi = {
  async me(signal?: AbortSignal): Promise<CurrentUserResponse> {
    const res = await http.get<CurrentUserResponse>("/api/v1/auth/me", { signal });
    return res.data;
  },

  async login(payload: LoginRequest): Promise<CurrentUserResponse> {
    await ensureCsrfToken(false);
    const res = await http.post<CurrentUserResponse>("/api/v1/auth/login", payload);
    syncCsrfTokenFromCookie();
    return res.data;
  },

  async register(payload: RegisterSchoolRequest): Promise<CurrentUserResponse> {
    await ensureCsrfToken(false);
    const res = await http.post<CurrentUserResponse>("/api/v1/auth/register", payload);
    syncCsrfTokenFromCookie();
    return res.data;
  },

  async logout(): Promise<void> {
    try {
      await ensureCsrfToken(false);
      await http.post("/api/v1/auth/logout");
    } finally {
      clearInMemoryCsrfToken();
    }
  },
};
