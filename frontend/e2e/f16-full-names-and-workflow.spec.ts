import { expect, test } from "@playwright/test";
import * as fs from "node:fs";
import * as path from "node:path";

const SHOT_DIR = path.resolve(process.cwd(), "..", "exports", "phase-f16-screenshots");
const TPL_PATH = path.resolve(process.cwd(), "..", "exports", "phase-f134-templates", "room-template-fixture-a-sample.xlsx");
const LONG_NAME = "MRS. SABA MOAZZAM KHATIMITI";

test.describe("Phase F16 — Full Teacher Names, Readability & 3-Mode Preference E2E", () => {
  test("verifies full teacher names across class, consolidated, editor, published, and mobile views", async ({ page }) => {
    test.setTimeout(180_000);
    fs.mkdirSync(SHOT_DIR, { recursive: true });

    const email = `f16.e2e.${Date.now()}@example.edu`;
    const password = "StrongF16Pass!2026";
    const schoolName = "F16 Full Names Academy";

    // 1. Register school & create active academic year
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
      if (!yrRes.ok) throw new Error(`Create year failed: ${yrRes.status} ${await yrRes.text()}`);
      const yr = await yrRes.json();
      const ver = yrRes.headers.get("X-Resource-Version") ?? yrRes.headers.get("ETag") ?? "";
      const pRes = await fetch(`/api/v1/academic-years/${yr.id}`, {
        method: "PATCH",
        credentials: "include",
        headers: { "Content-Type": "application/json", "If-Resource-Version": ver, "If-Match": ver, "X-XSRF-TOKEN": csrf },
        body: JSON.stringify({ status: "ACTIVE" }),
      });
      if (!pRes.ok) throw new Error(`Activate year failed: ${pRes.status} ${await pRes.text()} (ver=${ver})`);
      return yr.id as string;
    });

    // 2. Import 16-sheet Fixture A workbook
    await page.goto("/app/import");
    await page.getByRole("tab", { name: /Import complete school/i }).click();
    await page.locator('#full-imp-file').setInputFiles(TPL_PATH);
    await page.getByRole("button", { name: /Validate & preview/i }).click();
    await expect(page.getByText("VALIDATED").first()).toBeVisible({ timeout: 30_000 });
    await page.getByRole("button", { name: /Confirm & import/i }).click();
    await expect(page.getByText(/School import complete/i).first()).toBeVisible({ timeout: 45_000 });

    // 3. Rename T2 (or T02) to MRS. SABA MOAZZAM KHATIMITI via API (using X-Resource-Version!)
    const renamedCode = await page.evaluate(async (longName) => {
      const csrf = (await (await fetch("/api/v1/auth/csrf", { credentials: "include" })).json()).token as string;
      const list = await (await fetch("/api/v1/teachers?size=100", { credentials: "include" })).json();
      const rows = (list.items ?? list.content ?? []) as Array<{ id: string; teacherCode: string; principalProfile?: boolean }>;
      const t2 =
        rows.find((t) => t.teacherCode === "T2" || t.teacherCode === "T02") ??
        rows.find((t) => !t.principalProfile);
      if (!t2) throw new Error(`T2 not found among ${rows.length} teachers`);
      const getRes = await fetch(`/api/v1/teachers/${t2.id}`, { credentials: "include" });
      const ver = getRes.headers.get("X-Resource-Version") ?? getRes.headers.get("ETag") ?? "";
      const pRes = await fetch(`/api/v1/teachers/${t2.id}`, {
        method: "PATCH",
        credentials: "include",
        headers: { "Content-Type": "application/json", "If-Resource-Version": ver, "If-Match": ver, "X-XSRF-TOKEN": csrf },
        body: JSON.stringify({ displayName: longName }),
      });
      if (!pRes.ok) throw new Error(`Rename failed: ${pRes.status} ${await pRes.text()}`);
      return t2.teacherCode;
    }, LONG_NAME);

    // 4. Generate timetable & verify Setup Journey on GeneratePage
    await page.goto("/app/generate");
    await expect(page.getByText(/Setup journey/i)).toBeVisible({ timeout: 15_000 });
    await expect(page.getByText(/Ready to generate/i).first()).toBeVisible({ timeout: 15_000 });
    await page.screenshot({ path: path.join(SHOT_DIR, "01-generate-setup-journey.png"), fullPage: true });

    await page.getByLabel("Number of timetable options").selectOption("1");
    await page.getByLabel("Scheduling approach").selectOption("FEASIBILITY_ONLY");
    await page.getByRole("button", { name: "Generate timetables", exact: true }).click();
    await expect(page.getByText("Succeeded").first()).toBeVisible({ timeout: 60_000 });
    await page.getByRole("button", { name: /View \(\d+\)/i }).first().click();
    await page.waitForURL(/\/app\/generate\/jobs\//, { timeout: 20_000 });

    // 5. Verify full name visible by default in All Classes consolidated matrix
    await page.getByRole("button", { name: /All classes/i }).click();
    await expect(page.getByText(LONG_NAME).first()).toBeVisible({ timeout: 15_000 });
    await page.screenshot({ path: path.join(SHOT_DIR, "02-all-classes-full-names.png"), fullPage: true });

    // 6. Test 3-mode teacher display switcher + reload persistence
    const modeSelect = page.getByLabel("Teacher name display");
    await expect(modeSelect).toHaveValue("FULL_NAMES");
    await modeSelect.selectOption("FULL_NAMES_WITH_CODES");
    await expect(page.getByText(`${LONG_NAME} (${renamedCode})`).first()).toBeVisible();
    await page.reload();
    await page.getByRole("button", { name: /All classes/i }).click();
    await expect(page.getByLabel("Teacher name display")).toHaveValue("FULL_NAMES_WITH_CODES");
    await page.getByLabel("Teacher name display").selectOption("FULL_NAMES");

    // 7. Create editable draft & publish
    await page.getByRole("button", { name: /Create editable draft/i }).first().click();
    await page.getByRole("dialog").getByRole("button", { name: "Create draft", exact: true }).click();
    await page.waitForURL(/\/app\/timetables\//, { timeout: 20_000 });
    await expect(page.locator(`text="${LONG_NAME}" >> visible=true`).first()).toBeVisible({ timeout: 15_000 });
    await page.waitForTimeout(300);
    await page.screenshot({ path: path.join(SHOT_DIR, "03-class-editor-full-names.png"), fullPage: true });

    // Publish
    await page.getByRole("button", { name: /^Publish$/i }).first().click();
    await page.getByRole("dialog").getByRole("button", { name: /Confirm publish/i }).click();
    await expect(page.getByRole("dialog")).toBeHidden({ timeout: 20_000 });
    await page.goto("/app/timetables/published");
    await expect(page.locator(`text="${LONG_NAME}" >> visible=true`).first()).toBeVisible({ timeout: 15_000 });
    await page.screenshot({ path: path.join(SHOT_DIR, "04-published-full-names.png"), fullPage: true });

    // Mobile 390px view — full names wrap cleanly, zero horizontal overflow
    await page.setViewportSize({ width: 390, height: 844 });
    await expect(page.locator(`text="${LONG_NAME}" >> visible=true`).first()).toBeVisible({ timeout: 15_000 });
    const overflow = await page.evaluate(() => document.documentElement.scrollWidth > document.documentElement.clientWidth);
    expect(overflow).toBe(false);
    await page.screenshot({ path: path.join(SHOT_DIR, "05-mobile-390-full-names.png"), fullPage: true });

    console.log("F16_E2E_OK", { yearId, longNameVerified: true, overflow });
  });
});
