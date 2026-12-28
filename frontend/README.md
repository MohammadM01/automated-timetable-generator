# iSM Timetables — Frontend

Commercial SaaS web frontend for **iSM Timetables** (React `19`, TypeScript `strict`, Vite `6.4.6`, Tailwind CSS `4.1.18` via `@tailwindcss/vite`, React Router, TanStack Query, React Hook Form, Zod, Motion for React, Lucide React).

> **Status:** Phase F3 & F4 implemented (`/` landing page, `/demo` interactive synthetic demo w/ `write-excel-file` export, `/login` & `/register` Spring Session + CSRF auth, `/app/dashboard` live readiness & onboarding, `/app/school-settings`, `/app/calendar`, `/app/teachers/**`, `/app/classes` standards/bulk divisions/unavailability/capacity, `/app/subjects` catalogue CRUD, `/app/curriculum` standard inheritance/division overrides/opt-out/restore/copy + teacher eligibility tab, `/app/assignments` class × subject matrix w/ candidate picker & workload sidebar, `/app/rules` rule profiles/soft weights/subject slot preferences, `/app/locked-lessons` fixed placements w/ conflict checks). Generation UI, published timetable viewer, and production reports remain upcoming (`Soon`).

## Scripts

```powershell
cd frontend
npm ci
npm run dev        # Starts http://127.0.0.1:5173 proxying /api -> http://127.0.0.1:8080
npm run typecheck  # Strict TypeScript check
npm run lint       # ESLint
npm run test       # Vitest + React Testing Library
npm run build      # Production build with code splitting -> dist/
```

## Key Notes
- **Zero PostCSS / Autoprefixer / `tailwind.config.js`:** Uses `@tailwindcss/vite` (`4.1.18`) directly.
- **Session Auth Only:** No JWTs or auth tokens in `localStorage`. `localStorage` stores strictly UI theme (`ism-theme`) and sidebar collapse state (`ism-sidebar-collapsed`).
- **Demo Isolation:** Static synthetic Phase 15.2 Run C data lives under `src/features/demo/data/sample.json`. Excel export uses `write-excel-file` (`4.1.24`, MIT, write-only, **`0` npm prod CVEs**) dynamically imported strictly inside `/demo` (`76.01 kB` / `21.41 kB` gzip lazy chunk).
- **E2E / Visual Verification:** `npm run test:e2e` runs isolated Chromium Playwright tests including axe-core WCAG 2.2 AA checks and 7-viewport responsive matrix.
