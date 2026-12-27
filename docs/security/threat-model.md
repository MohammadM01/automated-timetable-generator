# Defensive Threat Model (STRIDE & OWASP API Top 10 2023) — iSM Timetables

**Document Status:** `PROPOSED` (Phase 5 Design — **Pre-Implementation Risk Register**)

---

## 1. Key Assets & Trust Boundaries
- **Assets (`11`):** Principal credentials, school memberships, school configuration, teacher profiles, immutable scheduling snapshots, published timetables, generation jobs, session records, audit trail, exported `.xlsx`/`.pdf` files, future billing data (V2.0+).
- **Trust Boundaries (`10`):** Browser ↔ React SPA ↔ Public HTTPS Edge ↔ Spring Security Filter Chain ↔ Domain Application Modules ↔ PostgreSQL ↔ Background Worker Thread ↔ Native OR-Tools JNI Engine ↔ Export/File Processing ↔ Future External Providers (SMTP/Razorpay).
*(Visualized in [security-trust-boundaries.md](../diagrams/security-trust-boundaries.md).)*

---

## 2. STRIDE & OWASP API 2023 Threat Register (`16` Threats)

| ID | STRIDE / OWASP | Asset & Boundary | Threat Description | Preconditions | Impact | Proposed Mitigation | Verification | Residual Risk | Milestone |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| `THR-01` | S / `API2:2023` | Credentials (Browser→Auth) | Credential stuffing / brute-force login | Public `/auth/login` | Account takeover | Argon2id + per-account/IP rate limits + generic `401` | `SEC-IT-001`, `017` | Medium (no MFA yet) | V1.0 (MFA V2) |
| `THR-02` | S / `API2:2023` | Sessions (Browser→API) | Session fixation or XSS cookie theft | Compromised pre-login SID / XSS | Hijacked principal session | `changeSessionId()`, `HttpOnly`, `Secure`, `SameSite=Lax`, CSP | `SEC-IT-002`, `024` | Low | V1.0 |
| `THR-03` | T / `API2:2023` | State mutations (Browser→API) | Cross-Site Request Forgery (CSRF) | Victim visits malicious site | Unauthorized publish/delete | `CookieCsrfTokenRepository` + `SpaCsrfTokenRequestHandler` + `SameSite=Lax` | `SEC-IT-003`, `004` | Low | V1.0 |
| `THR-04` | I/T / `API1:2023` | School data, jobs, exports (`BOLA`/`IDOR`) | Cross-tenant access via foreign UUIDs | Authenticated School A attacker | Data breach / tampering | DB-resolved `TenantContext` + scoped queries + composite FKs + `404` + planned RLS (`OQ-016`) | `SEC-IT-007`–`012` | Low (RLS TBD) | V1.0 |
| `THR-05` | E / `API3:2023` | Entities (API→Domain) | Mass assignment of `schoolId`, `role`, `versionKind`, `status` | Crafted JSON payload | Privilege escalation / fake publish | Dedicated immutable DTOs; server sets internal fields | `SEC-IT-013` | Low | V1.0 |
| `THR-06` | E / `API5:2023` | Admin/cancel/publish (`BFLA`) | Unauthorized access by revoked/non-principal member | Revoked membership w/ live cookie | Unauthorized mutations | DB membership check per request + role guard + session revoke | `SEC-IT-006` | Low | V1.0 |
| `THR-07` | D / `API4:2023` | CPU/RAM/DB (API→Solver) | Generation job flooding / huge solver budgets | Repeated `POST /generation-jobs` | Exhausted CP-SAT CPU/RAM | 1 active job/school + bounded global pool + preset-only budgets + rate limits | `SEC-IT-014`, `018` | Medium (single-node limiter) | V1.0 |
| `THR-08` | D / `API4:2023` | Heap/Disk (API→Exports) | Export DoS via concurrent large Excel/PDF downloads | Spamming `/exports/*` | OOM / slow API | Streamed `SXSSF`, no TX during stream, per-school export rate limit, size cap | `SEC-IT-021` | Low | V1.0 |
| `THR-09` | T / `API6:2023` | Published schedules (API→DB) | Stale/invalid candidate published or double-booked | Race between edit & publish | Broken live school schedule | `BR-019`/`020` checks, `academic_years FOR UPDATE`, GiST, independent validator | `API-IT-034`, `035` | Low | V1.0 |
| `THR-10` | T / `API8:2023` | Snapshots & Audit (App→DB) | Tampering w/ `generation_snapshots` or `audit_events` | Compromised app code / bug | Broken non-repudiation | Append-only DB role (`INSERT/SELECT`) + `BEFORE UPDATE/DELETE` trigger | `DB-IT-025`, `SEC-IT-011` | Low | V1.0 |
| `THR-11` | I / `API8:2023` | Errors/Actuator (Edge→API) | Verbose stack traces, SQL errors, `/actuator/env` leak | Triggered 500 or probed ops route | Recon for targeted attack | RFC 9457 safe catalog + disabled dangerous Actuator endpoints | `SEC-IT-022`, `023` | Low | V1.0 |
| `THR-12` | T / File Security | Logo & Future Excel (Upload→App) | Polyglot upload, spoofed MIME, future `.xlsx` zip bomb | Malicious file upload | Stored XSS / parser DoS | Size cap, magic-byte validation, re-encode/safe storage, future POI zip ratio cap | `SEC-IT-019` | Low (import V1.3) | V1.0 / V1.3 |
| `THR-13` | T / Export Safety | Excel cells (Export→Principal PC) | Formula injection (`=CMD`, `+HYPERLINK`) | Malicious teacher/note text | Code execution in Excel | Prefix unsafe leading `=`, `+`, `-`, `@`, `\t`, `\r` (`BR-017`) | `SEC-IT-020` | Low | V1.0 |
| `THR-14` | E / `API10:2023` | Native Runtime (Worker→JNI) | Native OR-Tools crash / OOM killing JVM | Malformed model / huge instance | Worker downtime | Presets + pre-val + watchdog lease expiry + isolated worker future option | `BM-06`, PoC | Medium (in-process V1) | PoC / V1.0 |
| `THR-15` | I / `API9:2023` | API Inventory / Shadow Routes | Undocumented or forgotten endpoints | Unreviewed controller added | Bypassed security checks | OpenAPI contract parity tests + default-deny Spring Security filter | `SEC-IT-023` | Low | V1.0 |
| `THR-16` | S / `API7:2023` | Future PDF/Webhooks (App→Net) | SSRF via external resources in HTML→PDF or future webhooks | Untrusted URL/HTML | Internal network probe | Disable external URI/font/image fetches in PDF renderer (`OQ-019`); zero user URL fetches | `SEC-IT-021` | Low | V1.0 / V2.0 |
