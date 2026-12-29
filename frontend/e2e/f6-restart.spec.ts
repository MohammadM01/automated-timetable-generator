import { test, expect } from "@playwright/test";
import * as fs from "node:fs";
import * as path from "node:path";

const BASE_URL = process.env.F6_BASE_URL ?? "http://127.0.0.1:5177";
const STATE_FILE = process.env.F6_STATE_FILE ?? path.resolve(process.cwd(), "f6-state.json");

test("F6.2 Published timetable survives backend JVM restart", async ({ page }) => {
  const state = JSON.parse(fs.readFileSync(STATE_FILE, "utf8")) as {
    emailA: string;
    password: string;
    publishedId: string;
  };

  await page.goto(`${BASE_URL}/login`);
  await page.getByLabel(/Email address/i).fill(state.emailA);
  await page.getByLabel(/^Password/i).fill(state.password);
  await page.getByRole("button", { name: /^Sign in$/i }).click();
  await expect(page).toHaveURL(/\/app\/dashboard/);

  await page.goto(`${BASE_URL}/app/timetables/published`);
  await expect(page.getByText("PUBLISHED", { exact: true }).first()).toBeVisible();
  await expect(page.getByText(/1,096 periods/i)).toBeVisible();
  await page.getByRole("button", { name: /^Analytics$/i }).click();
  await expect(page.getByText("1,096/1,096")).toBeVisible();
  await expect(page.getByText("0 clashes")).toBeVisible();
  console.log("F6_RESTART_PERSISTENCE_OK");
});
