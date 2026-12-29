import { test, expect } from "@playwright/test";
import * as fs from "node:fs";
import * as path from "node:path";

const BASE = process.env.F13_BASE_URL ?? "http://127.0.0.1:5174";
const SHOT_DIR = path.resolve(process.cwd(), "..", "exports", "phase-f13-screenshots");
fs.mkdirSync(SHOT_DIR, { recursive: true });

test("Phase F13.1 Rooms & Facilities UI E2E on V15", async ({ page }) => {
  test.setTimeout(90_000);
  const pageErrors: string[] = [];
  page.on("pageerror", (e) => pageErrors.push(e.message));

  await page.setViewportSize({ width: 1440, height: 900 });
  const email = `f13.e2e.${Date.now()}@example.edu`;
  await page.goto(`${BASE}/register`);
  await page.getByLabel(/school name/i).fill("F13 Rooms Review School");
  await page.getByLabel(/principal name|your name|full name/i).fill("Dr. Meera Kulkarni");
  await page.getByLabel(/email/i).fill(email);
  await page.getByLabel(/password/i).first().fill("StrongF13Pass!2026");
  await page.getByRole("button", { name: /create|register|get started/i }).click();
  await page.waitForURL(/\/app\/dashboard/, { timeout: 20_000 });

  // Create active academic year
  await page.evaluate(async () => {
    const csrf = (await (await fetch("/api/v1/auth/csrf", { credentials: "include" })).json()).token as string;
    const yrRes = await fetch("/api/v1/academic-years", {
      method: "POST",
      credentials: "include",
      headers: { "Content-Type": "application/json", "X-XSRF-TOKEN": csrf },
      body: JSON.stringify({ label: "2026-27", startDate: "2026-06-01", endDate: "2027-04-30" }),
    });
    const yr = await yrRes.json();
    const etag = yrRes.headers.get("ETag") ?? "";
    await fetch(`/api/v1/academic-years/${yr.id}`, {
      method: "PATCH",
      credentials: "include",
      headers: { "Content-Type": "application/json", "X-XSRF-TOKEN": csrf, "If-Match": etag },
      body: JSON.stringify({ status: "ACTIVE" }),
    });
  });

  // Navigate to /app/rooms via sidebar
  await page.getByRole("link", { name: "Rooms & facilities" }).click();
  await page.waitForURL(/\/app\/rooms/);
  await expect(page.getByRole("heading", { name: /Rooms & facilities/i })).toBeVisible();

  // Enable room scheduling
  await page.getByRole("button", { name: /Enable room scheduling/i }).click();
  await expect(page.getByRole("button", { name: /Room scheduling: ON/i })).toBeVisible({ timeout: 10_000 });

  // Add regular classroom R101
  await page.getByRole("button", { name: "Add room" }).click();
  await page.getByPlaceholder("e.g. R101, CLAB1").fill("R101");
  await page.getByPlaceholder("e.g. Computer Lab 1").fill("Room 101");
  await page.getByRole("button", { name: "Create room" }).click();
  await expect(page.getByText("R101").first()).toBeVisible({ timeout: 10_000 });

  // Add computer lab CLAB1
  await page.getByRole("button", { name: "Add room" }).click();
  await page.getByPlaceholder("e.g. R101, CLAB1").fill("CLAB1");
  await page.getByPlaceholder("e.g. Computer Lab 1").fill("Computer Lab 1");
  await page.getByRole("dialog").locator("select").selectOption("COMPUTER_LAB");
  await page.getByRole("button", { name: "Create room" }).click();
  await expect(page.getByText("CLAB1").first()).toBeVisible({ timeout: 10_000 });

  // Edit room R101
  await page.getByRole("row", { name: /R101/ }).getByRole("button", { name: "Edit" }).click();
  await expect(page.getByRole("dialog")).toBeVisible();
  await page.getByRole("dialog").getByRole("button", { name: "Save changes" }).click();
  await expect(page.getByText("Room updated")).toBeVisible({ timeout: 10_000 });

  // Open Availability editor for R101 and save
  await page.getByRole("row", { name: /R101/ }).getByRole("button", { name: "Availability" }).click();
  await expect(page.getByRole("dialog")).toBeVisible();
  await page.getByRole("button", { name: "Reset all available" }).click();
  await page.getByRole("button", { name: "Save availability" }).click();
  await expect(page.getByText("Room availability saved")).toBeVisible({ timeout: 10_000 });

  // Capture screenshot
  await page.screenshot({ path: path.join(SHOT_DIR, "01-rooms-directory.png"), fullPage: true });

  // Verify Readiness tab shows 0 issues
  await page.getByRole("button", { name: /Readiness \(0\)/i }).click();
  await expect(page.getByText(/No room configuration conflicts detected/i)).toBeVisible();

  expect(pageErrors).toEqual([]);
  console.log("F13_PLAYWRIGHT_E2E_PASSED=true");
});
