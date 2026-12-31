import { describe, expect, it, vi, beforeEach } from "vitest";
import { render, screen, waitFor } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { ThemeProvider } from "../app/providers/ThemeProvider";
import { ToastProvider } from "../components/ui/Feedback";
import { AuthProvider } from "../features/auth/AuthProvider";
import { ProtectedRoute } from "../features/auth/ProtectedRoute";
import { LoginPage, RegisterPage } from "../features/auth/AuthPages";
import { ApiClientError } from "../lib/api/client";
import { authApi } from "../features/auth/authApi";

vi.mock("../features/auth/authApi", () => ({
  authApi: {
    me: vi.fn(),
    login: vi.fn(),
    register: vi.fn(),
    logout: vi.fn(),
  },
}));

const SAMPLE_USER = {
  userId: "u-1",
  email: "principal@test.edu",
  fullName: "Dr. Test Principal",
  membership: {
    membershipId: "m-1",
    schoolId: "s-1",
    schoolName: "Test High School",
    role: "PRINCIPAL" as const,
    status: "ACTIVE" as const,
    timezone: "Asia/Kolkata",
  },
};

function renderAuthRoutes(initialPath: string) {
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <ThemeProvider>
      <QueryClientProvider client={qc}>
        <ToastProvider>
          <MemoryRouter initialEntries={[initialPath]}>
            <AuthProvider>
              <Routes>
                <Route path="/login" element={<LoginPage />} />
                <Route path="/register" element={<RegisterPage />} />
                <Route
                  path="/app/dashboard"
                  element={
                    <ProtectedRoute>
                      <div>Dashboard: {SAMPLE_USER.membership.schoolName}</div>
                    </ProtectedRoute>
                  }
                />
              </Routes>
            </AuthProvider>
          </MemoryRouter>
        </ToastProvider>
      </QueryClientProvider>
    </ThemeProvider>
  );
}

describe("Phase F15.1 Authentication & Route Guards", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    localStorage.clear();
  });

  it("redirects authenticated user away from /login to /app/dashboard", async () => {
    vi.mocked(authApi.me).mockResolvedValueOnce(SAMPLE_USER);
    renderAuthRoutes("/login");
    expect(await screen.findByText(/Dashboard: Test High School/i)).toBeInTheDocument();
  });

  it("redirects authenticated user away from /register to /app/dashboard", async () => {
    vi.mocked(authApi.me).mockResolvedValueOnce(SAMPLE_USER);
    renderAuthRoutes("/register");
    expect(await screen.findByText(/Dashboard: Test High School/i)).toBeInTheDocument();
  });

  it("redirects unauthenticated user from /app/dashboard to /login", async () => {
    vi.mocked(authApi.me).mockRejectedValueOnce(
      new ApiClientError({ message: "Unauthorized", status: 401, errorCode: "AUTHENTICATION_REQUIRED" })
    );
    renderAuthRoutes("/app/dashboard");
    expect(await screen.findByRole("heading", { name: /Welcome back/i })).toBeInTheDocument();
    expect(screen.queryByText(/Dashboard: Test High School/i)).not.toBeInTheDocument();
  });

  it("shows retryable connection error on transient network failure without falsely showing login", async () => {
    vi.mocked(authApi.me).mockRejectedValueOnce(
      new ApiClientError({
        message: "Server waking up.",
        status: 0,
        errorCode: "NETWORK_ERROR",
        isNetworkError: true,
      })
    );
    renderAuthRoutes("/app/dashboard");
    expect(await screen.findByRole("heading", { name: /We couldn't connect to the scheduling service/i })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /Try again/i })).toBeInTheDocument();
    expect(screen.queryByRole("heading", { name: /Welcome back/i })).not.toBeInTheDocument();
    await waitFor(() => {});
  });
});
