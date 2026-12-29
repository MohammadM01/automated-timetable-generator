import { test, expect, type Page } from "@playwright/test";
import * as fs from "node:fs";
import * as path from "node:path";

const BASE_URL = process.env.F6_BASE_URL ?? "http://127.0.0.1:5177";
const STATE_FILE = process.env.F6_STATE_FILE ?? path.resolve(process.cwd(), "f6-state.json");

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

test.describe("Phase F6 — Manual Editing, Undo/Redo, Versioning & Publication", () => {
  test("F6.1 Canonical Fixture A full lifecycle through real UI", async ({ page, browser }) => {
    test.setTimeout(240_000);
    const pageErrors: string[] = [];
    page.on("pageerror", (e) => pageErrors.push(e.message));

    const ts = Date.now();
    const emailA = `fixA.f6.${ts}@example.test`;
    const emailB = `isoB.f6.${ts}@example.test`;
    const password = "StrongPass#2026!";

    await page.setViewportSize({ width: 1440, height: 900 });
    await registerUI(page, "Fixture A F6 School", "Principal F6", emailA, password);

    const seeded = await page.evaluate(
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
        return { yearId };
      },
      { stdCodes: STD_CODES, divCounts: DIV_COUNTS, subjCodes: SUBJ_CODES, subjColors: SUBJ_COLORS, reqs: REQS }
    );

    // 1. Generate 1 alternative via real /app/generate button
    await page.goto(`${BASE_URL}/app/generate`);
    await expect(page.getByText("1,096").first()).toBeVisible();
    await page.getByLabel(/Alternatives/i).selectOption("1");
    await page.getByLabel(/Generation mode/i).selectOption("FEASIBILITY_ONLY");
    await page.getByRole("button", { name: /Generate timetables/i }).click();
    await expect(page.getByRole("button", { name: /View \(1\)/i }).first()).toBeVisible({ timeout: 60_000 });
    await page.getByRole("button", { name: /View \(1\)/i }).first().click();

    // 2. Create editable draft from generated alternative!
    await page.getByRole("button", { name: /Create editable draft/i }).click();
    await page.getByLabel(/Draft name/i).fill("Fixture A Term 1 Draft");
    await page.getByRole("dialog").getByRole("button", { name: /^Create draft$/i }).click();
    await expect(page).toHaveURL(/\/app\/timetables\/[0-9a-f-]+/);
    const draftId = page.url().split("/").pop()!;
    await expect(page.getByText(/Fixture A Term 1 Draft/i)).toBeVisible();

    // 3. Select first unlocked lesson button in Class View -> verify Smart suggestions -> apply 1 valid edit!
    const unlockedBtn = page.locator("table button.ism-lesson-card:not([draggable='false'])").first();
    await unlockedBtn.click();
    await expect(page.getByText(/Smart suggestions/i)).toBeVisible();
    const firstSuggestion = page.locator("div.space-y-2 button", { hasText: /MOVE|SWAP/ }).first();
    await expect(firstSuggestion).toBeVisible({ timeout: 10_000 });
    await firstSuggestion.click();
    await expect(page.getByText(/1 manual edit\(s\)/i)).toBeVisible();

    // 4. Undo -> refresh browser -> Redo persists!
    await page.getByRole("button", { name: /^Undo$/i }).click();
    await expect(page.getByText(/0 manual edit\(s\)/i)).toBeVisible();
    await page.reload();
    await expect(page.getByRole("button", { name: /^Redo$/i })).toBeEnabled();
    await page.getByRole("button", { name: /^Redo$/i }).click();
    await expect(page.getByText(/1 manual edit\(s\)/i)).toBeVisible();

    // 5. Verify all 4 views + analytics!
    await page.getByRole("button", { name: /^Teacher view$/i }).click();
    await page.getByRole("button", { name: /^All classes$/i }).click();
    await expect(page.getByText(/22 class\(es\)/i)).toBeVisible();
    await page.getByRole("button", { name: /^All teachers$/i }).click();
    await expect(page.getByText(/44 teacher\(s\)/i)).toBeVisible();
    await page.getByRole("button", { name: /^Analytics$/i }).click();
    await expect(page.getByText("1,096/1,096")).toBeVisible();
    await expect(page.getByText("0 clashes")).toBeVisible();

    // 6. Publish official school timetable!
    await page.getByRole("button", { name: /^Publish$/i }).click();
    await page.getByLabel(/Release note/i).fill("Fixture A Official Release");
    await page.getByRole("dialog").getByRole("button", { name: /Confirm publish/i }).click();
    await expect(page).toHaveURL(/\/app\/timetables\/[0-9a-f-]+/);
    const publishedId = page.url().split("/").pop()!;
    await expect(page.getByText("PUBLISHED", { exact: true }).first()).toBeVisible();

    // 7. Cross-school isolation: School B gets 404
    const ctxB = await browser.newContext();
    const pageB = await ctxB.newPage();
    await registerUI(pageB, "Iso B F6", "Principal B", emailB, password);
    const iso = await pageB.evaluate(async ({ dId, pId }) => {
      const r1 = await fetch(`/api/v1/timetables/${dId}`, { credentials: "include" });
      const r2 = await fetch(`/api/v1/timetables/${pId}`, { credentials: "include" });
      return [r1.status, r2.status];
    }, { dId: draftId, pId: publishedId });
    expect(iso).toEqual([404, 404]);
    await ctxB.close();

    fs.writeFileSync(STATE_FILE, JSON.stringify({ emailA, password, draftId, publishedId, yearId: seeded.yearId }));
    expect(pageErrors).toHaveLength(0);
    console.log("F6_FIXTURE_A_UI_OK", { draftId, publishedId });
  });
});
