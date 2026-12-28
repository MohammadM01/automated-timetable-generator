import { test, expect, type Page } from "@playwright/test";
import AxeBuilder from "@axe-core/playwright";
import * as fs from "node:fs";
import * as path from "node:path";

const SHOT_DIR = process.env.F11_SHOT_DIR
  ?? path.resolve(process.cwd(), "playwright-screenshots");

fs.mkdirSync(SHOT_DIR, { recursive: true });

function shot(name: string) {
  return path.join(SHOT_DIR, name);
}

const VIEWPORTS = [
  { name: "360x800", width: 360, height: 800 },
  { name: "390x844", width: 390, height: 844 },
  { name: "768x1024", width: 768, height: 1024 },
  { name: "1024x768", width: 1024, height: 768 },
  { name: "1366x768", width: 1366, height: 768 },
  { name: "1440x900", width: 1440, height: 900 },
  { name: "1920x1080", width: 1920, height: 1080 },
];

async function setTheme(page: Page, theme: "light" | "dark") {
  await page.evaluate((t) => {
    localStorage.setItem("ism-theme", t);
    document.documentElement.classList.toggle("dark", t === "dark");
  }, theme);
  await page.waitForTimeout(180);
}

async function runAxe(page: Page, label: string) {
  const results = await new AxeBuilder({ page })
    .withTags(["wcag2a", "wcag2aa"])
    .analyze();
  const summary = results.violations.map((v) => ({
    id: v.id,
    impact: v.impact,
    nodes: v.nodes.length,
    help: v.help,
    targets: v.nodes.slice(0, 3).map((n) => n.target.join(" ")),
  }));
  console.log(`AXE_${label}: violations=${summary.length} details=${JSON.stringify(summary)}`);
  return summary;
}

test("Phase F1.1 complete visual, responsive, a11y, and authenticated E2E QA", async ({ page }) => {
  const consoleErrors: string[] = [];
  const badResponses: string[] = [];

  page.on("console", (msg) => {
    if (msg.type() === "error") consoleErrors.push(msg.text());
  });
  page.on("response", (res) => {
    const status = res.status();
    const url = res.url();
    if (status >= 400) {
      // Expected unauthenticated /me check before login and intentional invalid login test
      if (status === 401 && (url.includes("/api/v1/auth/me") || url.includes("/api/v1/auth/login"))) return;
      badResponses.push(`${status} ${url}`);
    }
  });

  // 1. LANDING PAGE (Light, Dark, Full-page, Mobile) + Hero Dialog
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto("/");
  await page.waitForLoadState("networkidle");
  await setTheme(page, "light");
  await page.waitForTimeout(450);
  await page.screenshot({ path: shot("01-landing-desktop-light.png") });
  await page.screenshot({ path: shot("03-landing-fullpage-light.png"), fullPage: true });
  await runAxe(page, "LANDING_LIGHT");

  // Click a visible lesson card in hero preview to verify LessonDetailsDialog + Escape + focus return
  const lessonBtn = page.locator("table button.ism-lesson-card").first();
  await lessonBtn.click();
  await expect(page.getByRole("dialog")).toBeVisible();
  await page.waitForTimeout(260);
  await page.screenshot({ path: shot("17-lesson-details-dialog.png") });
  await page.keyboard.press("Escape");
  await expect(page.getByRole("dialog")).toBeHidden();

  // Landing dark mode
  await setTheme(page, "dark");
  await page.waitForTimeout(250);
  await page.screenshot({ path: shot("02-landing-desktop-dark.png") });
  await runAxe(page, "LANDING_DARK");

  // Landing mobile
  await setTheme(page, "light");
  await page.setViewportSize({ width: 390, height: 844 });
  await page.waitForTimeout(250);
  await page.screenshot({ path: shot("04-landing-mobile.png") });

  // 2. INTERACTIVE DEMO (Desktop, Teacher T1, Quality Review, Mobile)
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto("/demo");
  await page.waitForLoadState("networkidle");
  await setTheme(page, "light");
  await page.waitForTimeout(300);
  await page.screenshot({ path: shot("05-demo-desktop.png") });
  await runAxe(page, "DEMO_LIGHT");

  // Switch to Teachers -> Teacher T1
  await page.getByRole("button", { name: /^Teachers$/i }).click();
  await page.waitForTimeout(220);
  await expect(page.getByText(/24 teaching periods/i)).toBeVisible();
  await page.screenshot({ path: shot("07-teacher-timetable.png") });

  // Quality review
  await page.getByRole("button", { name: /Quality review/i }).first().click();
  await page.waitForTimeout(280);
  await expect(page.getByText(/15,326 → 9,794/)).toBeVisible();
  await page.screenshot({ path: shot("08-quality-comparison.png") });
  await runAxe(page, "DEMO_QUALITY_LIGHT");

  // Mobile demo
  await page.setViewportSize({ width: 390, height: 844 });
  await page.getByRole("button", { name: /Timetables/i }).first().click();
  await page.waitForTimeout(250);
  await page.screenshot({ path: shot("06-demo-mobile.png") });

  // 3. LOGIN & REGISTRATION + INVALID LOGIN + REAL REGISTRATION
  await page.setViewportSize({ width: 1440, height: 900 });
  await setTheme(page, "light");
  await page.goto("/login");
  await page.waitForLoadState("networkidle");
  await page.waitForTimeout(280);
  await page.screenshot({ path: shot("09-login.png") });
  await runAxe(page, "LOGIN_LIGHT");

  // Test invalid login handling
  await page.getByLabel(/Email address/i).fill("nobody@sunrise.example.edu");
  await page.getByLabel(/^Password/i).fill("WrongPassword123!");
  await page.getByRole("button", { name: /^Sign in$/i }).click();
  await expect(page.getByRole("alert")).toBeVisible();

  // Registration page
  const uniq = Date.now().toString().slice(-6);
  const email = `qa.${uniq}@sunrise.example.edu`;
  await page.goto("/register");
  await page.waitForLoadState("networkidle");
  await page.waitForTimeout(280);
  await page.screenshot({ path: shot("10-register.png") });
  await runAxe(page, "REGISTER_LIGHT");

  await page.getByLabel(/School name/i).fill("Sunrise Model High School");
  await page.getByLabel(/Principal full name/i).fill("Dr. Anita Kulkarni");
  await page.getByLabel(/Work email/i).fill(email);
  await page.getByLabel(/^Password/i).fill("SunriseTestPassword!2026");
  await page.getByRole("button", { name: /Create school workspace/i }).click();
  await expect(page).toHaveURL(/\/app\/dashboard/);
  await page.waitForLoadState("networkidle");
  await page.waitForTimeout(400);

  // 4. EMPTY PRINCIPAL DASHBOARD + ONBOARDING (Expanded Sidebar)
  await expect(page.getByText(/Will you teach classes this academic year\?/i)).toBeVisible();
  await page.screenshot({ path: shot("14-principal-onboarding.png") });
  await runAxe(page, "DASHBOARD_LIGHT");

  // Select "Yes, I will teach", set 2 / 7, create academic year, confirm values preserved!
  await page.getByRole("button", { name: /Yes, I will teach/i }).click();
  await page.getByLabel(/Max daily periods/i).fill("2");
  await page.getByLabel(/Max weekly periods/i).fill("7");
  await page.getByRole("button", { name: /Create & activate academic year/i }).click();
  await expect(page.getByText(/Academic year ready:/i)).toBeVisible();
  // Confirm draft NOT discarded!
  await expect(page.getByLabel(/Max daily periods/i)).toHaveValue("2");
  await expect(page.getByLabel(/Max weekly periods/i)).toHaveValue("7");

  await page.getByRole("button", { name: /Save principal preference/i }).click();
  await expect(page.getByText(/Principal profile saved|Saved as|Teaching enabled/i).first()).toBeVisible();
  await page.waitForTimeout(450);

  // Refresh browser -> verify session persists!
  await page.reload();
  await page.waitForLoadState("networkidle");
  await page.waitForTimeout(400);
  await expect(page.getByRole("heading", { name: "Sunrise Model High School" })).toBeVisible();
  await page.screenshot({ path: shot("11-dashboard-light.png") });
  await page.screenshot({ path: shot("15-sidebar-expanded.png") });

  // Collapse sidebar
  await page.getByRole("button", { name: /Collapse sidebar/i }).click();
  await page.waitForTimeout(260);
  await page.screenshot({ path: shot("16-sidebar-collapsed.png") });
  await page.getByRole("button", { name: /Expand sidebar/i }).click();
  await page.waitForTimeout(260);

  // Dashboard dark mode
  await setTheme(page, "dark");
  await page.waitForTimeout(280);
  await page.screenshot({ path: shot("12-dashboard-dark.png") });
  await runAxe(page, "DASHBOARD_DARK");

  // Mobile dashboard
  await setTheme(page, "light");
  await page.setViewportSize({ width: 390, height: 844 });
  await page.waitForTimeout(250);
  await page.screenshot({ path: shot("13-dashboard-mobile.png") });

  // 5. RESPONSIVE OVERFLOW MATRIX (ALL 7 VIEWPORTS x LIGHT & DARK on / and /demo and /app/dashboard)
  const overflowFailures: string[] = [];
  for (const vp of VIEWPORTS) {
    await page.setViewportSize({ width: vp.width, height: vp.height });
    for (const theme of ["light", "dark"] as const) {
      await setTheme(page, theme);
      for (const route of ["/", "/demo", "/app/dashboard"]) {
        await page.goto(route);
        await page.waitForLoadState("networkidle");
        await page.waitForTimeout(160);
        const dims = await page.evaluate(() => ({
          scrollWidth: document.documentElement.scrollWidth,
          innerWidth: window.innerWidth,
        }));
        const ok = dims.scrollWidth <= dims.innerWidth;
        console.log(`RESP ${vp.name} ${theme} ${route}: scroll=${dims.scrollWidth} inner=${dims.innerWidth} ok=${ok}`);
        if (!ok) {
          overflowFailures.push(`${vp.name} ${theme} ${route}: ${dims.scrollWidth}>${dims.innerWidth}`);
        }
      }
    }
  }

  // 6. LOGOUT & PROTECTED ROUTE REDIRECT
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto("/app/dashboard");
  await page.waitForLoadState("networkidle");
  await page.getByRole("button", { name: /Sign out/i }).click();
  await expect(page).toHaveURL("http://127.0.0.1:5173/");
  await page.goto("/app/dashboard");
  await expect(page).toHaveURL(/\/login/);

  console.log(`CONSOLE_ERRORS=${JSON.stringify(consoleErrors)}`);
  console.log(`BAD_RESPONSES=${JSON.stringify(badResponses)}`);
  console.log(`OVERFLOW_FAILURES=${JSON.stringify(overflowFailures)}`);

  expect(overflowFailures, "No horizontal overflow allowed").toEqual([]);
  expect(badResponses, "No unexpected HTTP >= 400 responses").toEqual([]);
});
