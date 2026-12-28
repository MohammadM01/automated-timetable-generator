import { test, expect } from "@playwright/test";
import * as fs from "node:fs";
import * as path from "node:path";

const BASE_URL = process.env.F5_BASE_URL ?? "http://127.0.0.1:5176";
const STATE_FILE = process.env.F5_STATE_FILE ?? path.resolve(process.cwd(), "f5-state.json");

test("F5.2 Backend restart persistence — historical alternatives & immutable V11 metadata survive JVM restart", async ({
  page,
}) => {
  const state = JSON.parse(fs.readFileSync(STATE_FILE, "utf8")) as {
    emailA: string;
    password: string;
    jobId: string;
  };

  await page.goto(`${BASE_URL}/login`);
  await page.getByLabel(/Email address/i).fill(state.emailA);
  await page.getByLabel(/^Password/i).fill(state.password);
  await page.getByRole("button", { name: /^Sign in$/i }).click();
  await expect(page).toHaveURL(/\/app\/dashboard/);

  await page.goto(`${BASE_URL}/app/generate/jobs/${state.jobId}`);
  await expect(page.getByText(/Independently validated alternatives \(3\)/i)).toBeVisible();
  await expect(page.getByText(/Read-only stale snapshot/i)).toBeVisible();
  await page.getByRole("button", { name: /^Teacher view$/i }).click();
  const tOptions = await page.getByLabel(/Select teacher timetable/i).textContent();
  expect(tOptions).toContain("Ref T1");
  expect(tOptions).not.toContain("Renamed After Generation");

  await page.getByRole("button", { name: /^Analytics$/i }).click();
  await expect(page.getByText("1,096/1,096")).toBeVisible();
  await expect(page.getByText("0 clashes")).toBeVisible();
  console.log("F5_RESTART_PERSISTENCE_OK");
});
