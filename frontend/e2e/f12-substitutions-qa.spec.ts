import { test, expect } from "@playwright/test";
import * as fs from "node:fs";
import * as path from "node:path";

const BASE = process.env.F12_BASE_URL ?? "http://127.0.0.1:5174";
const SHOT_DIR = path.resolve(process.cwd(), "..", "exports", "phase-f12-screenshots");

fs.mkdirSync(SHOT_DIR, { recursive: true });

test("Phase F12 complete browser E2E: Fixture A import, publish, substitutions, auto-suggest, candidates, lock, confirm, exports & dashboard card", async ({ page }) => {
  test.setTimeout(180_000);
  const pageErrors: string[] = [];
  page.on("pageerror", (e) => pageErrors.push(e.message));

  await page.setViewportSize({ width: 1440, height: 900 });
  const uniqueEmail = `f12.e2e.${Date.now()}@example.edu`;
  await page.goto(`${BASE}/register`);
  await page.getByLabel(/school name/i).fill("F12 Substitution Review School");
  await page.getByLabel(/principal name|your name|full name/i).fill("Dr. Meera Kulkarni");
  await page.getByLabel(/email/i).fill(uniqueEmail);
  await page.getByLabel(/password/i).first().fill("StrongF12Pass!2026");
  await page.getByRole("button", { name: /create|register|get started/i }).click();
  await page.waitForURL(/\/app\/dashboard/, { timeout: 20_000 });

  // Create & activate academic year 2026-27
  const createdYearId = await page.evaluate(async () => {
    const csrfRes = await fetch("/api/v1/auth/csrf", { credentials: "include" });
    const csrf = (await csrfRes.json()).token as string;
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
    return yr.id as string;
  });
  expect(createdYearId).toBeTruthy();

  // Download sample Fixture A workbook and import it
  await page.getByRole("link", { name: "Import data" }).click();
  await page.waitForURL(/\/app\/import/);
  const [sampleDl] = await Promise.all([
    page.waitForEvent("download"),
    page.getByRole("button", { name: /Sample school/i }).click(),
  ]);
  const samplePath = path.join(SHOT_DIR, "fixture-a-sample.xlsx");
  await sampleDl.saveAs(samplePath);
  await page.locator("main select").first().selectOption("FULL_SCHOOL");
  await page.locator('input[type="file"]').setInputFiles(samplePath);
  await page.getByRole("button", { name: /Validate & preview/i }).click();
  await expect(page.getByText("VALIDATED").first()).toBeVisible({ timeout: 25_000 });
  await page.getByRole("button", { name: /Confirm & import/i }).click();
  await expect(page.getByText(/Import complete/i)).toBeVisible({ timeout: 25_000 });

  // Generate & publish a real baseline timetable
  await page.getByRole("link", { name: "Generate" }).first().click();
  await page.waitForURL(/\/app\/generate/);
  await expect(page.getByText("Ready to generate").first()).toBeVisible({ timeout: 15_000 });
  await page.getByLabel("Number of timetable options").selectOption("1");
  await page.getByLabel("Generation mode").selectOption("FEASIBILITY_ONLY");
  await page.getByRole("button", { name: "Generate timetables", exact: true }).click();
  await expect(page.getByText("Succeeded").first()).toBeVisible({ timeout: 60_000 });
  await page.getByRole("button", { name: /View \(\d+\)/i }).first().click();
  await page.waitForURL(/\/app\/generate\/jobs\//, { timeout: 20_000 });
  const draftBtn = page.getByRole("button", { name: /Create editable draft/i }).first();
  await expect(draftBtn).toBeVisible({ timeout: 20_000 });
  await draftBtn.click();
  await page.getByRole("dialog").getByRole("button", { name: "Create draft", exact: true }).click();
  await page.waitForURL(/\/app\/timetables\//, { timeout: 20_000 });
  await page.getByRole("button", { name: /^Publish/i }).first().click();
  const confirmPub = page.getByRole("button", { name: /Publish timetable|Confirm publish/i }).last();
  if (await confirmPub.isVisible({ timeout: 2_000 }).catch(() => false)) await confirmPub.click();
  await expect(page.getByText(/PUBLISHED/i).first()).toBeVisible({ timeout: 15_000 });

  // Navigate to /app/substitutions via sidebar link
  await page.getByRole("link", { name: "Substitutions" }).first().click();
  await page.waitForURL(/\/app\/substitutions/);
  await expect(page.getByRole("heading", { name: "Teacher substitutions" })).toBeVisible();

  // Select a Monday inside the active academic year (2027-01-04 is a Monday)
  const subDate = "2027-01-04";
  await page.getByLabel("Substitution date").fill(subDate);
  await expect(page.getByText(/Absent on 2027-01-04/i)).toBeVisible({ timeout: 15_000 });

  // Record a full-day absence with a private note (select the second teacher to avoid principal if restricted)
  const teacherSelect = page.getByLabel("Absent teacher");
  await expect(teacherSelect.locator("option").nth(1)).toBeAttached({ timeout: 15_000 });
  const chosenTeacherVal = await teacherSelect.locator("option").nth(1).getAttribute("value");
  await teacherSelect.selectOption([chosenTeacherVal!]);
  await page.getByPlaceholder("Optional internal note").fill("PRIVATE_MEDICAL_NOTE_F12_CHECK");
  await page.getByRole("button", { name: "Record absence", exact: true }).click();
  await expect(page.getByText(/Absence recorded/i)).toBeVisible({ timeout: 15_000 });
  await expect(page.getByText(/Absent on 2027-01-04 \(1\)/i)).toBeVisible({ timeout: 15_000 });

  // Auto-suggest substitutions using CP-SAT
  await page.getByRole("button", { name: /Auto-suggest/i }).click();
  await expect(page.getByText(/Substitutions generated/i)).toBeVisible({ timeout: 25_000 });
  await expect(page.getByText(/Optimized in \d+ ms/i)).toBeVisible({ timeout: 15_000 });
  await page.screenshot({ path: path.join(SHOT_DIR, "01-substitutions-plan.png"), fullPage: true });

  // Candidate comparison modal
  await page.getByRole("button", { name: "Change", exact: true }).first().click();
  await expect(page.getByRole("dialog")).toBeVisible();
  await expect(page.getByText(/Score \d+/i).first()).toBeVisible({ timeout: 15_000 });
  await page.screenshot({ path: path.join(SHOT_DIR, "02-candidate-dialog.png"), fullPage: true });
  await page.keyboard.press("Escape");
  await expect(page.getByRole("dialog")).toHaveCount(0);

  // Lock & unlock first substitution
  const lockBtn = page.getByRole("button", { name: "Lock substitution" }).first();
  await lockBtn.click();
  await expect(page.getByRole("button", { name: "Unlock substitution" }).first()).toBeVisible({ timeout: 15_000 });
  await page.getByRole("button", { name: "Unlock substitution" }).first().click();
  await expect(page.getByRole("button", { name: "Lock substitution" }).first()).toBeVisible({ timeout: 15_000 });

  // Confirm plan
  await page.getByRole("button", { name: /Confirm plan/i }).click();
  await expect(page.getByText("CONFIRMED", { exact: true }).first()).toBeVisible({ timeout: 15_000 });

  // Download Excel and PDF exports
  const [xlsxDl] = await Promise.all([
    page.waitForEvent("download"),
    page.getByRole("button", { name: "Excel", exact: true }).click(),
  ]);
  const xlsxPath = path.join(SHOT_DIR, "substitutions-2027-01-04.xlsx");
  await xlsxDl.saveAs(xlsxPath);
  const xlsxSize = fs.statSync(xlsxPath).size;
  console.log(`F12_XLSX_BYTES=${xlsxSize}`);
  expect(xlsxSize).toBeGreaterThan(3_000);

  const [pdfDl] = await Promise.all([
    page.waitForEvent("download"),
    page.getByRole("button", { name: "PDF", exact: true }).click(),
  ]);
  const pdfPath = path.join(SHOT_DIR, "substitutions-2027-01-04.pdf");
  await pdfDl.saveAs(pdfPath);
  const pdfSize = fs.statSync(pdfPath).size;
  console.log(`F12_PDF_BYTES=${pdfSize}`);
  expect(pdfSize).toBeGreaterThan(2_000);

  // Check History & Monthly workload tabs
  await page.getByRole("button", { name: "History", exact: true }).click();
  await expect(page.getByRole("button", { name: new RegExp(`${subDate}.*\\d+/\\d+ covered.*CONFIRMED`, "i") })).toBeVisible({ timeout: 10_000 });
  await page.getByRole("button", { name: "Monthly workload", exact: true }).click();
  await expect(page.getByText("Confirmed periods")).toBeVisible({ timeout: 10_000 });

  // Dashboard daily substitution summary card
  await page.getByRole("link", { name: "Dashboard" }).first().click();
  await page.waitForURL(/\/app\/dashboard/);
  await expect(page.getByText(/substitution|substitutions/i).first()).toBeVisible({ timeout: 15_000 });
  await page.screenshot({ path: path.join(SHOT_DIR, "03-dashboard-substitution-card.png"), fullPage: true });

  expect(pageErrors).toEqual([]);
  console.log("F12_PLAYWRIGHT_E2E_PASSED=true");
});
