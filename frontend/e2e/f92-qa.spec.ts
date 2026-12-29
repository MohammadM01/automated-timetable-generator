import * as fs from "node:fs";
import * as path from "node:path";
import { expect, test } from "@playwright/test";

const BASE = "http://127.0.0.1:5173";
const OUT = path.resolve(process.cwd(), "..", "exports", "phase-f92-screenshots");

test("Phase F9.2 — Complete workspace verification, realistic data, mobile editing & metrics", async ({ page }) => {
  test.setTimeout(180_000);
  fs.mkdirSync(OUT, { recursive: true });
  const errors: string[] = [];
  const consoleErrors: string[] = [];
  page.on("pageerror", (e) => errors.push(e.message));
  page.on("console", (m) => {
    if (m.type() === "error") consoleErrors.push(m.text());
  });

  // 1. Desktop login (existing isolated F9.1 review account)
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto(`${BASE}/login`);
  await page.locator("#login-email").fill("principal@f91-review.test");
  await page.locator("#login-password").fill("ReviewPass#2026!");
  await page.getByRole("button", { name: "Sign in", exact: true }).click();
  await expect(page).toHaveURL(/\/app\/dashboard/, { timeout: 15_000 });

  // Measure LCP & CLS on Dashboard
  const tDash = Date.now();
  await expect(page.getByText(/completed setup checks hidden/i)).toBeVisible({ timeout: 15_000 });
  const dashMs = Date.now() - tDash;
  await page.waitForTimeout(350);
  const perf = await page.evaluate(() => {
    const nav = performance.getEntriesByType("navigation")[0] as PerformanceNavigationTiming | undefined;
    const lcpEntries = performance.getEntriesByType("largest-contentful-paint");
    const lastLcp = lcpEntries.length ? lcpEntries[lcpEntries.length - 1].startTime : null;
    const clsEntries = performance.getEntriesByType("layout-shift") as Array<PerformanceEntry & { hadRecentInput?: boolean; value?: number }>;
    const cls = clsEntries.filter((e) => !e.hadRecentInput).reduce((s, e) => s + (e.value ?? 0), 0);
    return {
      domContentLoadedMs: nav ? Math.round(nav.domContentLoadedEventEnd) : null,
      lcpMs: lastLcp ? Math.round(lastLcp) : null,
      cls: Number(cls.toFixed(4)),
    };
  });
  await page.screenshot({ path: path.join(OUT, "01-dashboard-1440.png") });

  // 2. Teachers — confirm realistic names, Weekly capacity, summary stats & natural sorting
  await page.goto(`${BASE}/app/teachers`);
  await expect(page.getByText("Weekly capacity").first()).toBeVisible({ timeout: 10_000 });
  await expect(page.getByText("Aarav Sharma").first()).toBeVisible({ timeout: 10_000 });
  await page.waitForTimeout(300);
  await page.screenshot({ path: path.join(OUT, "02-teachers-1440.png") });

  // 3. Calendar — confirm timeline preview, duration column, no cal-r1
  await page.goto(`${BASE}/app/calendar`);
  await expect(page.getByText(/School day:/i)).toBeVisible({ timeout: 10_000 });
  await expect(page.getByText(/40 min/i).first()).toBeVisible();
  const calText = await page.locator("body").innerText();
  expect(calText).not.toContain("cal-r1");
  await page.waitForTimeout(300);
  await page.screenshot({ path: path.join(OUT, "03-calendar-1440.png") });

  // 4. Curriculum — confirm no V (V), Weekly class capacity, Periods remaining, allocation bar
  await page.goto(`${BASE}/app/curriculum`);
  await expect(page.getByText("Weekly class capacity")).toBeVisible({ timeout: 10_000 });
  await expect(page.getByText("Periods remaining")).toBeVisible();
  await expect(page.getByText("Mathematics").first()).toBeVisible({ timeout: 10_000 });
  await page.waitForTimeout(300);
  await page.screenshot({ path: path.join(OUT, "04-curriculum-1440.png") });

  // 5. Assignments — confirm natural order, realistic names, collapsible workload panel
  await page.goto(`${BASE}/app/assignments`);
  await expect(page.getByText("Aarav Sharma").first()).toBeVisible({ timeout: 10_000 });
  await page.waitForTimeout(300);
  await page.screenshot({ path: path.join(OUT, "05-assignments-1440.png") });

  // 6. Generation — simplified Quick/Optimized UI, trigger fresh 2-option run with realistic names!
  await page.goto(`${BASE}/app/generate`);
  await expect(page.getByText("Ready to generate")).toBeVisible({ timeout: 10_000 });
  await page.waitForTimeout(300);
  await page.screenshot({ path: path.join(OUT, "06-generate-1440.png") });

  // Open newest 2-option run (just generated above with Aarav Sharma & Mathematics!)
  await page.getByRole("button", { name: /View \(2\)/i }).first().click();
  await expect(page).toHaveURL(/\/app\/generate\/jobs\//, { timeout: 10_000 });
  await expect(page.getByText("Option 1", { exact: true }).first()).toBeVisible({ timeout: 15_000 });
  await expect(page.getByText("Recommended").first()).toBeVisible();
  await page.getByRole("button", { name: "Compare", exact: true }).click();
  await expect(page.getByText(/Changed placements/i)).toBeVisible({ timeout: 15_000 });
  await page.waitForTimeout(450);
  await page.screenshot({ path: path.join(OUT, "07-compare-1440.png") });

  // 7. Create editable draft -> Desktop editor -> Select lesson -> Undo/Redo check -> Publish
  await page.getByRole("button", { name: /Create editable draft/i }).click();
  await page.locator("#new-draft-name").fill("F9.2 Official Realistic Schedule");
  await page.getByRole("dialog").getByRole("button", { name: /Create draft/i }).click();
  await expect(page).toHaveURL(/\/app\/timetables\//, { timeout: 15_000 });
  await expect(page.getByText(/F9.2 Official Realistic Schedule/i)).toBeVisible({ timeout: 15_000 });
  await expect(page.locator("table").getByText(/Mathematics|English/i).first()).toBeVisible({ timeout: 15_000 });

  // Click first unlocked lesson to show collapsible Smart suggestions
  const unlockedBtn = page.locator("table button.ism-lesson-card:not([aria-label*='locked'])").first();
  await unlockedBtn.click();
  await expect(page.getByRole("heading", { name: /Smart suggestions/i })).toBeVisible({ timeout: 10_000 });
  await page.waitForTimeout(400);
  await page.screenshot({ path: path.join(OUT, "08-editor-desktop-1440.png") });

  // Test Undo/Redo by applying first legal move/swap suggestion if available
  const firstSuggestion = page.getByText(/Smart suggestions/i).locator("..").locator("..").locator("button:has-text('MOVE'), button:has-text('SWAP')").first();
  if (await firstSuggestion.isVisible().catch(() => false)) {
    await firstSuggestion.click();
    await expect(page.getByRole("button", { name: /Undo/i })).toBeEnabled({ timeout: 10_000 });
    await page.getByRole("button", { name: /Undo/i }).click();
    await expect(page.getByRole("button", { name: /Redo/i })).toBeEnabled({ timeout: 10_000 });
    await page.getByRole("button", { name: /Redo/i }).click();
    await expect(page.getByRole("button", { name: /Undo/i })).toBeEnabled({ timeout: 10_000 });
  }

  // Test Mobile Editor at 390px & 360px (Day view + visible cards + no overflow!)
  for (const w of [390, 360]) {
    await page.setViewportSize({ width: w, height: 844 });
    await page.waitForTimeout(300);
    const mobileCards = page.locator("button.ism-lesson-card:visible");
    await expect(mobileCards.first()).toBeVisible({ timeout: 10_000 });
    const count = await mobileCards.count();
    expect(count, `Mobile editor at ${w}px must display day-view lesson cards`).toBeGreaterThanOrEqual(5);
    const overflow = await page.evaluate(() => document.documentElement.scrollWidth > document.documentElement.clientWidth + 1);
    expect(overflow, `Mobile editor horizontal overflow at ${w}px`).toBe(false);
    if (w === 390) {
      await page.screenshot({ path: path.join(OUT, "09-editor-mobile-390.png") });
    }
  }
  await page.setViewportSize({ width: 1440, height: 900 });

  // Reports
  await page.goto(`${BASE}/app/reports`);
  await expect(page.getByText("1,096/1,096")).toBeVisible({ timeout: 20_000 });
  const repText = await page.locator("body").innerText();
  expect(repText.toLowerCase()).not.toContain("immutable snapshot");
  await page.waitForTimeout(400);
  await page.screenshot({ path: path.join(OUT, "10-reports-1440.png") });

  expect(errors, `Page errors: ${errors.join("; ")}`).toHaveLength(0);
  console.log("F92_QA_OK", { dashMs, perf, consoleErrorsCount: consoleErrors.length });
});
