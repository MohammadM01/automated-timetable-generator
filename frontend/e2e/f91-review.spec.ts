import { test, expect } from "@playwright/test";
import * as fs from "node:fs";
import * as path from "node:path";

const BASE = process.env.F91_BASE_URL ?? "http://127.0.0.1:5173";
const OUT = path.resolve(process.cwd(), "..", "exports", "phase-f91-screenshots");

// Synthetic review credentials exclusively for local disposable V12 container (ism-f91-review-pg)
const REVIEW_EMAIL = "principal@f91-review.test";
const REVIEW_PASS = process.env.F91_REVIEW_PASS ?? "ReviewPass#2026!";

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

async function settle(page: import("@playwright/test").Page, ms = 400) {
  await page.waitForTimeout(ms);
}

test("Phase F9.1 — Seed Fixture A, verify authenticated pages, perf & capture 16 screenshots", async ({ page }) => {
  test.setTimeout(240_000);
  fs.mkdirSync(OUT, { recursive: true });
  const errors: string[] = [];
  page.on("pageerror", (e) => errors.push(e.message));

  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto(`${BASE}/register`);
  await page.getByLabel(/School name/i).fill("St. Xavier Model School (F9.1 Review)");
  await page.getByLabel(/Principal full name/i).fill("Dr. Meera Kulkarni");
  await page.getByLabel(/Work email/i).fill(REVIEW_EMAIL);
  await page.getByLabel(/^Password/i).fill(REVIEW_PASS);
  await page.getByRole("button", { name: /Create school workspace/i }).click();
  await expect(page).toHaveURL(/\/app\/dashboard/);

  // Seed Canonical Fixture A (44T / 22C / 264A / 1,096P / 7 doubles / 8 locked)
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
          code: subjCodes[j], name: subjCodes[j] === "LAB" ? "Science Lab" : `Subject ${subjCodes[j]}`,
          colorHex: subjColors[j], category: subjCodes[j] === "LAB" ? "PRACTICAL" : "CORE",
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
        const tr = await api("POST", "/api/v1/teachers", { teacherCode: `T${t}`, displayName: `Faculty T${t}`, employmentType: "FULL_TIME" });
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

  // Generate 2 alternatives so comparison view is real!
  await page.goto(`${BASE}/app/generate`);
  await expect(page.getByText("1,096").first()).toBeVisible();
  await page.getByLabel(/Alternatives/i).selectOption("2");
  await page.getByLabel(/Generation mode/i).selectOption("FEASIBILITY_ONLY");
  await page.getByRole("button", { name: /Generate timetables/i }).click();
  await expect(page.getByRole("button", { name: /View \(2\)/i }).first()).toBeVisible({ timeout: 60_000 });
  await settle(page, 400);
  await page.screenshot({ path: path.join(OUT, "06-generate-1440.png") });

  // Open job detail -> individual, consolidated, compare screenshots
  const tJobStart = Date.now();
  await page.getByRole("button", { name: /View \(2\)/i }).first().click();
  await expect(page.locator("table").first()).toBeVisible({ timeout: 15_000 });
  const jobRenderMs = Date.now() - tJobStart;
  await settle(page, 450);
  await page.screenshot({ path: path.join(OUT, "08-individual-timetable-1440.png") });

  await page.getByRole("button", { name: /^All classes$/i }).click();
  await expect(page.getByText(/22 class\(es\)/i)).toBeVisible();
  await settle(page, 350);
  await page.screenshot({ path: path.join(OUT, "09-consolidated-timetable-1440.png") });

  await page.getByRole("button", { name: /^Compare$/i }).click();
  await settle(page, 450);
  await page.screenshot({ path: path.join(OUT, "07-compare-1440.png") });

  // Create draft, select unlocked lesson for smart suggestions, capture Editor, then Publish!
  await page.getByRole("button", { name: /Create editable draft/i }).click();
  await page.getByLabel(/Draft name/i).fill("Official AY 2027–28 Draft");
  await page.getByRole("dialog").getByRole("button", { name: /^Create draft$/i }).click();
  await expect(page).toHaveURL(/\/app\/timetables\/[0-9a-f-]+/);
  const draftUrl = page.url();
  await page.locator("table button.ism-lesson-card[draggable='true']").first().click();
  await expect(page.getByText(/Smart suggestions/i)).toBeVisible();
  await settle(page, 450);
  await page.screenshot({ path: path.join(OUT, "10-editor-1440.png") });

  // Dark mode Editor
  await page.getByRole("button", { name: /Switch to dark/i }).click();
  await settle(page, 300);
  await page.screenshot({ path: path.join(OUT, "13-editor-dark-1440.png") });

  // Mobile Editor
  await page.getByRole("button", { name: /Switch to light/i }).click();
  await page.setViewportSize({ width: 390, height: 844 });
  await settle(page, 300);
  await page.screenshot({ path: path.join(OUT, "15-editor-mobile-390.png") });
  await page.setViewportSize({ width: 1440, height: 900 });

  // Publish official timetable
  await page.keyboard.press("Escape");
  await page.getByRole("button", { name: /^Publish$/i }).click();
  await page.getByLabel(/Release note/i).fill("Official School Release");
  await page.getByRole("dialog").getByRole("button", { name: /Confirm publish/i }).click();
  await expect(page.getByText("PUBLISHED", { exact: true }).first()).toBeVisible();

  // Dashboard (light, dark, mobile, Ctrl+K)
  const tDash = Date.now();
  await page.goto(`${BASE}/app/dashboard`);
  await expect(page.getByText("PUBLISHED v2")).toBeVisible({ timeout: 10_000 });
  const dashMs = Date.now() - tDash;
  await settle(page, 450);
  await page.screenshot({ path: path.join(OUT, "01-dashboard-1440.png") });

  // Ctrl+K Command Palette screenshot
  await page.keyboard.press("Control+k");
  await expect(page.getByRole("dialog", { name: /Command palette/i })).toBeVisible();
  await settle(page, 250);
  await page.screenshot({ path: path.join(OUT, "16-command-palette-1440.png") });
  await page.keyboard.press("Escape");

  // Dark Dashboard
  await page.getByRole("button", { name: "Switch to dark mode", exact: true }).click();
  await settle(page, 300);
  await page.screenshot({ path: path.join(OUT, "12-dashboard-dark-1440.png") });
  await page.getByRole("button", { name: "Switch to light mode", exact: true }).click();

  // Mobile Dashboard
  await page.setViewportSize({ width: 390, height: 844 });
  await settle(page, 300);
  await page.screenshot({ path: path.join(OUT, "14-dashboard-mobile-390.png") });
  await page.setViewportSize({ width: 1440, height: 900 });

  // Management & Reports screenshots
  await page.goto(`${BASE}/app/teachers`);
  await expect(page.getByText(/Faculty T1/i).first()).toBeVisible();
  await settle(page, 350);
  await page.screenshot({ path: path.join(OUT, "02-teachers-1440.png") });

  await page.goto(`${BASE}/app/calendar`);
  await settle(page, 450);
  await page.screenshot({ path: path.join(OUT, "03-calendar-1440.png") });

  await page.goto(`${BASE}/app/curriculum`);
  await settle(page, 450);
  await page.screenshot({ path: path.join(OUT, "04-curriculum-1440.png") });

  await page.goto(`${BASE}/app/assignments`);
  await settle(page, 450);
  await page.screenshot({ path: path.join(OUT, "05-assignments-1440.png") });

  await page.goto(`${BASE}/app/reports`);
  await expect(page.getByText("1,096/1,096")).toBeVisible({ timeout: 20_000 });
  await settle(page, 450);
  await page.screenshot({ path: path.join(OUT, "11-reports-1440.png") });

  expect(errors).toHaveLength(0);
  console.log("F91_QA_OK", { draftUrl, dashMs, jobRenderMs, reviewEmail: REVIEW_EMAIL });
});
