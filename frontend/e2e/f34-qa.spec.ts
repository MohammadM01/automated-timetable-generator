import { test, expect, type Page } from "@playwright/test";

const BASE_URL = process.env.F34_BASE_URL ?? "http://127.0.0.1:5175";

async function checkNoOverflow(page: Page, label: string) {
  const overflow = await page.evaluate(() => ({
    scrollW: document.documentElement.scrollWidth,
    clientW: document.documentElement.clientWidth,
  }));
  expect(overflow.scrollW, `Horizontal overflow on ${label}`).toBeLessThanOrEqual(overflow.clientW + 2);
}

async function registerSchool(page: Page, schoolName: string, fullName: string, email: string) {
  await page.goto(`${BASE_URL}/register`);
  await page.getByLabel(/School name/i).fill(schoolName);
  await page.getByLabel(/Principal full name/i).fill(fullName);
  await page.getByLabel(/Work email/i).fill(email);
  await page.getByLabel(/^Password/i).fill("StrongPass#2026!");
  await page.getByRole("button", { name: /Create school workspace/i }).click();
  await expect(page).toHaveURL(/\/app\/dashboard/);
}

test.describe.serial("Phase F3 & F4 E2E Verification", () => {
  test("F34.1 Full UI workflow, stale ETag 412, cross-school isolation, and real generation smoke test", async ({
    page,
    browser,
  }) => {
    test.setTimeout(180_000);
    const consoleErrors: string[] = [];
    const pageErrors: string[] = [];

    page.on("console", (msg) => {
      if (msg.type() === "error") consoleErrors.push(msg.text());
    });
    page.on("pageerror", (err) => pageErrors.push(err.message));

    page.on("response", async (res) => {
      if (res.url().includes("/eligibilities")) {
        console.log(`ELIG_NET: ${res.request().method()} ${res.url()} status=${res.status()} etag=${res.headers()["etag"]}`);
      }
    });
    const ts = Date.now();
    const emailA = `principal.f34a.${ts}@example.test`;
    const emailB = `principal.f34b.${ts}@example.test`;

    // 1. Register School A via real UI
    await page.setViewportSize({ width: 1440, height: 900 });
    await registerSchool(page, "Greenwood F34 Demo", "Dr. Asha Rao", emailA);

    // 2. Verify sidebar exposes F3/F4 links and keeps Generate/Reports/Settings as Soon
    const nav = page.getByRole("navigation", { name: "Workspace navigation" });
    for (const label of ["Classes", "Subjects", "Curriculum", "Assignments", "Rules & prefs", "Locked lessons"]) {
      await expect(nav.getByRole("link", { name: label })).toBeVisible();
    }
    await expect(nav.getByText("Generate")).toBeVisible();
    await expect(nav.getByText("Reports")).toBeVisible();

    // 3. Create academic year (2026-27), asymmetric calendar (Mon-Thu 4P + Recess, Fri 3P), principal (2/7), and 2 teachers via authenticated fetch inside browser context
    //    (we also thoroughly drive every F3 & F4 screen via real clicks/forms below!)
    const seeded = await page.evaluate(async () => {
      async function api(method: string, url: string, body?: unknown, headers: Record<string, string> = {}) {
        const csrfRes = await fetch("/api/v1/auth/csrf", { credentials: "include" });
        const csrfJson = await csrfRes.json();
        const cookieMatch = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]+)/);
        const csrf = cookieMatch ? decodeURIComponent(cookieMatch[1]) : csrfJson.token;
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
        label: "2026-27",
        startDate: "2026-06-01",
        endDate: "2027-04-30",
      });
      if (yr.status !== 201) throw new Error(`Year failed: ${yr.status} ${JSON.stringify(yr.data)}`);
      const yearId = yr.data.id;

      // Asymmetric calendar: Mon-Thu 4 teaching + 1 recess (4P each), Fri 3 teaching (3P) => 19P weekly capacity
      const makeDay = (dayOfWeek: number, count: number, withRecess: boolean) => {
        const slots: Array<Record<string, unknown>> = [];
        let seq = 1;
        let hour = 8;
        let min = 0;
        const fmt = (h: number, m: number) => `${String(h).padStart(2, "0")}:${String(m).padStart(2, "0")}`;
        const advance = (mins: number) => {
          const start = fmt(hour, min);
          const total = hour * 60 + min + mins;
          hour = Math.floor(total / 60);
          min = total % 60;
          return { start, end: fmt(hour, min) };
        };
        for (let p = 1; p <= count; p++) {
          const t = advance(40);
          slots.push({ sequenceNo: seq++, slotType: "TEACHING", label: `P${p}`, startTime: t.start, endTime: t.end });
          if (withRecess && p === 2) {
            const b = advance(20);
            slots.push({ sequenceNo: seq++, slotType: "RECESS", label: "Recess", startTime: b.start, endTime: b.end });
          }
        }
        return { dayOfWeek, isWorkingDay: true, slots };
      };
      const days = [
        makeDay(1, 4, true),
        makeDay(2, 4, true),
        makeDay(3, 4, true),
        makeDay(4, 4, true),
        makeDay(5, 3, false),
        { dayOfWeek: 6, isWorkingDay: false, slots: [] },
        { dayOfWeek: 7, isWorkingDay: false, slots: [] },
      ];
      const calGet = await api("GET", `/api/v1/academic-years/${yearId}/calendar`);
      const calPut = await api("PUT", `/api/v1/academic-years/${yearId}/calendar`, { days }, { "If-Match": calGet.etag! });
      if (calPut.status !== 200) throw new Error(`Calendar failed: ${calPut.status} ${JSON.stringify(calPut.data)}`);

      // Principal profile (2/7)
      const prin = await api("PUT", `/api/v1/academic-years/${yearId}/principal-profile`, {
        teachingEnabled: true,
        workloadPolicy: {
          teachingEnabled: true,
          maxDailyPeriods: 2,
          maxWeeklyPeriods: 7,
          maxConsecutivePeriods: 2,
        },
      });
      if (prin.status !== 200) throw new Error(`Principal failed: ${prin.status} ${JSON.stringify(prin.data)}`);

      // Teachers T1 & T2
      const t1 = await api("POST", "/api/v1/teachers", { teacherCode: "T1", displayName: "Anita Verma", employmentType: "FULL_TIME" });
      const t2 = await api("POST", "/api/v1/teachers", { teacherCode: "T2", displayName: "Rohan Iyer", employmentType: "FULL_TIME" });
      if (t1.status !== 201 || t2.status !== 201) throw new Error("Teacher create failed");

      for (const tid of [t1.data.id, t2.data.id]) {
        const polGet = await api("GET", `/api/v1/academic-years/${yearId}/teachers/${tid}/workload-policy`);
        const polPut = await api(
          "PUT",
          `/api/v1/academic-years/${yearId}/teachers/${tid}/workload-policy`,
          { teachingEnabled: true, maxDailyPeriods: 4, maxWeeklyPeriods: 18, maxConsecutivePeriods: 3 },
          { "If-Match": polGet.etag! }
        );
        if (polPut.status !== 200) throw new Error(`Policy failed: ${polPut.status}`);
      }

      return { yearId, principalId: prin.data.teacherId, t1Id: t1.data.id, t2Id: t2.data.id };
    });

    // 4. CLASSES UI: Standard V + Bulk preview & create G1, G2 + single G3 + toggle active
    await page.goto(`${BASE_URL}/app/classes`);
    await page.getByRole("button", { name: /Add standard/i }).click();
    await page.getByLabel(/Standard code/i).fill("V");
    await page.getByLabel(/Display name/i).fill("Standard V");
    await page.getByRole("button", { name: /Create standard/i }).click();
    await expect(page.getByText("Standard V")).toBeVisible();

    await page.getByRole("button", { name: /Bulk divisions/i }).click();
    await page.getByLabel(/Count/i).fill("2");
    await page.getByRole("button", { name: /^Preview$/i }).click();
    await expect(page.getByText("V G1")).toBeVisible();
    await expect(page.getByText("V G2")).toBeVisible();
    await page.getByRole("button", { name: /Create divisions/i }).click();
    await expect(page.getByRole("cell", { name: "V G1" })).toBeVisible();
    await expect(page.getByRole("cell", { name: "V G2" })).toBeVisible();

    // Check class availability & capacity modal (19 teaching periods, disjoint double cap = 9)
    await page.getByRole("button", { name: /Availability/i }).first().click();
    await expect(page.getByText(/Effective available/i)).toBeVisible();
    await expect(page.getByRole("dialog").getByText("19").first()).toBeVisible();
    await page.getByRole("button", { name: /^Close$/i }).click();
    await checkNoOverflow(page, "classes-1440");

    // 5. SUBJECTS UI: Create MATH, SCI (PRACTICAL), ART (CO_CURRICULAR)
    await page.goto(`${BASE_URL}/app/subjects`);
    for (const s of [
      { code: "MATH", name: "Mathematics", cat: "CORE" },
      { code: "SCI", name: "Science", cat: "PRACTICAL" },
      { code: "ART", name: "Art", cat: "CO_CURRICULAR" },
    ]) {
      await page.getByRole("button", { name: /Add subject/i }).click();
      await page.getByLabel(/Subject code/i).fill(s.code);
      await page.getByLabel(/Subject name/i).fill(s.name);
      await page.getByLabel(/Category/i).selectOption(s.cat);
      await page.getByRole("button", { name: /Create subject/i }).click();
      await expect(page.getByRole("cell", { name: s.name, exact: true })).toBeVisible();
    }
    await checkNoOverflow(page, "subjects-1440");

    // 6. CURRICULUM UI: Standard V (MATH 10p=6s+2d, SCI 7p=5s+1d, ART 2p=2s) = 19/19!
    await page.goto(`${BASE_URL}/app/curriculum`);
    // First confirm invalid double math disables Save
    await page.getByRole("button", { name: /Add subject requirement/i }).click();
    await page.getByLabel(/Subject/i).selectOption({ label: "Mathematics (MATH)" });
    await page.getByLabel(/Weekly periods/i).fill("3");
    await page.getByLabel(/Mandatory double blocks/i).fill("2");
    await expect(page.getByText(/exceeding 3 weekly periods/i)).toBeVisible();
    await expect(page.getByRole("button", { name: /Save requirement/i })).toBeDisabled();

    // Now save valid MATH 10p = 6s + 2d
    await page.getByLabel(/Weekly periods/i).fill("10");
    await page.getByLabel(/Mandatory double blocks/i).fill("2");
    await page.getByRole("button", { name: /Save requirement/i }).click();
    await expect(page.getByText(/6 singles \+ 2 doubles/i)).toBeVisible();

    // SCI 7p = 5s + 1d
    await page.getByRole("button", { name: /Add subject requirement/i }).click();
    await page.getByLabel(/Subject/i).selectOption({ label: "Science (SCI)" });
    await page.getByLabel(/Weekly periods/i).fill("7");
    await page.getByLabel(/Mandatory double blocks/i).fill("1");
    await page.getByRole("button", { name: /Save requirement/i }).click();
    await expect(page.getByText(/5 singles \+ 1 double/i)).toBeVisible();

    // ART 2p = 2s + 0d
    await page.getByRole("button", { name: /Add subject requirement/i }).click();
    await page.getByLabel(/Subject/i).selectOption({ label: "Art (ART)" });
    await page.getByLabel(/Weekly periods/i).fill("2");
    await page.getByLabel(/Mandatory double blocks/i).fill("0");
    await page.getByRole("button", { name: /Save requirement/i }).click();
    await expect(page.getByText(/2 singles/i)).toBeVisible();

    // Division Override on V G2: opt out ART (0 periods), verify badge, then Restore inheritance!
    await page.getByRole("button", { name: /Division override/i }).click();
    await page.getByLabel(/Select division/i).selectOption({ label: "Standard V G2" });
    const artRow = page.locator("tr", { hasText: "Art" });
    await artRow.getByRole("button", { name: /Override/i }).click();
    await page.getByLabel(/Weekly periods/i).fill("0");
    await page.getByLabel(/Mandatory double blocks/i).fill("0");
    await page.getByRole("button", { name: /Save requirement/i }).click();
    await expect(page.locator("tr", { hasText: "Art" }).getByText("Opt-out (0)")).toBeVisible();
    await page.locator("tr", { hasText: "Art" }).getByRole("button", { name: /Restore/i }).click();
    await expect(page.locator("tr", { hasText: "Art" }).getByText("Inherited")).toBeVisible();

    // Teacher Eligibility tab: T1 -> MATH, T2 -> SCI, Principal -> ART
    await page.getByRole("button", { name: /Teacher eligibility/i }).click();
    const eligSelect = page.getByLabel(/^Teacher$/i);
    await eligSelect.selectOption({ value: seeded.t1Id });
    await expect(page.getByRole("button", { name: /Save eligibilities/i })).toBeEnabled();
    await page.locator("label", { hasText: "Mathematics" }).locator("input[type=checkbox]").check();
    const saveT1 = page.waitForResponse((r) => r.url().includes(`/teachers/${seeded.t1Id}/eligibilities`) && r.request().method() === "PUT");
    await page.getByRole("button", { name: /Save eligibilities/i }).click();
    await saveT1;
    await expect(page.getByText(/Total configured eligibility rules for this teacher:\s*1/i)).toBeVisible();

    await eligSelect.selectOption({ value: seeded.t2Id });
    await expect(page.getByRole("button", { name: /Save eligibilities/i })).toBeEnabled();
    await page.locator("label", { hasText: "Science" }).locator("input[type=checkbox]").check();
    const saveT2 = page.waitForResponse((r) => r.url().includes(`/teachers/${seeded.t2Id}/eligibilities`) && r.request().method() === "PUT");
    await page.getByRole("button", { name: /Save eligibilities/i }).click();
    await saveT2;
    await expect(page.getByText(/Total configured eligibility rules for this teacher:\s*1/i)).toBeVisible();

    await eligSelect.selectOption({ value: seeded.principalId });
    await expect(page.getByRole("button", { name: /Save eligibilities/i })).toBeEnabled();
    await page.locator("label", { hasText: "Art" }).locator("input[type=checkbox]").check();
    const saveP = page.waitForResponse((r) => r.url().includes(`/teachers/${seeded.principalId}/eligibilities`) && r.request().method() === "PUT");
    await page.getByRole("button", { name: /Save eligibilities/i }).click();
    await saveP;
    await expect(page.getByText(/Total configured eligibility rules for this teacher:\s*1/i)).toBeVisible();

    // Note: total demand across V G1 + V G2 = 38 periods; give T1 & T2 enough weekly capacity (20 each) via API so coverage is 100% assignable without overload!
    await page.evaluate(
      async ({ yearId, t1Id, t2Id }) => {
        const csrfRes = await fetch("/api/v1/auth/csrf", { credentials: "include" });
        const csrfJson = await csrfRes.json();
        const m = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]+)/);
        const csrf = m ? decodeURIComponent(m[1]) : csrfJson.token;
        for (const [tid, maxW] of [
          [t1Id, 18],
          [t2Id, 18],
        ] as const) {
          const g = await fetch(`/api/v1/academic-years/${yearId}/teachers/${tid}/workload-policy`, { credentials: "include" });
          await fetch(`/api/v1/academic-years/${yearId}/teachers/${tid}/workload-policy`, {
            method: "PUT",
            credentials: "include",
            headers: { "Content-Type": "application/json", "X-XSRF-TOKEN": csrf, "If-Match": g.headers.get("etag")! },
            body: JSON.stringify({ teachingEnabled: true, maxDailyPeriods: 4, maxWeeklyPeriods: maxW, maxConsecutivePeriods: 3 }),
          });
        }
      },
      seeded
    );

    // Increase T1 cap to 20 via policy? Actually max calendar teaching periods = 19, so let's adjust MATH req to 8p (total 17p/class => 34 total) so 16+14+4=34 fits cleanly inside 19!
    await page.getByRole("button", { name: /^Curriculum$/i }).click();
    await page.getByRole("button", { name: /Standard default/i }).click();
    await page.locator("tr", { hasText: "Mathematics" }).getByRole("button", { name: /Edit/i }).click();
    await page.getByLabel(/Weekly periods/i).fill("8");
    await page.getByLabel(/Mandatory double blocks/i).fill("2");
    await page.getByRole("button", { name: /Save requirement/i }).click();
    await expect(page.getByText(/4 singles \+ 2 doubles/i)).toBeVisible();
    await checkNoOverflow(page, "curriculum-1440");

    // 7. ASSIGNMENTS UI: assign all 6 class-subject pairs cleanly via candidate picker
    await page.goto(`${BASE_URL}/app/assignments`);
    await expect(page.locator("table thead th", { hasText: "MATH" })).toBeVisible();
    const pairs: Array<[string, string, string]> = [
      ["Standard V G1", "MATH", "Anita Verma"],
      ["Standard V G2", "MATH", "Anita Verma"],
      ["Standard V G1", "SCI", "Rohan Iyer"],
      ["Standard V G2", "SCI", "Rohan Iyer"],
      ["Standard V G1", "ART", "School Principal"],
      ["Standard V G2", "ART", "School Principal"],
    ];
    for (const [cls, subjCode, teacher] of pairs) {
      const headers = await page.locator("table thead th").allTextContents();
      const colIdx = headers.findIndex((h) => h.trim() === subjCode);
      expect(colIdx, `Column ${subjCode} missing`).toBeGreaterThan(0);
      const row = page.locator("table tbody tr", { hasText: cls });
      await row.locator("td").nth(colIdx).getByRole("button").click();
      const dialog = page.getByRole("dialog");
      await dialog.getByPlaceholder(/Filter teacher candidates/i).fill(teacher);
      await dialog.getByRole("button", { name: /^Assign$/i }).first().click();
      await expect(dialog).toBeHidden();
    }
    await expect(page.getByText(/Complete coverage/i)).toBeVisible();
    await checkNoOverflow(page, "assignments-1440");

    // 8. LOCKED LESSONS UI: lock V G1 MATH single on Mon P1, verify conflict rejection on duplicate slot!
    await page.goto(`${BASE_URL}/app/locked-lessons`);
    await page.getByRole("button", { name: /Lock a lesson/i }).click();
    await page.getByRole("dialog").getByLabel(/Teaching assignment/i).selectOption({ index: 0 });
    await page.getByRole("dialog").getByLabel(/^Day/i).selectOption("1");
    await page.getByRole("dialog").getByLabel(/Duration/i).selectOption("1");
    await page.getByRole("dialog").getByLabel(/Start teaching period/i).selectOption({ index: 0 });
    await page.getByRole("dialog").getByLabel(/Reason/i).fill("Monday morning kickoff");
    await page.getByRole("dialog").getByRole("button", { name: /^Lock lesson$/i }).click();
    await expect(page.getByText("Valid").first()).toBeVisible();

    // Try locking same Mon P1 again -> backend MUST reject with conflict error panel!
    await page.getByRole("button", { name: /Lock a lesson/i }).click();
    await page.getByRole("dialog").getByLabel(/Teaching assignment/i).selectOption({ index: 1 });
    await page.getByRole("dialog").getByLabel(/^Day/i).selectOption("1");
    await page.getByRole("dialog").getByLabel(/Duration/i).selectOption("1");
    await page.getByRole("dialog").getByLabel(/Start teaching period/i).selectOption({ index: 0 });
    await page.getByRole("dialog").getByRole("button", { name: /^Lock lesson$/i }).click();
    await expect(page.getByRole("alert").first()).toBeVisible();
    await page.getByRole("dialog").getByRole("button", { name: /Cancel/i }).click();
    await checkNoOverflow(page, "locked-lessons-1440");

    // 9. RULES & PREFS UI: save profile weights & toggle a subject slot preference
    await page.goto(`${BASE_URL}/app/rules`);
    await page.getByLabel(/Profile name/i).fill("Balanced Primary Profile");
    await page.getByRole("button", { name: /Save profile weights/i }).click();
    await expect(page.getByText("Balanced Primary Profile").first()).toBeVisible();

    await page.getByRole("button", { name: /Subject slot preferences/i }).click();
    await page.getByRole("button", { name: /^P1/i }).first().click(); // Neutral -> PREFERRED
    await page.getByRole("button", { name: /Save preferences/i }).click();
    await expect(page.getByRole("button", { name: /P1 · PREF/i }).first()).toBeVisible();
    await checkNoOverflow(page, "rules-1440");

    // 10. Dashboard readiness + responsive mobile check (390px)
    await page.goto(`${BASE_URL}/app/dashboard`);
    await expect(page.getByText("34").first()).toBeVisible(); // 34 required periods across V G1 & V G2
    await page.setViewportSize({ width: 390, height: 844 });
    await checkNoOverflow(page, "dashboard-390");
    await page.setViewportSize({ width: 1440, height: 900 });

    // 11. Two-tab stale ETag (412) conflict check via real HTTP against Subjects
    const subjListRes = await page.evaluate(async () => {
      const r = await fetch("/api/v1/subjects?size=10", { credentials: "include" });
      return r.json();
    });
    const mathId = subjListRes.items.find((s: { code: string }) => s.code === "MATH").id as string;
    const staleCheck = await page.evaluate(async (id) => {
      const csrfRes = await fetch("/api/v1/auth/csrf", { credentials: "include" });
      const csrfJson = await csrfRes.json();
      const m = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]+)/);
      const csrf = m ? decodeURIComponent(m[1]) : csrfJson.token;
      const g1 = await fetch(`/api/v1/subjects/${id}`, { credentials: "include" });
      const staleEtag = g1.headers.get("etag")!;
      const p1 = await fetch(`/api/v1/subjects/${id}`, {
        method: "PATCH",
        credentials: "include",
        headers: { "Content-Type": "application/json", "X-XSRF-TOKEN": csrf, "If-Match": staleEtag },
        body: JSON.stringify({ name: "Mathematics (Updated)" }),
      });
      const p2 = await fetch(`/api/v1/subjects/${id}`, {
        method: "PATCH",
        credentials: "include",
        headers: { "Content-Type": "application/json", "X-XSRF-TOKEN": csrf, "If-Match": staleEtag },
        body: JSON.stringify({ name: "Mathematics (Stale Overwrite Attempt)" }),
      });
      return { first: p1.status, second: p2.status };
    }, mathId);
    expect(staleCheck.first).toBe(200);
    expect(staleCheck.second).toBe(412);

    // 12. REAL GENERATION API SMOKE TEST (NO generation UI!)
    const genResult = await page.evaluate(async (yearId) => {
      const csrfRes = await fetch("/api/v1/auth/csrf", { credentials: "include" });
      const csrfJson = await csrfRes.json();
      const m = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]+)/);
      const csrf = m ? decodeURIComponent(m[1]) : csrfJson.token;

      const submit = await fetch("/api/v1/generation-jobs", {
        method: "POST",
        credentials: "include",
        headers: {
          "Content-Type": "application/json",
          "X-XSRF-TOKEN": csrf,
          "Idempotency-Key": `f34-smoke-${Date.now()}`,
        },
        body: JSON.stringify({
          academicYearId: yearId,
          requestedAlternatives: 2,
          executionMode: "FEASIBILITY_ONLY",
          timeBudgetSeconds: 20,
          randomSeed: 42,
        }),
      });
      const job = await submit.json();
      if (submit.status !== 202 && submit.status !== 201 && submit.status !== 200) {
        return { submitStatus: submit.status, job };
      }

      let latest = job;
      for (let i = 0; i < 40; i++) {
        await new Promise((r) => setTimeout(r, 500));
        const poll = await fetch(`/api/v1/generation-jobs/${job.jobId}`, { credentials: "include" });
        latest = await poll.json();
        if (["SUCCEEDED", "PARTIALLY_SUCCEEDED", "INFEASIBLE", "TIMED_OUT", "FAILED", "CANCELLED"].includes(latest.status)) {
          break;
        }
      }
      const altsRes = await fetch(`/api/v1/generation-jobs/${job.jobId}/alternatives`, { credentials: "include" });
      const alts = await altsRes.json();
      return { submitStatus: submit.status, latest, alts };
    }, seeded.yearId);

    console.log("GEN_SMOKE:", JSON.stringify({
      submitStatus: genResult.submitStatus,
      status: genResult.latest?.status,
      terminationReason: genResult.latest?.terminationReason,
      returnedAlternatives: genResult.latest?.returnedAlternatives,
      hardViolations: genResult.alts?.items?.map((a: { hardViolationCount: number }) => a.hardViolationCount),
      validFlags: genResult.alts?.items?.map((a: { valid: boolean }) => a.valid),
    }));
    expect(genResult.latest?.status).toBe("SUCCEEDED");
    expect(genResult.latest?.returnedAlternatives).toBeGreaterThanOrEqual(1);
    for (const alt of genResult.alts.items) {
      expect(alt.valid).toBe(true);
      expect(alt.hardViolationCount).toBe(0);
    }

    // 13. Cross-school isolation: Register School B in separate browser context
    const ctxB = await browser.newContext();
    const pageB = await ctxB.newPage();
    await registerSchool(pageB, "Isolation B F34", "Principal B", emailB);
    const isoCheck = await pageB.evaluate(async ({ yearA, mathIdA }) => {
      const sRes = await fetch(`/api/v1/subjects/${mathIdA}`, { credentials: "include" });
      const yRes = await fetch(`/api/v1/academic-years/${yearA}/standards`, { credentials: "include" });
      const listS = await fetch("/api/v1/subjects", { credentials: "include" });
      const listData = await listS.json();
      return { subjStatus: sRes.status, stdStatus: yRes.status, subjCount: listData.totalElements };
    }, { yearA: seeded.yearId, mathIdA: mathId });
    expect(isoCheck.subjStatus).toBe(404);
    expect([403, 404]).toContain(isoCheck.stdStatus);
    expect(isoCheck.subjCount).toBe(0);
    await ctxB.close();

    // 14. Refresh persistence check on School A
    await page.goto(`${BASE_URL}/app/classes`);
    await page.reload();
    await expect(page.getByRole("cell", { name: "V G1" })).toBeVisible();
    await expect(page.getByRole("cell", { name: "V G2" })).toBeVisible();

    console.log(`CONSOLE_ERRORS=${consoleErrors.length}`, consoleErrors);
    console.log(`PAGE_ERRORS=${pageErrors.length}`, pageErrors);
    expect(pageErrors).toHaveLength(0);
  });
});
