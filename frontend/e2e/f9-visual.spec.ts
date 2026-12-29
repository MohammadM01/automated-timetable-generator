import { test, expect } from "@playwright/test";
import * as fs from "node:fs";
import * as path from "node:path";

const BASE = process.env.F9_BASE_URL ?? "http://127.0.0.1:5173";
const OUT = path.resolve(process.cwd(), "..", "exports", "phase-f9-screenshots");

test("Phase F9.1 — Public, auth & mobile demo visual QA with visible timetable assertions", async ({ page }) => {
  test.setTimeout(120_000);
  fs.mkdirSync(OUT, { recursive: true });
  const errors: string[] = [];
  page.on("pageerror", (e) => errors.push(e.message));

  // 1. Desktop light screenshots
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto(`${BASE}/`);
  await expect(
    page.getByRole("heading", { level: 1, name: /Your school's entire timetable/i })
  ).toBeVisible();
  await expect(page.getByRole("link", { name: /Create your timetable/i }).first()).toBeVisible();
  await expect(page.getByRole("link", { name: /Try interactive demo/i }).first()).toBeVisible();
  // Confirm visible lesson cards in desktop hero frame
  await expect(page.locator("table .ism-lesson-card").first()).toBeVisible({ timeout: 10_000 });
  await page.waitForTimeout(350);
  await page.screenshot({ path: path.join(OUT, "landing-1440-light.png"), fullPage: false });

  // Interactive demo desktop
  await page.goto(`${BASE}/demo`);
  await expect(page.locator("table .ism-lesson-card").first()).toBeVisible({ timeout: 15_000 });
  const desktopCardCount = await page.locator("table .ism-lesson-card").count();
  expect(desktopCardCount, "Desktop demo should show lesson cards").toBeGreaterThan(10);
  await page.waitForTimeout(300);
  await page.screenshot({ path: path.join(OUT, "demo-1440-light.png"), fullPage: false });

  // Login & Register desktop
  await page.goto(`${BASE}/login`);
  await expect(page.getByRole("button", { name: "Sign in", exact: true })).toBeVisible();
  await page.waitForTimeout(250);
  await page.screenshot({ path: path.join(OUT, "login-1440-light.png"), fullPage: false });

  await page.goto(`${BASE}/register`);
  await expect(page.getByRole("button", { name: /Create your timetable/i })).toBeVisible();
  await page.waitForTimeout(250);
  await page.screenshot({ path: path.join(OUT, "register-1440-light.png"), fullPage: false });

  // 2. Dark mode screenshots (real ThemeToggle button!)
  await page.getByRole("button", { name: "Switch to dark mode", exact: true }).click();
  await page.waitForTimeout(250);
  await page.goto(`${BASE}/demo`);
  await expect(page.locator("table .ism-lesson-card").first()).toBeVisible();
  await page.waitForTimeout(250);
  await page.screenshot({ path: path.join(OUT, "demo-1440-dark.png"), fullPage: false });

  await page.goto(`${BASE}/`);
  await expect(page.locator("table .ism-lesson-card").first()).toBeVisible();
  await page.waitForTimeout(250);
  await page.screenshot({ path: path.join(OUT, "landing-1440-dark.png"), fullPage: false });

  // Switch back to light for responsive sweep & mobile screenshots
  await page.getByRole("button", { name: "Switch to light mode", exact: true }).click();
  await page.waitForTimeout(200);

  for (const w of [360, 390, 768, 1024, 1366, 1440, 1920]) {
    await page.setViewportSize({ width: w, height: 844 });
    for (const route of ["/", "/login", "/register", "/demo"]) {
      await page.goto(`${BASE}${route}`);
      await expect(page.locator("body")).toBeVisible();
      const overflow = await page.evaluate(
        () => document.documentElement.scrollWidth > document.documentElement.clientWidth + 1
      );
      expect(overflow, `Horizontal overflow at ${w}px on ${route}`).toBe(false);
    }
  }

  // 3. Mobile 390px screenshots WITH EXPLICIT VISIBLE LESSON CELL ASSERTIONS!
  await page.setViewportSize({ width: 390, height: 844 });
  await page.goto(`${BASE}/`);
  await expect(
    page.getByRole("heading", { level: 1, name: /Your school's entire timetable/i })
  ).toBeVisible();
  await page.waitForTimeout(300);
  await page.screenshot({ path: path.join(OUT, "landing-390-mobile.png"), fullPage: false });

  await page.goto(`${BASE}/demo`);
  // On 390px (< lg), TimetableGrid renders visible full-width lesson card buttons
  const mobileLessonCards = page.locator("button.ism-lesson-card:visible");
  await expect(mobileLessonCards.first()).toBeVisible({ timeout: 15_000 });
  const visibleMobileCount = await mobileLessonCards.count();
  expect(visibleMobileCount, "Mobile 390px demo must display actual lesson cards").toBeGreaterThanOrEqual(5);
  const firstCardOpacity = await mobileLessonCards.first().evaluate((el) =>
    Number(getComputedStyle(el).opacity)
  );
  expect(firstCardOpacity, "Mobile lesson card must render at full opacity").toBeGreaterThan(0.95);
  await page.waitForTimeout(250);
  await page.screenshot({ path: path.join(OUT, "demo-390-mobile.png"), fullPage: false });

  // Verify customer-facing pages are free of developer jargon
  for (const route of ["/", "/demo", "/login", "/register"]) {
    await page.goto(`${BASE}${route}`);
    const bodyText = await page.locator("body").innerText();
    for (const banned of [
      "multi-tenant",
      "synthetic fixture",
      "server-side session",
      "CSRF",
      "CP-SAT",
      "OR-Tools",
      "Argon2id",
      "HttpOnly",
    ]) {
      expect(bodyText.toLowerCase(), `Banned term "${banned}" found on ${route}`).not.toContain(
        banned.toLowerCase()
      );
    }
  }

  expect(errors).toHaveLength(0);
  console.log("F91_VISUAL_OK", { desktopCardCount, visibleMobileCount, firstCardOpacity });
});
