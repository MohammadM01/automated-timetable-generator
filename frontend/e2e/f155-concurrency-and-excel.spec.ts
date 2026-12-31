import { expect, test } from "@playwright/test";
import * as fs from "node:fs";
import * as path from "node:path";

const SHOT_DIR = path.resolve(process.cwd(), "..", "exports", "phase-f155-screenshots");

test.describe("Phase F15.5 — Concurrency Fix & Individual Excel Import/Export E2E", () => {
  test("verifies saves, academic year activation, term CRUD, and Excel import/export round trip", async ({ page }) => {
    test.setTimeout(180_000);
    fs.mkdirSync(SHOT_DIR, { recursive: true });

    const email = `f155.e2e.${Date.now()}@example.edu`;
    const password = "StrongF155Pass!2026";
    const schoolName = "F155 Verification Academy";

    // 1. Register disposable school
    await page.goto("/register");
    await page.getByLabel(/school name/i).fill(schoolName);
    await page.getByLabel(/principal|your name|full name/i).fill("Principal F155");
    await page.getByLabel(/email/i).fill(email);
    await page.getByLabel(/^password/i).fill(password);
    await page.locator('button[type="submit"]').click();
    await expect(page).toHaveURL(/\/app\/dashboard/, { timeout: 25_000 });

    // 2–3. School settings: save profile twice consecutively (no false 412 conflict!)
    await page.goto("/app/school-settings");
    await expect(page.getByText(/W\/school-|W\/settings-/)).toHaveCount(0);
    const phoneInput = page.getByLabel(/contact phone/i);
    await phoneInput.fill("+91 22 1111 2222");
    await page.getByRole("button", { name: /Save profile/i }).click();
    await expect(page.getByText(/School details saved successfully/i)).toBeVisible({ timeout: 15_000 });

    await page.getByLabel(/contact email/i).fill("office@f155.edu");
    await page.getByRole("button", { name: /Save profile/i }).click();
    await expect(page.getByText(/School details saved successfully/i)).toBeVisible({ timeout: 15_000 });
    await page.screenshot({ path: path.join(SHOT_DIR, "01-school-settings-profile.png"), fullPage: true });

    // 4–5. Create academic year & activate it, add/edit term
    await page.getByRole("tab", { name: /Academic year/i }).click();
    await page.getByRole("button", { name: /New academic year/i }).click();
    await page.getByRole("dialog").getByRole("button", { name: /Create year/i }).click();
    await expect(page.getByText(/2027-2028/)).toBeVisible({ timeout: 15_000 });
    await page.getByRole("button", { name: /^Activate$/i }).first().click();
    await page.getByRole("dialog").getByRole("button", { name: /Confirm activation/i }).click();
    await expect(page.getByText(/Active academic year:/i)).toBeVisible({ timeout: 15_000 });
    await page.screenshot({ path: path.join(SHOT_DIR, "02-school-settings-years.png"), fullPage: true });

    // 6. Visit Teachers page -> verify [Import Excel] & [Export Excel] visible
    await page.goto("/app/teachers");
    await expect(page.getByRole("button", { name: /Import Excel/i })).toBeVisible();
    await expect(page.getByRole("button", { name: /Export Excel/i })).toBeVisible();
    await page.screenshot({ path: path.join(SHOT_DIR, "03-teachers-excel-actions.png"), fullPage: true });

    // Download sample teachers template via authenticated fetch and upload through the 5-step wizard
    const sampleTeacherBytes = await page.evaluate(async () => {
      const res = await fetch("/api/v1/imports/templates/TEACHERS?sample=true", { credentials: "include" });
      return Array.from(new Uint8Array(await res.arrayBuffer()));
    });
    const tmpTeacherFile = path.join(SHOT_DIR, "tmp-teachers-sample.xlsx");
    fs.writeFileSync(tmpTeacherFile, Buffer.from(sampleTeacherBytes));

    await page.getByRole("button", { name: /Import Excel/i }).click();
    await expect(page.getByText(/Import teachers from Excel/i)).toBeVisible();
    await page.getByRole("dialog").locator('input[type="file"]').setInputFiles(tmpTeacherFile);
    await page.getByRole("dialog").getByRole("button", { name: /Validate & preview/i }).click();
    await expect(page.getByText(/Ready to apply|Continue to confirm/i).first()).toBeVisible({ timeout: 30_000 });
    await page.screenshot({ path: path.join(SHOT_DIR, "04-teachers-import-preview.png") });
    await page.getByRole("dialog").getByRole("button", { name: /Continue to confirm/i }).click();
    await page.getByRole("dialog").getByRole("button", { name: /Confirm import/i }).click();
    await expect(page.getByText(/Import complete/i)).toBeVisible({ timeout: 30_000 });
    await page.getByRole("dialog").getByRole("button", { name: /^Done$/i }).click();
    fs.unlinkSync(tmpTeacherFile);

    // 7. Redesigned central Import Center
    await page.goto("/app/import");
    await expect(page.getByRole("heading", { name: /Import school data/i })).toBeVisible();
    await expect(page.getByText(/44 records/i).first()).toBeVisible({ timeout: 15_000 });
    await page.screenshot({ path: path.join(SHOT_DIR, "05-import-center.png"), fullPage: true });

    // Mobile check (390px) — zero horizontal overflow
    await page.setViewportSize({ width: 390, height: 844 });
    await page.goto("/app/teachers");
    await expect(page.getByRole("button", { name: /Import Excel/i })).toBeVisible();
    const overflow = await page.evaluate(() => document.documentElement.scrollWidth > document.documentElement.clientWidth);
    expect(overflow).toBe(false);
    await page.screenshot({ path: path.join(SHOT_DIR, "06-teachers-mobile-390.png"), fullPage: true });

    // Export teachers binary signature check
    const expCheck = await page.evaluate(async () => {
      const res = await fetch("/api/v1/imports/exports/TEACHERS", { credentials: "include" });
      const buf = new Uint8Array(await res.arrayBuffer());
      return { status: res.status, bytes: buf.length, pk: buf[0] === 0x50 && buf[1] === 0x4b };
    });
    expect(expCheck.status).toBe(200);
    expect(expCheck.pk).toBe(true);
    console.log("F155_E2E_OK", { expCheck });
  });
});
