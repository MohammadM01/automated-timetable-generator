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
