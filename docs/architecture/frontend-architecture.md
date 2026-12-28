# Frontend Architecture & Design System — iSM Timetables

**Document Status:** `IMPLEMENTED / PLAYWRIGHT VERIFIED` (Phase F1 + F1.1 + **Phase F2 school settings, dynamic calendar, teacher management, unified principal profile, workload policy & sparse availability** — `vite 6.4.6`, `write-excel-file 4.1.24`, **`0` npm prod CVEs**, **`0` axe-core WCAG 2.2 AA violations across all 5 Phase F2 scans**, **`50/50` F2 responsive checks with zero overflow**, **`12/12` Vitest unit tests**, **`3.70s` production build**, full 30-step real-UI Playwright E2E + 44-teacher scale + stale ETag `412` + post-restart persistence verified.)

---

## 1. Stack & Key Decisions
- **Core:** React `19.3.1`, TypeScript `5.9.3` (`strict: true`), Vite `6.4.6` (code splitting enabled; `vite-plugin-singlefile` removed).
- **Styling:** Tailwind CSS `4.1.18` via `@tailwindcss/vite` (zero PostCSS, zero Autoprefixer, zero `tailwind.config.js`). Self-hosted `@fontsource-variable/inter`. Persisted **light & dark mode** semantic CSS custom properties (`#5243CF` primary, `#F5F7FB` / `#0C1018` canvas, `#19233C` / `#EEF2F8` ink).
- **State & Forms:** React Router v7, TanStack Query v5 (server state keyed by `["school", schoolId, ...]`), Axios (same-origin Vite proxy `/api` → `http://127.0.0.1:8080`), React Hook Form + Zod, Motion for React (`<MotionConfig reducedMotion="user">`), Lucide React.
- **Demo Isolation:** Prototype `sample.json` moved to `src/features/demo/data/sample.json`. SheetJS (`xlsx@0.18.5`) is **dynamically imported** solely when clicking *Export sample Excel* on `/demo` so it never enters the initial bundle (`xlsx` advisory documented; zero untrusted file parsing).

---

## 2. Route Structure
| Route | Access | Purpose |
| --- | --- | --- |
| `/` | Public | Marketing landing page with interactive P1–P6 timetable preview |
| `/demo` | Public (read-only) | Static synthetic Phase 15.2 Run C demo (`V G1`, `IX G1`, `T1`, `Principal`, quality review, print, lazy Excel export) |
| `/login` | Public | Principal sign-in (session + CSRF rotation) |
| `/register` | Public | School + principal registration (atomic onboarding) |
| `/app/dashboard` | Authenticated (`ProtectedRoute`) | Real data-driven dashboard, clickable readiness checklist, aggregated teacher workload, and first-time principal onboarding |
| `/app/school-settings` | Authenticated (`ProtectedRoute`) | School profile (`PATCH /school` + `If-Match`), scheduling defaults (`PUT /school/settings`), academic years (`POST/PATCH` w/ atomic activate/archive warnings), and term creation (`POST /terms`; edit/delete deferred) |
| `/app/calendar` | Authenticated (`ProtectedRoute`) | Dynamic variable-period weekly calendar quick setup & per-day editor (`PUT /calendar` + `If-Match`, copy-day ID stripping, live weekly summary, archived read-only) |
| `/app/teachers` | Authenticated (`ProtectedRoute`) | Searchable, filterable, sortable, paginated staff directory using single-call aggregated workload join (`coverage`, zero N+1) |
| `/app/teachers/new` | Authenticated (`ProtectedRoute`) | Single teacher creation + fast multi-row entry with draft duplicate-code detection and honest partial-outcome reporting |
| `/app/teachers/:teacherId` | Authenticated (`ProtectedRoute`) | General profile (edit/deactivate/reactivate retaining UUID), Workload policy (backend `effectiveWeeklyUpperBound` + `DailyBreakdown`), and sparse Availability grid |
| `/app/teachers/principal` | Authenticated (`ProtectedRoute`) | Unified Principal teaching profile sharing the single principal teacher UUID |

> **Phase F2 Engineering Note (ETag Coupling):** Saving sparse teacher availability increments `availabilityRevision` on the backend `Teacher` record (bumping `versionLock`). `TeacherDetailPage` explicitly invalidates the teacher detail query on availability save so switching back to the `General` tab refreshes `teacherEtag` and prevents false-positive `412 Precondition Failed` conflicts.
>
> **Phase F2 Engineering Note (Dialog Focus Safety):** `Dialog.tsx` stores `onClose` in a `useRef` so inline arrow callbacks from parent forms do not re-trigger focus restoration on every keystroke.

---

## 3. Architecture Diagrams

### 3.1 Frontend Architecture
```mermaid
flowchart LR
  UI["Routes & Features (landing, demo, auth, dashboard)"]
  COMP["Shared & UI Primitives (Button, Input, Dialog, Card, Toast)"]
  TT["Calendar-Agnostic TimetableGrid + QualityComparison"]
  API["lib/api/client.ts (Axios + CSRF + ETag + RFC 9457)"]
  TQ["TanStack Query Cache (school/year scoped)"]
  DEMO["features/demo/data/sample.json + lazy xlsx"]
  UI --> COMP
  UI --> TT
  UI --> TQ --> API
  UI -. "isolated read-only" .-> DEMO
```

### 3.2 Authentication & Session Restoration
```mermaid
sequenceDiagram
  autonumber
  participant B as React App (AuthProvider)
  participant P as Vite Same-Origin Proxy
  participant S as Spring Boot Security (JSESSIONID + XSRF-TOKEN)
  B->>P: GET /api/v1/auth/me (mount)
  alt Valid session cookie
    P->>S: Forward cookie
    S-->>B: 200 CurrentUserResponse
  else No session / expired
    S-->>B: 401 -> user = null (redirect protected routes to /login)
  end
  B->>P: GET /api/v1/auth/csrf
  S-->>B: Set-Cookie XSRF-TOKEN + raw token JSON
  B->>P: POST /api/v1/auth/login (or /register) + X-XSRF-TOKEN
  S-->>B: 200/201 + rotated JSESSIONID & XSRF-TOKEN
  B->>B: syncCsrfTokenFromCookie() + clear prior Query cache
```

### 3.3 Dashboard Server-State Flow
```mermaid
flowchart TD
  AUTH["AuthProvider (schoolId)"] --> Y["Query: academic-years"]
  Y --> SEL["Selected Academic Year"]
  SEL --> CS["Query: config-status?academicYearId="]
  SEL --> PP["Query: principal-profile"]
  SEL --> COV["Query: teaching-assignments/coverage (aggregated)"]
  SEL --> CNT["Lightweight counts: teachers, subjects, classes"]
  CS & PP & COV & CNT --> DASH["DashboardPage (zero N+1 per-teacher calls)"]
```

### 3.4 Principal Onboarding Workflow
```mermaid
flowchart LR
  Q1["1. Will you teach this year? (Yes/No + caps)"] --> KEEP["Draft kept in component state"]
  KEEP --> CHK{"Academic year exists?"}
  CHK -->|"No"| YR["2. POST /academic-years + PATCH ACTIVE (If-Match ETag)"]
  YR --> SAVE["3. PUT /principal-profile (values preserved!)"]
  CHK -->|"Yes"| SAVE
  SAVE --> INV["Invalidate school query cache -> dashboard refreshes"]
```

### 3.5 API Error & Stale-Version Handling
```mermaid
flowchart TD
  REQ["Mutating Request (+ X-XSRF-TOKEN, optional If-Match)"] --> RES{"HTTP Status"}
  RES -->|"2xx"| OK["Sync XSRF cookie + return { data, etag }"]
  RES -->|"401"| EX["Clear Query cache -> redirect /login w/ expiry notice"]
  RES -->|"412"| STALE["Flag isStaleVersion=true (keep unsaved form values)"]
  RES -->|"422"| VAL["Map RFC 9457 fieldErrors to form inputs"]
  RES -->|"409 / 428 / 429 / 5xx"| MSG["Safe error message + correlationId reference"]
```

---

## 4. Accessibility & Responsive Design
- Self-hosted Inter Variable font with `tabular-nums` for numerical stats and grids.
- Semantic labels, `aria-pressed` / `aria-expanded` / `aria-modal`, `role="alert"` inline errors, Escape-to-close dialogs with focus return, and `prefers-reduced-motion` via `<MotionConfig reducedMotion="user">`.
- Mobile weekday tab switching (`< lg`) prevents horizontal cramping on `360px`–`390px` phones while displaying full 6-day variable grids on desktop (`lg+`).
- Keyboard-navigable controls with visible `#5243CF` / `#7C6EF6` focus rings.
