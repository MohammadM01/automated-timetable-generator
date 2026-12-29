import { test, expect, type Page } from "@playwright/test";
import * as fs from "node:fs";

const BASE_URL = process.env.F7_BASE_URL ?? "http://127.0.0.1:5178";

const STD_CODES = ["V", "VI", "VII", "VIII", "IX", "X"];
const DIV_COUNTS = [3, 4, 4, 4, 4, 3];
const SUBJ_CODES = ["ENG", "HIN", "MAR", "MATH", "SCI", "HIST", "GEOG", "COMP", "PE", "ART", "MUS", "LIB", "LAB"];
const SUBJ_COLORS = ["#2563EB", "#0891B2", "#0D9488", "#7C3AED", "#059669", "#D97706", "#B45309", "#4F46E5", "#16A34A", "#DB2777", "#9333EA", "#475569", "#DC2626"];
const REQS = [
  [7, 6, 5, 8, 7, 4, 4, 3, 2, 2, 1, 1, 0],
  [7, 6, 5, 8, 7, 4, 4, 3, 2, 2, 1, 1, 0],
  [7, 6, 5, 8, 7, 4, 4, 3, 2, 2, 1, 1, 0],
  [7, 6, 5, 8, 7, 4, 4, 2, 2, 2, 1, 1, 0],
  [7, 5, 5, 8, 7, 4, 4, 3, 2, 1, 0, 1, 3],
  [7, 5, 5, 8, 7, 4, 4, 3, 2, 1, 0, 1, 3],
];

async function registerUI(page: Page, schoolName: string, principalName: string, email: string, password: string) {
  await page.goto(`${BASE_URL}/register`);
  await page.getByLabel(/School name/i).fill(schoolName);
  await page.getByLabel(/Principal full name/i).fill(principalName);
  await page.getByLabel(/Work email/i).fill(email);
  await page.getByLabel(/^Password/i).fill(password);
  await page.getByRole("button", { name: /Create school workspace/i }).click();
  await expect(page).toHaveURL(/\/app\/dashboard/);
}

test.describe("Phase F7 — Reporting, Downloads, Printing & F6 Carry-Forward", () => {
  test("F7.1 Canonical Fixture A full UI download, print preview, DnD/keyboard & isolation", async ({ page, browser }) => {
    test.setTimeout(240_000);
    const pageErrors: string[] = [];
    page.on("pageerror", (e) => pageErrors.push(e.message));

    const ts = Date.now();
    const emailA = `fixA.f7.${ts}@example.test`;
    const emailB = `isoB.f7.${ts}@example.test`;
    const password = "StrongPass#2026!";

    await page.setViewportSize({ width: 1440, height: 900 });
    await registerUI(page, "Fixture A F7 School", "Principal F7", emailA, password);

    await page.evaluate(
      async ({ stdCodes, divCounts, subjCodes, subjColors, reqs }) => {
        async function api(method: string, url: string, body?: unknown, headers: Record<string, string> = {}) {
          const csrfRes = await fetch("/api/v1/auth/csrf", { credentials: "include" });
          const csrfJson = await csrfRes.json();
          const m = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]+)/);
          const csrf = m ? decodeURIComponent(m[1]) : csrfJson.token;
          const res = await fetch(url, {
            method,
            credentials: "include",
            headers: {
              Accept: "application/json",
              ...(body !== undefined ? { "Content-Type": "application/json" } : {}),
              ...(method !== "GET" ? { "X-XSRF-TOKEN": csrf } : {}),
              ...headers,
            },
            body: body !== undefined ? JSON.stringify(body) : undefined,
          });
          const text = await res.text();
          return { status: res.status, etag: res.headers.get("etag"), data: text ? JSON.parse(text) : null };
        }

        const yr = await api("POST", "/api/v1/academic-years", { label: "2027-2028", startDate: "2027-06-01", endDate: "2028-04-30" });
        const yearId = yr.data.id as string;
        await api("PATCH", `/api/v1/academic-years/${yearId}`, { status: "ACTIVE" }, { "If-Match": yr.etag! });

        const fmt = (mins: number) => `${String(Math.floor(mins / 60)).padStart(2, "0")}:${String(mins % 60).padStart(2, "0")}`;
        const makeDay = (dow: number, periods: number, assembly: boolean) => {
          const slots: Array<Record<string, unknown>> = [];
          let seq = 1;
          let min = 8 * 60;
          if (assembly) {
            slots.push({ sequenceNo: seq++, slotType: "ASSEMBLY", label: "Assembly", startTime: fmt(min), endTime: fmt(min + 15) });
            min += 15;
          }
          for (let p = 1; p <= periods; p++) {
            slots.push({ sequenceNo: seq++, slotType: "TEACHING", label: `P${p}`, startTime: fmt(min), endTime: fmt(min + 40) });
            min += 40;
            if (p === 3) {
              slots.push({ sequenceNo: seq++, slotType: "RECESS", label: "Short Recess", startTime: fmt(min), endTime: fmt(min + 15) });
              min += 15;
            }
          }
          return { dayOfWeek: dow, isWorkingDay: true, slots };
        };
        const days = [
          makeDay(1, 9, true), makeDay(2, 9, true), makeDay(3, 9, true),
          makeDay(4, 9, true), makeDay(5, 5, false), makeDay(6, 9, true),
          { dayOfWeek: 7, isWorkingDay: false, slots: [] },
        ];
        const cal = await api("PUT", `/api/v1/academic-years/${yearId}/calendar`, { days }, { "If-Match": '"cal-r0"' });

        const stdIds: string[] = [];
        const classesByStd: string[][] = [];
        for (let i = 0; i < stdCodes.length; i++) {
          const s = await api("POST", `/api/v1/academic-years/${yearId}/standards`, { code: stdCodes[i], name: stdCodes[i], sortOrder: i + 1 });
          stdIds.push(s.data.id);
          const bulk = await api("POST", `/api/v1/academic-years/${yearId}/standards/${s.data.id}/class-sections/bulk`, { prefix: "G", startNumber: 1, count: divCounts[i] });
          classesByStd.push(bulk.data.items.map((x: { id: string }) => x.id));
        }

        const subjIds: string[] = [];
        for (let j = 0; j < subjCodes.length; j++) {
          const sr = await api("POST", "/api/v1/subjects", {
            code: subjCodes[j], name: `Subj ${subjCodes[j]}`, colorHex: subjColors[j],
            category: subjCodes[j] === "LAB" ? "PRACTICAL" : "CORE",
          });
          subjIds.push(sr.data.id);
        }

        for (let i = 0; i < stdCodes.length; i++) {
          for (let j = 0; j < subjCodes.length; j++) {
            const w = reqs[i][j];
            if (w === 0) continue;
            const doubles = j === 12 ? 1 : 0;
            const singles = w - 2 * doubles;
            const blocks: Array<{ durationPeriods: number; count: number }> = [];
            if (singles > 0) blocks.push({ durationPeriods: 1, count: singles });
            if (doubles > 0) blocks.push({ durationPeriods: 2, count: doubles });
            await api("PUT", `/api/v1/academic-years/${yearId}/standards/${stdIds[i]}/subject-requirements/${subjIds[j]}`, { weeklyPeriods: w, blocks }, { "If-None-Match": "*" });
          }
        }

        const eligs = subjIds.map((id) => ({ subjectId: id }));
        const prin = await api("PUT", `/api/v1/academic-years/${yearId}/principal-profile`, {
          teachingEnabled: true,
          workloadPolicy: { teachingEnabled: true, maxDailyPeriods: 2, maxWeeklyPeriods: 7 },
        });
        const teacherIds: string[] = [prin.data.teacherId];
        const remCap: number[] = [7];
        const pe0 = await api("GET", `/api/v1/teachers/${prin.data.teacherId}/eligibilities`);
        await api("PUT", `/api/v1/teachers/${prin.data.teacherId}/eligibilities`, { eligibilities: eligs }, { "If-Match": pe0.etag! });

        for (let t = 1; t < 44; t++) {
          const tr = await api("POST", "/api/v1/teachers", { teacherCode: `T${t}`, displayName: `Ref T${t}`, employmentType: "FULL_TIME" });
          const tid = tr.data.id as string;
          await api("PUT", `/api/v1/academic-years/${yearId}/teachers/${tid}/workload-policy`, {
            teachingEnabled: true, maxDailyPeriods: 6, maxWeeklyPeriods: 33, minFreePeriodsPerDay: 0,
          });
          const eg = await api("GET", `/api/v1/teachers/${tid}/eligibilities`);
          await api("PUT", `/api/v1/teachers/${tid}/eligibilities`, { eligibilities: eligs }, { "If-Match": eg.etag! });
          teacherIds.push(tid);
          remCap.push(30);
        }

        const singleTas: Array<[string, string, string]> = [];
        const doubleTas: Array<[string, string, string]> = [];
        for (let i = 0; i < stdCodes.length; i++) {
          for (const cid of classesByStd[i]) {
            for (let j = 0; j < subjCodes.length; j++) {
              const w = reqs[i][j];
              if (w === 0) continue;
              let chosen = -1;
              let best = -1;
              for (let k = 0; k < 44; k++) {
                if (remCap[k] >= w && remCap[k] > best) { best = remCap[k]; chosen = k; }
              }
              const ar = await api("POST", `/api/v1/academic-years/${yearId}/teaching-assignments`, {
                classSectionId: cid, subjectId: subjIds[j], teacherId: teacherIds[chosen],
              });
              remCap[chosen] -= w;
              if (j === 12) doubleTas.push([ar.data.id, cid, teacherIds[chosen]]);
              else if (j === 0) singleTas.push([ar.data.id, cid, teacherIds[chosen]]);
            }
          }
        }

        const slotId = (dow: number, tSeq: number) => {
          const d = cal.data.days.find((x: { dayOfWeek: number }) => x.dayOfWeek === dow);
          return d.slots.find((x: { slotType: string; teachingSequenceNo: number }) => x.slotType === "TEACHING" && x.teachingSequenceNo === tSeq).id as string;
        };
        const usedCls = new Set<string>();
        const usedTch = new Set<string>();
        let ls = 0;
        let ld = 0;
        for (const [aid, cid, tid] of singleTas) {
          if (ls >= 4) break;
          if (usedCls.has(cid) || usedTch.has(tid)) continue;
          const r = await api("POST", `/api/v1/academic-years/${yearId}/locked-lessons`, {
            teachingAssignmentId: aid, startTimeSlotId: slotId(ls + 1, 1), durationPeriods: 1, lockReason: `CanS${ls}`,
          });
          if (r.status === 201) { usedCls.add(cid); usedTch.add(tid); ls += 1; }
        }
        for (const [aid, cid, tid] of doubleTas) {
          if (ld >= 2) break;
          if (usedCls.has(cid) || usedTch.has(tid)) continue;
          const r = await api("POST", `/api/v1/academic-years/${yearId}/locked-lessons`, {
            teachingAssignmentId: aid, startTimeSlotId: slotId(ld + 1, 4), durationPeriods: 2, lockReason: `CanD${ld}`,
          });
          if (r.status === 201) { usedCls.add(cid); usedTch.add(tid); ld += 1; }
        }
      },
      { stdCodes: STD_CODES, divCounts: DIV_COUNTS, subjCodes: SUBJ_CODES, subjColors: SUBJ_COLORS, reqs: REQS }
    );

    // 1. Generate -> create draft -> verify keyboard selection (Enter) & drag-and-drop attribute -> publish
    await page.goto(`${BASE_URL}/app/generate`);
    await expect(page.getByText("1,096").first()).toBeVisible();
    await page.getByLabel(/Alternatives/i).selectOption("1");
    await page.getByLabel(/Generation mode/i).selectOption("FEASIBILITY_ONLY");
    await page.getByRole("button", { name: /Generate timetables/i }).click();
    await expect(page.getByRole("button", { name: /View \(1\)/i }).first()).toBeVisible({ timeout: 60_000 });
    await page.getByRole("button", { name: /View \(1\)/i }).first().click();

    await page.getByRole("button", { name: /Create editable draft/i }).click();
    await page.getByLabel(/Draft name/i).fill("Fixture A Official Draft");
    await page.getByRole("dialog").getByRole("button", { name: /^Create draft$/i }).click();
    await expect(page).toHaveURL(/\/app\/timetables\/[0-9a-f-]+/);

    // Keyboard accessibility check: focus unlocked lesson card, press Enter -> aria-pressed="true" & suggestions panel opens
    const unlockedBtn = page.locator("table button.ism-lesson-card[draggable='true']").first();
    await unlockedBtn.focus();
    await page.keyboard.press("Enter");
    await expect(unlockedBtn).toHaveAttribute("aria-pressed", "true");
    await expect(page.getByText(/Smart suggestions/i)).toBeVisible();
    // Press Escape to clear selection cleanly
    await page.keyboard.press("Escape");
    await expect(unlockedBtn).toHaveAttribute("aria-pressed", "false");

    // Drag-and-drop swap check on two unlocked lessons
    const secondUnlocked = page.locator("table button.ism-lesson-card[draggable='true']").nth(1);
    await unlockedBtn.dragTo(secondUnlocked);
    // Allow either valid swap (1 edit) or clean rejection conflict banner — never a crash!
    await page.waitForTimeout(600);

    // Publish official school timetable
    await page.getByRole("button", { name: /^Publish$/i }).click();
    await page.getByLabel(/Release note/i).fill("Official Release for F7 Reports");
    await page.getByRole("dialog").getByRole("button", { name: /Confirm publish/i }).click();
    await expect(page.getByText("PUBLISHED", { exact: true }).first()).toBeVisible();
    const publishedId = page.url().split("/").pop()!;

    // 2. Navigate to /app/reports -> defaults to PUBLISHED!
    await page.goto(`${BASE_URL}/app/reports`);
    await expect(page.getByRole("heading", { name: /Reports, Exports & Printing/i })).toBeVisible();
    await expect(page.getByText("PUBLISHED", { exact: true }).first()).toBeVisible();
    await expect(page.getByText("1,096/1,096")).toBeVisible({ timeout: 20_000 });

    // Download Complete School Workbook (.xlsx)
    const [xlsxDl] = await Promise.all([
      page.waitForEvent("download", { timeout: 60_000 }),
      page.getByRole("button", { name: /Download Excel/i }).click(),
    ]);
    const xlsxPath = await xlsxDl.path();
    expect(xlsxDl.suggestedFilename()).toMatch(/\.xlsx$/i);
    const xlsxBytes = fs.readFileSync(xlsxPath!);
    expect(xlsxBytes.length).toBeGreaterThan(20_000);
    // Verify genuine ZIP/OOXML magic header (PK)
    expect(xlsxBytes[0]).toBe(0x50);
    expect(xlsxBytes[1]).toBe(0x4b);

    // Download Complete School Package (.pdf)
    const [pdfDl] = await Promise.all([
      page.waitForEvent("download", { timeout: 60_000 }),
      page.getByRole("button", { name: /Download PDF/i }).click(),
    ]);
    const pdfPath = await pdfDl.path();
    expect(pdfDl.suggestedFilename()).toMatch(/\.pdf$/i);
    const pdfBytes = fs.readFileSync(pdfPath!);
    expect(pdfBytes.length).toBeGreaterThan(20_000);
    expect(pdfBytes.subarray(0, 4).toString("ascii")).toBe("%PDF");

    // Verify print media hides sidebar & nav chrome!
    await page.emulateMedia({ media: "print" });
    const asideHidden = await page.locator("aside").first().evaluate((el) => getComputedStyle(el).display === "none");
    expect(asideHidden).toBe(true);
    await page.emulateMedia({ media: "screen" });

    // Cross-school isolation: School B gets 404 on preview, XLSX, and PDF
    const ctxB = await browser.newContext();
    const pageB = await ctxB.newPage();
    await registerUI(pageB, "Iso B F7", "Principal B", emailB, password);
    const iso = await pageB.evaluate(async (pId) => {
      const csrfRes = await fetch("/api/v1/auth/csrf", { credentials: "include" });
      const csrfJson = await csrfRes.json();
      const m = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]+)/);
      const csrf = m ? decodeURIComponent(m[1]) : csrfJson.token;
      const body = JSON.stringify({ versionId: pId, scope: "COMPLETE_PACKAGE" });
      const headers = { "Content-Type": "application/json", "X-XSRF-TOKEN": csrf };
      const r1 = await fetch("/api/v1/reports/preview", { method: "POST", credentials: "include", headers, body });
      const r2 = await fetch("/api/v1/reports/export/xlsx", { method: "POST", credentials: "include", headers, body });
      const r3 = await fetch("/api/v1/reports/export/pdf", { method: "POST", credentials: "include", headers, body });
      return [r1.status, r2.status, r3.status];
    }, publishedId);
    expect(iso).toEqual([404, 404, 404]);
    await ctxB.close();

    expect(pageErrors).toHaveLength(0);
    console.log("F7_FIXTURE_A_UI_OK", {
      publishedId,
      xlsxFile: xlsxDl.suggestedFilename(),
      xlsxBytes: xlsxBytes.length,
      pdfFile: pdfDl.suggestedFilename(),
      pdfBytes: pdfBytes.length,
    });
  });
});
