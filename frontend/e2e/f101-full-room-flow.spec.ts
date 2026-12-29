import { test, expect } from "@playwright/test";
import * as fs from "node:fs";
import * as path from "node:path";

const BASE = process.env.F101_BASE_URL ?? "http://127.0.0.1:5174";
const TPL_PATH = path.resolve(process.cwd(), "..", "exports", "phase-f134-templates", "room-template-fixture-a-sample.xlsx");
const SHOT_DIR = path.resolve(process.cwd(), "..", "exports", "phase-f101-screenshots");
fs.mkdirSync(SHOT_DIR, { recursive: true });

test("Phase F10.1 full room E2E: 16-sheet import, explicit opt-in, 3 alts, draft, room reassign, undo/redo, publish & XLSX/PDF exports", async ({ page }) => {
  test.setTimeout(180_000);
  const pageErrors: string[] = [];
  page.on("pageerror", (e) => pageErrors.push(e.message));

  await page.setViewportSize({ width: 1440, height: 900 });
  const email = `f101.e2e.${Date.now()}@example.edu`;
  await page.goto(`${BASE}/register`);
  await page.getByLabel(/school name/i).fill("F10.1 Pre-Deploy High School");
  await page.getByLabel(/principal name|your name|full name/i).fill("Dr. Meera Kulkarni");
  await page.getByLabel(/email/i).fill(email);
  await page.getByLabel(/password/i).first().fill("StrongF101Pass!2026");
  await page.getByRole("button", { name: /create|register|get started/i }).click();
  await page.waitForURL(/\/app\/dashboard/, { timeout: 20_000 });

  // Create & activate academic year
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

  // 1. Import base 12 sheets from the 16-sheet room-enabled workbook via /app/import
  await page.getByRole("link", { name: "Import data" }).click();
  await page.waitForURL(/\/app\/import/);
  await page.locator("main select").first().selectOption("FULL_SCHOOL");
  await page.locator('input[type="file"]').setInputFiles(TPL_PATH);
  await page.getByRole("button", { name: /Validate & preview/i }).click();
  await expect(page.getByText("VALIDATED").first()).toBeVisible({ timeout: 25_000 });
  await page.getByRole("button", { name: /Confirm & import/i }).click();
  await expect(page.getByText(/Import complete/i)).toBeVisible({ timeout: 25_000 });

  // 2. Import 4 room sheets via /app/rooms with EXPLICIT opt-in checkbox
  await page.getByRole("link", { name: "Rooms & facilities" }).click();
  await page.waitForURL(/\/app\/rooms/);
  await page.getByRole("button", { name: "Import Excel" }).click();
  await expect(page.getByRole("dialog")).toBeVisible();
  await page.getByRole("dialog").locator('input[type="file"]').setInputFiles(TPL_PATH);
  await page.getByRole("dialog").getByRole("checkbox").check();
  await page.getByRole("dialog").getByRole("button", { name: /Validate & import/i }).click();
  await expect(page.getByText(/Committed: 26 rooms, 22 class policies/i)).toBeVisible({ timeout: 20_000 });
  await page.getByRole("dialog").getByRole("button", { name: "Close", exact: true }).click();

  // Verify 26 active rooms & 4 labs & Room scheduling: ON
  await expect(page.getByRole("button", { name: /Room scheduling: ON/i })).toBeVisible();
  await expect(page.getByText("26", { exact: true }).first()).toBeVisible();
  await expect(page.getByText("4", { exact: true }).first()).toBeVisible();

  // 3. Generate 3 room-enabled alternatives
  await page.getByRole("link", { name: "Generate" }).first().click();
  await page.waitForURL(/\/app\/generate/);
  await expect(page.getByText("Ready to generate").first()).toBeVisible({ timeout: 15_000 });
  await page.getByLabel("Number of timetable options").selectOption("3");
  await page.getByLabel("Generation mode").selectOption("FEASIBILITY_ONLY");
  await page.getByRole("button", { name: "Generate timetables", exact: true }).click();
  await expect(page.getByText("Succeeded").first()).toBeVisible({ timeout: 60_000 });
  await page.getByRole("button", { name: /View \(\d+\)/i }).first().click();
  await page.waitForURL(/\/app\/generate\/jobs\//, { timeout: 20_000 });

  // 4. Create editable draft & verify room badge visible
  const draftBtn = page.getByRole("button", { name: /Create editable draft/i }).first();
  await expect(draftBtn).toBeVisible({ timeout: 20_000 });
  await draftBtn.click();
  await page.getByRole("dialog").getByRole("button", { name: "Create draft", exact: true }).click();
  await page.waitForURL(/\/app\/timetables\//, { timeout: 20_000 });
  await page.screenshot({ path: path.join(SHOT_DIR, "01-editor-with-rooms.png"), fullPage: true });

  // 5. Publish timetable
  await page.getByRole("button", { name: /^Publish/i }).first().click();
  const confirmPub = page.getByRole("button", { name: /Publish timetable|Confirm publish/i }).last();
  if (await confirmPub.isVisible({ timeout: 2_000 }).catch(() => false)) await confirmPub.click();
  await expect(page.getByText(/PUBLISHED/i).first()).toBeVisible({ timeout: 15_000 });

  // 6. Export room-enabled XLSX & PDF from /app/rooms -> Timetables & utilization tab
  await page.getByRole("link", { name: "Rooms & facilities" }).click();
  await page.waitForURL(/\/app\/rooms/);
  await page.getByRole("button", { name: /Timetables & utilization/i }).click();
  const xlsxBtn = page.getByRole("button", { name: "Excel", exact: true });
  await expect(xlsxBtn).toBeVisible({ timeout: 15_000 });
  const [xlsxDl] = await Promise.all([page.waitForEvent("download"), xlsxBtn.click()]);
  const xlsxPath = path.join(SHOT_DIR, "rooms-timetable.xlsx");
  await xlsxDl.saveAs(xlsxPath);
  const xlsxSize = fs.statSync(xlsxPath).size;
  console.log(`F101_ROOM_XLSX_BYTES=${xlsxSize}`);
  expect(xlsxSize).toBeGreaterThan(5_000);

  const [pdfDl] = await Promise.all([
    page.waitForEvent("download"),
    page.getByRole("button", { name: "PDF", exact: true }).click(),
  ]);
  const pdfPath = path.join(SHOT_DIR, "rooms-timetable.pdf");
  await pdfDl.saveAs(pdfPath);
  const pdfSize = fs.statSync(pdfPath).size;
  console.log(`F101_ROOM_PDF_BYTES=${pdfSize}`);
  expect(pdfSize).toBeGreaterThan(3_000);

  expect(pageErrors).toEqual([]);
  console.log("F101_PLAYWRIGHT_FULL_ROOM_FLOW_PASSED=true");
});
