# Production Deployment Guide — iSM Timetables

**Status:** `PROPOSED` (Local production simulation prepared in Phase F10.0; external hosting provider selection intentionally open until final resource measurements are reviewed.)  
**Budget Constraint:** ₹0 (no paid infrastructure, no credit card required).

---

## 1. Deployment Architecture (Same-Origin Container Topology)

```text
Internet / Browser
       │ HTTPS (terminated by host/edge proxy in external deployment)
       ▼
┌────────────────────────────────────────────────────────┐
│ web (nginxinc/nginx-unprivileged:1.27-alpine, non-root)│
│  • Serves built React + Vite static SPA (/assets/*)    │
│  • try_files fallback for direct React route refreshes │
│  • Reverse-proxies /api/* & /actuator/health internally│
│  • Security headers: nosniff, DENY, Referrer-Policy    │
└──────────────────────────┬─────────────────────────────┘
                           │ internal bridge network only
                           ▼
┌────────────────────────────────────────────────────────┐
│ backend (eclipse-temurin:21-jre-jammy, UID 10001)      │
│  • Spring Boot executable JAR (SPRING_PROFILES_ACTIVE= │
│    prod), zero secret defaults                         │
│  • Linux glibc runtime for Google OR-Tools native JNI, │
│    Apache POI XLSX & Apache FOP Unicode/Devanagari PDF │
│  • 1 bounded background worker, 2 solver threads       │
│  • Exposes ONLY GET /actuator/health (no details)      │
└──────────────────────────┬─────────────────────────────┘
                           │ internal bridge network only
                           ▼
┌────────────────────────────────────────────────────────┐
│ postgres (postgres:17.12-bookworm)                     │
│  • NO host ports published                             │
│  • Separate migrator (DDL) & runtime (DML-only) roles  │
│  • Persistent volume + Flyway V1–V12 append-only       │
└────────────────────────────────────────────────────────┘
```

Same-origin routing eliminates cross-origin cookie complications (`SameSite=Lax`, `HttpOnly`, `Secure` in HTTPS production, and `XSRF-TOKEN` double-submit CSRF).

---

## 2. Environment Configuration Reference

Template: [`infrastructure/.env.prod.example`](../infrastructure/.env.prod.example). Never commit `.env` or real credentials.

| Variable | Required | Prod Default | Purpose |
| --- | --- | --- | --- |
| `DB_URL` | Yes | — | JDBC URL (e.g., `jdbc:postgresql://postgres:5432/ism_timetables_prod`) |
| `DB_SCHEMA` | No | `ism_app` | PostgreSQL schema |
| `DB_MIGRATOR_USER` / `DB_MIGRATOR_PASSWORD` | Yes | — | Non-superuser Flyway schema-owner role |
| `DB_APP_USER` / `DB_APP_PASSWORD` | Yes | — | Restricted DML-only runtime application role |
| `DB_POOL_MAX_SIZE` / `DB_POOL_MIN_IDLE` | No | `6` / `1` | HikariCP pool bounds |
| `SERVER_PORT` | No | `8080` | Internal HTTP bind port |
| `COOKIE_SECURE` | No | `true` | Keep `true` behind HTTPS; `false` only for plain HTTP local sim |
| `FORWARD_HEADERS_STRATEGY` | No | `none` | Set `framework` or `native` only behind a trusted proxy |
| `TRUST_FORWARDED_HEADERS` | No | `false` | Enable only behind a trusted HTTPS reverse proxy |
| `ALLOWED_FRONTEND_ORIGINS` | No | *(empty)* | Blank = same-origin only; comma-separated exact origins if split-hosted |
| `GENERATION_WORKER_COUNT` | No | `1` | Concurrent scheduling jobs per backend instance |
| `GENERATION_SOLVER_WORKERS` | No | `2` | CP-SAT search threads per job |
| `GENERATION_MAX_QUEUED_GLOBAL` | No | `5` | Bounded global job queue |
| `GENERATION_DEFAULT_BUDGET_SECONDS` | No | `30` | Default per-run time budget |
| `GENERATION_MAX_BUDGET_SECONDS` | No | `60` | Hard upper time budget cap |
| `EXPORT_MAX_CONCURRENCY` | No | `2` | Concurrent XLSX/PDF generations (`Semaphore`) |
| `RATE_LIMIT_REGISTER_IP` | No | `5` | Registrations per IP per hour |
| `RATE_LIMIT_LOGIN_EMAIL_IP` / `RATE_LIMIT_LOGIN_IP` | No | `5` / `20` | Login brute-force limits per minute |
| `RATE_LIMIT_CSRF_IP` | No | `60` | CSRF token fetches per IP per minute |
| `LOG_LEVEL_ROOT` / `LOG_LEVEL_APP` / `LOG_LEVEL_SECURITY` | No | `INFO` / `INFO` / `WARN` | Structured log verbosity |

Startup fails immediately if any required database variable is absent.

---

## 3. Docker Build & Local Production Simulation

```powershell
# Build & launch isolated local production simulation (separate volume & network)
docker compose -f infrastructure/compose.prod-sim.yaml --env-file infrastructure/.env.prod-sim up --build -d

# Inspect container health & resource usage
docker compose -f infrastructure/compose.prod-sim.yaml ps
docker stats --no-stream ism-prod-sim-pg ism-prod-sim-backend ism-prod-sim-web

# Tear down simulation cleanly (disposable volume only)
docker compose -f infrastructure/compose.prod-sim.yaml down -v
```

- Database and backend expose **no host ports** in `compose.prod-sim.yaml`.
- Only `web` binds `127.0.0.1:${WEB_PORT:-8089}:8080`.
- All three containers enforce `no-new-privileges:true` and explicit CPU/memory limits.

---

## 4. Database Migration & Recovery Procedure

1. **Migrations (append-only):** Flyway executes automatically at backend startup using `DB_MIGRATOR_USER` with `validate-on-migrate=true`, `clean-disabled=true`, `baseline-on-migrate=false`. Runtime requests strictly use `DB_APP_USER` (no DDL, no `DELETE` on immutable audit/published tables).
2. **Pre-release backup:**
   ```bash
   pg_dump -Fc -U "$DB_MIGRATOR_USER" -d "$DB_NAME" -n "$DB_SCHEMA" > backup-$(date +%Y%m%d).dump
   ```
3. **Recovery drill:** Restore into a **fresh** disposable PostgreSQL database first (`pg_restore --clean --if-exists --no-owner -d "$RESTORE_DB" backup.dump`), verify `flyway_schema_history` and row counts, then switch traffic only after verification.
4. **Never** edit applied `V1`–`V12` migration scripts.

---

## 5. Measured Resource Requirements (Phase F10.0)

Measured locally on Linux containers (`1.0 vCPU` / `1 GiB` backend, `0.5 vCPU` / `256 MiB` Postgres 17, `0.25 vCPU` / `64 MiB` Nginx):

| Metric | Measured Value | Notes |
| --- | --- | --- |
| Backend image size | `834 MB` | `eclipse-temurin:21-jre-jammy` + fat JAR w/ OR-Tools + fonts |
| Frontend image size | `76.2 MB` | `nginxinc/nginx-unprivileged:1.27-alpine` + static `dist/` |
| Cold startup to healthy | `14.39 s` (`15.48 s` process) | Includes Flyway V1–V12 (`0.183 s`) on fresh PostgreSQL |
| Idle container RSS | Backend `359.1–365.7 MiB` · PG `48.94 MiB` · Web `13.48 MiB` | `JAVA_TOOL_OPTIONS` caps heap at 55% container RAM |
| Full solve (`44T/22C/1,096P`, 2 alts) | `2,261 ms` (`SUCCEEDED`) | 1 worker / 2 solver threads inside Linux glibc container |
| 75-sheet XLSX export (Apache POI) | `132,005 B` in `2,213 ms` (`200 OK`) | Same-origin Nginx proxy |
| Full Unicode PDF export (Apache FOP) | `565,602 B` in `6,775 ms` (`200 OK`) | Required writable `/home/ismapp/.fop` + `-Djava.awt.headless=true` |
| Backend RSS after solve + XLSX + PDF | `583.6 MiB / 1 GiB` | Leaves ~440 MiB headroom; `512 MiB` hosts are **insufficient** |
| Minimum practical host | **1 vCPU / 1 GiB RAM** (backend) + **256 MiB** PG + static host | Provider selection remains open (₹0 portfolio options) |

> **Production simulation bugs caught & fixed in Phase F10.0:**
> 1. Nginx `gzip on` on `/api/` converted strong `ETag` headers into weak `W/"..."` ETags (>1 KB JSON), causing `412 Precondition Failed` on `If-Match`. Fixed via `gzip off;` inside `location /api/` (also prevents BREACH on auth JSON).
> 2. `useradd --no-create-home` left `/home/ismapp` missing, causing Apache FOP PDF exports to return `500 EXPORT_FAILED`. Fixed by creating writable `/home/ismapp/.fop`, `<use-cache>false</use-cache>`, and `-Djava.awt.headless=true`.

---

## 6. Public Portfolio Demo Safety & Limitations

- The public `/demo` workspace runs **purely client-side** on a static sample school (`44 teachers, 22 classes, 1,096 weekly periods`) — zero backend load, zero shared database access, zero real school records.
- Authenticated accounts isolate every query, mutation, job, and export strictly by authorized school membership from server-side sessions.
- Rate limits, `worker-count=1`, `max-queued-global=5`, `max-time-budget-seconds=60`, and `export-max-concurrency=2` guard constrained ₹0 hosts against anonymous abuse.
- No internal diagnostics, Swagger UI, Flyway endpoints, stack traces, or database ports are exposed publicly.
- External hosting limitations on ₹0 free tiers (sleep/cold starts, memory ceilings, ephemeral disks without managed Postgres backups) must be clearly documented when selecting a provider.

---

## 7. Full-Stack Cloud Deployment Blueprint (Phase F10.3)

**Status:** `PROPOSED` (Cloud configs prepared; live Vercel demo remains untouched until the backend URL is deployed.)

### 7.1 Honest Provider Assessment (₹0 / No Credit Card Constraint)

Our measured backend container footprint is **~365 MiB idle RSS** and **~584 MiB post-workload RSS** (solve + XLSX + FOP PDF).

| Layer | Provider | Tier / Cost | Limits & Fit | Verdict |
| --- | --- | --- | --- | --- |
| **Frontend** | Vercel | Hobby / **₹0** (no CC) | HTTPS, SPA rewrites, `/api/**` proxy, keeps `/demo` | **Approved** (already live) |
| **Database** | Neon PostgreSQL | Free / **₹0** (no CC) | 1 GB storage, 100 CU-hrs/mo, scales to 0 after 5 min idle, SSL, persistent | **Approved** |
| **Backend** | Render Free Docker | Free / **₹0** (no CC) | **512 MB RAM / 0.1 CPU**, sleeps after 15 min idle | **Tight / OOM risk** vs. 584 MiB peak; test with capped heap (`-XX:MaxRAMPercentage=45.0`) only for light demos |
| **Backend** | Koyeb Free | Free / **CC required** | 512 MB RAM / 0.1 vCPU, $29 pre-auth hold | Rejected (requires CC) |
| **Backend** | HF Spaces (Docker) | CPU Basic (16 GB) | Custom Docker SDK may require $9/mo PRO | Unreliable for ₹0 |
| **Backend (Paid Alt.)** | **Fly.io** | Pay-as-you-go / **~$6.70/mo** | `shared-cpu-1x`, **1 GiB RAM**, no base fee, glibc Docker | **Cheapest reliable >=1 GiB option** |
| **Backend (Paid Alt.)** | Render Standard | **$25/mo** | 2 GiB RAM / 1 CPU, always-on | Safe but higher cost |
| **Backend (Paid Alt.)** | Railway Hobby | $5 base + usage (**~$25–30/mo** for 1 vCPU/1 GiB 24/7) | Free tier caps at 0.5 GB RAM | Higher cost than Fly.io |

### 7.2 Neon PostgreSQL Compatibility (`V1`–`V15`)

Verified across all Flyway migrations (`V1`–`V15`):
- **Zero `CREATE EXTENSION` / `SUPERUSER` statements** — works cleanly with Neon's non-superuser owner role.
- **Every migration runs `GRANT ... TO "${appRuntimeRole}"`**, so the runtime role **must exist before first backend startup**. Run once in the Neon SQL Editor (replace password with a strong random secret stored only in your host's secret manager):
  ```sql
  CREATE ROLE ism_runtime WITH LOGIN PASSWORD 'REPLACE_WITH_STRONG_RANDOM_PASSWORD'
    NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT;
  ```
- **Use the DIRECT (non-pooler) Neon host** in `DB_URL` (`?sslmode=require&channel_binding=require`) so Flyway session-level DDL advisory locks behave deterministically.
- Hikari defaults in `application-prod.yml` (`connection-timeout: 20000`, `max-lifetime: 600000`, `maximum-pool-size: 6`, `minimum-idle: 1`) accommodate Neon's 5-minute scale-to-zero wakeup.

### 7.3 Backend Deployment Settings (Docker)

- **Dockerfile:** `backend/Dockerfile` (context: `backend/`), non-root UID `10001`, glibc JRE 21.
- **Port:** Automatically binds `${PORT:${SERVER_PORT:8080}}` (Render/Fly.io/Koyeb compatible); `HEALTHCHECK` probes the same port on `/actuator/health`.
- **Required env vars:** `SPRING_PROFILES_ACTIVE=prod`, `DB_URL`, `DB_MIGRATOR_USER`, `DB_MIGRATOR_PASSWORD`, `DB_APP_USER`, `DB_APP_PASSWORD`, `COOKIE_SECURE=true`, `FORWARD_HEADERS_STRATEGY=framework`, `TRUST_FORWARDED_HEADERS=true`. Leave `ALLOWED_FRONTEND_ORIGINS` blank when using Vercel same-origin `/api/**` rewrites.

### 7.4 Vercel Same-Origin Production Cutover

Do **not** replace `frontend/vercel.json` until the backend URL returns `{"status":"UP"}` on `/actuator/health`.

1. Copy [`frontend/vercel.prod.example.json`](../frontend/vercel.prod.example.json) over `frontend/vercel.json`, replacing `REPLACE_WITH_BACKEND_URL` with the live backend HTTPS origin.
2. In Vercel Project Settings, switch **Build Command** from `npm run build:demo` to `npm run build` and **Output Directory** from `dist-demo` to `dist`.
3. Same-origin `/api/**` proxying preserves `HttpOnly`, `Secure`, `SameSite=Lax` session cookies and `XSRF-TOKEN` double-submit CSRF with zero CORS changes. `/demo` remains accessible as a separate client-side sample experience.

## 7.5 Dual-Edition Architecture Note (Future Roadmap — Not Implemented)

The existing modular monolith supports two future distribution models from a single codebase without architectural rewrites:
- **Cloud SaaS Edition:** Vercel + Spring Boot Docker + managed PostgreSQL (optional future UPI subscription billing).
- **Offline Windows Desktop Edition:** Bundled Spring Boot JAR + embedded/local PostgreSQL + local browser UI (optional future perpetual license key).

Neither payments, licensing, nor desktop installers are implemented in this phase.

---

## 8. Vercel Fluid Compute + Neon Production Reliability (Phase F15.1)

- **Verified Vercel limits:** External rewrite proxy TTFB timeout = **`120s`**; Fluid Compute Hobby = `300s` max function duration, `2 GB RAM / 1 vCPU`, `4 Active CPU-hrs/mo`, `360 GB-hrs/mo`. (Non-commercial use only under Hobby terms.)
- **Timeout safety budget (`REQUEST_BOUND`):** `timeBudgetSeconds` max **`60s`** (single global deadline across all 1–5 alternatives; never multiplied) + `17s` cold start + `3s` DB wakeup + `3s` validation/persistence = **`83s` worst case**, leaving **`22s`** before frontend `GENERATION_EXECUTE=105s` and **`37s`** before Vercel's **`120s`** external rewrite proxy timeout.
- **Per-instance concurrency cap:** `REQUEST_BOUND` enforces a fair `Semaphore(workerCount)` (`tryAcquire(2s)`) so simultaneous jobs from different schools cannot spike memory beyond container limits.
- **Initial `503 OUT_OF_SERVICE` explanation:** With `management.endpoint.health.probes.enabled: true`, Spring Boot intentionally returns `503 OUT_OF_SERVICE` while initializing context/Flyway/Hibernate until `ApplicationReadyEvent` marks readiness `ACCEPTING_TRAFFIC` (`200 UP`).
- **Execution mode:** `application-prod.yml` defaults to `GENERATION_EXECUTION_MODE=REQUEST_BOUND` (zero daemon polling threads; see [ADR-0018](adr/ADR-0018-request-bound-generation-for-serverless.md)). Use `GENERATION_EXECUTION_MODE=BACKGROUND_WORKER` on persistent Docker/VM hosts.
- **Neon-safe Hikari defaults (`application-prod.yml`):** `DB_POOL_MIN_IDLE=0`, `DB_POOL_MAX_SIZE=4`, `DB_CONNECTION_TIMEOUT_MS=25000`, `idle-timeout=120000`, `max-lifetime=600000`.
- **Frontend centralized timeouts (`frontend/src/lib/api/timeouts.ts`):** `SESSION=45s`, `AUTH=45s`, `READ=30s`, `IMPORT=60s`, `EXPORT=90s`, `GENERATION_SUBMIT=45s`, `GENERATION_EXECUTE=105s`, with bounded exponential-backoff retries **only** for safe `GET`/`HEAD` requests capped by a total wall-clock retry budget (`<= 60s`, never stacking full `45s` timeouts).

---

## 9. Flyway V16 — Data Management & Controlled Deletion (Phase F15.3 / F15.4)

### 9.1 Migration Requirements & Database Role Permissions
- `V16__data_management_and_controlled_deletion.sql` executes automatically via `DB_MIGRATOR_USER` on backend startup (append-only; `V1`–`V15` untouched).
- Adds `schools.data_reset_epoch` (`DEFAULT 0`) and `data_management_confirmations` (10-min single-use confirmation tokens).
- **Zero direct `DELETE` grants** added for `DB_APP_USER` (`ism_runtime`) on core operational, identity, audit, or historical tables (`teachers`, `standards`, `class_sections`, `subjects`, `rooms`, `academic_years`, `scheduling_rule_profiles`, `teacher_workload_policies`, `teacher_absences`, `substitution_policies`, `import_batches`, `timetable_versions`, `timetable_revisions`, `generation_jobs`, `generation_job_alternatives`, `substitution_plans`, `substitution_assignments`, `users`, `schools`, `school_memberships`, `audit_events` all remain `42501` no-DELETE).
- All controlled deletions run exclusively through **13 `SECURITY DEFINER` PL/pgSQL functions** owned by `DB_MIGRATOR_USER`, pinned to `SET search_path = "${appSchema}", pg_catalog`, `REVOKE ALL FROM PUBLIC`, and `GRANT EXECUTE` exclusively to `DB_APP_USER`.
- `fn_delete_owner_account_and_school(school_id, actor_user_id)` independently verifies active `PRINCIPAL` membership inside PostgreSQL (`42501 NOT_AUTHORIZED` on mismatch).
- Compatible with Neon PostgreSQL default runtime `search_path = "$user", public` (no `SUPERUSER`, no `CREATE EXTENSION`).
- **Zero new required Vercel environment variables.**

### 9.2 Pre-Release Backup & Restoration Procedure (Before Deploying V16)
1. Take a logical backup **before** deploying `V16`:
   ```bash
   pg_dump -Fc --no-owner --no-acl -d "$DB_URL" -n ism_app -f "backup-pre-v16-$(date +%Y%m%d).dump"
   ```
2. Verify restore into a **fresh disposable PostgreSQL 17** database first:
   ```bash
   pg_restore --clean --if-exists --no-owner --no-acl -d "$RESTORE_DB_URL" backup-pre-v16-YYYYMMDD.dump
   ```
3. Confirm `flyway_schema_history` version/checksums and tenant row counts before cutting over traffic.

### 9.3 Deployment Order & Rollback Compatibility
1. **Deploy backend (`ism-timetables-api`) first** so `V16` migrates and `/api/v1/data-management/**` + record delete/reassign/bulk endpoints exist.
2. Wait for `https://ism-timetables-api.vercel.app/actuator/health` to return **`HTTP 200 UP`**.
3. **Deploy frontend (`ism-timetables`) second** and smoke-test sign-in, Data management summary, and generation.
4. **Application rollback compatibility with `V16`:** `V16` is **strictly additive and backward-compatible** with `F15.2` backend code (`schools.data_reset_epoch` has `DEFAULT 0`, `data_management_confirmations` is unused by older code, and `fn_protect_immutable_timetable_version()` preserves all `V12` immutability checks while fixing the `DRAFT` `BEFORE DELETE` bug). Reverting to the previous backend/frontend Vercel deployment requires **no database rollback**.
- See [ADR-0019](adr/ADR-0019-school-data-reset-and-controlled-deletion.md).

### 9.4 Known Remaining Limitations
- Account deletion retains one minimal anonymized `CLOSED` school tombstone required by append-only `audit_events.fk_audit_school` and does not erase database-host point-in-time backups (which expire per host retention policy).
- Live Vercel + Neon `V16` execution must be smoke-tested immediately after external deployment.

---

## 10. Flyway V17 & Edge-Safe Concurrency Headers (Phase F15.5)

- **Migration `V17__import_modes_and_optional_year.sql`:** Append-only, additive, and backward-compatible with `F15.4`:
  - Extends `import_batches.conflict_mode` CHECK constraint to include `UPDATE_ONLY`.
  - Allows `import_batches.academic_year_id` to be `NULL` for school-level imports (`TEACHERS`, `SUBJECTS`).
- **Concurrency Headers (`X-Resource-Version` / `If-Resource-Version`):**
  - Vercel Edge applies Brotli (`Content-Encoding: br`) compression to JSON responses and weakens strong HTTP `ETag` headers (`"school-v6"` → `W/"school-v6"`).
  - `ResourceVersionHeaderFilter` mirrors every strong `ETag` into `X-Resource-Version` (immune to compression transforms) and accepts strong `If-Resource-Version` alongside `If-Match`. Weak-only validators (`W/...`) still return `412 PRECONDITION_FAILED`, missing headers return `428 PRECONDITION_REQUIRED`, and conflicting strong headers return `400 MALFORMED_REQUEST`.
  - **Zero new required environment variables.**
- **Deployment order:** Deploy backend (`ism-timetables-api`) first, confirm `HTTP 200 UP` at `/actuator/health`, then deploy frontend (`ism-timetables`). Smoke-test School profile save (twice), Academic year activation, Term edit/delete, and individual Teacher Excel import/export.

---

## 11. Serverless `REQUEST_BOUND` Generation Settings (Phase F16.1 / F16.2)

For Vercel Fluid Compute + Neon PostgreSQL (`₹0` budget, zero always-on worker processes):

| Variable | Recommended Value | Notes |
| --- | --- | --- |
| `SPRING_PROFILES_ACTIVE` | `prod` | Enables hardened cookie, Hikari, and startup guards |
| `GENERATION_EXECUTION_MODE` | `REQUEST_BOUND` | Executes CP-SAT strictly inside `/api/v1/generation-jobs/{jobId}/execute` |
| `GENERATION_WORKER_ENABLED` | `true` | Required in `REQUEST_BOUND`; when `false`, submit & execute fail fast with `503 GENERATION_DISABLED` |
| `GENERATION_WORKER_COUNT` | `1` | Bounds concurrent solves per container instance via semaphore |
| `GENERATION_SOLVER_WORKERS` | `2` | CP-SAT search threads per job |
| `GENERATION_DEFAULT_BUDGET_SECONDS` | `30` | Default per-run time budget |
| `GENERATION_MAX_BUDGET_SECONDS` | `60` | Keeps full round trip safely below Vercel's 120s rewrite timeout (`105s` frontend timeout) |
| `GENERATION_MAX_QUEUED_GLOBAL` | `5` | Bounded queue limit |
| `GENERATION_MAX_ATTEMPTS` | `2` | Expired-lease recovery limit |
| `DB_POOL_MAX_SIZE` / `DB_POOL_MIN_IDLE` | `4` / `0` | Neon scale-to-zero friendly |
| `COOKIE_SECURE` | `true` | HTTPS only (`false` only for plain HTTP local tests) |
| `EXPORT_MAX_CONCURRENCY` | `2` | Bounds concurrent XLSX/PDF rendering |

- **Contention & recovery:** If a second `REQUEST_BOUND` execute call arrives while a solve is running, the backend returns `202 Accepted` with `Retry-After: 3` and `WORKER_BUSY`. Both `GeneratePage` and `JobDetailPage` surface actionable errors, auto-recover `QUEUED` jobs once after refresh, perform up to 2 bounded retries on `WORKER_BUSY`, and expose **Resume generation**.
- **No new database migration required:** `V1`–`V17` remain unchanged.
