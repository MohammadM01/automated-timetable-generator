import { test, expect, type Page } from "@playwright/test";
import * as fs from "node:fs";
import * as path from "node:path";

const BASE_URL = process.env.F5_BASE_URL ?? "http://127.0.0.1:5176";
const STATE_FILE = process.env.F5_STATE_FILE ?? path.resolve(process.cwd(), "f5-state.json");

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

async function checkNoOverflow(page: Page, label: string) {
  const { scrollW, clientW } = await page.evaluate(() => ({
    scrollW: document.documentElement.scrollWidth,
    clientW: document.documentElement.clientWidth,
  }));
  expect(scrollW, `Overflow on ${label}`).toBeLessThanOrEqual(clientW + 2);
}

async function registerUI(page: Page, schoolName: string, principalName: string, email: string, password: string) {
  await page.goto(`${BASE_URL}/register`);
  await page.getByLabel(/School name/i).fill(schoolName);
  await page.getByLabel(/Principal full name/i).fill(principalName);
  await page.getByLabel(/Work email/i).fill(email);
  await page.getByLabel(/^Password/i).fill(password);
  await page.getByRole("button", { name: /Create school workspace/i }).click();
  await expect(page).toHaveURL(/\/app\/dashboard/);
}

test.describe("Phase F5 — Real Generation, Comparison, Viewer, Fixture A & Restart Persistence", () => {
  test("F5.1 Canonical Fixture A full UI generate (3 alts), compare, 4 views, analytics, stale snapshot, isolation, cancel", async ({
    page,
    browser,
  }) => {
    test.setTimeout(240_000);
    const pageErrors: string[] = [];
    page.on("pageerror", (e) => pageErrors.push(e.message));

    const ts = Date.now();
    const emailA = `fixA.f5.${ts}@example.test`;
    const emailB = `isoB.f5.${ts}@example.test`;
    const password = "StrongPass#2026!";

    await page.setViewportSize({ width: 1440, height: 900 });
    await registerUI(page, "Canonical Fixture A School", "Canonical Principal", emailA, password);

    // Seed exact Canonical Fixture A (44T, 22C, 264A, 1,096P, 7 dbl, 8 locked, Mon-Thu=9, Fri=5, Sat=9, Sun=closed)
    const tSeed0 = Date.now();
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

        const yr = await api("POST", "/api/v1/academic-years", {
          label: "2027-2028",
          startDate: "2027-06-01",
          endDate: "2028-04-30",
        });
        if (yr.status !== 201) throw new Error(`Year failed ${yr.status}`);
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
          makeDay(1, 9, true),
          makeDay(2, 9, true),
          makeDay(3, 9, true),
          makeDay(4, 9, true),
          makeDay(5, 5, false),
          makeDay(6, 9, true),
          { dayOfWeek: 7, isWorkingDay: false, slots: [] },
        ];
        const cal = await api("PUT", `/api/v1/academic-years/${yearId}/calendar`, { days }, { "If-Match": '"cal-r0"' });
        if (cal.status !== 200 || cal.data.weeklyTeachingCapacity !== 50) throw new Error(`Cal failed ${cal.status}`);

        const stdIds: string[] = [];
        const classesByStd: string[][] = [];
        for (let i = 0; i < stdCodes.length; i++) {
          const s = await api("POST", `/api/v1/academic-years/${yearId}/standards`, {
            code: stdCodes[i],
            name: stdCodes[i],
            sortOrder: i + 1,
          });
          stdIds.push(s.data.id);
          const bulk = await api("POST", `/api/v1/academic-years/${yearId}/standards/${s.data.id}/class-sections/bulk`, {
            prefix: "G",
            startNumber: 1,
            count: divCounts[i],
          });
          classesByStd.push(bulk.data.items.map((x: { id: string }) => x.id));
        }

        const subjIds: string[] = [];
        for (let j = 0; j < subjCodes.length; j++) {
          const sr = await api("POST", "/api/v1/subjects", {
            code: subjCodes[j],
            name: `Subj ${subjCodes[j]}`,
            colorHex: subjColors[j],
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
            await api(
              "PUT",
              `/api/v1/academic-years/${yearId}/standards/${stdIds[i]}/subject-requirements/${subjIds[j]}`,
              { weeklyPeriods: w, blocks },
              { "If-None-Match": "*" }
            );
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
          const tr = await api("POST", "/api/v1/teachers", {
            teacherCode: `T${t}`,
            displayName: `Ref T${t}`,
            employmentType: "FULL_TIME",
          });
          const tid = tr.data.id as string;
          await api("PUT", `/api/v1/academic-years/${yearId}/teachers/${tid}/workload-policy`, {
            teachingEnabled: true,
            maxDailyPeriods: 6,
            maxWeeklyPeriods: 33,
            minFreePeriodsPerDay: 0,
          });
          const eg = await api("GET", `/api/v1/teachers/${tid}/eligibilities`);
          await api("PUT", `/api/v1/teachers/${tid}/eligibilities`, { eligibilities: eligs }, { "If-Match": eg.etag! });
          teacherIds.push(tid);
          remCap.push(30);
        }

        const singleTas: Array<[string, string, string]> = [];
        const doubleTas: Array<[string, string, string]> = [];
        let assigned = 0;
        for (let i = 0; i < stdCodes.length; i++) {
          for (const cid of classesByStd[i]) {
            for (let j = 0; j < subjCodes.length; j++) {
              const w = reqs[i][j];
              if (w === 0) continue;
              let chosen = -1;
              let best = -1;
              for (let k = 0; k < 44; k++) {
                if (remCap[k] >= w && remCap[k] > best) {
                  best = remCap[k];
                  chosen = k;
                }
              }
              if (chosen < 0) throw new Error(`No teacher for w=${w}`);
              const ar = await api("POST", `/api/v1/academic-years/${yearId}/teaching-assignments`, {
                classSectionId: cid,
                subjectId: subjIds[j],
                teacherId: teacherIds[chosen],
              });
              if (ar.status !== 201) throw new Error(`Assign failed ${ar.status}`);
              remCap[chosen] -= w;
              assigned += 1;
              if (j === 12) doubleTas.push([ar.data.id, cid, teacherIds[chosen]]);
              else if (j === 0) singleTas.push([ar.data.id, cid, teacherIds[chosen]]);
            }
          }
        }

        const slotId = (dow: number, tSeq: number) => {
          const d = cal.data.days.find((x: { dayOfWeek: number }) => x.dayOfWeek === dow);
          const s = d.slots.find((x: { slotType: string; teachingSequenceNo: number }) => x.slotType === "TEACHING" && x.teachingSequenceNo === tSeq);
          return s.id as string;
        };
        const usedCls = new Set<string>();
        const usedTch = new Set<string>();
        let ls = 0;
        let ld = 0;
        for (const [aid, cid, tid] of singleTas) {
          if (ls >= 4) break;
          if (usedCls.has(cid) || usedTch.has(tid)) continue;
          const r = await api("POST", `/api/v1/academic-years/${yearId}/locked-lessons`, {
            teachingAssignmentId: aid,
            startTimeSlotId: slotId(ls + 1, 1),
            durationPeriods: 1,
            lockReason: `CanS${ls}`,
          });
          if (r.status === 201) { usedCls.add(cid); usedTch.add(tid); ls += 1; }
        }
        for (const [aid, cid, tid] of doubleTas) {
          if (ld >= 2) break;
          if (usedCls.has(cid) || usedTch.has(tid)) continue;
          const r = await api("POST", `/api/v1/academic-years/${yearId}/locked-lessons`, {
            teachingAssignmentId: aid,
            startTimeSlotId: slotId(ld + 1, 4),
            durationPeriods: 2,
            lockReason: `CanD${ld}`,
          });
          if (r.status === 201) { usedCls.add(cid); usedTch.add(tid); ld += 1; }
        }

        return { yearId, assigned, ls, ld, principalId: prin.data.teacherId as string, firstTeacherId: teacherIds[1] };
      },
      { stdCodes: STD_CODES, divCounts: DIV_COUNTS, subjCodes: SUBJ_CODES, subjColors: SUBJ_COLORS, reqs: REQS }
    );
    console.log(`FIXTURE_A_SEEDED_MS=${Date.now() - tSeed0}`, JSON.stringify(seeded));
    expect(seeded.assigned).toBe(264);
    expect(seeded.ls).toBe(4);
    expect(seeded.ld).toBe(2);

    // 1. Dashboard shows exact 44T / 22C / 13S / 1,096 required & Open generation workspace button!
    await page.goto(`${BASE_URL}/app/dashboard`);
    await expect(page.getByText("1,096").first()).toBeVisible();
    await page.getByRole("link", { name: /Open generation workspace/i }).click();
    await expect(page).toHaveURL(/\/app\/generate/);
    await expect(page.getByText("1,096").first()).toBeVisible();
    await expect(page.getByText("Ready", { exact: true }).first()).toBeVisible();

    // 2. Generate 3 alternatives (Fast feasibility) via REAL frontend button!
    await page.getByLabel(/Alternatives/i).selectOption("3");
    await page.getByLabel(/Generation mode/i).selectOption("FEASIBILITY_ONLY");
    await page.getByLabel(/Time budget/i).selectOption("30");
    const tGen0 = Date.now();
    await page.getByRole("button", { name: /Generate timetables/i }).click();

    // Test refresh during/right after submission -> active job or history recovers cleanly!
    await expect(page.getByText(/View \(3\)/i).first()).toBeVisible({ timeout: 60_000 });
    const genUiMs = Date.now() - tGen0;
    console.log(`FIXTURE_A_GEN_UI_MS=${genUiMs}`);
    await page.reload();
    await expect(page.getByText(/View \(3\)/i).first()).toBeVisible();

    // Open JobDetailPage (Comparison + 4 Viewer Views + Analytics!)
    const tRender0 = Date.now();
    await page.getByRole("button", { name: /View \(3\)/i }).first().click();
    await expect(page).toHaveURL(/\/app\/generate\/jobs\/[0-9a-f-]+/);
    const jobId = page.url().split("/").pop()!;
    await expect(page.getByText(/Independently validated alternatives \(3\)/i)).toBeVisible();
    await expect(page.getByText(/0 violations/i).first()).toBeVisible();
    const renderMs = Date.now() - tRender0;
    console.log(`FIXTURE_A_DETAIL_RENDER_MS=${renderMs}`);

    // Verify exact 1,096 periods, 0 clashes, 22 classes, 44 teachers, 7 double blocks, 8 locked, short Friday, breaks, principal=2 via API + indexed checks
    const audit = await page.evaluate(async (jId) => {
      const meta = await (await fetch(`/api/v1/generation-jobs/${jId}/metadata`, { credentials: "include" })).json();
      const alts = await (await fetch(`/api/v1/generation-jobs/${jId}/alternatives`, { credentials: "include" })).json();
      const summary = [];
      for (const a of alts.items) {
        const pl = await (await fetch(`/api/v1/generation-jobs/${jId}/alternatives/${a.alternativeId}/placements`, { credentials: "include" })).json();
        const clsSlot = new Set<string>();
        const tchSlot = new Set<string>();
        let cClash = 0;
        let tClash = 0;
        let lockedP = 0;
        let doubles = 0;
        const prinTeacher = meta.teachers.find((t: { principalProfile: boolean }) => t.principalProfile);
        let prinLoad = 0;
        for (const l of pl.lessons) {
          if (l.durationPeriods === 2) doubles += 1;
          if (l.teacherId === prinTeacher.teacherId) prinLoad += l.durationPeriods;
          for (const s of l.occupiedSlotIds) {
            if (l.locked) lockedP += 1;
            const ck = `${l.classSectionId}:${s}`;
            const tk = `${l.teacherId}:${s}`;
            if (clsSlot.has(ck)) cClash += 1; else clsSlot.add(ck);
            if (tchSlot.has(tk)) tClash += 1; else tchSlot.add(tk);
          }
        }
        summary.push({
          code: a.alternativeCode,
          valid: a.valid,
          hardViolations: a.hardViolationCount,
          periodCount: pl.periodCount,
          lockedPeriods: lockedP,
          doubles,
          cClash,
          tClash,
          prinLoad,
          minDiv: a.minDiversityPct,
        });
      }
      const fri = meta.days.find((d: { dayOfWeek: number }) => d.dayOfWeek === 5);
      const friTeaching = fri.slots.filter((s: { slotType: string }) => s.slotType === "TEACHING").length;
      const monBreaks = meta.days.find((d: { dayOfWeek: number }) => d.dayOfWeek === 1).slots.filter((s: { slotType: string }) => s.slotType !== "TEACHING").length;
      return {
        classes: meta.classes.length,
        teachers: meta.teachers.length,
        assignments: meta.assignments.length,
        friTeaching,
        monBreaks,
        summary,
      };
    }, jobId);
    console.log("FIXTURE_A_AUDIT:", JSON.stringify(audit));
    expect(audit.classes).toBe(22);
    expect(audit.teachers).toBe(44);
    expect(audit.assignments).toBe(264);
    expect(audit.friTeaching).toBe(5);
    expect(audit.monBreaks).toBeGreaterThanOrEqual(2);
    expect(audit.summary).toHaveLength(3);
    for (const s of audit.summary) {
      expect(s.valid).toBe(true);
      expect(s.hardViolations).toBe(0);
      expect(s.periodCount).toBe(1096);
      expect(s.lockedPeriods).toBe(8);
      expect(s.doubles).toBe(7);
      expect(s.cClash).toBe(0);
      expect(s.tClash).toBe(0);
      expect(s.prinLoad).toBe(2);
    }

    // Exercise ALL 4 views + Compare + Analytics + Responsive!
    await page.getByRole("button", { name: /^Teacher view$/i }).click();
    await expect(page.getByLabel(/Select teacher timetable/i)).toBeVisible();
    await page.getByRole("button", { name: /^All classes$/i }).click();
    await expect(page.getByText(/22 class\(es\)/i)).toBeVisible();
    await page.getByRole("button", { name: /^All teachers$/i }).click();
    await expect(page.getByText(/44 teacher\(s\)/i)).toBeVisible();
    await page.getByRole("button", { name: /^Compare$/i }).click();
    await expect(page.getByText(/changed class-slot placement/i)).toBeVisible();
    await page.getByRole("button", { name: /^Analytics$/i }).click();
    await expect(page.getByText("1,096/1,096")).toBeVisible();
    await expect(page.getByText("0 clashes")).toBeVisible();
    await checkNoOverflow(page, "job-detail-1440");

    await page.setViewportSize({ width: 390, height: 844 });
    await page.getByRole("button", { name: /^Class view$/i }).click();
    await checkNoOverflow(page, "job-detail-390");
    await page.setViewportSize({ width: 1440, height: 900 });

    // Cancel check: submit a 2-stage optimized job then immediately cancel via UI confirmation!
    await page.goto(`${BASE_URL}/app/generate`);
    await page.getByLabel(/Generation mode/i).selectOption("TWO_STAGE_FEASIBILITY_THEN_OPTIMIZE");
    await page.getByLabel(/Time budget/i).selectOption("60");
    await page.getByLabel(/Alternatives/i).selectOption("5");
    await page.getByRole("button", { name: /Generate timetables/i }).click();
    const cancelBtn = page.getByRole("button", { name: /Cancel job/i });
    await expect(cancelBtn).toBeVisible({ timeout: 10_000 });
    await cancelBtn.click();
    await page.getByRole("button", { name: /Confirm cancel/i }).click();
    await expect(page.getByText(/Cancelled/i).first()).toBeVisible({ timeout: 15_000 });

    // Stale snapshot verification: rename a teacher (proving immutable V11 display label) AND update workload policy (bumping schedulingConfigRevision -> stale=true!)
    await page.evaluate(
      async ({ tid, yearId }) => {
        const csrfRes = await fetch("/api/v1/auth/csrf", { credentials: "include" });
        const csrfJson = await csrfRes.json();
        const m = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]+)/);
        const csrf = m ? decodeURIComponent(m[1]) : csrfJson.token;
        const g = await fetch(`/api/v1/teachers/${tid}`, { credentials: "include" });
        await fetch(`/api/v1/teachers/${tid}`, {
          method: "PATCH",
          credentials: "include",
          headers: { "Content-Type": "application/json", "X-XSRF-TOKEN": csrf, "If-Match": g.headers.get("etag")! },
          body: JSON.stringify({ displayName: "Renamed After Generation" }),
        });
        const pg = await fetch(`/api/v1/academic-years/${yearId}/teachers/${tid}/workload-policy`, { credentials: "include" });
        await fetch(`/api/v1/academic-years/${yearId}/teachers/${tid}/workload-policy`, {
          method: "PUT",
          credentials: "include",
          headers: { "Content-Type": "application/json", "X-XSRF-TOKEN": csrf, "If-Match": pg.headers.get("etag")! },
          body: JSON.stringify({ teachingEnabled: true, maxDailyPeriods: 6, maxWeeklyPeriods: 32, minFreePeriodsPerDay: 0 }),
        });
      },
      { tid: seeded.firstTeacherId, yearId: seeded.yearId }
    );

    await page.goto(`${BASE_URL}/app/generate/jobs/${jobId}`);
    await expect(page.getByText(/Read-only stale snapshot/i)).toBeVisible();
    await page.getByRole("button", { name: /^Teacher view$/i }).click();
    const tOptions = await page.getByLabel(/Select teacher timetable/i).textContent();
    expect(tOptions).toContain("Ref T1");
    expect(tOptions).not.toContain("Renamed After Generation");

    // Cross-school isolation: School B CANNOT read School A job, alternatives, or metadata!
    const ctxB = await browser.newContext();
    const pageB = await ctxB.newPage();
    await registerUI(pageB, "Isolation B F5", "Principal B", emailB, password);
    const iso = await pageB.evaluate(async (jId) => {
      const r1 = await fetch(`/api/v1/generation-jobs/${jId}`, { credentials: "include" });
      const r2 = await fetch(`/api/v1/generation-jobs/${jId}/alternatives`, { credentials: "include" });
      const r3 = await fetch(`/api/v1/generation-jobs/${jId}/metadata`, { credentials: "include" });
      return [r1.status, r2.status, r3.status];
    }, jobId);
    expect(iso).toEqual([404, 404, 404]);
    await ctxB.close();

    // Persist state for backend restart persistence test!
    fs.writeFileSync(STATE_FILE, JSON.stringify({ emailA, password, jobId, yearId: seeded.yearId }));
    expect(pageErrors).toHaveLength(0);
  });
});
