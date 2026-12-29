import { test, expect } from "@playwright/test";
import * as fs from "node:fs";
import * as path from "node:path";

const BASE = process.env.F111_BASE_URL ?? "http://127.0.0.1:5174";
const TPL_DIR = path.resolve(process.cwd(), "..", "exports", "phase-f11-templates");
const SHOT_DIR = path.resolve(process.cwd(), "..", "exports", "phase-f111-screenshots");

fs.mkdirSync(SHOT_DIR, { recursive: true });

test("Phase F11.1 complete browser E2E: templates, mapping, errors, stale 412, Fixture A import, generate, publish & Excel export", async ({ page }) => {
  test.setTimeout(180_000);
  const pageErrors: string[] = [];
  page.on("pageerror", (e) => pageErrors.push(e.message));

  // Register fresh isolated school on V13 backend
  await page.setViewportSize({ width: 1440, height: 900 });
  const uniqueEmail = `f111.e2e.${Date.now()}@example.edu`;
  await page.goto(`${BASE}/register`);
  await page.getByLabel(/school name/i).fill("F11.1 Review High School");
  await page.getByLabel(/principal name|your name|full name/i).fill("Dr. Meera Kulkarni");
  await page.getByLabel(/email/i).fill(uniqueEmail);
  await page.getByLabel(/password/i).first().fill("StrongF111Pass!2026");
  await page.getByRole("button", { name: /create|register|get started/i }).click();
  await page.waitForURL(/\/app\/dashboard/, { timeout: 20_000 });

  // Create active academic year via session-authenticated browser fetch (matches real setup)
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

  // Navigate to /app/import via sidebar link
  await page.getByRole("link", { name: "Import data" }).click();
  await page.waitForURL(/\/app\/import/);
  await expect(page.getByText("Download template")).toBeVisible();

  // 1. Blank template download
  const [blankDl] = await Promise.all([
    page.waitForEvent("download"),
    page.getByRole("button", { name: /Blank template/i }).click(),
  ]);
  const blankPath = path.join(SHOT_DIR, "dl-blank.xlsx");
  await blankDl.saveAs(blankPath);
  expect(fs.statSync(blankPath).size).toBeGreaterThan(10_000);

  // 2. Sample workbook download
  const [sampleDl] = await Promise.all([
    page.waitForEvent("download"),
    page.getByRole("button", { name: /Sample school/i }).click(),
  ]);
  const samplePath = path.join(SHOT_DIR, "dl-sample.xlsx");
  await sampleDl.saveAs(samplePath);
  expect(fs.statSync(samplePath).size).toBeGreaterThan(20_000);

  // 3. Invalid workbook upload -> VALIDATION_FAILED -> error workbook download
  await page.locator("main select").first().selectOption("SUBJECTS");
  await page.locator('input[type="file"]').setInputFiles(path.join(TPL_DIR, "invalid-subjects.xlsx"));
  await page.getByRole("button", { name: /Validate & preview/i }).click();
  await expect(page.getByText("VALIDATION_FAILED").first()).toBeVisible({ timeout: 15_000 });
  const [errDl] = await Promise.all([
    page.waitForEvent("download"),
    page.getByRole("button", { name: /Download error workbook/i }).click(),
  ]);
  const errPath = path.join(SHOT_DIR, "dl-errors.xlsx");
  await errDl.saveAs(errPath);
  expect(fs.statSync(errPath).size).toBeGreaterThan(2_000);

  // 4. Ambiguous headers -> NEEDS_MAPPING -> sample values -> duplicate prevention -> remap -> VALIDATED
  await page.locator("main select").first().selectOption("TEACHERS");
  await page.locator('input[type="file"]').setInputFiles(path.join(TPL_DIR, "ambiguous-staff.xlsx"));
  await page.getByRole("button", { name: /Validate & preview/i }).click();
  await expect(page.getByText("NEEDS_MAPPING").first()).toBeVisible({ timeout: 15_000 });
  await expect(page.getByText("Confirmation required")).toBeVisible();
  await page.screenshot({ path: path.join(SHOT_DIR, "01-column-mapping-ambiguous.png"), fullPage: true });

  // Verify duplicate mapping disables Apply button
  const tcSelect = page.getByLabel(/Map Teacher Code on Staff/i);
  const nameSelect = page.getByLabel(/Map Teacher Name on Staff/i);
  await tcSelect.selectOption("Staff Code");
  await nameSelect.selectOption("Staff Code");
  await expect(page.getByText("Duplicate column mappings:")).toBeVisible();
  await expect(page.getByRole("button", { name: /Apply mapping & revalidate/i })).toBeDisabled();

  // Fix duplicate, verify sample value STF-01 shown, apply mapping -> VALIDATED
  await nameSelect.selectOption("Full Name");
  await expect(page.getByText("STF-01")).toBeVisible();
  await expect(page.getByRole("button", { name: /Apply mapping & revalidate/i })).toBeEnabled();
  await page.getByRole("button", { name: /Apply mapping & revalidate/i }).click();
  await expect(page.getByText("VALIDATED").first()).toBeVisible({ timeout: 15_000 });

  // 5. Stale preview rejection: mutate school behind the scenes then click Confirm & import -> 412 error panel
  await page.evaluate(async () => {
    const csrf = (await (await fetch("/api/v1/auth/csrf", { credentials: "include" })).json()).token as string;
    await fetch("/api/v1/subjects", {
      method: "POST",
      credentials: "include",
      headers: { "Content-Type": "application/json", "X-XSRF-TOKEN": csrf },
      body: JSON.stringify({ code: "EXTRA", name: "Stale Trigger", category: "ELECTIVE", colorHex: "#64748B" }),
    });
  });
  await page.getByRole("button", { name: /Confirm & import/i }).click();
  await expect(page.getByText(/changed after preview/i)).toBeVisible({ timeout: 10_000 });

  // 6. Use a brand-new school so Canonical Fixture A counts are EXACT (44T/22C/13S/264A/1,096P/7 doubles/8 locked)
  await page.getByRole("button", { name: /Sign out/i }).click();
  await page.waitForURL(/\/|\/login/);
  const cleanEmail = `f111.fixa.${Date.now()}@example.edu`;
  await page.goto(`${BASE}/register`);
  await page.getByLabel(/school name/i).fill("Canonical Fixture A Review School");
  await page.getByLabel(/principal name|your name|full name/i).fill("Dr. Meera Kulkarni");
  await page.getByLabel(/email/i).fill(cleanEmail);
  await page.getByLabel(/password/i).first().fill("StrongF111Pass!2026");
  await page.getByRole("button", { name: /create|register|get started/i }).click();
  await page.waitForURL(/\/app\/dashboard/, { timeout: 20_000 });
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

  await page.getByRole("link", { name: "Import data" }).click();
  await page.waitForURL(/\/app\/import/);
  await page.locator("main select").first().selectOption("FULL_SCHOOL");
  await page.locator('input[type="file"]').setInputFiles(samplePath);
  await page.getByRole("button", { name: /Validate & preview/i }).click();
  await expect(page.getByText("VALIDATED").first()).toBeVisible({ timeout: 20_000 });
  const t0 = Date.now();
  await page.getByRole("button", { name: /Confirm & import/i }).click();
  await expect(page.getByText(/Import complete/i)).toBeVisible({ timeout: 25_000 });
  const uiCommitMs = Date.now() - t0;
  console.log(`F111_UI_COMMIT_MS=${uiCommitMs}`);
  // Confirm button disappears after commit (duplicate submission protection)
  await expect(page.getByRole("button", { name: /Confirm & import/i })).toHaveCount(0);
  await page.screenshot({ path: path.join(SHOT_DIR, "02-import-complete.png"), fullPage: true });

  // 7. Verify Dashboard refreshed & counts accurate
  await page.getByRole("link", { name: "Dashboard" }).first().click();
  await page.waitForURL(/\/app\/dashboard/);
  await expect(page.getByText("44").first()).toBeVisible({ timeout: 15_000 });
  await expect(page.getByText("22").first()).toBeVisible();
  await page.screenshot({ path: path.join(SHOT_DIR, "03-dashboard-after-import.png"), fullPage: true });

  // 8. Generate real timetable via UI (1 option, Quick generation for deterministic fast solve)
  await page.getByRole("link", { name: "Generate" }).first().click();
  await page.waitForURL(/\/app\/generate/);
  await expect(page.getByText("Ready to generate").first()).toBeVisible({ timeout: 15_000 });
  await page.getByLabel("Number of timetable options").selectOption("1");
  await page.getByLabel("Generation mode").selectOption("FEASIBILITY_ONLY");
  await page.getByRole("button", { name: "Generate timetables", exact: true }).click();
  await expect(page.getByText("Succeeded").first()).toBeVisible({ timeout: 60_000 });
  await page.getByRole("button", { name: /View \(\d+\)/i }).first().click();
  await page.waitForURL(/\/app\/generate\/jobs\//, { timeout: 20_000 });
  await expect(page.getByText(/Option 1|Recommended/i).first()).toBeVisible({ timeout: 20_000 });
  await page.screenshot({ path: path.join(SHOT_DIR, "04-generation-result.png"), fullPage: true });

  // Create draft & publish so Reports exports the flagship workbook
  const draftBtn = page.getByRole("button", { name: /Create editable draft/i }).first();
  await expect(draftBtn).toBeVisible({ timeout: 20_000 });
  await draftBtn.click();
  await page.getByRole("dialog").getByRole("button", { name: "Create draft", exact: true }).click();
  await page.waitForURL(/\/app\/timetables\//, { timeout: 20_000 });
  const pubBtn = page.getByRole("button", { name: /^Publish/i }).first();
  await pubBtn.click();
  const confirmPub = page.getByRole("button", { name: /Publish timetable|Confirm publish/i }).last();
  if (await confirmPub.isVisible({ timeout: 2_000 }).catch(() => false)) await confirmPub.click();
  await expect(page.getByText(/PUBLISHED/i).first()).toBeVisible({ timeout: 15_000 });

  // Export Excel workbook via Reports UI
  await page.getByRole("link", { name: "Reports & exports" }).first().click();
  await page.waitForURL(/\/app\/reports/);
  await page.waitForTimeout(1000);
  await page.screenshot({ path: path.join(SHOT_DIR, "05-reports-page.png"), fullPage: true });
  const exportBtn = page.getByRole("button", { name: /Download Excel|Export Excel|Download workbook|Generate Excel/i }).first();
  await expect(exportBtn).toBeVisible({ timeout: 15_000 });
  const [xlsxDl] = await Promise.all([
    page.waitForEvent("download"),
    exportBtn.click(),
  ]);
  const expPath = path.join(SHOT_DIR, "exported-fixture-a.xlsx");
  await xlsxDl.saveAs(expPath);
  const sz = fs.statSync(expPath).size;
  console.log(`F111_EXPORTED_XLSX_BYTES=${sz}`);
  expect(sz).toBeGreaterThan(50_000);

  expect(pageErrors).toEqual([]);
  console.log("F111_PLAYWRIGHT_E2E_PASSED=true");
});
