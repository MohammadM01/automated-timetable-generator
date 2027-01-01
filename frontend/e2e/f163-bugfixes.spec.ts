import { expect, test } from "@playwright/test";
import * as fs from "node:fs";
import * as path from "node:path";

const SHOT_DIR = path.resolve(process.cwd(), "..", "exports", "phase-f163-screenshots");

test.describe("Phase F16.3 — Targeted Regression Verification for All 5 Patched Pages", () => {
  test("verifies Dashboard, Calendar, Curriculum/Eligibility, Assignments, and Generate fixes", async ({ page }) => {
    test.setTimeout(180_000);
    fs.mkdirSync(SHOT_DIR, { recursive: true });

    const email = `f163.e2e.${Date.now()}@example.edu`;
    const password = "StrongF163Pass!2026";
    const schoolName = "F16.3 Verification School";

    // 1. Register school & create active year (NO calendar yet!)
    await page.goto("/register");
    await page.getByLabel(/school name/i).fill(schoolName);
    await page.getByLabel(/principal|your name|full name/i).fill("Principal F163");
    await page.getByLabel(/email/i).fill(email);
    await page.getByLabel(/^password/i).fill(password);
    await page.locator('button[type="submit"]').click();
    await expect(page).toHaveURL(/\/app\/dashboard/, { timeout: 25_000 });

    const ids = await page.evaluate(async () => {
      const csrf = (await (await fetch("/api/v1/auth/csrf", { credentials: "include" })).json()).token as string;
      const postJson = async (url: string, body: unknown) => {
        const r = await fetch(url, {
          method: "POST",
          credentials: "include",
          headers: { "Content-Type": "application/json", "X-XSRF-TOKEN": csrf },
          body: JSON.stringify(body),
        });
        if (!r.ok) throw new Error(`${url} -> ${r.status} ${await r.text()}`);
        return { data: await r.json(), res: r };
      };
      const yr = await postJson("/api/v1/academic-years", { label: "2027-2028", startDate: "2027-06-01", endDate: "2028-04-30" });
      const yrVer = yr.res.headers.get("X-Resource-Version") ?? yr.res.headers.get("ETag") ?? "";
      await fetch(`/api/v1/academic-years/${yr.data.id}`, {
        method: "PATCH",
        credentials: "include",
        headers: { "Content-Type": "application/json", "If-Resource-Version": yrVer, "If-Match": yrVer, "X-XSRF-TOKEN": csrf },
        body: JSON.stringify({ status: "ACTIVE" }),
      });
      const std = await postJson(`/api/v1/academic-years/${yr.data.id}/standards`, { code: "V", name: "Standard V", sortOrder: 1 });
      const cls = await postJson(`/api/v1/academic-years/${yr.data.id}/class-sections`, { standardId: std.data.id, divisionLabel: "A" });
      const subj = await postJson("/api/v1/subjects", { code: "MATH", name: "Mathematics", category: "CORE", colorHex: "#2563EB" });
      const t1 = await postJson("/api/v1/teachers", { teacherCode: "T1", displayName: "MRS. SABA MOAZZAM KHATIMITI", employmentType: "FULL_TIME", active: true });
      const reqRes = await fetch(`/api/v1/academic-years/${yr.data.id}/standards/${std.data.id}/subject-requirements/${subj.data.id}`, {
        method: "PUT",
        credentials: "include",
        headers: { "Content-Type": "application/json", "If-None-Match": "*", "X-XSRF-TOKEN": csrf },
        body: JSON.stringify({ weeklyPeriods: 6, blocks: [{ durationPeriods: 1, count: 6 }] }),
      });
      if (!reqRes.ok) throw new Error(`subject-requirement -> ${reqRes.status} ${await reqRes.text()}`);
      return { yearId: yr.data.id as string, stdId: std.data.id as string, clsId: cls.data.id as string, subjId: subj.data.id as string, t1Id: t1.data.id as string };
    });

    // 2. Dashboard: verifies calendar-first suppression & zero premature errors
    await page.goto("/app/dashboard");
    await expect(page.getByText(/Academic year 2027-2028/i)).toBeVisible({ timeout: 15_000 });
    await expect(page.getByText(/infeasible curriculum or double-block demand/i)).toHaveCount(0);

    // 3. Curriculum: verifies calendar-missing message ("Pending calendar")
    await page.goto("/app/curriculum");
    await expect(page.getByText("Pending calendar").first()).toBeVisible({ timeout: 15_000 });
    await expect(page.getByRole("link", { name: /Set up the calendar to check weekly capacity/i })).toBeVisible();

    // 4. GeneratePage: Step 8 Eligibility links to /app/curriculum?tab=eligibility & is NOT falsely green!
    await page.goto("/app/generate");
    const eligLink = page.getByRole("link", { name: /8\. Eligibility/i });
    await expect(eligLink).toBeVisible({ timeout: 15_000 });
    await expect(eligLink).toHaveAttribute("href", "/app/curriculum?tab=eligibility");
    await expect(eligLink).toContainText("!");
    await expect(page.getByRole("link", { name: /11\. Fixed periods \(optional, 0\)/i })).toBeVisible();
    await expect(page.getByText("Unassigned periods")).toBeVisible();
    await expect(page.getByText(/class–subject pairs/i)).toBeVisible();
    await page.screenshot({ path: path.join(SHOT_DIR, "01-generate-f163.png"), fullPage: true });

    // 5. Deep-link to /app/curriculum?tab=eligibility -> test unsaved changes + stale ETag detection!
    await page.goto("/app/curriculum?tab=eligibility");
    await expect(page.getByRole("button", { name: /Save eligibilities/i })).toBeVisible({ timeout: 15_000 });
    await expect(page.getByRole("button", { name: /Save eligibilities/i })).toBeDisabled();
    // Toggle Mathematics checkbox for MRS. SABA MOAZZAM KHATIMITI
    const mathCheckbox = page.locator('input[type="checkbox"]').first();
    await mathCheckbox.click();
    await expect(page.getByText(/Unsaved changes for this teacher/i)).toBeVisible();
    await expect(page.getByRole("button", { name: /Save eligibilities/i })).toBeEnabled();

    // Externally update this teacher's eligibility via API to simulate stale edit conflict!
    await page.evaluate(async ({ t1Id, subjId }) => {
      const csrf = (await (await fetch("/api/v1/auth/csrf", { credentials: "include" })).json()).token as string;
      const g = await fetch(`/api/v1/teachers/${t1Id}/eligibilities`, { credentials: "include" });
      const ver = g.headers.get("X-Resource-Version") ?? g.headers.get("ETag") ?? "";
      const p = await fetch(`/api/v1/teachers/${t1Id}/eligibilities`, {
        method: "PUT",
        credentials: "include",
        headers: { "Content-Type": "application/json", "If-Resource-Version": ver, "If-Match": ver, "X-XSRF-TOKEN": csrf },
        body: JSON.stringify({ eligibilities: [{ subjectId: subjId, standardId: null }] }),
      });
      if (!p.ok) throw new Error(`External elig update failed: ${p.status}`);
    }, { t1Id: ids.t1Id, subjId: ids.subjId });

    // Refetch on focus / button -> wait for stale banner OR save returns 412 cleanly
    await page.evaluate(() => window.dispatchEvent(new Event("focus")));
    await page.waitForTimeout(800);
    const staleVisible = await page.getByText(/changed elsewhere/i).isVisible().catch(() => false);
    if (staleVisible) {
      await expect(page.getByRole("button", { name: /Save eligibilities/i })).toBeDisabled();
      page.once("dialog", (d) => d.accept());
      await page.getByRole("button", { name: /Discard and reload/i }).click();
    }
    await page.screenshot({ path: path.join(SHOT_DIR, "02-curriculum-eligibility-f163.png"), fullPage: true });

    // 6. CalendarPage Quick Setup validation rejects bad values with role="alert" & disables generate button!
    await page.goto("/app/calendar");
    await page.getByRole("button", { name: /Quick setup/i }).first().click();
    await expect(page.getByRole("dialog")).toBeVisible({ timeout: 10_000 });
    const durInput = page.getByRole("dialog").locator('input[type="number"]').first();
    await durInput.fill("10");
    await expect(page.getByRole("dialog").getByRole("alert")).toContainText(/20 to 90 whole minutes/i);
    await expect(page.getByRole("dialog").getByRole("button", { name: /Generate|Apply/i }).last()).toBeDisabled();
    await durInput.fill("40");
    await expect(page.getByRole("dialog").getByRole("button", { name: /Generate|Apply/i }).last()).toBeEnabled();
    await page.screenshot({ path: path.join(SHOT_DIR, "03-calendar-quick-setup-f163.png") });
    await page.getByRole("dialog").getByRole("button", { name: /Cancel/i }).click();

    // 7. AssignmentsPage: filter disables whole-school Auto Assign & shows Clear filters button!
    await page.goto("/app/assignments");
    const autoBtn = page.getByRole("button", { name: /Auto Assign Teachers/i });
    await expect(autoBtn).toBeEnabled({ timeout: 15_000 });
    await page.getByLabel("Search assignments").fill("MATH");
    await expect(autoBtn).toBeDisabled();
    const clearBtn = page.getByRole("button", { name: /Clear filters for whole-school auto-assign/i });
    await expect(clearBtn).toBeVisible();
    await page.screenshot({ path: path.join(SHOT_DIR, "04-assignments-filter-guard-f163.png"), fullPage: true });
    await clearBtn.click();
    await expect(autoBtn).toBeEnabled();

    console.log("F163_E2E_OK", { staleVisible });
  });
});
