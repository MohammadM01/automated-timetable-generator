import { expect, test } from "@playwright/test";
import fs from "node:fs";
import path from "node:path";

const OUT_DIR = path.resolve("..", "exports", "phase-f153-screenshots");

test.describe("Phase F15.3 — CRUD, Deletion Preview & School Data Reset", () => {
  test("full UI workflow, responsive checks, and screenshots", async ({ page }) => {
    fs.mkdirSync(OUT_DIR, { recursive: true });
    const email = `f153-ui-${Date.now()}@example.edu`;
    const password = "ResetUiPassword!123";
    const schoolName = "F153 UI Verification School";

    // Register fresh disposable school via real UI
    await page.goto("/register");
    await page.getByLabel(/school name/i).fill(schoolName);
    await page.getByLabel(/principal|your name|full name/i).fill("Principal F153");
    await page.getByLabel(/email/i).fill(email);
    await page.getByLabel(/^password/i).fill(password);
    await page.locator('button[type="submit"]').click();
    await expect(page).toHaveURL(/\/app\/dashboard/, { timeout: 25_000 });

    // Create 1 teacher via Teachers -> Add teachers
    await page.goto("/app/teachers/new");
    await page.getByLabel(/full name|display name/i).first().fill("Anita Deshmukh");
    await page.getByLabel(/teacher code|code/i).first().fill("T01");
    await page.locator('button[type="submit"]').first().click();
    await page.waitForTimeout(800);

    await page.goto("/app/teachers");
    await expect(page.getByText("Anita Deshmukh").first()).toBeVisible({ timeout: 15_000 });
    await page.screenshot({ path: path.join(OUT_DIR, "01-teacher-actions.png"), fullPage: true });

    // Open teacher deletion preview
    await page.getByRole("button", { name: /Delete Anita Deshmukh/i }).first().click();
    await expect(page.getByRole("heading", { name: /Delete Anita Deshmukh/i })).toBeVisible();
    await expect(page.getByText(/No blocking dependencies found/i)).toBeVisible();
    await page.screenshot({ path: path.join(OUT_DIR, "02-teacher-delete-preview.png") });
    await page.getByRole("button", { name: /^Cancel$/i }).click();

    // Select checkbox to show bulk bar
    await page.getByRole("checkbox", { name: /Select Anita Deshmukh/i }).first().check();
    await expect(page.getByText(/1 selected/i)).toBeVisible();
    await page.screenshot({ path: path.join(OUT_DIR, "03-teacher-bulk-bar.png") });
    await page.getByRole("button", { name: /^Clear$/i }).click();

    // Navigate to Data Management
    await page.goto("/app/settings/data-management");
    await expect(page.getByRole("heading", { name: "Data management" })).toBeVisible();
    await expect(page.getByRole("heading", { name: schoolName })).toBeVisible();
    await page.screenshot({ path: path.join(OUT_DIR, "04-data-management-desktop.png"), fullPage: true });

    // Responsive overflow checks across all required viewports
    for (const width of [360, 390, 768, 1366, 1440, 1920]) {
      await page.setViewportSize({ width, height: 900 });
      await page.waitForTimeout(150);
      const overflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth);
      expect(overflow, `Horizontal overflow at ${width}px`).toBeLessThanOrEqual(2);
    }

    // Mobile screenshot
    await page.setViewportSize({ width: 390, height: 844 });
    await page.waitForTimeout(150);
    await page.screenshot({ path: path.join(OUT_DIR, "08-data-management-mobile.png"), fullPage: true });

    // Back to desktop for two-stage Full School Reset
    await page.setViewportSize({ width: 1440, height: 900 });
    await page.getByRole("button", { name: /Reset all school data/i }).click();
    await expect(page.getByText(/Stage 1 of 2/i)).toBeVisible();
    await page.screenshot({ path: path.join(OUT_DIR, "05-full-reset-review.png") });

    await page.getByRole("button", { name: /Continue to confirmation/i }).click();
    await expect(page.getByText(/Stage 2 of 2/i)).toBeVisible();
    await page.getByLabel(/Current account password/i).fill(password);
    await page.getByLabel(/Type RESET/i).fill("RESET");
    await page.getByRole("dialog").getByRole("checkbox").check();
    await page.screenshot({ path: path.join(OUT_DIR, "06-full-reset-confirm.png") });

    // Execute reset
    await page.getByRole("dialog").getByRole("button", { name: /Reset all school data/i }).click();
    await expect(page).toHaveURL(/\/app\/dashboard/, { timeout: 25_000 });
    await expect(page.getByRole("status").getByText(/Your school data has been reset successfully/i).first()).toBeVisible({ timeout: 15_000 });
    await page.screenshot({ path: path.join(OUT_DIR, "07-dashboard-after-reset.png"), fullPage: true });
  });
});
