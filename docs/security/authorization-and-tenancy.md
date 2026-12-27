# Authorization & Multi-Tenant Security Matrix — iSM Timetables

**Document Status:** `PROPOSED` (Phase 5 Design)

---

## 1. Authoritative Tenant Resolution (`BR-002`)
1. Every protected request enters `SecurityFilterChain` → authenticated `UserPrincipal` (`userId`).
2. `TenantContextResolver` queries `school_memberships` for `userId` where `status = 'ACTIVE'` and `schools.is_active = true` (V1.0: 1 active school membership per principal).
3. Sets immutable request-scoped **`TenantContext(userId, schoolId, membershipId, role)`** — **never** reading `schoolId` or `tenantId` from request headers, query params, path params, or JSON body!
4. Every repository query receives `schoolId` explicitly (backed by composite PostgreSQL FKs `(school_id, ...)` + planned RLS evaluation prior to external school pilots, `OQ-016`).
5. **Cross-tenant probe response:** Returns **`404 RESOURCE_NOT_FOUND`** (indistinguishable from nonexistent IDs) and logs a `WARN` + `TENANT_ACCESS_DENIED` audit event (`REQUIRES_NEW`) internally!
6. **Background workers:** Construct `WorkerTenantContext(schoolId, jobId)` strictly from the claimed `generation_jobs` row — never inheriting HTTP `ThreadLocal` state.

> **UUIDs Are NOT Authorization:** Even UUIDv7 identifiers are **never** treated as security secrets; every object lookup validates `(school_id = ctx.schoolId AND id = requestedId)`.

---

## 2. Complete V1.0 Authorization Matrix (`80` Operations Grouped)

| Domain / Operation Group | Auth Required | Allowed Role | Active Membership | Tenant & Year Scope | Extra Operation Guard | Negative Test ID |
| --- | :---: | --- | :---: | --- | --- | --- |
| `GET /auth/csrf` | No | Anonymous | No | None | Rate limited | `SEC-IT-003` |
| `POST /auth/register` | No | Anonymous | No | Creates new school | CSRF + email uniqueness + rate limit | `API-IT-002` |
| `POST /auth/login` | No | Anonymous | No | Verifies active membership | CSRF + fixation rotation + lockout | `SEC-IT-001` |
| `POST /auth/password-recovery`, `/password-reset` | No | Anonymous | No | Global user email/token | CSRF + anti-enumeration + single-use SHA-256 token | `API-IT-006`, `007` |
| `POST /auth/logout` | Yes | Any Auth | No (allow clean exit) | Current session | CSRF | `SEC-IT-002` |
| `GET /auth/me` | Yes | Any Auth | Checked (returns status) | Active school | `no-store` | `SEC-IT-006` |
| `GET /schools/current/membership` | Yes | `PRINCIPAL` | **Yes** | `ctx.schoolId` | — | `SEC-IT-006` |
| `GET/DELETE /schools/current/sessions[/{ref}]` | Yes | Authenticated | Checked | **Own `userId` only** | Cannot revoke another user's session (`404`) | `SEC-IT-005` |
| School profile/settings/logo/config-status (`6` ops) | Yes | `PRINCIPAL` | **Yes** | `ctx.schoolId` | CSRF + `If-Match` + PNG/JPEG magic bytes | `SEC-IT-019` |
| Academic years/terms/calendar (`6` ops) | Yes | `PRINCIPAL` | **Yes** | `ctx.schoolId` (+ year owned) | CSRF + overlap & referenced-slot check | `SEC-IT-008` |
| Standards/classes/unavailability/subjects/reqs (`14` ops) | Yes | `PRINCIPAL` | **Yes** | `ctx.schoolId` + `yearId` | CSRF + `BR-005` / `BR-023` | `SEC-IT-008` |
| Teachers/eligibilities/workload/avail/principal (`10` ops) | Yes | `PRINCIPAL` | **Yes** | `ctx.schoolId` + `yearId` | CSRF + cross-tenant FK guard | `SEC-IT-007` |
| Teaching assignments/rules/locks (`8` ops) | Yes | `PRINCIPAL` | **Yes** | `ctx.schoolId` + `yearId` | CSRF + lock order + `FOR UPDATE` | `SEC-IT-008`, `013` |
| Generation jobs submit/list/get/cancel/candidates (`5` ops) | Yes | `PRINCIPAL` | **Yes** | `ctx.schoolId` (`job.schoolId`) | CSRF + `Idempotency-Key` + 1 active/school | `SEC-IT-014` |
| Timetables/compare/drafts/swaps/lock/revalidate (`7` ops) | Yes | `PRINCIPAL` | **Yes** | `ctx.schoolId` (`version.schoolId`) | CSRF + `If-Match` + draft-only guard | `SEC-IT-009` |
| Publications/list/cancel/rollback (`4` ops) | Yes | `PRINCIPAL` | **Yes** | `ctx.schoolId` + `yearId` | CSRF + `Idempotency-Key` + `BR-019`/`020` | `SEC-IT-015` |
| Views/reports/Excel/PDF/print (`9` ops) | Yes | `PRINCIPAL` | **Yes** | `ctx.schoolId` (`version.schoolId`) | `no-store` + safe filename + `OQ-019` | `SEC-IT-010`, `020` |
| `GET /audit-events` | Yes | `PRINCIPAL` | **Yes** | `ctx.schoolId` | **Read-only** (no mutations!) | `SEC-IT-011` |

---

## 3. Anti-Mass-Assignment & Property-Level Protection (`API3:2023`)
- Controllers accept **dedicated immutable request DTO records** — **never** JPA `@Entity` objects!
- Fields such as `id`, `schoolId`, `role`, `membershipStatus`, `schedulingConfigRevision`, `validatedConfigRevision`, `contentRevision`, `versionKind`, `fencingToken`, `status`, `outcome` are **absent** from client DTOs and configured strictly server-side (`Jackson` unknown-property rejection or ignored safely without binding).
- `compareTimetables` validates **every** UUID inside `versionIds[]` belongs to `ctx.schoolId` (a single foreign UUID rejects the call with `404`!).
