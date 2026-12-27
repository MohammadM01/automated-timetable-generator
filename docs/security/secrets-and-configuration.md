# Secrets & Configuration Management — iSM Timetables

**Document Status:** `PROPOSED` (Phase 5 Design — **Zero Real Secrets or `.env` Files Created**)

---

## 1. Environment Separation

| Environment | Source of Secrets | Cookie `Secure` | Schema Migrations |
| --- | --- | :---: | --- |
| **Local Dev** | Local env vars / developer `.env` (gitignored!) copied from `.env.example` | `false` (`localhost` HTTP proxy) | Flyway auto-migrate on dev Postgres |
| **Automated Tests** | Ephemeral Testcontainers credentials generated per run | Mocked / test profile | Flyway clean-migrate on Testcontainers |
| **Production** | Managed host secret store / injected container env vars | **`true` (HTTPS mandatory)** | Controlled Flyway deploy step |

---

## 2. Configuration Inventory (Names Only — Zero Real Values!)

| Variable / Property | Purpose | Required in Prod? | Fail-Fast? |
| --- | --- | :---: | :---: |
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | PostgreSQL JDBC connection (runtime least-privilege role) | Yes | Yes |
| `SPRING_SESSION_TIMEOUT` | Idle session timeout (proposed `30m`) | No (defaulted) | Bounds checked |
| `APP_COOKIE_SECURE` | Enforces `Secure` cookie flag | Yes (`true`) | **Yes** (fail if `false` in `prod` profile!) |
| `APP_CORS_ALLOWED_ORIGINS` | Empty for same-origin; explicit exact URLs if cross-origin | Conditional | Rejects `*` w/ creds |
| `APP_SOLVER_MAX_CONCURRENT_JOBS` | Global concurrent CP-SAT runs (dev default `1`) | Yes | Must be `>= 1` |
| `APP_SOLVER_MAX_SEARCH_WORKERS` | CP-SAT internal threads (separate from app pool!) | Yes | Must be `>= 1` |
| `APP_EMAIL_PROVIDER_API_KEY` *(future `OQ-017`)* | Password recovery email sending | Deferred | Deferred |
| `APP_RAZORPAY_KEY_SECRET` / `WEBHOOK_SECRET` *(future V2.0)* | Subscription billing | Deferred | Deferred |

---

## 3. Hard Security Rules
1. **Fail-fast startup:** Spring `@ConfigurationProperties` + `@Validated` reject missing DB URLs, insecure cookie flags in `prod`, or wildcard credentialed CORS **before accepting traffic**.
2. **Never expose backend secrets in Vite / frontend env (`VITE_*`):** Anything prefixed `VITE_` is bundled into public browser JS!
3. **Log redaction:** Mask `Authorization`, `Cookie`, `Set-Cookie`, `X-XSRF-TOKEN`, `password`, `token`, `resetToken` in HTTP/debug loggers.
4. **Secret rotation:** Plan rotatable DB passwords, API keys, and webhook secrets without code changes (redeploy with updated secret env).
5. **Repo protection:** `.gitignore` blocks `.env`, `.env.*` (allowing `.env.example`), `*.pem`, `*.key`, `*.p12`, `*.jks`, DB dumps, and raw school data.
