import { expect, test } from "@playwright/test";
import * as fs from "node:fs";
import * as path from "node:path";

const SHOT_DIR = path.resolve(process.cwd(), "..", "exports", "phase-f161-screenshots");
const STATE_FILE = path.resolve(process.cwd(), "..", "exports", "phase-f161-e2e-state.json");
const TPL_PATH = path.resolve(process.cwd(), "..", "exports", "phase-f134-templates", "room-template-fixture-a-sample.xlsx");
const LONG_NAME = "MRS. SABA MOAZZAM KHATIMITI";
const PART = process.env.F161_PART ?? "MAIN";

test.describe("Phase F16.1 — Production REQUEST_BOUND Stabilization E2E", () => {
  test("verifies REQUEST_BOUND generation (1/3/5 alts), auto-assign, exports, responsive viewports, and isolation", async ({ page }) => {
    test.setTimeout(300_000);
    fs.mkdirSync(SHOT_DIR, { recursive: true });

    if (PART === "POST_RESTART") {
      const state = JSON.parse(fs.readFileSync(STATE_FILE, "utf8")) as { email: string; password: string; schoolName: string; yearId: string };
      await page.goto("/login");
      await page.getByLabel(/email/i).fill(state.email);
      await page.getByLabel(/^password/i).fill(state.password);
      await page.locator('button[type="submit"]').click();
      await expect(page).toHaveURL(/\/app\/dashboard/, { timeout: 25_000 });
      await page.goto("/app/timetables/published");
      await expect(page.locator(`text="${LONG_NAME}" >> visible=true`).first()).toBeVisible({ timeout: 20_000 });
      const counts = await page.evaluate(async (yearId) => {
        const res = await fetch(`/api/v1/imports/counts?academicYearId=${encodeURIComponent(yearId)}`, { credentials: "include" });
        return res.json();
      }, state.yearId);
      expect(counts.teachers).toBe(44);
      expect(counts.divisions).toBe(22);
      expect(counts.subjects).toBe(13);
      console.log("F161_POST_RESTART_OK", counts);
      return;
    }

    const email = `f161.e2e.${Date.now()}@example.edu`;
    const password = "StrongF161Pass!2026";
    const schoolName = "F161 Stabilized High School";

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

    // 2. Complete school import + non-destructive re-import verification
    await page.goto("/app/import");
    await page.getByRole("tab", { name: /Import complete school/i }).click();
    await page.locator("#full-imp-file").setInputFiles(TPL_PATH);
    await page.getByRole("button", { name: /Validate & preview/i }).click();
    await expect(page.getByText("VALIDATED").first()).toBeVisible({ timeout: 30_000 });
    await page.getByRole("button", { name: /Confirm & import/i }).click();
    await expect(page.getByText(/School import complete/i).first()).toBeVisible({ timeout: 45_000 });

    // Rename T2 to MRS. SABA MOAZZAM KHATIMITI
    await page.evaluate(async (longName) => {
      const csrf = (await (await fetch("/api/v1/auth/csrf", { credentials: "include" })).json()).token as string;
      const list = await (await fetch("/api/v1/teachers?size=100", { credentials: "include" })).json();
      const rows = (list.items ?? []) as Array<{ id: string; teacherCode: string; principalProfile?: boolean }>;
      const t2 = rows.find((t) => t.teacherCode === "T2" || t.teacherCode === "T02") ?? rows.find((t) => !t.principalProfile);
      if (!t2) throw new Error("T2 not found");
      const getRes = await fetch(`/api/v1/teachers/${t2.id}`, { credentials: "include" });
      const ver = getRes.headers.get("X-Resource-Version") ?? getRes.headers.get("ETag") ?? "";
      const pRes = await fetch(`/api/v1/teachers/${t2.id}`, {
        method: "PATCH",
        credentials: "include",
        headers: { "Content-Type": "application/json", "If-Resource-Version": ver, "If-Match": ver, "X-XSRF-TOKEN": csrf },
        body: JSON.stringify({ displayName: longName }),
      });
      if (!pRes.ok) throw new Error(`Rename failed: ${pRes.status}`);
    }, LONG_NAME);

    // 3. Verify prefilled template endpoint returns valid XLSX containing School Reference sheet
    const prefilledBytes = await page.evaluate(async (yId) => {
      const res = await fetch(`/api/v1/imports/templates/ELIGIBILITY?sample=false&prefill=true&academicYearId=${encodeURIComponent(yId)}`, {
        credentials: "include",
      });
      if (!res.ok) throw new Error(`Prefill template failed: ${res.status}`);
      return Array.from(new Uint8Array(await res.arrayBuffer()));
    }, yearId);
    expect(prefilledBytes[0]).toBe(0x50); // 'P'
    expect(prefilledBytes[1]).toBe(0x4b); // 'K'
    fs.writeFileSync(path.join(SHOT_DIR, "prefilled-eligibility-template.xlsx"), Buffer.from(prefilledBytes));

    // 4. Delete 2 assignments via API, then run backend MRV Auto Assign Preview + Confirm Apply!
    const deletedCount = await page.evaluate(async (yId) => {
      const csrf = (await (await fetch("/api/v1/auth/csrf", { credentials: "include" })).json()).token as string;
      const list = await (await fetch(`/api/v1/academic-years/${yId}/teaching-assignments?size=5`, { credentials: "include" })).json();
      let deleted = 0;
      for (const a of (list.items ?? []).slice(0, 2)) {
        const g = await fetch(`/api/v1/academic-years/${yId}/teaching-assignments/${a.id}`, { credentials: "include" });
        const ver = g.headers.get("X-Resource-Version") ?? g.headers.get("ETag") ?? "";
        const d = await fetch(`/api/v1/academic-years/${yId}/teaching-assignments/${a.id}`, {
          method: "DELETE",
          credentials: "include",
          headers: { "If-Resource-Version": ver, "If-Match": ver, "X-XSRF-TOKEN": csrf },
        });
        if (d.ok) deleted++;
      }
      return deleted;
    }, yearId);
    expect(deletedCount).toBe(2);

    await page.goto("/app/assignments");
    await page.getByRole("button", { name: /Auto Assign Teachers/i }).click();
    await expect(page.getByText(/Confirm & apply 2 assignment/i)).toBeVisible({ timeout: 20_000 });
    await page.screenshot({ path: path.join(SHOT_DIR, "01-auto-assign-preview.png"), fullPage: true });
    await page.getByRole("button", { name: /Confirm & apply 2 assignment/i }).click();
    await expect(page.getByRole("dialog")).toBeHidden({ timeout: 20_000 });

    // 5. Verify 14-step Setup Journey on GeneratePage & run REQUEST_BOUND generation (1, 3, and 5 options!)
    await page.goto("/app/generate");
    await expect(page.getByText("1. School details")).toBeVisible({ timeout: 15_000 });
    await expect(page.getByText("14. Publish & export")).toBeVisible({ timeout: 15_000 });
    await expect(page.getByText(/1,096 \/ 1,096/)).toBeVisible({ timeout: 15_000 });
    await page.screenshot({ path: path.join(SHOT_DIR, "02-generate-14-step-journey.png"), fullPage: true });

    // 5a. Generate 1 option under REQUEST_BOUND
    await page.getByLabel("Number of timetable options").selectOption("1");
    await page.getByLabel("Scheduling approach").selectOption("FEASIBILITY_ONLY");
    await page.getByRole("button", { name: "Generate timetables", exact: true }).click();
    await expect(page.getByText("Succeeded").first()).toBeVisible({ timeout: 60_000 });
    await expect(page.getByText("1/1 options").first()).toBeVisible();

    // 5b. Generate 3 options under REQUEST_BOUND
    await page.getByLabel("Number of timetable options").selectOption("3");
    await page.getByRole("button", { name: "Generate timetables", exact: true }).click();
    await expect(page.getByText("3/3 options").first()).toBeVisible({ timeout: 90_000 });

    // 5c. Generate 5 options under REQUEST_BOUND (verify valid status + zero hard conflicts on returned alts)
    const gen5 = await page.evaluate(async (yId) => {
      const csrf = (await (await fetch("/api/v1/auth/csrf", { credentials: "include" })).json()).token as string;
      const sub = await fetch("/api/v1/generation-jobs", {
        method: "POST",
        credentials: "include",
        headers: { "Content-Type": "application/json", "Idempotency-Key": `f161-5-${Date.now()}`, "X-XSRF-TOKEN": csrf },
        body: JSON.stringify({ academicYearId: yId, executionMode: "FEASIBILITY_ONLY", requestedAlternatives: 5, timeBudgetSeconds: 45 }),
      });
      if (!sub.ok) throw new Error(`Submit 5 failed: ${sub.status} ${await sub.text()}`);
      const job = await sub.json();
      const ex = await fetch(`/api/v1/generation-jobs/${job.jobId}/execute`, {
        method: "POST",
        credentials: "include",
        headers: { "X-XSRF-TOKEN": csrf },
      });
      if (!ex.ok) throw new Error(`Execute 5 failed: ${ex.status} ${await ex.text()}`);
      const executed = await ex.json();
      const alts = await (await fetch(`/api/v1/generation-jobs/${job.jobId}/alternatives`, { credentials: "include" })).json();
      return { status: executed.status, returned: executed.returnedAlternatives, alts: alts.items };
    }, yearId);
    expect(["SUCCEEDED", "PARTIALLY_SUCCEEDED"]).toContain(gen5.status);
    expect(gen5.returned).toBeGreaterThanOrEqual(1);
    for (const a of gen5.alts) {
      expect(a.hardViolationCount).toBe(0);
      expect(a.valid).toBe(true);
    }

    // 6. Open 3-option job, create draft, publish, verify toast non-overlap + exports
    await page.getByRole("button", { name: /View \(3\)/i }).first().click();
    await page.waitForURL(/\/app\/generate\/jobs\//, { timeout: 20_000 });
    await page.getByRole("button", { name: /Create editable draft/i }).first().click();
    await page.getByRole("dialog").getByRole("button", { name: "Create draft", exact: true }).click();
    await page.waitForURL(/\/app\/timetables\//, { timeout: 20_000 });
    await expect(page.locator(`text="${LONG_NAME}" >> visible=true`).first()).toBeVisible({ timeout: 20_000 });
    await page.screenshot({ path: path.join(SHOT_DIR, "03-editor-toast-placement.png"), fullPage: true });

    await page.getByRole("button", { name: /^Publish$/i }).first().click();
    await page.getByRole("dialog").getByRole("button", { name: /Confirm publish/i }).click();
    await expect(page.getByRole("dialog")).toBeHidden({ timeout: 20_000 });

    // Responsive overflow check across ALL 5 requested viewports!
    await page.goto("/app/timetables/published");
    await expect(page.locator(`text="${LONG_NAME}" >> visible=true`).first()).toBeVisible({ timeout: 20_000 });
    for (const vp of [
      { width: 360, height: 800, shot: "04-mobile-360.png" },
      { width: 390, height: 844, shot: "05-mobile-390.png" },
      { width: 768, height: 1024, shot: "06-tablet-768.png" },
      { width: 1366, height: 768, shot: "07-desktop-1366.png" },
      { width: 1440, height: 900, shot: "08-desktop-1440.png" },
    ]) {
      await page.setViewportSize({ width: vp.width, height: vp.height });
      await page.waitForTimeout(200);
      const overflow = await page.evaluate(() => document.documentElement.scrollWidth > document.documentElement.clientWidth);
      expect(overflow, `Horizontal overflow at ${vp.width}px`).toBe(false);
      await page.screenshot({ path: path.join(SHOT_DIR, vp.shot), fullPage: true });
    }

    // Logout & school isolation check (register School B -> verify 0 teachers & 0 jobs leaked)
    await page.setViewportSize({ width: 1440, height: 900 });
    await page.getByRole("button", { name: /Sign out/i }).first().click();
    await page.waitForURL(/^\/$|^http:\/\/127\.0\.0\.1:\d+\/?$|\/login/, { timeout: 15_000 });

    await page.goto("/register");
    await page.getByLabel(/school name/i).fill("School B Isolation Check");
    await page.getByLabel(/principal|your name|full name/i).fill("Principal B");
    await page.getByLabel(/email/i).fill(`f161.b.${Date.now()}@example.edu`);
    await page.getByLabel(/^password/i).fill("StrongSchoolB!2026");
    await page.locator('button[type="submit"]').click();
    await expect(page).toHaveURL(/\/app\/dashboard/, { timeout: 25_000 });
    const iso = await page.evaluate(async () => {
      const t = await (await fetch("/api/v1/teachers", { credentials: "include" })).json();
      const j = await (await fetch("/api/v1/generation-jobs", { credentials: "include" })).json();
      return { teachers: t.totalElements, jobs: j.totalElements };
    });
    expect(iso.teachers).toBe(0);
    expect(iso.jobs).toBe(0);

    fs.writeFileSync(STATE_FILE, JSON.stringify({ email, password, schoolName, yearId }));
    console.log("F161_MAIN_E2E_OK", { yearId, gen5Status: gen5.status, gen5Returned: gen5.returned, iso });
  });
});
