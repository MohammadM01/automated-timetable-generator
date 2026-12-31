import { describe, expect, it, vi, beforeEach } from "vitest";
import { render, screen } from "@testing-library/react";
import { AxiosError, type AxiosAdapter, type InternalAxiosRequestConfig } from "axios";
import { http } from "../lib/api/client";
import { API_TIMEOUTS } from "../lib/api/timeouts";
import { SessionLoadingScreen } from "../components/shared/SessionLoadingScreen";

describe("Phase F15.1 Timeouts, Retries & Cold-Start UX", () => {
  const originalAdapter = http.defaults.adapter;

  beforeEach(() => {
    http.defaults.adapter = originalAdapter;
  });

  it("centralizes sensible operation-specific timeouts", () => {
    expect(API_TIMEOUTS.SESSION).toBeGreaterThanOrEqual(45_000);
    expect(API_TIMEOUTS.AUTH).toBeGreaterThanOrEqual(45_000);
    expect(API_TIMEOUTS.READ).toBeGreaterThanOrEqual(30_000);
    expect(API_TIMEOUTS.IMPORT).toBeGreaterThanOrEqual(60_000);
    expect(API_TIMEOUTS.EXPORT).toBeGreaterThanOrEqual(90_000);
    expect(API_TIMEOUTS.GENERATION_EXECUTE).toBeLessThanOrEqual(300_000);
  });

  it("retries safe GET on temporary 503 and succeeds", async () => {
    let calls = 0;
    const adapter: AxiosAdapter = async (config: InternalAxiosRequestConfig) => {
      calls++;
      if (calls === 1) {
        throw new AxiosError("Service Unavailable", "ERR_BAD_RESPONSE", config, {}, {
          data: {},
          status: 503,
          statusText: "Service Unavailable",
          headers: { "retry-after": "0" },
          config,
        });
      }
      return { data: { ok: true }, status: 200, statusText: "OK", headers: {}, config };
    };
    http.defaults.adapter = adapter;

    const res = await http.get("/api/v1/test-retry");
    expect(res.data).toEqual({ ok: true });
    expect(calls).toBe(2);
  });

  it("stops after bounded retries on persistent 503", async () => {
    let calls = 0;
    const adapter: AxiosAdapter = async (config: InternalAxiosRequestConfig) => {
      calls++;
      throw new AxiosError("Service Unavailable", "ERR_BAD_RESPONSE", config, {}, {
        data: {},
        status: 503,
        statusText: "Service Unavailable",
        headers: { "retry-after": "0" },
        config,
      });
    };
    http.defaults.adapter = adapter;

    await expect(http.get("/api/v1/test-persistent")).rejects.toMatchObject({ status: 503 });
    expect(calls).toBe(3); // 1 initial + 2 retries
  });

  it("never retries non-idempotent POST on 503", async () => {
    document.cookie = "XSRF-TOKEN=test-csrf-token; path=/";
    let postCalls = 0;
    const adapter: AxiosAdapter = async (config: InternalAxiosRequestConfig) => {
      if ((config.method ?? "").toLowerCase() === "post") postCalls++;
      throw new AxiosError("Service Unavailable", "ERR_BAD_RESPONSE", config, {}, {
        data: {},
        status: 503,
        statusText: "Service Unavailable",
        headers: { "retry-after": "0" },
        config,
      });
    };
    http.defaults.adapter = adapter;

    await expect(
      http.post("/api/v1/auth/login", {})
    ).rejects.toMatchObject({ status: 503 });
    expect(postCalls).toBe(1);
  });

  it("never retries genuine HTTP 401", async () => {
    let calls = 0;
    const adapter: AxiosAdapter = async (config: InternalAxiosRequestConfig) => {
      calls++;
      throw new AxiosError("Unauthorized", "ERR_BAD_REQUEST", config, {}, {
        data: {},
        status: 401,
        statusText: "Unauthorized",
        headers: {},
        config,
      });
    };
    http.defaults.adapter = adapter;

    await expect(http.get("/api/v1/auth/me")).rejects.toMatchObject({ status: 401 });
    expect(calls).toBe(1);
  });

  it("renders progressive cold-start status message", () => {
    vi.useFakeTimers();
    render(<SessionLoadingScreen />);
    expect(screen.getByRole("status")).toHaveTextContent(/Loading your workspace/i);
    vi.useRealTimers();
  });
});
