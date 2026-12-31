# Quality Audit & Bug Register — Phase F15

**Product:** iSM Timetables  
**Date:** 2026-12-31  
**Status:** `LOCALLY VERIFIED` (production verification pending GitHub Desktop commit and deployment)

---

## 1. Bug Register

| ID | Module | Severity | Root Cause | Affected Files | Implemented Fix | Verification |
| --- | --- | --- | --- | --- | --- | --- |
| `BUG-F15-01` | Auth / Guest routes | **P0** | `LoginPage` and `RegisterPage` rendered forms without checking `authStatus`/`user`, so authenticated users saw the login form while `/app/dashboard` stayed signed in. | `AuthPages.tsx` | Added loading screen while verifying session and `<Navigate to="/app/dashboard" />` (or safe `from`) when authenticated. | Vitest (`auth.test.tsx`), Playwright (`AUTH_GUEST_GUARD`) |
| `BUG-F15-02` | Auth / Session check | **P0** | `AuthProvider.refreshSession()` set `user = null` on **all** non-401 errors (5xx, timeout, Neon cold wakeup), falsely treating valid sessions as logged out. | `AuthProvider.tsx`, `ProtectedRoute.tsx` | Added explicit `authStatus: "loading" \| "authenticated" \| "unauthenticated" \| "error"`; only `401` clears session; transient errors show retryable connection screen. | Vitest (`auth.test.tsx`) |
| `BUG-F15-03` | Auth / Concurrency | **P0** | Stale in-flight `/api/v1/auth/me` responses could resolve after a newer `login()`, `register()`, or `logout()` and overwrite auth state. | `AuthProvider.tsx` | Added monotonic `epochRef` + `AbortController` canceling superseded `/me` requests. | Code review & Vitest |
| `BUG-F15-04` | Calendar / Excel Import (F14.2) | **P0** | Unqualified `SET CONSTRAINTS uq_ts_day_sequence, ex_time_slots_no_overlap` failed on Neon PostgreSQL (`SQLState 42704`) because `ism_app` is not in default `search_path`. | `AcademicCalendarService.java` | Schema-qualified both statements using validated `${ism.app.database-schema}`. No `V16` migration needed. | PG 17 (`search_path = "$user", public`), Excel→Swap→Generate→Publish |
| `BUG-F15-05` | Auth / Logout | **P1** | `logout()` cleared client state and redirected inside `finally`, falsely claiming logout succeeded if backend `POST /api/v1/auth/logout` failed. | `AuthProvider.tsx`, `AppShell.tsx` | Only clears client state on backend success or `401`; surfaces error toast on failure. | Code review & E2E |
| `BUG-F15-06` | Auth / Cross-tab & bfcache | **P1** | No cross-tab logout/login sync or browser Back/Forward cache (`pageshow`) re-check. | `AuthProvider.tsx` | Added `BroadcastChannel` + `localStorage` event sync and `pageshow` (`event.persisted`) session re-verification. | Playwright (`CROSS_TAB_LOGOUT_SYNC`) |
| `BUG-F15-07` | Auth / Expired session | **P1** | Concurrent `401` responses could fire repeated notices and dropped the intended internal destination (`location.pathname + location.search`). | `AuthProvider.tsx`, `ProtectedRoute.tsx` | Deduplicated expiry handling via `expiredHandledRef` and preserved `from` path. | Code review |
| `BUG-F15-08` | Timetable publish UX | **P1** | Navigating from draft `v1` to published `v2` momentarily rendered all `"Empty"` cells while `v2` queries fetched. | `TimetableEditorPage.tsx` | Seeded `timetable` and `timetable-meta` query caches on `publishMut.onSuccess` and fell back to `sortedClasses[0]` / `sortedTeachers[0]`. | Playwright (`lessonCards=57 emptyCells=0`) |
| `BUG-F15-09` | Academic year state | **P1** | `selectedYearId` lived only in React state, resetting on refresh and lacking stale-ID validation. | `AppShell.tsx` | Persisted per school (`ism-selected-year:${schoolId}`), cleared on logout, validated against `yearsQuery.data` with `ACTIVE` fallback. | Playwright (`DASHBOARD_PERSISTENCE`) |
| `BUG-F15-10` | Data consistency | **P1** | Missing cross-module query invalidations (`SubjectsPage`, `TeacherDetailPage`, `TimetableEditorPage` publish → substitutions/config-status, `DashboardPage` `refetchAll()` → substitutions summary, `RoomsPage` mismatched `classes`/`subjects` keys). | `SubjectsPage.tsx`, `TeacherDetailPage.tsx`, `TimetableEditorPage.tsx`, `DashboardPage.tsx`, `RoomsPage.tsx` | Aligned query keys and added targeted cross-module invalidations. | Typecheck, lint, Vitest, E2E |
| `BUG-F15-11` | Landing / Auth CTA | **P2** | Authenticated users on `/` still saw `Sign in` / `Create your timetable` instead of `Open dashboard`. | `LandingPage.tsx`, `AuthProvider.tsx` | Added `useOptionalAuth()` (safe for standalone demo mode) to switch CTAs to `Open dashboard`. | Playwright (`LANDING_AUTH_CTA`) |
| `BUG-F15-12` | UX / Terminology & Branding | **P2** | Developer terminology (`Settings v4`, `Locked lessons`, `Scheduling rules`), leftover teal/old-navy hexes, and default-blue native sliders. | `AppShell.tsx`, `DashboardPage.tsx`, `GeneratePage.tsx`, `RulesPage.tsx`, `LockedLessonsPage.tsx`, `index.css`, `ism-mark.svg`, `favicon.svg`, `campus.svg` | Migrated to Crisp White (`#FFFFFF`), Midnight Blue (`#172554`), Royal Blue (`#2563EB`); original vector logo/favicon; principal-friendly sidebar & labels. | Visual inspection of 26 screenshots |
| `BUG-F15-13` | Deployment architecture | **P1** | `GenerationWorkerManager` daemon threads pause/terminate on serverless hosts and poll Neon continuously when idle. | `JobExecutionMode.java`, `GenerationProperties.java`, `GenerationJobStore.java`, `GenerationWorkerManager.java`, `GenerationJobService.java`, `GenerationJobController.java`, `application-prod.yml`, `GeneratePage.tsx` | **Resolved in Phase F15.1 (ADR-0018):** added `REQUEST_BOUND` mode (`POST /api/v1/generation-jobs/{jobId}/execute`), zero daemon polling threads in `prod`, on-demand expired-lease recovery, and UI `Resume` control. | Local `prod` profile PG 17: idempotency, cross-tenant `404`, concurrent `/execute`, expired-lease recovery, Scenario C `3/3` (`3.2s`) & Opt (`20.5s`) |

---

## 2. Production Data Discrepancy Analysis
- Local verification against `room-template-fixture-a-sample.xlsx` produces **44 teachers, 22 classes, 13 subjects, 1,096 weekly periods**.
- Previously observed production data (`32 classes, 1,152 weekly periods, Test timetable I–X`) reflects **existing persisted database/published snapshot records** in the production Neon database, not a frontend caching bug.
- Published timetables are intentionally immutable snapshots; importing the intended real school workbook requires either a clean academic year or replacing mutable config and publishing a fresh version. Production data was **not** modified during Phase F15.

---

## 3. Scheduling & Curriculum Correctness Review
- `EffectiveCurriculumResolver.java` strictly enforces `weeklyPeriods == singlePeriods + 2 * doubleBlocks` and never silently alters odd totals or drops periods.
- Combined Science (e.g., Standard IX Science 1 & 2 = **7 weekly periods total**) is supported as a single subject requirement; never duplicated per component.
- All hard constraints (`CON-H01`–`CON-H21`) and independent post-solver validation remain intact and unmodified.
