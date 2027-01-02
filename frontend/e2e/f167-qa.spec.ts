import { expect, test } from "@playwright/test";
import * as fs from "node:fs";
import * as path from "node:path";

const SHOT_DIR = path.resolve(process.cwd(), "..", "exports", "phase-f167-screenshots");
const FIXTURE_PATH = path.resolve(process.cwd(), "..", "exports", "phase-f162-fixtures", "exact-school-zero-assignments.xlsx");
const LONG_NAME = "MRS. SABA MOAZZAM KHATIMITI";

const VIEWPORTS = [
  { name: "1440", width: 1440, height: 900 },
  { name: "1280", width: 1280, height: 800 },
  { name: "768", width: 768, height: 1024 },
  { name: "390", width: 390, height: 844 },
  { name: "360", width: 360, height: 800 },
] as const;

async function setTheme(page: import("@playwright/test").Page, theme: "light" | "dark") {
  await page.evaluate((t) => {
    window.localStorage.setItem("ism-theme", t);
    document.documentElement.classList.toggle("dark", t === "dark");
    document.documentElement.setAttribute("data-theme", t);
  }, theme);
  await page.waitForTimeout(150);
}

async function assertNoHorizontalOverflow(page: import("@playwright/test").Page, label: string) {
  const overflow = await page.evaluate(() => ({
    scrollWidth: document.documentElement.scrollWidth,
    innerWidth: window.innerWidth,
  }));
  expect(
    overflow.scrollWidth,
    `Horizontal overflow on ${label}: scrollWidth=${overflow.scrollWidth} > innerWidth=${overflow.innerWidth}`
  ).toBeLessThanOrEqual(overflow.innerWidth + 2);
}

test.describe("Phase F16.7 — Complete Realistic School, Bulk Defaults, Day Timings & 5-Viewport Light/Dark QA", () => {
  test("verifies end-to-end flows, Friday timings, and captures 1440/1280/768/390/360px light & dark screenshots", async ({ page }) => {
    test.setTimeout(300_000);
    fs.mkdirSync(SHOT_DIR, { recursive: true });

    const pageErrors: string[] = [];
    page.on("pageerror", (e) => pageErrors.push(e.message));

    const email = `f167.e2e.${Date.now()}@example.edu`;
    const password = "StrongF167Pass!2026";

    // 1. Register & activate academic year
    await page.goto("/register");
    await page.getByLabel(/school name/i).fill("F16.7 Model High School");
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

    // 2. Import exact 44T/22Div/23Subj/74Curr/0Assign school workbook
    await page.goto("/app/import");
    await page.getByRole("tab", { name: /Import complete school/i }).click();
    await page.locator("#full-imp-file").setInputFiles(FIXTURE_PATH);
    await page.getByRole("button", { name: /Validate & preview/i }).click();
    await expect(page.getByText("VALIDATED").first()).toBeVisible({ timeout: 30_000 });
    await page.getByRole("button", { name: /Confirm & import/i }).click();
    await expect(page.getByText(/School import complete/i).first()).toBeVisible({ timeout: 45_000 });

    // 3. Auto-assign 272/272 assignments from zero
    await page.goto("/app/assignments");
    await expect(page.getByText("1,096").first()).toBeVisible({ timeout: 15_000 });
    await page.getByRole("button", { name: /Auto Assign Teachers/i }).click();
    await expect(page.getByText(/Proposed: 272 \(1096p\)/i)).toBeVisible({ timeout: 25_000 });
    await page.getByRole("button", { name: /Confirm & apply 272 assignment/i }).click();
    await expect(page.getByRole("dialog")).toBeHidden({ timeout: 30_000 });

    // 4. Bulk Restore Workload Defaults UI check on /app/teachers
    await page.goto("/app/teachers");
    await page.getByLabel(/Sort teachers/i).selectOption("teacherCode,asc");
    await page.waitForTimeout(400);
    await expect(page.getByText(LONG_NAME).first()).toBeVisible({ timeout: 20_000 });
    const rowChecks = page.locator('tbody input[type="checkbox"]');
    await rowChecks.nth(0).check();
    await rowChecks.nth(1).check();
    await rowChecks.nth(2).check();
    await page.getByRole("button", { name: /Restore defaults/i }).click();
    await expect(page.getByText(/Restore teachers to school workload defaults/i)).toBeVisible({ timeout: 10_000 });
    await expect(page.getByText(/School default:/i)).toBeVisible({ timeout: 15_000 });
    await setTheme(page, "light");
    await page.screenshot({ path: path.join(SHOT_DIR, "bulk-restore-modal-1440-light.png"), fullPage: false });
    await setTheme(page, "dark");
    await page.screenshot({ path: path.join(SHOT_DIR, "bulk-restore-modal-1440-dark.png"), fullPage: false });
    await page.getByRole("button", { name: /Cancel/i }).last().click();
    await setTheme(page, "light");

    // 5. Generate 1 optimized timetable (REQUEST_BOUND) & inspect JobDetailPage
    await page.goto("/app/generate");
    await expect(page.getByText(/1,096 \/ 1,096/)).toBeVisible({ timeout: 15_000 });
    await page.getByLabel("Number of timetable options").selectOption("1");
    await page.getByLabel("Scheduling approach").selectOption("TWO_STAGE_FEASIBILITY_THEN_OPTIMIZE");
    await page.getByRole("button", { name: "Generate timetables", exact: true }).click();
    await expect(page.getByText("1/1 options").first()).toBeVisible({ timeout: 100_000 });
    await page.getByRole("button", { name: /View \(1\)/i }).first().click();
    await page.waitForURL(/\/app\/generate\/jobs\//, { timeout: 20_000 });
    await expect(page.locator("text=/08:00/ >> visible=true").first()).toBeVisible({ timeout: 15_000 });
    await expect(page.locator("text=/No break/i >> visible=true").first()).toBeVisible({ timeout: 15_000 });

    const jobUrl = page.url();

    // 6. Create draft -> open TimetableEditorPage -> publish v2
    await page.getByRole("button", { name: /Create editable draft/i }).first().click();
    await page.getByRole("dialog").getByRole("button", { name: "Create draft", exact: true }).click();
    await page.waitForURL(/\/app\/timetables\/[0-9a-f-]+/, { timeout: 25_000 });
    await expect(page.locator("text=/08:00/ >> visible=true").first()).toBeVisible({ timeout: 15_000 });
    const editorUrl = page.url();
    await page.getByRole("button", { name: /^Publish$/i }).first().click();
    await page.getByRole("dialog").getByRole("button", { name: /Confirm publish/i }).click();
    await expect(page.getByRole("dialog")).toBeHidden({ timeout: 25_000 });

    // 7. Substitutions page on Friday (2027-06-04) — check exact 5 day-specific period timings!
    await page.goto("/app/substitutions");
    const dateInput = page.locator('input[type="date"]').first();
    await dateInput.fill("2027-06-04");
    await page.waitForTimeout(600);
    await page.locator('select').filter({ hasText: /Full day/i }).first().selectOption("SELECTED_PERIODS");
    await expect(page.getByRole("button", { name: /P1 \(08:00–08:40\)/ })).toBeVisible({ timeout: 10_000 });
    await expect(page.getByRole("button", { name: /P5 \(10:55–11:35\)/ })).toBeVisible({ timeout: 10_000 });
    await expect(page.getByRole("button", { name: /^P6 / })).toHaveCount(0);
    const subUrl = page.url();

    // 8. Reports page
    await page.goto("/app/reports");
    await expect(page.locator("text=/08:00/ >> visible=true").first()).toBeVisible({ timeout: 15_000 });
    const reportsUrl = page.url();

    // 9. Sweep ALL 5 viewports x BOTH light & dark themes on key screens + capture screenshots
    const screens = [
      { key: "job-detail", url: jobUrl },
      { key: "editor", url: editorUrl },
      { key: "reports", url: reportsUrl },
      { key: "substitutions", url: subUrl },
      { key: "teachers", url: `${new URL(jobUrl).origin}/app/teachers` },
    ];

    for (const sc of screens) {
      await page.goto(sc.url);
      await page.waitForTimeout(400);
      for (const theme of ["light", "dark"] as const) {
        await setTheme(page, theme);
        for (const vp of VIEWPORTS) {
          await page.setViewportSize({ width: vp.width, height: vp.height });
          await page.waitForTimeout(200);
          await assertNoHorizontalOverflow(page, `${sc.key}-${vp.name}-${theme}`);
          // Capture representative screenshots across all 5 viewports (and both themes at 1440 & 390)
          if (
            (sc.key === "editor" || sc.key === "job-detail" || sc.key === "reports" || sc.key === "substitutions") &&
            (vp.name === "1440" || vp.name === "390" || (theme === "light" && (vp.name === "1280" || vp.name === "768" || vp.name === "360")))
          ) {
            await page.screenshot({
              path: path.join(SHOT_DIR, `${sc.key}-${vp.name}-${theme}.png`),
              fullPage: false,
            });
          }
        }
      }
    }

    // Check Analytics tab on JobDetailPage
    await page.setViewportSize({ width: 1440, height: 900 });
    await setTheme(page, "light");
    await page.goto(jobUrl);
    const analyticsTab = page.getByRole("button", { name: /Analytics/i }).first();
    if (await analyticsTab.isVisible()) {
      await analyticsTab.click();
      await page.waitForTimeout(300);
      await expect(page.getByText(/Internal idle gap/i).first()).toBeVisible({ timeout: 10_000 });
      await page.screenshot({ path: path.join(SHOT_DIR, "analytics-1440-light.png"), fullPage: false });
      await setTheme(page, "dark");
      await page.screenshot({ path: path.join(SHOT_DIR, "analytics-1440-dark.png"), fullPage: false });
    }

    expect(pageErrors, `Uncaught page errors: ${pageErrors.join("; ")}`).toHaveLength(0);
    console.log("F167_PLAYWRIGHT_OK yearId=" + yearId + " shotsDir=" + SHOT_DIR);
  });
});
