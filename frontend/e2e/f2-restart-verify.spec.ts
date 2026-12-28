import { test, expect } from "@playwright/test";
import * as fs from "node:fs";
import * as path from "node:path";

const BASE_URL = process.env.F2_BASE_URL ?? "http://127.0.0.1:5174";
const STATE_FILE = process.env.F2_STATE_FILE ?? path.resolve(process.cwd(), "f2-state.json");

test("F2.2 Post-backend-restart persistence verification", async ({ page }) => {
  const { email, password, fullTimeTeacherId } = JSON.parse(fs.readFileSync(STATE_FILE, "utf8"));

  await page.goto(`${BASE_URL}/login`);
  await page.getByLabel(/Email address/i).fill(email);
  await page.getByLabel(/^Password/i).fill(password);
  await page.getByRole("button", { name: /^Sign in$/i }).click();
  await expect(page).toHaveURL(/\/app\/dashboard/);

  // School name, settings, term persisted
  await page.getByRole("link", { name: /^School settings$/i }).first().click();
  await expect(page.getByLabel(/Contact email/i)).toHaveValue("office@vidyamandir.example.edu");
  await expect(page.getByLabel(/Unused class slot policy/i)).toHaveValue("PREFER_END_OF_DAY");
  await expect(page.getByLabel(/Default max consecutive periods/i)).toHaveValue("4");
  await expect(page.getByText("Term 1")).toBeVisible();

  // Calendar 50 periods persisted
  await page.locator('nav[aria-label="Workspace navigation"]').getByRole("link", { name: /^Calendar$/i }).click();
  await expect(page.getByText("50", { exact: true }).first()).toBeVisible();

  // Teacher renamed, UUID retained, effective cap = 28 persisted!
  await page.goto(`${BASE_URL}/app/teachers/${fullTimeTeacherId}`);
  await expect(page.getByRole("heading", { name: "Prof. Rajesh K. Sharma" })).toBeVisible();
  await page.getByRole("tab", { name: /Workload policy/i }).click();
  await expect(page.getByTestId("effective-weekly-cap")).toHaveText("28");
  console.log("POST_RESTART_PERSISTENCE=VERIFIED");
});
