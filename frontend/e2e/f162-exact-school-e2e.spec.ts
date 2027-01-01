import { expect, test } from "@playwright/test";
import * as fs from "node:fs";
import * as path from "node:path";

const SHOT_DIR = path.resolve(process.cwd(), "..", "exports", "phase-f162-screenshots");
const STATE_FILE = path.resolve(process.cwd(), "..", "exports", "phase-f162-e2e-state.json");
const FIXTURE_PATH = path.resolve(process.cwd(), "..", "exports", "phase-f162-fixtures", "exact-school-zero-assignments.xlsx");
const LONG_NAME = "MRS. SABA MOAZZAM KHATIMITI";
const PART = process.env.F162_PART ?? "MAIN";

test.describe("Phase F16.2 — Exact School Dataset (23 Subj / 74 Curr / 272 Req / 1096P / 69D) E2E", () => {
  test("runs full REQUEST_BOUND workflow from ZERO assignments through publish, exports, and restart", async ({ page }) => {
    test.setTimeout(300_000);
    fs.mkdirSync(SHOT_DIR, { recursive: true });

    if (PART === "POST_RESTART") {
      const state = JSON.parse(fs.readFileSync(STATE_FILE, "utf8")) as { email: string; password: string; yearId: string };
      await page.goto("/login");
      await page.getByLabel(/email/i).fill(state.email);
      await page.getByLabel(/^password/i).fill(state.password);
      await page.locator('button[type="submit"]').click();
      await expect(page).toHaveURL(/\/app\/dashboard/, { timeout: 25_000 });
      await page.goto("/app/timetables/published");
      await page.getByRole("button", { name: /All classes/i }).click();
      await expect(page.locator(`text="${LONG_NAME}" >> visible=true`).first()).toBeVisible({ timeout: 20_000 });
      const counts = await page.evaluate(async (yId) => {
        const res = await fetch(`/api/v1/imports/counts?academicYearId=${encodeURIComponent(yId)}`, { credentials: "include" });
        return res.json();
      }, state.yearId);
      expect(counts.teachers).toBe(44);
      expect(counts.standards).toBe(6);
      expect(counts.divisions).toBe(22);
      expect(counts.subjects).toBe(23);
      expect(counts.curriculum).toBe(74);
      expect(counts.assignments).toBe(272);
      expect(counts.calendarSlots).toBe(50);
      console.log("F162_POST_RESTART_OK", counts);
      return;
    }

    const email = `f162.e2e.${Date.now()}@example.edu`;
    const password = "StrongF162Pass!2026";
    const schoolName = "F16.2 Exact High School";

    // 1. Register & activate academic year
    await page.goto("/register");
    await page.getByLabel(/school name/i).fill(schoolName);
    await page.getByLabel(/principal|your name|full name/i).fill("Dr. Meera Kulkarni");
    await page.getByLabel(/email/i).fill(email);
    await page.getByLabel(/^password/i).fill(password);
    await page.locator('button[type="submit"]').click();
    await expect(page).toHaveURL(/\/app\/dashboard/, { timeout: 25_000 });

    const yearId = await page.evaluate(async () => {
      const csrf = (await (await fetch("/api/v1/auth/csrf", { credentials: "include" })).json()).token as string;
      const yrRes = await fetch("/api/v1/academic-years", {
        method: "POST",
        credentials: "include",
        headers: { "Content-Type": "application/json", "X-XSRF-TOKEN": csrf },
        body: JSON.stringify({ label: "2027-2028", startDate: "2027-06-01", endDate: "2028-04-30" }),
      });
      if (!yrRes.ok) throw new Error(`Create year failed: ${yrRes.status}`);
      const yr = await yrRes.json();
      const ver = yrRes.headers.get("X-Resource-Version") ?? yrRes.headers.get("ETag") ?? "";
      const pRes = await fetch(`/api/v1/academic-years/${yr.id}`, {
        method: "PATCH",
        credentials: "include",
        headers: { "Content-Type": "application/json", "If-Resource-Version": ver, "If-Match": ver, "X-XSRF-TOKEN": csrf },
        body: JSON.stringify({ status: "ACTIVE" }),
      });
      if (!pRes.ok) throw new Error(`Activate year failed: ${pRes.status}`);
      return yr.id as string;
    });

    // 2. Import exact workbook (ZERO assignments) & verify room-sheet notice is visibly displayed!
    await page.goto("/app/import");
    await page.getByRole("tab", { name: /Import complete school/i }).click();
    await expect(page.getByText(/Optional 4 room sheets/i)).toBeVisible();
    await page.locator("#full-imp-file").setInputFiles(FIXTURE_PATH);
    await page.getByRole("button", { name: /Validate & preview/i }).click();
    await expect(page.getByText("VALIDATED").first()).toBeVisible({ timeout: 30_000 });
    await page.getByRole("button", { name: /Confirm & import/i }).click();
    await expect(page.getByText(/School import complete/i).first()).toBeVisible({ timeout: 45_000 });

    const preCounts = await page.evaluate(async (yId) => {
      return (await fetch(`/api/v1/imports/counts?academicYearId=${encodeURIComponent(yId)}`, { credentials: "include" })).json();
    }, yearId);
    expect(preCounts.teachers).toBe(44);
    expect(preCounts.standards).toBe(6);
    expect(preCounts.divisions).toBe(22);
    expect(preCounts.subjects).toBe(23);
    expect(preCounts.curriculum).toBe(74);
    expect(preCounts.assignments).toBe(0);
    expect(preCounts.calendarSlots).toBe(50);

    // 3. Auto-assign ALL 272 requirements from ZERO via UI!
    await page.goto("/app/assignments");
    await expect(page.getByText("1,096").first()).toBeVisible({ timeout: 15_000 });
    await page.getByRole("button", { name: /Auto Assign Teachers/i }).click();
    await expect(page.getByText(/Proposed: 272 \(1096p\)/i)).toBeVisible({ timeout: 25_000 });
    await page.screenshot({ path: path.join(SHOT_DIR, "01-auto-assign-from-zero-272.png") });
    await page.getByRole("button", { name: /Confirm & apply 272 assignment/i }).click();
    await expect(page.getByRole("dialog")).toBeHidden({ timeout: 30_000 });
    await expect(page.getByText(/1,096/).first()).toBeVisible({ timeout: 15_000 });

    // 4. Generate 3 alternatives under REQUEST_BOUND!
    await page.goto("/app/generate");
    await expect(page.getByText(/1,096 \/ 1,096/)).toBeVisible({ timeout: 15_000 });
    await page.getByLabel("Number of timetable options").selectOption("3");
    await page.getByLabel("Scheduling approach").selectOption("FEASIBILITY_ONLY");
    const genStart = Date.now();
    await page.getByRole("button", { name: "Generate timetables", exact: true }).click();
    await expect(page.getByText("3/3 options").first()).toBeVisible({ timeout: 90_000 });
    const genMs = Date.now() - genStart;

    // 5. Inspect job alternatives, verify exact 1096p / 69 doubles / 0 hard violations
    await page.getByRole("button", { name: /View \(3\)/i }).first().click();
    await page.waitForURL(/\/app\/generate\/jobs\//, { timeout: 20_000 });
    const jobId = page.url().split("/").pop() ?? "";
    const verifyStats = await page.evaluate(async (jId) => {
      const alts = await (await fetch(`/api/v1/generation-jobs/${jId}/alternatives`, { credentials: "include" })).json();
      const firstId = alts.items[0].alternativeId;
      const pl = await (await fetch(`/api/v1/generation-jobs/${jId}/alternatives/${firstId}/placements`, { credentials: "include" })).json();
      let periods = 0;
      let doubles = 0;
      let singles = 0;
      for (const l of pl.lessons) {
        periods += l.durationPeriods;
        if (l.durationPeriods === 2) doubles++;
        else if (l.durationPeriods === 1) singles++;
      }
      return {
        altCount: alts.items.length,
        allZeroHard: alts.items.every((a: { hardViolationCount: number; valid: boolean }) => a.hardViolationCount === 0 && a.valid),
        periods,
        doubles,
        singles,
      };
    }, jobId);
    expect(verifyStats.altCount).toBe(3);
    expect(verifyStats.allZeroHard).toBe(true);
    expect(verifyStats.periods).toBe(1096);
    expect(verifyStats.doubles).toBe(69);
    expect(verifyStats.singles).toBe(958);

    // 6. Create draft, verify editor full names & publish
    await page.getByRole("button", { name: /Create editable draft/i }).first().click();
    await page.getByRole("dialog").getByRole("button", { name: "Create draft", exact: true }).click();
    await page.waitForURL(/\/app\/timetables\//, { timeout: 20_000 });
    await page.getByRole("button", { name: /All classes/i }).click();
    await expect(page.locator(`text="${LONG_NAME}" >> visible=true`).first()).toBeVisible({ timeout: 20_000 });

    await page.getByRole("button", { name: /^Publish$/i }).first().click();
    await page.getByRole("dialog").getByRole("button", { name: /Confirm publish/i }).click();
    await expect(page.getByRole("dialog")).toBeHidden({ timeout: 20_000 });

    // 7. Verify 768px Ctrl K button stays on single line (height <= 36px) & zero overflow at 768px / 390px
    await page.goto("/app/timetables/published");
    await page.getByRole("button", { name: /All classes/i }).click();
    await expect(page.locator(`text="${LONG_NAME}" >> visible=true`).first()).toBeVisible({ timeout: 20_000 });
    await page.setViewportSize({ width: 768, height: 1024 });
    await page.waitForTimeout(200);
    const ctrlKBox = await page.getByRole("button", { name: "Open command palette" }).boundingBox();
    expect(ctrlKBox?.height ?? 99).toBeLessThanOrEqual(36);
    await page.screenshot({ path: path.join(SHOT_DIR, "02-tablet-768-ctrlk-fixed.png"), fullPage: true });

    await page.setViewportSize({ width: 390, height: 844 });
    await page.getByRole("button", { name: /Class view/i }).click();
    await page.waitForTimeout(200);
    const mobileOverflow = await page.evaluate(() => document.documentElement.scrollWidth > document.documentElement.clientWidth);
    expect(mobileOverflow).toBe(false);
    await page.screenshot({ path: path.join(SHOT_DIR, "03-mobile-390-exact.png"), fullPage: true });

    // 8. Export Excel & PDF via API and verify signatures
    const pubInfo = await page.evaluate(async (yId) => {
      const pub = await (await fetch(`/api/v1/timetables/published?academicYearId=${encodeURIComponent(yId)}`, { credentials: "include" })).json();
      const csrf = (await (await fetch("/api/v1/auth/csrf", { credentials: "include" })).json()).token as string;
      const vid = pub.version.id;
      const xRes = await fetch("/api/v1/reports/export/xlsx", {
        method: "POST",
        credentials: "include",
        headers: { "Content-Type": "application/json", "X-XSRF-TOKEN": csrf },
        body: JSON.stringify({ versionId: vid, scope: "COMPLETE_PACKAGE", pageSize: "A4", colorMode: "COLOR" }),
      });
      const pRes = await fetch("/api/v1/reports/export/pdf", {
        method: "POST",
        credentials: "include",
        headers: { "Content-Type": "application/json", "X-XSRF-TOKEN": csrf },
        body: JSON.stringify({ versionId: vid, scope: "COMPLETE_PACKAGE", pageSize: "A4", colorMode: "COLOR" }),
      });
      const xb = new Uint8Array(await xRes.arrayBuffer());
      const pb = new Uint8Array(await pRes.arrayBuffer());
      return { xlsxOk: xRes.ok && xb[0] === 0x50 && xb[1] === 0x4b, xlsxLen: xb.length, pdfOk: pRes.ok && pb[0] === 0x25, pdfLen: pb.length };
    }, yearId);
    expect(pubInfo.xlsxOk).toBe(true);
    expect(pubInfo.pdfOk).toBe(true);

    fs.writeFileSync(STATE_FILE, JSON.stringify({ email, password, yearId }));
    console.log("F162_MAIN_E2E_OK", { yearId, preCounts, verifyStats, genMs, pubInfo, ctrlKHeight: ctrlKBox?.height });
  });
});
