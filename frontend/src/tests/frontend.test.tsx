import React from "react";
import { describe, expect, it, vi } from "vitest";
import { render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter } from "react-router-dom";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { MotionConfig } from "motion/react";
import { ThemeProvider } from "../app/providers/ThemeProvider";
import { ToastProvider } from "../components/ui/Feedback";
import { AuthProvider } from "../features/auth/AuthProvider";
import { LoginPage, RegisterPage } from "../features/auth/AuthPages";
import DemoPage from "../features/demo/DemoPage";
import LandingPage from "../features/landing/LandingPage";
import { buildDemoTimetable } from "../features/demo/demoAdapter";
import { TimetableGrid } from "../features/timetables/TimetableGrid";
import { ApiClientError } from "../lib/api/client";

vi.mock("../features/auth/authApi", () => ({
  authApi: {
    me: vi.fn().mockRejectedValue(new Error("unauthenticated")),
    login: vi.fn(),
    register: vi.fn(),
    logout: vi.fn(),
  },
}));

function renderWithProviders(ui: React.ReactElement, initialEntries = ["/"]) {
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } });
  return render(
    <MemoryRouter initialEntries={initialEntries}>
      <ThemeProvider>
        <MotionConfig reducedMotion="user">
          <QueryClientProvider client={qc}>
            <ToastProvider>
              <AuthProvider>{ui}</AuthProvider>
            </ToastProvider>
          </QueryClientProvider>
        </MotionConfig>
      </ThemeProvider>
    </MemoryRouter>
  );
}

describe("Demo timetable adapter", () => {
  it("preserves exact variable 6-day Fixture A counts, locks, and doubles", () => {
    const vG1 = buildDemoTimetable(0, 1);
    expect(vG1.teachingPeriodCount).toBe(50);
    expect(vG1.cells["d5:p6"]?.kind).toBe("nonexistent");
    expect(vG1.cells["d1:p1"]?.kind).toBe("lesson");
    if (vG1.cells["d1:p1"]?.kind === "lesson") {
      expect(vG1.cells["d1:p1"].locked).toBe(true);
    }

    const ixG1 = buildDemoTimetable(1, 1);
    expect(ixG1.cells["d1:p4"]?.kind).toBe("lesson");
    if (ixG1.cells["d1:p4"]?.kind === "lesson") {
      expect(ixG1.cells["d1:p4"].isDouble).toBe(true);
      expect(ixG1.cells["d1:p4"].locked).toBe(true);
    }

    const prin = buildDemoTimetable(3, 1);
    expect(prin.teachingPeriodCount).toBe(2);
  });
});

describe("Reusable TimetableGrid", () => {
  it("renders lessons, recess separator, nonexistent Friday slots, and highlights subjects", () => {
    const model = buildDemoTimetable(0, 1);
    render(<TimetableGrid model={model} highlightCode="ENG" />);
    expect(screen.getAllByText("Short Recess").length).toBeGreaterThanOrEqual(1);
    expect(screen.getAllByLabelText("No period scheduled").length).toBe(4);
    expect(screen.getAllByLabelText("Locked lesson").length).toBeGreaterThanOrEqual(1);
  });
});

describe("LandingPage", () => {
  it("renders hero headline, CTAs, interactive preview, and sample school stats", async () => {
    renderWithProviders(<LandingPage />);
    expect(
      await screen.findByRole("heading", { name: /Your school's entire timetable\. Ready in minutes\./i })
    ).toBeInTheDocument();
    expect(screen.getAllByRole("link", { name: /Create your timetable/i }).length).toBeGreaterThanOrEqual(1);
    expect(screen.getAllByRole("link", { name: /Try interactive demo/i }).length).toBeGreaterThanOrEqual(1);
    expect(screen.getByText(/1,096/)).toBeInTheDocument();
    await waitFor(() => {});
  });
});

describe("DemoPage", () => {
  it("switches to Quality review and Teacher T1 cleanly", async () => {
    const user = userEvent.setup();
    renderWithProviders(<DemoPage />, ["/demo"]);
    expect(screen.getAllByText(/Interactive sample school/i).length).toBeGreaterThanOrEqual(1);

    const qualityButtons = screen.getAllByRole("button", { name: /Quality review/i });
    await user.click(qualityButtons[0]);
    expect(screen.getByText(/15,326 → 9,794/)).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: /Inspect shared teacher T1/i }));
    expect(screen.getByText(/24 teaching periods/i)).toBeInTheDocument();
  });
});

describe("Authentication forms & validation", () => {
  it("validates login fields and toggles password visibility", async () => {
    const user = userEvent.setup();
    renderWithProviders(<LoginPage />, ["/login"]);
    await user.click(screen.getByRole("button", { name: /Sign in/i }));
    await waitFor(() => {
      expect(screen.getByText(/Enter a valid email address/i)).toBeInTheDocument();
    });
    const pw = screen.getByLabelText(/^Password/i);
    expect(pw).toHaveAttribute("type", "password");
    await user.click(screen.getByRole("button", { name: /Show password/i }));
    expect(pw).toHaveAttribute("type", "text");
  });

  it("validates 12-character minimum password on registration", async () => {
    const user = userEvent.setup();
    renderWithProviders(<RegisterPage />, ["/register"]);
    await user.type(screen.getByLabelText(/School name/i), "Test School");
    await user.type(screen.getByLabelText(/Principal full name/i), "Principal One");
    await user.type(screen.getByLabelText(/Work email/i), "principal@test.edu");
    await user.type(screen.getByLabelText(/^Password/i), "short");
    await user.click(screen.getByRole("button", { name: /Create your timetable/i }));
    await waitFor(() => {
      expect(screen.getByText(/at least 12 characters/i)).toBeInTheDocument();
    });
  });
});

describe("ApiClientError", () => {
  it("flags 412 responses as stale version conflicts", () => {
    const err = new ApiClientError({
      message: "Updated elsewhere",
      status: 412,
      errorCode: "PRECONDITION_FAILED",
      correlationId: "corr-123",
    });
    expect(err.isStaleVersion).toBe(true);
    expect(err.correlationId).toBe("corr-123");
  });
});
