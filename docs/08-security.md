# Security Architecture Overview — iSM Timetables

**Document Status:** `PARTIALLY IMPLEMENTED` (Phase 9 — identity auth, Spring Session JDBC `JSESSIONID`, Argon2id, SPA CSRF, bounded in-memory rate limiting, `TenantContext`, and append-only `audit_events` implemented & locally verified; RLS `OQ-016`, password recovery `OQ-017`, upload/export security, and remaining endpoints remain `PROPOSED`/`DEFERRED`. **Not independently security-certified or penetration-tested.**)  
**Threat Frameworks:** STRIDE + OWASP Top 10 + OWASP API Security Top 10 (2023)

---

## 1. Security Posture & Core Principles
1. **Default Deny:** Every non-public endpoint requires an authenticated server-side session and active `PRINCIPAL` school membership.
2. **Server-Side Sessions Only (`OQ-015`):** Spring Session JDBC (`JSESSIONID` `HttpOnly`, `SameSite=Lax`, `Secure` in prod) + Spring Security SPA CSRF (`CookieCsrfTokenRepository.withHttpOnlyFalse()` + `SpaCsrfTokenRequestHandler` + `CsrfCookieFilter`). **No JWTs stored in `localStorage`.**
3. **Defense-in-Depth Multi-Tenancy:** App-layer `TenantContext` resolved strictly from DB membership (`BR-002`) + composite `(school_id, ...)` PostgreSQL foreign keys + planned PostgreSQL RLS evaluation prior to external school pilots (`OQ-016` — **not implemented yet**).
4. **Fail-Safe Validation & Output Hygiene:** Bean Validation + Zod, safe allowlisted sorting/filenames, formula-injection escaping (`BR-017`), RFC 9457 errors with zero stack traces or tenant existence leaks.
5. **Bounded Resource Protection:** Rate limiting without Redis in V1.0, bounded solver pool + preset-only budgets (`OQ-010`, `OQ-011`), upload size/magic-byte verification, `no-store` cache headers, strict Actuator restrictions.

---

## 2. Security Headers & Safe Observability Baseline

| Header | Proposed Production Policy | Dev Note |
| --- | --- | --- |
| `Content-Security-Policy` | `default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; object-src 'none'; frame-ancestors 'none'; base-uri 'self'; form-action 'self'` | Relax Vite HMR WS only locally |
| `Strict-Transport-Security` | `max-age=31536000; includeSubDomains` *(prod HTTPS only)* | Disabled on HTTP `localhost` |
| `X-Content-Type-Options` | `nosniff` | Always on |
| `X-Frame-Options` | `DENY` | Always on |
| `Referrer-Policy` | `strict-origin-when-cross-origin` | Always on |
| `Permissions-Policy` | `camera=(), microphone=(), geolocation=()` | Always on |
| `Cache-Control` | `no-store` on all `/api/v1/*` auth, tenant, & export responses | Always on |

**Actuator & Observability:**
- Publicly exposed (or load-balancer probe): `/actuator/health/liveness`, `/actuator/health/readiness` *(minimal details — no DB URLs/env/beans!)*.
- Restricted/internal only (never unauthenticated public): `/actuator/metrics`, `/actuator/prometheus`.
- **Disabled / never exposed in prod:** `/actuator/env`, `/actuator/beans`, `/actuator/heapdump`, `/actuator/threaddump`, `/actuator/mappings`.
- **Structured Log Fields:** `correlationId`, `event`, `outcome`, `schoolId` (non-PII UUID), `jobId`, `durationMs` — **never** passwords, cookies, CSRF tokens, reset tokens, emails in auth error payloads, or school contact records.

---

## 3. Navigation to Phase 5 Security Specifications
- [Authentication & Sessions](security/authentication-and-sessions.md) — Passwords, cookies, Spring Session JDBC, SPA CSRF, CORS
- [Authorization & Multi-Tenancy](security/authorization-and-tenancy.md) — Full V1.0 authZ matrix & anti-IDOR/mass-assignment guards
- [Threat Model (STRIDE + OWASP API 2023)](security/threat-model.md) — `16` project-specific threats across `10` trust boundaries
- [Input Validation & Safe API Hygiene](security/input-validation.md) — Strict DTO binding, allowlists, SQLi/XSS defenses
- [Rate Limiting & Resource Protection](security/rate-limiting.md) — Bucket design, shared school NAT IP awareness, `429` rules
- [File & Export Security](security/file-security.md) — Logo uploads, Excel formula escaping, future `.xlsx` zip-bomb & PDF controls
- [Secrets & Configuration Management](security/secrets-and-configuration.md) — Dev/test/prod separation, fail-fast startup, redaction
- [API & Security Test Plan](security/security-test-plan.md) — **`API-IT-001`–`042`** & **`SEC-IT-001`–`024`** (`66` planned tests)

> **Honesty Disclaimer:** Phase 9 implements and locally tests the identity/session/CSRF/tenant-context baseline only. Remaining modules, PostgreSQL RLS (`OQ-016`), and full production hardening are not yet implemented. iSM Timetables makes **no** claim of independent security certification or penetration-test completion.
