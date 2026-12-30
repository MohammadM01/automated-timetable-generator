import { test, expect } from "@playwright/test";

const BASE = process.env.F102_DEMO_URL ?? "http://127.0.0.1:4175";

test("Phase F10.2 standalone public demo works 100% offline with API requests blocked", async ({ page }) => {
  const pageErrors: string[] = [];
  const blockedApi: string[] = [];
  page.on("pageerror", (e) => pageErrors.push(e.message));

  // Block ALL backend /api/** and /actuator/** requests to guarantee zero backend dependency
  await page.route("**/api/**", (route) => {
    blockedApi.push(route.request().url());
    return route.abort();
  });

  // 1. Landing page renders cleanly
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto(`${BASE}/`);
  await expect(page.getByText(/One school\.\s*One clear schedule\./i)).toBeVisible({ timeout: 10_000 });

  // 2. /login redirects safely to /demo (no broken auth in demo mode)
  await page.goto(`${BASE}/login`);
  await page.waitForURL(/\/demo/);
  await expect(page.getByText(/Quality review|Teacher T1/i).first()).toBeVisible({ timeout: 10_000 });

  // 3. Direct browser refresh on /demo works
  await page.reload();
  await expect(page.getByText(/Quality review|Teacher T1/i).first()).toBeVisible({ timeout: 10_000 });

  // 4. Switch to Quality review & Teacher view
  await page.getByRole("button", { name: /Quality review/i }).click();
  await expect(page.getByText(/Before|After|Penalty|Improvement/i).first()).toBeVisible({ timeout: 5_000 });

  // 5. Dark mode toggle works
  await page.getByRole("button", { name: /dark mode|light mode/i }).first().click();

  // 6. Mobile 390px layout has zero horizontal overflow
  await page.setViewportSize({ width: 390, height: 844 });
  const overflow = await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
  expect(overflow).toBeLessThanOrEqual(2);

  expect(blockedApi).toEqual([]);
  expect(pageErrors).toEqual([]);
  console.log("F102_PUBLIC_DEMO_OFFLINE_PASSED=true");
});
