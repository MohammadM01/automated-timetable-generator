import { test, expect, type Page } from "@playwright/test";
import AxeBuilder from "@axe-core/playwright";
import * as fs from "node:fs";
import * as path from "node:path";

const BASE_URL = process.env.F2_BASE_URL ?? "http://127.0.0.1:5174";
const SHOT_DIR = process.env.F2_SHOT_DIR ?? path.resolve(process.cwd(), "f2-screenshots");
const EXPORT_DIR = process.env.F2_EXPORT_DIR ?? path.resolve(process.cwd(), "f2-exports");
const STATE_FILE = process.env.F2_STATE_FILE ?? path.resolve(process.cwd(), "f2-state.json");

fs.mkdirSync(SHOT_DIR, { recursive: true });
fs.mkdirSync(EXPORT_DIR, { recursive: true });

const shot = (name: string) => path.join(SHOT_DIR, name);

async function setTheme(page: Page, theme: "light" | "dark") {
  await page.evaluate((t) => {
    localStorage.setItem("ism-theme", t);
    document.documentElement.classList.toggle("dark", t === "dark");
  }, theme);
  await page.waitForTimeout(160);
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

test("F2.0 Demo Excel export carry-forward verification", async ({ page }) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto(`${BASE_URL}/demo`);
  await page.waitForLoadState("networkidle");

  const downloadPromise = page.waitForEvent("download");
  await page.getByRole("button", { name: /Export sample Excel/i }).click();
  const download = await downloadPromise;
  const target = path.join(EXPORT_DIR, download.suggestedFilename() || "iSM-demo-optimized.xlsx");
  await download.saveAs(target);

  const stats = fs.statSync(target);
  console.log(`EXCEL_EXPORT: file=${target} bytes=${stats.size}`);
  expect(stats.size).toBeGreaterThan(5000);
});

test("F2.1 Full real-UI workflow, capacity=28, stale ETag 412, a11y, and responsive matrix", async ({ page, context }) => {
  const consoleErrors: string[] = [];
  const badResponses: string[] = [];
  const summaryCallsDuringList: string[] = [];

  page.on("console", (msg) => {
    if (msg.type() === "error") consoleErrors.push(msg.text());
  });
  page.on("response", (res) => {
    const status = res.status();
    const url = res.url();
    if (status >= 400) {
      if (status === 401 && url.includes("/api/v1/auth/me")) return;
      if (status === 412 && url.includes("/calendar")) return; // expected stale-ETag test!
      console.log(`UNEXPECTED_HTTP: ${status} ${url}`);
      badResponses.push(`${status} ${url}`);
    }
  });
  page.on("request", (req) => {
    if (req.url().includes("/workload-summary")) {
      summaryCallsDuringList.push(req.url());
    }
  });

  // 1. Register Principal & School
  const uniq = Date.now().toString().slice(-6);
  const email = `principal.${uniq}@vidyamandir.example.edu`;
  const password = "VidyaMandirPassword!2026";
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto(`${BASE_URL}/register`);
  await page.waitForLoadState("networkidle");
  await page.getByLabel(/School name/i).fill("Vidya Mandir High School");
  await page.getByLabel(/Principal full name/i).fill("Dr. Meera Deshmukh");
  await page.getByLabel(/Work email/i).fill(email);
  await page.getByLabel(/^Password/i).fill(password);
  await page.getByRole("button", { name: /Create school workspace/i }).click();
  await expect(page).toHaveURL(/\/app\/dashboard/);

  // 2. Principal Onboarding: Teaching Enabled (2/7) + Create & Activate Year
  await expect(page.getByText(/Will you teach classes this academic year\?/i)).toBeVisible();
  await page.getByRole("button", { name: /Yes, I will teach/i }).click();
  await page.getByLabel(/Max daily periods/i).fill("2");
  await page.getByLabel(/Max weekly periods/i).fill("7");
  await page.getByRole("button", { name: /Create & activate academic year/i }).click();
  await expect(page.getByText(/Academic year ready:/i)).toBeVisible();
  await page.getByRole("button", { name: /Save principal preference/i }).click();
  await expect(page.getByText(/Principal profile saved|Teaching enabled/i).first()).toBeVisible();

  // 3. School Settings: update profile + settings + add Term 1
  await page.locator('nav[aria-label="Workspace navigation"]').getByRole("link", { name: /^School settings$/i }).click();
  await expect(page).toHaveURL(/\/app\/school-settings/);
  await page.waitForLoadState("networkidle");
  await page.getByLabel(/Contact email/i).fill("office@vidyamandir.example.edu");
  await page.getByLabel(/Contact phone/i).fill("+91 22 2555 0101");
  await page.getByLabel(/Address/i).fill("42 Shivaji Park Road, Mumbai");
  await page.getByRole("button", { name: /^Save profile$/i }).click();
  await expect(page.getByText(/School profile saved/i)).toBeVisible();

  await page.getByLabel(/Unused class slot policy/i).selectOption("PREFER_END_OF_DAY");
  await page.getByLabel(/Default max consecutive periods/i).fill("4");
  await page.getByRole("button", { name: /Save scheduling settings/i }).click();
  await expect(page.getByText(/Scheduling settings saved/i)).toBeVisible();

  await page.getByRole("button", { name: /Add term/i }).click();
  await page.getByLabel(/Term name/i).fill("Term 1");
  await page.getByRole("dialog").getByRole("button", { name: /^Add term$/i }).click();
  await expect(page.getByText("Term 1").first()).toBeVisible();
  await page.screenshot({ path: shot("01-school-settings-light.png"), fullPage: true });
  await runAxe(page, "SCHOOL_SETTINGS_LIGHT");

  // 4. Dynamic Calendar: Mon-Thu=9, Fri=5, Sat=9, Sun=closed (50 weekly!)
  await page.locator('nav[aria-label="Workspace navigation"]').getByRole("link", { name: /^Calendar$/i }).click();
  await expect(page).toHaveURL(/\/app\/calendar/);
  await expect(page.getByText(/cal-r0/i)).toBeVisible();
  await page.getByRole("button", { name: /Quick setup/i }).click();
  await page.getByRole("button", { name: /Generate draft/i }).click();
  await expect(page.getByText("50", { exact: true }).first()).toBeVisible();
  await page.getByRole("button", { name: /Save calendar/i }).first().click();
  await expect(page.getByText(/Academic calendar saved/i).first()).toBeVisible();
  await page.screenshot({ path: shot("02-calendar-light.png"), fullPage: true });
  await runAxe(page, "CALENDAR_LIGHT");

  // Verify copy-day works cleanly (copy Mon layout to Tue without duplicate slot IDs)
  await page.getByRole("button", { name: /Copy day to/i }).click();
  await page.getByRole("dialog").getByRole("button", { name: /^Tue$/i }).click();
  await page.getByRole("button", { name: /Apply copy/i }).click();
  await expect(page.getByText(/Copied Monday layout/i).first()).toBeVisible();
  await page.getByRole("button", { name: /Save calendar/i }).first().click();
  await expect(page.getByText(/Academic calendar saved/i).first()).toBeVisible();

  // 5. Two-tab Stale ETag (412) conflict preserving draft!
  const tabB = await context.newPage();
  await tabB.goto(`${BASE_URL}/app/calendar`);
  await tabB.waitForLoadState("networkidle");
  // Tab A edits Mon P1 label and saves (bumps calendar ETag!)
  const slot1A = page.getByLabel("Slot 1 label");
  await slot1A.fill("Period 1A");
  await page.getByRole("button", { name: /Save calendar/i }).first().click();
  await expect(page.getByText(/Academic calendar saved/i).first()).toBeVisible();
  // Tab B (stale ETag!) edits Mon P1 label and tries to save -> expects 412 AND draft kept!
  const slot1B = tabB.getByLabel("Slot 1 label");
  await slot1B.fill("Period 1B Draft");
  await tabB.getByRole("button", { name: /Save calendar/i }).first().click();
  await expect(tabB.getByText(/Calendar changed in another tab/i).first()).toBeVisible();
  await expect(slot1B).toHaveValue("Period 1B Draft");
  await tabB.close();
  // Restore clean P1 label on Tab A
  await slot1A.fill("P1");
  await page.getByRole("button", { name: /Save calendar/i }).first().click();
  await expect(page.getByText(/Academic calendar saved/i).first()).toBeVisible();

  // 6. Add Teachers: Single + Multi-row (duplicate code detection + create PT & Visiting)
  await page.locator('nav[aria-label="Workspace navigation"]').getByRole("link", { name: /^Teachers$/i }).click();
  await expect(page).toHaveURL(/\/app\/teachers/);
  await page.waitForLoadState("networkidle");
  await page.getByRole("link", { name: /Add teachers/i }).first().click();
  await expect(page).toHaveURL(/\/app\/teachers\/new/);

  // Single create: Full-Time teacher
  await page.getByLabel(/Display name/i).fill("Prof. Rajesh Sharma");
  await page.getByLabel(/Teacher code/i).fill("T-FT-01");
  await page.getByLabel(/Employment type/i).selectOption("FULL_TIME");
  await page.getByRole("button", { name: /Save & add another/i }).click();
  await expect(page.getByText(/Prof\. Rajesh Sharma added/i)).toBeVisible();

  // Multi-row entry: duplicate code check -> fix -> save PT & Visiting
  await page.getByRole("button", { name: /Multi-row entry/i }).click();
  await page.getByLabel("Row 1 name").fill("Smt. Priya Nair");
  await page.getByLabel("Row 1 code").fill("DUP-01");
  await page.getByLabel("Row 1 employment type").selectOption("PART_TIME");
  await page.getByLabel("Row 2 name").fill("Mr. Kabir Patel");
  await page.getByLabel("Row 2 code").fill("DUP-01");
  await page.getByLabel("Row 2 employment type").selectOption("VISITING");
  await expect(page.getByText(/Duplicate teacher code\(s\) in draft/i)).toBeVisible();
  await expect(page.getByRole("button", { name: /^Create teachers$/i })).toBeDisabled();

  // Fix duplicate codes
  await page.getByLabel("Row 1 code").fill("T-PT-01");
  await page.getByLabel("Row 2 code").fill("T-VS-01");
  await page.getByRole("button", { name: /^Create teachers$/i }).click();
  await expect(page.getByText(/2 created/i)).toBeVisible();
  await page.screenshot({ path: shot("03-teacher-create-bulk.png"), fullPage: true });
  await runAxe(page, "TEACHER_CREATE_LIGHT");

  // 7. Teacher Directory: verify zero N+1 workload-summary calls!
  summaryCallsDuringList.length = 0;
  await page.getByRole("link", { name: /Back to teachers/i }).click();
  await expect(page).toHaveURL(/\/app\/teachers$/);
  await page.waitForLoadState("networkidle");
  await expect(page.locator("table").getByText("Prof. Rajesh Sharma")).toBeVisible();
  await expect(page.locator("table").getByText("Smt. Priya Nair")).toBeVisible();
  await expect(page.locator("table").getByText("Mr. Kabir Patel")).toBeVisible();
  console.log(`N_PLUS_ONE_SUMMARY_CALLS_ON_DIR=${summaryCallsDuringList.length}`);
  expect(summaryCallsDuringList.length).toBe(0);
  await page.screenshot({ path: shot("04-teacher-directory-light.png"), fullPage: true });
  await runAxe(page, "TEACHER_DIR_LIGHT");

  // 8. Full-Time Teacher Workload Policy (33/6/minFreeDay=1) + Block Saturday -> Effective Cap = 28!
  await page.locator("table").getByRole("link", { name: "Prof. Rajesh Sharma" }).click();
  await expect(page).toHaveURL(/\/app\/teachers\/[0-9a-f-]+$/);
  await page.waitForLoadState("networkidle");
  const fullTimeTeacherUrl = page.url();
  const fullTimeTeacherId = fullTimeTeacherUrl.split("/").pop()!;

  await page.getByRole("tab", { name: /Workload policy/i }).click();
  await page.getByLabel(/Max daily periods/i).fill("6");
  await page.getByLabel(/Max weekly periods/i).fill("33");
  await page.getByLabel(/Min free periods \/ day/i).fill("1");
  await page.getByRole("button", { name: /Save workload policy/i }).click();
  await expect(page.getByText(/Workload policy saved/i).first()).toBeVisible();
  await page.screenshot({ path: shot("05-teacher-workload-light.png"), fullPage: true });

  // Availability: block Saturday whole day + mark Mon P1 preferred
  await page.getByRole("tab", { name: /Availability/i }).click();
  await page.getByLabel("Saturday whole-day restriction").selectOption("UNAVAILABLE");
  // Click Mon P1 button (first teaching slot inside Monday column)
  await page.getByLabel("Monday whole-day restriction").locator("xpath=ancestor::div[2]").getByRole("button").first().click();
  await page.getByRole("button", { name: /^Preferred$/i }).click();
  await page.getByRole("button", { name: /Save availability/i }).first().click();
  await expect(page.getByText(/Availability saved/i).first()).toBeVisible();
  await page.screenshot({ path: shot("06-teacher-availability-light.png"), fullPage: true });
  await runAxe(page, "TEACHER_AVAIL_LIGHT");

  // Return to Workload tab -> MUST show authoritative backend effective cap = 28!
  // Math: Mon-Thu min(6, 9-1)=6 => 24; Fri min(6, 5-1)=4; Sat=0 => 24+4=28!
  await page.getByRole("tab", { name: /Workload policy/i }).click();
  await expect(page.getByTestId("effective-weekly-cap")).toHaveText("28");
  console.log("VERIFIED_EFFECTIVE_CAP=28");

  // 9. General tab: Edit name, Deactivate & Reactivate preserving UUID!
  await page.getByRole("tab", { name: /General/i }).click();
  await page.getByLabel(/Display name/i).fill("Prof. Rajesh K. Sharma");
  await page.getByRole("button", { name: /Save profile/i }).click();
  await expect(page.getByText(/Teacher profile updated/i)).toBeVisible();
  await page.getByRole("button", { name: /Deactivate/i }).click();
  await expect(page.getByText("Inactive", { exact: true }).first()).toBeVisible();
  await page.getByRole("button", { name: /Reactivate/i }).click();
  await expect(page.getByText("Active", { exact: true }).first()).toBeVisible();
  expect(page.url()).toContain(fullTimeTeacherId);

  // 10. Principal unified profile: mark Mon P1 as ADMIN_FREE_REQUIRED
  await page.goto(`${BASE_URL}/app/teachers/principal`);
  await page.waitForLoadState("networkidle");
  await page.getByRole("tab", { name: /Availability/i }).click();
  await page.getByLabel("Monday whole-day restriction").locator("xpath=ancestor::div[2]").getByRole("button").first().click();
  await page.getByRole("button", { name: /^Admin free$/i }).click();
  await page.getByRole("button", { name: /Save availability/i }).first().click();
  await expect(page.getByText(/Availability saved/i).first()).toBeVisible();
  await page.screenshot({ path: shot("07-principal-profile-light.png"), fullPage: true });

  // 11. Responsive Overflow Matrix (360, 390, 768, 1366, 1920) x Light & Dark
  const overflowFailures: string[] = [];
  const routes = ["/app/school-settings", "/app/calendar", "/app/teachers", "/app/teachers/new", `/app/teachers/${fullTimeTeacherId}`];
  for (const vp of [
    { name: "360x800", width: 360, height: 800 },
    { name: "390x844", width: 390, height: 844 },
    { name: "768x1024", width: 768, height: 1024 },
    { name: "1366x768", width: 1366, height: 768 },
    { name: "1920x1080", width: 1920, height: 1080 },
  ]) {
    await page.setViewportSize({ width: vp.width, height: vp.height });
    for (const theme of ["light", "dark"] as const) {
      await setTheme(page, theme);
      for (const route of routes) {
        await page.goto(`${BASE_URL}${route}`);
        await page.waitForLoadState("networkidle");
        await page.waitForTimeout(120);
        const dims = await page.evaluate(() => ({
          scrollWidth: document.documentElement.scrollWidth,
          innerWidth: window.innerWidth,
        }));
        if (dims.scrollWidth > dims.innerWidth) {
          overflowFailures.push(`${vp.name} ${theme} ${route}: ${dims.scrollWidth}>${dims.innerWidth}`);
        }
      }
    }
  }
  await setTheme(page, "dark");
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto(`${BASE_URL}/app/calendar`);
  await page.waitForLoadState("networkidle");
  await page.screenshot({ path: shot("08-calendar-dark.png") });
  await page.setViewportSize({ width: 390, height: 844 });
  await setTheme(page, "light");
  await page.goto(`${BASE_URL}/app/calendar`);
  await page.waitForLoadState("networkidle");
  await page.screenshot({ path: shot("09-calendar-mobile.png") });

  // 12. 44-Teacher Synthetic Fixture (separate school!) for pagination, search, filters & perf
  await page.setViewportSize({ width: 1440, height: 900 });
  const scaleEmail = `scale.${uniq}@ref44.example.edu`;
  const scaleCtx = await context.browser()!.newContext();
  const sPage = await scaleCtx.newPage();
  await sPage.goto(`${BASE_URL}/register`);
  await sPage.getByLabel(/School name/i).fill("Reference 44 High School");
  await sPage.getByLabel(/Principal full name/i).fill("Principal Ref44");
  await sPage.getByLabel(/Work email/i).fill(scaleEmail);
  await sPage.getByLabel(/^Password/i).fill(password);
  await sPage.getByRole("button", { name: /Create school workspace/i }).click();
  await expect(sPage).toHaveURL(/\/app\/dashboard/);

  // Create 44 teachers via authenticated fetch inside browser session (real backend, real CSRF!)
  const created44 = await sPage.evaluate(async () => {
    const csrfMatch = document.cookie.match(/XSRF-TOKEN=([^;]+)/);
    const csrf = csrfMatch ? decodeURIComponent(csrfMatch[1]) : "";
    let ok = 0;
    for (let i = 1; i <= 44; i++) {
      const emp = i <= 38 ? "FULL_TIME" : i <= 42 ? "PART_TIME" : "VISITING";
      const res = await fetch("/api/v1/teachers", {
        method: "POST",
        headers: { "Content-Type": "application/json", "X-XSRF-TOKEN": csrf },
        credentials: "include",
        body: JSON.stringify({
          displayName: `Faculty Member ${String(i).padStart(2, "0")}`,
          teacherCode: `REF-${String(i).padStart(2, "0")}`,
          employmentType: emp,
        }),
      });
      if (res.ok) ok++;
    }
    return ok;
  });
  expect(created44).toBe(44);
  await sPage.goto(`${BASE_URL}/app/teachers`);
  await sPage.waitForLoadState("networkidle");
  await expect(sPage.getByText(/Page 1 of 3 \(44 teachers\)/i)).toBeVisible();
  await sPage.screenshot({ path: shot("10-scale-44-teachers.png") });
  await sPage.getByRole("button", { name: /^Next$/i }).click();
  await expect(sPage.getByText(/Page 2 of 3/i)).toBeVisible();
  await sPage.getByLabel("Filter by employment type").selectOption("VISITING");
  await expect(sPage.locator("table").getByText("Faculty Member 43")).toBeVisible();
  await sPage.getByLabel("Search teachers").fill("REF-44");
  await expect(sPage.locator("table").getByText("Faculty Member 44")).toBeVisible();
  await scaleCtx.close();

  // Save credentials & teacher ID for post-restart persistence test!
  fs.writeFileSync(STATE_FILE, JSON.stringify({ email, password, fullTimeTeacherId }));

  // Verify logout & login roundtrip
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto(`${BASE_URL}/app/dashboard`);
  await page.getByRole("button", { name: /Sign out/i }).click();
  await expect(page).toHaveURL(`${BASE_URL}/`);

  console.log(`OVERFLOW_FAILURES=${JSON.stringify(overflowFailures)}`);
  console.log(`CONSOLE_ERRORS=${JSON.stringify(consoleErrors)}`);
  console.log(`BAD_RESPONSES=${JSON.stringify(badResponses)}`);

  expect(overflowFailures, "Zero horizontal overflow across 50 responsive checks").toEqual([]);
  expect(badResponses, "Zero unexpected HTTP >= 400").toEqual([]);
});
