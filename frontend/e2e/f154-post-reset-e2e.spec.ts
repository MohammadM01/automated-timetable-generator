import { expect, test } from "@playwright/test";
import * as fs from "node:fs";
import * as path from "node:path";

const STATE_FILE = path.resolve(process.cwd(), "..", "exports", "phase-f154-e2e-state.json");
const TPL_PATH = path.resolve(process.cwd(), "..", "exports", "phase-f134-templates", "room-template-fixture-a-sample.xlsx");
const SHOT_DIR = path.resolve(process.cwd(), "..", "exports", "phase-f154-screenshots");
const PART = process.env.F154_PART ?? "PRE_RESET";

test.describe("Phase F15.4 — Complete 18-Step Post-Reset E2E Workflow", () => {
  test("executes assigned E2E phase with real backend restart", async ({ page }) => {
    test.setTimeout(180_000);
    fs.mkdirSync(SHOT_DIR, { recursive: true });

    if (PART === "PRE_RESET") {
      const email = `f154.e2e.${Date.now()}@example.edu`;
      const password = "StrongF154Pass!2026";
      const schoolName = "F154 Reset Verification School";

      // Step 1: Register & Login
      await page.goto("/register");
      await page.getByLabel(/school name/i).fill(schoolName);
      await page.getByLabel(/principal|your name|full name/i).fill("Principal F154");
      await page.getByLabel(/email/i).fill(email);
      await page.getByLabel(/^password/i).fill(password);
      await page.locator('button[type="submit"]').click();
      await expect(page).toHaveURL(/\/app\/dashboard/, { timeout: 25_000 });

      // Step 2: Populate school configuration (create year + import base 12 sheets + 4 room sheets)
      await page.evaluate(async () => {
        const csrf = (await (await fetch("/api/v1/auth/csrf", { credentials: "include" })).json()).token as string;
        const yrRes = await fetch("/api/v1/academic-years", {
          method: "POST",
          credentials: "include",
          headers: { "Content-Type": "application/json", "X-XSRF-TOKEN": csrf },
          body: JSON.stringify({ label: "2027-2028", startDate: "2027-06-01", endDate: "2028-04-30" }),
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

      await page.goto("/app/import");
      await page.locator("main select").first().selectOption("FULL_SCHOOL");
      await page.locator('input[type="file"]').setInputFiles(TPL_PATH);
      await page.getByRole("button", { name: /Validate & preview/i }).click();
      await expect(page.getByText("VALIDATED").first()).toBeVisible({ timeout: 30_000 });
      await page.getByRole("button", { name: /Confirm & import/i }).click();
      await expect(page.getByText(/Import complete/i)).toBeVisible({ timeout: 30_000 });

      // Step 3: Generate and publish initial timetable
      await page.goto("/app/generate");
      await expect(page.getByText(/Ready to generate/i).first()).toBeVisible({ timeout: 20_000 });
      await page.getByLabel("Number of timetable options").selectOption("1");
      await page.getByLabel("Scheduling approach").selectOption("FEASIBILITY_ONLY");
      await page.getByRole("button", { name: "Generate timetables", exact: true }).click();
      await expect(page.getByText("Succeeded").first()).toBeVisible({ timeout: 60_000 });
      await page.getByRole("button", { name: /View \(\d+\)/i }).first().click();
      await page.waitForURL(/\/app\/generate\/jobs\//, { timeout: 20_000 });
      await page.getByRole("button", { name: /Create editable draft/i }).first().click();
      await page.getByRole("dialog").getByRole("button", { name: "Create draft", exact: true }).click();
      await page.waitForURL(/\/app\/timetables\//, { timeout: 20_000 });
      await page.getByRole("button", { name: /^Publish/i }).first().click();
      const confirmPub = page.getByRole("button", { name: /Publish timetable|Confirm publish/i }).last();
      if (await confirmPub.isVisible({ timeout: 2_000 }).catch(() => false)) await confirmPub.click();
      await expect(page.getByText(/PUBLISHED/i).first()).toBeVisible({ timeout: 20_000 });

      // Step 4: Open Data management & verify populated counts
      await page.goto("/app/settings/data-management");
      await expect(page.getByRole("heading", { name: schoolName })).toBeVisible();
      await expect(page.getByText("44", { exact: true }).first()).toBeVisible();
      await page.screenshot({ path: path.join(SHOT_DIR, "01-populated-data-management.png"), fullPage: true });

      // Step 5: Preview full reset
      await page.getByRole("button", { name: /Reset all school data/i }).click();
      await expect(page.getByText(/Stage 1 of 2/i)).toBeVisible();
      await page.screenshot({ path: path.join(SHOT_DIR, "02-full-reset-preview.png") });

      // Step 6: Confirm using valid credentials
      await page.getByRole("button", { name: /Continue to confirmation/i }).click();
      await expect(page.getByText(/Stage 2 of 2/i)).toBeVisible();
      await page.getByLabel(/Current account password/i).fill(password);
      await page.getByLabel(/Type RESET/i).fill("RESET");
      await page.getByRole("dialog").getByRole("checkbox").check();
      await page.getByRole("dialog").getByRole("button", { name: /Reset all school data/i }).click();

      // Step 7: Verify clean dashboard
      await expect(page).toHaveURL(/\/app\/dashboard/, { timeout: 25_000 });
      await expect(page.getByRole("status").getByText(/Your school data has been reset successfully/i).first()).toBeVisible();
      await page.screenshot({ path: path.join(SHOT_DIR, "03-clean-dashboard-after-reset.png"), fullPage: true });

      // Step 8: Refresh browser & verify clean state persists
      await page.reload();
      await page.goto("/app/settings/data-management");
      const summaryBeforeLogout = await page.evaluate(async () =>
        (await fetch("/api/v1/data-management/summary", { credentials: "include" })).json()
      );
      expect(summaryBeforeLogout.teachersCount).toBe(0);
      expect(summaryBeforeLogout.classesCount).toBe(0);
      expect(summaryBeforeLogout.publishedVersionsCount).toBe(0);
      expect(summaryBeforeLogout.dataResetEpoch).toBe(1);

      // Step 9: Logout and login again
      await page.getByRole("button", { name: /Sign out/i }).first().click();
      await page.waitForURL(/^\/$|^http:\/\/127\.0\.0\.1:\d+\/?$|\/login/, { timeout: 15_000 });
      await page.goto("/login");
      await page.getByLabel(/email/i).fill(email);
      await page.getByLabel(/^password/i).fill(password);
      await page.locator('button[type="submit"]').click();
      await expect(page).toHaveURL(/\/app\/(dashboard|settings\/data-management)/, { timeout: 25_000 });

      fs.writeFileSync(STATE_FILE, JSON.stringify({ email, password, schoolName }));
      console.log("F154_PRE_RESET_OK", { email, teachersAfterReset: summaryBeforeLogout.teachersCount, epoch: summaryBeforeLogout.dataResetEpoch });
      return;
    }

    if (PART === "FINISH") {
      const state = JSON.parse(fs.readFileSync(STATE_FILE, "utf8").replace(/^\uFEFF/, "")) as { email: string; password: string; schoolName: string };
      await page.goto("/login");
      await page.getByLabel(/email/i).fill(state.email);
      await page.getByLabel(/^password/i).fill(state.password);
      await page.locator('button[type="submit"]').click();
      await expect(page).toHaveURL(/\/app\/(dashboard|settings\/data-management)/, { timeout: 25_000 });

      const reimportSummary = await page.evaluate(async () =>
        (await fetch("/api/v1/data-management/summary", { credentials: "include" })).json()
      );
      expect(reimportSummary.teachersCount).toBe(44);
      expect(reimportSummary.classesCount).toBe(22);
      expect(reimportSummary.subjectsCount).toBe(13);
      expect(reimportSummary.roomsCount).toBe(26);
      expect(reimportSummary.dataResetEpoch).toBe(1);

      const targetDraft = await page.evaluate(async () => {
        const res = await fetch("/api/v1/timetables", { credentials: "include" });
        const body = await res.json();
        const items = Array.isArray(body) ? body : (body.items ?? body.versions ?? []);
        const draft = items.find((v: { status: string }) => v.status === "DRAFT") ?? items[0];
        return { count: items.length, id: draft?.id ?? "", status: draft?.status ?? "" };
      });
      expect(targetDraft.id).toBeTruthy();

      await page.goto(`/app/timetables/${targetDraft.id}`);
      // Step 16: Verify visible desktop unlocked lesson card & inspect edit controls
      const firstCard = page.locator('.ism-lesson-card:visible:not([aria-label*="locked"])').first();
      await expect(firstCard).toBeVisible({ timeout: 20_000 });
      await firstCard.click();
      await expect(page.getByRole("button", { name: /Change room/i }).first()).toBeVisible({ timeout: 10_000 });

      // Step 17: Publish & wait for backend PUBLISHED confirmation
      let pubVersionId = targetDraft.id;
      if (targetDraft.status !== "PUBLISHED") {
        await page.getByRole("button", { name: /^Publish$/i }).first().click();
        await page.getByRole("dialog").getByRole("button", { name: /Confirm publish/i }).click();
        await expect(page.getByRole("dialog")).toBeHidden({ timeout: 25_000 });
        await expect
          .poll(async () => {
            return page.evaluate(async () => {
              const res = await fetch("/api/v1/timetables", { credentials: "include" });
              const body = await res.json();
              const items = Array.isArray(body) ? body : (body.items ?? body.versions ?? []);
              const pub = items.find((v: { status: string }) => v.status === "PUBLISHED");
              return pub?.id ?? "";
            });
          }, { timeout: 20_000 })
          .not.toBe("");
        pubVersionId = await page.evaluate(async () => {
          const res = await fetch("/api/v1/timetables", { credentials: "include" });
          const body = await res.json();
          const items = Array.isArray(body) ? body : (body.items ?? body.versions ?? []);
          return items.find((v: { status: string }) => v.status === "PUBLISHED")?.id ?? "";
        });
      }
      await page.goto("/app/timetables/published");
      await expect(page.locator(".ism-lesson-card:visible").first()).toBeVisible({ timeout: 20_000 });
      await page.screenshot({ path: path.join(SHOT_DIR, "04-post-reset-republished.png"), fullPage: true });

      // Step 18: Download Excel & PDF and verify real binary signatures (PK & %PDF)
      const exportsCheck = await page.evaluate(async (vid) => {
        const xlsxRes = await fetch(`/api/v1/rooms/timetables/${vid}/export/xlsx`, { credentials: "include" });
        const xlsxBuf = new Uint8Array(await xlsxRes.arrayBuffer());
        const pdfRes = await fetch(`/api/v1/rooms/timetables/${vid}/export/pdf`, { credentials: "include" });
        const pdfBuf = new Uint8Array(await pdfRes.arrayBuffer());
        return {
          xlsxStatus: xlsxRes.status,
          xlsxBytes: xlsxBuf.length,
          xlsxPk: xlsxBuf[0] === 0x50 && xlsxBuf[1] === 0x4b,
          pdfStatus: pdfRes.status,
          pdfBytes: pdfBuf.length,
          pdfHeader: String.fromCharCode(...pdfBuf.slice(0, 4)),
        };
      }, pubVersionId);
      expect(exportsCheck.xlsxStatus).toBe(200);
      expect(exportsCheck.xlsxPk).toBe(true);
      expect(exportsCheck.pdfStatus).toBe(200);
      expect(exportsCheck.pdfHeader).toBe("%PDF");
      console.log("F154_POST_RESET_ALL_18_STEPS_OK", {
        reimportSummary: {
          T: reimportSummary.teachersCount,
          C: reimportSummary.classesCount,
          S: reimportSummary.subjectsCount,
          R: reimportSummary.roomsCount,
          epoch: reimportSummary.dataResetEpoch,
        },
        pubVersionId,
        exportsCheck,
      });
      return;
    }

    // PART === "POST_RESET" (runs AFTER real backend JVM restart!)
    const state = JSON.parse(fs.readFileSync(STATE_FILE, "utf8").replace(/^\uFEFF/, "")) as { email: string; password: string; schoolName: string };

    // Login again after backend restart
    await page.goto("/login");
    await page.getByLabel(/email/i).fill(state.email);
    await page.getByLabel(/^password/i).fill(state.password);
    await page.locator('button[type="submit"]').click();
    await expect(page).toHaveURL(/\/app\/dashboard/, { timeout: 25_000 });

    // Step 11: Verify previous operational data remains absent after backend restart
    const postRestartSummary = await page.evaluate(async () =>
      (await fetch("/api/v1/data-management/summary", { credentials: "include" })).json()
    );
    expect(postRestartSummary.teachersCount).toBe(0);
    expect(postRestartSummary.classesCount).toBe(0);
    expect(postRestartSummary.subjectsCount).toBe(0);
    expect(postRestartSummary.roomsCount).toBe(0);
    expect(postRestartSummary.publishedVersionsCount).toBe(0);
    expect(postRestartSummary.importBatchesCount).toBe(0);
    expect(postRestartSummary.dataResetEpoch).toBe(1);

    // Create fresh active academic year & import complete 16-sheet Excel fixture (Steps 12–13)
    await page.evaluate(async () => {
      const csrf = (await (await fetch("/api/v1/auth/csrf", { credentials: "include" })).json()).token as string;
      const yrRes = await fetch("/api/v1/academic-years", {
        method: "POST",
        credentials: "include",
        headers: { "Content-Type": "application/json", "X-XSRF-TOKEN": csrf },
        body: JSON.stringify({ label: "2027-2028", startDate: "2027-06-01", endDate: "2028-04-30" }),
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

    await page.goto("/app/import");
    await page.locator("main select").first().selectOption("FULL_SCHOOL");
    await page.locator('input[type="file"]').setInputFiles(TPL_PATH);
    await page.getByRole("button", { name: /Validate & preview/i }).click();
    await expect(page.getByText("VALIDATED").first()).toBeVisible({ timeout: 30_000 });
    await page.getByRole("button", { name: /Confirm & import/i }).click();
    await expect(page.getByText(/Import complete/i)).toBeVisible({ timeout: 30_000 });

    await page.goto("/app/rooms");
    await page.getByRole("button", { name: "Import Excel" }).click();
    await page.getByRole("dialog").locator('input[type="file"]').setInputFiles(TPL_PATH);
    await page.getByRole("dialog").getByRole("checkbox").check();
    await page.getByRole("dialog").getByRole("button", { name: /Validate & import/i }).click();
    await expect(page.getByText(/Committed: 26 rooms/i)).toBeVisible({ timeout: 25_000 });
    await page.getByRole("dialog").getByRole("button", { name: "Close", exact: true }).click();

    // Verify Step 13 counts: 44T, 22C, 13S, 26R
    const reimportSummary = await page.evaluate(async () =>
      (await fetch("/api/v1/data-management/summary", { credentials: "include" })).json()
    );
    expect(reimportSummary.teachersCount).toBe(44);
    expect(reimportSummary.classesCount).toBe(22);
    expect(reimportSummary.subjectsCount).toBe(13);
    expect(reimportSummary.roomsCount).toBe(26);

    // Step 14: Generate 3 valid alternatives
    await page.goto("/app/generate");
    await expect(page.getByText(/Ready to generate/i).first()).toBeVisible({ timeout: 20_000 });
    await page.getByLabel("Number of timetable options").selectOption("3");
    await page.getByLabel("Scheduling approach").selectOption("FEASIBILITY_ONLY");
    await page.getByRole("button", { name: "Generate timetables", exact: true }).click();
    await expect(page.getByText("Succeeded").first()).toBeVisible({ timeout: 60_000 });
    await page.getByRole("button", { name: /View \(\d+\)/i }).first().click();
    await page.waitForURL(/\/app\/generate\/jobs\//, { timeout: 20_000 });

    // Step 15: Create editable draft
    await page.getByRole("button", { name: /Create editable draft/i }).first().click();
    await page.getByRole("dialog").getByRole("button", { name: "Create draft", exact: true }).click();
    await page.waitForURL(/\/app\/timetables\//, { timeout: 20_000 });
    const draftUrl = page.url();
    const versionId = draftUrl.split("/").pop() ?? "";

    // Step 16: Verify visible desktop unlocked lesson card & edit controls
    const firstCard = page.locator('.ism-lesson-card:visible:not([aria-label*="locked"])').first();
    await expect(firstCard).toBeVisible({ timeout: 20_000 });
    await firstCard.click();
    await expect(page.getByRole("button", { name: /Change room/i }).first()).toBeVisible({ timeout: 10_000 });

    // Step 17: Publish
    await page.getByRole("button", { name: /^Publish$/i }).first().click();
    await page.getByRole("dialog").getByRole("button", { name: /Confirm publish/i }).click();
    await expect(page.getByRole("dialog")).toBeHidden({ timeout: 25_000 });
    const pubVersionId = (await page.evaluate(async () => {
      const body = await (await fetch("/api/v1/timetables", { credentials: "include" })).json();
      const items = Array.isArray(body) ? body : (body.items ?? body.versions ?? []);
      const pub = items.find((v: { status: string }) => v.status === "PUBLISHED");
      return pub?.id ?? "";
    })) || versionId;
    await page.screenshot({ path: path.join(SHOT_DIR, "04-post-reset-republished.png"), fullPage: true });

    // Step 18: Download Excel & PDF and verify real binary signatures (PK & %PDF)
    const exportsCheck = await page.evaluate(async (vid) => {
      const xlsxRes = await fetch(`/api/v1/rooms/timetables/${vid}/export/xlsx`, { credentials: "include" });
      const xlsxBuf = new Uint8Array(await xlsxRes.arrayBuffer());
      const pdfRes = await fetch(`/api/v1/rooms/timetables/${vid}/export/pdf`, { credentials: "include" });
      const pdfBuf = new Uint8Array(await pdfRes.arrayBuffer());
      return {
        xlsxStatus: xlsxRes.status,
        xlsxBytes: xlsxBuf.length,
        xlsxPk: xlsxBuf[0] === 0x50 && xlsxBuf[1] === 0x4b,
        pdfStatus: pdfRes.status,
        pdfBytes: pdfBuf.length,
        pdfHeader: String.fromCharCode(...pdfBuf.slice(0, 4)),
      };
    }, pubVersionId);
    expect(exportsCheck.xlsxStatus).toBe(200);
    expect(exportsCheck.xlsxPk).toBe(true);
    expect(exportsCheck.pdfStatus).toBe(200);
    expect(exportsCheck.pdfHeader).toBe("%PDF");
    console.log("F154_POST_RESET_ALL_18_STEPS_OK", { reimportSummary: { T: 44, C: 22, S: 13, R: 26 }, exportsCheck });
  });
});
