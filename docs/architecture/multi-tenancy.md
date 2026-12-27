# Multi-Tenancy Architecture — iSM Timetables

**Document Status:** `PROPOSED` (Initial Tenancy Design — Not Yet Implemented)  
**Selected Model:** Shared PostgreSQL Database, Shared Schema, Row-Level `school_id` Tenant Scoping

---

## 1. Tenant Definition

In **iSM Timetables**, **one School = one Tenant**. Every independent school owns a strictly isolated boundary covering its academic calendar, principal profile, teachers, standards, divisions, subjects, assignments, scheduling rules, immutable generation snapshots, jobs, timetable versions, exports, and audit events.

---

## 2. Comparing Multi-Tenancy Models

| Criterion | Shared Schema (`school_id`) — **Selected** | Separate Schema per Tenant | Separate Database per Tenant |
| --- | --- | --- | --- |
| **Operational simplicity** | Highest (1 Flyway pass) | Medium (N schema migrations) | Lowest (N DB pools & migrations) |
| **Cost at ₹0 / early SaaS** | Lowest (single small DB) | Low–Medium | High (connection & instance overhead) |
| **Cross-tenant leak risk** | Higher if coding discipline lapses | Lower (schema search path) | Lowest (physical boundary) |
| **Backup & restore per school** | Requires filtered export/restore | Moderate (`pg_dump -n`) | Simplest |
| **Resource isolation** | Shared CPU/IO | Shared CPU/IO | Strongest |
| **Connection pooling** | Optimal (single HikariCP pool) | Moderate | Complex at 100+ schools |

**Why Shared Schema Initially:** Best fit for a ₹0 budget, small team, and PostgreSQL connection limits during early SaaS growth — **paired with strict defense-in-depth** so cross-tenant leaks cannot occur silently.

---

## 3. Authoritative Tenant Context Resolution

> **Hard Security Rule (`BR-002`):** Client-supplied `schoolId` headers, path parameters, query parameters, or JSON body fields are **NEVER** trusted as authorization evidence.

### Request Resolution Flow
1. User authenticates via Spring Security (session cookie or verified token).
2. Backend loads active `school_memberships` for the authenticated `userId` from PostgreSQL (never purely from a mutable request parameter).
3. If the principal belongs to one school (V1.0 default), that `schoolId` becomes the request's immutable `TenantContext`. (When multi-school membership is added later, an explicit school switcher checks membership validity on every request.)
4. If an endpoint contains a `{schoolId}` or resource `{id}`, the service verifies the requested resource's `school_id == TenantContext.schoolId`. Mismatches return `403`/`404` and emit a security audit event (avoiding leaking whether another school's ID exists).

---

## 4. Defense-in-Depth Isolation Layers

| Layer | Enforcement Mechanism | What It Protects Against |
| --- | --- | --- |
| **1. Auth & Membership Middleware** | Resolves immutable `TenantContext` strictly from authenticated DB membership. | Spoofed `schoolId` parameters / IDOR. |
| **2. Application Service & Repository Layer** | Every repository query explicitly filters by `school_id`; zero bare `findById(id)` on tenant entities in external endpoints. | Accidental omitted `WHERE` clause. |
| **3. PostgreSQL Composite Foreign Keys & Uniqueness** | Tenant-aware unique keys (`UNIQUE (school_id, code)`) and **composite foreign keys** referencing `(school_id, referenced_id)`. | Cross-tenant relationship bugs (e.g., attaching School B's teacher to School A's assignment). |
| **4. Background Jobs & Workers** | Every `generation_jobs` row carries `school_id` + `snapshot_id`; worker validates `snapshot.school_id == job.school_id` before solving and before saving candidates. | Job/result mix-ups across tenants. |
| **5. Exports & File Storage** | Generated Excel/PDF exports streamed straight from tenant-scoped read queries; stored assets (logos) keyed under tenant UUID prefixes with server-side authorization checks. | Serving cached/stored files from another school. |
| **6. Audit Logging** | Every `audit_events` row includes `school_id`, `actor_user_id`, action, outcome, and correlation ID. | Unattributable security incidents. |
| **7. Automated Negative Testing** | Testcontainers suite creates School A and School B, systematically testing cross-tenant GET/POST/PUT/DELETE/export/job-poll/publish calls. | Regression during feature development. |
| **8. Optional PostgreSQL Row-Level Security (RLS)** | Transaction-local `SET LOCAL app.current_school_id = '...'` enforced directly by Postgres policies (`OQ-016`). | Even raw SQL bugs or missed ORM filters cannot return foreign rows. |

### Note on PostgreSQL RLS Evaluation (`OQ-016`)
Application-layer isolation (`TenantContext` + scoped queries + composite FKs) and **PostgreSQL Row-Level Security (RLS)** are **separate defense layers**. Neither replaces the other:
- **Layer A — Application & Schema Design (Initial Baseline):** Authoritative server-side membership, scoped queries, composite FKs `(school_id, ref_id)`, tenant-aware unique indexes, and negative Testcontainers suites.
- **Layer B — PostgreSQL RLS (Evaluated During Database Design — NOT Claimed Implemented):** Transaction-local `SET LOCAL app.current_school_id = '...'` enforced directly by the database engine, requiring careful connection-pool hygiene, a non-superuser DB role, and explicit handling for background job claiming/sweeper operations.

---

## 5. Control Verification Summary (Proposed — Not Yet Implemented)

| Security / Privacy Control | Proposed Verification Approach |
| --- | --- |
| Tenant isolation & cross-tenant IDs | Testcontainers two-tenant negative suite covering CRUD, job poll, publish, export, and audit endpoints. |
| Server-side authZ & session security (`OQ-015`) | Spring Security tests asserting `HttpOnly`, `SameSite`, `Secure` (prod), CSRF enforcement, fixation rotation, logout invalidation, and expiry. |
| Export access & formula injection (`BR-017`) | Cross-tenant export denial test + POI unit tests asserting unsafe `=`, `+`, `-`, `@` prefixes are escaped plain text. |
| Background worker ownership & snapshots | Integration tests verifying `snapshot.school_id == job.school_id`, fencing token checks, and zero PII/credentials inside snapshots. |
| Rate limiting & audit trails | Integration tests verifying `429` throttling on auth/generation/export and immutable append-only `audit_events`. |
| Upload validation & retention | Oversized/spoofed MIME/magic-byte rejection tests + future import zip-bomb tests (`EC-010`) and retention checks (`OQ-009`). |
| Logging & historical access | Log-output assertions confirming zero passwords/tokens/cookies logged + frozen historical label tests (`BR-021`). |

---

## 6. Tenant-Aware Uniqueness Examples

- **Subjects:** `UNIQUE (school_id, code)` — School A and School B can both have code `MATH`.
- **Idempotency Keys:** `UNIQUE (school_id, idempotency_key)` — keys from different schools never collide.
- **Academic Years:** `UNIQUE (school_id, label)` — both schools can have `2026-2027`.
- **Teachers:** Identified internally by immutable UUID; display names are **not** unique even within the same school (`BR-004`).

---

## 7. Future Tenant Resource Limits & Subscription Entitlements

When commercial SaaS billing (V2.0) is introduced, tenant isolation extends naturally to **fairness and entitlements**:
- Max active classes/teachers per plan tier.
- Monthly/daily generation job quotas and max concurrent jobs per tenant (`1` default in V1.0).
- Feature flags (e.g., Substitutions, Room Scheduling, AI Assistant) evaluated server-side via a future `entitlements` check keyed by `school_id`.
- Per-tenant weighted queue fairness so one heavy school cannot starve smaller schools on shared worker pools.

---

## 8. Shared Infrastructure Risks & Mitigations

| Risk | Mitigation |
| --- | --- |
| Developer forgets `WHERE school_id = ?` | Mandatory tenant-aware repository conventions + Testcontainers cross-tenant tests + RLS option (`OQ-016`). |
| Noisy neighbor CPU starvation during CP-SAT | Per-tenant active job limit (`1`) + global worker cap + configurable solver time budget. |
| Accidental cross-tenant cache key collision | Avoid shared server-side cache initially; if introduced later, prefix every key with `schoolId`. |
| Support/admin over-privilege | Keep platform ops strictly scoped and audited; never bypass tenant checks casually. |

---

## Related Documentation

- [High-Level Design (HLD)](../03-hld.md)
- [Domain Boundaries](domain-boundaries.md)
- [ADR-0005: Shared Database Multi-Tenancy](../adr/0005-multi-tenancy.md)
- [Authentication Flow](../diagrams/authentication-flow.md)
